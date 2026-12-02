/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.service.CanonicalContentPolicy.CanonicalOutcome;
import io.reliza.service.RebomService.BomMeta;
import io.reliza.service.SbomComponentService.CanonicalResolution;
import io.reliza.service.SbomComponentService.ResolvedBom;

/**
 * SAFE-12 architecture 4.2, lock waits and lock order: i11 (c) (a move waits for a rebuild on the
 * shared content key; a stale index row rebuilt during a last departure), i21 (legacy move against
 * a rebuild, F-2), i22 (four actors under load) and i25 (no rebom call inside a transaction, F-5).
 */
class SbomCanonicalContentLockOrderIntegrationTest extends SbomCanonicalContentTestBase {

	/** Rounds of i22; the design asks for 30. */
	private static final int LOAD_ROUNDS = 30;

	/** i11 (c): A's move off d1 waits on key(d1) while R2's rebuild holds it, then re-keys R2. */
	@Test
	void i11cMoveWaitsForTheRebuildHoldingItsOldKey() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		List<FoldedDigests.Drawn> drawn = FoldedDigests.pick(mapRepository, org, 2);
		String d1 = drawn.get(0).digest(), d2 = drawn.get(1).digest();
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		attach(r2, a);
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r2));
		clearMarker(r1);
		clearMarker(r2);
		reupload(a, d2, x, z);
		auditRowLocksPerTransaction();

		HeldTransaction rebuild = holdInTransaction(() -> sbomComponentService.rebuildReleaseArtifactIndex(r2, org,
				Map.of(a.uuid(), new ResolvedBom(a.uuid(), d1, dkey(org, d1), true, values(d1))), true, 0));
		rebuild.awaitHeld();
		Future<Integer> move = async(() -> reconcile(r1));
		assertWaitsOnlyForContentLock(lockValue(org, d1));
		rebuild.commit();
		assertEquals(0, join(move));

		assertEquals(key(org, d2), row(a.uuid()).canonical());
		assertEquals(Set.of(key(org, d2)), indexCanonicals(org, r2), "re-keyed after the rebuild committed");
		assertEquals(Set.of(x, z), inventory(r2));
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
	}

	/**
	 * i11 (c), second case: R3's index still names A but R3 no longer holds A; R3's rebuild (holding
	 * no key of A's) is held open while A's last departure re-keys A. No pg_locks assert: the move
	 * waits on R3's deleted index row or not at all.
	 */
	@Test
	void i11cStaleIndexRowRebuiltDuringTheLastDeparture() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r3 = newRelease(org);
		List<FoldedDigests.Drawn> drawn = FoldedDigests.pick(mapRepository, org, 3);
		String d1 = drawn.get(0).digest(), d2 = drawn.get(1).digest(), dE = drawn.get(2).digest();
		String x = purl("x"), y = purl("y"), z = purl("z"), e1 = purl("e");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom e = bom(org, BomFormat.CYCLONEDX, dE, e1);
		attach(r1, a);
		attach(r3, e);
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r3));
		clearMarker(r1);
		jdbcTemplate.update("INSERT INTO rearm.release_artifact_index (org, release_uuid, canonical_artifact_uuid)"
				+ " VALUES (?, ?, ?)", org, r3, a.uuid());
		assertEquals(Set.of(a.uuid(), e.uuid()), indexCanonicals(org, r3));
		reupload(a, d2, x, z);

		HeldTransaction rebuild = holdInTransaction(() -> sbomComponentService.rebuildReleaseArtifactIndex(r3, org,
				Map.of(e.uuid(), new ResolvedBom(e.uuid(), dE, dkey(org, dE), true, values(dE))), true, 0));
		rebuild.awaitHeld();
		Future<Integer> move = async(() -> reconcile(r1));
		try {
			move.get(2, TimeUnit.SECONDS); // the move may block on R3's deleted row, or finish
		} catch (TimeoutException expected) {
			// still waiting for the rebuild's row locks
		}
		rebuild.commit();
		assertEquals(0, join(move));

		assertEquals(Set.of(e.uuid()), indexCanonicals(org, r3));
		assertEquals(0, indexRowsOn(a.uuid()));
		assertFalse(hasComponentRows(a.uuid()));
		assertEquals(key(org, d2), row(a.uuid()).canonical());
		assertEquals(Set.of(key(org, d2)), indexCanonicals(org, r1));
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertTrue(logs.retries(a.uuid()).isEmpty());
	}

	/**
	 * i21 (F-2): R holds legacy B and A on canonical C = B (B before A), both at derived content D,
	 * A re-uploaded to d. A rebuild of R holding key(D) is open; A's legacy move (O7) waits on that
	 * advisory lock and on no row lock, past deadlock_timeout; no 40P01; B's row is not written.
	 */
	@Test
	void i21LegacyMoveWaitsForTheRebuildOnTheAdvisoryLockOnly() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		List<FoldedDigests.Drawn> drawn = FoldedDigests.pick(mapRepository, org, 2);
		String dD = drawn.get(0).digest(), d = drawn.get(1).digest();
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom first = bom(org, BomFormat.CYCLONEDX, dD, x, y);
		Bom second = bom(org, BomFormat.CYCLONEDX, dD, x, y);
		boolean ordered = first.uuid().toString().compareTo(second.uuid().toString()) < 0;
		Bom b = ordered ? first : second;
		Bom a = ordered ? second : first;
		attach(r, b);
		attach(r, a);
		assertEquals(0, reconcile(r));
		UUID c = b.uuid();
		assertEquals(c, row(a.uuid()).canonical());
		makeLegacy(b.uuid());
		makeLegacy(a.uuid());
		reupload(a, d, x, z);
		MapRow bBefore = row(b.uuid());
		auditRowLocksPerTransaction();

		Map<UUID, ResolvedBom> resolved = new LinkedHashMap<>();
		resolved.put(a.uuid(), new ResolvedBom(c, dD, dkey(org, dD), true, values(dD)));
		resolved.put(b.uuid(), new ResolvedBom(c, dD, dkey(org, dD), true, values(dD)));
		HeldTransaction rebuild = holdInTransaction(
				() -> sbomComponentService.rebuildReleaseArtifactIndex(r, org, resolved, true, 0));
		rebuild.awaitHeld();
		ArtifactData adA = artifactService.getArtifactData(a.uuid()).orElseThrow();
		Future<CanonicalResolution> move = async(() -> sbomComponentService.resolveCanonicalForContent(adA, org, null));
		assertWaitsOnlyForContentLock(lockValue(org, dD));
		Thread.sleep(3000); // past deadlock_timeout (1 s): a cycle would be reported now
		assertFalse(move.isDone());
		rebuild.commit();
		CanonicalResolution moved = join(move);

		assertEquals(CanonicalOutcome.O7, moved.outcome());
		assertEquals(key(org, d), row(a.uuid()).canonical());
		assertEquals(d, row(a.uuid()).digest());
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertTrue(logs.retries(a.uuid()).isEmpty());
		assertEquals(bBefore, row(b.uuid()), "A's move wrote only A's row");
		assertNull(row(b.uuid()).digest());

		ArtifactData adB = artifactService.getArtifactData(b.uuid()).orElseThrow();
		assertEquals(CanonicalOutcome.O6, sbomComponentService.resolveCanonicalForContent(adB, org, null).outcome());
		assertEquals(dD, row(b.uuid()).digest());
		assertEquals(c, row(b.uuid()).canonical());
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
	}

	/**
	 * i22: rounds of four concurrent actors over one org (the drain on R1, a force reconcile of R2,
	 * the legacy sweep, an uploader rotating A1 to A3 between d1, d2, d3) plus fan-out requeues on a
	 * fifth thread. No 40P01; after a final drain the org's rows are consistent.
	 */
	@Test
	void i22FourActorsUnderLoadKeepTheInvariants() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x");
		List<String> contents = List.of(digest("d1"), digest("d2"), digest("d3"));
		Map<String, String[]> setOf = new HashMap<>();
		for (String d : contents) setOf.put(d, new String[] { x, purl("p") });
		List<Bom> boms = new ArrayList<>();
		for (int i = 0; i < 3; i++) boms.add(bom(org, BomFormat.CYCLONEDX, contents.get(i), setOf.get(contents.get(i))));
		attach(r1, boms.get(0));
		attach(r1, boms.get(1));
		attach(r2, boms.get(1));
		attach(r2, boms.get(2));
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r2));
		for (Bom b : boms) makeLegacy(b.uuid()); // legacy rows for the first round
		auditRowLocksPerTransaction();

		Map<UUID, String> currentOf = new HashMap<>();
		for (int i = 0; i < 3; i++) currentOf.put(boms.get(i).uuid(), contents.get(i));
		List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
		for (int round = 1; round <= LOAD_ROUNDS; round++) {
			int k = round;
			CyclicBarrier start = new CyclicBarrier(5);
			List<Future<Void>> actors = new ArrayList<>();
			actors.add(actor(start, errors, () -> drain(r1)));
			actors.add(actor(start, errors, () -> sbomComponentService.forceReconcileWithDeps(r2)));
			actors.add(actor(start, errors, () -> sbomComponentService.sweepLegacyCanonicalDigests(500)));
			actors.add(actor(start, errors, () -> {
				for (int i = 0; i < 3; i++) {
					String next = contents.get((i + k) % 3);
					reuploadCommitted(boms.get(i), next, setOf.get(next));
					currentOf.put(boms.get(i).uuid(), next);
				}
			}));
			actors.add(actor(start, errors, () -> {
				for (UUID canonical : canonicalsOf(org)) mapRepository.requeueFanOutForCanonical(org, canonical);
			}));
			for (Future<Void> f : actors) join(f);
		}
		failOn(errors);

		for (int pass = 0; pass < 5 && (drain(r1) > 0 | drain(r2) > 0); pass++) {
			// drain until both passes are complete
		}
		assertEquals(0, drain(r1));
		assertEquals(0, drain(r2));

		List<String> deadlocks = new ArrayList<>(logs.messages(Level.WARN, "40P01"));
		deadlocks.addAll(logs.messages(Level.ERROR, "40P01"));
		deadlocks.addAll(logs.messages(Level.ERROR, "deadlock"));
		assertTrue(deadlocks.isEmpty(), deadlocks.toString());
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
		List<String> mixed = jdbcTemplate.queryForList("SELECT canonical_artifact_uuid::text"
				+ " FROM rearm.artifact_canonical_map WHERE org = ? AND content_digest IS NOT NULL"
				+ " GROUP BY canonical_artifact_uuid HAVING count(DISTINCT content_digest) > 1", String.class, org);
		assertTrue(mixed.isEmpty(), "canonicals recording two digests: " + mixed);
		assertNoRowNamesARowlessCanonical(org);
		List<String> orphans = jdbcTemplate.queryForList("SELECT i.canonical_artifact_uuid::text"
				+ " FROM rearm.release_artifact_index i WHERE i.org = ? AND NOT EXISTS (SELECT 1"
				+ " FROM rearm.artifact_canonical_map m WHERE m.canonical_artifact_uuid = i.canonical_artifact_uuid)",
				String.class, org);
		assertTrue(orphans.isEmpty(), "index rows naming a canonical no map row names: " + orphans);
		assertEquals(expected(setOf, currentOf, boms.get(0), boms.get(1)), inventory(r1));
		assertEquals(expected(setOf, currentOf, boms.get(1), boms.get(2)), inventory(r2));
	}

	/**
	 * i25 (F-5): parseBom and both resolveBomMetas probes run with no actual transaction, so the
	 * calling thread holds no advisory lock: a first sight (O4), a move (O12), a legacy move (O7)
	 * and the attestation probe of an AMBIGUOUS record.
	 */
	@Test
	void i25RebomIsNeverCalledInsideATransaction() throws Exception {
		List<String> inTransaction = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger resolutionCalls = new AtomicInteger();
		doAnswer(inv -> {
			if (fromResolution()) resolutionCalls.incrementAndGet();
			if (resolutionCallInTransaction()) inTransaction.add("parseBom");
			return parsedBySerial.get(inv.<UUID>getArgument(0));
		}).when(rebomService).parseBom(any(), any());
		doAnswer(inv -> {
			if (fromResolution()) resolutionCalls.incrementAndGet();
			if (resolutionCallInTransaction()) inTransaction.add("resolveBomMetas");
			BomMeta m = metaBySerial.get(inv.<UUID>getArgument(0));
			return m == null ? List.of() : List.of(m);
		}).when(rebomService).resolveBomMetas(any(), any());

		UUID org = newOrg();
		String x = purl("x"), y = purl("y"), z = purl("z"), w = purl("w");
		// first sight (O4), then a move (O12)
		UUID r = newRelease(org);
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		assertEquals(a.uuid(), row(a.uuid()).canonical());
		reupload(a, d2, x, z);
		assertEquals(0, reconcile(r));
		assertEquals(key(org, d2), row(a.uuid()).canonical());

		// legacy move (O7): B's row made legacy at D = d3, B re-uploaded to d4
		UUID rb = newRelease(org);
		String d3 = digest("d3"), d4 = digest("d4");
		Bom b = bom(org, BomFormat.CYCLONEDX, d3, x, w);
		attach(rb, b);
		assertEquals(0, reconcile(rb));
		makeLegacy(b.uuid());
		reupload(b, d4, w);
		ArtifactData adB = artifactService.getArtifactData(b.uuid()).orElseThrow();
		assertEquals(CanonicalOutcome.O7, sbomComponentService.resolveCanonicalForContent(adB, org, rb).outcome());

		// attestation probe of an AMBIGUOUS record {dA, dX}, rebom attesting dA
		UUID re = newRelease(org);
		String dA = digest("dA"), dX = digest("dX");
		Bom e = bom(org, BomFormat.CYCLONEDX, dA, y);
		writeRearmRecords(e, dA, dX);
		metaBySerial.put(e.serial(), meta(e.serial(), 2, dA));
		attach(re, e);
		assertEquals(0, reconcile(re));
		assertEquals(dA, row(e.uuid()).digest());
		verify(rebomService, atLeastOnce()).resolveBomMetas(e.serial(), org);

		// O4: P0, parse, P1; O12 and O7: the same; AMBIGUOUS: attestation probe, parse, P1
		assertTrue(resolutionCalls.get() >= 12, "resolution rebom calls: " + resolutionCalls.get());
		assertTrue(inTransaction.isEmpty(), "rebom called inside a transaction: " + inTransaction);
	}

	// ------------------------------------------------------------------ helpers

	/**
	 * A rebom call made by the SAFE-12 resolution (resolveCanonicalForContent and its fetch) while
	 * the thread has an actual transaction. Other callers (the acollection snapshot of a release
	 * save reads resolveBomMetas inside the save's transaction) are outside F-5 and not counted.
	 */
	private static boolean resolutionCallInTransaction() {
		return fromResolution() && TransactionSynchronizationManager.isActualTransactionActive();
	}

	private static boolean fromResolution() {
		return StackWalker.getInstance().walk(frames -> frames.anyMatch(f ->
				f.getClassName().startsWith(SbomComponentService.class.getName())
						&& RESOLUTION_FRAMES.contains(f.getMethodName())));
	}

	private static final Set<String> RESOLUTION_FRAMES = Set.of("resolveCanonicalForContent", "fetchContent");

	private Future<Void> actor(CyclicBarrier start, List<Throwable> errors, ThrowingRunnable body) {
		return async(() -> {
			start.await(JOIN_SECONDS, TimeUnit.SECONDS);
			try {
				body.run();
			} catch (Throwable t) {
				errors.add(t);
			}
		});
	}

	private Set<UUID> canonicalsOf(UUID org) {
		return new HashSet<>(jdbcTemplate.queryForList("SELECT DISTINCT canonical_artifact_uuid"
				+ " FROM rearm.artifact_canonical_map WHERE org = ?", UUID.class, org));
	}

	private static Set<String> expected(Map<String, String[]> setOf, Map<UUID, String> currentOf, Bom... held) {
		Set<String> purls = new HashSet<>();
		for (Bom b : held) purls.addAll(List.of(setOf.get(currentOf.get(b.uuid()))));
		return purls;
	}
}
