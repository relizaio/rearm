/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.service.FoldedDigests.Drawn;
import io.reliza.service.SbomComponentService.ResolvedBom;

/**
 * SAFE-12 architecture 4.2 i19, i23 and i27: what the lock protocol (3.6, REQ-1223) takes. Lock
 * values are drawn with {@link FoldedDigests} so every count and order asserted is deterministic.
 */
class SbomCanonicalContentLocksIntegrationTest extends SbomCanonicalContentTestBase {

	private static final int NS = AdvisoryLockKey.SBOM_CANONICAL_CONTENT.getQueryVal();

	private List<Integer> lockedValues() {
		ArgumentCaptor<Integer> values = ArgumentCaptor.forClass(Integer.class);
		verify(mapRepository, atLeastOnce()).lockContentValue(eq(NS), values.capture());
		return values.getAllValues();
	}

	private int orgBand(UUID org) {
		Integer band = jdbcTemplate.queryForObject("SELECT hashtext(?) & -16", Integer.class, org.toString());
		return band == null ? 0 : band;
	}

	private static void assertStrictlyAscending(List<Integer> values) {
		for (int i = 1; i < values.size(); i++) {
			assertTrue(values.get(i - 1) < values.get(i), "strictly ascending: " + values);
		}
	}

	/** i19 (O1, O5 cost): a second pass with nothing changed takes the rebuild's locks only and writes nothing. */
	@Test
	void i19UnchangedPassTakesOneLockPerContentAndWritesNothing() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		List<Drawn> drawn = FoldedDigests.pick(mapRepository, org, 3);
		List<Bom> boms = new ArrayList<>();
		for (Drawn d : drawn) boms.add(bom(org, BomFormat.CYCLONEDX, d.digest(), purl("c")));
		boms.add(bom(org, BomFormat.CYCLONEDX, null, purl("plain")));
		for (Bom b : boms) attach(r, b);
		assertEquals(0, reconcile(r));
		Map<UUID, Long> xmins = new HashMap<>();
		for (Bom b : boms) xmins.put(b.uuid(), row(b.uuid()).xmin());
		clearInvocations(mapRepository, rebomService);

		assertEquals(0, reconcile(r));

		verify(mapRepository, never()).findRowByArtifactForUpdate(any(), any());
		verify(mapRepository, never()).moveToCanonical(any(), any(), any(), any());
		verify(mapRepository, never()).insertRow(any(), any(), any(), any(), any());
		verify(mapRepository, never()).stampOwnLegacyDigest(any(), any(), any(), any());
		verify(mapRepository, times(1)).contentLockValues(eq(org.toString()), any());
		verify(mapRepository, times(3)).lockContentValue(eq(NS), anyInt());
		List<Integer> values = lockedValues();
		List<Integer> expected = drawn.stream().map(Drawn::value).sorted().toList();
		assertEquals(expected, values);
		verify(rebomService, never()).parseBom(any(), any());
		verify(rebomService, never()).resolveBomMetas(any(), any());
		for (Bom b : boms) assertEquals(xmins.get(b.uuid()), row(b.uuid()).xmin());
	}

	/** i23: lockAll locks in ascending value, once per distinct value, whatever the order passed. */
	@Test
	void i23LockAllOrdersByValueNotByKeyText() {
		UUID org = newOrg();
		List<Drawn> d = FoldedDigests.pick(mapRepository, org, 4, (drawn, c) -> switch (drawn.size()) {
			case 0 -> true;
			case 1 -> c.value() != drawn.get(0).value()
					&& Integer.signum(c.digest().compareTo(drawn.get(0).digest()))
							== -Integer.signum(Integer.compare(c.value(), drawn.get(0).value()));
			case 2 -> c.value() != drawn.get(0).value() && c.value() != drawn.get(1).value();
			default -> c.value() == drawn.get(0).value();
		});
		List<Integer> expected = List.of(d.get(0).value(), d.get(1).value(), d.get(2).value()).stream().sorted().toList();
		TransactionTemplate tt = new TransactionTemplate(transactionManager);
		for (List<Integer> order : List.of(List.of(0, 1, 2, 3), List.of(3, 2, 1, 0), List.of(1, 3, 0, 2))) {
			clearInvocations(mapRepository);
			List<String> digests = order.stream().map(i -> d.get(i).digest()).toList();
			tt.executeWithoutResult(s -> canonicalContentLocks.lockAll(org, digests, null));
			assertEquals(expected, lockedValues(), "order " + order);
		}
	}

	/**
	 * i27 (F-8, REQ-1223): 40 contents in one org fold into at most 16 values of the org's band; the
	 * held rebuild shows at most 16 advisory locks in namespace 61; another org's rebuild of 40
	 * contents completes beside it when the bands differ.
	 */
	@Test
	void i27FortyContentsTakeAtMostSixteenLocksInTheOrgBand() throws Exception {
		UUID org = newOrg();
		UUID other = newOrg();
		for (int i = 0; i < 20 && orgBand(other) == orgBand(org); i++) other = newOrg();
		boolean bandsDiffer = orgBand(other) != orgBand(org);
		UUID r = newRelease(org);
		UUID rOther = newRelease(other);
		Map<UUID, ResolvedBom> resolved = fortyContents(org, r);
		Map<UUID, ResolvedBom> resolvedOther = fortyContents(other, rOther);
		clearInvocations(mapRepository);

		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger pid = new AtomicInteger();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
				pid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
				sbomComponentService.rebuildReleaseArtifactIndex(r, org, resolved, true, 0);
				held.countDown();
				try {
					release.await(60, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(held.await(60, TimeUnit.SECONDS));
			List<Integer> values = lockedValues();
			assertTrue(values.size() <= CanonicalContentLocks.SLOTS_PER_ORG, values.toString());
			assertStrictlyAscending(values);
			for (int v : values) assertEquals(orgBand(org), v & -16, "value " + v + " in the org band");
			Integer locks = jdbcTemplate.queryForObject("SELECT count(*) FROM pg_locks WHERE pid = ?"
					+ " AND locktype = 'advisory' AND classid = ?", Integer.class, pid.get(), NS);
			assertTrue(locks != null && locks >= 1 && locks <= CanonicalContentLocks.SLOTS_PER_ORG, "locks " + locks);
			if (bandsDiffer) {
				final UUID o = other;
				Future<?> beside = pool.submit(() -> sbomComponentService.rebuildReleaseArtifactIndex(rOther, o,
						resolvedOther, true, 0));
				beside.get(30, TimeUnit.SECONDS);
			}
			release.countDown();
			holder.get(60, TimeUnit.SECONDS);
		} finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	private Map<UUID, ResolvedBom> fortyContents(UUID org, UUID release) throws Exception {
		Map<UUID, ResolvedBom> resolved = new LinkedHashMap<>();
		List<Bom> boms = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			Bom b = bom(org, BomFormat.CYCLONEDX, digest("forty"), purl("f"));
			boms.add(b);
			attach(release, b);
		}
		assertEquals(0, reconcile(release));
		for (Bom b : boms) {
			MapRow m = row(b.uuid());
			resolved.put(b.uuid(), new ResolvedBom(m.canonical(), m.digest(),
					CanonicalContentLocks.digestKey(org, m.digest()), false, null));
		}
		return resolved;
	}

	/** i27, a legacy-sweep move: old and new keys with distinct values take two locks, ascending. */
	@Test
	void i27LegacyMoveTakesTwoLocks() throws Exception {
		UUID org = newOrg();
		List<Drawn> d = FoldedDigests.pick(mapRepository, org, 2);
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom c = bom(org, BomFormat.CYCLONEDX, d.get(0).digest(), x, y);
		seedComponentRows(org, c.uuid(), c, "2 hours");
		reupload(c, d.get(1).digest(), x, z);
		setParsedAt(c.uuid(), "1 hour");
		legacyRow(org, c.uuid(), c.uuid());
		clearInvocations(mapRepository);

		sbomComponentService.resolveCanonicalForContent(artifactService.getArtifactData(c.uuid()).orElseThrow(), org, null);

		assertEquals(key(org, d.get(1).digest()), row(c.uuid()).canonical());
		verify(mapRepository, times(2)).lockContentValue(eq(NS), anyInt());
		assertEquals(List.of(d.get(0).value(), d.get(1).value()).stream().sorted().toList(), lockedValues());
	}

	/** i27, a recorded move whose old and new keys fold to one value: one lock. */
	@Test
	void i27MoveWithKeysOfOneValueTakesOneLock() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		List<Drawn> d = FoldedDigests.pick(mapRepository, org, 2,
				(drawn, c) -> drawn.isEmpty() || c.value() == drawn.get(0).value());
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom a = bom(org, BomFormat.CYCLONEDX, d.get(0).digest(), x, y);
		attach(r, a);
		assertEquals(0, reconcile(r));
		reupload(a, d.get(1).digest(), x, z);
		clearInvocations(mapRepository);

		sbomComponentService.resolveCanonicalForContent(artifactService.getArtifactData(a.uuid()).orElseThrow(), org, r);

		assertEquals(key(org, d.get(1).digest()), row(a.uuid()).canonical());
		verify(mapRepository, times(1)).lockContentValue(eq(NS), anyInt());
		assertEquals(List.of(d.get(0).value()), lockedValues());
	}
}
