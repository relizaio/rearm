/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * TPF-272 T-1340, the incident replayed: a product compute in flight on a dirty unfenced product row
 * has read its child before the child commits. The child's compute returns without waiting for the
 * product row (the committing thread only tries it, SKIP LOCKED), the push executor waits for the
 * product compute to commit (seen in pg_stat_activity), and the product is then eligible again, so
 * its next compute sees the child's change.
 *
 * <p>Its own class: the spy on SharedReleaseService gives it its own Spring context. The spy pauses
 * the product compute at its unlocked read of the child (scannableChildrenOf), while it holds its own
 * row lock; every other call is the real method.
 */
class ProductPushInterleavingTest extends ProductPushTestBase {

	@MockitoSpyBean private SharedReleaseService spiedReleaseService;
	/** FDAW-380: the pool of the after-commit auto-integrate hop the fixture's release queues. */
	@Autowired @Qualifier("autoIntegrateExecutor") TaskExecutor autoIntegratePool;

	/** The push executor's blocking lock statement waiting on a lock; the SKIP LOCKED try never waits. */
	private static final String WAITING_PUSH = "SELECT count(*) FROM pg_stat_activity "
			+ "WHERE datname = current_database() AND pid <> pg_backend_pid() AND wait_event_type = 'Lock' "
			+ "AND query LIKE 'SELECT uuid FROM rearm.releases WHERE uuid = % FOR NO KEY UPDATE'";

	@Test
	void t1340_aProductComputeInFlightIsWaitedForByTheExecutor_andComputedAgainWithTheNewChild() throws Exception {
		Fixture f = fixtureF();
		changeA1(f);
		// P1 dirty and unfenced: last_updated_date past its lastScanned, no fence.
		jdbc.update("UPDATE rearm.releases SET last_updated_date = "
				+ "to_timestamp(cast(metrics->>'lastScanned' as float)) + interval '1 second', flow_control = NULL "
				+ "WHERE uuid = ?", f.p1());
		assertTrue(queued(f.p1()), "sanity: P1 is dirty and unfenced");

		CountDownLatch productRead = new CountDownLatch(1);
		CountDownLatch productGo = new CountDownLatch(1);
		AtomicReference<Thread> productThread = new AtomicReference<>();
		AtomicBoolean paused = new AtomicBoolean();
		// FDAW-380: the fixture's hops call spiedReleaseService.getReleaseData on their own thread
		AutoIntegrateQuiescence.await(autoIntegratePool, Duration.ofSeconds(60), "fixtureF");
		doAnswer(inv -> {
			Object result = inv.callRealMethod();
			if (Thread.currentThread() == productThread.get() && f.c1().equals(inv.getArgument(0))
					&& paused.compareAndSet(false, true)) {
				productRead.countDown();
				productGo.await(BOUND_SECONDS, TimeUnit.SECONDS);
			}
			return result;
		}).when(spiedReleaseService).getReleaseData(any(UUID.class), any(UUID.class));

		ExecutorService threads = Executors.newFixedThreadPool(2);
		try {
			Future<Boolean> product = threads.submit(() -> {
				productThread.set(Thread.currentThread());
				return releaseMetricsComputeService.computeReleaseMetricsOnRescan(f.p1());
			});
			assertTrue(productRead.await(BOUND_SECONDS, TimeUnit.SECONDS),
					"the product compute reached its read of C1");

			CountDownLatch childReturnedLatch = new CountDownLatch(1);
			Future<Boolean> child = threads.submit(() -> {
				boolean changed = releaseMetricsComputeService.computeReleaseMetricsOnRescan(f.c1());
				childReturnedLatch.countDown();
				return changed;
			});
			boolean childReturned = childReturnedLatch.await(BOUND_SECONDS, TimeUnit.SECONDS);
			boolean sawWait = childReturned && eventually(
					() -> jdbc.queryForObject(WAITING_PUSH, Integer.class) > 0);
			boolean p2Queued = queued(f.p2());

			productGo.countDown();
			product.get(BOUND_SECONDS, TimeUnit.SECONDS);
			assertTrue(childReturned, "the child's compute returned while the product was still locked");
			assertTrue(child.get(BOUND_SECONDS, TimeUnit.SECONDS), "sanity: C1's metrics changed");
			assertTrue(sawWait, "the push executor waited for the product compute in flight");
			assertTrue(p2Queued, "the free product P2 was pushed on the committing thread");
		} finally {
			productGo.countDown();
			threads.shutdownNow();
		}

		assertFalse(hasFinding(f.p1(), f.f2()), "the product compute in flight read the old child");
		assertTrue(eventually(() -> queued(f.p1())), "once that compute committed, P1 is eligible again");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(f.p1());
		assertTrue(hasFinding(f.p1(), f.f2()), "P1's next compute sees the child's new finding");
	}
}
