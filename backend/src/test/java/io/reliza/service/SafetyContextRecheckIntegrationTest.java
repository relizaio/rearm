/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-3 4.2: the recheck of levels staged while the release's SBOM reconcile was queued (i1, i2
 * with a real credential, i3, i10, i12, i16, i17, i21's direct half). Each test owns a fresh
 * organization or release; the inventory is the rig's mock.
 */
class SafetyContextRecheckIntegrationTest extends SafetyContextRecheckTestBase {

	/** i1 (t1, REQ-300, REQ-306, REQ-308, REQ-309, REQ-313, O20): wait, then accept with one save. */
	@Test
	void i1_waitThenAcceptAfterTheReconcile() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		Principal p = fawUser(w);
		ImportSummary s = upload(w, p, doc(pumpAt("class-c")));
		assertEquals(1, s.getProposalsCreated(), "created");
		assertEquals(0, s.getProposalsAutoAccepted(), "auto-accepted");
		assertEquals(1, s.getStatementsAwaitingReconcile(), "awaiting reconcile");
		assertEquals(0, s.getStatementsUnmatched(), "a waiting level is not unmatched (d8)");
		assertTrue(s.getErrorMessages().contains("1 levels are waiting for the release's SBOM to finish processing; "
			+ "they are re-checked automatically when it completes"), String.valueOf(s.getErrorMessages()));

		SafetyContextProposalData row = rowOf(w, PUMP);
		assertWaiting(row);
		assertEquals(ImportPrincipal.USER, row.getUploadCredentialKind(), "REQ-308 kind");
		assertEquals(row.getUploadedBy(), row.getUploadCredential(), "REQ-308: the user's own uuid");
		assertEquals(ImportAuthorityCheck.YES, row.getUploadFawAtTarget(), "REQ-308 authority at upload");
		int revisionBefore = revision(row);
		int auditsBefore = proposalAudits(row.getUuid());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextRecordData r = assertAcceptedByRecheck(row, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		SafetyContextProposalData after = reread(row);
		assertFalse(after.getNotes().contains(Note.CROSS_DOC_CONFLICT), "no other lineage pends (O20)");
		assertFalse(after.isConflictFlag(), "conflict flag");
		assertEquals(LevelChange.NEW, after.getLevelChange());
		assertEquals(revisionBefore + 1, revision(row), "one save of the proposal");
		assertEquals(auditsBefore + 1, proposalAudits(row.getUuid()), "one new audit row");
		assertEquals(AUTO_USER, r.getLastUpdatedBy(), "the record is saved by the auto user (threat 9)");
		assertEquals(AUTO_USER, after.getLastUpdatedBy(), "the proposal is saved by the auto user");
	}

	/**
	 * i2 with a real credential (REQ-300, O14): a purl the previous inventory has waits like one it
	 * lacks; the settled inventory then decides both. (The import suite's rewrite of the same case,
	 * {@code aPendingReconcileStagesEveryLevel}, runs on a stand-in credential.)
	 */
	@Test
	void i2_aMatchedPurlWaitsAndTheSettledInventoryDecides() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		ImportSummary s = upload(w, fawUser(w), doc(pumpAt("class-c"), new Level("asset-new", NOT_YET, IEC_62304, "class-b")));
		assertEquals(2, s.getStatementsAwaitingReconcile());
		assertEquals(0, s.getProposalsAutoAccepted(), "a purl of the previous inventory does not match while pending");
		SafetyContextProposalData pump = rowOf(w, PUMP);
		SafetyContextProposalData notYet = rowOf(w, NOT_YET);
		assertWaiting(pump);
		assertWaiting(notYet);
		assertTrue(active(w).isEmpty(), "nothing ACTIVE while pending");

		settle(w, NOT_YET);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData p = reread(pump);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertEquals(NOT_IN_SBOM, p.getStatusReason());
		assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		assertAcceptedByRecheck(notYet, AcceptedVia.AUTO_SELF, componentOf(w, NOT_YET));
	}

	/** i3 (REQ-306, O14, O15): the purl absent, then (fresh release) present under two components. */
	@Test
	void i3_missAndAmbiguousStageWithTheirRule() throws Exception {
		UUID org = newOrg();
		World miss = pendingWorld(org, PUMP);
		upload(miss, fawUser(miss), doc(pumpAt("class-c")));
		settle(miss, TLS);
		recheck.afterReconcile(miss.release());
		SafetyContextProposalData m = reread(rowOf(miss, PUMP));
		assertEquals(ProposalStatus.PENDING, m.getStatus());
		assertEquals(MatchStatus.UNMATCHED, m.getMatchStatus(), "O14");
		assertEquals(GateRule.UNMATCHED, m.getGateRule());
		assertEquals(NOT_IN_SBOM, m.getStatusReason());
		assertNull(m.getSbomComponentUuid());
		assertTrue(m.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		assertTrue(activeAt(m).isEmpty());

		World amb = pendingWorld(org, PUMP);
		upload(amb, fawUser(amb), doc(pumpAt("class-c")));
		settleAmbiguous(amb, PUMP);
		recheck.afterReconcile(amb.release());
		SafetyContextProposalData a = reread(rowOf(amb, PUMP));
		assertEquals(ProposalStatus.PENDING, a.getStatus());
		assertEquals(MatchStatus.AMBIGUOUS, a.getMatchStatus(), "O15");
		assertEquals(GateRule.AMBIGUOUS, a.getGateRule());
		assertNull(a.getStatusReason(), "an ambiguous row carries no reason, as at import");
		assertNull(a.getSbomComponentUuid());
		assertTrue(a.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		assertTrue(activeAt(a).isEmpty());
	}

	/** i10 (t2, REQ-304 (2)): the inventory is still pending at the recheck: nothing is written. */
	@Test
	void i10_stillPendingWritesNothing() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c"), tlsAt("SIL 2")));
		List<SafetyContextProposalData> before = rows(w);
		assertEquals(2, before.size());
		assertEquals(1, recheck.units(w.org(), w.release()).size(), "one unit waits (one upload)");
		Map<UUID, List<Integer>> state = writeState(before);

		recheck.recheckRelease(w.org(), w.release());
		recheck.afterReconcile(w.release());

		assertEquals(state, writeState(before), "no revision, no audit row");
		for (SafetyContextProposalData p : before) assertWaiting(reread(p));
		assertEquals(1, recheck.units(w.org(), w.release()).size(), "the unit still waits");
	}

	/** i12 (t7, REQ-311): a recheck right after another writes nothing, also after the flags ran. */
	@Test
	void i12_aSecondRecheckWritesNothing() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		settle(w, PUMP);
		recheck.afterReconcile(w.release());
		SafetyContextRecordData r = assertAcceptedByRecheck(row, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));

		Map<UUID, List<Integer>> proposals = writeState(List.of(row));
		Map<UUID, List<Object>> records = recordState(List.of(r.getUuid()));
		recheck.recheckRelease(w.org(), w.release());
		assertEquals(proposals, writeState(List.of(row)), "second run: proposal unchanged");
		assertEquals(records, recordState(List.of(r.getUuid())), "second run: record unchanged");

		settle(w, TLS);
		recheck.afterReconcile(w.release());
		assertEquals(ReleaseInventory.NOT_IN_INVENTORY, record(r.getUuid()).getUploadReleaseInventory(), "the flag ran");
		proposals = writeState(List.of(row));
		records = recordState(List.of(r.getUuid()));
		recheck.recheckRelease(w.org(), w.release());
		recheck.afterReconcile(w.release());
		assertEquals(proposals, writeState(List.of(row)), "third run: proposal unchanged");
		assertEquals(records, recordState(List.of(r.getUuid())), "third run: record and stamp unchanged");
	}

	/**
	 * i16 (t14, REQ-304, O19): two pending documents of one identity from two uploaders are decided
	 * in upload order: the earlier is accepted first and the later is compared with it.
	 */
	@Test
	void i16_unitsRunInUploadOrder() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		Principal first = fawUser(w);
		Principal second = principal("second uploader", w, orgFawUser(w.org()));
		upload(w, first, doc(pumpAt("class-c")));
		upload(w, second, doc(pumpAt("class-b")));
		SafetyContextProposalData a = rowsBy(w, first.wu().getLastUpdatedBy()).get(0);
		SafetyContextProposalData b = rowsBy(w, second.wu().getLastUpdatedBy()).get(0);
		assertWaiting(a);
		assertWaiting(b);
		assertEquals(2, recheck.units(w.org(), w.release()).size(), "one unit per upload");
		assertEquals(a.getSourceArtifact(), recheck.units(w.org(), w.release()).get(0).artifact(), "upload order");

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextRecordData ra = assertAcceptedByRecheck(a, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		SafetyContextProposalData bb = reread(b);
		assertEquals(ProposalStatus.PENDING, bb.getStatus());
		assertEquals(GateRule.DOWNGRADE, bb.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, bb.getLevelChange());
		assertEquals(ra.getUuid(), bb.getComparedRecordUuid(), "B is compared with A's record");
		SafetyContextProposalData aa = reread(a);
		assertTrue(aa.getNotes().contains(Note.CROSS_DOC_CONFLICT), "A met B pending (O19)");
		assertTrue(aa.isConflictFlag());
		assertTrue(bb.getNotes().contains(Note.CROSS_DOC_CONFLICT), "B lowers A's level from another document (O21)");
		assertTrue(bb.isConflictFlag());
		assertEquals("Class C", activeAt(bb).orElseThrow().getLevelNormalized(), "the release still shows A's level");
	}

	/** i17 (O13): the identity's ACTIVE record already has the row's assertion hash: the row is closed. */
	@Test
	void i17_identicalHashIsSuperseded() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		// The same level accepted for the identity by another path: a record with the row's hash.
		SafetyContextProposalData other = reread(row);
		other.setUuid(UUID.randomUUID());
		SafetyContextRecordData seeded = safetyContextService.upsertActive(other, AcceptedVia.MANUAL, WU.getLastUpdatedBy(),
			"accepted elsewhere", WU);
		assertEquals(row.getSourceAssertionHash(), seeded.getSourceAssertionHash());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData p = reread(row);
		assertEquals(ProposalStatus.SUPERSEDED, p.getStatus());
		assertEquals(IDENTICAL, p.getStatusReason());
		assertNotNull(p.getActedAt());
		assertTrue(p.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		assertEquals(seeded.getUuid(), activeAt(p).orElseThrow().getUuid(), "the seeded record stays ACTIVE");
	}

	/**
	 * i21, direct half (O17, t15, REQ-304 (1)): rows waiting on a release uuid that does not exist in
	 * the org (never created) become UNMATCHED with the release-gone reason; the inventory of that
	 * uuid is never read, and a second recheck writes nothing.
	 */
	@Test
	void i21_releaseGoneUnmatchesWithoutReadingTheInventory() throws Exception {
		UUID org = newOrg();
		UUID ghost = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		SafetyContextProposalData plain = seededWaitingRow(org, ghost, component, "asset-plain", GateRule.SBOM_PENDING);
		SafetyContextProposalData conflict = seededWaitingRow(org, ghost, component, "asset-conflict",
			GateRule.INTRA_ASSET_CONFLICT);

		recheck.recheckRelease(org, ghost);

		assertReleaseGone(plain, conflict);
		verify(sbomComponentService, never()).resolveReleaseComponentPurls(ghost);
		Map<UUID, List<Integer>> state = writeState(List.of(plain, conflict));
		recheck.recheckRelease(org, ghost);
		assertEquals(state, writeState(List.of(plain, conflict)), "a second recheck writes nothing");
	}

	/**
	 * F-18 mutation round (ARCHITECTURE round 8, d17, 3.14): afterReconcile's own release-existence
	 * guard. A release uuid the reconcile hook is called with but that was never created returns
	 * silently: the hook never reaches recheckRelease, so the ghost's inventory is never read and no
	 * row is written for it, unlike i21's direct half (which calls recheckRelease itself, past that
	 * guard, and finds the waiting rows UNMATCHED instead).
	 */
	@Test
	void afterReconcileSkipsSilentlyOnAMissingRelease() throws Exception {
		UUID org = newOrg();
		UUID ghost = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		SafetyContextProposalData row = seededWaitingRow(org, ghost, component, "asset-plain", GateRule.SBOM_PENDING);
		Map<UUID, List<Integer>> before = writeState(List.of(row));

		assertDoesNotThrow(() -> recheck.afterReconcile(ghost));

		verify(sbomComponentService, never()).resolveReleaseComponentPurls(ghost);
		assertEquals(before, writeState(List.of(row)), "the hook never reached recheckRelease for a ghost release");
	}

	/**
	 * F-18 mutation round: afterReconcile's org-has-any-row guard (existsSafetyContextRowsForOrg).
	 * A real release of a fresh org that never received any safety upload is skipped silently: no
	 * row exists to write, and the hook must not fail trying.
	 */
	@Test
	void afterReconcileSkipsSilentlyWhenTheOrgHasNoSafetyRowsAtAll() throws Exception {
		World w = world(newOrg());

		assertDoesNotThrow(() -> recheck.afterReconcile(w.release()));

		assertTrue(rows(w).isEmpty(), "no safety row exists for this org, so none was written");
	}
}
