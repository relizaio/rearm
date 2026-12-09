/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * TPF-272 fixture F on the TPF-208 rig ({@link TriageRequeueTestBase}): a component release C1 whose
 * BOM artifact A1 carries finding F1 (scanned), computed and settled; products P1 and P2, each with
 * parentReleases [C1], rolled up (both carry F1) and settled. "A change of C1" is a new scan of A1
 * with F1 and a new finding F2, written through saveArtifactMetrics; the compute of C1 that follows
 * is what pushes P1 and P2. Nothing here is transactional: every step commits.
 */
abstract class ProductPushTestBase extends TriageRequeueTestBase {

	/** Bound on every latch, future and poll: a regression fails instead of hanging. */
	protected static final long BOUND_SECONDS = 30;

	@Autowired protected PlatformTransactionManager transactionManager;

	protected record Fixture(UUID org, UUID a1, String f1, String f2, UUID c1, UUID p1, UUID p2) {}

	protected Fixture fixtureF() throws RelizaException {
		UUID org = org();
		String f1 = findingId();
		String f2 = findingId();
		UUID a1 = UUID.randomUUID();
		artifactService.createArtifact(ArtifactDto.builder().uuid(a1).org(org)
				.type(ArtifactType.BOM).displayIdentifier("tpf272-" + suffix()).build(), WU);
		scan(a1, f1);
		UUID c1 = release(org, component(org, ComponentType.COMPONENT), List.of(), List.of());
		mergeReleaseRecord(c1, "{\"artifacts\": [\"" + a1 + "\"]}");
		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(c1),
				"sanity: C1 takes A1's finding");
		assertNotNull(metricsOf(c1).getFirstScanned(), "sanity: C1 is scanned");
		settle(c1);
		UUID p1 = product(org, c1);
		UUID p2 = product(org, c1);
		assertTrue(hasFinding(p1, f1) && hasFinding(p2, f1), "sanity: both products carry F1");
		assertFalse(hasFinding(p1, f2) || hasFinding(p2, f2), "sanity: no product carries F2 yet");
		return new Fixture(org, a1, f1, f2, c1, p1, p2);
	}

	/** A new scan of A1 with F1 and F2: the next compute of C1 changes its metrics. */
	protected void changeA1(Fixture f) {
		scan(f.a1(), f.f1(), f.f2());
	}

	/** Writes a scan of the BOM {@code artifact} holding {@code findingIds} at {@link #PURL}, as the scan pipeline does. */
	private void scan(UUID artifact, String... findingIds) {
		LinkedList<VulnerabilityDto> vulns = new LinkedList<>();
		for (String id : findingIds) {
			vulns.add(new VulnerabilityDto(PURL, id, VulnerabilitySeverity.HIGH, Set.of(),
					new LinkedHashSet<>(List.of(new FindingSourceDto(artifact, null, null))), Set.of(), null, null,
					ZonedDateTime.now(), null, Set.of(), Set.of(), null, null, false));
		}
		DependencyTrackIntegration m = new DependencyTrackIntegration();
		m.setVulnerabilityDetails(vulns);
		ZonedDateTime scanned = ZonedDateTime.now().minusMinutes(5);
		m.setFirstScanned(scanned);
		m.setLastScanned(scanned);
		m.computeMetricsFromFacts();
		Artifact a = sharedArtifactService.getArtifact(artifact).orElseThrow();
		sharedArtifactService.saveArtifactMetrics(a, m);
	}

	protected boolean hasFinding(UUID release, String findingId) {
		List<VulnerabilityDto> rows = metricsOf(release).getVulnerabilityDetails();
		return rows != null && rows.stream().anyMatch(v -> findingId.equals(v.vulnId()));
	}

	/**
	 * Throws unless {@code release}'s row is free right now: a NOWAIT lock in a transaction of its own
	 * (SQLState 55P03 when another transaction holds the row), rolled back at once.
	 */
	protected void assertNotLocked(UUID release) {
		TransactionTemplate probe = new TransactionTemplate(transactionManager);
		probe.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		probe.executeWithoutResult(status -> {
			jdbc.queryForList("SELECT uuid FROM rearm.releases WHERE uuid = ? FOR NO KEY UPDATE NOWAIT", release);
			status.setRollbackOnly();
		});
	}

	protected String flowControlText(UUID release) {
		return jdbc.queryForObject("SELECT flow_control::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	protected String metricsText(UUID release) {
		return jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	/** Polls {@code condition} every 50 ms for up to {@link #BOUND_SECONDS}. */
	protected static boolean eventually(BooleanSupplier condition) throws InterruptedException {
		long deadline = System.nanoTime() + BOUND_SECONDS * 1_000_000_000L;
		while (System.nanoTime() < deadline) {
			if (condition.getAsBoolean()) return true;
			Thread.sleep(50);
		}
		return condition.getAsBoolean();
	}
}
