/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.dto.ImportSummary;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRowRef;

/**
 * SAFE-36 architecture 4.3, s1-s9: SAFE-3's reading of a settled inventory with and without a BOM document
 * ReARM could not analyse: phase A, the recheck, the flags and the proposal flag selection through the real
 * queries and writer. The inventory is the rig's mock; i1 and i2 of {@code SbomReconcileNotAnalysableIntegrationTest}
 * pin that the real reconcile answers it. A class of its own beside {@code SafetyContextRecheckIntegrationTest},
 * which is near the 500-line split. Each test owns a fresh organization.
 */
class SafetyContextRecheckNotAnalysableIntegrationTest extends SafetyContextRecheckTestBase {

	static final String NOT_IN_ANALYSED = SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM;
	static final String NOT_IN_ANALYSED_AFTER = SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM_AFTER_RECONCILE;

	private static boolean has(SafetyContextProposalData p, Note n) {
		return p.getNotes() != null && p.getNotes().contains(n);
	}

	private Set<UUID> refsForFlags(UUID org, UUID release) {
		return proposalRepository.findRefsForFlags(org.toString(), release.toString(), SafetyContextRecheckWriter.KEYSET_START,
			SafetyContextRecheckWriter.FLAG_PAGE).stream().map(SafetyContextRowRef::getUuid).collect(Collectors.toSet());
	}

	/** s1 (REQ-3605, REQ-3617): a waiting level on a release settled empty without the document reads as before. */
	@Test
	void s1_aWaitingLevelOnAnEmptyInventoryIsStagedNotInTheSbom() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);

		settle(w);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData p = reread(row);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertNull(p.getSbomComponentUuid());
		assertEquals(NOT_IN_SBOM, p.getStatusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE), p.getNotes());
		assertTrue(activeAt(p).isEmpty());
	}

	/** s1n (REQ-3605, REQ-3614): the same with a not-analysable document says so. */
	@Test
	void s1n_aWaitingLevelBesideANotAnalysableDocumentSaysSo() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);

		settleNotAnalysable(w, 1);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData p = reread(row);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertEquals(NOT_IN_ANALYSED, p.getStatusReason());
		assertEquals(List.of(Note.RECHECKED_AFTER_RECONCILE, Note.INVENTORY_NOT_ANALYSABLE), p.getNotes());
		assertTrue(activeAt(p).isEmpty());
	}

	/** s2 (REQ-3605, REQ-3617): an upload on a release settled empty is staged unmatched, as before. */
	@Test
	void s2_anUploadOnAnEmptyInventoryIsStagedUnmatched() throws Exception {
		World w = world(newOrg());
		settle(w);
		ImportSummary s = upload(w, fawUser(w), doc(pumpAt("class-c")));

		assertEquals(0, s.getProposalsAutoAccepted());
		assertEquals(0, s.getStatementsAwaitingReconcile());
		assertEquals(1, s.getStatementsUnmatched());
		SafetyContextProposalData p = rowOf(w, PUMP);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertNull(p.getStatusReason());
		assertFalse(has(p, Note.INVENTORY_NOT_ANALYSABLE));
	}

	/** s2n (REQ-3605, REQ-3613): the same beside a not-analysable document carries the note and reason. */
	@Test
	void s2n_anUploadBesideANotAnalysableDocumentCarriesTheNote() throws Exception {
		World w = world(newOrg());
		settleNotAnalysable(w, 1);
		ImportSummary s = upload(w, fawUser(w), doc(pumpAt("class-c")));

		assertEquals(0, s.getProposalsAutoAccepted());
		assertEquals(0, s.getStatementsAwaitingReconcile());
		assertEquals(1, s.getStatementsUnmatched());
		SafetyContextProposalData p = rowOf(w, PUMP);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertEquals(NOT_IN_ANALYSED, p.getStatusReason());
		assertTrue(has(p, Note.INVENTORY_NOT_ANALYSABLE));
	}

	/** s3 (REQ-3605, REQ-3615): a record uploaded on a release whose purl left stays ACTIVE, stamped NOT_IN_INVENTORY. */
	@Test
	void s3_anAcceptedRecordIsStampedNotInInventory() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		UUID rec = rowOf(w, PUMP).getAcceptedRecordUuid();
		int revision = recordRevision(rec);

		settle(w);
		recheck.afterReconcile(w.release());

		assertEquals(RecordStatus.ACTIVE, record(rec).getStatus());
		assertEquals(ReleaseInventory.NOT_IN_INVENTORY, record(rec).getUploadReleaseInventory());
		assertEquals(revision, recordRevision(rec), "in-place stamp");
		assertEquals(1, rows(w).size(), "no new proposal for the purl");
	}

	/** s3n (REQ-3615): beside a not-analysable document the stamp does not claim absence, and it recovers. */
	@Test
	void s3n_anAcceptedRecordIsStampedNotInAnalysedInventoryAndRecovers() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		UUID rec = rowOf(w, PUMP).getAcceptedRecordUuid();
		int revision = recordRevision(rec);

		settleNotAnalysable(w, 1);
		recheck.afterReconcile(w.release());
		assertEquals(ReleaseInventory.NOT_IN_ANALYSED_INVENTORY, record(rec).getUploadReleaseInventory());
		assertEquals(revision, recordRevision(rec), "in-place stamp");

		settle(w, PUMP);
		recheck.afterReconcile(w.release());
		assertEquals(ReleaseInventory.IN_INVENTORY, record(rec).getUploadReleaseInventory());
	}

	/** s4 (REQ-3613): k2, a matched level carries no note, an unmatched one does. */
	@Test
	void s4_onlyTheUnmatchedLevelOfAMixedReleaseCarriesTheNote() throws Exception {
		World w = world(newOrg());
		settleNotAnalysable(w, 1, PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c"), tlsAt("SIL 2")));

		SafetyContextProposalData pump = rowOf(w, PUMP);
		assertEquals(MatchStatus.MATCHED, pump.getMatchStatus());
		assertFalse(has(pump, Note.INVENTORY_NOT_ANALYSABLE));
		SafetyContextProposalData tls = rowOf(w, TLS);
		assertEquals(MatchStatus.UNMATCHED, tls.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, tls.getGateRule());
		assertTrue(has(tls, Note.INVENTORY_NOT_ANALYSABLE));
		assertEquals(NOT_IN_ANALYSED, tls.getStatusReason());
	}

	/** s5 (REQ-3615, REQ-3619-3621): F8 through the real flag page, then the rematch unit decides the noted row. */
	@Test
	void s5_aLevelStagedBeforeTheDocumentGainsTheNoteAndIsDecidedOnceItIsGone() throws Exception {
		World w = world(newOrg());
		settle(w);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		SafetyContextProposalData pre = reread(row);
		assertEquals(ProposalStatus.PENDING, pre.getStatus());
		assertEquals(MatchStatus.UNMATCHED, pre.getMatchStatus());
		assertFalse(has(pre, Note.NOT_IN_RELEASE_INVENTORY));
		assertFalse(has(pre, Note.INVENTORY_NOT_ANALYSABLE));
		int r0 = revision(row);

		settleNotAnalysable(w, 1);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData marked = reread(row);
		assertTrue(has(marked, Note.INVENTORY_NOT_ANALYSABLE));
		assertFalse(has(marked, Note.NOT_IN_RELEASE_INVENTORY));
		assertEquals(MatchStatus.UNMATCHED, marked.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, marked.getGateRule());
		assertEquals(NOT_IN_ANALYSED_AFTER, marked.getStatusReason());
		assertEquals(r0 + 1, revision(row));

		settle(w);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData decided = reread(row);
		assertFalse(has(decided, Note.INVENTORY_NOT_ANALYSABLE));
		assertTrue(has(decided, Note.RECHECKED_AFTER_RECONCILE));
		assertEquals(MatchStatus.UNMATCHED, decided.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, decided.getGateRule());
		assertEquals(NOT_IN_SBOM, decided.getStatusReason());
		assertTrue(activeAt(decided).isEmpty());
		assertEquals(r0 + 2, revision(row));

		Map<UUID, List<Integer>> before = writeState(List.of(row));
		recheck.afterReconcile(w.release());
		assertEquals(before, writeState(List.of(row)), "nothing more is written");
	}

	/** s6 (REQ-3615): F1 and F2 carry and drop the note with the coverage. */
	@Test
	void s6_aMatchedLevelUnmatchedBesideTheDocumentIsRematchedWithoutTheNote() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")), AnalysisScope.COMPONENT, null, null, UUID.randomUUID());
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertEquals(MatchStatus.MATCHED, row.getMatchStatus());
		assertEquals(ProposalStatus.PENDING, row.getStatus());

		settleNotAnalysable(w, 1);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData out = reread(row);
		assertEquals(MatchStatus.UNMATCHED, out.getMatchStatus());
		assertTrue(has(out, Note.NOT_IN_RELEASE_INVENTORY));
		assertTrue(has(out, Note.INVENTORY_NOT_ANALYSABLE));
		assertEquals(NOT_IN_ANALYSED_AFTER, out.getStatusReason());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData back = reread(row);
		assertEquals(MatchStatus.MATCHED, back.getMatchStatus());
		assertFalse(has(back, Note.NOT_IN_RELEASE_INVENTORY));
		assertFalse(has(back, Note.INVENTORY_NOT_ANALYSABLE));
		assertNull(back.getStatusReason());
	}

	/** s7 (REQ-3615, REQ-3619-3621): the k2 order, a level staged before the document arrives and after it leaves. */
	@Test
	void s7_aLevelStagedOnAnAnalysedReleaseFollowsTheDocument() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c"), tlsAt("SIL 2")));
		UUID pumpRecord = rowOf(w, PUMP).getAcceptedRecordUuid();
		SafetyContextProposalData tls = rowOf(w, TLS);
		assertEquals(ProposalStatus.PENDING, tls.getStatus());
		assertEquals(MatchStatus.UNMATCHED, tls.getMatchStatus());
		assertNull(tls.getStatusReason());
		assertFalse(has(tls, Note.NOT_IN_RELEASE_INVENTORY));
		assertFalse(has(tls, Note.INVENTORY_NOT_ANALYSABLE));
		Map<UUID, List<Object>> pumpState = recordState(List.of(pumpRecord));
		int r0 = revision(tls);

		settleNotAnalysable(w, 1, PUMP);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData marked = reread(tls);
		assertTrue(has(marked, Note.INVENTORY_NOT_ANALYSABLE));
		assertFalse(has(marked, Note.NOT_IN_RELEASE_INVENTORY));
		assertEquals(NOT_IN_ANALYSED_AFTER, marked.getStatusReason());
		assertEquals(r0 + 1, revision(tls));
		assertEquals(pumpState, recordState(List.of(pumpRecord)), "st3 writes nothing on a matched purl");

		settle(w, PUMP);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData decided = reread(tls);
		assertFalse(has(decided, Note.INVENTORY_NOT_ANALYSABLE));
		assertTrue(has(decided, Note.RECHECKED_AFTER_RECONCILE));
		assertEquals(MatchStatus.UNMATCHED, decided.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, decided.getGateRule());
		assertEquals(NOT_IN_SBOM, decided.getStatusReason());
		assertEquals(r0 + 2, revision(tls));
		assertEquals(pumpState, recordState(List.of(pumpRecord)));
	}

	/** s8 (REQ-3615, REQ-3619-3621): a row phase A noted is left while undecidable and decided once the document is gone. */
	@Test
	void s8_aNotedRowIsLeftWhileUndecidableAndDecidedOnRecovery() throws Exception {
		World w = world(newOrg());
		settleNotAnalysable(w, 1);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertTrue(has(row, Note.INVENTORY_NOT_ANALYSABLE));
		assertFalse(has(row, Note.NOT_IN_RELEASE_INVENTORY));
		assertEquals(NOT_IN_ANALYSED, row.getStatusReason());
		Map<UUID, List<Integer>> before = writeState(List.of(row));
		int r0 = revision(row);

		recheck.afterReconcile(w.release());
		assertEquals(before, writeState(List.of(row)), "e2 and o10: nothing written");

		settle(w);
		recheck.afterReconcile(w.release());
		SafetyContextProposalData decided = reread(row);
		assertFalse(has(decided, Note.INVENTORY_NOT_ANALYSABLE));
		assertTrue(has(decided, Note.RECHECKED_AFTER_RECONCILE));
		assertFalse(has(decided, Note.NOT_IN_RELEASE_INVENTORY));
		assertEquals(MatchStatus.UNMATCHED, decided.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, decided.getGateRule());
		assertEquals(NOT_IN_SBOM, decided.getStatusReason());
		assertTrue(activeAt(decided).isEmpty());
		assertEquals(r0 + 1, revision(row));
	}

	/** s9 (REQ-3619): the proposal flag page against the real query reads only its org's and release's rows. */
	@Test
	void s9_theFlagPageSelectsThePendingRowsOfItsReleaseOnly() throws Exception {
		UUID org = newOrg();
		World a = world(org);
		settle(a);
		upload(a, fawUser(a), doc(pumpAt("class-c")));
		World b = pendingWorld(org);
		upload(b, fawUser(b), doc(pumpAt("class-c")));
		World c = world(org);
		settleNotAnalysable(c, 1);
		upload(c, fawUser(c), doc(pumpAt("class-c")));
		World d = world(newOrg());
		settle(d);
		upload(d, fawUser(d), doc(pumpAt("class-c")));
		SafetyContextProposalData ra = rowOf(a, PUMP);
		SafetyContextProposalData rb = rowOf(b, PUMP);
		SafetyContextProposalData rc = rowOf(c, PUMP);
		SafetyContextProposalData rd = rowOf(d, PUMP);
		assertEquals(MatchStatus.SBOM_PENDING, rb.getMatchStatus());

		assertEquals(Set.of(ra.getUuid()), refsForFlags(org, a.release()));
		assertEquals(Set.of(), refsForFlags(org, b.release()));
		assertEquals(Set.of(rc.getUuid()), refsForFlags(org, c.release()));
		assertEquals(Set.of(), refsForFlags(org, d.release()));
		assertEquals(Set.of(rd.getUuid()), refsForFlags(d.org(), d.release()));

		Map<UUID, List<Integer>> others = writeState(List.of(rb, rc, rd));
		settleNotAnalysable(a, 1);
		recheck.afterReconcile(a.release());
		assertTrue(has(reread(ra), Note.INVENTORY_NOT_ANALYSABLE));
		assertEquals(others, writeState(List.of(rb, rc, rd)));
	}
}
