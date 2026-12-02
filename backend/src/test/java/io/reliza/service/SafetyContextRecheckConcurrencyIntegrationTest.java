/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;

/**
 * SAFE-3 4.2 i13 to i15 and 4.4 k6 (REQ-305, REQ-311, threat 5): the recheck serializes with
 * imports, decisions and other rechecks on SAFE-2's line lock (lock 60) and re-reads its rows under
 * it. Every wait is bounded (30 s), so a deadlock fails the test instead of hanging the suite.
 */
class SafetyContextRecheckConcurrencyIntegrationTest extends SafetyContextRecheckTestBase {

	private static final int TIMEOUT_SECONDS = 30;

	/** i13 (t6): 50 waiting rows of one upload, two rechecks at once: each row decided once, one ACTIVE per identity. */
	@Test
	void i13_concurrentRechecksDecideEachRowOnce() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		List<Level> levels = new ArrayList<>();
		for (int i = 0; i < 50; i++) levels.add(new Level("asset-" + i, PUMP, IEC_62304, "class-c"));
		upload(w, fawUser(w), doc(UUID.randomUUID().toString(), levels));
		List<SafetyContextProposalData> rows = rows(w);
		assertEquals(50, rows.size());
		Map<UUID, List<Integer>> before = writeState(rows);
		settle(w, PUMP);

		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<?>> runs = new ArrayList<>();
			for (int t = 0; t < 2; t++) {
				runs.add(pool.submit(() -> {
					start.await();
					recheck.recheckRelease(w.org(), w.release());
					return null;
				}));
			}
			start.countDown();
			for (Future<?> f : runs) f.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}

		for (SafetyContextProposalData row : rows) {
			SafetyContextProposalData p = reread(row);
			assertEquals(ProposalStatus.ACCEPTED, p.getStatus(), row.getAssetRefId());
			assertEquals(before.get(row.getUuid()).get(0) + 1, revision(row), row.getAssetRefId() + ": decided once");
			assertEquals(p.getAcceptedRecordUuid(), activeAt(p).orElseThrow().getUuid(), row.getAssetRefId());
		}
		List<SafetyContextRecordData> records = safetyContextService.listRecordsForScopeTarget(w.org(),
			AnalysisScope.COMPONENT.name(), w.component().getUuid(), true, 500, 0);
		assertEquals(50, records.size(), "one record per identity, none superseded by a second decision");
		assertTrue(records.stream().allMatch(r -> r.getStatus() == RecordStatus.ACTIVE));
	}

	/**
	 * i14, k6 (t4): thread A holds the pump row's line lock in its own transaction; the recheck B waits
	 * on it; A accepts a Class C at the identity and commits; B then reads A's record and stages its
	 * Class B as a DOWNGRADE compared with it.
	 */
	@Test
	void i14_k6_recheckWaitsOnTheLineLockAndReadsWhatCommittedUnderIt() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-b")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		settle(w, PUMP);
		AtomicReference<SafetyContextRecordData> written = new AtomicReference<>();

		holdTheLineLockDuringTheRecheck(w, row, () -> {
			SafetyContextProposalData c = reread(row);
			c.setUuid(UUID.randomUUID());
			c.setLevelRaw("class-c");
			c.setLevelNormalized("Class C");
			c.setLevelRank(2);
			c.setSourceAssertionHash("assertion-" + UUID.randomUUID());
			c.setSourceDocumentHash("doc-" + UUID.randomUUID());
			written.set(safetyContextService.upsertActive(c, AcceptedVia.MANUAL, WU.getLastUpdatedBy(), "concurrent", WU));
		});

		SafetyContextProposalData after = reread(row);
		assertEquals(ProposalStatus.PENDING, after.getStatus());
		assertEquals(GateRule.DOWNGRADE, after.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, after.getLevelChange());
		assertEquals(written.get().getUuid(), after.getComparedRecordUuid(), "compared with A's committed record");
		assertTrue(after.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
	}

	/** i15 (t5, O18): thread A rejects the row under the line lock during the recheck: B leaves it REJECTED. */
	@Test
	void i15_decisionDuringTheRecheckWins() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		settle(w, PUMP);
		int revisionBefore = revision(row);

		holdTheLineLockDuringTheRecheck(w, row, () -> safetyContextService.reject(row.getUuid(), "not ours", WU));

		SafetyContextProposalData after = reread(row);
		assertEquals(ProposalStatus.REJECTED, after.getStatus());
		assertEquals("not ours", after.getRejectReason());
		assertFalse(after.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE), "the recheck did not write it");
		assertEquals(revisionBefore + 1, revision(row), "only the reject saved it");
		assertTrue(activeAt(after).isEmpty());
	}

	/** Work A runs inside its own transaction while holding the row's line lock. */
	@FunctionalInterface
	private interface LockedWork {
		void run() throws Exception;
	}

	/**
	 * Thread A takes the row's line lock in its own transaction; thread B starts the recheck; after 2 s
	 * B must still be waiting; then A runs {@code work} and commits, and B must finish within the timeout.
	 */
	private void holdTheLineLockDuringTheRecheck(World w, SafetyContextProposalData row, LockedWork work) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		try {
			Future<?> a = pool.submit(() -> {
				transactionTemplate.executeWithoutResult(status -> {
					safetyContextService.lockCoarse(List.of(SafetyContextData.lineLockKey(row)));
					locked.countDown();
					try {
						if (!proceed.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) throw new IllegalStateException("not released");
						work.run();
					} catch (Exception e) {
						throw new IllegalStateException(e);
					}
				});
				return null;
			});
			assertTrue(locked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "A holds the lock");
			Future<?> b = pool.submit(() -> {
				recheck.recheckRelease(w.org(), w.release());
				return null;
			});
			Thread.sleep(2000);
			assertFalse(b.isDone(), "the recheck waits on the line lock");
			proceed.countDown();
			a.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			b.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} finally {
			proceed.countDown();
			pool.shutdownNow();
		}
	}
}
