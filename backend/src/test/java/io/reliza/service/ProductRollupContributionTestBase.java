/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.Release;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseMetricsDto.WeaknessDto;

/**
 * TPF-209 fixtures on the TPF-208 rig ({@link TriageRequeueTestBase}): A and B are leaves of two different
 * components holding finding X (severity HIGH, untriaged), P is a PRODUCT release nesting both, rolled up and
 * settled. "Counted" is the HIGH count of a release's stored metrics, the only finding a fixture holds; "open"
 * is row state null unless a state is named; "the tick" is the rescan compute of a queued row.
 */
abstract class ProductRollupContributionTestBase extends TriageRequeueTestBase {

	/** The order in which P's parent list names A and B; the merge keeps the state of the first-merged row. */
	protected enum ParentOrder { A_B, B_A }

	protected record Two(UUID org, String x, UUID a, UUID b, UUID p) {}

	/** A and B holding X untriaged, P nesting them in {@code order}. */
	protected Two two(ParentOrder order) throws RelizaException {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID b = leaf(org, x);
		UUID p = ParentOrder.A_B == order ? product(org, a, b) : product(org, b, a);
		VulnerabilityDto row = rowOf(p, x);
		assertAll(
				() -> assertNull(row.analysisState(), "sanity: P rolled up X untriaged"),
				() -> assertEquals(noState(), sourceStates(row, a), "sanity: P's source for A"),
				() -> assertEquals(noState(), sourceStates(row, b), "sanity: P's source for B"),
				() -> assertEquals(1, counted(p), "sanity: X is counted on P"));
		return new Two(org, x, a, b, p);
	}

	/**
	 * T-394 as a reusable flow: {@code state} for X at RELEASE scope of B, then the tick on P. P is queued by
	 * TPF-208's push after the write.
	 */
	protected Two operatorPart1(ParentOrder order, AnalysisState state) throws RelizaException {
		Two t = two(order);
		analyse(t.org(), AnalysisScope.RELEASE, t.b(), t.x(), state);
		assertEquals(state, rowOf(t.b(), t.x()).analysisState(), "sanity: B's stored row takes the analysis");
		tick(t.p());
		return t;
	}

	/** T-395 as a reusable flow: after part 1 with FALSE_POSITIVE, FALSE_POSITIVE for X at RELEASE scope of A, then the tick on P. */
	protected Two operatorPart2(ParentOrder order) throws RelizaException {
		Two t = operatorPart1(order, AnalysisState.FALSE_POSITIVE);
		analyse(t.org(), AnalysisScope.RELEASE, t.a(), t.x(), AnalysisState.FALSE_POSITIVE);
		tick(t.p());
		return t;
	}

	protected static Set<AnalysisState> noState() {
		return Collections.singleton(null);
	}

	/** The HIGH count of the release's stored metrics. */
	protected int counted(UUID release) {
		return metricsOf(release).getHigh();
	}

	/** The row is open (untriaged) and counted, its sources for A and B as named. */
	protected void assertOpen(UUID release, String x) {
		VulnerabilityDto row = rowOf(release, x);
		assertAll(
				() -> assertNull(row.analysisState(), "the row is open: " + row.sources()),
				() -> assertNull(row.analysisDate(), "an untriaged row has no date"),
				() -> assertEquals(1, counted(release), "the row is counted"));
	}

	/** The row is in {@code state}; counted exactly when the state contributes. */
	protected void assertState(UUID release, String x, AnalysisState state) {
		VulnerabilityDto row = rowOf(release, x);
		int expected = null == state || !state.isSuppressing() ? 1 : 0;
		assertAll(
				() -> assertEquals(state, row.analysisState(), "the row state: " + row.sources()),
				() -> assertEquals(expected, counted(release), "counted only when the state contributes"));
	}

	/** The date the row's single source for {@code child} carries. */
	protected static ZonedDateTime sourceDate(VulnerabilityDto row, UUID child) {
		List<FindingSourceDto> l = row.sources().stream().filter(s -> child.equals(s.release())).toList();
		assertEquals(1, l.size(), "one source for " + child + ": " + row.sources());
		return l.get(0).analysisDate();
	}

	/** The non-rescan compute (the one that follows an analysis write); true when it saved. */
	protected boolean nonRescan(UUID release) {
		Release r = releaseRepository.findById(release).orElseThrow();
		return releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(r);
	}

	/** The rescan compute without the queued precondition of {@link #tick}; true when it saved. */
	protected boolean rescan(UUID release) {
		return releaseMetricsComputeService.computeReleaseMetricsOnRescan(release);
	}

	/** Metrics audit revisions of a release: one per save that changed its metrics. */
	protected long auditRevisions(UUID release) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.metrics_audit WHERE entity_type = 'RELEASE'"
				+ " AND entity_uuid = ?", Long.class, release);
	}

	/** The release's stored metrics with the row for X replaced by {@code row}, written as the application writes them. */
	protected void storeRow(UUID release, VulnerabilityDto row) {
		ReleaseMetricsDto m = metricsOf(release);
		m.setVulnerabilityDetails(new LinkedList<>(List.of(row)));
		m.computeMetricsFromFacts();
		sharedReleaseService.saveReleaseMetrics(sharedReleaseService.getRelease(release).orElseThrow(), m);
	}

	protected static VulnerabilityDto withStateAndSources(VulnerabilityDto v, AnalysisState state, ZonedDateTime date,
			Set<FindingSourceDto> sources) {
		return new VulnerabilityDto(v.purl(), v.vulnId(), v.severity(), v.aliases(), sources, v.severities(), state, date,
				v.attributedAt(), v.description(), v.cwes(), v.references(), v.published(), v.updated(),
				v.knownExploited());
	}

	protected UUID componentOf(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow().getComponent();
	}

	protected UUID branchOf(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow().getBranch();
	}

	// ---- TPF-222: violations and weaknesses ----

	/**
	 * A scanned leaf of its own component whose stored metrics hold {@code violations} and {@code weaknesses}
	 * (no vulnerability), untriaged and without sources, normalized by one non-rescan compute; settled.
	 */
	protected UUID leafHolding(UUID org, List<ViolationDto> violations, List<WeaknessDto> weaknesses)
			throws RelizaException {
		UUID r = release(org, component(org, ComponentType.COMPONENT), List.of(), List.of());
		ReleaseMetricsDto m = releaseMetrics(List.of(), weaknesses);
		m.setViolationDetails(new LinkedList<>(violations));
		ZonedDateTime scanned = ZonedDateTime.now().minusMinutes(5);
		m.setFirstScanned(scanned);
		m.setLastScanned(scanned);
		sharedReleaseService.saveReleaseMetrics(sharedReleaseService.getRelease(r).orElseThrow(), m);
		releaseService.computeReleaseMetrics(r, false);
		settle(r);
		return r;
	}

	/** A SECURITY violation at {@code purl}, untriaged and without sources. */
	protected static ViolationDto securityViolation(String purl) {
		return new ViolationDto(purl, ViolationType.SECURITY, null, "TPF-222 test violation", Set.of(), null, null,
				ZonedDateTime.now());
	}

	/** A MEDIUM weakness of {@code cweId} at {@code location}, keyed by {@code fingerprint}, untriaged and without sources. */
	protected static WeaknessDto weaknessAt(String cweId, String location, String fingerprint) {
		return new WeaknessDto(cweId, null, location, fingerprint, VulnerabilitySeverity.MEDIUM, Set.of(), null, null,
				ZonedDateTime.now());
	}

	/** An analysis of a violation: location the purl, finding id the violation type name. */
	protected VulnAnalysisData analyseViolation(UUID org, AnalysisScope scope, UUID scopeUuid, String purl,
			ViolationType type, AnalysisState state) throws RelizaException {
		return createAnalysis(org, scope, scopeUuid, purl, LocationType.PURL, type.name(), FindingType.VIOLATION, state);
	}

	/** An analysis of a weakness: location the code location, finding id the CWE id. */
	protected VulnAnalysisData analyseWeakness(UUID org, AnalysisScope scope, UUID scopeUuid, String cweId,
			String location, AnalysisState state) throws RelizaException {
		return createAnalysis(org, scope, scopeUuid, location, LocationType.CODE_POINT, cweId, FindingType.WEAKNESS,
				state);
	}

	private VulnAnalysisData createAnalysis(UUID org, AnalysisScope scope, UUID scopeUuid, String location,
			LocationType locationType, String findingId, FindingType findingType, AnalysisState state)
			throws RelizaException {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(org);
		d.setLocation(location);
		d.setLocationType(locationType);
		d.setFindingId(findingId);
		d.setFindingType(findingType);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setState(state);
		d.setDetails("TPF-222 test analysis");
		return vulnAnalysisService.createVulnAnalysis(d, WU);
	}

	/** The stored violation row of {@code release} at {@code purl}. */
	protected ViolationDto violationRowOf(UUID release, String purl) {
		return metricsOf(release).getViolationDetails().stream().filter(v -> purl.equals(v.purl())).findFirst()
				.orElseThrow(() -> new AssertionError(release + " holds no violation at " + purl));
	}

	/** The stored weakness row of {@code release} with {@code fingerprint}. */
	protected WeaknessDto weaknessRowOf(UUID release, String fingerprint) {
		return metricsOf(release).getWeaknessDetails().stream().filter(w -> fingerprint.equals(w.fingerprint()))
				.findFirst().orElseThrow(() -> new AssertionError(release + " holds no weakness " + fingerprint));
	}
}
