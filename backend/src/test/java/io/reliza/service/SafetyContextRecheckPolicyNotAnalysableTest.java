/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import io.reliza.service.SafetyContextRecheckPolicy.InventoryCoverage;
import io.reliza.service.SafetyContextRecheckPolicy.Match;
import io.reliza.service.SafetyContextRecheckPolicy.MatchResult;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckInput;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckOutcome;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;

/**
 * SAFE-36 u6 (REQ-3613, REQ-3614, REQ-3615, REQ-3621): the coverage of the inventory in the pure recheck
 * rules. {@code coverageOf}, {@code decide} with and without a not-analysable BOM and on a row carrying
 * INVENTORY_NOT_ANALYSABLE, the proposal flags F1, F2, F8, F9 over the outcome rows o1-o15 of architecture
 * 3.10.4b, and the record stamps st1-st3. A new class beside {@code SafetyContextRecheckPolicyTest} (SAFE-3's
 * grids), which this task leaves as it was apart from the coverage argument.
 */
class SafetyContextRecheckPolicyNotAnalysableTest {

	private static final ImportVerdictResolver RESOLVER = new ImportVerdictResolver();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COMP = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID UPLOADER = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final String PURL = "pkg:npm/pump@1.0.0";
	private static final String WAITING = "Waiting for the release's SBOM to finish processing";
	private static final String INTRA_REASON = "The asset declares more than one level for this scheme";
	private static final ImportAuthorityCheck YES = ImportAuthorityCheck.YES;

	private static final MatchResult MATCHED = new MatchResult(Match.MATCHED, COMP);
	private static final MatchResult UNMATCHED = new MatchResult(Match.UNMATCHED, null);
	private static final MatchResult AMBIGUOUS = new MatchResult(Match.AMBIGUOUS, null);
	private static final InventoryCoverage ANALYSED = InventoryCoverage.ANALYSED;
	private static final InventoryCoverage NAB = InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT;

	/** A stored SBOM_PENDING row as phase A leaves it, SELF issuer, AUTO_ACCEPT mode. */
	private static SafetyContextProposalData sbomPending() {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(ORG);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(COMP);
		d.setComponentPurl(PURL);
		d.setSchemeKey("IEC_62304");
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setLevelNote(LevelNote.OK);
		d.setLevelRank(3);
		d.setLevelRaw("C");
		d.setImportMode(ImportMode.AUTO_ACCEPT);
		d.setGateRule(GateRule.SBOM_PENDING);
		d.setMatchStatus(MatchStatus.SBOM_PENDING);
		d.setStatusReason(WAITING);
		d.setSourceAssertionHash("assert-1");
		d.setSourceDocumentHash("doc-1");
		d.setLineageKey("lineage-1");
		d.setUploadedBy(UPLOADER);
		return d;
	}

	/** The same row as phase A leaves it on a release carrying a not-analysable BOM (e2). */
	private static SafetyContextProposalData noted() {
		SafetyContextProposalData d = sbomPending();
		d.setGateRule(GateRule.UNMATCHED);
		d.setMatchStatus(MatchStatus.UNMATCHED);
		d.setStatusReason(SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM);
		d.setNotes(new ArrayList<>(List.of(Note.INVENTORY_NOT_ANALYSABLE)));
		return d;
	}

	private static SafetyContextProposalData intra(SafetyContextProposalData d) {
		d.setGateRule(GateRule.INTRA_ASSET_CONFLICT);
		d.setStatusReason(INTRA_REASON);
		return d;
	}

	private static SafetyContextRecordData record(String assertionHash) {
		SafetyContextRecordData r = new SafetyContextRecordData();
		r.setUuid(UUID.randomUUID());
		r.setOrg(ORG);
		r.setComponentPurl(PURL);
		r.setSourceAssertionHash(assertionHash);
		r.setSourceDocumentHash("doc-1");
		return r;
	}

	private static RecheckOutcome decide(SafetyContextProposalData row, MatchResult m, SafetyContextRecordData active,
			InventoryCoverage coverage) {
		return SafetyContextRecheckPolicy.decide(new RecheckInput(row, m, YES, YES, Optional.ofNullable(active),
			new Baseline(LevelChange.NEW, null, null), false, coverage, false), RESOLVER);
	}

	// coverageOf

	private static SbomComponentService.ReleaseComponentPurls rc(int count) {
		return new SbomComponentService.ReleaseComponentPurls(ORG, Map.of(), Map.of(), false, count);
	}

	@Test
	void coverageOfReadsTheCount() {
		assertEquals(ANALYSED, SafetyContextRecheckPolicy.coverageOf(null));
		assertEquals(ANALYSED, SafetyContextRecheckPolicy.coverageOf(rc(0)));
		assertEquals(NAB, SafetyContextRecheckPolicy.coverageOf(rc(1)));
	}

	// decide on an SBOM_PENDING row (REQ-3614)

	@Test
	void anUnmatchedRowOnAnInventoryWithANotAnalysableBomGetsTheNoteAndReason() {
		RecheckOutcome o = decide(sbomPending(), UNMATCHED, null, NAB);
		assertEquals(Action.STAGE, o.action());
		assertEquals(MatchStatus.UNMATCHED, o.matchStatus());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE, Note.INVENTORY_NOT_ANALYSABLE), o.addNotes());
	}

	@Test
	void anUnmatchedRowOnAnAnalysedInventoryIsAsBefore() {
		RecheckOutcome o = decide(sbomPending(), UNMATCHED, null, ANALYSED);
		assertEquals(SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void anIntraAssetConflictRowKeepsItsReasonAndGetsTheNote() {
		RecheckOutcome o = decide(intra(sbomPending()), UNMATCHED, null, NAB);
		assertEquals(GateRule.INTRA_ASSET_CONFLICT, o.gateRule());
		assertEquals(INTRA_REASON, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE, Note.INVENTORY_NOT_ANALYSABLE), o.addNotes());
	}

	@Test
	void aMatchedRowGetsNoNote() {
		RecheckOutcome o = decide(sbomPending(), MATCHED, null, NAB);
		assertEquals(Action.ACCEPT, o.action());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void aGoneReleaseWithoutACoverageIsAsBefore() {
		RecheckOutcome o = SafetyContextRecheckPolicy.decide(new RecheckInput(sbomPending(), MatchResult.RELEASE_GONE,
			null, null, null, null, false, null, false), RESOLVER);
		assertEquals(Action.STAGE, o.action());
		assertEquals(MatchStatus.UNMATCHED, o.matchStatus());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(SafetyContextRecheckPolicy.REASON_RELEASE_GONE, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void anIdenticalRowIsSupersededWithTheNote() {
		RecheckOutcome o = decide(sbomPending(), UNMATCHED, record("assert-1"), NAB);
		assertEquals(Action.SUPERSEDE, o.action());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE, Note.INVENTORY_NOT_ANALYSABLE), o.addNotes());
	}

	// decide on a row carrying INVENTORY_NOT_ANALYSABLE (REQ-3621, 3.10.4c)

	@Test
	void e3ANotedRowWhosePurlMatchesIsDecidedAsAnSbomPendingRow() {
		RecheckOutcome o = decide(noted(), MATCHED, null, NAB);
		assertEquals(Action.ACCEPT, o.action());
		assertEquals(MatchStatus.MATCHED, o.matchStatus());
		assertEquals(COMP, o.sbomComponentUuid());
		assertEquals(GateRule.SELF_AUTO, o.gateRule());
		assertNull(o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void e5ANotedRowOnAnAnalysedInventoryIsStagedUnmatchedWithTheTrueReason() {
		RecheckOutcome o = decide(noted(), UNMATCHED, null, ANALYSED);
		assertEquals(Action.STAGE, o.action());
		assertEquals(MatchStatus.UNMATCHED, o.matchStatus());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void e3AnIdenticalNotedRowDoesNotKeepItsStoredUnmatchedRule() {
		RecheckOutcome o = decide(noted(), MATCHED, record("assert-1"), NAB);
		assertEquals(Action.SUPERSEDE, o.action());
		assertNull(o.gateRule());
	}

	@Test
	void e4ANotedRowWhosePurlIsAmbiguousIsStagedAmbiguous() {
		RecheckOutcome o = decide(noted(), AMBIGUOUS, null, NAB);
		assertEquals(Action.STAGE, o.action());
		assertEquals(MatchStatus.AMBIGUOUS, o.matchStatus());
		assertEquals(GateRule.AMBIGUOUS, o.gateRule());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void e7ANotedIntraAssetConflictRowKeepsItsRuleAndReason() {
		RecheckOutcome o = decide(intra(noted()), MATCHED, null, NAB);
		assertEquals(GateRule.INTRA_ASSET_CONFLICT, o.gateRule());
		assertEquals(INTRA_REASON, o.statusReason());
		assertEquals(MatchStatus.MATCHED, o.matchStatus());
	}

	@Test
	void e10ANotedRowOfAGoneReleaseTakesStepOne() {
		RecheckOutcome o = SafetyContextRecheckPolicy.decide(new RecheckInput(noted(), MatchResult.RELEASE_GONE,
			null, null, null, null, false, ANALYSED, false), RESOLVER);
		assertEquals(MatchStatus.UNMATCHED, o.matchStatus());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
		assertEquals(SafetyContextRecheckPolicy.REASON_RELEASE_GONE, o.statusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), o.addNotes());
	}

	@Test
	void aStoredUnmatchedRuleWithoutTheNoteIsStillKeptOnSupersede() {
		SafetyContextProposalData d = sbomPending();
		d.setGateRule(GateRule.UNMATCHED);
		d.setMatchStatus(MatchStatus.UNMATCHED);
		RecheckOutcome o = decide(d, MATCHED, record("assert-1"), ANALYSED);
		assertEquals(Action.SUPERSEDE, o.action());
		assertEquals(GateRule.UNMATCHED, o.gateRule());
	}

	// proposal flags (REQ-3615, 3.10.4b)

	private static SafetyContextProposalData pending(MatchStatus ms, Note... notes) {
		SafetyContextProposalData d = sbomPending();
		d.setMatchStatus(ms);
		d.setGateRule(ms == MatchStatus.MATCHED ? GateRule.THIRD_PARTY_STAGE : GateRule.UNMATCHED);
		d.setNotes(new ArrayList<>(List.of(notes)));
		return d;
	}

	static Stream<Arguments> proposalFlags() {
		SafetyContextProposalData decided = pending(MatchStatus.UNMATCHED);
		decided.setStatus(ProposalStatus.ACCEPTED);
		SafetyContextProposalData intraUnmatched = intra(pending(MatchStatus.UNMATCHED));
		Note niri = Note.NOT_IN_RELEASE_INVENTORY;
		Note ina = Note.INVENTORY_NOT_ANALYSABLE;
		return Stream.of(
			Arguments.of("o1 F1 analysed", pending(MatchStatus.MATCHED), UNMATCHED, ANALYSED, FlagAction.UNMATCH),
			Arguments.of("o2 F1 not analysable", pending(MatchStatus.MATCHED), UNMATCHED, NAB, FlagAction.UNMATCH),
			Arguments.of("o3 matched, m matched, analysed", pending(MatchStatus.MATCHED), MATCHED, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("o3 matched, m matched, nab", pending(MatchStatus.MATCHED), MATCHED, NAB, FlagAction.UNCHANGED),
			Arguments.of("o3 matched, m ambiguous, analysed", pending(MatchStatus.MATCHED), AMBIGUOUS, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("o3 matched, m ambiguous, nab", pending(MatchStatus.MATCHED), AMBIGUOUS, NAB, FlagAction.UNCHANGED),
			Arguments.of("o4 F2 niri", pending(MatchStatus.UNMATCHED, niri), MATCHED, ANALYSED, FlagAction.REMATCH),
			Arguments.of("o4 F2 before F9", pending(MatchStatus.UNMATCHED, niri, ina), MATCHED, ANALYSED, FlagAction.REMATCH),
			Arguments.of("o5 F8 no notes", pending(MatchStatus.UNMATCHED), UNMATCHED, NAB, FlagAction.MARK_NOT_ANALYSABLE),
			Arguments.of("o5 F8 niri only", pending(MatchStatus.UNMATCHED, niri), UNMATCHED, NAB, FlagAction.MARK_NOT_ANALYSABLE),
			Arguments.of("o5 F8 intra", intraUnmatched, UNMATCHED, NAB, FlagAction.MARK_NOT_ANALYSABLE),
			Arguments.of("o6 analysed, m unmatched", pending(MatchStatus.UNMATCHED), UNMATCHED, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("o6 analysed, m matched", pending(MatchStatus.UNMATCHED), MATCHED, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("o7 nab, m matched", pending(MatchStatus.UNMATCHED), MATCHED, NAB, FlagAction.UNCHANGED),
			Arguments.of("o7 nab, m ambiguous", pending(MatchStatus.UNMATCHED), AMBIGUOUS, NAB, FlagAction.UNCHANGED),
			Arguments.of("o8 F9 both notes, analysed", pending(MatchStatus.UNMATCHED, niri, ina), UNMATCHED, ANALYSED,
				FlagAction.CLEAR_NOT_ANALYSABLE),
			Arguments.of("o8u ina only, analysed", pending(MatchStatus.UNMATCHED, ina), UNMATCHED, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("o9 F9 both notes, m ambiguous, nab", pending(MatchStatus.UNMATCHED, niri, ina), AMBIGUOUS, NAB,
				FlagAction.CLEAR_NOT_ANALYSABLE),
			Arguments.of("o9 F9 both notes, m ambiguous, analysed", pending(MatchStatus.UNMATCHED, niri, ina), AMBIGUOUS, ANALYSED,
				FlagAction.CLEAR_NOT_ANALYSABLE),
			Arguments.of("o9u ina only, nab, m matched", pending(MatchStatus.UNMATCHED, ina), MATCHED, NAB, FlagAction.UNCHANGED),
			Arguments.of("o9u ina only, nab, m ambiguous", pending(MatchStatus.UNMATCHED, ina), AMBIGUOUS, NAB, FlagAction.UNCHANGED),
			Arguments.of("o10 F8 row already noted", pending(MatchStatus.UNMATCHED, ina), UNMATCHED, NAB, FlagAction.UNCHANGED),
			Arguments.of("o10 both notes, nab, m unmatched", pending(MatchStatus.UNMATCHED, niri, ina), UNMATCHED, NAB,
				FlagAction.UNCHANGED),
			Arguments.of("F9 row without the note", pending(MatchStatus.UNMATCHED, niri), UNMATCHED, ANALYSED, FlagAction.UNCHANGED),
			Arguments.of("non-PENDING row", decided, UNMATCHED, NAB, FlagAction.UNCHANGED),
			Arguments.of("o15 m null", pending(MatchStatus.UNMATCHED), null, NAB, FlagAction.UNCHANGED));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("proposalFlags")
	void proposalFlags(String label, SafetyContextProposalData d, MatchResult m, InventoryCoverage coverage, FlagAction action) {
		assertEquals(action, SafetyContextRecheckPolicy.flag(d, m, coverage).action());
	}

	// record stamps (REQ-3615, st1-st3)

	static Stream<Arguments> recordFlags() {
		ReleaseInventory in = ReleaseInventory.IN_INVENTORY;
		ReleaseInventory notIn = ReleaseInventory.NOT_IN_INVENTORY;
		ReleaseInventory notInAnalysed = ReleaseInventory.NOT_IN_ANALYSED_INVENTORY;
		List<Arguments> out = new ArrayList<>(List.of(
			Arguments.of("st1 null", RecordStatus.ACTIVE, null, UNMATCHED, ANALYSED, notIn),
			Arguments.of("st1 in", RecordStatus.ACTIVE, in, UNMATCHED, ANALYSED, notIn),
			Arguments.of("st1 not in analysed", RecordStatus.ACTIVE, notInAnalysed, UNMATCHED, ANALYSED, notIn),
			Arguments.of("st1 not in", RecordStatus.ACTIVE, notIn, UNMATCHED, ANALYSED, null),
			Arguments.of("st2 null", RecordStatus.ACTIVE, null, UNMATCHED, NAB, notInAnalysed),
			Arguments.of("st2 in", RecordStatus.ACTIVE, in, UNMATCHED, NAB, notInAnalysed),
			Arguments.of("st2 not in", RecordStatus.ACTIVE, notIn, UNMATCHED, NAB, notInAnalysed),
			Arguments.of("st2 not in analysed", RecordStatus.ACTIVE, notInAnalysed, UNMATCHED, NAB, null),
			Arguments.of("superseded", RecordStatus.SUPERSEDED, null, UNMATCHED, NAB, null)));
		for (MatchResult m : new MatchResult[] { MATCHED, AMBIGUOUS }) {
			for (InventoryCoverage c : InventoryCoverage.values()) {
				String k = m.match() + " " + c;
				out.add(Arguments.of("st3 not in " + k, RecordStatus.ACTIVE, notIn, m, c, in));
				out.add(Arguments.of("st3 not in analysed " + k, RecordStatus.ACTIVE, notInAnalysed, m, c, in));
				out.add(Arguments.of("st3 in " + k, RecordStatus.ACTIVE, in, m, c, null));
				out.add(Arguments.of("st3 null " + k, RecordStatus.ACTIVE, null, m, c, null));
			}
		}
		return out.stream();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("recordFlags")
	void recordFlags(String label, RecordStatus status, ReleaseInventory current, MatchResult m, InventoryCoverage coverage,
			ReleaseInventory expected) {
		SafetyContextRecordData r = record("assert-1");
		r.setStatus(status);
		r.setUploadReleaseInventory(current);
		assertEquals(Optional.ofNullable(expected), SafetyContextRecheckPolicy.flag(r, current, m, coverage));
	}
}
