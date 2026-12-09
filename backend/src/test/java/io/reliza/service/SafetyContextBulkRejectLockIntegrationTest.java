/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Row;

/**
 * SAFE-8 bulk reject under line lock contention (architecture-5 4.2 i23; REQ-806, d10): rejectAll
 * waits for a held line lock, then decides every row; a single accept queued behind it sees the
 * rejection.
 */
class SafetyContextBulkRejectLockIntegrationTest extends SafetyContextBulkRejectTestBase {

	private static final long BOUND_SECONDS = 10;

	@Autowired PlatformTransactionManager transactionManager;

	/** Ungranted advisory lock requests on {@code key} in this database (the namespace of the line locks). */
	private int waitersOn(String key) {
		return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
			+ "AND database = (SELECT oid FROM pg_database WHERE datname = current_database()) "
			+ "AND classid::bigint = ? AND objid::bigint = (hashtext(?)::bigint & 4294967295)", Integer.class,
			(long) AdvisoryLockKey.SAFETY_CONTEXT.getQueryVal(), key);
	}

	private void awaitWaiters(String key, int n) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND_SECONDS);
		while (waitersOn(key) < n) {
			if (System.nanoTime() > deadline) fail("expected " + n + " waiters on the line lock " + key);
			Thread.sleep(50);
		}
	}

	/**
	 * i23: a transaction holding X's line lock delays rejectAll over {X, Y}; after release both are
	 * REJECTED, and an accept of X started after rejectAll waits and then fails with the not-pending
	 * text. No deadlock within 10 s. (REQ-806, d10)
	 */
	@Test
	void i23LineLockDelaysRejectAllAndAcceptSeesIt() throws Exception {
		World w = new World();
		List<String> p = purls(2);
		ReleaseData r = w.release("1.0.0", p.toArray(new String[0]));
		w.stageUpload(r, docOf(p, "B"), uploader());
		List<UUID> rows = uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING);
		assertEquals(2, rows.size());
		UUID x = rows.get(0);
		UUID y = rows.get(1);
		String key = SafetyContextData.lineLockKey(stored(x));
		UserData caller = w.orgWriter();
		UserData other = w.orgWriter();
		Map<UUID, Snap> before = snap(x, y);
		UUID batch = UUID.randomUUID();

		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(3);
		try {
			Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
				service.lockCoarse(List.of(key));
				held.countDown();
				try {
					assertTrue(release.await(30, TimeUnit.SECONDS), "the test releases the lock");
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(held.await(BOUND_SECONDS, TimeUnit.SECONDS), "the holder took the line lock");

			Future<List<Row>> bulk = pool.submit(() -> service.rejectAll(w.orgUuid, List.of(x, y), REASON,
				RejectKind.REVIEWED, batch, WhoUpdated.getWhoUpdated(caller)));
			awaitWaiters(key, 1);
			assertFalse(bulk.isDone(), "rejectAll waits for the line lock");

			Future<?> accept = pool.submit(() -> service.accept(x, null, "ok", WhoUpdated.getWhoUpdated(other)));
			awaitWaiters(key, 2);
			assertFalse(bulk.isDone(), "rejectAll still waits");
			assertFalse(accept.isDone(), "accept waits behind it");
			assertEquals(ProposalStatus.PENDING, stored(x).getStatus());

			release.countDown();
			holder.get(BOUND_SECONDS, TimeUnit.SECONDS);
			List<Row> decided = bulk.get(BOUND_SECONDS, TimeUnit.SECONDS);
			Map<UUID, Outcome> outcomes = new HashMap<>();
			for (Row row : decided) outcomes.put(row.uuid(), row.outcome());
			assertEquals(Map.of(x, Outcome.REJECTED, y, Outcome.REJECTED), outcomes);

			ExecutionException failed = assertThrows(ExecutionException.class,
				() -> accept.get(BOUND_SECONDS, TimeUnit.SECONDS));
			assertInstanceOf(RelizaException.class, failed.getCause());
			assertEquals("Safety context proposal is not pending (was REJECTED)", failed.getCause().getMessage());

			for (UUID id : List.of(x, y)) {
				assertRejected(id, before.get(id), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
			}
		} finally {
			release.countDown();
			pool.shutdownNow();
			assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS), "no thread left waiting");
		}
	}
}
