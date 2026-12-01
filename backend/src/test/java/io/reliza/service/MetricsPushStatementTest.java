/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TPF-272 T-1347, the statements of the push against the database: touchForMetricsRecompute bumps
 * with clock_timestamp() (the time of the write, not the start of its transaction), the lock
 * statements are MANDATORY, and the try lock never waits for a row held FOR NO KEY UPDATE while a
 * FOR KEY SHARE does not make the row look locked.
 */
class MetricsPushStatementTest extends ReleaseScanSelfHealTestBase {

	private static final long BOUND_SECONDS = 30;

	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private JdbcTemplate jdbc;

	private TransactionTemplate newTransaction() {
		TransactionTemplate t = new TransactionTemplate(transactionManager);
		t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		return t;
	}

	private UUID settledRelease() {
		UUID r = saveScanPendingRelease(testInitializer.obtainOrganization().getUuid(), new ArrayList<>()).getUuid();
		releaseRepository.touchLastScanned(r);
		assertFalse(eligibleByUpdate(r), "sanity: settled");
		return r;
	}

	@Test
	void t1347_theTouchBumpsPastALastScannedCommittedAfterItsTransactionStarted() throws Exception {
		UUID r = settledRelease();
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService threadA = Executors.newSingleThreadExecutor();
		try {
			Future<?> a = threadA.submit(() -> newTransaction().executeWithoutResult(status -> {
				// One statement starts the transaction, so its now() is taken here.
				releaseRepository.isEligibleForMetricsComputeByUpdate(r);
				started.countDown();
				try {
					go.await(BOUND_SECONDS, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				releaseRepository.touchForMetricsRecompute(r);
			}));
			assertTrue(started.await(BOUND_SECONDS, TimeUnit.SECONDS), "thread A started its transaction");
			// Settled again, with a lastScanned later than A's start.
			releaseRepository.touchLastScanned(r);
			go.countDown();
			a.get(BOUND_SECONDS, TimeUnit.SECONDS);
		} finally {
			go.countDown();
			threadA.shutdownNow();
		}
		assertTrue(eligibleByUpdate(r), "the bump is later than the lastScanned committed during A's transaction");
	}

	@Test
	void t1347_theLockReturnsNothingForAnUnknownRelease_andNeedsATransaction() {
		UUID unknown = UUID.randomUUID();
		List<UUID> locked = newTransaction().execute(status -> releaseRepository.lockForMetricsPush(unknown));
		assertTrue(locked.isEmpty(), "no row, nothing locked");
		UUID r = settledRelease();
		assertThrows(IllegalTransactionStateException.class, () -> releaseRepository.lockForMetricsPush(r));
	}

	@Test
	void t1347_theTryLockNeverWaits_andIgnoresAKeyShare() throws Exception {
		UUID r = settledRelease();

		long start = System.nanoTime();
		List<UUID> underUpdateLock = whileHeld(r, "FOR NO KEY UPDATE",
				() -> newTransaction().execute(status -> releaseRepository.tryLockForMetricsPush(r)));
		long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		assertTrue(underUpdateLock.isEmpty(), "a row held FOR NO KEY UPDATE reads as locked");
		assertTrue(millis < 1000, "the try did not wait: " + millis + " ms");

		List<UUID> underKeyShare = whileHeld(r, "FOR KEY SHARE",
				() -> newTransaction().execute(status -> releaseRepository.tryLockForMetricsPush(r)));
		assertEquals(List.of(r), underKeyShare, "FOR KEY SHARE does not conflict with FOR NO KEY UPDATE");

		assertEquals(List.of(r), newTransaction().execute(status -> releaseRepository.tryLockForMetricsPush(r)),
				"a free row is locked");
		assertThrows(IllegalTransactionStateException.class, () -> releaseRepository.tryLockForMetricsPush(r));
	}

	/**
	 * Runs {@code probe} while thread B holds {@code release} with {@code lockClause} in an open
	 * transaction, then lets B roll back.
	 */
	private <T> T whileHeld(UUID release, String lockClause, Supplier<T> probe) throws Exception {
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(1);
		ExecutorService threadB = Executors.newSingleThreadExecutor();
		try {
			Future<?> b = threadB.submit(() -> newTransaction().executeWithoutResult(status -> {
				jdbc.queryForList("SELECT uuid FROM rearm.releases WHERE uuid = ? " + lockClause, release);
				held.countDown();
				try {
					done.await(BOUND_SECONDS, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				status.setRollbackOnly();
			}));
			assertTrue(held.await(BOUND_SECONDS, TimeUnit.SECONDS), "thread B holds the row");
			T result = probe.get();
			done.countDown();
			b.get(BOUND_SECONDS, TimeUnit.SECONDS);
			return result;
		} finally {
			done.countDown();
			threadB.shutdownNow();
		}
	}
}
