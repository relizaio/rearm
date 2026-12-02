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
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import io.reliza.model.ArtifactData.BomFormat;

/**
 * SAFE-12 architecture 4.2 i26 (F-7 test b, REQ-1222, S20): records written before the deploy can
 * carry a caller's REARM beside rebom's. Such an AMBIGUOUS record is resolved only by the value
 * rebom attests (probe P0), never by a declared one: no join to the declared content, no keep on it,
 * and no resolution when rebom attests a value the record does not hold.
 */
class SbomCanonicalContentAttestationIntegrationTest extends SbomCanonicalContentTestBase {

	/** Canonical E of the org holding content dE with component rows {e}. */
	private Bom holder(UUID org, String dE, String e) throws Exception {
		UUID rE = newRelease(org);
		Bom holder = bom(org, BomFormat.CYCLONEDX, dE, e);
		attach(rE, holder);
		assertEquals(0, reconcile(rE));
		assertEquals(dE, row(holder.uuid()).digest());
		return holder;
	}

	private int componentRowsUnder(UUID canonical) {
		Integer n = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_sbom_components"
				+ " WHERE canonical_artifact_uuid = ?", Integer.class, canonical);
		return n == null ? 0 : n;
	}

	/** (a) join refused: a declared REARM naming E's content never joins E. */
	@Test
	void aDeclaredValueNeverJoinsItsContent() throws Exception {
		UUID org = newOrg();
		String dE = digest("dE"), dA = digest("dA");
		String e = purl("e"), a1 = purl("a");
		Bom e1 = holder(org, dE, e);
		UUID r = newRelease(org);
		Bom a = bom(org, BomFormat.CYCLONEDX, dA, a1);
		declareRearm(a.uuid(), dE);
		attach(r, a);

		assertEquals(0, reconcile(r));

		MapRow m = row(a.uuid());
		assertEquals(dA, m.digest());
		assertTrue(a.uuid().equals(m.canonical()) || key(org, dA).equals(m.canonical()), m.toString());
		assertNotEquals(e1.uuid(), m.canonical());
		assertEquals(Set.of(a1), inventory(r));
		verify(rebomService, times(1)).parseBom(eq(a.serial()), eq(org));
	}

	/** (b) keep refused: a declared value equal to the row's digest does not keep the old content. */
	@Test
	void bADeclaredValueNeverKeepsTheOldContent() throws Exception {
		UUID org = newOrg();
		UUID r2 = newRelease(org);
		String dOld = digest("dOld"), dNew = digest("dNew");
		String o = purl("o"), n = purl("n");
		Bom b = bom(org, BomFormat.CYCLONEDX, dOld, o);
		attach(r2, b);
		assertEquals(0, reconcile(r2));
		assertEquals(dOld, row(b.uuid()).digest());
		reupload(b, dNew, n); // rebom (2, dNew)
		declareRearm(b.uuid(), dOld);
		clearInvocations(rebomService, mapRepository);

		assertEquals(0, reconcile(r2));

		assertEquals(dNew, row(b.uuid()).digest());
		assertEquals(Set.of(n), inventory(r2));
		InOrder order = inOrder(rebomService, mapRepository);
		order.verify(rebomService).resolveBomMetas(eq(b.serial()), eq(org));
		order.verify(mapRepository).findRowByArtifact(org, b.uuid());

		// (e) once re-uploaded with a SINGLE record, the artifact resolves as SINGLE: no probe, O5
		String dN2 = digest("dN2"), n2 = purl("n2");
		reupload(b, dN2, n2);
		assertEquals(0, reconcile(r2));
		assertEquals(dN2, row(b.uuid()).digest());
		long xmin = row(b.uuid()).xmin();
		clearInvocations(rebomService);
		assertEquals(0, reconcile(r2));
		verify(rebomService, never()).resolveBomMetas(any(), any());
		verify(rebomService, never()).parseBom(any(), any());
		assertEquals(xmin, row(b.uuid()).xmin());
	}

	/** (c) not attested (P7): rebom attests a value the record does not hold; nothing resolves. */
	@Test
	void cAnUnattestedRecordIsNotResolved() throws Exception {
		UUID org = newOrg();
		String dE = digest("dE"), dA = digest("dA"), dZ = digest("dZ");
		holder(org, dE, purl("e"));
		UUID r = newRelease(org);
		Bom a = bom(org, BomFormat.CYCLONEDX, dA, purl("a"));
		declareRearm(a.uuid(), dE);
		metaBySerial.put(a.serial(), meta(a.serial(), 3, dZ));
		attach(r, a);

		assertEquals(1, drain(r));

		assertNull(row(a.uuid()));
		assertEquals(0, componentRowsUnder(key(org, dA)));
		assertEquals(0, componentRowsUnder(a.uuid()));
		assertTrue(marked(r));
		assertFalse(logs.messages(Level.WARN, "[SBOM-CONTENT-NOT-PROVEN]", a.uuid().toString()).isEmpty());
		// E's own rows are E's: nothing was written under dE's content key either
		assertEquals(0, componentRowsUnder(key(org, dE)));
	}

	/**
	 * (d) re-upload during the resolution: the attestation probe's stub commits an in-place
	 * re-upload of B (SINGLE d3) before answering (2, dNew). The move's record check fails once and
	 * the restart moves B to d3's content. dNew's content is held by another artifact here, so the
	 * pass reaches the move without a fetch (a fetch would see rebom's (3, d3) at its own probe and
	 * end as CONTENT_NOT_PROVEN before the move).
	 */
	@Test
	void dAReuploadDuringTheProbeRestartsTheMove() throws Exception {
		UUID org = newOrg();
		UUID r2 = newRelease(org);
		String dOld = digest("dOld"), dNew = digest("dNew"), d3 = digest("d3");
		String o = purl("o"), n = purl("n"), t = purl("t");
		holder(org, dNew, n);
		Bom b = bom(org, BomFormat.CYCLONEDX, dOld, o);
		attach(r2, b);
		assertEquals(0, reconcile(r2));
		reupload(b, dNew, n);
		declareRearm(b.uuid(), dOld);
		AtomicBoolean first = new AtomicBoolean(true);
		doAnswer(inv -> {
			if (first.getAndSet(false)) {
				reuploadCommitted(b, d3, t);
				return List.of(meta(b.serial(), 2, dNew));
			}
			return List.of(metaBySerial.get(b.serial()));
		}).when(rebomService).resolveBomMetas(eq(b.serial()), any());

		assertEquals(0, reconcile(r2));

		assertEquals(List.of("RECORD_CHANGED"), logs.retries(b.uuid()));
		MapRow m = row(b.uuid());
		assertEquals(d3, m.digest());
		assertEquals(key(org, d3), m.canonical());
		assertEquals(Set.of(t), inventory(r2));
	}
}
