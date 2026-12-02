/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;

import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Rebom.ParsedBom;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.service.RebomService.BomMeta;
import io.reliza.service.SbomComponentService.CanonicalResolution;
import io.reliza.service.SbomComponentService.MoveRetryReason;
import io.reliza.service.SbomComponentService.ResolvedBom;

/**
 * SAFE-12 architecture 4.2, races of one resolution against uploads and against other
 * resolutions: i9 (a), (b), i10, i11 (a), (b), (d), i12 (a), (b). The lock-wait and lock-order
 * cases i11 (c), i21, i22 and i25 are in {@link SbomCanonicalContentLockOrderIntegrationTest}.
 */
class SbomCanonicalContentRaceIntegrationTest extends SbomCanonicalContentTestBase {

	/** i9 (a) (S10, P3): a re-upload committed during the parse leaves the fetch unproven. */
	@Test
	void i9aReuploadDuringTheParseIsNotProven() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z"), w = purl("w");
		String d1 = digest("d1"), d2 = digest("d2"), d3 = digest("d3");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		reupload(a, d2, x, z);

		AtomicBoolean raced = new AtomicBoolean();
		doAnswer(inv -> {
			UUID serial = inv.getArgument(0);
			ParsedBom answer = parsedBySerial.get(serial);
			if (a.serial().equals(serial) && raced.compareAndSet(false, true)) reuploadCommitted(a, d3, x, w);
			return answer;
		}).when(rebomService).parseBom(any(), any());
		clearInvocations(mapRepository);

		assertEquals(1, drain(r));
		verify(mapRepository, never()).findRowByArtifactForUpdate(any(), eq(a.uuid()));
		assertFalse(hasComponentRows(key(org, d2)));
		assertFalse(hasComponentRows(key(org, d3)));
		MapRow m = row(a.uuid());
		assertEquals(a.uuid(), m.canonical());
		assertEquals(d1, m.digest());
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r));
		assertEquals(Set.of(x, y), inventory(r));
		assertTrue(marked(r));
		assertEquals(1, failureCount(r));

		assertEquals(0, drain(r));
		assertEquals(key(org, d3), row(a.uuid()).canonical());
		assertEquals(Set.of(x, w), inventory(r));
	}

	/** i9 (b) (S10, P6): a re-upload committed after the proven fetch fails the committed-digest check. */
	@Test
	void i9bReuploadAfterTheProvenFetchRestartsTheMove() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z"), w = purl("w");
		String d1 = digest("d1"), d2 = digest("d2"), d3 = digest("d3");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		reupload(a, d2, x, z);

		AtomicInteger probes = new AtomicInteger();
		doAnswer(inv -> {
			UUID serial = inv.getArgument(0);
			BomMeta m = metaBySerial.get(serial);
			List<BomMeta> answer = m == null ? List.of() : List.of(m);
			if (a.serial().equals(serial) && probes.incrementAndGet() == 2) reuploadCommitted(a, d3, x, w);
			return answer;
		}).when(rebomService).resolveBomMetas(any(), any());
		clearInvocations(rebomService);

		assertEquals(0, drain(r));
		assertEquals(List.of(MoveRetryReason.RECORD_CHANGED.name()), logs.retries(a.uuid()));
		MapRow m = row(a.uuid());
		assertEquals(key(org, d3), m.canonical());
		assertEquals(d3, m.digest());
		assertFalse(hasComponentRows(key(org, d2)));
		assertEquals(0, mapRowsOn(key(org, d2)));
		verify(rebomService, times(2)).parseBom(eq(a.serial()), eq(org));
		assertEquals(Set.of(x, w), inventory(r));
	}

	/** i10 (S11, R2): drift between the resolution and the index rebuild. */
	@Test
	void i10DriftBeforeTheRebuildIsCountedAndNotStamped() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		reupload(a, d2, x, z); // committed d2, row still (A, d1)

		// a current entry that loaded d1 while d2 is committed
		resetSchemaVersion(r);
		assertTrue(rebuild(r, org, a.uuid(), new ResolvedBom(a.uuid(), d1, dkey(org, d1), true, values(d1))));
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r));
		assertEquals(0, schemaVersion(r));
		// a canonical that differs from the row's
		assertTrue(rebuild(r, org, a.uuid(), new ResolvedBom(UUID.randomUUID(), d2, dkey(org, d2), true, values(d2))));
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r), "written from the current rows");
		assertEquals(0, schemaVersion(r));
		// a current false entry whose committed digest differs is not drift by itself
		assertFalse(rebuild(r, org, a.uuid(), new ResolvedBom(a.uuid(), null, dkey(org, d1), false, values(d1))));
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r));
		assertNotEquals(0, schemaVersion(r), "control: a pass without drift stamps");

		// committed record AMBIGUOUS {dC, dX} (REQ-1222)
		UUID rc = newRelease(org);
		String dC = digest("dC"), dX = digest("dX");
		Bom c = bom(org, BomFormat.CYCLONEDX, dC, x);
		attach(rc, c);
		assertEquals(0, reconcile(rc));
		writeRearmRecords(c, dC, dX);
		assertEquals(2, artifactRepository.findRearmDigest(c.uuid()).size());
		assertFalse(rebuild(rc, org, c.uuid(), new ResolvedBom(c.uuid(), dC, dkey(org, dC), true, values(dC, dX))));
		assertTrue(rebuild(rc, org, c.uuid(), new ResolvedBom(c.uuid(), dC, dkey(org, dC), true, values(dC))));

		// through the drain: A2 resolved first (O5), B's first-sight parse commits a re-upload of A2
		UUID r2 = newRelease(org);
		String dA = digest("dA"), dA2 = digest("dA2"), dB = digest("dB"), b1 = purl("b");
		Bom a2 = bom(org, BomFormat.CYCLONEDX, dA, x, y);
		attach(r2, a2);
		assertEquals(0, reconcile(r2));
		Bom b = bom(org, BomFormat.CYCLONEDX, dB, b1);
		attach(r2, b); // release artifacts are collected in list order: A2, then B
		doAnswer(inv -> {
			UUID serial = inv.getArgument(0);
			if (b.serial().equals(serial)) reuploadCommitted(a2, dA2, x, z);
			return parsedBySerial.get(serial);
		}).when(rebomService).parseBom(any(), any());
		resetSchemaVersion(r2);

		assertEquals(1, drain(r2));
		assertTrue(marked(r2));
		assertEquals(0, schemaVersion(r2));
	}

	/**
	 * i11 (a) (S13, P6): the drain and a force reconcile both fetch the new content; the second to
	 * take the keys finds the row moved, restarts and finds O5.
	 */
	@Test
	void i11aDrainAndForceReconcileMoveOnce() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		attach(r2, a);
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r2));
		clearMarker(r1);
		clearMarker(r2);
		reupload(a, d2, x, z);

		latchParses(2, a.serial());
		clearInvocations(rebomService);
		ArtifactSbomComponentRepository rows = spyServiceField("artifactSbomComponentRepository",
				ArtifactSbomComponentRepository.class);
		auditRowLocksPerTransaction();

		Future<Integer> drained = async(() -> drain(r1));
		Future<Void> forced = async(() -> sbomComponentService.forceReconcileWithDeps(r2));
		join(drained);
		join(forced);

		assertEquals(List.of(MoveRetryReason.ROW_MOVED.name()), logs.retries(a.uuid()));
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		MapRow m = row(a.uuid());
		assertEquals(key(org, d2), m.canonical());
		assertEquals(d2, m.digest());
		verify(rebomService, times(2)).parseBom(eq(a.serial()), eq(org));
		verify(rows, times(1)).saveAll(argThat(componentRowsOf(key(org, d2))));
		assertEquals(Set.of(x, z), inventory(r1));
		assertEquals(Set.of(x, z), inventory(r2));
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
	}

	/** i11 (b): two artifacts leave one canonical at once; exactly one re-keys and deletes. */
	@Test
	void i11bTwoArtifactsLeavingOneCanonicalRekeyOnce() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z"), w = purl("w");
		String d1 = digest("d1"), d2 = digest("d2"), d3 = digest("d3");
		Bom a1 = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom a2 = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a1);
		attach(r2, a2);
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r2));
		UUID c = a1.uuid();
		assertEquals(c, row(a2.uuid()).canonical());
		reupload(a1, d2, x, z);
		reupload(a2, d3, x, w);

		latchParses(2, a1.serial(), a2.serial());
		ArtifactSbomComponentRepository rows = spyServiceField("artifactSbomComponentRepository",
				ArtifactSbomComponentRepository.class);
		ReleaseArtifactIndexRepository index = spyServiceField("releaseArtifactIndexRepository",
				ReleaseArtifactIndexRepository.class);
		auditRowLocksPerTransaction();

		Future<Integer> f1 = async(() -> reconcile(r1));
		Future<Integer> f2 = async(() -> reconcile(r2));
		join(f1);
		join(f2);

		assertEquals(key(org, d2), row(a1.uuid()).canonical());
		assertEquals(key(org, d3), row(a2.uuid()).canonical());
		verify(index, times(1)).rekeyCanonical(eq(org), eq(c), any());
		verify(rows, times(1)).deleteByOrgAndCanonicalArtifactUuid(org, c);
		assertFalse(hasComponentRows(c));
		assertEquals(0, indexRowsOn(c));
		assertEquals(0, mapRowsOn(c));
		assertEquals(Set.of(x, z), inventory(r1));
		assertEquals(Set.of(x, w), inventory(r2));
		assertTrue(logs.retries(a1.uuid()).isEmpty());
		assertTrue(logs.retries(a2.uuid()).isEmpty());
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
	}

	/** i11 (d) (F-3): two resolutions of A that loaded d' and d''; the second restarts under key(d'). */
	@Test
	void i11dResolutionsOfTwoLoadedContentsEndOnTheNewest() throws Exception {
		F3 f = f3Setup(false);
		assertEquals(key(f.org, f.dpp), row(f.a.uuid()).canonical());
		assertEquals(f.dpp, row(f.a.uuid()).digest());
		assertFalse(hasComponentRows(key(f.org, f.dp)));
		assertEquals(0, mapRowsOn(key(f.org, f.dp)));
		assertEquals(0, indexRowsOn(key(f.org, f.dp)));
	}

	/** i11 (d), second case: a newcomer of content d' resolved while the second move's restart runs. */
	@Test
	void i11dNewcomerDuringTheRestartNeverNamesARowlessCanonical() throws Exception {
		F3 f = f3Setup(true);
		assertEquals(key(f.org, f.dpp), row(f.a.uuid()).canonical());
		MapRow n = row(f.newcomer.uuid());
		assertEquals(f.dp, n.digest());
		assertTrue(Set.of(key(f.org, f.dp), f.newcomer.uuid()).contains(n.canonical()), n.toString());
		assertTrue(hasComponentRows(n.canonical()));
		if (!n.canonical().equals(key(f.org, f.dp))) assertFalse(hasComponentRows(key(f.org, f.dp)));
		assertNoRowNamesARowlessCanonical(f.org);
	}

	private record F3(UUID org, Bom a, String dp, String dpp, Bom newcomer) {}

	/**
	 * The F-3 sequence of i11 (d): A at d1 is re-uploaded to d'; the first resolution loads d' and is
	 * held inside its committed-digest read; A is re-uploaded to d''; the second resolution loads d''
	 * and waits on key(d1) (pg_locks); the first commits, the second rolls back and restarts.
	 */
	private F3 f3Setup(boolean withNewcomer) throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		List<FoldedDigests.Drawn> drawn = FoldedDigests.pick(mapRepository, org, 3);
		String d1 = drawn.get(0).digest(), dp = drawn.get(1).digest(), dpp = drawn.get(2).digest();
		String x = purl("x"), y = purl("y"), p = purl("p"), q = purl("q");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		assertEquals(0, reconcile(r1));
		reupload(a, dp, x, p);
		ArtifactData loadedP = artifactService.getArtifactData(a.uuid()).orElseThrow();

		Bom newcomer = null;
		UUID rn = null;
		AtomicReference<Future<Integer>> newcomerPass = new AtomicReference<>();
		if (withNewcomer) {
			rn = newRelease(org);
			newcomer = bom(org, BomFormat.CYCLONEDX, dp, x, p);
			attach(rn, newcomer);
			UUID rnFinal = rn;
			AtomicInteger parses = new AtomicInteger();
			doAnswer(inv -> {
				UUID serial = inv.getArgument(0);
				// A's parses: the first resolution's d', the second's d'', then the restart's d''
				if (a.serial().equals(serial) && parses.incrementAndGet() == 3) {
					newcomerPass.set(async(() -> reconcile(rnFinal)));
				}
				return parsedBySerial.get(serial);
			}).when(rebomService).parseBom(any(), any());
		}

		CountDownLatch readDone = new CountDownLatch(1);
		CountDownLatch proceed = new CountDownLatch(1);
		AtomicBoolean armed = new AtomicBoolean(true);
		doAnswer(inv -> {
			Object committed = callThrough(inv);
			if (a.uuid().equals(inv.getArgument(0)) && armed.compareAndSet(true, false)) {
				readDone.countDown();
				await(proceed);
			}
			return committed;
		}).when(artifactRepository).findRearmDigest(any());
		auditRowLocksPerTransaction();

		Future<CanonicalResolution> first = async(
				() -> sbomComponentService.resolveCanonicalForContent(loadedP, org, null));
		await(readDone);
		reuploadCommitted(a, dpp, x, q); // the upload takes none of the move's locks
		ArtifactData loadedPP = artifactService.getArtifactData(a.uuid()).orElseThrow();
		Future<CanonicalResolution> second = async(
				() -> sbomComponentService.resolveCanonicalForContent(loadedPP, org, null));
		assertWaitsOnlyForContentLock(lockValue(org, d1));
		proceed.countDown();

		assertEquals(key(org, dp), join(first).canonical());
		assertEquals(key(org, dpp), join(second).canonical());
		if (withNewcomer) {
			assertTrue(newcomerPass.get() != null, "the newcomer ran during the restart");
			join(newcomerPass.get());
		}
		assertEquals(MoveRetryReason.ROW_MOVED.name(), logs.retries(a.uuid()).get(0));
		assertEquals(1, logs.retries(a.uuid()).size());
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertTrue(rowLockViolations.isEmpty(), rowLockViolations.toString());
		return new F3(org, a, dp, dpp, newcomer);
	}

	/** i12 (a) (O3, P4): two first sights of one content; one component write, both on one canonical. */
	@Test
	void i12aTwoFirstSightsOfOneContentShareOneCanonical() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y");
		String d = digest("d");
		Bom n1 = bom(org, BomFormat.CYCLONEDX, d, x, y);
		Bom n2 = bom(org, BomFormat.CYCLONEDX, d, x, y);
		attach(r1, n1);
		attach(r2, n2);

		latchParses(2, n1.serial(), n2.serial());
		ArtifactSbomComponentRepository rows = spyServiceField("artifactSbomComponentRepository",
				ArtifactSbomComponentRepository.class);
		Future<Integer> f1 = async(() -> reconcile(r1));
		Future<Integer> f2 = async(() -> reconcile(r2));
		assertEquals(0, join(f1));
		assertEquals(0, join(f2));

		UUID canonical = row(n1.uuid()).canonical();
		assertEquals(canonical, row(n2.uuid()).canonical());
		assertEquals(d, row(n2.uuid()).digest());
		verify(rebomService, times(1)).parseBom(eq(n1.serial()), eq(org));
		verify(rebomService, times(1)).parseBom(eq(n2.serial()), eq(org));
		verify(rows, times(1)).saveAll(any());
		assertTrue(hasComponentRows(canonical));
		assertTrue(logs.retries(n1.uuid()).isEmpty());
		assertTrue(logs.retries(n2.uuid()).isEmpty());
		assertTrue(sqlStateRetries().isEmpty(), sqlStateRetries().toString());
		assertEquals(Set.of(x, y), inventory(r1));
		assertEquals(Set.of(x, y), inventory(r2));
	}

	/**
	 * i12 (b): a first sight of d1 planned to join A while A's last departure from A completes first:
	 * the newcomer finds A rowless with nothing fetched, restarts once and creates its own canonical.
	 */
	@Test
	void i12bLeaveFirstNewcomerRestartsAndCreatesItsOwn() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		assertEquals(0, reconcile(r1));
		reupload(a, d2, x, z);
		Bom n = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r2, n);

		HeldAtLocks newcomer = holdAtFirstLock(() -> reconcile(r2));
		assertEquals(0, reconcile(r1)); // A leaves its own canonical: the last departure
		assertFalse(hasComponentRows(a.uuid()));
		assertEquals(0, newcomer.release());

		assertEquals(List.of(MoveRetryReason.TARGET_WITHOUT_ROWS.name()), logs.retries(n.uuid()));
		MapRow m = row(n.uuid());
		assertEquals(d1, m.digest());
		assertTrue(Set.of(n.uuid(), key(org, d1)).contains(m.canonical()), m.toString());
		assertTrue(hasComponentRows(m.canonical()));
		assertEquals(Set.of(x, y), inventory(r2));
		assertNoRowNamesARowlessCanonical(org);
	}

	/** i12 (b), the other order: the newcomer joins A before A's leave, which then is not last. */
	@Test
	void i12bJoinFirstKeepsTheCanonicalsRows() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		assertEquals(0, reconcile(r1));
		reupload(a, d2, x, z);
		Bom n = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r2, n);

		HeldAtLocks leaver = holdAtFirstLock(() -> reconcile(r1)); // fetched, about to take its keys
		assertEquals(0, reconcile(r2));
		assertEquals(a.uuid(), row(n.uuid()).canonical());
		assertEquals(0, leaver.release());

		assertEquals(key(org, d2), row(a.uuid()).canonical());
		assertTrue(hasComponentRows(a.uuid()), "A's leave was not the last");
		assertTrue(logs.retries(n.uuid()).isEmpty());
		assertTrue(logs.retries(a.uuid()).isEmpty());
		assertEquals(Set.of(x, y), inventory(r2));
		assertEquals(Set.of(x, z), inventory(r1));
		assertNoRowNamesARowlessCanonical(org);
	}

	// ------------------------------------------------------------------ helpers

	/** A pass held on its thread's first content-lock call (inside its move transaction, before any lock). */
	private record HeldAtLocks(CountDownLatch go, Future<Integer> pass) {
		int release() throws Exception {
			go.countDown();
			return join(pass);
		}
	}

	private HeldAtLocks holdAtFirstLock(Callable<Integer> body) {
		AtomicReference<Thread> holder = new AtomicReference<>();
		AtomicBoolean armed = new AtomicBoolean(true);
		CountDownLatch atLock = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		doAnswer(inv -> {
			if (Thread.currentThread() == holder.get() && armed.compareAndSet(true, false)) {
				atLock.countDown();
				await(go);
			}
			return callThrough(inv);
		}).when(mapRepository).contentLockValues(any(), any());
		Future<Integer> pass = async(() -> {
			holder.set(Thread.currentThread());
			return body.call();
		});
		await(atLock);
		return new HeldAtLocks(go, pass);
	}

	/** parseBom of the given serials blocks until {@code parties} calls of them arrived. */
	private void latchParses(int parties, UUID... serials) {
		Set<UUID> held = Set.of(serials);
		CountDownLatch all = new CountDownLatch(parties);
		doAnswer(inv -> {
			UUID serial = inv.getArgument(0);
			if (held.contains(serial)) {
				all.countDown();
				await(all);
			}
			return parsedBySerial.get(serial);
		}).when(rebomService).parseBom(any(), any());
	}

	private static ArgumentMatcher<Iterable<ArtifactSbomComponent>> componentRowsOf(UUID canonical) {
		return it -> {
			if (it == null) return false;
			boolean any = false;
			for (ArtifactSbomComponent c : it) {
				if (!canonical.equals(c.getCanonicalArtifactUuid())) return false;
				any = true;
			}
			return any;
		};
	}

	private boolean rebuild(UUID release, UUID org, UUID artifact, ResolvedBom entry) {
		return sbomComponentService.rebuildReleaseArtifactIndex(release, org, Map.of(artifact, entry), true, 0);
	}

	private void resetSchemaVersion(UUID release) {
		jdbcTemplate.update("UPDATE rearm.releases SET sbom_schema_version = 0 WHERE uuid = ?", release);
	}
}
