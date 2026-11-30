/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.MetricsVulnerabilityTestBase;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.ws.App;
import io.reliza.ws.SchedulingConfig;

/**
 * TPF-208 fixtures: releases holding a finding in their stored metrics, product releases that nest
 * them (rolled up once and settled), analyses written through {@link VulnAnalysisService} (the test
 * build runs the {@code @Async} update inline, so the whole path from the write to the push runs),
 * and readers for the BY_UPDATE queue state.
 *
 * <p>Nothing here is transactional: every step commits, because inside one transaction now() does
 * not move and the dirty predicate cannot be observed. "Settled" is {@code touchLastScanned}
 * committed and the row out of the BY_UPDATE pool; "queued" is the row in it; "the tick" is the
 * rescan compute of a queued row. Scheduling is off so no tick computes a fixture behind a test's
 * back.
 */
@SpringBootTest(classes = {App.class})
@TestPropertySource(properties = SchedulingConfig.SCHEDULING_ENABLED_PROPERTY + "=false")
abstract class TriageRequeueTestBase extends MetricsVulnerabilityTestBase {

	protected static final String PURL = "pkg:npm/tpf208-triage@1.0.0";

	private static final SecureRandom RANDOM = new SecureRandom();

	@Autowired protected ReleaseRepository releaseRepository;
	@Autowired protected ReleaseMetricsComputeService releaseMetricsComputeService;
	@Autowired protected ReleaseService releaseService;
	@Autowired protected VulnAnalysisService vulnAnalysisService;

	/** A finding id no other test row holds. */
	protected static String findingId() {
		return "CVE-2099-" + (100000 + RANDOM.nextInt(900000));
	}

	protected UUID org() {
		return testInitializer.obtainOrganization().getUuid();
	}

	/**
	 * A scanned release of {@code cb} whose stored metrics hold one finding per id at {@link #PURL}
	 * with no state, firstScanned set. One non-rescan compute normalizes the stored shape (counts,
	 * alias organization) before anything nests it, so a later compute changes only what an
	 * analysis changes. Settled on return.
	 */
	protected UUID leaf(UUID org, ComponentAndBranch cb, String... findingIds) throws RelizaException {
		Release r = ossReleaseService.createRelease(ReleaseDto.builder()
				.component(cb.component().getUuid()).branch(cb.branch().getUuid()).org(org)
				.version("1.0." + RANDOM.nextInt(1_000_000) + "-" + suffix())
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED).build(), WU);
		List<VulnerabilityDto> vulns = new LinkedList<>();
		for (String id : findingIds) {
			vulns.add(vuln(PURL, id));
		}
		ReleaseMetricsDto m = releaseMetrics(vulns, List.of());
		ZonedDateTime scanned = ZonedDateTime.now().minusMinutes(5);
		m.setFirstScanned(scanned);
		m.setLastScanned(scanned);
		sharedReleaseService.saveReleaseMetrics(sharedReleaseService.getRelease(r.getUuid()).orElseThrow(), m);
		releaseService.computeReleaseMetrics(r.getUuid(), false);
		settle(r.getUuid());
		return r.getUuid();
	}

	protected UUID leaf(UUID org, String... findingIds) throws RelizaException {
		return leaf(org, component(org, ComponentType.COMPONENT), findingIds);
	}

	/**
	 * A product release whose parentReleases name {@code children}, rolled up once by the rescan
	 * compute and settled: its stored rows carry a source for each child, stamped with the child's
	 * row state at that moment.
	 */
	protected UUID product(UUID org, UUID... children) throws RelizaException {
		UUID p = release(org, component(org, ComponentType.PRODUCT), List.of(), List.of());
		String parents = List.of(children).stream()
				.map(c -> "{\"release\": \"" + c + "\", \"deliverables\": []}")
				.collect(Collectors.joining(", ", "[", "]"));
		mergeReleaseRecord(p, "{\"parentReleases\": " + parents + "}");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
		assertNotNull(metricsOf(p).getFirstScanned(), "sanity: the product rolled up its scanned children");
		settle(p);
		return p;
	}

	/** Out of the BY_UPDATE pool, as a completed compute leaves a row. */
	protected void settle(UUID release) {
		releaseRepository.touchLastScanned(release);
		assertFalse(queued(release), "sanity: " + release + " is settled");
	}

	protected boolean queued(UUID release) {
		return releaseRepository.isEligibleForMetricsComputeByUpdate(release);
	}

	/** The scheduler's compute of a queued row. */
	protected boolean tick(UUID release) {
		assertTrue(queued(release), "sanity: the tick only computes a queued row");
		return releaseMetricsComputeService.computeReleaseMetricsOnRescan(release);
	}

	protected Instant lastUpdated(UUID release) {
		return jdbc.queryForObject("SELECT last_updated_date FROM rearm.releases WHERE uuid = ?",
				Timestamp.class, release).toInstant();
	}

	/** metrics.lastScanned exactly as stored (epoch seconds as text), null when absent. */
	protected String lastScannedRaw(UUID release) {
		return jdbc.queryForObject("SELECT metrics->>'lastScanned' FROM rearm.releases WHERE uuid = ?",
				String.class, release);
	}

	protected ReleaseMetricsDto metricsOf(UUID release) {
		return Utils.OM.convertValue(releaseRepository.findById(release).orElseThrow().getMetrics(),
				ReleaseMetricsDto.class);
	}

	/** The stored row of {@code release} for {@code findingId} at {@link #PURL}. */
	protected VulnerabilityDto rowOf(UUID release, String findingId) {
		return metricsOf(release).getVulnerabilityDetails().stream()
				.filter(v -> findingId.equals(v.vulnId()) && PURL.equals(v.purl()))
				.findFirst().orElseThrow(() -> new AssertionError(release + " holds no row for " + findingId));
	}

	/** The states the row's sources carry for {@code child} (a set: one source per child here). */
	protected static Set<AnalysisState> sourceStates(VulnerabilityDto row, UUID child) {
		Set<FindingSourceDto> sources = row.sources() == null ? Set.of() : row.sources();
		List<FindingSourceDto> forChild = sources.stream().filter(s -> child.equals(s.release())).toList();
		assertFalse(forChild.isEmpty(), "the row has a source for " + child + ": " + sources);
		Set<AnalysisState> states = new HashSet<>();
		forChild.forEach(s -> states.add(s.analysisState()));
		return states;
	}

	protected VulnAnalysisData analyse(UUID org, AnalysisScope scope, UUID scopeUuid, String findingId,
			AnalysisState state) throws RelizaException {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(org);
		d.setLocation(PURL);
		d.setLocationType(LocationType.PURL);
		d.setFindingId(findingId);
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setState(state);
		d.setDetails("TPF-208 test analysis");
		return vulnAnalysisService.createVulnAnalysis(d, WU);
	}

	protected void update(VulnAnalysisData analysis, AnalysisState state) throws RelizaException {
		vulnAnalysisService.updateAnalysisState(analysis.getUuid(), state, null, "TPF-208 test update",
				null, null, WU);
	}
}
