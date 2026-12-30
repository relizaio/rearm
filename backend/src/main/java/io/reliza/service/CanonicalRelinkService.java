/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SupportData;
import io.reliza.model.SupportState;
import io.reliza.repositories.SbomComponentRelinkRepository;
import io.reliza.repositories.SbomComponentRelinkRepository.OrphanedOverlayRow;
import io.reliza.repositories.SbomComponentRelinkRepository.OrphanedSupportRow;
import io.reliza.repositories.SbomComponentRelinkRepository.TargetRow;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.SbomComponentOverlayService.RelinkOverlayCopy;
import io.reliza.service.SbomComponentService.RelinkSupportCopy;
import lombok.extern.slf4j.Slf4j;

/**
 * The re-link of per-component facts on a canonical repoint (FDAW-266 architecture round 6, section 3.1 items 3
 * to 6, built as FDAW-275). When the stale-canonical sweep moves an artifact's mappings from an old
 * {@code sbom_components} row to the row of the corrected canonical, a person's support and the MANUAL COMPONENT
 * overlay of the old row are carried to the new row, per (old row, new row) pair, and recorded in
 * {@code sbom_component_relinks}.
 *
 * <p>Organisation binding (3.1 item 3a): a pair is admitted only when the old row, the new row and the repoint
 * share one organisation, the relink organisation; every read here filters it, except reads by key (component rows
 * by uuid, support rows by {@code findBySbomComponentUuid}), whose organisation is compared after the read: a row of
 * another organisation is never copied, written over, returned or recorded, and a support row of another
 * organisation ends the pair's support decision as {@link RelinkSupportOutcome#ORG_MISMATCH_NOT_COPIED}.
 *
 * <p>Support on a split (a qualifier change, or a case-only pair whose old row has several targets) is held, not
 * copied: option B of the parked decision 3.1a. The MANUAL overlay is copied for every admitted pair, splits included
 * (item 4). Rule-owned support is never copied; the rule pass writes the new keys.
 *
 * <p>Server-only: no GraphQL path reaches anything here.
 */
@Slf4j
@Service
public class CanonicalRelinkService {

	/** At most this many old uuids or canonicals in one detector WARN (3.1 item 5). */
	static final int DETECTOR_EXAMPLES = 20;

	@Autowired private SbomComponentRelinkRepository relinkRepository;
	@Autowired private SbomComponentRepository sbomComponentRepository;
	@Autowired private SbomComponentSupportRepository supportRepository;
	// @Lazy: the repoint calls this service, which calls back into the support copy write.
	@Autowired @Lazy private SbomComponentService sbomComponentService;
	@Autowired @Lazy private SbomComponentOverlayService overlayService;
	/** So the one-off run reaches {@link #relinkOrphan} through the proxy and picks up its transaction. */
	@Autowired @Lazy private CanonicalRelinkService self;

	private final AtomicBoolean oneOffRunDone = new AtomicBoolean();

	/** One (old row, new row) pair a repoint met: the old row as loaded by the repoint and the new row's uuid. */
	public record RepointPair(SbomComponent oldRow, UUID newUuid) {}

	/** The detector's answer for one organisation (3.1 item 5). */
	public record StrandedFacts(List<UUID> lostSupport, List<String> lostOverlays) {
		public int lostSupportCount() { return lostSupport.size(); }
		public int lostOverlayCount() { return lostOverlays.size(); }
	}

	/**
	 * Re-links the pairs one repoint met, inside its transaction (3.1 items 3a, 4 and 4a).
	 *
	 * @return the new canonicals of the admitted pairs, for the rule pass after the repoint commits
	 */
	@Transactional
	public Set<String> relinkRepointedPairs(UUID org, Collection<RepointPair> pairs) {
		Set<String> newKeys = new LinkedHashSet<>();
		for (RepointPair pair : pairs) {
			SbomComponent oldRow = pair.oldRow();
			SbomComponent newRow = sbomComponentRepository.findById(pair.newUuid()).orElse(null);
			if (null == newRow || !admitted(org, oldRow, newRow)) continue;
			newKeys.add(newRow.getCanonicalPurl());
			meet(org, oldRow, newRow, Set.of());
		}
		return newKeys;
	}

	/**
	 * Pair admission (3.1 item 3a): the old row, the new row and the relink organisation must be equal; otherwise
	 * no relink row and no copy, one WARN.
	 */
	private static boolean admitted(UUID org, SbomComponent oldRow, SbomComponent newRow) {
		if (org.equals(oldRow.getOrg()) && org.equals(newRow.getOrg())) return true;
		log.warn("canonical re-link refused: old row {} of org {} mapped from org {} (new row {} of org {})",
				oldRow.getUuid(), oldRow.getOrg(), org, newRow.getUuid(), newRow.getOrg());
		return false;
	}

	/**
	 * One meeting of an admitted pair: the first writes the relink row and runs the copies (item 4); a later one
	 * runs the re-check (item 4a). {@code extraTargets} are canonicals the one-off run pairs with the old row, added
	 * to its target set.
	 */
	private void meet(UUID org, SbomComponent oldRow, SbomComponent newRow, Set<String> extraTargets) {
		ZonedDateTime now = ZonedDateTime.now();
		int inserted = relinkRepository.insertIfAbsent(UUID.randomUUID(), org, oldRow.getUuid(),
				oldRow.getCanonicalPurl(), newRow.getUuid(), newRow.getCanonicalPurl(),
				SbomComponentService.CANONICAL_FORM_VERSION, now);
		SbomComponentRelink relink = relinkRepository
				.findByOrgAndOldComponentUuidAndNewComponentUuid(org, oldRow.getUuid(), newRow.getUuid())
				.orElseThrow(() -> new IllegalStateException("relink row of pair " + oldRow.getUuid() + " -> "
						+ newRow.getUuid() + " not found after insert"));
		String reason = reasonOf(oldRow);
		if (1 == inserted) {
			firstSupport(org, relink, oldRow, newRow, extraTargets, reason);
			firstOverlay(org, relink, oldRow, newRow, reason);
		} else {
			recheckSupport(org, relink, oldRow, newRow, extraTargets, reason);
			recheckOverlay(org, relink, oldRow, newRow, reason);
		}
		relink.setLastUpdatedDate(now);
		relinkRepository.save(relink);
	}

	static String reasonOf(SbomComponent oldRow) {
		return "canonical re-link from " + oldRow.getUuid() + ", form " + SbomComponentService.CANONICAL_FORM_VERSION;
	}

	/** Item 4, support, at the pair's first meeting. */
	private void firstSupport(UUID org, SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow,
			Set<String> extraTargets, String reason) {
		Optional<SbomComponentSupport> source = supportRepository.findBySbomComponentUuid(oldRow.getUuid());
		Optional<SbomComponentSupport> target = supportRepository.findBySbomComponentUuid(newRow.getUuid());
		// Support rows first (round 6): a row of another organisation on either side ends the decision.
		boolean sourceMismatch = mismatched(org, source, oldRow);
		boolean targetMismatch = mismatched(org, target, newRow);
		if (sourceMismatch || targetMismatch) {
			relink.setSupportOutcome(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED);
			return;
		}
		relink.setSupportSourceRevision(source.map(SbomComponentSupport::getRevision).orElse(null));
		if (!caseOrEscapesOnly(oldRow.getCanonicalPurl(), newRow.getCanonicalPurl())) {
			relink.setSupportOutcome(RelinkSupportOutcome.QUALIFIER_CHANGE_NOT_COPIED);
			return;
		}
		if (targetCount(org, oldRow, extraTargets) > 1) {
			relink.setSupportOutcome(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED);
			return;
		}
		if (source.isEmpty()) {
			relink.setSupportOutcome(RelinkSupportOutcome.NONE);
			return;
		}
		if (SupportData.ruleOwned(source.get().getSupportData())) {
			relink.setSupportOutcome(RelinkSupportOutcome.RULE_OWNED_LEFT);
			return;
		}
		if (target.isPresent()) {
			targetHadSupport(relink, oldRow, newRow);
			return;
		}
		applyCopy(relink, oldRow, newRow,
				sbomComponentService.copySupportForRelink(org, source.get(), newRow, null, reason), source.get());
	}

	/** Item 4a, support, at a later meeting of the pair. */
	private void recheckSupport(UUID org, SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow,
			Set<String> extraTargets, String reason) {
		// A held pair is a recorded decision: nothing written, nothing recorded.
		if (relink.getSupportOutcome().held()) return;
		Optional<SbomComponentSupport> source = supportRepository.findBySbomComponentUuid(oldRow.getUuid());
		if (mismatched(org, source, oldRow)) {
			relink.setSupportOutcome(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED);
			return;
		}
		if (source.isEmpty()) return;
		if (Objects.equals(source.get().getRevision(), relink.getSupportSourceRevision())) return;
		// Rule-owned support follows the rule pass.
		if (SupportData.ruleOwned(source.get().getSupportData())) return;
		if (!caseOrEscapesOnly(oldRow.getCanonicalPurl(), newRow.getCanonicalPurl())) return;
		// (b) again, now, after the revision was read; checked before the target's revision.
		int targets = targetCount(org, oldRow, extraTargets);
		if (targets > 1) {
			relink.setSupportOutcome(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED);
			log.warn("canonical re-link: old row {} is merged again ({} targets); support edit not carried to row {},"
					+ " pair held", oldRow.getUuid(), targets, newRow.getUuid());
			return;
		}
		applyCopy(relink, oldRow, newRow, sbomComponentService.copySupportForRelink(org, source.get(), newRow,
				relink.getSupportTargetRevision(), reason), source.get());
	}

	private void applyCopy(SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow,
			RelinkSupportCopy copy, SbomComponentSupport source) {
		switch (copy.result()) {
			case COPIED -> {
				relink.setSupportOutcome(RelinkSupportOutcome.COPIED);
				relink.setSupportSourceRevision(source.getRevision());
				relink.setSupportTargetRevision(copy.targetRevision());
			}
			case TARGET_CHANGED -> targetHadSupport(relink, oldRow, newRow);
			// The copy write logged its WARN; the revisions stay as they were.
			case ORGANISATION_MISMATCH -> relink.setSupportOutcome(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED);
		}
	}

	private static void targetHadSupport(SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow) {
		if (RelinkSupportOutcome.TARGET_HAD_SUPPORT != relink.getSupportOutcome()) {
			log.warn("canonical re-link: new row {} already has support; support of old row {} not copied",
					newRow.getUuid(), oldRow.getUuid());
		}
		relink.setSupportOutcome(RelinkSupportOutcome.TARGET_HAD_SUPPORT);
	}

	/** Item 3a's org check of a support row read by its unique key: true (and one WARN) for a row of another org. */
	private static boolean mismatched(UUID org, Optional<SbomComponentSupport> row, SbomComponent component) {
		if (row.isEmpty() || org.equals(row.get().getOrg())) return false;
		log.warn("canonical re-link: support row of org {} on row {}, relink org {}", row.get().getOrg(),
				component.getUuid(), org);
		return true;
	}

	/** Item 4, MANUAL overlay, at the pair's first meeting: copied for every pair, splits included. */
	private void firstOverlay(UUID org, SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow,
			String reason) {
		RelinkOverlayCopy copy = overlayService.copyManualForRelink(org, oldRow.getCanonicalPurl(),
				newRow.getCanonicalPurl(), null, reason);
		relink.setOverlaySourceRevision(copy.sourceRevision());
		switch (copy.result()) {
			case COPIED -> {
				relink.setOverlayOutcome(RelinkOverlayOutcome.COPIED);
				relink.setOverlayTargetRevision(copy.targetRevision());
			}
			case TARGET_CHANGED -> relink.setOverlayOutcome(RelinkOverlayOutcome.TARGET_HAD_MANUAL);
			case NO_SOURCE -> relink.setOverlayOutcome(RelinkOverlayOutcome.NONE);
		}
	}

	/** Item 4a, MANUAL overlay, at a later meeting of the pair. */
	private void recheckOverlay(UUID org, SbomComponentRelink relink, SbomComponent oldRow, SbomComponent newRow,
			String reason) {
		Integer current = overlayService.manualComponentRevision(org, oldRow.getCanonicalPurl());
		if (null == current || current.equals(relink.getOverlaySourceRevision())) return;
		RelinkOverlayCopy copy = overlayService.copyManualForRelink(org, oldRow.getCanonicalPurl(),
				newRow.getCanonicalPurl(), relink.getOverlayTargetRevision(), reason);
		switch (copy.result()) {
			case COPIED -> {
				relink.setOverlayOutcome(RelinkOverlayOutcome.COPIED);
				relink.setOverlaySourceRevision(copy.sourceRevision());
				relink.setOverlayTargetRevision(copy.targetRevision());
			}
			case TARGET_CHANGED -> relink.setOverlayOutcome(RelinkOverlayOutcome.TARGET_HAD_MANUAL);
			case NO_SOURCE -> { }
		}
	}

	/**
	 * Item 4 (a): the two canonicals have the same qualifiers and subpath and differ only in letter case or escapes
	 * of the other coordinates. Anything unparseable is not (a): fail-safe, the pair is held.
	 */
	static boolean caseOrEscapesOnly(String oldCanonical, String newCanonical) {
		if (!SbomComponentService.onlyCaseOrEscapesDiffer(oldCanonical, newCanonical)) return false;
		try {
			PackageURL a = new PackageURL(oldCanonical.replace("+", "%2B"));
			PackageURL b = new PackageURL(newCanonical.replace("+", "%2B"));
			return Objects.equals(null == a.getQualifiers() ? Map.of() : a.getQualifiers(),
					null == b.getQualifiers() ? Map.of() : b.getQualifiers())
					&& Objects.equals(a.getSubpath(), b.getSubpath());
		} catch (MalformedPackageURLException e) {
			return false;
		}
	}

	/**
	 * Item 4 (b): the number of distinct targets of the old row in the relink organisation, read by one statement
	 * (the mappings' corrected canonicals and the relink rows' new canonicals), grouped as
	 * {@code purlsSemanticallyEqual} groups them, plus {@code extraTargets}.
	 */
	int targetCount(UUID org, SbomComponent oldRow, Collection<String> extraTargets) {
		Set<String> keys = new HashSet<>();
		for (TargetRow row : relinkRepository.findTargetSet(org, oldRow.getUuid())) {
			String canonical = Boolean.TRUE.equals(row.getRelinked()) || null == row.getPurl() ? row.getPurl()
					: Utils.correctedCanonicalPurl(row.getPurl(), oldRow.getCanonicalPurl());
			if (null == canonical) canonical = oldRow.getCanonicalPurl();
			keys.add(semanticKeyOf(canonical));
		}
		for (String extra : extraTargets) keys.add(semanticKeyOf(extra));
		return keys.size();
	}

	private static String semanticKeyOf(String canonical) {
		String key = Utils.purlSemanticKey(canonical);
		return null == key ? canonical : key;
	}

	// ===================================================================
	// The detector (3.1 item 5)
	// ===================================================================

	/**
	 * The facts a repoint stranded in one organisation: a person's ATTESTED, not rule-owned support row on an
	 * orphaned component row, and a MANUAL COMPONENT overlay on an unmapped canonical, each either (i) with no
	 * relink row of the org and a mapped row of the org with the same folded coordinates and without the fact, or
	 * (ii) with an edit after its last carry on a relink pair that is not held. Every read is the org's.
	 * Package-private for the tests; {@link #reportStrandedFacts} logs it.
	 */
	StrandedFacts strandedFacts(UUID org) {
		List<UUID> lostSupport = new ArrayList<>();
		for (OrphanedSupportRow row : relinkRepository.findOrphanedSupportRows(org)) {
			if (strandedSupport(org, row)) lostSupport.add(row.getComponentUuid());
		}
		List<String> lostOverlays = new ArrayList<>();
		for (OrphanedOverlayRow row : relinkRepository.findOrphanedManualOverlays(org)) {
			if (strandedOverlay(org, row)) lostOverlays.add(row.getCanonicalPurl());
		}
		return new StrandedFacts(List.copyOf(lostSupport), List.copyOf(lostOverlays));
	}

	/** Runs the detector for one organisation and writes one WARN when it counts anything. */
	public StrandedFacts reportStrandedFacts(UUID org) {
		try {
			StrandedFacts facts = strandedFacts(org);
			if (facts.lostSupportCount() > 0 || facts.lostOverlayCount() > 0) {
				log.warn("canonical re-link detector: org {} has {} stranded support row(s) (old rows {}) and {}"
						+ " stranded MANUAL overlay(s) (canonicals {})", org, facts.lostSupportCount(),
						facts.lostSupport().stream().limit(DETECTOR_EXAMPLES).toList(), facts.lostOverlayCount(),
						facts.lostOverlays().stream().limit(DETECTOR_EXAMPLES).map(LogSafe::text).toList());
			}
			return facts;
		} catch (RuntimeException e) {
			log.error("canonical re-link detector failed for org {}", org, e);
			return new StrandedFacts(List.of(), List.of());
		}
	}

	private boolean strandedSupport(UUID org, OrphanedSupportRow row) {
		SupportData sd;
		try {
			sd = SupportData.parse(row.getPayload());
		} catch (RuntimeException e) {
			return false;
		}
		if (null == sd || SupportState.ATTESTED != sd.state() || SupportData.ruleOwned(sd)) return false;
		List<SbomComponentRelink> relinks = relinkRepository.findByOrgAndOldComponentUuid(org, row.getComponentUuid());
		if (relinks.isEmpty()) {
			return mappedSiblings(org, row.getComponentUuid(), row.getCanonicalPurl(), row.getName(), row.getVersion())
					.stream().anyMatch(c -> supportRepository.findBySbomComponentUuid(c.getUuid())
							.filter(s -> org.equals(s.getOrg())).isEmpty());
		}
		// (ii): the target set read now; the old row is orphaned, so it is the relink rows' new canonicals.
		Set<String> targets = new HashSet<>();
		relinks.forEach(r -> targets.add(semanticKeyOf(r.getNewCanonicalPurl())));
		if (targets.size() != 1) return false;
		return relinks.stream().anyMatch(r -> !r.getSupportOutcome().held()
				&& caseOrEscapesOnly(r.getOldCanonicalPurl(), r.getNewCanonicalPurl())
				&& !Objects.equals(row.getRevision(), r.getSupportSourceRevision()));
	}

	private boolean strandedOverlay(UUID org, OrphanedOverlayRow row) {
		List<SbomComponentRelink> relinks = relinkRepository.findByOrgAndOldCanonicalPurl(org, row.getCanonicalPurl());
		if (relinks.isEmpty()) {
			String[] nameVersion = nameAndVersionOf(row.getCanonicalPurl());
			if (null == nameVersion) return false;
			return mappedSiblings(org, null, row.getCanonicalPurl(), nameVersion[0], nameVersion[1]).stream()
					.anyMatch(c -> !overlayService.hasManualRow(org, c.getCanonicalPurl()));
		}
		// Item 5: a fact carried with no edit after its last carry is not counted, whatever later happens to an
		// older generation of the same canonical text (a null-revision row of a collected, re-minted old row).
		return relinks.stream().noneMatch(r -> Objects.equals(row.getRevision(), r.getOverlaySourceRevision()));
	}

	/**
	 * The org's mapped rows other than {@code oldUuid} whose folded coordinates equal {@code canonical}'s (a
	 * detector heuristic, never an identity), read by name, in any case, and version.
	 */
	private List<SbomComponent> mappedSiblings(UUID org, UUID oldUuid, String canonical, String name, String version) {
		String folded = Utils.purlFoldedCoordinates(canonical);
		if (null == folded || null == name) return List.of();
		return sbomComponentRepository.findMappedCandidatesByOrgFoldedNameVersion(org, name, version).stream()
				.filter(c -> !c.getUuid().equals(oldUuid) && !c.getCanonicalPurl().equals(canonical)
						&& folded.equals(Utils.purlFoldedCoordinates(c.getCanonicalPurl())))
				.toList();
	}

	private static String[] nameAndVersionOf(String canonical) {
		try {
			PackageURL p = new PackageURL(canonical.replace("+", "%2B"));
			return new String[] {p.getName(), p.getVersion()};
		} catch (MalformedPackageURLException | RuntimeException e) {
			return null;
		}
	}

	// ===================================================================
	// The one-off run (3.1 item 6)
	// ===================================================================

	/**
	 * The one-off run over rows a repoint stranded before the re-link existed, at most once per process (the
	 * scheduler's first sweep tick). Idempotent: a pair it already recorded is only re-checked.
	 */
	public void runOneOffRelinkOnce() {
		if (!oneOffRunDone.compareAndSet(false, true)) return;
		for (UUID org : relinkRepository.findOrgsWithOrphanedFacts()) {
			try {
				runOneOffRelink(org);
			} catch (RuntimeException e) {
				log.error("canonical re-link one-off run failed for org {}", org, e);
			}
		}
	}

	/**
	 * The one-off run for one organisation (3.1 item 6): for each orphaned support row and MANUAL overlay the
	 * detector counts, the pairs are rebuilt from the old row and the org's mapped rows of the same folded
	 * coordinates that a mapping's {@code exact_purl} corrects to from the old canonical, and item 4 runs for each
	 * as for a live repoint, one old row per transaction. Then the rule pass for the new keys and the detector.
	 */
	public StrandedFacts runOneOffRelink(UUID org) {
		StrandedFacts before = strandedFacts(org);
		Set<UUID> oldRows = new LinkedHashSet<>(before.lostSupport());
		for (String canonical : before.lostOverlays()) {
			sbomComponentRepository.findByOrgAndCanonicalPurl(org, canonical).ifPresent(sc -> oldRows.add(sc.getUuid()));
		}
		Set<String> newKeys = new LinkedHashSet<>();
		for (UUID oldUuid : oldRows) {
			try {
				newKeys.addAll(self.relinkOrphan(org, oldUuid));
			} catch (RuntimeException e) {
				log.error("canonical re-link one-off run failed for old row {} of org {}", oldUuid, org, e);
			}
		}
		sbomComponentService.applyOverlayRulesAfterCommit(org, newKeys);
		return reportStrandedFacts(org);
	}

	/** One old row of the one-off run, in its own transaction. Answers the new keys of its admitted pairs. */
	@Transactional
	public Set<String> relinkOrphan(UUID org, UUID oldUuid) {
		SbomComponent oldRow = sbomComponentRepository.findById(oldUuid).orElse(null);
		if (null == oldRow) return Set.of();
		if (!org.equals(oldRow.getOrg())) {
			log.warn("canonical re-link refused: old row {} of org {} met by the one-off run of org {}", oldUuid,
					oldRow.getOrg(), org);
			return Set.of();
		}
		String[] nameVersion = nameAndVersionOf(oldRow.getCanonicalPurl());
		Map<UUID, SbomComponent> candidates = new LinkedHashMap<>();
		Object recordName = null == oldRow.getRecordData() ? null : oldRow.getRecordData().get("name");
		Object recordVersion = null == oldRow.getRecordData() ? null : oldRow.getRecordData().get("version");
		if (null != recordName) {
			mappedSiblings(org, oldUuid, oldRow.getCanonicalPurl(), recordName.toString(),
					null == recordVersion ? null : recordVersion.toString()).forEach(c -> candidates.put(c.getUuid(), c));
		}
		if (null != nameVersion) {
			mappedSiblings(org, oldUuid, oldRow.getCanonicalPurl(), nameVersion[0], nameVersion[1])
					.forEach(c -> candidates.putIfAbsent(c.getUuid(), c));
		}
		List<SbomComponent> paired = candidates.values().stream()
				.filter(c -> relinkRepository.findMappedExactPurls(org, c.getUuid()).stream()
						.anyMatch(exact -> null != exact && Utils.purlsSemanticallyEqual(
								Utils.correctedCanonicalPurl(exact, oldRow.getCanonicalPurl()), c.getCanonicalPurl())))
				.toList();
		if (paired.isEmpty()) return Set.of();
		Set<String> extraTargets = new LinkedHashSet<>();
		paired.forEach(c -> extraTargets.add(c.getCanonicalPurl()));
		Set<String> newKeys = new LinkedHashSet<>();
		for (SbomComponent newRow : paired) {
			if (!admitted(org, oldRow, newRow)) continue;
			newKeys.add(newRow.getCanonicalPurl());
			meet(org, oldRow, newRow, extraTargets);
		}
		return newKeys;
	}
}
