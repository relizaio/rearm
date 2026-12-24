/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyPackageState;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextService.ReleaseLevels;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextViewPolicy.LevelSummary;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * The release view of safety levels (SAFE-4 architecture 3.5.2): the release's own view and, for a
 * product release, the own view of every release of its dependency unwind, each resolved exactly as
 * that release's own Safety Context tab resolves it ({@link SafetyContextService#appliedFor}).
 * A constituent other than the viewed release contributes rows only when the caller may read its
 * Finding Analysis; otherwise it is counted and nothing else of it reaches the view. At most
 * {@link #MAX_VIEW_RELEASES} releases are evaluated per view.
 */
@Service
public class SafetyContextReleaseViewService {

	/** Releases evaluated per view, the viewed release included (d13). */
	public static final int MAX_VIEW_RELEASES = 200;

	/** Why a view is not complete; listed in this order. */
	public enum SafetyViewIncompleteReason {
		/** A constituent the caller may not read was left out (counted). */
		HIDDEN_RELEASES,
		/** Constituents beyond the evaluation cap were not evaluated. */
		CONSTITUENT_CAP,
		/** A visible constituent's inventory has an SBOM reconcile queued. */
		INVENTORY_PENDING,
		/** A visible constituent's SBOM includes a BOM document ReARM stored but could not analyse (SAFE-36). */
		INVENTORY_NOT_ANALYSABLE,
		/** A visible constituent's exact read reached its cap (no carried rows computed). */
		READ_CAP
	}

	/**
	 * One view. {@code rows} is the requested page of the visible rows; {@code summary} is computed
	 * over all visible shown rows, not the page. {@code inventoryComponentCount} and
	 * {@code undeclaredComponentCount} count packages over the visible, evaluated constituents that are
	 * not product releases (SAFE-56 architecture 3.1); both are null when READ_CAP is listed or when one
	 * of those constituents has its SBOM reconcile queued. {@code selfComponentCount} counts the keys of
	 * {@code inventoryComponentCount} that are a counting release's own SBOM main component (SAFE-69 d2,
	 * {@link SbomComponentService#ownRootCanonicalPurls}), and {@code selfUndeclaredComponentCount} those
	 * of them counted in {@code undeclaredComponentCount}; both are null exactly when the counts are.
	 * {@code releaseCreatedAt} is the viewed release's creation instant (RFC 3339, UTC), null when it
	 * has none.
	 */
	public record ReleaseView(UUID release, boolean productView, List<ViewRow> rows, int totalRows,
			List<LevelSummary> summary, int constituentReleaseCount, int evaluatedReleaseCount, int hiddenReleaseCount,
			int hiddenLevelCount, int pendingInventoryReleaseCount, int notAnalysableInventoryReleaseCount,
			List<SafetyViewIncompleteReason> incompleteReasons, Integer inventoryComponentCount,
			Integer undeclaredComponentCount, Integer selfComponentCount, Integer selfUndeclaredComponentCount,
			String releaseCreatedAt) {

		public boolean complete() {
			return incompleteReasons.isEmpty();
		}
	}

	/**
	 * One shown row of a {@link FullView} with the purl it is shown for: {@code shownForPurl} on a
	 * carried row, else the record's {@code componentPurl}, both through
	 * {@link SafetyContextService#canonicalOrSelf} (SAFE-73 architecture 3.2).
	 */
	public record ShownRow(ViewRow row, String purl) {}

	/**
	 * One entry of the constituent list of a view, in its order: whether it was evaluated (within the
	 * cap), whether the caller may read its rows, and, for an evaluated and visible entry, the reasons
	 * that concern it alone (INVENTORY_PENDING, INVENTORY_NOT_ANALYSABLE, READ_CAP); empty otherwise.
	 */
	public record ConstituentStatus(UUID component, UUID release, boolean evaluated, boolean visible,
			List<SafetyViewIncompleteReason> reasons) {}

	/**
	 * The view of {@link #fullView}: {@code view} as {@link #view} computes it with superseded rows
	 * excluded, its {@code rows} unpaged; {@code rows} every shown row with its purl; one
	 * {@code constituents} entry per constituent; {@code packageStates} the verdict of each package key
	 * the view's package count covers (SAFE-70 d15), unmodifiable, a key absent meaning NOT_COUNTED.
	 */
	public record FullView(ReleaseView view, List<ShownRow> rows, List<ConstituentStatus> constituents,
			Map<String, SafetyPackageState> packageStates) {}

	/** What one computation of a view yields before paging. */
	private record Computed(ReleaseView view, List<ViewRow> rows, List<ConstituentStatus> constituents,
			Map<String, SafetyPackageState> packageStates) {}

	@Autowired private SafetyContextService safetyContextService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private SbomComponentService sbomComponentService;

	/**
	 * The view of {@code r} for a caller whose Finding Analysis read is {@code canSeeRows}. The
	 * caller has already passed Finding Analysis read on {@code r} itself.
	 */
	public ReleaseView view(UUID org, ReleaseData r, ReleaseReadability canSeeRows, boolean includeSuperseded,
			int limit, int offset) {
		return view(org, r, canSeeRows, includeSuperseded, limit, offset, MAX_VIEW_RELEASES);
	}

	/** {@link #view} with the evaluation cap given, so tests can use a small one. */
	ReleaseView view(UUID org, ReleaseData r, ReleaseReadability canSeeRows, boolean includeSuperseded,
			int limit, int offset, int cap) {
		Computed c = compute(org, r, canSeeRows, includeSuperseded, cap);
		ReleaseView v = c.view();
		return new ReleaseView(v.release(), v.productView(), SafetyContextService.paged(c.rows(), limit, offset),
			v.totalRows(), v.summary(), v.constituentReleaseCount(), v.evaluatedReleaseCount(), v.hiddenReleaseCount(),
			v.hiddenLevelCount(), v.pendingInventoryReleaseCount(), v.notAnalysableInventoryReleaseCount(),
			v.incompleteReasons(), v.inventoryComponentCount(), v.undeclaredComponentCount(), v.selfComponentCount(),
			v.selfUndeclaredComponentCount(), v.releaseCreatedAt());
	}

	/**
	 * The view of {@code r} without paging, superseded rows excluded, with every shown row and its
	 * purl and the status of every constituent (SAFE-73 architecture 3.2). The caller has already
	 * passed Finding Analysis read on {@code r} itself.
	 */
	public FullView fullView(UUID org, ReleaseData r, ReleaseReadability canSeeRows) {
		return fullView(org, r, canSeeRows, MAX_VIEW_RELEASES);
	}

	/** {@link #fullView} with the evaluation cap given, so tests can use a small one. */
	FullView fullView(UUID org, ReleaseData r, ReleaseReadability canSeeRows, int cap) {
		Computed c = compute(org, r, canSeeRows, false, cap);
		List<ShownRow> shown = new ArrayList<>();
		for (ViewRow row : c.rows()) {
			if (!row.shown()) continue;
			AppliedLevel level = row.level();
			String purl = level.carried() ? level.shownForPurl() : level.record().getComponentPurl();
			shown.add(new ShownRow(row, SafetyContextService.canonicalOrSelf(purl)));
		}
		return new FullView(c.view(), List.copyOf(shown), c.constituents(), c.packageStates());
	}

	/** The view with every row (not paged), and the status of each constituent. */
	private Computed compute(UUID org, ReleaseData r, ReleaseReadability canSeeRows, boolean includeSuperseded,
			int cap) {
		Map<UUID, Optional<ComponentData>> components = new HashMap<>();
		boolean productView = component(components, r.getComponent())
			.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false);
		List<ReleaseData> constituents = new ArrayList<>();
		constituents.add(r);
		if (productView) {
			List<ReleaseData> deps = new ArrayList<>();
			for (ReleaseData dep : sharedReleaseService.unwindReleaseDependencies(r)) {
				if (!r.getUuid().equals(dep.getUuid())) deps.add(dep);
			}
			deps.sort(Comparator.comparing((ReleaseData d) -> sortName(components, d.getComponent()))
				.thenComparing(d -> uuidString(d.getComponent()))
				.thenComparing(d -> d.getVersion() == null ? "" : d.getVersion())
				.thenComparing(d -> uuidString(d.getUuid())));
			constituents.addAll(deps);
		}

		EnumSet<SafetyViewIncompleteReason> reasons = EnumSet.noneOf(SafetyViewIncompleteReason.class);
		int evaluated = Math.min(cap, constituents.size());
		if (constituents.size() > evaluated) reasons.add(SafetyViewIncompleteReason.CONSTITUENT_CAP);

		List<ViewRow> rows = new ArrayList<>();
		Set<UUID> hiddenRecords = new HashSet<>();
		Set<UUID> visibleRecords = new HashSet<>();
		int hiddenReleases = 0;
		int pendingInventory = 0;
		int notAnalysableInventory = 0;
		// Package key (canonical purl) -> undeclared in at least one counting constituent that holds it.
		Map<String, Boolean> undeclaredByPackage = new HashMap<>();
		// SAFE-70 d15: package key -> the verdict over the same counting constituents.
		Map<String, SafetyPackageState> packageStates = new HashMap<>();
		// SAFE-69 d2: canonical purls of the counting releases' own SBOM main components.
		Set<String> selfKeys = new HashSet<>();
		boolean countPending = false;
		List<ConstituentStatus> statuses = new ArrayList<>();
		for (int i = 0; i < evaluated; i++) {
			ReleaseData n = constituents.get(i);
			boolean visible = i == 0 || canSeeRows.covers(n);
			ReleaseLevels levels = safetyContextService.appliedFor(org, n, includeSuperseded);
			EnumSet<SafetyViewIncompleteReason> own = EnumSet.noneOf(SafetyViewIncompleteReason.class);
			if (visible) {
				String name = component(components, n.getComponent()).map(ComponentData::getName).orElse(null);
				for (AppliedLevel level : levels.levels()) {
					ViewRow row = new ViewRow(n, name, level);
					rows.add(row);
					if (row.shown()) visibleRecords.add(level.record().getUuid());
				}
				if (levels.readCapReached()) own.add(SafetyViewIncompleteReason.READ_CAP);
				if (levels.inventoryPending()) {
					pendingInventory++;
					own.add(SafetyViewIncompleteReason.INVENTORY_PENDING);
				}
				// SAFE-36: a hidden constituent adds nothing as a constituent; a product's own count
				// is its unwind's sum, as for INVENTORY_PENDING.
				if (levels.notAnalysableBomCount() > 0) {
					notAnalysableInventory++;
					own.add(SafetyViewIncompleteReason.INVENTORY_NOT_ANALYSABLE);
				}
				reasons.addAll(own);
				// SAFE-56: a product release's inventory is its whole unwind, hidden releases included,
				// so every product constituent (the viewed one and nested ones) adds nothing to the count.
				boolean product = component(components, n.getComponent())
					.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false);
				if (!product) {
					countPackages(levels, undeclaredByPackage);
					statePackages(levels, packageStates);
					if (levels.inventoryPending()) countPending = true;
					for (String p : sbomComponentService.ownRootCanonicalPurls(levels.inventoryOrg(),
							levels.inventoryCanonicalArtifacts())) {
						selfKeys.add(SafetyContextService.canonicalOrSelf(p));
					}
				}
			} else {
				hiddenReleases++;
				reasons.add(SafetyViewIncompleteReason.HIDDEN_RELEASES);
				for (AppliedLevel level : levels.levels()) {
					if (level.record().getStatus() == RecordStatus.ACTIVE) {
						hiddenRecords.add(level.record().getUuid());
					}
				}
			}
			statuses.add(new ConstituentStatus(n.getComponent(), n.getUuid(), true, visible, List.copyOf(own)));
		}
		for (int i = evaluated; i < constituents.size(); i++) {
			ReleaseData n = constituents.get(i);
			statuses.add(new ConstituentStatus(n.getComponent(), n.getUuid(), false, i == 0 || canSeeRows.covers(n),
				List.of()));
		}
		hiddenRecords.removeAll(visibleRecords);

		// d11: on a view that is not a product the only constituent is the viewed release (i = 0).
		List<LevelSummary> summary = SafetyContextViewPolicy.summarize(rows, productView ? Set.of() : selfKeys);
		boolean countKnown = !countPending && !reasons.contains(SafetyViewIncompleteReason.READ_CAP);
		Integer inventoryCount = countKnown ? undeclaredByPackage.size() : null;
		Integer undeclaredCount = countKnown
			? (int) undeclaredByPackage.values().stream().filter(Boolean::booleanValue).count()
			: null;
		Integer selfCount = countKnown
			? (int) undeclaredByPackage.keySet().stream().filter(selfKeys::contains).count()
			: null;
		Integer selfUndeclaredCount = countKnown
			? (int) selfKeys.stream().filter(k -> Boolean.TRUE.equals(undeclaredByPackage.get(k))).count()
			: null;
		String createdAt = r.getCreatedDate() == null ? null : r.getCreatedDate().toInstant().toString();
		ReleaseView view = new ReleaseView(r.getUuid(), productView, List.copyOf(rows), rows.size(), summary,
			constituents.size(), evaluated, hiddenReleases, hiddenRecords.size(), pendingInventory, notAnalysableInventory,
			List.copyOf(reasons), inventoryCount, undeclaredCount, selfCount, selfUndeclaredCount, createdAt);
		return new Computed(view, rows, List.copyOf(statuses), Collections.unmodifiableMap(packageStates));
	}

	/** The component purls of the constituent's levels that are ACTIVE and not carried, as stored. */
	private static Set<String> coveredPurls(ReleaseLevels levels) {
		Set<String> covered = new HashSet<>();
		for (AppliedLevel level : levels.levels()) {
			if (level.carried() || level.record().getStatus() != RecordStatus.ACTIVE) continue;
			String purl = level.record().getComponentPurl();
			if (purl != null) covered.add(purl);
		}
		return covered;
	}

	/** Whether {@code covered} names the package by its inventory purl or by its canonical {@code key}. */
	private static boolean covers(Set<String> covered, String purl, String key) {
		return covered.contains(purl) || covered.contains(key);
	}

	/**
	 * Adds one counting constituent's packages to {@code undeclaredByPackage}: each inventory purl's
	 * canonical form, undeclared (true) unless a shown row of the constituent that is not carried names
	 * the purl in either form; a package undeclared in any constituent stays undeclared (SAFE-56 3.1).
	 */
	private static void countPackages(ReleaseLevels levels, Map<String, Boolean> undeclaredByPackage) {
		Set<String> covered = coveredPurls(levels);
		for (String p : levels.inventorySbomPurls()) {
			String key = SafetyContextService.canonicalOrSelf(p);
			boolean uncovered = !covers(covered, p, key);
			undeclaredByPackage.merge(key, uncovered, Boolean::logicalOr);
		}
	}

	/**
	 * Adds one counting constituent's verdicts to {@code states} (SAFE-70 d15): for each inventory purl, the
	 * key and the cover test the counts use ({@link #coveredPurls}, {@link #covers}); DECLARED when covered,
	 * else UNDECLARED when the constituent's exact read did not reach its cap, else NOT_COUNTED; merged by
	 * {@link #stronger}.
	 */
	static void statePackages(ReleaseLevels levels, Map<String, SafetyPackageState> states) {
		Set<String> covered = coveredPurls(levels);
		for (String p : levels.inventorySbomPurls()) {
			String key = SafetyContextService.canonicalOrSelf(p);
			SafetyPackageState verdict;
			if (covers(covered, p, key)) {
				verdict = SafetyPackageState.DECLARED;
			} else if (levels.readCapReached()) {
				verdict = SafetyPackageState.NOT_COUNTED;
			} else {
				verdict = SafetyPackageState.UNDECLARED;
			}
			states.merge(key, verdict, SafetyContextReleaseViewService::stronger);
		}
	}

	/** The verdict of two holders of one package: UNDECLARED beats NOT_COUNTED beats DECLARED (SAFE-70 d15). */
	static SafetyPackageState stronger(SafetyPackageState a, SafetyPackageState b) {
		return switch (a) {
			case UNDECLARED -> SafetyPackageState.UNDECLARED;
			case NOT_COUNTED -> switch (b) {
				case UNDECLARED -> SafetyPackageState.UNDECLARED;
				case NOT_COUNTED, DECLARED -> SafetyPackageState.NOT_COUNTED;
			};
			case DECLARED -> b;
		};
	}

	/** The component, read once per distinct uuid for the request. */
	private Optional<ComponentData> component(Map<UUID, Optional<ComponentData>> components, UUID uuid) {
		if (uuid == null) return Optional.empty();
		return components.computeIfAbsent(uuid, getComponentService::getComponentData);
	}

	private String sortName(Map<UUID, Optional<ComponentData>> components, UUID uuid) {
		String name = component(components, uuid).map(ComponentData::getName).orElse(null);
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static String uuidString(UUID uuid) {
		return uuid == null ? "" : uuid.toString();
	}
}
