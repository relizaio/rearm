/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Row;

/**
 * SAFE-8 bulk reject holds every row to the call's org (architecture-5 4.2 i16, i36; REQ-805,
 * REQ-822): rows of another org are NOT_FOUND whatever the caller holds there, a document of another
 * org is answered with zeros, and rejectAll and the restore check the org themselves.
 */
class SafetyContextBulkRejectOrgBindingIntegrationTest extends SafetyContextBulkRejectTestBase {

	private static final String OUT_REJECTED = Outcome.REJECTED.name();
	private static final String OUT_NOT_FOUND = Outcome.NOT_FOUND.name();
	private static final long BOUND_SECONDS = 10;

	@Autowired PlatformTransactionManager transactionManager;

	/** Ungranted advisory lock requests on {@code key} in this database (the namespace of the line locks). */
	private int waitersOn(String key) {
		return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
			+ "AND database = (SELECT oid FROM pg_database WHERE datname = current_database()) "
			+ "AND classid::bigint = ? AND objid::bigint = (hashtext(?)::bigint & 4294967295)", Integer.class,
			(long) AdvisoryLockKey.SAFETY_CONTEXT.getQueryVal(), key);
	}

	/**
	 * Two orgs: a1, a2 PENDING in O1; c1 PENDING and c2 REJECTED in O2; a document (A, h) of three
	 * PENDING rows uploaded on another release of O2.
	 */
	private record Fixture(World w1, World w2, UUID a1, UUID a2, UUID c1, UUID c2, UUID artifact, String hash,
		List<UUID> docRows) {}

	private Fixture fixture() throws Exception {
		World w1 = new World();
		World w2 = new World();
		ReleaseData r1 = w1.release("1.0.0");
		UUID a1 = w1.pending(AnalysisScope.COMPONENT, w1.component, r1.getUuid()).getUuid();
		UUID a2 = w1.pending(AnalysisScope.COMPONENT, w1.component, r1.getUuid()).getUuid();
		ReleaseData r2 = w2.release("1.0.0");
		UUID c1 = w2.pending(AnalysisScope.COMPONENT, w2.component, r2.getUuid()).getUuid();
		UUID c2 = w2.pending(AnalysisScope.COMPONENT, w2.component, r2.getUuid()).getUuid();
		service.reject(c2, "setup", WU);
		List<String> p = purls(3);
		ReleaseData docRelease = w2.release("1.1.0", p.toArray(new String[0]));
		w2.stageUpload(docRelease, docOf(p, "B"), uploader());
		List<UUID> docRows = uuidsOn(w2.orgUuid, docRelease.getUuid(), ProposalStatus.PENDING);
		assertEquals(3, docRows.size(), "the document stages three rows");
		SafetyContextProposalData first = stored(docRows.get(0));
		return new Fixture(w1, w2, a1, a2, c1, c2, first.getSourceArtifact(), first.getSourceDocumentHash(), docRows);
	}

	/** i16 b1 + b6: two writable PENDING rows, an unknown uuid and a row of another org. (REQ-805, REQ-807) */
	@Test
	void i16MultiSelectUnknownAndOtherOrg() throws Exception {
		Fixture f = fixture();
		UserData caller = f.w1().orgWriter();
		UUID unknown = UUID.randomUUID();
		Map<UUID, Snap> before = snap(f.a1(), f.a2(), f.c1());
		Map<String, Object> res = result(rejectSelected(caller, f.w1().orgUuid, REASON, f.a1(), f.a2(), unknown, f.c1()));
		assertEquals(Map.of(f.a1(), OUT_REJECTED, f.a2(), OUT_REJECTED, unknown, OUT_NOT_FOUND, f.c1(), OUT_NOT_FOUND),
			outcomes(res));
		assertEquals(List.of(2, 0, 0, 2, 0), counts(res));
		UUID batch = batchOf(res);
		assertRejected(f.a1(), before.get(f.a1()), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		assertRejected(f.a2(), before.get(f.a2()), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		assertUnchanged(f.c1(), before.get(f.c1()));
	}

	/**
	 * i16 F-8, b6, b17, b24, caller U-2ORG (Finding Analysis read and write at ORGANIZATION scope in
	 * O1 and O2): (a) another org's rows NOT_FOUND, (b) another org's document zeros, (c) control.
	 * (REQ-805, REQ-822, d21)
	 */
	@Test
	void i16OtherOrgWithRightsThereTwoOrgUser() throws Exception {
		Fixture f = fixture();
		User u = f.w1().member();
		f.w1().grant(u, PermissionScope.ORGANIZATION, f.w1().orgUuid, READ_WRITE);
		joinOrg(u, f.w2());
		orgGrant(u, f.w2().orgUuid, PermissionType.READ_WRITE, READ_WRITE);
		UserData caller = reload(u);
		assertTrue(orgAuthorized(caller, f.w2().orgUuid, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE),
			"precondition: write in O2");
		assertTrue(orgAuthorized(caller, f.w1().orgUuid, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE),
			"precondition: write in O1");
		otherOrgCases(f, caller);
	}

	/** i16 F-8, b17, b24 for a global admin: as for U-2ORG. (REQ-805, REQ-822, d21) */
	@Test
	void i16OtherOrgWithRightsThereAdmin() throws Exception {
		Fixture f = fixture();
		otherOrgCases(f, asAdmin(reload(f.w1().member())));
	}

	/**
	 * i16 F-10, caller U-O1W-O2R (read and write at ORGANIZATION scope in O1, read only in O2): the
	 * O2 rows are listable to the caller but still NOT_FOUND, never NOT_PERMITTED. (REQ-805, REQ-822)
	 */
	@Test
	void i16OtherOrgListableNotWritable() throws Exception {
		Fixture f = fixture();
		User u = f.w1().member();
		joinOrg(u, f.w2());
		orgGrant(u, f.w1().orgUuid, PermissionType.READ_WRITE,
			List.of(PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE));
		orgGrant(u, f.w2().orgUuid, PermissionType.READ_ONLY, List.of(PermissionFunction.FINDING_ANALYSIS_READ));
		UserData caller = reload(u);
		assertTrue(orgAuthorized(caller, f.w2().orgUuid, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ),
			"precondition: read in O2");
		assertFalse(orgAuthorized(caller, f.w2().orgUuid, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE),
			"precondition: no write in O2");
		assertTrue(orgAuthorized(caller, f.w1().orgUuid, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE),
			"precondition: write in O1");
		multiSelectAcrossOrgs(f, caller);
	}

	private void otherOrgCases(Fixture f, UserData caller) {
		multiSelectAcrossOrgs(f, caller);

		// (b) the O2 document named with org O1: nothing read into the call
		Map<UUID, Snap> docBefore = snap(f.docRows());
		Map<String, Object> b = result(rejectDocument(caller, f.w1().orgUuid, f.artifact(), f.hash(), REASON));
		assertEquals(List.of(0, 0, 0, 0, 0), counts(b));
		assertTrue(outcomes(b).isEmpty(), "rows empty: " + b);
		assertNull(batchOf(b), "batch null");
		assertAllUnchanged(docBefore);

		// (c) control: the same document named with its own org O2
		Map<String, Object> c = result(rejectDocument(caller, f.w2().orgUuid, f.artifact(), f.hash(), REASON));
		Map<UUID, String> expected = new HashMap<>();
		for (UUID id : f.docRows()) expected.put(id, OUT_REJECTED);
		assertEquals(expected, outcomes(c));
		assertEquals(List.of(3, 0, 0, 0, 0), counts(c));
		UUID batch = batchOf(c);
		for (UUID id : f.docRows()) {
			assertRejected(id, docBefore.get(id), caller.getUuid(), REASON, batch, RejectKind.UPLOAD_UNDONE);
		}
	}

	/** (a): multi-select with org O1 of a1, a2 (O1) and c1, c2 (O2). */
	private void multiSelectAcrossOrgs(Fixture f, UserData caller) {
		Map<UUID, Snap> before = snap(f.a1(), f.a2(), f.c1(), f.c2());
		assertEquals(ProposalStatus.REJECTED, before.get(f.c2()).status(), "c2 rejected in setup");
		Map<String, Object> a = result(rejectSelected(caller, f.w1().orgUuid, REASON, f.a1(), f.a2(), f.c1(), f.c2()));
		assertEquals(Map.of(f.a1(), OUT_REJECTED, f.a2(), OUT_REJECTED, f.c1(), OUT_NOT_FOUND, f.c2(), OUT_NOT_FOUND),
			outcomes(a));
		assertEquals(List.of(2, 0, 0, 2, 0), counts(a));
		UUID batch = batchOf(a);
		assertRejected(f.a1(), before.get(f.a1()), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		assertRejected(f.a2(), before.get(f.a2()), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		assertUnchanged(f.c1(), before.get(f.c1()));
		assertUnchanged(f.c2(), before.get(f.c2()));
	}

	/**
	 * i36 (a): rejectAll itself answers NOT_FOUND for a row of another org and neither locks nor
	 * writes it. (REQ-822 c)
	 */
	@Test
	void i36aRejectAllChecksTheOrg() throws Exception {
		World w1 = new World();
		World w2 = new World();
		UUID a1 = w1.pending(AnalysisScope.COMPONENT, w1.component, w1.release("1.0.0").getUuid()).getUuid();
		UUID c1 = w2.pending(AnalysisScope.COMPONENT, w2.component, w2.release("1.0.0").getUuid()).getUuid();
		UserData caller = w1.orgWriter();
		WhoUpdated wu = WhoUpdated.getWhoUpdated(caller);
		Map<UUID, Snap> before = snap(a1, c1);
		UUID batch = UUID.randomUUID();
		List<Row> rows = service.rejectAll(w1.orgUuid, List.of(a1, c1), "r", RejectKind.REVIEWED, batch, wu);
		assertEquals(Map.of(a1, Outcome.REJECTED, c1, Outcome.NOT_FOUND), byUuid(rows));
		assertRejected(a1, before.get(a1), caller.getUuid(), "r", batch, RejectKind.REVIEWED);
		assertUnchanged(c1, before.get(c1));
	}

	/**
	 * i36 (c), REQ-822/d21: rejectAll's org check runs before any line lock is taken, so a foreign
	 * row never contends for a lock held by someone else -- "neither locked nor written". A second
	 * connection holds the advisory line lock of a row of another org; rejectAll, called with that
	 * row mixed into a legitimate selection of its own org, must never become a waiter on that
	 * lock (the i23 pg_locks-polling technique, polled here with a short, sub-second bound right
	 * after submitting the future) because the pre-lock {@code inOrg} check drops the foreign row
	 * before any lock is requested for it. Removing that pre-lock check (leaving only the later,
	 * under-lock recheck) would make rejectAll add the foreign row's line key to the batch it
	 * locks, so it would become a waiter on the lock this test holds almost immediately -- caught
	 * here as a direct, fast state assertion on {@code waitersOn(foreignKey)}, never through a
	 * 10 s timeout converted to a failure.
	 */
	@Test
	void i36cRejectAllNeverLocksAForeignRow() throws Exception {
		World w1 = new World();
		World w2 = new World();
		UUID ownRow = w1.pending(AnalysisScope.COMPONENT, w1.component, w1.release("1.0.0").getUuid()).getUuid();
		UUID foreignRow = w2.pending(AnalysisScope.COMPONENT, w2.component, w2.release("1.0.0").getUuid()).getUuid();
		String foreignKey = SafetyContextData.lineLockKey(stored(foreignRow));
		UserData caller = w1.orgWriter();
		Map<UUID, Snap> before = snap(ownRow, foreignRow);
		UUID batch = UUID.randomUUID();

		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
				service.lockCoarse(List.of(foreignKey));
				held.countDown();
				try {
					assertTrue(release.await(30, TimeUnit.SECONDS), "the test releases the lock");
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(held.await(BOUND_SECONDS, TimeUnit.SECONDS), "the holder took the foreign row's line lock");

			Future<List<Row>> bulk = pool.submit(() -> service.rejectAll(w1.orgUuid, List.of(ownRow, foreignRow),
				REASON, RejectKind.REVIEWED, batch, WhoUpdated.getWhoUpdated(caller)));
			// The pre-lock org check must drop the foreign row before rejectAll ever asks for its
			// line lock. Poll fast (well under a second) for the direct state signal -- a waiter
			// appearing on the foreign row's lock, held throughout by the transaction above --
			// instead of waiting out a 10 s timeout and converting that into a failure: on the
			// mutant that drops the pre-lock check the waiter appears almost immediately and this
			// fails fast on the assertion itself; on the real code rejectAll finishes inside the
			// window and never becomes a waiter.
			long pollDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(700);
			while (System.nanoTime() < pollDeadline && !bulk.isDone()) {
				assertEquals(0, waitersOn(foreignKey),
					"rejectAll must never become a waiter on the foreign row's lock");
				Thread.sleep(20);
			}
			assertEquals(0, waitersOn(foreignKey), "rejectAll must never become a waiter on the foreign row's lock");
			assertTrue(bulk.isDone(), "rejectAll must complete well under a second: the pre-lock check "
				+ "skips the foreign row before any lock attempt, so it never contends for the lock held above");

			List<Row> decided = bulk.get(BOUND_SECONDS, TimeUnit.SECONDS);
			Map<UUID, Outcome> outcomes = new HashMap<>();
			for (Row row : decided) outcomes.put(row.uuid(), row.outcome());
			assertEquals(Map.of(ownRow, Outcome.REJECTED, foreignRow, Outcome.NOT_FOUND), outcomes);
			assertRejected(ownRow, before.get(ownRow), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
			assertUnchanged(foreignRow, before.get(foreignRow));

			release.countDown();
			holder.get(BOUND_SECONDS, TimeUnit.SECONDS);
		} finally {
			release.countDown();
			pool.shutdownNow();
			assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS), "no thread left waiting");
		}
	}

	/**
	 * i36 (b): a forged supersededByProposal pointer naming x from a row c of another org: undoing
	 * D2 in O1 rejects x and restores y only; c stays SUPERSEDED and is not reported. (REQ-822 d,
	 * REQ-821)
	 */
	@Test
	void i36bForgedPointerFromAnotherOrgIsNotRestored() throws Exception {
		World w1 = new World();
		World w2 = new World();
		List<String> p = purls(1);
		ReleaseData r1 = w1.release("1.0.0", p.get(0));
		WhoUpdated up = uploader();
		String refId = "asset-" + UUID.randomUUID();
		w1.stageUpload(r1, doc(List.of(asset(refId, p.get(0), "B"))), up);
		List<UUID> d1 = uuidsOn(w1.orgUuid, r1.getUuid(), ProposalStatus.PENDING);
		assertEquals(1, d1.size(), "D1 stages y");
		UUID y = d1.get(0);
		w1.stageUpload(r1, doc(List.of(asset(refId, p.get(0), "C"))), up);
		List<UUID> d2 = uuidsOn(w1.orgUuid, r1.getUuid(), ProposalStatus.PENDING);
		assertEquals(1, d2.size(), "D2 stages x");
		UUID x = d2.get(0);
		assertEquals(ProposalStatus.SUPERSEDED, stored(y).getStatus());
		assertEquals(x, stored(y).getSupersededByProposal(), "pointer of y");

		UUID c = w2.pending(AnalysisScope.COMPONENT, w2.component, w2.release("1.0.0").getUuid()).getUuid();
		jdbc.update("UPDATE rearm.safety_context_proposals SET record_data = record_data || jsonb_build_object("
			+ "'status', 'SUPERSEDED', 'supersededByProposal', CAST(? AS text), 'releaseUuid', CAST(? AS text)) "
			+ "WHERE uuid = ?", x.toString(), r1.getUuid().toString(), c);
		assertEquals(ProposalStatus.SUPERSEDED, stored(c).getStatus());
		assertEquals(x, stored(c).getSupersededByProposal());

		UserData caller = w1.orgWriter();
		Map<UUID, Snap> before = snap(x, y, c);
		UUID batch = UUID.randomUUID();
		List<Row> rows = service.rejectAll(w1.orgUuid, List.of(x), "undo", RejectKind.UPLOAD_UNDONE, batch,
			WhoUpdated.getWhoUpdated(caller));
		assertEquals(Map.of(x, Outcome.REJECTED, y, Outcome.RESTORED), byUuid(rows));
		assertRejected(x, before.get(x), caller.getUuid(), "undo", batch, RejectKind.UPLOAD_UNDONE);
		SafetyContextProposalData restored = stored(y);
		assertEquals(ProposalStatus.PENDING, restored.getStatus());
		assertNull(restored.getSupersededByProposal());
		assertNull(restored.getActedAt());
		assertEquals(before.get(y).revision() + 1, revision(y));
		assertEquals(before.get(y).audits() + 1, auditRows(y));
		assertEquals(ProposalStatus.SUPERSEDED, stored(c).getStatus());
		assertEquals(x, stored(c).getSupersededByProposal());
		assertEquals(before.get(c).revision(), revision(c));
		assertEquals(before.get(c).audits(), auditRows(c));
	}

	private static Map<UUID, Outcome> byUuid(List<Row> rows) {
		Map<UUID, Outcome> out = new HashMap<>();
		for (Row r : rows) assertNull(out.put(r.uuid(), r.outcome()), "one row per uuid: " + rows);
		return out;
	}
}
