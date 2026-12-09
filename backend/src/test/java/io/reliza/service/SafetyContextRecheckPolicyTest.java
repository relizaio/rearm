/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.service.SafetyContextRecheckPolicy.Action;
import io.reliza.service.SafetyContextRecheckPolicy.FlagAction;
import io.reliza.service.SafetyContextRecheckPolicy.FlagOutcome;
import io.reliza.service.SafetyContextRecheckPolicy.InventoryCoverage;
import io.reliza.service.SafetyContextRecheckPolicy.Match;
import io.reliza.service.SafetyContextRecheckPolicy.MatchResult;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckInput;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckOutcome;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;

/** SAFE-3 architecture 4.1: p1 outcome grid, p2 flag grid, p3 authority conjunction, p4 match rule. */
class SafetyContextRecheckPolicyTest {

	private static final ImportVerdictResolver RESOLVER = new ImportVerdictResolver();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COMP = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID COMP2 = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
	private static final UUID UPLOADER = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final String PURL = "pkg:npm/pump@1.0.0";
	private static final String WAITING = "Waiting for the release's SBOM to finish processing";
	private static final String INTRA_REASON = "The asset declares more than one level for this scheme";
	private static final ImportAuthorityCheck YES = ImportAuthorityCheck.YES;
	private static final ImportAuthorityCheck NO = ImportAuthorityCheck.NO;
	private static final ImportAuthorityCheck UNKNOWN = ImportAuthorityCheck.UNKNOWN;

	private static final MatchResult MATCHED = new MatchResult(Match.MATCHED, COMP);
	private static final MatchResult UNMATCHED = new MatchResult(Match.UNMATCHED, null);
	private static final MatchResult AMBIGUOUS = new MatchResult(Match.AMBIGUOUS, null);

	/** A stored SBOM_PENDING row as phase A leaves it. */
	private static SafetyContextProposalData row(IssuerClass issuer, LevelNote note, Integer rank, ImportMode mode) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(ORG);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(COMP);
		d.setComponentPurl(PURL);
		d.setSchemeKey("IEC_62304");
		d.setIssuerClassEffective(issuer);
		d.setLevelNote(note);
		d.setLevelRank(rank);
		d.setLevelRaw("C");
		d.setImportMode(mode);
		d.setGateRule(GateRule.SBOM_PENDING);
		d.setMatchStatus(MatchStatus.SBOM_PENDING);
		d.setStatusReason(WAITING);
		d.setSourceAssertionHash("assert-1");
		d.setSourceDocumentHash("doc-1");
		d.setLineageKey("lineage-1");
		d.setUploadedBy(UPLOADER);
		return d;
	}

	private static SafetyContextProposalData self() {
		return row(IssuerClass.SELF, LevelNote.OK, 3, ImportMode.AUTO_ACCEPT);
	}

	private static SafetyContextProposalData intra() {
		SafetyContextProposalData d = self();
		d.setGateRule(GateRule.INTRA_ASSET_CONFLICT);
		d.setStatusReason(INTRA_REASON);
		return d;
	}

	private static SafetyContextRecordData record(String assertionHash, String documentHash) {
		SafetyContextRecordData r = new SafetyContextRecordData();
		r.setUuid(UUID.randomUUID());
		r.setOrg(ORG);
		r.setComponentPurl(PURL);
		r.setSourceAssertionHash(assertionHash);
		r.setSourceDocumentHash(documentHash);
		return r;
	}

	private static final SafetyContextRecordData COMPARED = record("assert-old", "doc-old");
	private static final SafetyContextRecordData ACTIVE_SAME_DOC = record("assert-old", "doc-1");
	private static final SafetyContextRecordData ACTIVE_OTHER_DOC = record("assert-old", "doc-other");
	private static final SafetyContextRecordData ACTIVE_IDENTICAL = record("assert-1", "doc-1");

	private static Baseline baseline(LevelChange change) {
		return change == LevelChange.NEW ? new Baseline(LevelChange.NEW, null, null)
			: new Baseline(change, COMPARED, ComparedWith.SHOWN_ON_RELEASE);
	}

	private static RecheckInput in(SafetyContextProposalData row, MatchResult m, ImportAuthorityCheck atImport,
			ImportAuthorityCheck now, SafetyContextRecordData active, LevelChange change, boolean others) {
		return new RecheckInput(row, m, atImport, now, Optional.ofNullable(active),
			change == null ? null : baseline(change), others, InventoryCoverage.ANALYSED, false);
	}

	/** The common case: authority YES twice, no ACTIVE record, no other lineage. */
	private static RecheckInput in(SafetyContextProposalData row, MatchResult m, LevelChange change) {
		return in(row, m, YES, YES, null, change, false);
	}

	private record Expect(Action action, MatchStatus matchStatus, UUID component, GateRule rule, String reason,
			LevelChange change, boolean compared, Set<Note> notes, boolean conflict, boolean flagOthers) {}

	private static Expect expect(Action action, MatchStatus ms, UUID component, GateRule rule, String reason,
			LevelChange change, Set<Note> notes, boolean conflict, boolean flagOthers) {
		boolean compared = change != null && change != LevelChange.NEW;
		return new Expect(action, ms, component, rule, reason, change, compared, notes, conflict, flagOthers);
	}

	private static Set<Note> notes(Note... extra) {
		Set<Note> s = EnumSet.of(Note.RECHECKED_AFTER_RECONCILE);
		s.addAll(List.of(extra));
		return s;
	}

	private static Arguments c(String label, RecheckInput in, Expect e) {
		return Arguments.of(label, in, e);
	}

	static Stream<Arguments> outcomeGrid() {
		SafetyContextProposalData o20 = self();
		o20.setConflictFlag(true);
		List<Arguments> out = new ArrayList<>();
		out.add(c("O1 SELF NEW accepts", in(self(), MATCHED, LevelChange.NEW),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O2 SELF UNCHANGED accepts", in(self(), MATCHED, YES, YES, ACTIVE_OTHER_DOC, LevelChange.UNCHANGED, false),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.UNCHANGED, notes(), false, false)));
		out.add(c("O2 SELF UPGRADE accepts", in(self(), MATCHED, YES, YES, ACTIVE_SAME_DOC, LevelChange.UPGRADE, false),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.UPGRADE, notes(), false, false)));
		out.add(c("O3 SELF DOWNGRADE stages", in(self(), MATCHED, LevelChange.DOWNGRADE),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.DOWNGRADE, null, LevelChange.DOWNGRADE, notes(), false, false)));
		out.add(c("O3 VENDOR DOWNGRADE stages", in(row(IssuerClass.VENDOR, LevelNote.OK, 2, ImportMode.AUTO_ACCEPT), MATCHED,
				LevelChange.DOWNGRADE),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.DOWNGRADE, null, LevelChange.DOWNGRADE, notes(), false, false)));
		out.add(c("O4 UNCOMPARABLE stages", in(self(), MATCHED, LevelChange.UNCOMPARABLE),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.UNCOMPARABLE, null, LevelChange.UNCOMPARABLE, notes(), false, false)));
		out.add(c("O5 THIRD_PARTY stages", in(row(IssuerClass.THIRD_PARTY, LevelNote.OK, 3, ImportMode.AUTO_ACCEPT), MATCHED,
				LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.THIRD_PARTY_STAGE, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O6 VENDOR ranked accepts", in(row(IssuerClass.VENDOR, LevelNote.OK, 2, ImportMode.AUTO_ACCEPT), MATCHED,
				LevelChange.NEW),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.VENDOR_AUTO, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O7 VENDOR custom stages", in(row(IssuerClass.VENDOR, LevelNote.CUSTOM_SCHEME, null, ImportMode.AUTO_ACCEPT),
				MATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.VENDOR_CUSTOM, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O7 VENDOR decomposition stages", in(row(IssuerClass.VENDOR, LevelNote.DECOMPOSITION, 2, ImportMode.AUTO_ACCEPT),
				MATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.VENDOR_DECOMPOSITION, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O7 VENDOR unmapped stages", in(row(IssuerClass.VENDOR, LevelNote.UNMAPPED, null, ImportMode.AUTO_ACCEPT),
				MATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.VENDOR_UNMAPPED, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O7 VENDOR bottom stages", in(row(IssuerClass.VENDOR, LevelNote.OK, 0, ImportMode.AUTO_ACCEPT), MATCHED,
				LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.VENDOR_BOTTOM, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O8 import-time NO stages", in(self(), MATCHED, NO, YES, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.NO_FINDING_ANALYSIS_WRITE, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O9 now NO stages", in(self(), MATCHED, YES, NO, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.NO_FINDING_ANALYSIS_WRITE, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O9 now UNKNOWN stages", in(self(), MATCHED, YES, UNKNOWN, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.NO_FINDING_ANALYSIS_WRITE, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O10 nothing recorded stages", in(self(), MATCHED, null, null, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.NO_FINDING_ANALYSIS_WRITE, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O11 import mode STAGE", in(row(IssuerClass.SELF, LevelNote.OK, 3, ImportMode.STAGE), MATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW,
				notes(Note.USER_MODE_STAGE), false, false)));
		out.add(c("O12 import mode REJECT", in(row(IssuerClass.SELF, LevelNote.OK, 3, ImportMode.REJECT), MATCHED, LevelChange.NEW),
			expect(Action.REJECT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O13 identical to ACTIVE closes", in(self(), MATCHED, YES, YES, ACTIVE_IDENTICAL, LevelChange.UNCHANGED, false),
			expect(Action.SUPERSEDE, MatchStatus.MATCHED, COMP, null, SafetyContextRecheckPolicy.REASON_IDENTICAL, null,
				notes(), false, false)));
		out.add(c("O14 unmatched stages", in(self(), UNMATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.UNMATCHED, null, GateRule.UNMATCHED, SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM,
				LevelChange.NEW, notes(), false, false)));
		out.add(c("O15 ambiguous stages", in(self(), AMBIGUOUS, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.AMBIGUOUS, null, GateRule.AMBIGUOUS, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O16 intra-asset conflict kept", in(intra(), MATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.INTRA_ASSET_CONFLICT, INTRA_REASON, LevelChange.NEW,
				notes(), false, false)));
		out.add(c("O17 release gone", in(self(), MatchResult.RELEASE_GONE, null, null, null, null, false),
			expect(Action.STAGE, MatchStatus.UNMATCHED, null, GateRule.UNMATCHED, SafetyContextRecheckPolicy.REASON_RELEASE_GONE,
				null, notes(), false, false)));
		out.add(c("O17 release gone keeps intra-asset conflict", in(intra(), MatchResult.RELEASE_GONE, null, null, null, null, false),
			expect(Action.STAGE, MatchStatus.UNMATCHED, null, GateRule.INTRA_ASSET_CONFLICT, INTRA_REASON, null, notes(), false, false)));
		out.add(c("O19 other lineage pending", in(self(), MATCHED, YES, YES, null, LevelChange.NEW, true),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW,
				notes(Note.CROSS_DOC_CONFLICT), true, true)));
		out.add(c("O19 other lineage pending on a staged row", in(self(), MATCHED, YES, YES, null, LevelChange.DOWNGRADE, true),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.DOWNGRADE, null, LevelChange.DOWNGRADE,
				notes(Note.CROSS_DOC_CONFLICT), true, true)));
		out.add(c("O20 no other lineage keeps the stored flag", in(o20, MATCHED, LevelChange.NEW),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("O21 cross-document note against the ACTIVE record",
			in(self(), MATCHED, YES, YES, ACTIVE_OTHER_DOC, LevelChange.UPGRADE, false),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.UPGRADE,
				notes(Note.CROSS_DOC_CONFLICT), true, false)));
		out.add(c("O21 no note when UNCHANGED", in(self(), MATCHED, YES, YES, ACTIVE_OTHER_DOC, LevelChange.UNCHANGED, false),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.UNCHANGED, notes(), false, false)));
		out.add(c("O21 no note from the same document", in(self(), MATCHED, YES, YES, ACTIVE_SAME_DOC, LevelChange.DOWNGRADE, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.DOWNGRADE, null, LevelChange.DOWNGRADE, notes(), false, false)));
		// Precedence (4.1 p1).
		out.add(c("precedence: intra-asset conflict over unmatched", in(intra(), UNMATCHED, LevelChange.NEW),
			expect(Action.STAGE, MatchStatus.UNMATCHED, null, GateRule.INTRA_ASSET_CONFLICT, INTRA_REASON, LevelChange.NEW,
				notes(), false, false)));
		out.add(c("precedence: intra-asset conflict over authority NO", in(intra(), MATCHED, NO, NO, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.INTRA_ASSET_CONFLICT, INTRA_REASON, LevelChange.NEW,
				notes(), false, false)));
		out.add(c("precedence: unmatched over authority NO", in(self(), UNMATCHED, NO, NO, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.UNMATCHED, null, GateRule.UNMATCHED, SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM,
				LevelChange.NEW, notes(), false, false)));
		out.add(c("precedence: identical hash on an unmatched row closes it",
			in(self(), UNMATCHED, YES, YES, ACTIVE_IDENTICAL, LevelChange.UNCHANGED, false),
			expect(Action.SUPERSEDE, MatchStatus.UNMATCHED, null, GateRule.UNMATCHED, SafetyContextRecheckPolicy.REASON_IDENTICAL,
				null, notes(), false, false)));
		out.add(c("precedence: the stored SBOM_PENDING rule is not a forced stage", in(self(), MATCHED, LevelChange.NEW),
			expect(Action.ACCEPT, MatchStatus.MATCHED, COMP, GateRule.SELF_AUTO, null, LevelChange.NEW, notes(), false, false)));
		out.add(c("precedence: import mode STAGE does not add USER_MODE_STAGE to a forced stage",
			in(row(IssuerClass.SELF, LevelNote.OK, 3, ImportMode.STAGE), MATCHED, NO, YES, null, LevelChange.NEW, false),
			expect(Action.STAGE, MatchStatus.MATCHED, COMP, GateRule.NO_FINDING_ANALYSIS_WRITE, null, LevelChange.NEW,
				notes(), false, false)));
		return out.stream();
	}

	/** p1: one case per row O1-O17 and O19-O21 of 3.6, plus the precedence cases. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("outcomeGrid")
	void outcomeGrid(String label, RecheckInput in, Expect e) {
		RecheckOutcome o = SafetyContextRecheckPolicy.decide(in, RESOLVER);
		assertEquals(e.action(), o.action(), "action");
		assertEquals(e.matchStatus(), o.matchStatus(), "matchStatus");
		assertEquals(e.component(), o.sbomComponentUuid(), "sbomComponentUuid");
		assertEquals(e.rule(), o.gateRule(), "gateRule");
		assertEquals(e.reason(), o.statusReason(), "statusReason");
		assertEquals(e.change(), o.levelChange(), "levelChange");
		if (e.compared()) {
			assertEquals(COMPARED.getUuid(), o.comparedRecordUuid(), "comparedRecordUuid");
			assertEquals(ComparedWith.SHOWN_ON_RELEASE, o.comparedWith(), "comparedWith");
		} else {
			assertNull(o.comparedRecordUuid(), "comparedRecordUuid");
			assertNull(o.comparedWith(), "comparedWith");
		}
		assertEquals(e.notes(), o.addNotes().isEmpty() ? Set.of() : EnumSet.copyOf(o.addNotes()), "notes");
		assertEquals(o.addNotes().size(), Set.copyOf(o.addNotes()).size(), "notes are added once");
		assertEquals(e.conflict(), o.setConflictFlag(), "setConflictFlag");
		assertEquals(e.flagOthers(), o.flagOtherLineages(), "flagOtherLineages");
	}

	/** The accept's {@code acceptedVia}, as at import. */
	@Test
	void autoAcceptedViaFollowsTheEffectiveIssuer() {
		assertEquals(SafetyContextRecordData.AcceptedVia.AUTO_SELF, SafetyContextRecheckPolicy.autoAcceptedVia(self()));
		assertEquals(SafetyContextRecordData.AcceptedVia.AUTO_VENDOR, SafetyContextRecheckPolicy.autoAcceptedVia(
			row(IssuerClass.VENDOR, LevelNote.OK, 2, ImportMode.AUTO_ACCEPT)));
	}

	// p2: flag grid F1-F7

	private static SafetyContextProposalData pending(MatchStatus ms, boolean noted) {
		SafetyContextProposalData d = self();
		d.setGateRule(GateRule.THIRD_PARTY_STAGE);
		d.setMatchStatus(ms);
		d.setStatusReason(null);
		if (noted) d.addNote(Note.NOT_IN_RELEASE_INVENTORY);
		return d;
	}

	private static SafetyContextRecordData active(RecordStatus status, ReleaseInventory stamp) {
		SafetyContextRecordData r = record("assert-1", "doc-1");
		r.setStatus(status);
		r.setUploadReleaseInventory(stamp);
		return r;
	}

	static Stream<Arguments> proposalFlags() {
		SafetyContextProposalData decided = pending(MatchStatus.MATCHED, false);
		decided.setStatus(ProposalStatus.ACCEPTED);
		return Stream.of(
			Arguments.of("F1 matched, purl absent", pending(MatchStatus.MATCHED, false), UNMATCHED, FlagAction.UNMATCH, null),
			Arguments.of("F1 matched with the note, purl absent", pending(MatchStatus.MATCHED, true), UNMATCHED,
				FlagAction.UNMATCH, null),
			Arguments.of("F2 noted, purl back once", pending(MatchStatus.UNMATCHED, true), MATCHED, FlagAction.REMATCH, COMP),
			Arguments.of("F2 noted, purl back twice", pending(MatchStatus.UNMATCHED, true), AMBIGUOUS, FlagAction.UNCHANGED, null),
			Arguments.of("F2 noted, purl still absent", pending(MatchStatus.UNMATCHED, true), UNMATCHED, FlagAction.UNCHANGED, null),
			Arguments.of("F3 unmatched from an import", pending(MatchStatus.UNMATCHED, false), MATCHED, FlagAction.UNCHANGED, null),
			Arguments.of("F3 ambiguous from an import", pending(MatchStatus.AMBIGUOUS, false), MATCHED, FlagAction.UNCHANGED, null),
			Arguments.of("matched, purl present", pending(MatchStatus.MATCHED, false), MATCHED, FlagAction.UNCHANGED, null),
			Arguments.of("matched, release gone", pending(MatchStatus.MATCHED, false), MatchResult.RELEASE_GONE,
				FlagAction.UNCHANGED, null),
			Arguments.of("F7 decided proposal", decided, UNMATCHED, FlagAction.UNCHANGED, null));
	}

	/** p2: F1-F3 and F7 for proposals. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("proposalFlags")
	void proposalFlags(String label, SafetyContextProposalData d, MatchResult m, FlagAction action, UUID component) {
		FlagOutcome f = SafetyContextRecheckPolicy.flag(d, m, InventoryCoverage.ANALYSED);
		assertEquals(action, f.action());
		assertEquals(component, f.component());
	}

	static Stream<Arguments> recordFlags() {
		return Stream.of(
			Arguments.of("F4 never checked, purl absent", RecordStatus.ACTIVE, null, UNMATCHED, ReleaseInventory.NOT_IN_INVENTORY),
			Arguments.of("F4 in inventory, purl absent", RecordStatus.ACTIVE, ReleaseInventory.IN_INVENTORY, UNMATCHED,
				ReleaseInventory.NOT_IN_INVENTORY),
			Arguments.of("F5 stamped, purl back", RecordStatus.ACTIVE, ReleaseInventory.NOT_IN_INVENTORY, MATCHED,
				ReleaseInventory.IN_INVENTORY),
			Arguments.of("F5 stamped, purl back twice", RecordStatus.ACTIVE, ReleaseInventory.NOT_IN_INVENTORY, AMBIGUOUS,
				ReleaseInventory.IN_INVENTORY),
			Arguments.of("F6 never checked, purl present", RecordStatus.ACTIVE, null, MATCHED, null),
			Arguments.of("F6 in inventory, purl present", RecordStatus.ACTIVE, ReleaseInventory.IN_INVENTORY, MATCHED, null),
			Arguments.of("stamped, purl still absent", RecordStatus.ACTIVE, ReleaseInventory.NOT_IN_INVENTORY, UNMATCHED, null),
			Arguments.of("release gone", RecordStatus.ACTIVE, null, MatchResult.RELEASE_GONE, null),
			Arguments.of("F7 superseded record", RecordStatus.SUPERSEDED, null, UNMATCHED, null),
			Arguments.of("F7 superseded stamped record", RecordStatus.SUPERSEDED, ReleaseInventory.NOT_IN_INVENTORY, MATCHED, null));
	}

	/** p2: F4-F7 for records. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("recordFlags")
	void recordFlags(String label, RecordStatus status, ReleaseInventory stamp, MatchResult m, ReleaseInventory expected) {
		Optional<ReleaseInventory> out = SafetyContextRecheckPolicy.flag(active(status, stamp), stamp, m, InventoryCoverage.ANALYSED);
		assertEquals(Optional.ofNullable(expected), out);
	}

	// p3: authority conjunction

	static Stream<Arguments> authorityPairs() {
		List<Arguments> out = new ArrayList<>();
		ImportAuthorityCheck[] atImport = { YES, NO, null };
		ImportAuthorityCheck[] now = { YES, NO, UNKNOWN, null };
		for (ImportAuthorityCheck a : atImport) {
			for (ImportAuthorityCheck n : now) {
				out.add(Arguments.of(a, n));
			}
		}
		return out.stream();
	}

	/** p3: all 12 pairs; ACCEPT only for (YES, YES), every other pair stages NO_FINDING_ANALYSIS_WRITE. */
	@ParameterizedTest(name = "atImport={0} now={1}")
	@MethodSource("authorityPairs")
	void authorityConjunction(ImportAuthorityCheck atImport, ImportAuthorityCheck now) {
		RecheckOutcome o = SafetyContextRecheckPolicy.decide(in(self(), MATCHED, atImport, now, null, LevelChange.NEW, false),
			RESOLVER);
		if (atImport == YES && now == YES) {
			assertEquals(Action.ACCEPT, o.action());
			assertEquals(GateRule.SELF_AUTO, o.gateRule());
		} else {
			assertEquals(Action.STAGE, o.action());
			assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, o.gateRule());
			assertEquals(LevelChange.NEW, o.levelChange());
		}
	}

	// p4: match rule

	private static Map<String, Set<UUID>> index(Map<UUID, String> canonicalByComponent) {
		return SafetyContextRecheckPolicy.inventoryIndex(
			new SbomComponentService.ReleaseComponentPurls(ORG, canonicalByComponent, Map.of(), false, 0));
	}

	@Test
	void matchOnceIsMatched() {
		assertEquals(new MatchResult(Match.MATCHED, COMP), SafetyContextRecheckPolicy.match(PURL, index(Map.of(COMP, PURL))));
	}

	@Test
	void matchTwiceIsAmbiguous() {
		Map<UUID, String> inv = new LinkedHashMap<>();
		inv.put(COMP, PURL);
		inv.put(COMP2, PURL + "?arch=x64");
		assertEquals(new MatchResult(Match.AMBIGUOUS, null), SafetyContextRecheckPolicy.match(PURL, index(inv)));
	}

	@Test
	void absentIsUnmatched() {
		Map<String, Set<UUID>> idx = index(Map.of(COMP, PURL));
		assertEquals(new MatchResult(Match.UNMATCHED, null), SafetyContextRecheckPolicy.match("pkg:npm/tls@2.0.0", idx));
		assertEquals(new MatchResult(Match.UNMATCHED, null), SafetyContextRecheckPolicy.match(null, idx));
		assertEquals(new MatchResult(Match.UNMATCHED, null), SafetyContextRecheckPolicy.match("not a purl", idx));
		assertEquals(new MatchResult(Match.UNMATCHED, null), SafetyContextRecheckPolicy.match(PURL, index(Map.of())));
	}

	/** A non-canonical spelling (non-identity qualifier, subpath) of an indexed purl matches it. */
	@Test
	void nonCanonicalSpellingMatches() {
		assertEquals(new MatchResult(Match.MATCHED, COMP),
			SafetyContextRecheckPolicy.match(PURL + "?arch=x64#lib/pump", index(Map.of(COMP, PURL))));
		assertEquals(new MatchResult(Match.MATCHED, COMP),
			SafetyContextRecheckPolicy.match(PURL, index(Map.of(COMP, PURL + "?arch=x64"))));
	}

	/** RELEASE_GONE carries no component, and the rematch of such a row never reads a later step. */
	@Test
	void releaseGoneInput() {
		assertEquals(Match.RELEASE_GONE, MatchResult.RELEASE_GONE.match());
		assertNull(MatchResult.RELEASE_GONE.component());
		// No baseline, identity or authority is given: decide must not read them.
		RecheckOutcome o = SafetyContextRecheckPolicy.decide(new RecheckInput(self(), MatchResult.RELEASE_GONE, null, null,
			null, null, true, InventoryCoverage.ANALYSED, false), RESOLVER);
		assertEquals(MatchStatus.UNMATCHED, o.matchStatus());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
		assertEquals(false, o.flagOtherLineages());
	}
}
