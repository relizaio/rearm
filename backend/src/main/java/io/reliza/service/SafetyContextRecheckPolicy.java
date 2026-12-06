/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.reliza.common.Utils;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.TrustAction;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;

/**
 * SAFE-3: the pure rules of the safety-level recheck after an SBOM reconcile (architecture 3.5).
 * No Spring, no I/O. One matching rule for the import's phase A, the rematch and the flags.
 */
public final class SafetyContextRecheckPolicy {

	/** statusReason of a rematched row whose purl the settled inventory lacks (O14). */
	public static final String REASON_NOT_IN_SBOM = "Component not in the release SBOM";
	/** statusReason of a rematched row whose release no longer exists (O17). */
	public static final String REASON_RELEASE_GONE = "The release no longer exists";
	/** statusReason of a row closed because the identity's ACTIVE record has its hash (O13). */
	public static final String REASON_IDENTICAL = "Identical to the level already accepted";
	/** rejectReason of a row the stored import mode rejects (O12). */
	public static final String REASON_REJECTED_BY_MODE = "Rejected by the upload's import mode";
	/** statusReason of a pending proposal the flags unmatched (F1). */
	public static final String REASON_NOT_IN_SBOM_AFTER_RECONCILE = "Component not in the release SBOM after its last processing";
	/** SAFE-36: statusReason of an UNMATCHED row on a release carrying a BOM document that could not be analysed. */
	public static final String REASON_NOT_IN_ANALYSED_SBOM =
		"Component not in the analysed release SBOM; a BOM document on the release could not be analysed";
	/** SAFE-36: statusReason the flags write on such a release (F1, F8). */
	public static final String REASON_NOT_IN_ANALYSED_SBOM_AFTER_RECONCILE =
		"Component not in the analysed release SBOM after its last processing; a BOM document on the release could not be analysed";

	private SafetyContextRecheckPolicy() {}

	/**
	 * SAFE-36: whether every BOM document of the release's inventory was analysed
	 * (ANALYSED) or at least one ReARM stored could not be (NOT_ANALYSABLE_BOM_PRESENT).
	 */
	public enum InventoryCoverage { ANALYSED, NOT_ANALYSABLE_BOM_PRESENT }

	/** NOT_ANALYSABLE_BOM_PRESENT when {@code rc} counts a not-analysable BOM document, else ANALYSED (null included). */
	public static InventoryCoverage coverageOf(SbomComponentService.ReleaseComponentPurls rc) {
		return rc != null && rc.notAnalysableBomCount() > 0
			? InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT : InventoryCoverage.ANALYSED;
	}

	/** How a purl matched the release inventory; RELEASE_GONE when the release no longer exists. */
	public enum Match { MATCHED, UNMATCHED, AMBIGUOUS, RELEASE_GONE }

	/** The match and, for MATCHED only, the inventory component. */
	public record MatchResult(Match match, UUID component) {
		public static final MatchResult RELEASE_GONE = new MatchResult(Match.RELEASE_GONE, null);
	}

	/** The inventory keyed by canonical purl: each purl's components. */
	public static Map<String, Set<UUID>> inventoryIndex(SbomComponentService.ReleaseComponentPurls rc) {
		Map<String, Set<UUID>> index = new LinkedHashMap<>();
		if (rc == null || rc.canonicalByComponent() == null) return index;
		rc.canonicalByComponent().forEach((componentUuid, purl) -> {
			String canonical = canonical(purl);
			if (canonical != null) index.computeIfAbsent(canonical, k -> new LinkedHashSet<>()).add(componentUuid);
		});
		return index;
	}

	/** One component for the canonical purl: MATCHED; several: AMBIGUOUS; none: UNMATCHED. */
	public static MatchResult match(String purl, Map<String, Set<UUID>> index) {
		String canonical = canonical(purl);
		Set<UUID> matches = canonical == null ? Set.of() : index.getOrDefault(canonical, Set.of());
		if (matches.isEmpty()) return new MatchResult(Match.UNMATCHED, null);
		if (matches.size() > 1) return new MatchResult(Match.AMBIGUOUS, null);
		return new MatchResult(Match.MATCHED, matches.iterator().next());
	}

	static String canonical(String purl) {
		if (purl == null || purl.isBlank()) return null;
		try {
			return Utils.canonicalizePurl(purl);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * What {@link #decide} reads for one re-read SBOM_PENDING row. {@code row} is the proposal as
	 * stored; {@code atImport} its recorded {@code uploadFawAtTarget} and {@code now} the recorded
	 * credential's answer now (REQ-322), each null when absent; {@code baseline} is SAFE-2's
	 * baseline for the row (null with RELEASE_GONE); {@code otherLineagePending} whether a PENDING
	 * proposal at the identity exists with another uuid and another lineage; {@code coverage} that of
	 * the inventory the row was matched against (SAFE-36; null reads ANALYSED);
	 * {@code rejectedLevelHeld} whether a reviewer's rejection holds the row's level (SAFE-68,
	 * {@code SafetyContextService.rejectedLevelHeld}; false with RELEASE_GONE).
	 */
	public record RecheckInput(SafetyContextProposalData row, MatchResult match, ImportAuthorityCheck atImport,
			ImportAuthorityCheck now, Optional<SafetyContextRecordData> activeAtIdentity, Baseline baseline,
			boolean otherLineagePending, InventoryCoverage coverage, boolean rejectedLevelHeld) {}

	/** What the writer does with the row: accept it, keep it PENDING, or close it SUPERSEDED or REJECTED. */
	public enum Action { ACCEPT, STAGE, SUPERSEDE, REJECT }

	/**
	 * The recheck's decision for one row. The writer copies every field onto the row;
	 * {@code setConflictFlag} true sets {@code conflictFlag} (false keeps it as stored);
	 * {@code flagOtherLineages} tells the writer to set and save {@code conflictFlag} on the other
	 * lineages' PENDING rows at the identity that lack it.
	 */
	public record RecheckOutcome(Action action, MatchStatus matchStatus, UUID sbomComponentUuid, GateRule gateRule,
			String statusReason, LevelChange levelChange, UUID comparedRecordUuid, ComparedWith comparedWith,
			List<Note> addNotes, boolean setConflictFlag, boolean flagOtherLineages) {}

	/**
	 * The only decider of a rematched row (REQ-306; architecture 3.6, rows O1-O17 and O19-O21).
	 * Evaluates the import writer's steps in the import writer's order
	 * ({@code SafetyContextImportWriter.importAll}; a change to one order is made to the other):
	 * (1) release gone, (2) identity no-op, (3) baseline compare and cross-document note, (4) forced
	 * stage rules in phase-A precedence (INTRA_ASSET_CONFLICT, the match rule, then
	 * NO_FINDING_ANALYSIS_WRITE unless the import-time and the current authority are both YES),
	 * (5) the trust gate, (6) the stored import mode, then the rejected-level hold (SAFE-68: an
	 * automatic acceptance of a held level stages with PREVIOUSLY_REJECTED), (7) the other-lineage
	 * conflict flags. The
	 * stored SBOM_PENDING gate rule is never an input, nor is the stored UNMATCHED of a row carrying
	 * INVENTORY_NOT_ANALYSABLE (SAFE-36 REQ-3621: a match the server could not make). With coverage
	 * NOT_ANALYSABLE_BOM_PRESENT an UNMATCHED match adds the note INVENTORY_NOT_ANALYSABLE after
	 * RECHECKED_AFTER_RECONCILE and, unless intra, statusReason REASON_NOT_IN_ANALYSED_SBOM
	 * (REQ-3614). Pure: calls only
	 * {@link SafetyContextTrustPolicy#gate} and {@code resolver.resolve}.
	 */
	public static RecheckOutcome decide(RecheckInput in, ImportVerdictResolver resolver) {
		SafetyContextProposalData row = in.row();
		MatchResult m = in.match();
		boolean intra = row.getGateRule() == GateRule.INTRA_ASSET_CONFLICT;
		List<Note> notes = new ArrayList<>();
		notes.add(Note.RECHECKED_AFTER_RECONCILE);

		// Step 1: the release is gone; no identity, baseline, authority or lineage read.
		if (m.match() == Match.RELEASE_GONE) {
			return new RecheckOutcome(Action.STAGE, MatchStatus.UNMATCHED, null,
				intra ? GateRule.INTRA_ASSET_CONFLICT : GateRule.UNMATCHED,
				intra ? row.getStatusReason() : REASON_RELEASE_GONE,
				row.getLevelChange(), row.getComparedRecordUuid(), row.getComparedWith(), notes, false, false);
		}
		boolean notAnalysable = in.coverage() == InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT;
		if (m.match() == Match.UNMATCHED && notAnalysable) notes.add(Note.INVENTORY_NOT_ANALYSABLE);
		MatchStatus matchStatus = matchStatusOf(m.match());
		UUID component = m.match() == Match.MATCHED ? m.component() : null;
		String statusReason = intra ? row.getStatusReason()
			: m.match() == Match.UNMATCHED ? (notAnalysable ? REASON_NOT_IN_ANALYSED_SBOM : REASON_NOT_IN_SBOM)
			: null;
		GateRule forced = intra ? GateRule.INTRA_ASSET_CONFLICT
			: m.match() == Match.UNMATCHED ? GateRule.UNMATCHED
			: m.match() == Match.AMBIGUOUS ? GateRule.AMBIGUOUS
			: null;

		// Step 2: identical to the identity's ACTIVE record: the stored row is closed.
		Optional<SafetyContextRecordData> active = in.activeAtIdentity() == null ? Optional.empty() : in.activeAtIdentity();
		if (active.isPresent() && row.getSourceAssertionHash() != null
				&& row.getSourceAssertionHash().equals(active.get().getSourceAssertionHash())) {
			boolean undecidedUnmatched = row.getGateRule() == GateRule.UNMATCHED
				&& row.getNotes() != null && row.getNotes().contains(Note.INVENTORY_NOT_ANALYSABLE);
			GateRule kept = forced != null ? forced
				: row.getGateRule() == GateRule.SBOM_PENDING || undecidedUnmatched ? null
				: row.getGateRule();
			return new RecheckOutcome(Action.SUPERSEDE, matchStatus, component, kept, REASON_IDENTICAL,
				row.getLevelChange(), row.getComparedRecordUuid(), row.getComparedWith(), notes, false, false);
		}

		// Step 3: SAFE-2's baseline, and the cross-document note against the ACTIVE record.
		Baseline baseline = in.baseline();
		LevelChange change = baseline.levelChange();
		UUID comparedRecord = baseline.record() == null ? null : baseline.record().getUuid();
		boolean conflict = false;
		if (active.isPresent() && change != LevelChange.UNCHANGED
				&& !Objects.equals(row.getSourceDocumentHash(), active.get().getSourceDocumentHash())) {
			notes.add(Note.CROSS_DOC_CONFLICT);
			conflict = true;
		}

		// Step 4: forced stage rules; step 5: the gate.
		if (forced == null && !(in.atImport() == ImportAuthorityCheck.YES && in.now() == ImportAuthorityCheck.YES)) {
			forced = GateRule.NO_FINDING_ANALYSIS_WRITE;
		}
		GateRule rule;
		TrustAction gateAction;
		if (forced != null) {
			rule = forced;
			gateAction = TrustAction.STAGE;
		} else {
			SafetyContextTrustPolicy.Gate gate = SafetyContextTrustPolicy.gate(row.getIssuerClassEffective(),
				row.getLevelNote(), row.getLevelRank(), change);
			rule = gate.rule();
			gateAction = gate.action();
		}

		// Step 6: the stored import mode.
		TrustAction action = resolver.resolve(gateAction, row.getImportMode()).action();
		if (action == TrustAction.REJECT) {
			return new RecheckOutcome(Action.REJECT, matchStatus, component, rule, statusReason, change,
				comparedRecord, baseline.comparedWith(), notes, conflict, false);
		}
		if (action == TrustAction.STAGE && gateAction == TrustAction.AUTO_ACCEPT) {
			notes.add(Note.USER_MODE_STAGE);
		}
		// SAFE-68: the rejected-level hold, after the import mode.
		if (action == TrustAction.AUTO_ACCEPT && in.rejectedLevelHeld()) {
			action = TrustAction.STAGE;
			rule = GateRule.PREVIOUSLY_REJECTED;
		}

		// Step 7: other lineages pending at the identity.
		boolean flagOthers = false;
		if (in.otherLineagePending()) {
			if (!notes.contains(Note.CROSS_DOC_CONFLICT)) notes.add(Note.CROSS_DOC_CONFLICT);
			conflict = true;
			flagOthers = true;
		}
		return new RecheckOutcome(action == TrustAction.AUTO_ACCEPT ? Action.ACCEPT : Action.STAGE, matchStatus,
			component, rule, statusReason, change, comparedRecord, baseline.comparedWith(), notes, conflict, flagOthers);
	}

	/** The {@code acceptedVia} of an automatic accept, as at import: AUTO_SELF for a SELF issuer, else AUTO_VENDOR. */
	public static AcceptedVia autoAcceptedVia(SafetyContextProposalData row) {
		return row.getIssuerClassEffective() == IssuerClass.SELF ? AcceptedVia.AUTO_SELF : AcceptedVia.AUTO_VENDOR;
	}

	private static MatchStatus matchStatusOf(Match m) {
		return switch (m) {
			case MATCHED -> MatchStatus.MATCHED;
			case AMBIGUOUS -> MatchStatus.AMBIGUOUS;
			case UNMATCHED, RELEASE_GONE -> MatchStatus.UNMATCHED;
		};
	}

	/** What the flags do to a pending proposal (REQ-310). */
	public enum FlagAction {
		/** Nothing is written. */
		UNCHANGED,
		/** F1: UNMATCHED, component cleared, note NOT_IN_RELEASE_INVENTORY, statusReason set, gateRule kept. */
		UNMATCH,
		/** F2: MATCHED with {@code component}, note removed, statusReason cleared. */
		REMATCH,
		/** F8 (SAFE-36): note INVENTORY_NOT_ANALYSABLE added, statusReason set unless intra. */
		MARK_NOT_ANALYSABLE,
		/** F9 (SAFE-36): note INVENTORY_NOT_ANALYSABLE removed, statusReason recomputed unless intra. */
		CLEAR_NOT_ANALYSABLE
	}

	/** The flag outcome of a pending proposal; {@code component} is set for REMATCH only. */
	public record FlagOutcome(FlagAction action, UUID component) {
		public static final FlagOutcome UNCHANGED = new FlagOutcome(FlagAction.UNCHANGED, null);
	}

	/**
	 * Rows F1-F3, F7, F8 and F9 for a proposal, first match wins (SAFE-36 REQ-3615): F1 a PENDING
	 * MATCHED proposal whose purl the settled inventory lacks is unmatched; F2 a PENDING UNMATCHED one
	 * carrying NOT_IN_RELEASE_INVENTORY whose purl is back once is matched again; F8 a PENDING
	 * UNMATCHED one without INVENTORY_NOT_ANALYSABLE whose purl is still unmatched on an inventory
	 * with a not-analysable BOM gets the note; F9 one carrying both INVENTORY_NOT_ANALYSABLE and
	 * NOT_IN_RELEASE_INVENTORY loses the note once the coverage is ANALYSED or its purl is not
	 * unmatched. A row carrying INVENTORY_NOT_ANALYSABLE without NOT_IN_RELEASE_INVENTORY is the
	 * rematch unit's (REQ-3620) and unchanged here; everything else is unchanged.
	 */
	public static FlagOutcome flag(SafetyContextProposalData pending, MatchResult m, InventoryCoverage coverage) {
		if (pending.getStatus() != ProposalStatus.PENDING || m == null) return FlagOutcome.UNCHANGED;
		if (pending.getMatchStatus() == MatchStatus.MATCHED && m.match() == Match.UNMATCHED) {
			return new FlagOutcome(FlagAction.UNMATCH, null);
		}
		boolean noted = hasNote(pending, Note.NOT_IN_RELEASE_INVENTORY);
		if (noted && pending.getMatchStatus() == MatchStatus.UNMATCHED && m.match() == Match.MATCHED) {
			return new FlagOutcome(FlagAction.REMATCH, m.component());
		}
		boolean notAnalysable = coverage == InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT;
		boolean markedNotAnalysable = hasNote(pending, Note.INVENTORY_NOT_ANALYSABLE);
		if (!markedNotAnalysable && pending.getMatchStatus() == MatchStatus.UNMATCHED
				&& m.match() == Match.UNMATCHED && notAnalysable) {
			return new FlagOutcome(FlagAction.MARK_NOT_ANALYSABLE, null);
		}
		if (markedNotAnalysable && noted && (!notAnalysable || m.match() != Match.UNMATCHED)) {
			return new FlagOutcome(FlagAction.CLEAR_NOT_ANALYSABLE, null);
		}
		return FlagOutcome.UNCHANGED;
	}

	/** Whether the row's notes contain {@code note}; null-safe. */
	static boolean hasNote(SafetyContextProposalData row, Note note) {
		return row.getNotes() != null && row.getNotes().contains(note);
	}

	/**
	 * Rows st1-st3 for a record (SAFE-3 F4-F7, SAFE-36): the new {@code uploadReleaseInventory} stamp,
	 * or empty when nothing changes. {@code current} is the record's stored stamp (null when never
	 * checked). st1 an unmatched purl on an ANALYSED inventory reads NOT_IN_INVENTORY; st2 on an
	 * inventory with a not-analysable BOM NOT_IN_ANALYSED_INVENTORY; st3 a matched or ambiguous purl
	 * moves either back to IN_INVENTORY.
	 */
	public static Optional<ReleaseInventory> flag(SafetyContextRecordData active, ReleaseInventory current, MatchResult m,
			InventoryCoverage coverage) {
		if (active.getStatus() != RecordStatus.ACTIVE || m == null) return Optional.empty();
		if (m.match() == Match.UNMATCHED) {
			ReleaseInventory stamp = coverage == InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT
				? ReleaseInventory.NOT_IN_ANALYSED_INVENTORY : ReleaseInventory.NOT_IN_INVENTORY;
			return current == stamp ? Optional.empty() : Optional.of(stamp);
		}
		if ((m.match() == Match.MATCHED || m.match() == Match.AMBIGUOUS)
				&& (current == ReleaseInventory.NOT_IN_INVENTORY || current == ReleaseInventory.NOT_IN_ANALYSED_INVENTORY)) {
			return Optional.of(ReleaseInventory.IN_INVENTORY);
		}
		return Optional.empty();
	}
}
