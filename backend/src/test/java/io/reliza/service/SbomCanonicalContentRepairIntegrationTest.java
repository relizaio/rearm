/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.ArtifactVersionSnapshot;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.service.SbomComponentService.LegacyDigestSweep;

/**
 * SAFE-12 architecture 4.2 i13 (REQ-1211 to REQ-1213, acceptance 4): the repair job over map rows
 * written before V109. Rows are seeded with a null content digest by native INSERT, their
 * canonicals' component rows with a chosen parsed_at, and the artifacts' histories as the upload
 * path writes them. The job reads the null rows of every org from an in-memory cursor, so each case
 * runs it until two calls have returned a short page and then asserts on its own rows only.
 */
class SbomCanonicalContentRepairIntegrationTest extends SbomCanonicalContentTestBase {

	private static final int BATCH = 500;

	/** Runs the job until two calls returned a short page; returns every call's result. */
	private List<LegacyDigestSweep> runJob() {
		return runJob(BATCH);
	}

	private List<LegacyDigestSweep> runJob(int batch) {
		List<LegacyDigestSweep> calls = new ArrayList<>();
		int shortPages = 0;
		for (int i = 0; i < 10_000 && shortPages < 2; i++) {
			LegacyDigestSweep s = sbomComponentService.sweepLegacyCanonicalDigests(batch);
			calls.add(s);
			if (s.rowsRead() < batch) shortPages++;
		}
		return calls;
	}

	private void setHistory(UUID artifact, List<ArtifactVersionSnapshot> history) throws Exception {
		jdbcTemplate.update("UPDATE rearm.artifacts SET record_data = jsonb_set(record_data, '{previousVersions}',"
				+ " CAST(? AS jsonb)) WHERE uuid = ?", Utils.OM.writeValueAsString(history), artifact);
	}

	private static ArtifactVersionSnapshot snapshot(UUID originalUuid, ZonedDateTime date, UUID org, Bom bom,
			String rearmDigest) {
		Set<DigestRecord> records = new LinkedHashSet<>(List.of(rearm(rearmDigest), originalFile()));
		return new ArtifactVersionSnapshot(originalUuid, date, "0", ArtifactType.BOM.name(), null, List.of(), List.of(),
				BomFormat.CYCLONEDX, StoredIn.REARM, null, records, List.of(), null, List.of(), org, null, null);
	}

	private void clearMarkers(UUID... releases) {
		for (UUID r : releases) clearMarker(r);
	}

	/** (a) fresh: the job stamps D on that row, moves nothing, marks nothing. */
	@Test
	void aFreshLegacyRowIsStamped() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String d1 = digest("d1");
		Bom c = bom(org, BomFormat.CYCLONEDX, d1, purl("x"), purl("y"));
		seedComponentRows(org, c.uuid(), c, "1 hour");
		legacyRow(org, c.uuid(), c.uuid());
		indexRow(org, r, c.uuid());
		clearMarkers(r);
		clearInvocations(rebomService);

		runJob();

		MapRow m = row(c.uuid());
		assertEquals(c.uuid(), m.canonical());
		assertEquals(d1, m.digest());
		assertFalse(marked(r));
		verify(rebomService, never()).parseBom(eq(c.serial()), any());
	}

	/**
	 * (b) stale and (c) contagion: C re-uploaded an hour after its parse, B on C with the old content,
	 * N created after the re-upload and mapped to C by the old chase.
	 */
	@Test
	void bStaleRowMovesAndCContagionMovesWhileTheFreshRowIsStamped() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		UUID rB = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom c = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		seedComponentRows(org, c.uuid(), c, "2 hours");
		reupload(c, d2, x, z); // own snapshot of d1 dated now
		setParsedAt(c.uuid(), "1 hour");
		Bom n = bom(org, BomFormat.CYCLONEDX, d2, x, z);
		attach(r, c);
		attach(rB, b);
		legacyRow(org, c.uuid(), c.uuid());
		legacyRow(org, b.uuid(), c.uuid());
		legacyRow(org, n.uuid(), c.uuid());
		indexRow(org, r, c.uuid());
		indexRow(org, rB, c.uuid());
		clearMarkers(r, rB);
		long bXmin = row(b.uuid()).xmin();
		AtomicReference<MapRow> bAtCMove = new AtomicReference<>();
		doAnswer(inv -> {
			if (c.uuid().equals(inv.getArgument(1))) bAtCMove.set(row(b.uuid()));
			return callThrough(inv);
		}).when(mapRepository).moveToCanonical(eq(org), eq(c.uuid()), any(), any());
		clearInvocations(rebomService);

		runJob();

		assertEquals(new MapRowDigest(c.uuid(), d1), digestOf(b.uuid()), "B stamped with d1, B's row only");
		assertEquals(new MapRowDigest(key(org, d2), d2), digestOf(c.uuid()));
		assertEquals(new MapRowDigest(key(org, d2), d2), digestOf(n.uuid()), "contagion moved");
		MapRow bThen = bAtCMove.get();
		assertTrue(bThen != null && (bThen.xmin() == bXmin && bThen.digest() == null || d1.equals(bThen.digest())),
				"C's move did not write B's row: " + bThen);
		verify(rebomService, times(1)).parseBom(any(), eq(org));
		assertTrue(marked(r));
		assertTrue(hasComponentRows(c.uuid()), "B still holds C");

		assertEquals(0, drain(r));
		assertEquals(Set.of(x, z), inventory(r));
		assertEquals(Set.of(x, y), inventory(rB));
	}

	private record MapRowDigest(UUID canonical, String digest) {}

	private MapRowDigest digestOf(UUID artifact) {
		MapRow m = row(artifact);
		return new MapRowDigest(m.canonical(), m.digest());
	}

	/** (d) undecidable, artifact unreadable: each digest-bearing row moves, C is never stamped. */
	@Test
	void dUndecidableCanonicalMovesEveryRowAndIsNeverStamped() throws Exception {
		UUID org = newOrg();
		UUID rU = newRelease(org);
		UUID u = UUID.randomUUID(); // names no artifact
		String p = purl("p"), q = purl("q");
		String dA1 = digest("dA1"), dA2 = digest("dA2");
		Bom a1 = bom(org, BomFormat.CYCLONEDX, dA1, p);
		Bom a2 = bom(org, BomFormat.CYCLONEDX, dA2, q);
		seedComponentRows(org, u, a1, "1 hour");
		legacyRow(org, a1.uuid(), u);
		legacyRow(org, a2.uuid(), u);
		indexRow(org, rU, u);
		clearMarkers(rU);

		runJob();

		verify(mapRepository, never()).stampOwnLegacyDigest(any(), any(), eq(u), any());
		assertEquals(dA1, row(a1.uuid()).digest());
		assertEquals(dA2, row(a2.uuid()).digest());
		assertNotEquals(u, row(a1.uuid()).canonical());
		assertNotEquals(u, row(a2.uuid()).canonical());
		assertTrue(hasComponentRows(row(a1.uuid()).canonical()));
		assertTrue(hasComponentRows(row(a2.uuid()).canonical()));
		assertEquals(0, mapRowsOn(u));
		assertFalse(hasComponentRows(u), "deleted with its last row");
		assertTrue(marked(rU));
	}

	/** (e) a row of an artifact without a REARM digest: no write, read again on the next wrap. */
	@Test
	void eDigestlessRowIsPassedOver() throws Exception {
		UUID org = newOrg();
		Bom e = bom(org, BomFormat.CYCLONEDX, null, purl("e"));
		seedComponentRows(org, e.uuid(), e, "1 hour");
		legacyRow(org, e.uuid(), e.uuid());
		long xmin = row(e.uuid()).xmin();

		runJob();
		runJob();

		assertNull(row(e.uuid()).digest());
		assertEquals(xmin, row(e.uuid()).xmin());
	}

	/** Idempotency: a second run over the same rows writes no map row and marks no release. */
	@Test
	void aSecondRunChangesNothing() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom c = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		seedComponentRows(org, c.uuid(), c, "2 hours");
		reupload(c, d2, x, z);
		setParsedAt(c.uuid(), "1 hour");
		legacyRow(org, c.uuid(), c.uuid());
		legacyRow(org, b.uuid(), c.uuid());
		indexRow(org, r, c.uuid());
		runJob();
		clearMarkers(r);
		Map<UUID, Long> xmins = Map.of(c.uuid(), row(c.uuid()).xmin(), b.uuid(), row(b.uuid()).xmin());

		runJob();

		assertEquals(xmins, Map.of(c.uuid(), row(c.uuid()).xmin(), b.uuid(), row(b.uuid()).xmin()));
		assertFalse(marked(r));
	}

	/**
	 * Batch: 120 fresh rows are all stamped, at most 50 per call, with full pages before the end. The page size is the
	 * sweep's argument (the scheduler passes 500), so a page of 50 over 120 rows is the same shape -- full pages, then a
	 * short one -- as 500 over 1200 was, at a tenth of the rows.
	 */
	@Test
	void batchOf120FreshRowsIsStampedInPagesOf50() throws Exception {
		int batch = 50;
		UUID org = newOrg();
		String shared = purl("shared");
		Bom template = bom(org, BomFormat.CYCLONEDX, digest("template"), shared);
		seedComponentRows(org, template.uuid(), template, "1 hour");
		UUID componentUuid = jdbcTemplate.queryForObject("SELECT sbom_component_uuid FROM rearm.artifact_sbom_components"
				+ " WHERE canonical_artifact_uuid = ? LIMIT 1", UUID.class, template.uuid());
		List<UUID> artifacts = new ArrayList<>();
		for (int i = 0; i < 120; i++) {
			Bom a = bom(org, BomFormat.CYCLONEDX, digest("batch"), shared);
			artifacts.add(a.uuid());
		}
		List<Object[]> components = new ArrayList<>();
		List<Object[]> rows = new ArrayList<>();
		for (UUID a : artifacts) {
			components.add(new Object[] { UUID.randomUUID(), org, a, componentUuid, shared });
			rows.add(new Object[] { UUID.randomUUID(), org, a, a });
		}
		jdbcTemplate.batchUpdate("INSERT INTO rearm.artifact_sbom_components (uuid, org, canonical_artifact_uuid,"
				+ " sbom_component_uuid, exact_purl, parents, parsed_at) VALUES (?, ?, ?, ?, ?, '[]'::jsonb,"
				+ " now() - interval '1 hour')", components);
		jdbcTemplate.batchUpdate("INSERT INTO rearm.artifact_canonical_map (uuid, org, artifact_uuid,"
				+ " canonical_artifact_uuid, created_date, content_digest) VALUES (?, ?, ?, ?, now(), NULL)", rows);

		List<LegacyDigestSweep> calls = runJob(batch);

		assertTrue(calls.stream().allMatch(s -> s.rowsRead() <= batch));
		assertTrue(calls.subList(0, calls.size() - 1).stream().anyMatch(s -> s.rowsRead() == batch), calls.toString());
		Integer unstamped = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_canonical_map"
				+ " WHERE org = ? AND content_digest IS NULL AND artifact_uuid <> ?", Integer.class, org, template.uuid());
		assertEquals(0, unstamped);
		Integer moved = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_canonical_map"
				+ " WHERE org = ? AND canonical_artifact_uuid <> artifact_uuid", Integer.class, org);
		assertEquals(0, moved);
	}

	/**
	 * (f) the job and a force reconcile of a release holding the same legacy artifact at once, both
	 * held after their unlocked read: one stamp or one move, the loser restarts once and finds O5.
	 */
	@Test
	void fJobAndForceReconcileRaceOnOneLegacyRow() throws Exception {
		for (boolean stale : List.of(false, true)) {
			UUID org = newOrg();
			UUID r = newRelease(org);
			String x = purl("x"), y = purl("y"), z = purl("z");
			String d1 = digest("d1"), d2 = digest("d2");
			Bom c = bom(org, BomFormat.CYCLONEDX, d1, x, y);
			seedComponentRows(org, c.uuid(), c, "2 hours");
			if (stale) reupload(c, d2, x, z);
			setParsedAt(c.uuid(), "1 hour");
			attach(r, c);
			legacyRow(org, c.uuid(), c.uuid());
			indexRow(org, r, c.uuid());
			CountDownLatch bothRead = new CountDownLatch(2);
			doAnswer(inv -> {
				Object result = callThrough(inv);
				bothRead.countDown();
				bothRead.await(30, TimeUnit.SECONDS);
				return result;
			}).when(mapRepository).findRowByArtifact(eq(org), eq(c.uuid()));

			ExecutorService pool = Executors.newFixedThreadPool(2);
			try {
				Future<?> job = pool.submit(() -> {
					// the job's resolution of this one row, as the sweep calls it
					sbomComponentService.resolveCanonicalForContent(
							artifactService.getArtifactData(c.uuid()).orElseThrow(), org, null);
				});
				Future<?> force = pool.submit(() -> sbomComponentService.forceReconcileWithDeps(r));
				job.get(60, TimeUnit.SECONDS);
				force.get(60, TimeUnit.SECONDS);
			} finally {
				pool.shutdownNow();
				doAnswer(SbomCanonicalContentTestBase::callThrough).when(mapRepository).findRowByArtifact(eq(org), eq(c.uuid()));
			}

			String expected = stale ? d2 : d1;
			assertEquals(expected, row(c.uuid()).digest());
			assertEquals(stale ? key(org, d2) : c.uuid(), row(c.uuid()).canonical());
			assertEquals(List.of("ROW_MOVED"), logs.retries(c.uuid()), "stale=" + stale);
			assertTrue(logs.messages(Level.WARN, "40P01").isEmpty());
			verify(mapRepository, times(stale ? 1 : 0)).moveToCanonical(eq(org), eq(c.uuid()), any(), any());
			verify(mapRepository, times(stale ? 0 : 1)).stampOwnLegacyDigest(eq(org), eq(c.uuid()), any(), any());
		}
	}

	/** (g) F-1: a manual replace's transferred history is never read for X. */
	@Test
	void gTransferredPredecessorHistoryIsIgnored() throws Exception {
		UUID org = newOrg();
		String d1 = digest("d1"), dX = digest("dX");
		String xp = purl("x");
		Bom y = bom(org, BomFormat.CYCLONEDX, d1, purl("y"));
		Bom x = bom(org, BomFormat.CYCLONEDX, dX, xp);
		Bom zz = bom(org, BomFormat.CYCLONEDX, dX, xp);
		assertTrue(sharedArtifactService.transferArtifactVersionHistory(y.uuid(), x.uuid(), WU));
		List<ArtifactVersionSnapshot> transferred = artifactService.getArtifactData(x.uuid()).orElseThrow()
				.getPreviousVersions();
		assertTrue(transferred.stream().anyMatch(s -> y.uuid().equals(s.originalUuid())), transferred.toString());
		seedComponentRows(org, x.uuid(), x, "0 minutes");
		jdbcTemplate.update("UPDATE rearm.artifact_sbom_components SET parsed_at = parsed_at + interval '1 minute'"
				+ " WHERE canonical_artifact_uuid = ?", x.uuid());
		legacyRow(org, x.uuid(), x.uuid());
		legacyRow(org, zz.uuid(), x.uuid());

		runJob();

		assertEquals(new MapRowDigest(x.uuid(), dX), digestOf(x.uuid()));
		assertEquals(new MapRowDigest(x.uuid(), dX), digestOf(zz.uuid()));
		verify(mapRepository, never()).moveToCanonical(eq(org), any(), any(), any());
		Integer d1Rows = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_canonical_map"
				+ " WHERE org = ? AND content_digest = ?", Integer.class, org, d1);
		assertEquals(0, d1Rows);
	}

	/** (h) undecidable by an unattributed snapshot: nothing stamped on C; both rows move. */
	@Test
	void hUnattributedSnapshotMakesTheCanonicalUndecidable() throws Exception {
		UUID org = newOrg();
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom c = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		seedComponentRows(org, c.uuid(), c, "2 hours");
		reupload(c, d2, x, z);
		setParsedAt(c.uuid(), "1 hour");
		setHistory(c.uuid(), List.of(snapshot(null, ZonedDateTime.now(), org, c, d1)));
		legacyRow(org, c.uuid(), c.uuid());
		legacyRow(org, b.uuid(), c.uuid());

		runJob();

		verify(mapRepository, never()).stampOwnLegacyDigest(any(), any(), eq(c.uuid()), any());
		assertEquals(new MapRowDigest(key(org, d2), d2), digestOf(c.uuid()));
		assertEquals(new MapRowDigest(key(org, d1), d1), digestOf(b.uuid()), "parsed from d1 under a content key");
		assertTrue(hasComponentRows(key(org, d1)));
		assertFalse(hasComponentRows(c.uuid()));
	}

	/** (i) F-7: an AMBIGUOUS legacy canonical is never stamped and never joins the declared value. */
	@Test
	void iAmbiguousLegacyCanonicalIsNeverStamped() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		UUID rE = newRelease(org);
		String x = purl("x"), y = purl("y"), e1 = purl("e");
		String d1 = digest("d1"), dX = digest("dX");
		Bom e = bom(org, BomFormat.CYCLONEDX, dX, e1);
		attach(rE, e);
		reconcile(rE);
		assertEquals(dX, row(e.uuid()).digest());
		Bom c = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		seedComponentRows(org, c.uuid(), c, "1 hour");
		// as a record written before the deploy: rebom's REARM d1 beside a declared REARM dX
		declareRearm(c.uuid(), dX);
		legacyRow(org, c.uuid(), c.uuid());
		legacyRow(org, b.uuid(), c.uuid());
		indexRow(org, r, c.uuid());
		clearMarkers(r);
		clearInvocations(rebomService);

		runJob();

		verify(mapRepository, never()).stampOwnLegacyDigest(any(), any(), eq(c.uuid()), any());
		Integer dXRows = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_canonical_map"
				+ " WHERE org = ? AND content_digest = ?", Integer.class, org, dX);
		assertEquals(1, dXRows, "only E records dX");
		assertEquals(new MapRowDigest(key(org, d1), d1), digestOf(b.uuid()));
		assertEquals(new MapRowDigest(key(org, d1), d1), digestOf(c.uuid()));
		verify(rebomService, times(1)).parseBom(any(), eq(org));
		assertFalse(hasComponentRows(c.uuid()), "deleted with its last row");
		assertTrue(marked(r));
	}
}
