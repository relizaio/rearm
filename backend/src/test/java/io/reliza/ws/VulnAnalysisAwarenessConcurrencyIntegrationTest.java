/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ConclusionStamps;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-226 T-3 (h): two writes that each make the same IN_TRIAGE record EXPLOITABLE serialise on the row lock; the
 * first computes the awareness date, the second sees the first's EXPLOITABLE entry and carries it, so the record holds
 * one value.
 */
class VulnAnalysisAwarenessConcurrencyIntegrationTest extends ReleaseVexImportTestBase {

	@Autowired private PlatformTransactionManager txm;
	@Autowired private JdbcTemplate jdbc;

	private ExecutorService ex;
	private TransactionTemplate tt;

	@BeforeEach
	void rig() {
		ex = Executors.newFixedThreadPool(2);
		tt = new TransactionTemplate(txm);
	}

	@AfterEach
	void stop() {
		ex.shutdownNow();
	}

	@Test
	void twoFirstExploitableWritesComputeOnce() throws Exception {
		World w = world();
		String c = cve();
		VulnAnalysisData v = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {});
		Callable<VulnAnalysisData> exploitable = () -> vulnAnalysisService.updateAnalysisState(v.getUuid(),
				AnalysisState.EXPLOITABLE, null, "Reachable", null, null, List.of(AnalysisResponse.UPDATE), null, null,
				WU);
		race(exploitable, exploitable);
		VulnAnalysisData fin = vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow();
		List<VulnAnalysisData.AnalysisHistory> h = fin.getAnalysisHistory();
		assertEquals(3, h.size());
		assertNull(h.get(0).getAwarenessAt());
		String value = ConclusionStamps.format(h.get(0).getCreatedDate());
		assertEquals(value, h.get(1).getAwarenessAt(), "the first write computed");
		assertEquals(value, h.get(2).getAwarenessAt(), "the second carried it");
		assertEquals(AwarenessSource.FIRST_RECORDED, h.get(1).getAwarenessSource());
		assertEquals(AwarenessSource.FIRST_RECORDED, h.get(2).getAwarenessSource());
		assertTrue(h.get(1).getCreatedDate().isBefore(h.get(2).getCreatedDate())
				|| h.get(1).getCreatedDate().isEqual(h.get(2).getCreatedDate()));
		assertEquals(value, fin.getAwarenessAt());
		assertNotNull(fin.getAwarenessSource());
	}

	/** Runs {@code holder} in a transaction that keeps the row lock until {@code waiter} waits for it, then commits. */
	private <T> T race(Callable<?> holder, Callable<T> waiter) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Future<?> held = ex.submit(() -> tt.executeWithoutResult(s -> {
			try {
				holder.call();
				locked.countDown();
				release.await(60, TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}));
		assertTrue(locked.await(60, TimeUnit.SECONDS), "the holder took the lock");
		Future<T> waiting = ex.submit(waiter);
		awaitALockWaiter(waiting);
		release.countDown();
		held.get(60, TimeUnit.SECONDS);
		return waiting.get(60, TimeUnit.SECONDS);
	}

	private void awaitALockWaiter(Future<?> waiting) throws Exception {
		long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < until) {
			Integer n = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
					+ " AND wait_event_type = 'Lock' AND query ILIKE '%vuln_analysis%'", Integer.class);
			if (n != null && n > 0) return;
			if (waiting.isDone()) {
				waiting.get();
				fail("the waiter finished without waiting for the row lock");
			}
			Thread.sleep(50);
		}
		fail("the waiter never waited for the row lock");
	}
}
