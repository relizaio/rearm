/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.AcollectionData;
import io.reliza.model.AcollectionData.ArtifactChangelog;
import io.reliza.model.AcollectionData.DiffComponent;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.BucketFlowControl;
import io.reliza.model.ReleaseData;
import io.reliza.model.SyntheticDtrackBucket;
import io.reliza.model.SyntheticDtrackBucket.IngestState;
import io.reliza.model.dto.ArtifactScanStatusDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SyntheticDtrackBucketRepository;

/**
 * SAFE-12 architecture 4.2, the readers of a moved artifact: fan-out (i14), the changelog (i15),
 * the enrichment BOM pick (i16), the unmapped-artifact heal (i17) and a failed fetch (i24).
 */
class SbomCanonicalContentReadersIntegrationTest extends SbomCanonicalContentTestBase {

	@Autowired private SyntheticSbomService syntheticSbomService;
	@Autowired private SyntheticDtrackBucketRepository bucketRepository;
	@Autowired private AcollectionService acollectionService;
	@Autowired private SystemInfoService systemInfoService;

	private static String iso(ZonedDateTime t) {
		return DateTimeFormatter.ISO_INSTANT.format(t.toInstant());
	}

	private static String base(String purl) {
		return purl.substring(0, purl.indexOf('@'));
	}

	/** A COMPONENT release on the same branch as {@code previous}, next version. */
	private UUID nextReleaseOnBranch(UUID org, UUID previous) throws Exception {
		ReleaseData prev = sharedReleaseService.getReleaseData(previous).orElseThrow();
		return ossReleaseService.createRelease(ReleaseDto.builder()
				.component(prev.getComponent()).branch(prev.getBranch()).org(org)
				.status(ReleaseData.ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
				.version("1.0.1").build(), WU).getUuid();
	}

	/** i14 (T12): the moved canonical is never fanned out and requeued; a fan-out pass scans A on it. */
	@Test
	void i14AMovedArtifactIsFannedOutOnItsNewContent() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		String d1 = digest("d1"), d2 = digest("d2");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		reconcile(r);
		reupload(a, d2, x, z);
		reconcile(r);

		assertTrue(mapRepository.findNeverFannedOutCanonicals(org, 2000).contains(key(org, d2)));
		assertTrue(row(a.uuid()).flowControl().contains("fanOutRequeuedAt"));

		jdbcTemplate.update("UPDATE rearm.sbom_components SET synthetic_bucket_index = 0 WHERE org = ?"
				+ " AND canonical_purl IN (?, ?)", org, x, z);
		// the ingest that covers the new content lands after the move's requeue (a requeued canonical
		// waits for a bucket update newer than its requeue)
		// on the database clock, which stamped the requeue
		ZonedDateTime t1 = jdbcTemplate.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class)
				.atZoneSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
		SyntheticDtrackBucket b = new SyntheticDtrackBucket();
		b.setOrg(org);
		b.setBucketIndex(0);
		b.setIngestState(IngestState.INGESTED);
		Map<String, Object> refMap = new HashMap<>();
		refMap.put(x, x);
		refMap.put(z, z);
		b.setRefMap(refMap);
		Map<String, Object> findings = new HashMap<>();
		findings.put(z, new HashMap<>(Map.of("vulns", new ArrayList<>(List.of(Map.of("vulnId", "CVE-SAFE12-Z", "severity", "HIGH"))))));
		findings.put(y, new HashMap<>(Map.of("vulns", new ArrayList<>(List.of(Map.of("vulnId", "CVE-SAFE12-Y", "severity", "HIGH"))))));
		b.setFindings(findings);
		b.setLastUpdatedDate(t1);
		b.setFlowControl(new BucketFlowControl(new LinkedHashMap<>(), iso(t1)));
		bucketRepository.save(b);

		Object owner = AopTestUtils.getUltimateTargetObject(syntheticSbomService);
		Object realReleases = ReflectionTestUtils.getField(owner, "releaseRepository");
		ReflectionTestUtils.setField(owner, "releaseRepository", Mockito.mock(ReleaseRepository.class));
		try {
			int passes = 0;
			do {
				syntheticSbomService.fanOutOrg(org);
			} while (systemInfoService.getFanOutWalk(org) != null && ++passes < 20);
		} finally {
			ReflectionTestUtils.setField(owner, "releaseRepository", realReleases);
			jdbcTemplate.update("update rearm.system_info set data = data #- cast(? as text[]) where id = 1",
					"{fanOutDrainedAt," + org + "}");
			jdbcTemplate.update("update rearm.system_info set data = data #- cast(? as text[]) where id = 1",
					"{fanOutWalk," + org + "}");
		}

		String metrics = jdbcTemplate.queryForObject("SELECT metrics::text FROM rearm.artifacts WHERE uuid = ?",
				String.class, a.uuid());
		assertNotNull(metrics);
		assertFalse(metrics.contains("\"lastScanned\": null"), syntheticSbomService.explainArtifactScanStatus(
				artifactService.getArtifactData(a.uuid()).orElseThrow()) + " / " + metrics);
		assertTrue(metrics.contains("CVE-SAFE12-Z"), metrics);
		assertFalse(metrics.contains("CVE-SAFE12-Y"), metrics);
	}

	/** i15 (T11): the changelog of R against its predecessor shows z added and y removed. */
	@Test
	void i15TheChangelogFollowsTheNewContent() throws Exception {
		UUID org = newOrg();
		UUID rPrev = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		attach(rPrev, bom(org, BomFormat.CYCLONEDX, digest("prev"), x, y));
		assertEquals(0, drain(rPrev));
		UUID r = nextReleaseOnBranch(org, rPrev);
		String d1 = digest("d1");
		Bom a = bom(org, BomFormat.CYCLONEDX, d1, x, y);
		attach(r, a);
		assertEquals(0, drain(r));

		reupload(a, digest("d2"), x, z);
		assertEquals(0, drain(r));

		AcollectionData latest = acollectionService.getLatestCollectionDataOfRelease(r);
		assertNotNull(latest);
		assertNotNull(latest.getArtifactComparison());
		ArtifactChangelog log = latest.getArtifactComparison().changelog();
		assertEquals(rPrev, latest.getArtifactComparison().comparedReleaseUuid());
		assertTrue(log.added().stream().map(DiffComponent::purl).anyMatch(p -> p.startsWith(base(z))), log.toString());
		assertTrue(log.removed().stream().map(DiffComponent::purl).anyMatch(p -> p.startsWith(base(y))), log.toString());
		assertFalse(log.added().stream().map(DiffComponent::purl).anyMatch(p -> p.startsWith(base(x))), log.toString());
	}

	private UUID resolveBomForComponent(UUID org, String canonicalPurl) {
		UUID component = jdbcTemplate.queryForObject("SELECT uuid FROM rearm.sbom_components WHERE org = ?"
				+ " AND canonical_purl = ?", UUID.class, org, canonicalPurl);
		Object target = AopTestUtils.getUltimateTargetObject(sbomComponentService);
		return ReflectionTestUtils.invokeMethod(target, "resolveBomForComponent", org, component);
	}

	/** i16 (REQ-1215): the BOM picked for a component under a content key, a legacy canonical, a stale key. */
	@Test
	void i16TheEnrichmentBomPickFollowsTheMapRows() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom a = bom(org, BomFormat.CYCLONEDX, digest("d1"), x, y);
		attach(r, a);
		reconcile(r);
		reupload(a, digest("d2"), x, z);
		reconcile(r);
		assertEquals(a.serial(), resolveBomForComponent(org, z), "a content key resolves through A's map row");

		String l = purl("legacy");
		Bom c = bom(org, BomFormat.CYCLONEDX, digest("dc"), l);
		seedComponentRows(org, c.uuid(), c, "1 hour");
		legacyRow(org, c.uuid(), c.uuid());
		assertEquals(c.serial(), resolveBomForComponent(org, l), "a legacy canonical answers as today");

		reupload(a, digest("d3"), purl("w")); // A's record no longer holds d2; nothing reconciled
		assertNull(resolveBomForComponent(org, z), "no artifact of the key holds its content");
	}

	/** i17 (REQ-1214, REQ-1203): an unmapped digest-bearing artifact, resolved as the sweep resolves it. */
	@Test
	void i17UnmappedArtifactsAreResolvedByContent() throws Exception {
		UUID org = newOrg();
		UUID r = newRelease(org);
		String x = purl("x");
		String d1 = digest("d1");
		Bom held = bom(org, BomFormat.CYCLONEDX, d1, x);
		attach(r, held);
		reconcile(r);

		// joins a canonical a row of the org records, no parse
		Bom joiner = bom(org, BomFormat.CYCLONEDX, d1, x);
		clearInvocations(rebomService);
		resolveAsTheSweep(joiner, org);
		assertEquals(held.uuid(), row(joiner.uuid()).canonical());
		verify(rebomService, never()).parseBom(any(), any());

		// a new digest: row and component rows under its own uuid in one commit
		String n = purl("n");
		Bom fresh = bom(org, BomFormat.CYCLONEDX, digest("dn"), n);
		AtomicInteger rowsDuringParse = new AtomicInteger(-1);
		doAnswer(inv -> {
			rowsDuringParse.set(mapRowsOf(fresh.uuid()));
			return parsedBySerial.get(fresh.serial());
		}).when(rebomService).parseBom(eq(fresh.serial()), any());
		resolveAsTheSweep(fresh, org);
		assertEquals(0, rowsDuringParse.get(), "no map row exists while the parse runs");
		assertEquals(fresh.uuid(), row(fresh.uuid()).canonical());
		assertTrue(hasComponentRows(fresh.uuid()));

		// a fetch failure leaves it unmapped with no component rows
		Bom failing = bom(org, BomFormat.CYCLONEDX, digest("df"), purl("f"));
		doAnswer(inv -> {
			throw new IllegalStateException("rebom down");
		}).when(rebomService).parseBom(eq(failing.serial()), any());
		resolveAsTheSweep(failing, org);
		assertNull(row(failing.uuid()));
		assertFalse(hasComponentRows(failing.uuid()));

		// a never-mapped artifact whose uuid a legacy row already names as canonical
		String q = purl("q");
		String dq = digest("dq");
		Bom named = bom(org, BomFormat.CYCLONEDX, dq, q);
		Bom other = bom(org, BomFormat.CYCLONEDX, digest("dother"), purl("o"));
		seedComponentRows(org, named.uuid(), other, "1 hour");
		legacyRow(org, other.uuid(), named.uuid());
		MapRow legacyBefore = row(other.uuid());
		Integer componentsBefore = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_sbom_components"
				+ " WHERE canonical_artifact_uuid = ?", Integer.class, named.uuid());
		resolveAsTheSweep(named, org);
		assertEquals(key(org, dq), row(named.uuid()).canonical());
		assertEquals(legacyBefore, row(other.uuid()));
		assertEquals(componentsBefore, jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_sbom_components"
				+ " WHERE canonical_artifact_uuid = ?", Integer.class, named.uuid()));
	}

	private int mapRowsOf(UUID artifact) {
		Integer n = jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.artifact_canonical_map WHERE artifact_uuid = ?",
				Integer.class, artifact);
		return n == null ? 0 : n;
	}

	/** The unmapped sweep's call for a digest-bearing artifact (REQ-1214). */
	private void resolveAsTheSweep(Bom bom, UUID org) {
		ArtifactData ad = artifactService.getArtifactData(bom.uuid()).orElseThrow();
		sbomComponentService.resolveCanonicalForContent(ad, org, null);
	}

	/** The i7 setup of i24: A on R1 and R2, product P over R1, A stamped by a fan-out pass, re-uploaded to d2. */
	private record FailedFetch(UUID org, UUID r1, UUID r2, UUID p, Bom a, String x, String y, String z, String fanOutAt) {}

	private FailedFetch failedFetchSetup() throws Exception {
		UUID org = newOrg();
		UUID r1 = newRelease(org);
		UUID r2 = newRelease(org);
		UUID p = newProductRelease(org, r1);
		String x = purl("x"), y = purl("y"), z = purl("z");
		Bom a = bom(org, BomFormat.CYCLONEDX, digest("d1"), x, y);
		attach(r1, a);
		attach(r2, a);
		reconcile(r1);
		reconcile(r2);
		sbomComponentService.requestReconcile(p);
		reconcile(p);
		clearMarker(r1);
		clearMarker(r2);
		clearMarker(p);
		String fanOutAt = iso(ZonedDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS).minusMinutes(5));
		assertEquals(1, mapRepository.stampFanOutPass(org, a.uuid(), fanOutAt, ZonedDateTime.now(ZoneOffset.UTC)));
		return new FailedFetch(org, r1, r2, p, a, x, y, z, fanOutAt);
	}

	/** The failed pass of i24 (a), (b) and (c): nothing changes and R1 keeps its marker. */
	private void assertTheFailedPassChangedNothing(FailedFetch f, String d1) {
		MapRow m = row(f.a().uuid());
		assertEquals(f.a().uuid(), m.canonical());
		assertEquals(d1, m.digest());
		assertTrue(hasComponentRows(f.a().uuid()));
		assertEquals(Set.of(f.a().uuid()), indexCanonicals(f.org(), f.r1()));
		assertEquals(Set.of(f.a().uuid()), indexCanonicals(f.org(), f.r2()));
		assertEquals(Set.of(f.x(), f.y()), inventory(f.r1()));
		assertEquals(Set.of(f.x(), f.y()), inventory(f.r2()));
		assertEquals(2, listedComponents(f.r1()));
		assertEquals(2, listedComponents(f.r2()));
		assertTrue(inventory(f.p()).contains(f.y()));
		assertTrue(marked(f.r1()));
		assertEquals(1, failureCount(f.r1()));
		ArtifactScanStatusDto status = syntheticSbomService.explainArtifactScanStatus(
				artifactService.getArtifactData(f.a().uuid()).orElseThrow());
		assertEquals(f.a().uuid(), status.canonicalArtifactUuid());
		assertTrue(m.flowControl().contains(f.fanOutAt()), "fanOutAt kept, no requeue: " + m.flowControl());
	}

	/** i24 (a): parseBom throws for the d2 fetch; then rebom answers and the move completes. */
	@Test
	void i24aAFailedParseKeepsTheOldContentUntilRebomAnswers() throws Exception {
		FailedFetch f = failedFetchSetup();
		String d1 = row(f.a().uuid()).digest();
		String d2 = digest("d2");
		reupload(f.a(), d2, f.x(), f.z());
		doAnswer(inv -> {
			throw new IllegalStateException("rebom down");
		}).when(rebomService).parseBom(eq(f.a().serial()), any());

		assertEquals(1, drain(f.r1()));
		assertTheFailedPassChangedNothing(f, d1);

		doAnswer(inv -> parsedBySerial.get(f.a().serial())).when(rebomService).parseBom(eq(f.a().serial()), any());
		assertEquals(0, reconcile(f.r1()));
		assertEquals(key(f.org(), d2), row(f.a().uuid()).canonical());
		assertEquals(Set.of(key(f.org(), d2)), indexCanonicals(f.org(), f.r2()));
		assertEquals(Set.of(f.x(), f.z()), inventory(f.r1()));
		assertEquals(Set.of(f.x(), f.z()), inventory(f.r2()));
		assertTrue(marked(f.p()) || inventory(f.p()).contains(f.z()));
		assertEquals(0, reconcile(f.p()));
		assertTrue(inventory(f.p()).contains(f.z()));
		assertFalse(inventory(f.p()).contains(f.y()));
	}

	/** i24 (b): the P0 probe answers (1, d1): the fetch stops after P0. */
	@Test
	void i24bRebomBehindTheArtifactStopsAtTheFirstProbe() throws Exception {
		FailedFetch f = failedFetchSetup();
		String d1 = row(f.a().uuid()).digest();
		reupload(f.a(), digest("d2"), f.x(), f.z());
		metaBySerial.put(f.a().serial(), meta(f.a().serial(), 1, d1));
		clearInvocations(rebomService);

		assertEquals(1, drain(f.r1()));

		assertTheFailedPassChangedNothing(f, d1);
		verify(rebomService, times(1)).resolveBomMetas(eq(f.a().serial()), any());
		verify(rebomService, never()).parseBom(eq(f.a().serial()), any());
	}

	/** i24 (c): the probe answers (2, d2) before and (3, d3) after the fetch. */
	@Test
	void i24cRebomMovingDuringTheFetchIsNotProven() throws Exception {
		FailedFetch f = failedFetchSetup();
		String d1 = row(f.a().uuid()).digest();
		String d2 = digest("d2"), d3 = digest("d3");
		reupload(f.a(), d2, f.x(), f.z());
		doAnswer(inv -> {
			advanceRebom(f.a(), 3, d3, f.x(), purl("v"));
			return parsed(f.x(), f.z());
		}).when(rebomService).parseBom(eq(f.a().serial()), any());

		assertEquals(1, drain(f.r1()));

		assertTheFailedPassChangedNothing(f, d1);
	}
}
