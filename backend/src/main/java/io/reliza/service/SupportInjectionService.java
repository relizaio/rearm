/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.DevClassifiedMode;
import io.reliza.model.DeviceLifecycle;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.SupportExportState;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.repositories.SbomComponentSupportRepository.SupportPayloadRow;
import io.reliza.service.SupportBomInjector.Attester;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;
import io.reliza.service.SupportBomInjector.DeclarationContext;
import io.reliza.service.registryhash.RegistryHashFacts;
import io.reliza.service.registryhash.RegistryHashKey;
import io.reliza.service.registryhash.RegistryHashService;
import io.reliza.service.registryhash.RegistryHosts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Weaves stored per-component support facts into a served CycloneDX BOM at read time
 * (FDA-Readiness-1 PR2a). Owns the encoding-aware match; the pure {@link SupportBomInjector}
 * owns the tree edit.
 *
 * <p>Depends on {@link SbomComponentRepository}, {@link SbomComponentSupportRepository},
 * {@link GetOrganizationService} (the export setting), {@link UserService} (naming the
 * attester, per decision D4) and {@link SbomComponentOverlayRepository} (the overlays of
 * {@link #applyOverlays}, a repository). None of those can reach back to {@code SharedArtifactService}
 * or {@code SbomComponentService}, so it still introduces no cycle -- but that is now a fact
 * about five collaborators rather than two, and {@link #declarationContext} carries the
 * argument for the one that needed one.
 */
@Slf4j
@Service
public class SupportInjectionService {

	private final SbomComponentRepository sbomComponentRepository;
	private final SbomComponentSupportRepository sbomComponentSupportRepository;
	private final GetOrganizationService getOrganizationService;
	private final UserService userService;
	/** The hash justifications of a publication's release SBOM head (FDAW-14 3.5); null in hand-built rigs. */
	private final ReleaseSbomJustificationService releaseSbomJustificationService;
	/** The overlays of {@link #applyOverlays} (FDAW-15 3.4); null in hand-built rigs, where it does nothing. */
	private final SbomComponentOverlayRepository sbomComponentOverlayRepository;
	/** The package registry hashes the seam writes (FDAW-168 3.6); null in hand-built rigs, where it writes none. */
	private final RegistryHashService registryHashService;

	/** For the hand-built unit rigs, which serve no publication's hash justifications. */
	SupportInjectionService(SbomComponentRepository sbomComponentRepository,
			SbomComponentSupportRepository sbomComponentSupportRepository,
			GetOrganizationService getOrganizationService,
			UserService userService) {
		this(sbomComponentRepository, sbomComponentSupportRepository, getOrganizationService, userService, null, null,
				null);
	}

	@Autowired
	SupportInjectionService(SbomComponentRepository sbomComponentRepository,
			SbomComponentSupportRepository sbomComponentSupportRepository,
			GetOrganizationService getOrganizationService,
			UserService userService,
			@Lazy ReleaseSbomJustificationService releaseSbomJustificationService,
			SbomComponentOverlayRepository sbomComponentOverlayRepository,
			@Lazy RegistryHashService registryHashService) {
		this.sbomComponentRepository = sbomComponentRepository;
		this.sbomComponentSupportRepository = sbomComponentSupportRepository;
		this.getOrganizationService = getOrganizationService;
		this.userService = userService;
		this.releaseSbomJustificationService = releaseSbomJustificationService;
		this.sbomComponentOverlayRepository = sbomComponentOverlayRepository;
		this.registryHashService = registryHashService;
	}

	/** {@link #applyOverlays(JsonNode, UUID, Consumer)} with no one recording the removed keys. */
	public OverlayClassificationExclusion.Excluded applyOverlays(JsonNode bom, UUID org) {
		return applyOverlays(bom, org, keys -> {});
	}

	/**
	 * Removes the DEV-classified nodes (FDAW-20 3.8 item 5), then writes the document's standard fields from the
	 * overlays by the fact precedence of FDAW-266 D-2 (a MANUAL licence, supplier or description replaces the
	 * document's, a RULE supplier fills an empty one; {@link OverlayBomInjector}) and keys its described keyless
	 * nodes (FDAW-15 3.4), in place, from ONE overlay read. Runs before
	 * the sweep and the injection; the seam catches what this throws, so on a failure the document is served
	 * with every node and without overlays and the sweep and injection run as today: a failed removal or fill puts back
	 * the document as it was before the step (FDAW-385). Each key's MANUAL and RULE rows
	 * are resolved by provenance, manual outranking rule field by field (FDAW-20 3.6), never by the order the read
	 * returns them in. {@code classifiedOut} receives the row keys of the nodes to remove after the read-only plan
	 * and before the document is edited (FDAW-59 3.4, F-1), and an empty list last when the removal or the
	 * fill throws, since nothing is then left out; it is not called when there is nothing to read or the read fails.
	 */
	public OverlayClassificationExclusion.Excluded applyOverlays(JsonNode bom, UUID org,
			Consumer<List<String>> classifiedOut) {
		return applyOverlays(bom, org, classifiedOut, DevClassifiedMode.LEAVE_OUT);
	}

	/**
	 * {@link #applyOverlays(JsonNode, UUID, Consumer)} in a mode (FDAW-280 3.3). LEAVE_OUT is that method. INCLUDE
	 * keeps every node: {@code classifiedOut} receives an empty list (nothing removed, nothing to record), the
	 * document records how many nodes are DEV-classified in {@code reliza:export:devClassifiedIncluded}, and the
	 * overlays fill every node, the DEV ones included; a fill that fails stays as far as it got, and the seam writes no
	 * mark in this mode. Either mode reads the overlays exactly once.
	 *
	 * @return the removed keys and nodes in LEAVE_OUT; {@link OverlayClassificationExclusion.Excluded#NONE}-equal in
	 *         INCLUDE (the included count is in the document)
	 */
	public OverlayClassificationExclusion.Excluded applyOverlays(JsonNode bom, UUID org,
			Consumer<List<String>> classifiedOut, DevClassifiedMode mode) {
		return applyOverlays(bom, org, classifiedOut, mode, n -> {});
	}

	/**
	 * {@link #applyOverlays(JsonNode, UUID, Consumer, DevClassifiedMode)}, with {@code classifiedNamesOut} receiving,
	 * in LEAVE_OUT, the names of every node of the planned subtrees ({@link OverlayClassificationExclusion#namesOf})
	 * right after {@code classifiedOut} and before the removal (FDAW-369 3.2), and an empty list last when the removal or
	 * the fill throws, since nothing is then left out (FDAW-385). Not called in INCLUDE, nor when there is nothing to read
	 * or the read fails.
	 */
	public OverlayClassificationExclusion.Excluded applyOverlays(JsonNode bom, UUID org,
			Consumer<List<String>> classifiedOut, DevClassifiedMode mode,
			Consumer<ExclusionNames.NameList> classifiedNamesOut) {
		Classification c = classify(bom, org);
		if (null == c) return OverlayClassificationExclusion.Excluded.NONE;
		OverlayClassificationExclusion.Excluded excluded;
		if (DevClassifiedMode.INCLUDE == mode) {
			classifiedOut.accept(List.of());
			includeClassified(bom, c.plan());
			excluded = new OverlayClassificationExclusion.Excluded(List.of(), 0);
		} else {
			classifiedOut.accept(c.plan().keys());
			classifiedNamesOut.accept(OverlayClassificationExclusion.namesOf(c.plan()));
			// FDAW-385: a half-finished step is never served; the copy is taken only when there is something to edit
			ObjectNode before = c.plan().nodes().isEmpty() && c.effective().isEmpty() ? null : (ObjectNode) bom.deepCopy();
			try {
				excluded = excludeClassified(bom, c.plan());
				fillOverlays(bom, org, c.rowKeyOf(), c.effective(), OverlayResolution.manualSupplierKeys(c.rows()));
				return excluded;
			} catch (RuntimeException e) {
				if (null != before) ((ObjectNode) bom).removeAll().setAll(before);
				classifiedOut.accept(List.of());
				classifiedNamesOut.accept(ExclusionNames.NameList.of(List.of()));
				throw e;
			}
		}
		fillOverlays(bom, org, c.rowKeyOf(), c.effective(), OverlayResolution.manualSupplierKeys(c.rows()));
		return excluded;
	}

	/**
	 * The classification step alone (FDAW-280 3.4); since FDAW-315 the CSV and EXCEL export use
	 * {@link #classifyAndFill}. The same ONE overlay read and plan as {@link #applyOverlays}, then the removal (LEAVE_OUT) or the included
	 * count (INCLUDE). No overlay fill, no consumer.
	 *
	 * @return the mode and the nodes left out or counted; {@code (mode, 0)} when there is no overlay repository or
	 *         the document has no row key
	 */
	public OverlayClassificationExclusion.DevClassified classifyOnly(JsonNode bom, UUID org, DevClassifiedMode mode) {
		Classification c = classify(bom, org);
		if (null == c) return new OverlayClassificationExclusion.DevClassified(mode, 0);
		int nodes = DevClassifiedMode.INCLUDE == mode ? includeClassified(bom, c.plan())
				: excludeClassified(bom, c.plan()).nodes();
		return new OverlayClassificationExclusion.DevClassified(mode, nodes);
	}

	/**
	 * The table step of the CSV and EXCEL media types (FDAW-315): {@link #classifyOnly}'s ONE overlay read, plan and
	 * removal (LEAVE_OUT) or count (INCLUDE), then the overlay fill on what is left, as {@link #applyOverlays} fills.
	 * No consumer.
	 *
	 * @return the mode and the nodes left out or counted; {@code (mode, 0)} when there is no overlay repository or
	 *         the document has no row key (nothing is filled then)
	 */
	public OverlayClassificationExclusion.DevClassified classifyAndFill(JsonNode bom, UUID org, DevClassifiedMode mode) {
		Classification c = classify(bom, org);
		if (null == c) return new OverlayClassificationExclusion.DevClassified(mode, 0);
		int nodes = DevClassifiedMode.INCLUDE == mode ? includeClassified(bom, c.plan())
				: excludeClassified(bom, c.plan()).nodes();
		fillOverlays(bom, org, c.rowKeyOf(), c.effective(), OverlayResolution.manualSupplierKeys(c.rows()));
		return new OverlayClassificationExclusion.DevClassified(mode, nodes);
	}

	/** Whether the organization holds an overlay row that can change a table row (FDAW-315); false without a repository. */
	public boolean mayHaveTableValue(UUID org) {
		if (null == sbomComponentOverlayRepository) return false;
		return sbomComponentOverlayRepository.existsTableValueByOrg(org);
	}

	/**
	 * Whether the organization has any overlay row classified DEV (FDAW-280 3.3), so a CSV or EXCEL export can skip
	 * reading the merged document when nothing can be classified out. A separate read from the overlay read of
	 * {@link #applyOverlays}; false when there is no overlay repository (as {@link #classifyOnly} answers 0 then).
	 */
	public boolean mayHaveDevClassified(UUID org) {
		if (null == sbomComponentOverlayRepository) return false;
		return sbomComponentOverlayRepository.existsDevClassifiedByOrg(org);
	}

	/** What one overlay read and the read-only plan give the two modes. */
	private record Classification(Function<String, String> rowKeyOf, List<SbomComponentOverlay> rows,
			Map<String, SbomComponentOverlay> effective, OverlayClassificationExclusion.Plan plan) {}

	/** Steps 1-3 and the plan: the ONE overlay read; null when there is no repository or no row key. */
	private Classification classify(JsonNode bom, UUID org) {
		if (null == sbomComponentOverlayRepository) return null;
		Map<String, ComponentSupportFacts> facts = resolveSupportFactsForKeys(SupportBomInjector.collectKeys(bom), org);
		Function<String, String> rowKeyOf = OverlayBomInjector.rowKeyOf(facts);
		Set<String> rowKeys = OverlayBomInjector.rowKeysOf(bom, org, rowKeyOf);
		if (rowKeys.isEmpty()) return null;
		List<SbomComponentOverlay> rows = sbomComponentOverlayRepository.findByOrgAndCanonicalPurlIn(org, rowKeys);
		Map<String, SbomComponentOverlay> effective = OverlayResolution.effectiveByKey(rows);
		OverlayClassificationExclusion.Plan plan = OverlayClassificationExclusion.plan(bom, rowKeyOf, effective);
		return new Classification(rowKeyOf, rows, effective, plan);
	}

	/** The INCLUDE step: records the count, edits no node; an instance method so a test can make it throw. */
	int includeClassified(JsonNode bom, OverlayClassificationExclusion.Plan plan) {
		int included = OverlayClassificationExclusion.include(bom, plan);
		if (included > 0) {
			log.info("Classification included {} nodes of {} development components on request", included,
					plan.keys().size());
		}
		return included;
	}

	/** The removal step of {@link #applyOverlays}; an instance method so a test can make it throw. */
	OverlayClassificationExclusion.Excluded excludeClassified(JsonNode bom, OverlayClassificationExclusion.Plan plan) {
		OverlayClassificationExclusion.Excluded excluded = OverlayClassificationExclusion.remove(bom, plan);
		if (excluded.nodes() > 0) {
			log.info("Classification left out {} nodes of {} development components", excluded.nodes(),
					excluded.keys().size());
		}
		return excluded;
	}

	/** The fill step of {@link #applyOverlays}, on what the removal left; an instance method so a test can make it throw. */
	void fillOverlays(JsonNode bom, UUID org, Function<String, String> rowKeyOf,
			Map<String, SbomComponentOverlay> effective, Set<String> manualSupplierKeys) {
		OverlayBomInjector.Overlaid overlaid = OverlayBomInjector.apply(bom, org, rowKeyOf, keys -> effective,
				manualSupplierKeys::contains);
		if (overlaid.fieldsFilled() > 0) {
			log.info("Overlays filled {} fields and keyed {} vendored nodes of {} visited", overlaid.fieldsFilled(),
					overlaid.vendoredKeyed(), overlaid.nodesVisited());
		}
	}

	/**
	 * THE ONE PLACE that decides whether a served BOM carries support facts.
	 *
	 * <p>Every egress the strip covers calls this instead of choosing between
	 * {@link #injectCurrentSupport} and {@link #stripForgedProvenanceAndMark} itself. Having
	 * three call sites each make that choice is how one of them ends up on the wrong side of
	 * a setting -- which is exactly the state this replaces, where the merged export and the
	 * SPDX-augmented download stripped while the native download injected.
	 *
	 * <p>THE STRIP IS UNCONDITIONAL IN BOTH BRANCHES. Injection strips as part of its own
	 * work, and the DISABLED branch strips explicitly: a security control and a content choice
	 * are not the same switch, and turning injection off must never stop us removing an
	 * uploader's forged attribution.
	 *
	 * <p>The disclosure marker follows automatically and says which happened -- the
	 * current-state value when facts were injected, {@code provenance-stripped-no-disclosure}
	 * when they were not, and NO MARKER AT ALL when the caller themselves declined the
	 * disclosure. A reader of a marked document can therefore tell "we asserted nothing" from
	 * "we checked and there is nothing to report", which an absent property alone cannot
	 * express; a reader of an unmarked one is holding a document whose requester asked for
	 * none of our content, and there is nothing for a marker to qualify.
	 *
	 * <p>UNREADABLE ORG SETTINGS FALL BACK TO STRIP-ONLY. That is the safe direction: the
	 * document then says we asserted nothing, which is true, rather than carrying facts we
	 * could not confirm the org wanted published.
	 *
	 * <p>PER-EXPORT FLAGS LAND HERE TOO, rather than at their own strip sites, because this is
	 * already the one place that decides what a served BOM carries and a second such place is
	 * how the three egresses drifted apart the first time.
	 *
	 * <p>{@code supportMetadata = EXCLUDE} strips exactly as the org-DISABLED case does but is
	 * NOT MARKED. The rule is about WHO DECIDED, not about what the document contains. The
	 * marker exists to disambiguate an absent support property in a document making a support
	 * statement; a caller who declined the disclosure is not making one, so stamping a marker
	 * would only put our name on a file they asked to be free of it. The org-DISABLED case IS
	 * marked, because that document is the product of an organization-wide policy its reader had
	 * no part in choosing and is exactly where "why is there no support data here?" deserves an
	 * answer. (Operator decision 2026-09-22; the STRIP is unconditional in both.)
	 *
	 * <p>{@code supportMetadata = INCLUDE} on an org with injection off is NOT resolved here.
	 * It is a caller-input error and is refused at the boundary by
	 * {@link #assertExportMetadataRequestable} before the export runs -- see that method for why
	 * the refusal cannot live inside this seam.
	 *
	 * <p>{@code internalMetadata = EXCLUDE} runs LAST, after the support decision, so the
	 * disclosure it must leave alone is already in its final state. See
	 * {@link SupportBomInjector#stripInternalMarkers} for exactly what it takes and leaves.
	 *
	 * @param device the enclosing device's support window for a PRODUCT download, else null
	 * @param options what the caller asked for; {@link ExportMetadataOptions#callerSilent()} for
	 *                every egress with no caller input to forward, and the value under which
	 *                behaviour is unchanged
	 */
	public JsonNode injectIfEnabledElseStrip(JsonNode bom, UUID orgUuid, DeviceLifecycle device,
			ExportMetadataOptions options) {
		return injectIfEnabledElseStrip(bom, orgUuid, device, options, null, null);
	}

	/**
	 * As above, for a publication of a release SBOM identity: with injection enabled the hash
	 * justifications of the head {@code (releaseUuid, profileName)} are written too (FDAW-14 3.5). A null
	 * release or profile (a plain export, a download) writes none. A failure to read them falls into the
	 * strip-and-mark fallback exactly as a support-facts failure does, so an outage cannot serve a stale
	 * or forged justification.
	 */
	public JsonNode injectIfEnabledElseStrip(JsonNode bom, UUID orgUuid, DeviceLifecycle device,
			ExportMetadataOptions options, UUID releaseUuid, String profileName) {
		final ExportMetadataOptions opts = (null == options) ? ExportMetadataOptions.callerSilent() : options;
		JsonNode served = supportDecision(bom, orgUuid, device, opts, releaseUuid, profileName);
		if (opts.internalMetadataDeclined()) {
			served = SupportBomInjector.stripInternalMarkers(served);
		}
		return served;
	}

	/** The support half of the decision above, split out so the internal strip reads as a step. */
	private JsonNode supportDecision(JsonNode bom, UUID orgUuid, DeviceLifecycle device,
			ExportMetadataOptions opts, UUID releaseUuid, String profileName) {
		// DECLINED and DISABLED strip identically but say different things, and the difference
		// is who decided. A caller that sent includeSupportMetadata=false is not making a
		// support statement, so there is nothing for the marker to qualify and stamping one
		// would just be our name on a file they asked to be free of it. An org-wide DISABLED,
		// by contrast, produced a document its reader had no part in choosing -- that is
		// exactly where "why is there no support data here?" deserves an answer, so the marker
		// stays. Nothing about the STRIP changes either way.
		if (opts.supportMetadataDeclined()) {
			return stripForgedProvenanceSilently(bom);
		}
		if (!isInjectionEnabled(orgUuid)) {
			return stripForgedProvenanceAndMark(bom);
		}
		try {
			// Inside the try: a failed justification read takes the same fallback as a failed facts read.
			Map<String, JustifiedUnknownReason> hashCodes =
					null == releaseUuid || null == profileName || null == releaseSbomJustificationService
							? Map.of() : releaseSbomJustificationService.hashCodesFor(releaseUuid, profileName);
			return injectCurrentSupport(bom, orgUuid, device, hashCodes);
		} catch (RuntimeException e) {
			// THE STRIP MUST SURVIVE A FAILED INJECTION, and the fallback belongs HERE so no
			// egress can forget it.
			//
			// An earlier revision left this to each call site. Two of the three only logged,
			// and the consequence was the exact inverse of what this class promises: before
			// the gate they called the DB-FREE strip, which effectively cannot fail, and
			// afterwards the ENABLED branch did fact resolution -- existsSupportByOrg, the
			// purl lookups -- BEFORE inject() ever reached stripReservedEverywhere. So a
			// transient DB error on an org that had turned injection ON served an uploader's
			// forged reliza:support:* intact, under our attribution, with no marker. Turning
			// the feature on made spoofing easier.
			//
			// RuntimeException, not Exception: an InterruptedException or an Error is not
			// something to paper over with a partial document.
			log.error("Support resolution failed for org {}; falling back to strip-only: {}",
					orgUuid, e.getMessage(), e);
			return stripForgedProvenanceAndMark(bom);
		}
	}

	/** As above, for an egress with no device context. */
	public JsonNode injectIfEnabledElseStrip(JsonNode bom, UUID orgUuid, ExportMetadataOptions options) {
		return injectIfEnabledElseStrip(bom, orgUuid, null, options);
	}

	/**
	 * The FALLBACK document, for an egress whose injection attempt failed outright: forged
	 * provenance removed and marked, and the caller's internal-metadata choice still honoured.
	 *
	 * <p>HERE rather than at the call site. The fallback still serves a document, so it still
	 * makes the same two decisions the main seam makes, and an egress that made the second one
	 * itself would be the second decision point this class exists to prevent -- the state where
	 * one egress strips and another injects and nothing names the difference. A caller who
	 * asked for a document without our markers must not get one WITH them merely because
	 * support resolution failed.
	 */
	public JsonNode stripForgedProvenanceAndMark(JsonNode bom, ExportMetadataOptions options) {
		final ExportMetadataOptions opts = (null == options) ? ExportMetadataOptions.callerSilent() : options;
		// Routed through the same rule the main seam uses, so a fallback cannot stamp a marker
		// onto a document whose caller declined the disclosure.
		JsonNode served = opts.supportMetadataDeclined()
				? stripForgedProvenanceSilently(bom)
				: stripForgedProvenanceAndMark(bom);
		return stripInternalIfDeclined(served, opts);
	}

	/**
	 * The internal-metadata choice ALONE, for a failure path that deliberately serves the
	 * document unmarked.
	 *
	 * <p>Two egresses -- the SPDX-augmented download and the merged release export -- answer a
	 * failure of the seam by serving what they have WITHOUT the disclosure marker, which is the
	 * honest signal that we did not vouch for it. Re-marking them would state a claim we did
	 * not check. But the caller's internal-metadata choice is a different promise from the
	 * disclosure, and losing it because something unrelated failed hands them a document with
	 * our markers in it after they asked for one without.
	 *
	 * <p>HERE rather than at those two call sites, for the same reason everything else about
	 * what a served BOM carries is decided in this class: three call sites each making the
	 * judgement is how one of them ends up on the wrong side of it.
	 */
	public JsonNode stripInternalIfDeclined(JsonNode bom, ExportMetadataOptions options) {
		final ExportMetadataOptions opts = (null == options) ? ExportMetadataOptions.callerSilent() : options;
		return opts.internalMetadataDeclined() ? SupportBomInjector.stripInternalMarkers(bom) : bom;
	}

	/**
	 * Refuse an export that asks for support metadata the organization has not enabled, BEFORE
	 * any work is done.
	 *
	 * <p>Silently stripping would be the worse answer by a distance: the caller asked for the
	 * support disclosure by name, and a document that quietly came back without it is
	 * indistinguishable from one where every component happened to be unattested. On an FDA
	 * premarket submission that difference is the submission.
	 *
	 * <p>AT THE BOUNDARY, NOT INSIDE {@link #injectIfEnabledElseStrip}. Every egress wraps that
	 * seam in a catch that logs and serves the document anyway -- deliberately, because a
	 * support-resolution outage must not fail a BOM download -- so an exception thrown from
	 * inside it would be swallowed and the export would be served stripped, which is the exact
	 * behaviour this refusal exists to prevent. A caller-input error is also not the same kind
	 * of event as a resolution outage: it is knowable before the export starts, it is the
	 * caller's to fix, and it belongs in the same place as the rest of the argument validation.
	 *
	 * <p>Only INCLUDE can fail. DEFAULT means the org setting decides, which it always may, and
	 * EXCLUDE asks for less than the setting allows.
	 *
	 * @throws RelizaException naming the setting and where to change it
	 */
	public void assertExportMetadataRequestable(UUID orgUuid, ExportMetadataOptions options)
			throws RelizaException {
		if (null == options || !options.supportMetadataRequested()) return;
		SupportExportState state = supportExportState(orgUuid);
		if (SupportExportState.ENABLED == state) return;
		throw new RelizaException("This export asked to include support metadata, but this"
				+ " organization's support metadata export setting is " + state.name()
				+ ". Enable support metadata in Organization Settings, or omit the"
				+ " includeSupportMetadata argument to export without it.");
	}

	/**
	 * What this org's exports do with support facts -- THE predicate, read by the egresses and
	 * reported to the UI.
	 *
	 * <p>One method, deliberately. The gauge beside the coverage percentage and the decision an
	 * egress makes have to be the same answer: a gauge reporting "export injection ON" beside
	 * an export that carried nothing is the specific lie-by-omission this whole gate exists to
	 * prevent, and two predicates computed in two classes is how they would come to disagree.
	 *
	 * <p>UNKNOWN IS NOT DISABLED. DISABLED says this org chose not to export attestations;
	 * UNKNOWN says the settings row could not be read. A UI that renders UNKNOWN as "OFF"
	 * states a choice nobody made, so the distinction survives all the way to the gauge.
	 *
	 * <p>For the EGRESS, though, both non-ENABLED answers behave alike -- see
	 * {@link #isInjectionEnabled}: not knowing whether an org wanted facts published is a
	 * reason not to publish them.
	 */
	public SupportExportState supportExportState(UUID orgUuid) {
		try {
			// getSettingsWithDefaults, NOT getSettings: an org that has never had
			// updateOrganizationSettings called has a null settings block -- createOrganization
			// builds record_data with only the name -- so getSettings() NPEs, the broad catch
			// below swallows it, and a perfectly determinate DISABLED is reported as UNKNOWN
			// while a warn fires on every BOM download that org makes. The null-guarded
			// accessor is the convention the rest of the codebase already uses.
			return getOrganizationService.getOrganizationData(orgUuid)
					.map(od -> od.getSettingsWithDefaults().getSupportInjectionOrDefault() == SupportInjectionSetting.ENABLED
							? SupportExportState.ENABLED
							: SupportExportState.DISABLED)
					.orElse(SupportExportState.UNKNOWN);
		} catch (Exception e) {
			log.warn("Could not read support injection setting for org {}: {}", orgUuid, e.getMessage());
			return SupportExportState.UNKNOWN;
		}
	}

	/**
	 * Whether to inject, from the same predicate the gauge reports.
	 *
	 * <p>Only ENABLED injects. UNKNOWN falls to strip-only along with DISABLED, which is the
	 * safe direction: the document then says we asserted nothing, which is true, rather than
	 * carrying facts we could not confirm the org wanted published.
	 *
	 * <p>Public so the TEA profile code (task TEA-2) asks this same predicate whether a profile
	 * may carry support metadata, rather than reading the org setting a second way.
	 */
	public boolean isInjectionEnabled(UUID orgUuid) {
		return supportExportState(orgUuid) == SupportExportState.ENABLED;
	}

	/**
	 * Inject the CURRENT support facts (status derived as-of now, UTC) into a served CycloneDX
	 * BOM tree, in place. This is the living, non-attested current-state view. The rows are
	 * resolved for every org, attestations or not: whether a node is the organization's own
	 * entry is read from its row (SCORE-60). The injector also strips any uploader-forged
	 * reliza:support:* properties and stamps the document-level disclosure marker.
	 *
	 * <p>Note: PR6's attested snapshot does NOT reuse {@link #resolveSupportFactsForBom} (that
	 * returns LIVE rows); it builds its facts map from the attestation history as-of a cutoff
	 * and calls {@link SupportBomInjector#inject} directly with that map and the cutoff clock.
	 */
	public JsonNode injectCurrentSupport(JsonNode bom, UUID orgUuid) {
		return injectCurrentSupport(bom, orgUuid, null);
	}

	/**
	 * As {@link #injectCurrentSupport(JsonNode, UUID)}, but for a PRODUCT (device) download also
	 * stamps the {@code reliza:support:deviceSupportRisk} verdict and the device-anchor properties
	 * against {@code device} -- the enclosing device release's support window
	 * ({@code ReleaseData.eos}/{@code eol}), resolved by the caller from the download's release
	 * context. Null on a non-PRODUCT release or when that context is absent/ambiguous (nothing
	 * device-related is emitted; the raw component milestone dates still are).
	 */
	public JsonNode injectCurrentSupport(JsonNode bom, UUID orgUuid, DeviceLifecycle device) {
		return injectCurrentSupport(bom, orgUuid, device, Map.of());
	}

	/** As above, with the hash justifications of the publication's release SBOM head (FDAW-14 3.5). */
	public JsonNode injectCurrentSupport(JsonNode bom, UUID orgUuid, DeviceLifecycle device,
			Map<String, JustifiedUnknownReason> hashJustificationsByKey) {
		// Rows are resolved even for an organization that attests nothing: the injector marks a
		// node whose row is a root as the organization's own (reliza:support:selfComponent), and
		// trusts rebom's stamp only for a node it holds no row for (SCORE-58 ADR-4, built as
		// SCORE-60). Skipping the resolution there would mark nothing by rule 1 and let the stamp
		// override rule 2.
		boolean orgAttests = sbomComponentSupportRepository.existsSupportByOrg(orgUuid.toString());
		Map<String, ComponentSupportFacts> facts = resolveSupportFactsForBom(bom, orgUuid);
		// No attestation -> no claims, so skip the context entirely rather than paying for an org
		// read and a user lookup whose result emitDeclarations would discard. This is the
		// common case: most orgs attest nothing, and every export they take goes through here.
		DeclarationContext declarations = orgAttests && !facts.isEmpty() ? declarationContext(orgUuid, facts) : null;
		// FDAW-168 3.6: inside the seam's try, so a failed cache read takes the strip-and-mark fallback
		RegistryHashFacts registryHashes = registryHashFactsFor(bom, orgUuid);
		return SupportBomInjector.inject(bom, facts, LocalDate.now(ZoneOffset.UTC), device, declarations,
				hashJustificationsByKey, registryHashes);
	}

	/**
	 * The package registry hashes the seam writes for {@code orgUuid} (FDAW-168 3.6): none unless the instance switch
	 * and the organization setting are both on; else the FOUND rows of the lookup keys of every node's purl, read in
	 * one query, with the organization's skip patterns and the installation's hosts, which the injector applies per
	 * node. The keys are read from the purls alone ({@code RegistryHashKey.ofPurl}), not from rule 1: a node that
	 * carries a registry hash from an earlier serve loses it in the sweep and must find its fact again here.
	 */
	public RegistryHashFacts registryHashFactsFor(JsonNode bom, UUID orgUuid) {
		if (null == registryHashService || null == orgUuid || !registryHashService.enabledFor(orgUuid)) {
			return RegistryHashFacts.none();
		}
		List<String> patterns = registryHashService.orgSettings(orgUuid).patternsOrEmpty();
		RegistryHosts hosts = registryHashService.hosts();
		Set<String> keys = new LinkedHashSet<>();
		for (ObjectNode n : RegistryHashKey.nodes(bom)) {
			JsonNode purl = n.get("purl");
			if (null != purl && purl.isString()) {
				RegistryHashKey.ofPurl(purl.asString(), patterns, hosts).ifPresent(k -> keys.add(k.lookupKey()));
			}
		}
		return new RegistryHashFacts(registryHashService.foundFacts(keys), patterns, hosts);
	}

	/**
	 * Assemble the document-scoped inputs for the Layer B {@code declarations} block: the
	 * assessing organization's name, and a name+role for each distinct {@code assertedBy} UUID
	 * among the facts being emitted (DECISION D4).
	 *
	 * <p>ONE LOOKUP PER DISTINCT ATTESTER, not per component. A release with hundreds of
	 * components typically has a handful of attesters, and the map is built from the resolved
	 * facts rather than from the BOM, so a component with no attestation costs nothing.
	 *
	 * <p><b>The cycle D4 warned about does not arise, and that is a property of the direction
	 * rather than luck:</b> {@code UserService} depends on {@code UserRepository} alone, so it
	 * cannot reach back to this service, {@code SharedArtifactService} or
	 * {@code SbomComponentService}. If it ever gains a dependency that does, this is the edge
	 * that closes the loop -- resolve the attester at the call site and pass it in instead.
	 *
	 * <p>NEVER THROWS. A user row that has been deleted, or an org name we cannot read, must
	 * degrade to an unattributed claim rather than fail the download: the claim itself is the
	 * regulated content, and attribution is an enrichment of it. An attester we cannot name is
	 * simply absent from the map, which emits {@code evidence} with no {@code author}.
	 */
	private DeclarationContext declarationContext(UUID orgUuid, Map<String, ComponentSupportFacts> facts) {
		Set<UUID> assertedBy = facts.values().stream()
				.map(ComponentSupportFacts::support)
				.filter(Objects::nonNull)
				.map(SupportData::assertedBy)
				.filter(Objects::nonNull)
				.collect(Collectors.toSet());
		Map<UUID, Attester> attesters = new HashMap<>();
		for (UUID userUuid : assertedBy) {
			try {
				userService.getUserData(userUuid).ifPresent(ud -> {
					// getWireValue, never name(): this string lands in a redistributable BOM,
					// and ADMIN is an internal authorization token rather than something a
					// third-party reader of a regulated document should be handed.
					//
					// NONE and absent both yield no role rather than a stated one. This reads
					// only the user's OWN permission array, not permissions inherited from a
					// user group (contrast OrganizationService's getPermission fallback), so an
					// attester whose org access comes from an SSO group resolves to NONE here.
					// Publishing "organization role: none" for someone who demonstrably had
					// enough access to record an attestation would be a false statement in a
					// regulated document; saying nothing is the honest degradation, and the
					// name still identifies them.
					String role = ud.getPermission(orgUuid, PermissionScope.ORGANIZATION, orgUuid)
							.map(UserPermission::getType)
							.filter(pt -> pt != null && pt != PermissionType.NONE)
							.map(PermissionType::getWireValue)
							.orElse(null);
					attesters.put(userUuid, new Attester(ud.getName(), role));
				});
			} catch (RuntimeException e) {
				log.warn("Could not resolve attester {} for org {}; the claim ships unattributed: {}",
						userUuid, orgUuid, e.getMessage(), e);
			}
		}
		String orgName = null;
		try {
			orgName = getOrganizationService.getOrganizationData(orgUuid)
					.map(od -> od.getName()).orElse(null);
		} catch (RuntimeException e) {
			log.warn("Could not read organization name for {}; assessors ship unnamed: {}",
					orgUuid, e.getMessage(), e);
		}
		return new DeclarationContext(orgName, attesters);
	}

	/**
	 * DB-free sweep: strip any uploader-forged reliza:support:* tree-wide and mark the document
	 * as swept-but-not-disclosed, injecting nothing. Two kinds of caller:
	 *
	 * <ul>
	 *   <li>the fallback when fact resolution fails on an injected egress (a transient DB
	 *       error), so an outage cannot leave a forged server-owned property in a served BOM;</li>
	 *   <li>the DISABLED branch of {@link #injectIfEnabledElseStrip}, on every egress it
	 *       covers. The strip is unconditional because it is a security control; injection is
	 *       a content choice an operator opts into.</li>
	 * </ul>
	 *
	 * <p>Marks with {@code provenance-stripped-no-disclosure}, NOT the current-state value: in
	 * both cases we asserted nothing, and saying otherwise would let an absent property read as
	 * "we checked and there is nothing to report" on components we hold dates for.
	 */
	public JsonNode stripForgedProvenanceAndMark(JsonNode bom) {
		return SupportBomInjector.stripOnly(bom);
	}

	/**
	 * As above, but WITHOUT the disclosure marker.
	 *
	 * <p>Only for a caller that explicitly declined the support disclosure. See
	 * {@link SupportBomInjector#stripSilently} for why silence is the honest answer there and
	 * not on the org-DISABLED path.
	 */
	public JsonNode stripForgedProvenanceSilently(JsonNode bom) {
		return SupportBomInjector.stripSilently(bom);
	}

	/**
	 * Resolve the stored (LIVE) support facts for every component in a BOM, keyed by
	 * {@link SupportBomInjector#componentKey}. Read-only. Two-pass match mirroring
	 * {@code SbomComponentService.stampEnrichedLicenses}: a byte-exact pass, then an
	 * encoding-safe fallback for the Debian/rpm {@code +}/{@code %2B} canonical-purl drift.
	 * Unlike the license stamper it uses the qualifier-aware IDENTITY comparator
	 * ({@link Utils#purlsSemanticallyEqual}), not {@code purlsSameCoordinates} (license-scope
	 * only). Ties among fallback candidates resolve to the most recently assessed row so the
	 * result is reproducible. Attestations are bulk-loaded once for every candidate component
	 * (never per component -- see
	 * {@link SbomComponentSupportRepository#findRawByComponentUuids}).
	 */
	public Map<String, ComponentSupportFacts> resolveSupportFactsForBom(JsonNode bom, UUID orgUuid) {
		return resolveSupportFactsForKeys(SupportBomInjector.collectKeys(bom), orgUuid);
	}

	/**
	 * {@link #resolveSupportFactsForBom} over recorded keys, for a reader that holds them without the
	 * document (FDAW-9 r4 3.5 step 6, FDAW-15 3.4).
	 */
	public Map<String, ComponentSupportFacts> resolveSupportFactsForKeys(Set<String> keys, UUID orgUuid) {
		Map<String, SbomComponent> byKey = new HashMap<>();
		if (keys.isEmpty()) return Map.of();

		// Byte-exact pass (catches the common case, incl. all cpe-only keys). It also probes the
		// legacy key of each purl (SCORE-29 ADR-4): a release-node row written before rebom
		// stopped encoding the group and name twice carries %2520 where the export now has %20.
		// A row under the key itself wins over one under its legacy variant.
		Map<String, String> keyOfVariant = new HashMap<>();
		for (String key : keys) {
			Utils.doubleEncodedNamespaceNameVariant(key)
					.filter(variant -> !keys.contains(variant))
					.ifPresent(variant -> keyOfVariant.putIfAbsent(variant, key));
		}
		List<String> probes = new ArrayList<>(keys);
		probes.addAll(keyOfVariant.keySet());
		Set<String> byteMatched = new HashSet<>();
		Map<String, SbomComponent> byVariant = new HashMap<>();
		for (SbomComponent sc :
				sbomComponentRepository.findByOrgAndCanonicalPurlIn(orgUuid.toString(), probes)) {
			if (keys.contains(sc.getCanonicalPurl())) {
				byteMatched.add(sc.getCanonicalPurl());
				byKey.put(sc.getCanonicalPurl(), sc);
			} else {
				byVariant.put(keyOfVariant.get(sc.getCanonicalPurl()), sc);
			}
		}
		byVariant.forEach((key, sc) -> {
			if (byKey.putIfAbsent(key, sc) == null) byteMatched.add(key);
		});

		// Encoding-safe fallback for purl keys the byte pass missed. cpe keys and malformed
		// purls do not parse here, so they stay byte-only -- exactly the desired behavior.
		Map<String, List<String>> unmatchedByName = new HashMap<>();
		for (String key : keys) {
			if (byteMatched.contains(key)) continue;
			try {
				PackageURL parsed = new PackageURL(key.replace("+", "%2B"));
				if (parsed.getName() == null) continue;
				unmatchedByName.computeIfAbsent(parsed.getName(), k -> new ArrayList<>()).add(key);
			} catch (MalformedPackageURLException ignored) {
			}
		}
		List<SbomComponent> fallbackCandidates = unmatchedByName.isEmpty() ? List.of()
				: sbomComponentRepository.findCandidatesByOrgAndNames(orgUuid, unmatchedByName.keySet());

		// Bulk-load attestations once for every component that could end up in the result --
		// byte-matched rows plus every fallback candidate -- before the tie-break loop needs them.
		Set<UUID> candidateUuids = new HashSet<>();
		byKey.values().forEach(sc -> candidateUuids.add(sc.getUuid()));
		fallbackCandidates.forEach(sc -> candidateUuids.add(sc.getUuid()));
		// Parsed per row: one unreadable payload is excluded, never allowed to fail the
		// whole download. candidateUuids deliberately includes encoding-variant fallbacks
		// that may not be in this BOM at all, so an entity-materializing bulk read would
		// let an unrelated component's poison row take this release's export down.
		Map<UUID, SupportData> supportByComponent = new HashMap<>();
		// The parsed row's own uuid and revision beside it (FDAW-30 3.5 step 6): a row that does not
		// parse stays out of both maps.
		Map<UUID, SupportPayloadRow> supportRowByComponent = new HashMap<>();
		if (!candidateUuids.isEmpty()) {
			for (SupportPayloadRow row : sbomComponentSupportRepository
					.findRawByComponentUuids(orgUuid.toString(),
							SbomComponentService.joinUuids(candidateUuids))) {
				try {
					supportByComponent.put(row.getComponentUuid(), SupportData.parse(row.getPayload()));
					supportRowByComponent.put(row.getComponentUuid(), row);
				} catch (RuntimeException e) {
					// This is the EXPORT path, so a silent skip is the worst option: a
					// component would vanish from a served BOM with nothing to explain it.
					log.warn("Unreadable support attestation for sbom component {}; excluded"
							+ " from this export: {}", row.getComponentUuid(), e.getMessage(), e);
				}
			}
		}

		if (!unmatchedByName.isEmpty()) {
			for (SbomComponent candidate : fallbackCandidates) {
				String candName = candidate.getRecordData() != null
						&& candidate.getRecordData().get("name") instanceof String cn ? cn : null;
				if (candName == null && candidate.getCanonicalPurl() != null) {
					try {
						candName = new PackageURL(candidate.getCanonicalPurl().replace("+", "%2B")).getName();
					} catch (MalformedPackageURLException ignored) {
					}
				}
				List<String> sameName = candName != null ? unmatchedByName.get(candName) : null;
				if (sameName == null) continue;
				for (String key : sameName) {
					if (!Utils.purlsSemanticallyEqual(key, candidate.getCanonicalPurl())) continue;
					// Deterministic tie-break: newest assessment wins (the query has no ORDER BY, and
					// an org could hold >1 encoding-variant row for the same identity).
					SbomComponent existing = byKey.get(key);
					if (existing == null || moreRecentlyAssessed(candidate, existing, supportByComponent)) {
						byKey.put(key, candidate);
					}
				}
			}
		}

		Map<String, ComponentSupportFacts> result = new HashMap<>();
		byKey.forEach((key, sc) -> {
			SupportPayloadRow row = supportRowByComponent.get(sc.getUuid());
			result.put(key, new ComponentSupportFacts(sc, supportByComponent.get(sc.getUuid()),
					null == row ? null : row.getSupportUuid(),
					null == row || null == row.getRevision() ? 0 : row.getRevision()));
		});
		return result;
	}

	private static boolean moreRecentlyAssessed(SbomComponent a, SbomComponent b,
			Map<UUID, SupportData> supportByComponent) {
		ZonedDateTime la = mostRecentlyAssessed(a, supportByComponent);
		ZonedDateTime lb = mostRecentlyAssessed(b, supportByComponent);
		if (la == null) return false;
		if (lb == null) return true;
		return la.isAfter(lb);
	}

	private static ZonedDateTime mostRecentlyAssessed(SbomComponent sc,
			Map<UUID, SupportData> supportByComponent) {
		SupportData sd = supportByComponent.get(sc.getUuid());
		if (sd == null) return null;
		return Stream.concat(Stream.of(sd.assessedAt()),
						sd.milestones().values().stream().map(SupportMilestoneFact::lastAssessed))
				.filter(Objects::nonNull)
				.map(SupportBomInjector::parseInstantOrNull)
				.filter(Objects::nonNull)
				.max(ZonedDateTime::compareTo)
				.orElse(null);
	}
}
