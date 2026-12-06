/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ArtifactData.BomFormat;

/**
 * SAFE-12 architecture 4.2, the moves and their readers: i1 to i8, i18 and i20. An SBOM uploaded
 * again in place with changed content is parsed again and the releases holding it read the new
 * components; identical content is a no-op; another release holding another artifact of the old
 * content keeps its components; another org is untouched.
 */
class SbomCanonicalContentMoveIntegrationTest extends SbomCanonicalContentTestBase {

	/** i1 (S1, S12, O12, P2, R1): CycloneDX, same serial, changed components. */
	@Test
	void i1CycloneDxReuploadWithChangedContentIsParsedAgain() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);

		assertEquals(0, reconcile(r));
		MapRow first = row(a.uuid());
		assertEquals(a.uuid(), first.canonical());
		assertEquals(d1, first.digest());
		assertEquals(Set.of(x, y), inventory(r));

		String d2 = digest("d2");
		reupload(a, d2, x, z);
		assertEquals(0, reconcile(r));
		assertEquals(Set.of(x, z), inventory(r));
		assertEquals(2, listedComponents(r));
		MapRow moved = row(a.uuid());
		assertEquals(key(org, d2), moved.canonical());
		assertEquals(d2, moved.digest());
		assertFalse(moved.flowControl().contains("fanOutAt\""), moved.flowControl());
		assertTrue(moved.flowControl().contains("fanOutRequeuedAt"), moved.flowControl());
		assertFalse(hasComponentRows(a.uuid()), "last departure deletes the old canonical's rows");
		assertEquals(Set.of(key(org, d2)), indexCanonicals(org, r));
		verify(rebomService, times(2)).parseBom(eq(a.serial()), eq(org));

		// step 3: two re-uploads before one reconcile: one move, to the newest digest
		String w = purl("w"), v = purl("v");
		String d3 = digest("d3"), d4 = digest("d4");
		reupload(a, d3, x, w);
		reupload(a, d4, x, v);
		assertEquals(0, reconcile(r));
		assertEquals(key(org, d4), row(a.uuid()).canonical());
		assertEquals(Set.of(x, v), inventory(r));
		assertFalse(hasComponentRows(key(org, d3)));
		assertFalse(hasComponentRows(key(org, d2)));
		verify(rebomService, times(3)).parseBom(eq(a.serial()), eq(org));
	}

	/** i2 (S2): SPDX re-upload, REARM and ORIGINAL_FILE both change. */
	@Test
	void i2SpdxReuploadWithChangedContentIsParsedAgain() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.SPDX, d1, x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		assertEquals(Set.of(x, y), inventory(r));

		reupload(a, d2, x, z);
		assertEquals(0, reconcile(r));
		assertEquals(Set.of(x, z), inventory(r));
		MapRow moved = row(a.uuid());
		assertEquals(key(org, d2), moved.canonical());
		assertEquals(d2, moved.digest());
		assertFalse(hasComponentRows(a.uuid()));
		verify(rebomService, times(2)).parseBom(eq(a.serial()), eq(org));
	}

	/** i3 (S3, S4, O5): a version raised with the same REARM digest is a no-op, both formats. */
	@Test
	void i3IdenticalReuploadIsANoOp() throws Exception {
		UUID org = newOrg();
		for (BomFormat format : List.of(BomFormat.CYCLONEDX, BomFormat.SPDX)) {
			UUID r = newRelease(org);
			UUID r2 = newRelease(org);
			String x = purl("x"), y = purl("y");
			String d1 = digest("d1");
			Bom a = bom(org, format, d1, x, y);
			Bom b = bom(org, format, d1, x, y);
			attach(r, a);
			attach(r2, b);
			assertEquals(0, reconcile(r));
			assertEquals(0, reconcile(r2));
			clearMarker(r2);
			MapRow before = row(a.uuid());
			Set<UUID> indexBefore = indexCanonicals(org, r);
			clearInvocations(rebomService);

			reupload(a, d1, x, y); // new version, new ORIGINAL_FILE, same REARM
			assertEquals(0, reconcile(r));

			verify(rebomService, never()).parseBom(any(), any());
			MapRow after = row(a.uuid());
			assertEquals(before.canonical(), after.canonical());
			assertEquals(before.digest(), after.digest());
			assertEquals(before.flowControl(), after.flowControl());
			assertEquals(before.xmin(), after.xmin(), "the row is not written");
			assertEquals(indexBefore, indexCanonicals(org, r));
			assertFalse(marked(r2), format + ": no request for a no-op");
		}
	}

	/** i4 (S5, O10): the old content stays for another artifact on another release. */
	@Test
	void i4OldContentSharedWithAnotherReleaseIsUntouched() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		attach(r2, b);
		assertEquals(0, reconcile(r1));
		assertEquals(0, reconcile(r2));
		clearMarker(r2);
		assertEquals(a.uuid(), row(b.uuid()).canonical(), "B joined A's canonical by the recorded digest");
		MapRow bBefore = row(b.uuid());

		reupload(a, d2, x, z);
		assertEquals(0, reconcile(r1));

		assertEquals(Set.of(x, z), inventory(r1));
		assertEquals(Set.of(x, y), inventory(r2));
		assertEquals(bBefore, row(b.uuid()));
		assertTrue(hasComponentRows(a.uuid()), "B still holds the old content");
		assertTrue(marked(r2), "REQ-1206: releases indexed on the old canonical are requested");
		clearInvocations(rebomService);
		assertEquals(0, reconcile(r2));
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r2));
		verify(rebomService, never()).parseBom(any(), any());
	}

	/** i5 (S6, O9): changed to content another artifact holds: joins it, no parse. */
	@Test
	void i5ChangedToHeldContentJoinsWithoutParse() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		UUID r3 = newRelease(org);
		String x = purl("x"), y = purl("y"), c1 = purl("c1");
		String d1 = digest("d1"), d3 = digest("d3");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom c = bom(org, BomFormat.CYCLONEDX, d3, c1);
		attach(r1, a);
		attach(r2, b);
		attach(r3, c);
		reconcile(r1);
		reconcile(r2);
		reconcile(r3);
		clearInvocations(rebomService);

		reupload(a, d3, c1);
		assertEquals(0, reconcile(r1));

		assertEquals(c.uuid(), row(a.uuid()).canonical());
		assertEquals(d3, row(a.uuid()).digest());
		verify(rebomService, never()).parseBom(any(), any());
		assertEquals(Set.of(c1), inventory(r1));
		assertEquals(Set.of(x, y), inventory(r2));
	}

	/** i6 (O11, revert): back to content B holds; the content key A left alone is gone. */
	@Test
	void i6RevertJoinsTheOldCanonicalAndClearsTheLeftKey() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		Bom b = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		attach(r2, b);
		reconcile(r1);
		reconcile(r2);
		reupload(a, d2, x, z);
		reconcile(r1);
		assertTrue(hasComponentRows(key(org, d2)));
		clearInvocations(rebomService);

		reupload(a, d1, x, y);
		assertEquals(0, reconcile(r1));

		assertEquals(a.uuid(), row(a.uuid()).canonical(), "found by B's recorded digest");
		verify(rebomService, never()).parseBom(any(), any());
		assertFalse(hasComponentRows(key(org, d2)));
		assertEquals(0, indexRowsOn(key(org, d2)));
		assertEquals(Set.of(x, y), inventory(r1));
	}

	/** i7 (S15, S16, REQ-1207): an unmarked second holder is re-keyed and requested; a product reads it. */
	@Test
	void i7UnmarkedHolderIsRekeyedAndProductReadsTheNewSet() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		UUID p = newProductRelease(org, r1);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a);
		attach(r2, a);
		reconcile(r1);
		reconcile(r2);
		clearMarker(r1);
		clearMarker(r2);
		assertEquals(Set.of(a.uuid()), indexCanonicals(org, r2));

		reupload(a, d2, x, z); // no routine: nothing marks R2
		assertFalse(marked(r2));
		assertEquals(0, reconcile(r1));

		assertEquals(Set.of(key(org, d2)), indexCanonicals(org, r2), "re-keyed at the last departure");
		assertTrue(marked(r2));
		assertEquals(Set.of(x, z), inventory(r2));
		sbomComponentService.requestReconcile(p);
		assertEquals(0, reconcile(p));
		assertTrue(inventory(p).contains(z), inventory(p).toString());
		assertFalse(inventory(p).contains(y));
	}

	/** i8 (S14, REQ-1218): identical contents in two orgs; the other org is untouched. */
	@Test
	void i8AnotherOrgIsUntouched() throws Exception {
		UUID org1 = newOrg();
		UUID org2 = newOrg();
		UUID r1 = newRelease(org1);
		UUID r2 = newRelease(org2);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a1 = bom(org1, BomFormat.CYCLONEDX, d1, x, y);
		Bom a2 = bom(org2, BomFormat.CYCLONEDX, d1, x, y);
		attach(r1, a1);
		attach(r2, a2);
		reconcile(r1);
		reconcile(r2);
		reupload(a2, d2, x, z);
		reconcile(r2);
		clearMarker(r2);
		List<Map<String, Object>> org2Before = org2Rows(org2);

		reupload(a1, d2, x, z);
		assertEquals(0, reconcile(r1));

		assertEquals(org2Before, org2Rows(org2));
		assertNotEquals(key(org1, d2), key(org2, d2));
		assertEquals(key(org1, d2), row(a1.uuid()).canonical());
		assertFalse(marked(r2));
	}

	private List<Map<String, Object>> org2Rows(UUID org) {
		List<Map<String, Object>> rows = new ArrayList<>();
		rows.addAll(jdbcTemplate.queryForList("SELECT uuid, artifact_uuid, canonical_artifact_uuid, content_digest,"
				+ " flow_control::text FROM rearm.artifact_canonical_map WHERE org = ? ORDER BY uuid", org));
		rows.addAll(jdbcTemplate.queryForList("SELECT uuid, canonical_artifact_uuid, sbom_component_uuid"
				+ " FROM rearm.artifact_sbom_components WHERE org = ? ORDER BY uuid", org));
		rows.addAll(jdbcTemplate.queryForList("SELECT uuid, release_uuid, canonical_artifact_uuid"
				+ " FROM rearm.release_artifact_index WHERE org = ? ORDER BY uuid", org));
		return rows;
	}

	/** i18 (O2): an artifact without a REARM digest is mapped exactly as before. */
	@Test
	void i18DigestlessArtifactKeepsTodaysMapping() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x");
		Bom a = bom(org, BomFormat.CYCLONEDX, null, x);
		attach(r, a);
		assertEquals(0, reconcile(r));
		MapRow m = row(a.uuid());
		assertEquals(a.uuid(), m.canonical());
		assertNull(m.digest());
		assertEquals(Set.of(x), inventory(r));
		assertEquals(0, reconcile(r));
		assertEquals(m.xmin(), row(a.uuid()).xmin());
		verify(rebomService, times(1)).parseBom(eq(a.serial()), eq(org));
		verify(mapRepository, never()).findRowByArtifactForUpdate(any(), eq(a.uuid()));
		verify(mapRepository, never()).insertRow(any(), any(), eq(a.uuid()), any(), any());
	}

	/** i20 (REQ-1217): V109 applied. */
	@Test
	void i20MigrationAddsTheColumnAndBothPartialIndexes() {
		String nullable = jdbcTemplate.queryForObject("SELECT is_nullable FROM information_schema.columns"
				+ " WHERE table_schema = 'rearm' AND table_name = 'artifact_canonical_map' AND column_name = 'content_digest'",
				String.class);
		assertEquals("YES", nullable);
		List<String> defs = jdbcTemplate.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = 'rearm'"
				+ " AND indexname IN ('artifact_canonical_map_content_digest_idx',"
				+ " 'artifact_canonical_map_content_digest_pending_idx') ORDER BY indexname", String.class);
		assertEquals(2, defs.size(), defs.toString());
		assertTrue(defs.get(0).contains("(org, content_digest)") && defs.get(0).contains("IS NOT NULL"), defs.get(0));
		assertTrue(defs.get(1).contains("(canonical_artifact_uuid, artifact_uuid)") && defs.get(1).contains("IS NULL"),
				defs.get(1));
		assertNotNull(defs);
	}
}
