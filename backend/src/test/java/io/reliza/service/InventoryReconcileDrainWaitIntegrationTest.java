/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;

/**
 * SAFE-3 q15 (REQ-302, REQ-319 (c), d16, threat 4; architecture 3.3 o18 and o19): a reconcile
 * request made by a writer that does not hold the release row (here a deliverable save) writes the
 * release row in every state, so the drain's statements on the release wait for the writer's commit
 * whenever their WHERE is true on the committed row, and the pass never reads the source before the
 * write that requested it is committed.
 *
 * <p>Thread A runs the real {@code deliverableService.addArtifact} in its own transaction and holds
 * it open; thread B runs the drain's own repository statements in the drain's order. The barrier
 * check polls {@code pg_stat_activity} until a backend waits on a lock held by A's backend. With a
 * request that matches no row, B is never blocked and the barrier check fails.
 */
class InventoryReconcileDrainWaitIntegrationTest extends InventoryReconcileRequestTestBase {

	private static final long WAIT_MS = 10_000;
	private static final String FLAG_SQL =
			"select flow_control->>'sbomReconcileRequestedAgain' from rearm.releases where uuid = ?";
	private static final String BLOCKED_BY_SQL = "select count(*) from pg_stat_activity "
			+ "where wait_event_type = 'Lock' and ? = any(pg_blocking_pids(pid))";

	/** Release R (scannable, marker set), deliverable D on R's base variant, artifact X not yet on D. */
	private record Fixture(UUID release, UUID deliverable, UUID artifact) {}

	private Fixture fixture() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID r = release(c);
		UUID d = deliverable(c);
		addOutbound(r, d);
		UUID x = otherArtifact(org);
		clearMarkers(r);
		releaseRepository.markSbomReconcileRequested(r);
		assertMarked(r, "fixture: R is queued");
		assertFalse(artifactsOf(d).contains(x), "fixture: X is not on D yet");
		return new Fixture(r, d, x);
	}

	private List<UUID> artifactsOf(UUID deliverable) {
		return getDeliverableService.getDeliverableData(deliverable).orElseThrow().getArtifacts();
	}

	private String flag(UUID release) {
		return jdbcTemplate.queryForObject(FLAG_SQL, String.class, release);
	}

	/** Thread A: the requester. Holds its transaction open until {@code go}, then commits or rolls back. */
	private final class Requester {
		final CountDownLatch requested = new CountDownLatch(1);
		final CountDownLatch go = new CountDownLatch(1);
		final AtomicInteger pid = new AtomicInteger();

		Future<?> start(ExecutorService pool, Fixture f, boolean rollback) {
			return pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				pid.set(jdbcTemplate.queryForObject("select pg_backend_pid()", Integer.class));
				try {
					deliverableService.addArtifact(f.deliverable(), f.artifact(), WU);
				} catch (RelizaException e) {
					throw new IllegalStateException(e);
				}
				if (rollback) status.setRollbackOnly();
				requested.countDown();
				try {
					if (!go.await(3 * WAIT_MS, TimeUnit.MILLISECONDS)) {
						throw new IllegalStateException("test: go never came");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(e);
				}
			}));
		}

		void awaitRequested(Future<?> a) throws Exception {
			if (!requested.await(WAIT_MS, TimeUnit.MILLISECONDS)) {
				if (a.isDone()) a.get();
				fail("the requester did not reach its request");
			}
		}
	}

	/**
	 * Polls every 50 ms, up to 10 s, until a backend waits on a lock held by {@code pid}. Fails when
	 * the poll times out or the drain thread finished first.
	 */
	private void awaitBlockedBy(int pid, Future<?> drain) throws Exception {
		long until = System.currentTimeMillis() + WAIT_MS;
		while (System.currentTimeMillis() < until) {
			if (drain.isDone()) {
				drain.get();
				fail("the drain did not wait for the requester's commit");
			}
			Integer blocked = jdbcTemplate.queryForObject(BLOCKED_BY_SQL, Integer.class, pid);
			if (blocked != null && blocked > 0) return;
			Thread.sleep(50);
		}
		fail("the drain did not wait for the requester's commit");
	}

	private record PassResult(int stamped, String flagAfterStamp, List<UUID> read, int cleared) {}

	/** What the pass saw, and the artifact X the requester added. */
	private record Outcome(PassResult pass, UUID artifact) {}

	/** Cases (a) and (c): marker set, no pass; the drain's stamp, read of D, clear. */
	private Outcome markerSetNoPass(boolean rollback) throws Exception {
		Fixture f = fixture();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		Requester req = new Requester();
		CountDownLatch stampReturned = new CountDownLatch(1);
		try {
			Future<?> a = req.start(pool, f, rollback);
			req.awaitRequested(a);
			Future<PassResult> b = pool.submit(() -> {
				int stamped = releaseRepository.stampSbomReconcilePassStarted(f.release());
				stampReturned.countDown();
				String flagAfterStamp = flag(f.release());
				List<UUID> read = artifactsOf(f.deliverable());
				int cleared = releaseRepository.clearSbomReconcileRequested(f.release());
				return new PassResult(stamped, flagAfterStamp, read, cleared);
			});
			awaitBlockedBy(req.pid.get(), b);
			assertEquals(1, stampReturned.getCount(), "B is blocked at the stamp");
			req.go.countDown();
			a.get(WAIT_MS, TimeUnit.MILLISECONDS);
			PassResult res = b.get(WAIT_MS, TimeUnit.MILLISECONDS);
			assertEquals(1, res.stamped(), "the stamp ran on the queued release");
			assertNull(res.flagAfterStamp(), "the stamp removes the flag the request wrote");
			assertEquals(1, res.cleared(), "no request during the pass: the clear clears");
			return new Outcome(res, f.artifact());
		} finally {
			req.go.countDown();
			pool.shutdownNow();
		}
	}

	/** (a) o18: the stamp waits for the requester's commit, so the pass reads the committed D. */
	@Test
	void q15a_theStampWaitsForAnOpenRequesterAndThePassReadsItsWrite() throws Exception {
		Outcome o = markerSetNoPass(false);
		assertTrue(o.pass().read().contains(o.artifact()), "the pass read D with X: " + o.pass().read());
	}

	/** (c) as (a), the requester rolls back: the stamp waited, and there was nothing to read. */
	@Test
	void q15c_theStampWaitsForARequesterThatRollsBack() throws Exception {
		Outcome o = markerSetNoPass(true);
		assertFalse(o.pass().read().contains(o.artifact()), "nothing was committed to read: " + o.pass().read());
	}

	/**
	 * (b) o19: a pass is running and a re-request is already committed. The clear refuses at once
	 * without waiting; the requeue (uuid-only WHERE) waits for the requester; the next pass reads X.
	 */
	@Test
	void q15b_theRequeueWaitsWhenTheFlagIsAlreadyCommitted() throws Exception {
		Fixture f = fixture();
		assertEquals(1, releaseRepository.stampSbomReconcilePassStarted(f.release()));
		releaseRepository.markSbomReconcileRequested(f.release());
		assertEquals("true", flag(f.release()), "fixture: the re-request flag is committed");

		ExecutorService pool = Executors.newFixedThreadPool(2);
		Requester req = new Requester();
		CountDownLatch clearReturned = new CountDownLatch(1);
		CountDownLatch requeueReturned = new CountDownLatch(1);
		try {
			Future<?> a = req.start(pool, f, false);
			req.awaitRequested(a);
			Future<int[]> b = pool.submit(() -> {
				int firstClear = releaseRepository.clearSbomReconcileRequested(f.release());
				clearReturned.countDown();
				if (firstClear != 0) return new int[] {firstClear, -1, -1, -1};
				int requeued = releaseRepository.requeueSbomReconcile(f.release());
				requeueReturned.countDown();
				int stamped = releaseRepository.stampSbomReconcilePassStarted(f.release());
				int sawX = artifactsOf(f.deliverable()).contains(f.artifact()) ? 1 : 0;
				int secondClear = releaseRepository.clearSbomReconcileRequested(f.release());
				return new int[] {firstClear, requeued, stamped == 1 ? sawX : -2, secondClear};
			});
			assertTrue(clearReturned.await(WAIT_MS, TimeUnit.MILLISECONDS),
					"the first clear returns without waiting for the requester");
			awaitBlockedBy(req.pid.get(), b);
			assertEquals(1, requeueReturned.getCount(), "B is blocked at the requeue");
			assertFalse(b.isDone());
			assertEquals(1, requeueReturned.getCount(), "the requeue is still blocked right before go");
			req.go.countDown();
			a.get(WAIT_MS, TimeUnit.MILLISECONDS);
			int[] res = b.get(WAIT_MS, TimeUnit.MILLISECONDS);
			assertEquals(0, res[0], "the first clear is refused by the committed flag");
			assertEquals(1, res[1], "the requeue ran");
			assertEquals(1, res[2], "the second pass read D with X");
			assertEquals(1, res[3], "the second pass clears");
		} finally {
			req.go.countDown();
			pool.shutdownNow();
		}
	}
}
