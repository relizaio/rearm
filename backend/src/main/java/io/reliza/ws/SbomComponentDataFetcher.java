/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import io.reliza.service.DeviceLifecycleHook;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.dataloader.DataLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;

import graphql.execution.DataFetcherResult;
import lombok.extern.slf4j.Slf4j;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.Utils;
import io.reliza.dto.ComponentFixTargets;
import io.reliza.dto.FindingSbomMatch;
import io.reliza.dto.LatestFixVerdict;
import io.reliza.dto.RiskSummary;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.DeviceLifecycle;
import io.reliza.model.DeviceSupportRisk;
import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.ReleaseBranchScope;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomComponent;
import io.reliza.model.RelizaObject;
import io.reliza.model.SafetyPackageState;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentPage;
import io.reliza.model.SbomFindingsFilter;
import io.reliza.model.SbomSafetyFilter;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkAct;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.SupportGaps;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportState;
import io.reliza.model.SupportStatus;
import io.reliza.model.SupportTextBounds;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.VulnerabilityRecordData.AffectedRange;
import io.reliza.model.dto.CveSearchResultDto.ComponentWithBranches;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.service.AuthorizationService;
import io.reliza.service.ComponentDocumentValues;
import io.reliza.service.FindingPurlBridge;
import io.reliza.service.FindingPurlBridge.ComponentIndex;
import io.reliza.service.FixTargetResolver;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.ReleasePurlSafetyLevels;
import io.reliza.service.ReleasePurlSafetyLevels.Level;
import io.reliza.service.ReleasePurlSafetyLevels.RowSafety;
import io.reliza.service.ReleasePurlSafetyReader;
import io.reliza.service.ReleaseService;
import io.reliza.service.RiskSummaryCalculator;
import io.reliza.service.SbomComponentService;
import io.reliza.service.SupportGapService;
import io.reliza.service.SupportInjectionService;
import io.reliza.service.SbomComponentService.ComponentPurlToSbom;
import io.reliza.service.SbomComponentService.SbomComponentSearchQuery;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.oss.OssPerspectiveService;
import io.reliza.ws.ReleaseInventoryDataLoader.InventoryLookup;
import io.reliza.ws.VulnerabilityRecordDataLoader.VulnRecordKey;
import io.reliza.ws.VulnerabilityRecordDataLoader.VulnRecordLookup;

/**
 * GraphQL surface for the per-release SBOM component aggregation and the
 * forward / reverse dependency graph surfaced on each node.
 *
 * <p>The persisted edge direction is in-edges (parents): each row stores the
 * components that depend on it. {@code dependedOnBy} is therefore a direct
 * read of the row's {@code parents} jsonb, while {@code dependencies}
 * (forward edges) is reconstructed in memory by inverting parents across all
 * rows of the same release.
 */
@Slf4j
@DgsComponent
public class SbomComponentDataFetcher {

	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private SupportInjectionService supportInjectionService;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	@Autowired
	private UserService userService;

	// Optional: the implementation is Pro-side, and CE has no devices.
	@Autowired(required = false)
	private DeviceLifecycleHook deviceLifecycleHook;

	@Autowired
	private SbomComponentService sbomComponentService;

	@Autowired
	private SupportGapService supportGapService;

	@Autowired
	private GetOrganizationService getOrganizationService;

	@Autowired
	private GetComponentService getComponentService;

	@Autowired
	private OssPerspectiveService ossPerspectiveService;

	@Autowired
	private SbomComponentOverlayRepository sbomComponentOverlayRepository;

	@Autowired
	private ReleasePurlSafetyReader releasePurlSafetyReader;

	@Autowired
	private ReleaseService releaseService;

	/**
	 * Per-request graph state shared across all field resolvers below via DGS
	 * {@code localContext}. Built once at the top-level query so that
	 * {@code component}, {@code dependencies}, {@code dependedOnBy} and
	 * {@code dependencies.target} are all O(1) map reads instead of N+1
	 * round-trips to the DB.
	 *
	 * @param rowByComponentUuid    the release's rows keyed by their canonical
	 *                              component uuid
	 * @param componentByUuid       canonical {@code sbom_components} rows
	 *                              referenced by any row or any parent edge
	 * @param forwardEdgesBySource  precomputed forward edges (sourceUuid →
	 *                              outgoing edge maps) — built once by
	 *                              inverting all {@code parents} entries
	 */
	private record ReleaseGraphContext(
			Map<UUID, ReleaseSbomComponent> rowByComponentUuid,
			Map<UUID, SbomComponent> componentByUuid,
			// Per-component support attestations, bulk-loaded once for the whole release list
			// (never per component) -- see SbomComponentService.findSupportByComponentIds.
			Map<UUID, SupportData> supportByComponentUuid,
			Map<UUID, List<Map<String, Object>>> forwardEdgesBySource,
			// The enclosing device's support window for the per-component DeviceSupportRisk
			// derivation, resolved from the PRODUCT COMPONENT (D7) rather than from the
			// release's own eos/eol; null when no window is declared.
			DeviceLifecycle deviceLifecycle,
			// The release and its org, for the findings fields' own context (MetricsContext).
			UUID org,
			UUID releaseUuid,
			// The release's findings by component, for the findings fields: facts.findings().
			ReleaseComponentFindings findings,
			// Display names of the support and overlay asserters, resolved once per distinct user (FDAW-14 3.7).
			Map<UUID, String> asserterNames,
			// The MANUAL overlays of the loaded components by key, one read per response (FDAW-15 3.7).
			Map<String, SbomComponentOverlay> overlayByKey,
			// The RULE overlays of the same read (FDAW-20 3.5).
			Map<String, SbomComponentOverlay> ruleOverlayByKey,
			// The request's findings grouping and safety memo, shared with the page's row predicate (SAFE-70 3.5).
			RowFacts facts,
			// The release's merged document's values by row key, read once on first use (FDAW-266 3.2.1).
			DocumentValuesMemo documentValues) {}

	/** Reads a map of document values once, on first use; the reader fails with what it throws. */
	@FunctionalInterface
	interface DocumentValuesReader {
		Map<String, ComponentDocumentValues> read() throws Exception;
	}

	/**
	 * The release's document values for the request (FDAW-266 3.2.1): read on the first {@code documentValues}
	 * selection and kept, so a query that selects none reads no document and one that selects it on many rows
	 * reads it once. Null after a failed read, which is logged.
	 */
	static final class DocumentValuesMemo {

		private final DocumentValuesReader reader;
		private boolean read;
		private Map<String, ComponentDocumentValues> values;

		DocumentValuesMemo(DocumentValuesReader reader) {
			this.reader = reader;
		}

		synchronized Map<String, ComponentDocumentValues> get() {
			if (!read) {
				read = true;
				try {
					values = reader.read();
				} catch (Exception e) {
					log.warn("Reading the release document's values failed: {}", e.getMessage(), e);
					values = null;
				}
			}
			return values;
		}
	}

	/** The memo of {@code ord}'s document values, read as {@code caller}; nothing is read until a selection asks. */
	private DocumentValuesMemo documentValuesOf(Optional<ReleaseData> ord, UserData caller) {
		return new DocumentValuesMemo(() -> ord.isEmpty() ? Map.of()
				: releaseService.documentValuesOf(ord.get(), WhoUpdated.getWhoUpdated(caller)));
	}

	/** The overlay rows of components by key, split by provenance (FDAW-20 3.5). */
	record OverlayRows(Map<String, SbomComponentOverlay> manual, Map<String, SbomComponentOverlay> rule) {}

	/**
	 * The release's vulnerability findings by component (see {@link FindingPurlBridge}), indexed over the
	 * components the source names. Indexed and grouped on first use, then kept for the request: most SBOM
	 * queries select no findings field and pay nothing, and a page that does pays one pass over the
	 * release's findings, not one per row. The unpaged and graph queries index their loaded rows (the whole
	 * release); the page query indexes every component of the release, so a row's findings on a page equal
	 * its findings on the unpaged query, and the findings filter reads the same grouping (SAFE-70 d9).
	 */
	static final class ReleaseComponentFindings {

		private final Supplier<Map<UUID, String>> canonicalByComponent;
		private final List<VulnerabilityDto> releaseFindings;
		private ComponentIndex index;
		private Map<UUID, List<VulnerabilityDto>> byComponent;

		ReleaseComponentFindings(Supplier<Map<UUID, String>> canonicalByComponent,
				List<VulnerabilityDto> releaseFindings) {
			this.canonicalByComponent = canonicalByComponent;
			this.releaseFindings = releaseFindings == null ? List.of() : releaseFindings;
		}

		/** Over the loaded rows: each row's component and its canonical purl. */
		static ReleaseComponentFindings ofLoadedRows(Map<UUID, ReleaseSbomComponent> rows,
				Map<UUID, SbomComponent> components, List<VulnerabilityDto> releaseFindings) {
			return new ReleaseComponentFindings(() -> {
				Map<UUID, String> canonicalByRow = new HashMap<>(rows.size() * 2);
				for (UUID id : rows.keySet()) {
					SbomComponent sc = components.get(id);
					if (sc != null && sc.getCanonicalPurl() != null) canonicalByRow.put(id, sc.getCanonicalPurl());
				}
				return canonicalByRow;
			}, releaseFindings);
		}

		synchronized List<VulnerabilityDto> of(UUID component) {
			if (byComponent == null) byComponent = FindingPurlBridge.findingsByComponent(index(), releaseFindings);
			return byComponent.getOrDefault(component, List.of());
		}

		synchronized String canonicalPurlOf(UUID component) {
			return index().canonicalPurlOf(component);
		}

		private ComponentIndex index() {
			if (index == null) {
				Map<UUID, String> canonical = new HashMap<>();
				canonicalByComponent.get().forEach((id, purl) -> {
					if (id != null && purl != null) canonical.put(id, purl);
				});
				index = ComponentIndex.of(canonical);
			}
			return index;
		}
	}

	/** A value computed at most once, on first use. */
	static final class Memo<T> implements Supplier<T> {

		private final Supplier<T> source;
		private boolean loaded;
		private T value;

		Memo(Supplier<T> source) {
			this.source = source;
		}

		@Override
		public synchronized T get() {
			if (!loaded) {
				value = source.get();
				loaded = true;
			}
			return value;
		}
	}

	/**
	 * The per-request facts of a release component query that the row fields and the page's row predicate
	 * share (SAFE-70 3.5): the findings grouping and the safety memo. The memo runs at most once: it is
	 * REDACTED when the caller may not read the release's safety data, else LOADED with the release's
	 * {@link ReleasePurlSafetyLevels}; nothing is read before the first use (d10).
	 */
	static final class RowFacts {

		enum SafetyMemo { NOT_LOADED, REDACTED, LOADED }

		private final List<VulnerabilityDto> releaseFindings;
		// The whole release's components and canonical purls, read once; null outside the page query.
		private final Supplier<Map<UUID, String>> wholeRelease;
		// Null when the caller may not read the release's safety data.
		private final Supplier<ReleasePurlSafetyLevels> safetySource;
		private ReleaseComponentFindings findings;
		private SafetyMemo safetyMemo = SafetyMemo.NOT_LOADED;
		private ReleasePurlSafetyLevels safety;

		RowFacts(List<VulnerabilityDto> releaseFindings, Supplier<Map<UUID, String>> wholeRelease,
				Supplier<ReleasePurlSafetyLevels> safetySource) {
			this.releaseFindings = releaseFindings;
			this.wholeRelease = wholeRelease;
			this.safetySource = safetySource;
			if (wholeRelease != null) this.findings = new ReleaseComponentFindings(wholeRelease, releaseFindings);
		}

		/** Indexes the loaded rows for the findings fields, unless the facts index the whole release. */
		synchronized void indexLoadedRows(Map<UUID, ReleaseSbomComponent> rows, Map<UUID, SbomComponent> components) {
			if (findings == null) findings = ReleaseComponentFindings.ofLoadedRows(rows, components, releaseFindings);
		}

		synchronized ReleaseComponentFindings findings() {
			if (findings == null) findings = new ReleaseComponentFindings(Map::of, releaseFindings);
			return findings;
		}

		/** The release's safety index, or null when the caller may not read its safety data. */
		synchronized ReleasePurlSafetyLevels safety() {
			if (safetyMemo == SafetyMemo.NOT_LOADED) {
				safety = safetySource.get();
				safetyMemo = safety == null ? SafetyMemo.REDACTED : SafetyMemo.LOADED;
			}
			return safetyMemo == SafetyMemo.LOADED ? safety : null;
		}

		/**
		 * The row safety of component {@code id}, by {@code loaded}'s canonical purl, or, when the row is not
		 * loaded (the page's predicate runs before the page is), by the whole release's canonical purl of
		 * {@code id}. Null when the caller may not read the release's safety data.
		 */
		RowSafety forComponent(UUID id, SbomComponent loaded) {
			ReleasePurlSafetyLevels levels = safety();
			if (levels == null) return null;
			String purl;
			if (loaded != null) {
				purl = loaded.getCanonicalPurl();
			} else {
				purl = wholeRelease == null ? null : wholeRelease.get().get(id);
			}
			return levels.forPurl(purl);
		}
	}

	/**
	 * The page's row predicate (SAFE-70 d7): null when both filters keep every row (null means ALL); else a
	 * test that keeps a row when its findings and its safety state pass, each by a switch with no default.
	 * The findings and the state of a row are read only for a filter that needs them.
	 */
	static Predicate<UUID> rowPredicate(SbomFindingsFilter findings, SbomSafetyFilter safety,
			Predicate<UUID> hasFindings, Function<UUID, SafetyPackageState> stateOf) {
		SbomFindingsFilter f = null == findings ? SbomFindingsFilter.ALL : findings;
		SbomSafetyFilter sf = null == safety ? SbomSafetyFilter.ALL : safety;
		if (f == SbomFindingsFilter.ALL && sf == SbomSafetyFilter.ALL) return null;
		return id -> {
			boolean byFindings = switch (f) {
				case ALL -> true;
				case ANY -> hasFindings.test(id);
				case NONE -> !hasFindings.test(id);
			};
			if (!byFindings) return false;
			return switch (sf) {
				case ALL -> true;
				case DECLARED -> stateOf.apply(id) == SafetyPackageState.DECLARED;
				case UNDECLARED -> stateOf.apply(id) == SafetyPackageState.UNDECLARED;
			};
		};
	}

	private static final Comparator<Map<String, Object>> EDGE_SORTER = (a, b) -> {
		String ta = (String) a.get("targetCanonicalPurl");
		String tb = (String) b.get("targetCanonicalPurl");
		if (ta == null) ta = "";
		if (tb == null) tb = "";
		int byTarget = ta.compareTo(tb);
		if (byTarget != 0) return byTarget;
		String ra = (String) a.get("relationshipType");
		String rb = (String) b.get("relationshipType");
		if (ra == null) ra = "";
		if (rb == null) rb = "";
		return ra.compareTo(rb);
	};

	private record ReleaseGraphLoad(List<Map<String, Object>> dtos, ReleaseGraphContext ctx) {}

	/**
	 * The device support window for a release's SBOM view, gated to PRODUCT (device) releases.
	 * A plain component/library declares no device window, so the risk resolves to UNKNOWN there.
	 * lifecycle, not a device horizon, so the DeviceSupportRisk concept does not apply and this
	 * returns null (every component then resolves to {@code UNKNOWN}). Null too when the device
	 * declares no support window.
	 */
	/**
	 * The device window for a release, from {@link io.reliza.service.DeviceLifecycleHook} (D7).
	 *
	 * <p>Was a hand-rolled read of the release's own {@code eos}/{@code eol} behind a
	 * PRODUCT-type check. Those dates are release lifecycle for TEA/CLE and never were the
	 * device window; the window is declared on the product component. The PRODUCT check is
	 * gone with them -- a non-device component simply declares no window, so there is
	 * nothing left for the check to prevent.
	 */
	private DeviceLifecycle deviceLifecycleFor(Optional<ReleaseData> ord) {
		// Absent in CE, which has no devices: the field answers null rather than a made-up window.
		if (null == deviceLifecycleHook) return null;
		return ord.map(deviceLifecycleHook::forRelease).orElse(null);
	}

	/**
	 * Build the per-request graph state used by both the full-release query
	 * and the single-component graph query. Loads the release's rows once,
	 * bulk-fetches every {@code sbom_components} row referenced by any row
	 * or any parent edge, indexes rows by canonical component, and inverts
	 * {@code parents} into a forward-edge map keyed by source uuid so the
	 * downstream field resolvers are O(1) lookups instead of N+1 queries.
	 */
	private ReleaseGraphLoad loadReleaseGraph(UUID releaseUuid, UUID orgUuid, DeviceLifecycle deviceLifecycle,
			RowFacts facts, DocumentValuesMemo documentValues) {
		return loadReleaseGraph(releaseUuid, orgUuid, deviceLifecycle, null, null, facts, documentValues);
	}

	/**
	 * The request's {@link RowFacts}. The safety memo, on first use, checks Finding Analysis read on the release
	 * without throwing (the Safety tab's gate, SAFE-70 d6) unless {@code safetyAuthorized} says the request
	 * already passed it, and then reads the release's safety index with the caller's Finding Analysis
	 * readability; it is redacted for a caller without that read and for a release that does not resolve.
	 *
	 * @param wholeRelease index the findings over the whole release (the page query, d9) rather than the
	 *        loaded rows
	 */
	private RowFacts rowFacts(UserData oud, Optional<ReleaseData> ord, boolean wholeRelease, boolean safetyAuthorized) {
		Supplier<Map<UUID, String>> whole = wholeRelease && ord.isPresent()
				? new Memo<>(() -> sbomComponentService.resolveReleaseComponentPurls(ord.get().getUuid())
						.canonicalByComponent())
				: null;
		Supplier<ReleasePurlSafetyLevels> safety = () -> {
			if (ord.isEmpty() || null == ord.get().getOrg()) return null;
			ReleaseData rd = ord.get();
			boolean may = safetyAuthorized || authorizationService.isUserAuthorizedForObject(oud,
					PermissionFunction.FINDING_ANALYSIS_READ, PermissionScope.RELEASE, rd.getUuid(),
					List.of((RelizaObject) rd), CallType.READ);
			if (!may) return null;
			return releasePurlSafetyReader.read(rd.getOrg(), rd,
					authorizationService.releaseReadability(oud, rd.getOrg(), PermissionFunction.FINDING_ANALYSIS_READ));
		};
		return new RowFacts(findingsOf(ord), whole, safety);
	}

	/** The release's vulnerability finding rows, as its stored metrics hold them; empty when none. */
	private static List<VulnerabilityDto> findingsOf(Optional<ReleaseData> ord) {
		return ord.map(ReleaseData::getMetrics)
				.map(ReleaseMetricsDto::getVulnerabilityDetails)
				.orElse(List.of());
	}

	/**
	 * @param restrictTo when non-null, load and hydrate ONLY these components. The two
	 *        hydration calls below are keyed by component id, so narrowing here is what
	 *        makes a page cost a page rather than a BOM. Both edge maps are then built from
	 *        the retained rows only, so on a restricted load ALL THREE graph fields are
	 *        page-scoped: {@code dependencies} (via {@code forwardEdgesBySource}),
	 *        {@code dependedOnBy} and {@code ancestors} (both via
	 *        {@code rowByComponentUuid}). That is why the graph view keeps using the
	 *        unrestricted call, and why the paged query's schema comment tells clients not
	 *        to select those fields.
	 * @param preResolved artifact rows the caller already resolved, to avoid resolving the
	 *        release a second time; null to resolve here.
	 * @param facts the request's findings grouping and safety memo; indexes the loaded rows for the findings
	 *        fields unless it already indexes the whole release
	 * @param documentValues the release's document values, for the {@code documentValues} field
	 */
	private ReleaseGraphLoad loadReleaseGraph(UUID releaseUuid, UUID orgUuid,
			DeviceLifecycle deviceLifecycle, Set<UUID> restrictTo,
			List<ArtifactSbomComponent> preResolved, RowFacts facts,
			DocumentValuesMemo documentValues) {
		List<ReleaseSbomComponent> rows =
				sbomComponentService.listReleaseSbomComponents(releaseUuid, restrictTo, preResolved);

		Set<UUID> referencedComponentIds = new HashSet<>();
		for (ReleaseSbomComponent row : rows) {
			referencedComponentIds.add(row.getSbomComponentUuid());
			List<Map<String, Object>> parents = row.getParents();
			if (parents == null) continue;
			for (Map<String, Object> p : parents) {
				if (p == null) continue;
				UUID src = parseUuid(p.get("sourceSbomComponentUuid"));
				if (src != null) referencedComponentIds.add(src);
			}
		}
		Map<UUID, SbomComponent> componentByUuid = orgUuid == null
				? Map.of()
				: sbomComponentService.findSbomComponentsByIds(referencedComponentIds, orgUuid);
		Map<UUID, SupportData> supportByComponentUuid =
				sbomComponentService.findSupportByComponentIds(orgUuid, componentByUuid.keySet());

		Map<UUID, ReleaseSbomComponent> rowByComponentUuid = new HashMap<>(rows.size() * 2);
		for (ReleaseSbomComponent row : rows) {
			rowByComponentUuid.put(row.getSbomComponentUuid(), row);
		}

		Map<UUID, List<Map<String, Object>>> forwardEdgesBySource = new HashMap<>();
		for (ReleaseSbomComponent row : rows) {
			List<Map<String, Object>> parents = row.getParents();
			if (parents == null) continue;
			SbomComponent targetComponent = componentByUuid.get(row.getSbomComponentUuid());
			String targetCanonicalPurl = targetComponent == null ? null : targetComponent.getCanonicalPurl();
			for (Map<String, Object> parentEntry : parents) {
				if (parentEntry == null) continue;
				UUID sourceUuid = parseUuid(parentEntry.get("sourceSbomComponentUuid"));
				if (sourceUuid == null) continue;
				Map<String, Object> edge = new LinkedHashMap<>();
				edge.put("targetSbomComponentUuid", row.getSbomComponentUuid().toString());
				edge.put("targetCanonicalPurl", targetCanonicalPurl);
				edge.put("relationshipType", parentEntry.get("relationshipType"));
				edge.put("declaringArtifacts", parentEntry.get("declaringArtifacts"));
				edge.put("releaseUuid", releaseUuid);
				forwardEdgesBySource.computeIfAbsent(sourceUuid, k -> new ArrayList<>()).add(edge);
			}
		}
		for (List<Map<String, Object>> edges : forwardEdgesBySource.values()) {
			edges.sort(EDGE_SORTER);
		}

		OverlayRows overlays = overlaysOf(orgUuid, componentByUuid.values());
		facts.indexLoadedRows(rowByComponentUuid, componentByUuid);
		ReleaseGraphContext ctx = new ReleaseGraphContext(
				rowByComponentUuid, componentByUuid, supportByComponentUuid, forwardEdgesBySource, deviceLifecycle,
				orgUuid, releaseUuid, facts.findings(),
				asserterNames(supportByComponentUuid.values(), overlays.manual().values()), overlays.manual(),
				overlays.rule(), facts, documentValues);
		List<Map<String, Object>> dtos = rows.stream()
				.map(SbomComponentDataFetcher::toDto)
				.toList();
		return new ReleaseGraphLoad(dtos, ctx);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getReleaseSbomComponents")
	public DataFetcherResult<List<Map<String, Object>>> getReleaseSbomComponents(
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, Collections.singletonList(ro), CallType.READ);

		UUID orgUuid = ord.map(ReleaseData::getOrg).orElse(null);
		ReleaseGraphLoad load = loadReleaseGraph(releaseUuid, orgUuid, deviceLifecycleFor(ord),
				rowFacts(oud.get(), ord, false, false), documentValuesOf(ord, oud.get()));
		return DataFetcherResult.<List<Map<String, Object>>>newResult()
				.data(load.dtos())
				.localContext(load.ctx())
				.build();
	}

	/**
	 * Paged, filtered sibling of {@code getReleaseSbomComponents}, for the support
	 * attestation table.
	 *
	 * <p>The id set is sliced in SQL and only the page is hydrated. The slice is a KEYSET
	 * cursor over (canonical_purl, uuid), applied in the same statement as the ordering, so
	 * a walk visits every row exactly once even while the caller is attesting rows out of
	 * the UNATTESTED set as it goes. The order is then reimposed on the merged rows below,
	 * which come back through a HashMap whose iteration order would not survive a second
	 * request.
	 *
	 * <p>The coverage gauge is NOT recomputed here. It is release-scoped by design and the
	 * page must not narrow it: an operator paging through the undisclosed components would
	 * otherwise watch the number they are working to close shrink on every click.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getReleaseSbomComponentsPage")
	public DataFetcherResult<Map<String, Object>> getReleaseSbomComponentsPage(
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("attestation") SupportAttestationFilter attestation,
			@InputArgument("search") String search,
			@InputArgument("limit") Integer limit,
			@InputArgument("after") UUID after,
			@InputArgument("findings") SbomFindingsFilter findings,
			@InputArgument("safety") SbomSafetyFilter safety,
			@InputArgument("gap") Map<String, Object> gap) throws RelizaException {
		// FDAW-22 3.4: the gap filter's member rule, checked before any read; absent, the page is unchanged
		SupportGapFilter gapFilter = null == gap ? null : gapFilterOf(gap);
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, Collections.singletonList(ro), CallType.READ);
		// SAFE-70 d6: a safety filter says which rows declare a level, so it needs the Safety tab's own gate,
		// refused uniformly before any page data is read.
		boolean safetyFiltered = null != safety && SbomSafetyFilter.ALL != safety;
		if (safetyFiltered) {
			authorizationService.isUserAuthorizedForObjectGraphQL(
					oud.get(), PermissionFunction.FINDING_ANALYSIS_READ, PermissionScope.RELEASE,
					releaseUuid, Collections.singletonList(ro), CallType.READ);
		}

		UUID orgUuid = ord.map(ReleaseData::getOrg).orElse(null);
		if (null == orgUuid) {
			return DataFetcherResult.<Map<String, Object>>newResult()
					.data(pageDto(List.of(), 0L, DEFAULT_PAGE_LIMIT, null, false))
					.build();
		}
		RowFacts facts = rowFacts(oud.get(), ord, true, safetyFiltered);
		Predicate<UUID> keep = rowPredicate(findings, safety,
				id -> !facts.findings().of(id).isEmpty(),
				id -> {
					RowSafety rs = facts.forComponent(id, null);
					return null == rs ? null : rs.state();
				});
		SbomComponentPage page = sbomComponentService.listReleaseSbomComponentPage(
				orgUuid, releaseUuid, attestation, search,
				null == limit ? DEFAULT_PAGE_LIMIT : limit, after, gapFilter, keep);

		// LinkedHashSet, not the list: the restriction is a membership test, but the ORDER
		// comes from the SQL and has to be reimposed on the merged rows below, which come
		// back grouped by a map rather than in query order.
		Set<UUID> pageIds = new LinkedHashSet<>(page.componentUuids());
		ReleaseGraphLoad load = loadReleaseGraph(releaseUuid, orgUuid, deviceLifecycleFor(ord), pageIds,
				page.resolvedArtifactRows(), facts, documentValuesOf(ord, oud.get()));
		Map<UUID, Map<String, Object>> dtoByComponent = new HashMap<>();
		for (Map<String, Object> dto : load.dtos()) {
			dtoByComponent.put((UUID) dto.get("sbomComponentUuid"), dto);
		}
		List<Map<String, Object>> ordered = new ArrayList<>(pageIds.size());
		for (UUID id : page.componentUuids()) {
			Map<String, Object> dto = dtoByComponent.get(id);
			if (dto != null) ordered.add(dto);
		}
		return DataFetcherResult.<Map<String, Object>>newResult()
				.data(pageDto(ordered, page.totalCount(), page.limit(), page.endCursor(),
						page.hasMore()))
				.localContext(load.ctx())
				.build();
	}

	/** A {@code SupportGapFilterInput}, validated with the 3.7 texts (FDAW-22 3.4). */
	static SupportGapFilter gapFilterOf(Map<String, Object> input) throws RelizaException {
		try {
			return SupportGapFilter.validated(input);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	/**
	 * The gap editor's read (FDAW-22 3.3, 3.5): per fact, the total, the filled count by source and the missing
	 * count by ecosystem and namespace. Gated exactly as {@code getReleaseSbomComponentsPage}: RESOURCE READ on
	 * the RELEASE loaded by uuid, the organisation taken from the loaded release, never from the caller; an
	 * unknown release is refused as the page refuses it. Nothing is written.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releaseSupportGaps")
	public SupportGaps releaseSupportGaps(@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, Collections.singletonList(ro), CallType.READ);
		UUID orgUuid = ord.map(ReleaseData::getOrg).orElse(null);
		if (null == orgUuid) return SupportGapService.emptyGaps(releaseUuid);
		return supportGapService.summarise(orgUuid, releaseUuid);
	}

	/** Default page size when the caller does not ask. */
	private static final int DEFAULT_PAGE_LIMIT = 50;


	private static Map<String, Object> pageDto(List<Map<String, Object>> items, long totalCount,
			int limit, UUID endCursor, boolean hasMore) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("items", items);
		// Cast to int to match the sibling gauge resolver, which does the same for a GraphQL
		// Int field. graphql-java coerces an in-range Long anyway; the point is that one file
		// should not do it two ways.
		dto.put("totalCount", (int) totalCount);
		dto.put("limit", limit);
		dto.put("endCursor", endCursor);
		dto.put("hasMore", hasMore);
		return dto;
	}

	/**
	 * Single-component graph view: same merge semantics and field resolvers
	 * as {@code getReleaseSbomComponents}, but returns just the merged row
	 * for one canonical {@code sbom_components.uuid}. The graph page navigates
	 * by stable {@code (releaseUuid, sbomComponentUuid)} without having to
	 * fetch every row in the release and disambiguate client-side.
	 *
	 * <p>Returns null if the canonical component isn't present in the release
	 * (or its dep tree, for product releases). The full release graph
	 * {@link ReleaseGraphContext} is still attached as localContext so the
	 * {@code dependencies} / {@code dependedOnBy} / {@code target} field
	 * resolvers can resolve cross-component edges into other rows the page
	 * may walk to.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getReleaseSbomComponentGraph")
	public DataFetcherResult<Map<String, Object>> getReleaseSbomComponentGraph(
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("sbomComponentUuid") UUID sbomComponentUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, Collections.singletonList(ro), CallType.READ);

		UUID orgUuid = ord.map(ReleaseData::getOrg).orElse(null);
		ReleaseGraphLoad load = loadReleaseGraph(releaseUuid, orgUuid, deviceLifecycleFor(ord),
				rowFacts(oud.get(), ord, false, false), documentValuesOf(ord, oud.get()));
		ReleaseSbomComponent target = load.ctx().rowByComponentUuid().get(sbomComponentUuid);
		if (target == null) {
			return DataFetcherResult.<Map<String, Object>>newResult()
					.data(null)
					.localContext(load.ctx())
					.build();
		}
		return DataFetcherResult.<Map<String, Object>>newResult()
				.data(toDto(target))
				.localContext(load.ctx())
				.build();
	}

	/**
	 * Operator force-reconcile entry point. Bypasses the every-minute queue
	 * and rebuilds the release's SBOM rows synchronously, surfacing any error
	 * to the caller. Used to recover releases stuck in the queue or to verify
	 * a fix without waiting for the next scheduler tick. For PRODUCT releases
	 * the call cascades to every transitive dependency so the read-time
	 * aggregation on the product reflects fresh dep state by the time this
	 * returns — see {@link SbomComponentService#forceReconcileWithDeps}.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "reconcileReleaseSbomComponents")
	public Boolean reconcileReleaseSbomComponents(
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(
				oud.get(), PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				releaseUuid, Collections.singletonList(ro), CallType.WRITE);
		sbomComponentService.forceReconcileWithDeps(releaseUuid);
		return true;
	}

	/**
	 * Native (non-DependencyTrack) analogue of {@code releasesByDtrackProjects}.
	 * Given canonical sbom_component UUIDs, returns the org's releases that
	 * reference any of them via {@code release_sbom_components}, grouped into
	 * the same {@code ComponentWithBranches} shape.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "releasesBySbomComponents")
	public List<ComponentWithBranches> releasesBySbomComponents(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("sbomComponentUuids") List<UUID> sbomComponentUuids,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid,
			@InputArgument("branchScope") ReleaseBranchScope branchScope) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		final Set<UUID> perspectiveComponentUuids;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, Collections.singletonList(ro), CallType.READ);
			perspectiveComponentUuids = null;
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).orElseThrow();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, Arrays.asList(ro, pd), CallType.READ);
			perspectiveComponentUuids = getComponentService.listComponentsByPerspective(perspectiveUuid).stream()
					.map(ComponentData::getUuid)
					.collect(Collectors.toSet());
		}

		Set<UUID> releaseIds = sbomComponentService.findReleaseUuidsBySbomComponents(sbomComponentUuids, orgUuid);
		List<ComponentWithBranches> ret = sharedReleaseService.findReleaseDatasByReleaseIds(releaseIds, orgUuid,
				ReleaseBranchScope.orDefault(branchScope));
		if (null != perspectiveComponentUuids) {
			ret = ret.stream()
					.filter(cwb -> perspectiveComponentUuids.contains(cwb.uuid()))
					.toList();
		}
		return ret;
	}

	/**
	 * Native analogue of {@code sbomComponentSearch}. Matches each (name,
	 * version) query against {@code sbom_components} narrowed to the org via
	 * {@code release_sbom_components}, returns canonical purl + sbom_component
	 * UUIDs grouped by purl. The UI feeds the resulting UUIDs into
	 * {@code releasesBySbomComponents}.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "sbomComponentSearchNative")
	public List<ComponentPurlToSbom> sbomComponentSearchNative(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("queries") List<Map<String, String>> queries,
			@InputArgument("perspectiveUuid") UUID perspectiveUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		if (null == perspectiveUuid) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, Collections.singletonList(ro), CallType.ESSENTIAL_READ);
		} else {
			var pd = ossPerspectiveService.getPerspectiveData(perspectiveUuid).orElseThrow();
			authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.PERSPECTIVE, perspectiveUuid, Arrays.asList(ro, pd), CallType.ESSENTIAL_READ);
		}
		List<SbomComponentSearchQuery> searchQueries = queries.stream()
				.map(q -> new SbomComponentSearchQuery(q.get("name"), q.get("version")))
				.toList();
		return sbomComponentService.searchSbomComponentsBatch(searchQueries, orgUuid);
	}

	/**
	 * Native analogue of {@code searchDtrackComponentByPurlAndProjects}.
	 * Canonicalizes the purl (strips qualifiers + subpath) and returns the
	 * matching {@code sbom_components.uuid} within the caller's org, or null
	 * if none. With per-org pinning canonical purl is unique per (org,
	 * canonical_purl), so the org parameter is what scopes the lookup.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "searchSbomComponentByPurl")
	public UUID searchSbomComponentByPurl(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("purl") String purl) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		var od = getOrganizationService.getOrganizationData(orgUuid);
		RelizaObject ro = od.isPresent() ? od.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE, PermissionScope.ORGANIZATION, orgUuid, Collections.singletonList(ro), CallType.ESSENTIAL_READ);
		return sbomComponentService.searchSbomComponentByPurl(purl, orgUuid);
	}

	/**
	 * FDA-Readiness-1: manufacturer (MANUAL) attestation of a component's support
	 * level / EOS-EOL dates. Org-scoped WRITE; the org is derived from the loaded
	 * component (IDOR guard), never from client input. supportSource is set
	 * server-side to MANUAL and the attester is the authenticated user; the derived
	 * status is computed on read, not set here. Retries a concurrent-reconcile
	 * optimistic-lock conflict a bounded number of times.
	 */
	/**
	 * FDA-Readiness-1: attest MANY components in one pass. Same authorization shape as the
	 * single-component mutation -- the org is derived from the loaded components, never from
	 * client input -- and every component must belong to it.
	 *
	 * <p>Returns per-component outcomes rather than a count, and does NOT throw when an
	 * individual component is skipped or rejected: that is the point of skip-and-report, and
	 * a caller needs the list to show which rows need attention.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "bulkSetSbomComponentSupport")
	public Map<String, Object> bulkSetSbomComponentSupport(
			@InputArgument("sbomComponentUuids") List<UUID> sbomComponentUuids,
			@InputArgument("levelOfSupport") LevelOfSupport levelOfSupport,
			@InputArgument("justification") String justification,
			@InputArgument("assessedAt") String assessedAt,
			@InputArgument("endOfGuaranteedSupportDate") String endOfGuaranteedSupportDate,
			@InputArgument("endOfSupportDate") String endOfSupportDate,
			@InputArgument("endOfLifeDate") String endOfLifeDate,
			@InputArgument("supportNotes") String supportNotes,
			@InputArgument("supportParty") SupportParty supportParty,
			@InputArgument("reason") String reason,
			@InputArgument("batchId") UUID batchId,
			@InputArgument("endOfSupportUnknown") Map<String, Object> endOfSupportUnknown) throws RelizaException {
		// FIRST, ahead of the id-count cap: every free text bounded with no database access (FDAW-14
		// 3.8 step 1). state and clearMilestones are deliberately absent from this mutation -- see the
		// schema comment for why neither could ever succeed on a bulk write.
		SupportAttestationRequest request = bounded(new SupportAttestationRequest(
				levelOfSupport, null, supportParty, justification, parseAssessedAt(assessedAt),
				parseIsoDate(endOfGuaranteedSupportDate, "endOfGuaranteedSupportDate"),
				parseIsoDate(endOfSupportDate, "endOfSupportDate"),
				parseIsoDate(endOfLifeDate, "endOfLifeDate"),
				supportNotes, null, reason, unknownInput(endOfSupportUnknown), false));
		// FDAW-161 3.4 item 1: the request's own pair, refused before authorization and before any read
		refused(() -> SbomComponentService.requireNoBulkClaimConflict(request));
		// Minted here, once, BEFORE the empty-input return, so every response carries the same
		// id the write used and there is exactly one place this value comes from.
		//
		// Server-ISSUED, and deliberately not server-ENFORCED. The server generates the id; the
		// intended client use is to echo back the one it was given, which is how batches 2..n of
		// a paged sweep join the first batch's id. But the argument is taken verbatim and NOT
		// validated: a scripted caller can send an arbitrary or repeated uuid and the audit rows
		// will carry it, asserting "these writes were one act" about writes that were not.
		//
		// Not validated because the obvious check makes the feature wrong. Requiring a supplied
		// id to already name rows in this org would reject the legitimate case where the first
		// batch of a paged sweep applied NOTHING -- every component came back SKIPPED_ATTESTED,
		// so no audit row exists to point at -- and batch two would then be refused for echoing
		// exactly what it was told to echo. A recency or same-user binding has the same shape.
		//
		// The exposure is bounded to audit fidelity WITHIN one org: the batch read is org-scoped
		// (see SbomComponentSupportAuditRepository), so a borrowed id cannot reach another
		// tenant's rows, and a caller who muddies their own audit trail is already the party the
		// trail is about. If that trade stops being acceptable, the fix is a server-issued id
		// with a short server-side TTL, not a lookup.
		UUID effectiveBatchId = (null == batchId) ? UUID.randomUUID() : batchId;
		if (null == sbomComponentUuids || sbomComponentUuids.isEmpty()) {
			// No act is recorded for an empty call; the id names no receipt, as nothing was swept.
			return bulkDto(new SbomComponentService.SupportBulkRun(UUID.randomUUID(), 0, List.of()),
					effectiveBatchId);
		}
		// Bounded BEFORE anything touches the database, and before authorization, because the
		// cost this bounds is incurred by the request existing at all. RateLimitingFilter
		// charges ONE TOKEN PER REQUEST, not per item, so without this a single 100k-id
		// mutation costs a caller exactly what a 1-id mutation costs while occupying a
		// connection long enough to starve the pool for the whole tenant. Per-item rate
		// limiting is deliberately NOT the answer -- the cap bounds the amplification
		// factor, which is the actual problem.
		//
		// Our own client batches at 200, so it never approaches this; a caller who does is
		// scripting against the API directly and gets a named error rather than a timeout.
		if (sbomComponentUuids.size() > SbomComponentService.BULK_SUPPORT_MAX_IDS) {
			throw new RelizaException("a bulk support attestation is limited to "
					+ SbomComponentService.BULK_SUPPORT_MAX_IDS + " components per call; " + sbomComponentUuids.size()
					+ " were supplied. Split the sweep into batches and pass the batchId"
					+ " returned by the first call so they stay one correlated action.");
		}
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);

		// Org comes from the FIRST component and every other is then required to match, so a
		// caller cannot smuggle a foreign component into an authorized batch and have it
		// written under someone else's org.
		SbomComponent first = sbomComponentService.getSbomComponent(sbomComponentUuids.get(0))
				.orElseThrow(() -> new RelizaException("sbom component not found"));
		UUID orgUuid = first.getOrg();
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.WRITE);

		return bulkDto(sbomComponentService.bulkSetSbomComponentSupportRun(
				orgUuid, sbomComponentUuids, request, oud.get().getUuid(), effectiveBatchId),
				effectiveBatchId);
	}

	/**
	 * FDAW-14 3.4, 3.8: a bulk support sweep by ecosystem or namespace, resolved on the server and
	 * recorded once. THE ORDER IS FIXED (F-4), and {@code supportBulkSelectorCount} runs its steps 1 to
	 * 5: (1) selector, texts and the request's kind validated with no database access; (2) the org
	 * loaded; (3) ORGANIZATION WRITE gated on it, the principal of the explicit form; (4) for the
	 * release scope, the release loaded, refused when absent or of another org, RELEASE READ gated and
	 * its component set resolved; (5) the count in that scope with {@code LIMIT cap + 1}, refused over the
	 * cap; (6) only then the rows loaded and written. A count run before the gate would tell any caller
	 * whether another organisation holds more than 1000 components of a type.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "bulkSetSbomComponentSupportBySelector")
	public Map<String, Object> bulkSetSbomComponentSupportBySelector(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("selector") Map<String, Object> selector,
			@InputArgument("releaseUuid") UUID releaseUuid,
			@InputArgument("levelOfSupport") LevelOfSupport levelOfSupport,
			@InputArgument("justification") String justification,
			@InputArgument("assessedAt") String assessedAt,
			@InputArgument("endOfGuaranteedSupportDate") String endOfGuaranteedSupportDate,
			@InputArgument("endOfSupportDate") String endOfSupportDate,
			@InputArgument("endOfLifeDate") String endOfLifeDate,
			@InputArgument("supportNotes") String supportNotes,
			@InputArgument("supportParty") SupportParty supportParty,
			@InputArgument("endOfSupportUnknown") Map<String, Object> endOfSupportUnknown,
			@InputArgument("reason") String reason) throws RelizaException {
		// 1. no database access
		SupportBulkSelector sel = selectorOf(selector);
		SupportAttestationRequest request = bounded(new SupportAttestationRequest(
				levelOfSupport, null, supportParty, justification, parseAssessedAt(assessedAt),
				parseIsoDate(endOfGuaranteedSupportDate, "endOfGuaranteedSupportDate"),
				parseIsoDate(endOfSupportDate, "endOfSupportDate"),
				parseIsoDate(endOfLifeDate, "endOfLifeDate"),
				supportNotes, null, reason, unknownInput(endOfSupportUnknown), false));
		// FDAW-161 3.4 item 1: the request's own pair, refused before authorization and before any read
		refused(() -> SbomComponentService.requireNoBulkClaimConflict(request));
		refused(() -> SbomComponentService.requireSelectorFact(request));
		// 2 to 4
		SelectorScope scope = selectorScope(orgUuid, releaseUuid);
		// 5 and 6: the service counts first and refuses over the cap before any row is loaded
		SbomComponentService.SupportBulkRun run;
		try {
			run = sbomComponentService.bulkSetSbomComponentSupportBySelector(orgUuid, sel, releaseUuid,
					scope.releaseComponents(), request, scope.caller().getUuid());
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
		return bulkDto(run, run.bulkAct());
	}

	/** The count preview of a selector sweep (FDAW-14 3.4): the mutation's steps 1 to 5, nothing written. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "supportBulkSelectorCount")
	public Map<String, Object> supportBulkSelectorCount(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("selector") Map<String, Object> selector,
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		SupportBulkSelector sel = selectorOf(selector);
		SelectorScope scope = selectorScope(orgUuid, releaseUuid);
		SbomComponentService.SupportBulkSelectorCount c =
				sbomComponentService.countSupportSelector(orgUuid, sel, scope.releaseComponents());
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("matched", c.matched());
		dto.put("overCap", c.overCap());
		return dto;
	}

	/** The newest bulk act receipts of an org (FDAW-14 3.8), ORGANIZATION READ, {@code limit} clamped. */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "supportBulkActs")
	public List<Map<String, Object>> supportBulkActs(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("limit") Integer limit) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.READ);
		return sbomComponentService.listSupportBulkActs(orgUuid, null == limit ? 50 : limit).stream()
				.map(SbomComponentDataFetcher::toBulkActDto).toList();
	}

	/** The wire {@code SupportBulkAct}; {@code selector} is the stored JSON as a string. */
	static Map<String, Object> toBulkActDto(SupportBulkAct a) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("uuid", a.getUuid());
		dto.put("kind", a.getKind().name());
		dto.put("selector", Utils.OM.writeValueAsString(a.getSelector()));
		dto.put("matchedCount", a.getMatchedCount());
		dto.put("appliedCount", a.getAppliedCount());
		dto.put("listHash", a.getListHash());
		dto.put("assertedBy", a.getAssertedBy());
		dto.put("assertedDate", null == a.getAssertedDate() ? null : utcInstantOf(a.getAssertedDate()));
		dto.put("release", a.getRelease());
		return dto;
	}

	/** The caller and, for the release scope, the release's component set; gated in the fixed order. */
	public record SelectorScope(UserData caller, Set<UUID> releaseComponents) {}

	/** Public for {@link SbomComponentOverlayDataFetcher}, which calls it through this bean's proxy. */
	public SelectorScope selectorScope(UUID orgUuid, UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		UserData caller = userService.getUserDataByAuth(auth).orElseThrow();
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(caller, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.WRITE);
		if (null == releaseUuid) return new SelectorScope(caller, null);
		ReleaseData rd = sharedReleaseService.getReleaseData(releaseUuid)
				.filter(r -> orgUuid.equals(r.getOrg()))
				.orElseThrow(() -> new RelizaException("release not found in this organization: " + releaseUuid));
		authorizationService.isUserAuthorizedForObjectGraphQL(caller, PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, releaseUuid, List.of(rd), CallType.READ);
		return new SelectorScope(caller, sbomComponentService.findReleaseComponentUuids(releaseUuid));
	}

	/** A {@code SupportBulkSelectorInput} validated with no database access (3.4, 3.11). */
	static SupportBulkSelector selectorOf(Map<String, Object> input) throws RelizaException {
		if (null == input) throw new RelizaException("bulk selector: form is required");
		Object form = input.get("form");
		Object type = input.get("type");
		Object namespace = input.get("namespace");
		try {
			return SupportBulkSelector.validated(
					null == form ? null : SupportBulkSelectorForm.valueOf(form.toString()),
					null == type ? null : type.toString(), null == namespace ? null : namespace.toString());
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	/** A {@code JustifiedUnknownInput}, or null. */
	static JustifiedUnknownInput unknownInput(Map<String, Object> input) throws RelizaException {
		if (null == input) return null;
		Object code = input.get("code");
		Object text = input.get("text");
		try {
			return new JustifiedUnknownInput(null == code ? null : JustifiedUnknownReason.valueOf(code.toString()),
					null == text ? null : text.toString());
		} catch (IllegalArgumentException e) {
			throw new RelizaException("justified unknown: unknown code " + code);
		}
	}

	/** {@link SupportTextBounds#bounded(SupportAttestationRequest)}, refused as a GraphQL error. */
	static SupportAttestationRequest bounded(SupportAttestationRequest request) throws RelizaException {
		try {
			return SupportTextBounds.bounded(request);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	private static void refused(Runnable check) throws RelizaException {
		try {
			check.run();
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
	}

	/**
	 * The bulk response: the per-item list plus counts derived FROM that list.
	 *
	 * <p>Derived, not tallied alongside the loop, so a client that renders the summary and a
	 * client that iterates the results cannot disagree about the same run.
	 */
	static Map<String, Object> bulkDto(SbomComponentService.SupportBulkRun run, UUID batchId) {
		List<SupportBulkResult> results = run.results();
		List<Map<String, Object>> items = new ArrayList<>(results.size());
		int applied = 0;
		int skipped = 0;
		int failed = 0;
		for (SupportBulkResult r : results) {
			Map<String, Object> dto = new LinkedHashMap<>();
			dto.put("sbomComponentUuid", r.sbomComponentUuid());
			dto.put("outcome", r.outcome().name());
			dto.put("message", r.message());
			items.add(dto);
			switch (r.outcome()) {
				case APPLIED -> applied++;
				case SKIPPED_ROOT, SKIPPED_ATTESTED, SKIPPED_HAS_END_OF_SUPPORT, SKIPPED_HAS_SUPPLIER -> skipped++;
				case FAILED -> failed++;
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("results", items);
		out.put("appliedCount", applied);
		out.put("skippedCount", skipped);
		out.put("failedCount", failed);
		// Non-null on every response, including the empty one, so a paged client can always
		// echo it back rather than having to decide whether it got one.
		out.put("batchId", batchId);
		// The server-minted act of this call (FDAW-14 3.4), the bulkAct every written row names.
		out.put("bulkAct", run.bulkAct());
		out.put("matchedCount", run.matchedCount());
		return out;
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "setSbomComponentSupport")
	public Map<String, Object> setSbomComponentSupport(
			@InputArgument("sbomComponentUuid") UUID sbomComponentUuid,
			@InputArgument("levelOfSupport") LevelOfSupport levelOfSupport,
			@InputArgument("justification") String justification,
			@InputArgument("assessedAt") String assessedAt,
			@InputArgument("state") SupportState state,
			@InputArgument("endOfGuaranteedSupportDate") String endOfGuaranteedSupportDate,
			@InputArgument("endOfSupportDate") String endOfSupportDate,
			@InputArgument("endOfLifeDate") String endOfLifeDate,
			@InputArgument("supportNotes") String supportNotes,
			@InputArgument("supportParty") SupportParty supportParty,
			@InputArgument("clearMilestones") List<SupportMilestoneType> clearMilestones,
			@InputArgument("reason") String reason,
			@InputArgument("endOfSupportUnknown") Map<String, Object> endOfSupportUnknown,
			@InputArgument("clearEndOfSupportUnknown") Boolean clearEndOfSupportUnknown) throws RelizaException {
		// An empty ID! reaches here as a null UUID (DGS converts it without a conversion error);
		// refuse it with the conversion handler's own text, before anything reads (FDAW-183 T-2).
		if (null == sbomComponentUuid) throw new RelizaException("sbomComponentUuid: not a uuid");
		// FIRST: the request parsed and its texts bounded with no database access (FDAW-14 3.8 step 1).
		//
		// CALLER-SUPPLIED assessment instant: when the human actually assessed, which is not
		// necessarily when they filed it. Null falls back to now inside the service. Rejected
		// loudly if malformed rather than silently defaulted -- a wrong date on a regulatory
		// record is worse than a refused write.
		SupportAttestationRequest request = bounded(new SupportAttestationRequest(
				levelOfSupport, state, supportParty, justification, parseAssessedAt(assessedAt),
				parseIsoDate(endOfGuaranteedSupportDate, "endOfGuaranteedSupportDate"),
				parseIsoDate(endOfSupportDate, "endOfSupportDate"),
				parseIsoDate(endOfLifeDate, "endOfLifeDate"),
				supportNotes,
				// Normalisation (null/empty -> Set.of(), defensive copy) is the compact
				// constructor's job; doing it here too would be a second place to keep right.
				null == clearMilestones ? null : Set.copyOf(clearMilestones),
				reason, unknownInput(endOfSupportUnknown), Boolean.TRUE.equals(clearEndOfSupportUnknown)));
		// The end-of-support unknown's pure request rules, before any read: a refused code (a HASH-only
		// code on END_OF_SUPPORT, for one) is a BAD_REQUEST naming the field and the code, never an
		// internal error (FDAW-183 3.1). applySupport keeps its own call for the other write paths.
		refused(() -> SbomComponentService.validateEndOfSupportUnknown(request));
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		SbomComponent sc = sbomComponentService.getSbomComponent(sbomComponentUuid)
				.orElseThrow(() -> new RelizaException("sbom component not found"));
		UUID orgUuid = sc.getOrg();
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, List.of(ro), CallType.WRITE);

		UUID assertedBy = oud.get().getUuid();
		// The bounded retry against a concurrent write to the same component lives in the
		// SERVICE now, not here. It has to: retrying without discarding the persistence
		// context poisoned by the failed flush makes every attempt fail identically, and this
		// layer has no EntityManager to discard it with. See
		// setSbomComponentSupportWithRetry, and t20260907-044617-29802 for how that was
		// established without a concurrency harness.
		//
		// The date-ordering check runs inside the service against the EFFECTIVE dates --
		// staged this call plus whatever is already stored for an untouched milestone -- so it
		// is re-validated on each attempt against the latest row.
		//
		// Every IllegalArgumentException the write core throws is a fixed refusal text (FDAW-183 3.2), so
		// it is a BAD_REQUEST here, as saveVendoredSupport and the bulk loop already report it; the
		// global handler keeps treating a stray IAE as a fault. Nothing is written: the REQUIRES_NEW
		// attempt rolls back and the retry catches only OptimisticLockingFailureException.
		try {
			sbomComponentService.setSbomComponentSupportWithRetry(sbomComponentUuid, request, assertedBy);
		} catch (IllegalArgumentException e) {
			throw new RelizaException(e.getMessage());
		}
		SbomComponent updated = sbomComponentService.getSbomComponent(sbomComponentUuid)
				.orElseThrow(() -> new RelizaException("sbom component not found"));
		// Mutation response is org-scoped (no enclosing release) -> no device-EOL anchor;
		// deviceSupportRisk resolves to UNKNOWN. The release-scoped list query (which the
		// client refetches after save) carries the real flag.
		SupportData written = sbomComponentService.findSupportByComponentIds(orgUuid, Set.of(sbomComponentUuid))
				.get(sbomComponentUuid);
		return componentDtoOf(updated, written);
	}

	/**
	 * FDA-Readiness-1: support-disclosure coverage for an org (attested vs total
	 * non-root components) -- a pre-submission completeness signal.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "sbomComponentSupportCoverage")
	public Map<String, Object> sbomComponentSupportCoverage(
			@InputArgument("orgUuid") UUID orgUuid,
			@InputArgument("releaseUuid") UUID releaseUuid) throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		var oud = userService.getUserDataByAuth(auth);
		// orgUuid is client-supplied: a non-existent id must not reach List.of(null)
		// (which NPEs) -- resolve to not-found first.
		RelizaObject ro = getOrganizationService.getOrganizationData(orgUuid)
				.orElseThrow(() -> new RelizaException("organization not found"));
		authorizationService.isUserAuthorizedForObjectGraphQL(oud.get(), PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, orgUuid, Collections.singletonList(ro), CallType.READ);
		// The release is CLIENT-SUPPLIED, so it must be proven to belong to the org the caller
		// was just authorized for. Without this the query answers 0/0 for another org's
		// release -- the org filter in the count queries means nothing leaks, but a valid
		// release reported as empty is a confusing answer to a question that should have been
		// refused. Fail closed and say why.
		if (null != releaseUuid) {
			UUID releaseOrg = sharedReleaseService.getReleaseData(releaseUuid)
					.map(ReleaseData::getOrg).orElse(null);
			if (!orgUuid.equals(releaseOrg)) {
				throw new RelizaException("release not found in this organization: " + releaseUuid);
			}
		}
		SbomComponentService.SupportCoverage cov =
				sbomComponentService.getSupportCoverage(orgUuid, releaseUuid);
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("total", (int) cov.total());
		dto.put("attested", (int) cov.attested());
		// Same response as the counts, deliberately -- see the schema comment. A client that
		// had to ask twice could render full coverage beside an export carrying nothing.
		// From the injection service, which is the same predicate the EGRESS uses. Reading it
		// from anywhere else would let the gauge and the export disagree, and a gauge saying
		// "injection ON" beside an export carrying nothing is the exact lie-by-omission this
		// gate exists to prevent.
		dto.put("supportExportState", supportInjectionService.supportExportState(orgUuid).name());
		return dto;
	}

	static LocalDate parseIsoDate(String value, String field) throws RelizaException {
		if (value == null || value.isBlank()) return null;
		try {
			LocalDate parsed = LocalDate.parse(value);
			// ISO_LOCAL_DATE accepts EXPANDED years ("+10000-01-01", "-0001-01-01"), which the
			// storage constraint rejects. Without this check the write reaches flush and fails
			// as a raw persistence error: the caller gets an opaque "Database error" instead of
			// a field-level message, and the server logs Postgres's DETAIL line, which contains
			// the whole support_data payload, the org uuid and the canonical purl. Reject it
			// here, where it is a bad request and nothing is logged.
			if (parsed.toString().length() != 10) {
				throw new RelizaException(field + " must be a plain ISO date (YYYY-MM-DD), got: " + value);
			}
			return parsed;
		} catch (DateTimeParseException dtpe) {
			throw new RelizaException(field + " must be an ISO date (YYYY-MM-DD), got: " + value);
		}
	}

	@DgsData(parentType = "ReleaseSbomComponent", field = "component")
	public Map<String, Object> getComponent(DgsDataFetchingEnvironment dfe) {
		ReleaseGraphContext ctx = dfe.getLocalContext();
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (componentUuid == null) return null;
		if (ctx != null) {
			SbomComponent sc = ctx.componentByUuid().get(componentUuid);
			if (sc == null) return null;
			return toComponentDto(sc, ctx.supportByComponentUuid().get(componentUuid),
					ctx.deviceLifecycle(), ctx.asserterNames(), ctx.overlayByKey().get(sc.getCanonicalPurl()),
					ctx.ruleOverlayByKey().get(sc.getCanonicalPurl()));
		}
		// Defensive fallback if this resolver is reached outside the top-level
		// query path (no localContext); behaves like the original single-row
		// fetch, so direct callers keep working. No release context here, so the
		// device support window is unavailable -> deviceSupportRisk resolves to UNKNOWN.
		return sbomComponentService.getSbomComponent(componentUuid)
				.map(sc -> componentDtoOf(sc, sbomComponentService.findSupportByComponentIds(sc.getOrg(),
						Set.of(componentUuid)).get(componentUuid)))
				.orElse(null);
	}

	/**
	 * One component outside a release graph, with its overlay: no device, so deviceSupportRisk resolves to
	 * UNKNOWN. Public for {@link SbomComponentOverlayDataFetcher}, through this bean's proxy.
	 */
	public Map<String, Object> componentDtoOf(SbomComponent sc, SupportData support) {
		OverlayRows overlays = overlaysOf(sc.getOrg(), List.of(sc));
		return toComponentDto(sc, support, null,
				asserterNames(null == support ? List.of() : List.of(support), overlays.manual().values()),
				overlays.manual().get(sc.getCanonicalPurl()), overlays.rule().get(sc.getCanonicalPurl()));
	}

	/** Display names of the overlays' asserters. Public for {@link SbomComponentOverlayDataFetcher}. */
	public Map<UUID, String> overlayAsserterNames(Collection<SbomComponentOverlay> overlays) {
		return asserterNames(List.of(), overlays);
	}

	/**
	 * The overlays of the components by key, one read (FDAW-15 3.7), each row in the map of its provenance
	 * (FDAW-20 3.5): V107's unique key allows one row per key and provenance, so whatever order the rows were
	 * written or read in, {@code overlay} is the MANUAL row and {@code ruleOverlay} the RULE row.
	 */
	private OverlayRows overlaysOf(UUID orgUuid, Collection<SbomComponent> components) {
		if (null == orgUuid || components.isEmpty()) return new OverlayRows(Map.of(), Map.of());
		List<String> keys = components.stream().map(SbomComponent::getCanonicalPurl).toList();
		Map<String, SbomComponentOverlay> manual = new HashMap<>();
		Map<String, SbomComponentOverlay> rule = new HashMap<>();
		for (SbomComponentOverlay o : sbomComponentOverlayRepository.findByOrgAndCanonicalPurlIn(orgUuid, keys)) {
			(OverlayProvenance.RULE == o.getProvenance() ? rule : manual).put(o.getCanonicalPurl(), o);
		}
		return new OverlayRows(manual, rule);
	}

	/**
	 * Forward edges (this component → its dependencies) read directly from the
	 * pre-built inverted index on the request's {@link ReleaseGraphContext} —
	 * O(1) instead of an O(N) scan of every release row per call.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "dependencies")
	public List<Map<String, Object>> getDependencies(DgsDataFetchingEnvironment dfe) {
		ReleaseGraphContext ctx = dfe.getLocalContext();
		if (ctx == null) return List.of();
		UUID sbomComponentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (sbomComponentUuid == null) return List.of();
		return ctx.forwardEdgesBySource().getOrDefault(sbomComponentUuid, List.of());
	}

	/**
	 * Reverse edges (components in the same release that depend on this one).
	 * Direct read of the row's {@code parents} jsonb; the source rows are
	 * resolved through the request-scoped {@code rowByComponentUuid} map so
	 * we don't reload every release row per call.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "dependedOnBy")
	public List<Map<String, Object>> getDependedOnBy(DgsDataFetchingEnvironment dfe) {
		ReleaseGraphContext ctx = dfe.getLocalContext();
		if (ctx == null) return List.of();
		List<Map<String, Object>> parents = extractParents(dfe.getSource());
		if (parents == null || parents.isEmpty()) return List.of();
		List<Map<String, Object>> out = new ArrayList<>();
		Set<UUID> seen = new HashSet<>();
		for (Map<String, Object> parentEntry : parents) {
			if (parentEntry == null) continue;
			UUID sourceUuid = parseUuid(parentEntry.get("sourceSbomComponentUuid"));
			if (sourceUuid == null || !seen.add(sourceUuid)) continue;
			ReleaseSbomComponent row = ctx.rowByComponentUuid().get(sourceUuid);
			if (row != null) out.add(toDto(row));
		}
		return out;
	}

	@DgsData(parentType = "ReleaseSbomDependency", field = "target")
	public Map<String, Object> getDependencyTarget(DgsDataFetchingEnvironment dfe) {
		ReleaseGraphContext ctx = dfe.getLocalContext();
		if (ctx == null) return null;
		UUID targetUuid = extractUuid(dfe.getSource(), "targetSbomComponentUuid");
		if (targetUuid == null) return null;
		ReleaseSbomComponent row = ctx.rowByComponentUuid().get(targetUuid);
		return row == null ? null : toDto(row);
	}

	/**
	 * Transitive {@code dependedOnBy} closure, deduped, in BFS order from the
	 * source row up. Walks the in-memory parent chain via the per-request
	 * {@link ReleaseGraphContext} — no DB calls, no row re-fetch. Cycle-safe
	 * via a visited set. Use to render multi-hop "upstream paths to root":
	 * the returned ancestors carry their own {@code dependedOnBy}, {@code
	 * component}, etc., so the UI can build path lists by walking one hop at
	 * a time over this bounded subgraph instead of fetching the whole release.
	 *
	 * <p>Cost: O(V + E) over the ancestor subgraph per call, in memory. For
	 * the single-component graph view this is fine. For a release-wide list,
	 * selecting this on every row is O(rows × subgraph) — don't do that.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "ancestors")
	public List<Map<String, Object>> getAncestors(DgsDataFetchingEnvironment dfe) {
		ReleaseGraphContext ctx = dfe.getLocalContext();
		if (ctx == null) return List.of();
		UUID startUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (startUuid == null) return List.of();

		Set<UUID> visited = new LinkedHashSet<>();
		Deque<UUID> queue = new ArrayDeque<>();
		queue.add(startUuid);
		while (!queue.isEmpty()) {
			UUID current = queue.poll();
			ReleaseSbomComponent row = ctx.rowByComponentUuid().get(current);
			if (row == null || row.getParents() == null) continue;
			for (Map<String, Object> parentEntry : row.getParents()) {
				if (parentEntry == null) continue;
				UUID parentUuid = parseUuid(parentEntry.get("sourceSbomComponentUuid"));
				if (parentUuid == null) continue;
				if (parentUuid.equals(startUuid)) continue;
				if (!visited.add(parentUuid)) continue;
				queue.add(parentUuid);
			}
		}

		List<Map<String, Object>> out = new ArrayList<>(visited.size());
		for (UUID u : visited) {
			ReleaseSbomComponent row = ctx.rowByComponentUuid().get(u);
			if (row != null) out.add(toDto(row));
		}
		return out;
	}

	/**
	 * The release's vulnerability findings on this component, in stored order. They carry
	 * a {@link MetricsContext} for the release, so their scores, fix and SBOM match resolve
	 * as under {@code Release.metrics}. Empty, not null, outside a release query.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "findings")
	public DataFetcherResult<List<VulnerabilityDto>> getFindings(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null) {
			return DataFetcherResult.<List<VulnerabilityDto>>newResult().data(List.of()).build();
		}
		SbomComponent component = ctx.componentByUuid().get(componentUuid);
		FindingSbomMatch match = FindingSbomMatch.matched(componentUuid, ctx.findings().canonicalPurlOf(componentUuid),
				component == null ? null : component.getLatestVersion(),
				component == null ? null : utcInstantOf(component.getLatestVersionChecked()));
		return DataFetcherResult.<List<VulnerabilityDto>>newResult()
				.data(ctx.findings().of(componentUuid))
				.localContext(MetricsContext.ofComponent(ctx.org(), ctx.releaseUuid(), match))
				.build();
	}

	/**
	 * The row's safety (SAFE-70 d1, d2): its package's state, levels and pending marker from the request's
	 * safety memo. Null outside a release component query, and on every row for a caller without Finding
	 * Analysis read on the release (d6), whatever the row holds.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "safety")
	public Map<String, Object> getSafety(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null || ctx.facts() == null) {
			return null;
		}
		RowSafety rs = ctx.facts().forComponent(componentUuid, ctx.componentByUuid().get(componentUuid));
		if (null == rs) return null;
		List<Map<String, Object>> levels = new ArrayList<>(rs.levels().size());
		for (Level l : rs.levels()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("schemeKey", l.schemeKey());
			m.put("level", l.level());
			m.put("levelRank", l.levelRank());
			m.put("issuerClass", null == l.issuerClass() ? null : l.issuerClass().name());
			levels.add(m);
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("state", rs.state().name());
		out.put("levels", levels);
		out.put("pending", rs.pending());
		return out;
	}

	/**
	 * Why the page's row safety may leave out levels: the view's incomplete reasons (SAFE-70 3.2). Null without a
	 * release context and for a caller without Finding Analysis read on the release.
	 */
	@DgsData(parentType = "ReleaseSbomComponentsPage", field = "safetyIncompleteReasons")
	public List<String> getSafetyIncompleteReasons(DgsDataFetchingEnvironment dfe) {
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || ctx.facts() == null) return null;
		ReleasePurlSafetyLevels levels = ctx.facts().safety();
		if (null == levels) return null;
		return levels.incompleteReasons().stream().map(Enum::name).toList();
	}

	/**
	 * FDAW-266 3.2.1: what the release's own merged document states for this component, before the overlay seam:
	 * the distinct licences, supplier names and descriptions of the nodes that resolve to its row, as the overlay
	 * injector resolves them. Gated by the parent query (RELEASE READ on the release) and read from that release's
	 * document only, once per request. Empty lists when no node resolves to the row or its nodes state none; null
	 * outside the release component queries, and when the document read failed.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "documentValues")
	public Map<String, Object> getDocumentValues(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null
				|| ctx.documentValues() == null) {
			return null;
		}
		Map<String, ComponentDocumentValues> byKey = ctx.documentValues().get();
		if (byKey == null) return null;
		SbomComponent component = ctx.componentByUuid().get(componentUuid);
		ComponentDocumentValues values = component == null || component.getCanonicalPurl() == null ? null
				: byKey.get(component.getCanonicalPurl());
		return (values == null ? ComponentDocumentValues.NONE : values).toDto();
	}

	/**
	 * {@code riskSummary} of this component's findings, as {@code DependencyTrackMetrics}
	 * has it for the release's. Null outside a release query and when a record read failed.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "riskSummary")
	public CompletionStage<RiskSummary> getRiskSummary(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null || ctx.org() == null) {
			return CompletableFuture.completedFuture(null);
		}
		List<VulnerabilityDto> rows = ctx.findings().of(componentUuid);
		return VulnerabilityScoreDataFetcher.openRecords(dfe, ctx.org(), rows)
				.thenApply(byId -> byId == null ? null : RiskSummaryCalculator.computeOfRows(rows, byId));
	}

	/**
	 * {@code fixTargets} of this component's findings, as {@code DependencyTrackMetrics}
	 * has them for the release's, from the same per-request placement budget. Null outside
	 * a release query and when a record read failed.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "fixTargets")
	public CompletionStage<List<ComponentFixTargets>> getFixTargets(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null || ctx.org() == null) {
			return CompletableFuture.completedFuture(null);
		}
		return VulnerabilityScoreDataFetcher.fixTargets(dfe, ctx.org(), ctx.findings().of(componentUuid));
	}

	/**
	 * Which of this component's findings its latest version fixes ({@link LatestFixVerdict#FIXES}).
	 * Null when the component has no latest version, outside a release query, and when a
	 * record read failed; empty when the latest version fixes none of them.
	 */
	@DgsData(parentType = "ReleaseSbomComponent", field = "latestFixes")
	public CompletionStage<List<String>> getLatestFixes(DgsDataFetchingEnvironment dfe) {
		UUID componentUuid = extractUuid(dfe.getSource(), "sbomComponentUuid");
		if (!(dfe.getLocalContext() instanceof ReleaseGraphContext ctx) || componentUuid == null || ctx.org() == null) {
			return CompletableFuture.completedFuture(null);
		}
		SbomComponent component = ctx.componentByUuid().get(componentUuid);
		String latest = component == null ? null : component.getLatestVersion();
		if (latest == null) return CompletableFuture.completedFuture(null);
		List<VulnerabilityDto> rows = ctx.findings().of(componentUuid);
		List<String> ids = rows.stream().map(VulnerabilityDto::vulnId).filter(Objects::nonNull).distinct().toList();
		if (ids.isEmpty()) return CompletableFuture.completedFuture(List.of());
		List<VulnRecordKey> keys = ids.stream().map(id -> new VulnRecordKey(ctx.org(), id)).toList();
		DataLoader<VulnRecordKey, VulnRecordLookup> records = dfe.getDataLoader(VulnerabilityRecordDataLoader.NAME);
		return records.loadMany(keys).thenApply(loaded -> {
			Map<String, List<AffectedRange>> rangesById = new HashMap<>();
			for (int i = 0; i < keys.size(); i++) {
				if (loaded.get(i).failed()) return null;
				rangesById.put(ids.get(i), loaded.get(i).data().map(VulnerabilityRecordData::getAffectedRanges).orElse(List.of()));
			}
			// each finding placed at its own purl: one component's rows can differ in spelling
			List<String> fixed = new ArrayList<>();
			for (VulnerabilityDto row : rows) {
				if (row.vulnId() == null || fixed.contains(row.vulnId())) continue;
				if (FixTargetResolver.fixedAt(row.purl(), row.vulnId(), rangesById.get(row.vulnId()), latest) == LatestFixVerdict.FIXES) {
					fixed.add(row.vulnId());
				}
			}
			return fixed;
		});
	}

	/**
	 * Whether the latest version of the finding's SBOM component fixes the finding
	 * ({@link FixTargetResolver#fixedAt}). Null when the finding matched no component, the
	 * component has no latest version, and when a read failed.
	 */
	@DgsData(parentType = "Vulnerability", field = "latestFix")
	public CompletionStage<LatestFixVerdict> getLatestFix(DgsDataFetchingEnvironment dfe) {
		VulnerabilityDto vuln = dfe.getSource();
		if (vuln == null || vuln.vulnId() == null || !(dfe.getLocalContext() instanceof MetricsContext ctx)
				|| ctx.org() == null) {
			return CompletableFuture.completedFuture(null);
		}
		return getSbomMatch(dfe).thenCompose(match -> {
			if (match == null || match.latestVersion() == null) return CompletableFuture.completedFuture(null);
			DataLoader<VulnRecordKey, VulnRecordLookup> records = dfe.getDataLoader(VulnerabilityRecordDataLoader.NAME);
			return records.load(new VulnRecordKey(ctx.org(), vuln.vulnId())).thenApply(lookup -> lookup.failed() ? null
					: FixTargetResolver.fixedAt(vuln.purl(), vuln.vulnId(),
							lookup.data().map(VulnerabilityRecordData::getAffectedRanges).orElse(List.of()), match.latestVersion()));
		});
	}

	/**
	 * The release SBOM component a finding's purl names, or why none does. The whole
	 * release's inventory, one read per release per request whatever the number of
	 * findings; under {@code ReleaseSbomComponent.findings} the row the finding was listed
	 * under, with no read. Null when the finding was not reached through a release (an
	 * artifact's findings belong to no one release) and when the inventory read failed.
	 */
	@DgsData(parentType = "Vulnerability", field = "sbomMatch")
	public CompletionStage<FindingSbomMatch> getSbomMatch(DgsDataFetchingEnvironment dfe) {
		VulnerabilityDto vuln = dfe.getSource();
		if (vuln == null || !(dfe.getLocalContext() instanceof MetricsContext ctx) || ctx.release() == null) {
			return CompletableFuture.completedFuture(null);
		}
		if (ctx.componentMatch() != null) return CompletableFuture.completedFuture(ctx.componentMatch());
		DataLoader<UUID, InventoryLookup> loader = dfe.getDataLoader(ReleaseInventoryDataLoader.NAME);
		return loader.load(ctx.release())
				.thenApply(lookup -> lookup.failed() ? null : lookup.inventory().match(vuln.purl()));
	}

	/**
	 * RFC-3339 UTC instant with a trailing Z, never ZonedDateTime.toString(); null for null.
	 * Formats latestVersionChecked as SbomComponentRepository.CANONICAL_PURL_ROW_COLUMNS does
	 * in SQL for the same fields: keep the two in step.
	 */
	private static String utcInstantOf(ZonedDateTime zdt) {
		return zdt == null ? null : zdt.toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
	}

	private static Map<String, Object> toDto(ReleaseSbomComponent row) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("uuid", row.getUuid());
		dto.put("releaseUuid", row.getReleaseUuid());
		dto.put("sbomComponentUuid", row.getSbomComponentUuid());
		dto.put("artifactParticipations", row.getArtifactParticipations());
		dto.put("parents", row.getParents());
		dto.put("createdDate", row.getCreatedDate());
		dto.put("lastUpdatedDate", row.getLastUpdatedDate());
		return dto;
	}

	/**
	 * Package-private, not private, so {@code SbomComponentSupportStatusTest} can exercise THIS
	 * method rather than a reimplementation of it. The withdrawn-status defect it guards was a
	 * one-line omission inside this body; a test that rebuilt the derivation would have carried
	 * the same omission and passed.
	 */
	static Map<String, Object> toComponentDto(SbomComponent sc,
			SupportData support, DeviceLifecycle device) {
		return toComponentDto(sc, support, device, Map.of());
	}

	/** As below, without an overlay. */
	static Map<String, Object> toComponentDto(SbomComponent sc,
			SupportData support, DeviceLifecycle device, Map<UUID, String> asserterNames) {
		return toComponentDto(sc, support, device, asserterNames, null, null);
	}

	/**
	 * As above, with the asserters' display names: {@code assertedByName} of the level and of the
	 * end-of-support justified unknown (FDAW-14 3.7, 3.8), from a map resolved once per distinct user, and
	 * the component's MANUAL overlay (FDAW-15 3.7) and its RULE overlay (FDAW-20 3.5), each null when no
	 * such row exists.
	 */
	static Map<String, Object> toComponentDto(SbomComponent sc, SupportData support, DeviceLifecycle device,
			Map<UUID, String> asserterNames, SbomComponentOverlay overlay, SbomComponentOverlay ruleOverlay) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("overlay", toOverlayDto(overlay, asserterNames));
		dto.put("ruleOverlay", toOverlayDto(ruleOverlay, asserterNames));
		dto.put("uuid", sc.getUuid());
		dto.put("canonicalPurl", sc.getCanonicalPurl());
		dto.put("latestVersion", sc.getLatestVersion());
		dto.put("latestVersionChecked", utcInstantOf(sc.getLatestVersionChecked()));
		Map<String, Object> rd = sc.getRecordData();
		if (rd != null) {
			dto.put("type", rd.get("type"));
			dto.put("group", rd.get("group"));
			dto.put("name", rd.get("name"));
			dto.put("version", rd.get("version"));
			dto.put("isRoot", Boolean.TRUE.equals(rd.get("isRoot")));
		} else {
			dto.put("isRoot", false);
		}
		Map<SupportMilestoneType, SupportMilestoneFact> milestones =
				support == null ? Map.of() : support.milestones();
		// Support disclosure. Dates + provenance live inside the attestation's JSONB (see
		// SupportData). Dates emitted as ISO-8601 (YYYY-MM-DD); instants as stored, which is
		// already UTC RFC-3339 with a trailing Z, never ZonedDateTime.toString().
		SupportMilestoneFact eogsM = milestones.get(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT);
		SupportMilestoneFact eosM = milestones.get(SupportMilestoneType.END_OF_SUPPORT);
		SupportMilestoneFact eolM = milestones.get(SupportMilestoneType.END_OF_LIFE);
		LocalDate endOfGuaranteedSupport = eogsM == null ? null : eogsM.dateValue();
		LocalDate endOfSupport = eosM == null ? null : eosM.dateValue();
		LocalDate endOfLife = eolM == null ? null : eolM.dateValue();
		// Dates only, and end-of-life is not among them: since D5 it means end of SALE, which
		// is not a support state. derive() no longer takes a source either -- see D5.
		//
		// A WITHDRAWN attestation derives NOTHING. Its milestone dates are still on the row --
		// withdrawal supersedes, it does not erase -- so deriving from them served a live
		// "End of support" status for a claim the manufacturer had taken back, and the list
		// rendered it as a current fact. An operator running the walkthrough saw exactly that
		// (board t20260909-061338-23148), beside the same component that the Not-disclosed
		// filter correctly counted as unattested: two surfaces of one screen disagreeing about
		// whether a claim exists.
		//
		// UNKNOWN, and it is the accurate word: we hold no live assertion about this
		// component's support state. attestationState travels beside it so a client can say
		// WITHDRAWN specifically rather than just "not assessed" -- the two are different
		// facts and the row is the evidence of the first.
		//
		// This matches what the EXPORT has always done: SupportBomInjector skips a WITHDRAWN
		// row entirely. The list was the surface that disagreed with the served document.
		// ONE flag, read by BOTH derived verdicts below. The first revision of this fix set only
		// supportStatus and left deviceSupportRisk deriving from the same retracted dates, so a
		// withdrawn row rendered a neutral "Withdrawn" chip beside a red "EOS before device"
		// tag -- half-closing the very list-vs-document divergence it was written to close.
		// Anything DERIVED from a retracted claim has to go with the claim.
		boolean withdrawn = support != null && SupportState.WITHDRAWN == support.state();
		SupportStatus supportStatus = withdrawn
				? SupportStatus.UNKNOWN
				: SupportStatus.derive(endOfGuaranteedSupport, endOfSupport, LocalDate.now(ZoneOffset.UTC));
		// TWO SEPARATE FIELDS, NEVER RECONCILED. supportStatus is what the DATES entail;
		// attestedLevelOfSupport is what a HUMAN claimed about upstream maintenance. When they
		// disagree, the client shows both and a reviewer judges -- collapsing them here would
		// discard exactly the signal that makes the disagreement worth surfacing.
		dto.put("supportStatus", supportStatus.name());
		dto.put("attestedLevelOfSupport", support == null || support.levelOfSupport() == null
				? null : support.levelOfSupport().name());
		// The wire form FDA and CycloneDX PR #186 expect, alongside the enum name the UI
		// binds to. Serving only the name would make every consumer re-map it.
		dto.put("attestedLevelOfSupportText", support == null || support.levelOfSupport() == null
				? null : support.levelOfSupport().getWireValue());
		// A level is never served bare: assessedAt and the attester travel with it so a
		// consumer can weigh the claim's age instead of trusting it indefinitely.
		dto.put("assessedAt", support == null ? null : support.assessedAt());
		dto.put("assertedBy", support == null ? null : support.assertedBy());
		dto.put("assertedByName", support == null || support.assertedBy() == null ? null
				: asserterNames.get(support.assertedBy()));
		// The level's own provenance (who wrote the assessment), which the addendum's Source column reads;
		// supportSource below is the END_OF_SUPPORT milestone's, a different fact.
		dto.put("assessmentSource", support == null || support.assessmentSource() == null ? null
				: support.assessmentSource().name());
		dto.put("supportBulkAct", support == null ? null : support.bulkAct());
		// FDAW-21 3.4: the SUPPORT rule whose pass wrote the level, with the name it had then (the addendum Source cell).
		dto.put("supportRule", support == null || support.rule() == null ? null : toRuleRefDto(support.rule()));
		dto.put("endOfSupportUnknown", support == null ? null
				: toUnknownDto(support.endOfSupportUnknown(), JustifiedUnknownField.END_OF_SUPPORT, asserterNames));
		dto.put("justification", support == null ? null : support.justification());
		dto.put("attestationState", support == null ? null : support.state().name());
		dto.put("endOfGuaranteedSupportDate", endOfGuaranteedSupport == null ? null : endOfGuaranteedSupport.toString());
		dto.put("endOfSupportDate", endOfSupport == null ? null : endOfSupport.toString());
		dto.put("endOfLifeDate", endOfLife == null ? null : endOfLife.toString());
		// Back-compat for the pre-milestone flat fields (PR2a export / PR3 UI): these mean
		// "the END_OF_SUPPORT milestone's own provenance," not a component-wide value.
		dto.put("supportSource", eosM == null || eosM.source() == null ? null : eosM.source().name());
		dto.put("supportLastAssessed", eosM == null ? null : eosM.lastAssessed());
		dto.put("supportNotes", eosM == null ? null : eosM.notes());
		dto.put("supportParty", support == null || support.party() == null ? null : support.party().name());
		dto.put("supportMilestones", milestones.entrySet().stream()
				.map(e -> toMilestoneDto(e.getKey(), e.getValue()))
				.toList());
		// DeviceSupportRisk is DERIVED (never stored) from the component's dates + the enclosing
		// device's support window. Emitted as the full enum ALWAYS on this API surface (incl.
		// UNKNOWN) -- e.g. org-scoped reads with no release context (device == null) resolve to
		// UNKNOWN. The device axis compares END-OF-SUPPORT only: EOGS is out of scope, and
		// since D5 end-of-life is too.
		// UNKNOWN for a withdrawn row, for the same reason supportStatus is: the date it would
		// be measured against has been retracted, and the served export omits the component
		// entirely (SupportBomInjector skips WITHDRAWN). A red "outlived by this device" verdict
		// on a claim the manufacturer took back is a disclosure the document does not make.
		dto.put("deviceSupportRisk", withdrawn
				? DeviceSupportRisk.UNKNOWN.name()
				: DeviceSupportRisk.derive(endOfSupport, device).name());
		return dto;
	}

	/** The wire {@code SbomComponentOverlay}, or null. */
	static Map<String, Object> toOverlayDto(SbomComponentOverlay o, Map<UUID, String> asserterNames) {
		if (null == o) return null;
		SbomComponentOverlayData d = o.getRecordData();
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("uuid", o.getUuid());
		dto.put("kind", o.getKind().name());
		dto.put("provenance", o.getProvenance().name());
		dto.put("supplier", d.supplier());
		dto.put("licence", d.licence());
		dto.put("description", d.description());
		dto.put("origin", d.origin());
		dto.put("name", d.name());
		dto.put("version", d.version());
		dto.put("revision", o.getRevision());
		dto.put("assertedBy", d.assertedBy());
		dto.put("assertedByName", null == d.assertedBy() ? null : asserterNames.get(d.assertedBy()));
		dto.put("assertedAt", d.assertedAt());
		dto.put("supplierBulkAct", d.supplierBulkAct());
		dto.put("classification", null == d.classification() ? null : d.classification().name());
		dto.put("rules", null == d.rules() ? null : d.rules().stream().map(SbomComponentDataFetcher::toRuleRefDto)
				.toList());
		return dto;
	}

	/** The wire {@code OverlayRuleRef}. */
	static Map<String, Object> toRuleRefDto(OverlayRuleRef r) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("field", r.field().name());
		dto.put("rule", r.rule());
		dto.put("version", r.version());
		dto.put("name", r.name());
		return dto;
	}

	/** The wire {@code JustifiedUnknown}, or null. */
	static Map<String, Object> toUnknownDto(JustifiedUnknown u, JustifiedUnknownField field,
			Map<UUID, String> asserterNames) {
		if (null == u) return null;
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("field", field.name());
		dto.put("code", null == u.code() ? null : u.code().name());
		dto.put("text", u.text());
		dto.put("bulkAct", u.bulkAct());
		dto.put("assertedBy", u.assertedBy());
		dto.put("assertedByName", null == u.assertedBy() ? null : asserterNames.get(u.assertedBy()));
		dto.put("assertedAt", u.assertedAt());
		return dto;
	}

	/**
	 * Display names of every asserter of the level and of the end-of-support unknown among
	 * {@code supports} and of the last write of {@code overlays}, one lookup per distinct user; an
	 * unresolvable user is absent (the {@code declarationContext} rule: never throws).
	 */
	private Map<UUID, String> asserterNames(Collection<SupportData> supports, Collection<SbomComponentOverlay> overlays) {
		Set<UUID> users = new HashSet<>();
		for (SbomComponentOverlay o : overlays) {
			if (null != o.getRecordData().assertedBy()) users.add(o.getRecordData().assertedBy());
		}
		for (SupportData sd : supports) {
			if (null == sd) continue;
			if (null != sd.assertedBy()) users.add(sd.assertedBy());
			JustifiedUnknown u = sd.endOfSupportUnknown();
			if (null != u && null != u.assertedBy()) users.add(u.assertedBy());
		}
		Map<UUID, String> names = new HashMap<>();
		for (UUID user : users) {
			try {
				userService.getUserData(user).map(UserData::getName).ifPresent(n -> names.put(user, n));
			} catch (RuntimeException e) {
				log.warn("Could not resolve the display name of asserter {}: {}", user, e.getMessage());
			}
		}
		return names;
	}

	private static Map<String, Object> toMilestoneDto(SupportMilestoneType type, SupportMilestoneFact m) {
		Map<String, Object> dto = new LinkedHashMap<>();
		dto.put("milestoneType", type.name());
		dto.put("date", m.date());
		dto.put("source", m.source() == null ? null : m.source().name());
		dto.put("lastAssessed", m.lastAssessed());
		dto.put("assertedBy", m.assertedBy());
		dto.put("notes", m.notes());
		return dto;
	}

	/**
	 * Parse the caller-supplied assessment instant. Accepts any RFC-3339 offset form and
	 * normalises to UTC. Null/blank means "not supplied" (the service uses now); anything
	 * else that will not parse is an error, never a silent fallback to now -- quietly
	 * substituting the wrong date is how an attestation stops being evidence.
	 * A value that parses but has no UTC instant (the OffsetDateTime range ends) is refused
	 * the same way (FDAW-183 T-1).
	 */
	static ZonedDateTime parseAssessedAt(String value) throws RelizaException {
		if (value == null || value.isBlank()) return null;
		try {
			return OffsetDateTime.parse(value).atZoneSameInstant(ZoneOffset.UTC);
		} catch (DateTimeException dte) {
			throw new RelizaException("assessedAt must be an RFC-3339 instant, got: " + value);
		}
	}

	private static UUID parseUuid(Object value) {
		if (value == null) return null;
		if (value instanceof UUID u) return u;
		if (value instanceof String s && !s.isBlank()) {
			try {
				return UUID.fromString(s);
			} catch (IllegalArgumentException iae) {
				return null;
			}
		}
		return null;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> extractParents(Object source) {
		if (source instanceof Map<?, ?> map) {
			Object v = ((Map<String, Object>) map).get("parents");
			if (v instanceof List<?> list) return (List<Map<String, Object>>) list;
		}
		return null;
	}

	@SuppressWarnings("unchecked")
	private static UUID extractUuid(Object source, String key) {
		if (source == null) return null;
		if (source instanceof Map<?, ?> map) {
			Object v = ((Map<String, Object>) map).get(key);
			if (v instanceof UUID u) return u;
			if (v instanceof String s && !s.isBlank()) {
				try {
					return UUID.fromString(s);
				} catch (IllegalArgumentException iae) {
					return null;
				}
			}
		}
		return null;
	}
}
