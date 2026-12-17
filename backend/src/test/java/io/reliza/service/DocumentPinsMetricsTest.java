/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FlowControl;
import io.reliza.model.ParentRelease;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData.DocumentRef;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.BomScanTally;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.ArtifactRepository;

/**
 * TPF-307: a release of a not-scanned kind that pins releases is computed from its pins like any
 * release: its own files are never read, a release above it waits for its first scan and then rolls it
 * up, a change below is pushed level by level, a pin gained or lost is followed, and a triage decision
 * reaches it.
 */
public class DocumentPinsMetricsTest extends TriageRequeueTestBase {

	@Autowired private DocumentKindFixtures fx;
	@Autowired private ArtifactRepository artifactRepository;

	private boolean hasRow(UUID release, String findingId) {
		List<VulnerabilityDto> rows = metricsOf(release).getVulnerabilityDetails();
		return null != rows && rows.stream().anyMatch(v -> findingId.equals(v.vulnId()) && PURL.equals(v.purl()));
	}

	private static boolean noFindings(ReleaseMetricsDto m) {
		return null == m.getVulnerabilityDetails() || m.getVulnerabilityDetails().isEmpty();
	}

	/** The scan of an unscanned BOM row landing: a first scan and no findings. */
	private void markScanned(UUID bom) {
		Artifact a = artifactRepository.findById(bom).orElseThrow();
		DependencyTrackIntegration dti = new DependencyTrackIntegration();
		dti.setVulnerabilityDetails(new LinkedList<>());
		dti.computeMetricsFromFacts();
		ZonedDateTime scanned = ZonedDateTime.now();
		dti.setFirstScanned(scanned);
		dti.setLastScanned(scanned);
		a.setMetrics(Utils.OM.convertValue(dti, LinkedHashMap.class));
		artifactRepository.save(a);
	}

	private UUID documentProductRelease(UUID org, UUID... pins) throws Exception {
		return fx.release(org, fx.documentProduct(org), ReleaseLifecycle.ASSEMBLED, pins);
	}

	private FlowControl flowControl(UUID release) {
		return releaseRepository.findById(release).orElseThrow().getFlowControl();
	}

	// T-2168
	@Test
	public void ownArtifactsAreSkippedAndPinsAreRolledUp() throws Exception {
		UUID org = org();
		String x = findingId();
		String z = findingId();
		UUID a = leaf(org, x);
		UUID unscannedBom = fx.bomArtifact(org);
		UUID withZ = artifact(org, List.of(vuln(PURL, z)));

		UUID d = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED, a);
		fx.attach(d, unscannedBom);
		fx.attach(d, withZ);
		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d));
		ReleaseMetricsDto m = metricsOf(d);
		assertNotNull(m.getFirstScanned(), "the unscanned BOM on it holds nothing");
		assertTrue(hasRow(d, x));
		assertFalse(hasRow(d, z), "its own artifact's finding is not counted");
		BomScanTally tally = m.getBomScan();
		assertNotNull(tally);
		assertEquals(0, tally.scannableBoms());
		assertEquals(0, tally.notScannableBoms());

		UUID g = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.ASSEMBLED, a);
		fx.attach(g, unscannedBom);
		fx.attach(g, withZ);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(g);
		assertNull(metricsOf(g).getFirstScanned(), "control: the same rows hold a scanned kind's release");
		assertTrue(hasRow(g, z), "control: and its own artifact's finding is counted");
		fx.map(org, unscannedBom);
		fx.map(org, withZ);
	}

	// T-2169
	@Test
	public void aReleaseAboveWaitsThenGetsItsDate() throws Exception {
		UUID org = org();
		UUID u = fx.release(org, fx.softwareComponent(org, ComponentType.COMPONENT), ReleaseLifecycle.ASSEMBLED);
		UUID bom = fx.bomArtifact(org);
		fx.attach(u, bom);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(u);
		assertNull(metricsOf(u).getFirstScanned());
		UUID d = documentProductRelease(org, u);
		UUID p = fx.release(org, fx.softwareComponent(org, ComponentType.PRODUCT), ReleaseLifecycle.ASSEMBLED);
		mergeReleaseRecord(p, "{\"parentReleases\": [{\"release\": \"" + d + "\", \"deliverables\": []}]}");

		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d));
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(p));
		assertNull(metricsOf(d).getFirstScanned());
		assertNull(metricsOf(p).getFirstScanned(), "the release above waits for the not-scanned release that pins");

		markScanned(bom);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(u);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(d);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
		ZonedDateTime uFirst = metricsOf(u).getFirstScanned();
		assertNotNull(uFirst);
		assertNotNull(metricsOf(d).getFirstScanned());
		ZonedDateTime pFirst = metricsOf(p).getFirstScanned();
		assertNotNull(pFirst);
		assertFalse(pFirst.isBefore(uFirst), "P's first scan is not before U's");
		fx.map(org, bom);
	}

	// T-2170
	@Test
	public void aChangeIsPushedLevelByLevel() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID d1 = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED, a);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(d1);
		settle(d1);
		UUID d2 = documentProductRelease(org, d1);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(d2);
		settle(d2);
		UUID p = product(org, d2);
		assertFalse(queued(d1) || queued(d2) || queued(p), "sanity: all settled");

		String w = findingId();
		ReleaseMetricsDto changed = releaseMetrics(List.of(vuln(PURL, x), vuln(PURL, w)), List.of());
		ZonedDateTime scanned = ZonedDateTime.now().minusMinutes(1);
		changed.setFirstScanned(scanned);
		changed.setLastScanned(scanned);
		sharedReleaseService.saveReleaseMetrics(sharedReleaseService.getRelease(a).orElseThrow(), changed);
		releaseService.computeReleaseMetrics(a, false);

		assertTrue(queued(d1));
		assertFalse(queued(d2));
		assertFalse(queued(p));
		assertTrue(tick(d1));
		assertTrue(queued(d2), "D2 is queued by D1's change");
		assertFalse(queued(p));
		assertTrue(tick(d2));
		assertTrue(queued(p), "P is queued by D2's change");
		assertTrue(tick(p));
		assertTrue(hasRow(p, w), "the new finding reached the top");
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(p), "an unchanged level writes nothing");
	}

	// T-2171
	@Test
	public void aPinGainedIsRolledUpAndALastPinLostIsReset() throws Exception {
		UUID org = org();
		String x = findingId();
		String y = findingId();
		UUID a = leaf(org, x);
		UUID b = leaf(org, y);
		UUID d = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.DRAFT);
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d));
		assertTrue(noFindings(metricsOf(d)));
		assertNull(metricsOf(d).getFirstScanned());

		// gain: a person's update that changes only the pins
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(d)
				.parentReleases(List.of(ParentRelease.minimalParentReleaseFactory(a, null))).build(), WU);
		assertTrue(queued(d));
		assertTrue(tick(d));
		assertTrue(hasRow(d, x));
		assertNull(metricsOf(d).getFirstScanned(), "a DRAFT release with pins has no first scan");
		ossReleaseService.updateReleaseLifecycle(d, ReleaseLifecycle.ASSEMBLED, WU);
		tick(d);
		assertNotNull(metricsOf(d).getFirstScanned());
		UUID p = product(org, d, b);
		assertTrue(hasRow(p, x));
		assertTrue(hasRow(p, y));

		// lose: back to DRAFT, then the last pin removed
		ossReleaseService.updateReleaseLifecycle(d, ReleaseLifecycle.DRAFT, WU);
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(d).parentReleases(List.of()).build(), WU);
		int revision = fx.metricsRevision(d);
		int audits = fx.auditRows(d);
		assertTrue(tick(d), "the reset is a metrics change");
		ReleaseMetricsDto reset = metricsOf(d);
		assertTrue(noFindings(reset));
		assertNull(reset.getFirstScanned());
		assertNotNull(reset.getLastScanned());
		assertEquals(revision + 1, fx.metricsRevision(d));
		assertEquals(audits + 1, fx.auditRows(d));
		assertTrue(queued(p), "and it is pushed to the release above");
		assertFalse(queued(d));
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d), "the reset is not repeated");
		assertEquals(revision + 1, fx.metricsRevision(d));
		tick(p);
		assertTrue(hasRow(p, y));
		assertFalse(hasRow(p, x), "the lost pin's finding leaves the release above");
		assertNotNull(metricsOf(p).getFirstScanned());
	}

	// T-2172
	@Test
	public void aReleaseCreatedWithPinsIsComputed() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		// (a) the shape auto-integration makes
		UUID created = documentProductRelease(org, a);
		assertTrue(queued(created));
		assertTrue(tick(created));
		assertTrue(hasRow(created, x));
		assertNotNull(metricsOf(created).getFirstScanned());
		// (b) documents over documents: scanned, no findings
		UUID pinless = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		UUID overDocs = documentProductRelease(org, pinless);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(overDocs);
		assertNotNull(metricsOf(overDocs).getFirstScanned());
		assertTrue(noFindings(metricsOf(overDocs)));
		// (c) by pins, not by kind: a release that carries a document and pins
		UUID software = fx.softwareComponent(org, ComponentType.COMPONENT);
		var branch = branchService.getBaseBranchOfComponent(software).orElseThrow();
		UUID round = ossReleaseService.createRelease(ReleaseDto.builder().component(software)
				.org(org).branch(branch.getUuid()).version("4.0.0-" + DocumentKindFixtures.suffix())
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.document(new DocumentRef(RearmSpecificationType.ARCHITECTURE, "design/tpf-307.md", "d-" + UUID.randomUUID(),
						"text/markdown", null, null, null, null, 1, null, null, null))
				.parentReleases(List.of(ParentRelease.minimalParentReleaseFactory(a, null))).build(), WU).getUuid();
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(round);
		assertTrue(hasRow(round, x));
	}

	// T-2173
	@Test
	public void noHoldForAReleaseWhoseArtifactsAreNeverRead() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID d = documentProductRelease(org, a);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(d);
		assertTrue(hasRow(d, x));
		UUID pinless = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		mergeReleaseRecord(d, "{\"parentReleases\": [{\"release\": \"" + pinless + "\", \"deliverables\": []}]}");

		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d));
		assertTrue(noFindings(metricsOf(d)));
		assertNotNull(metricsOf(d).getFirstScanned());
		FlowControl fc = flowControl(d);
		assertTrue(null == fc || null == fc.metricsComputeSkipUntil(), "not fenced");
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(d));
	}

	// T-2174
	@Test
	public void aTriageDecisionReachesAReleaseThatPins() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID d = documentProductRelease(org, a);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(d);
		settle(d);
		UUID p = product(org, d);
		analyse(org, AnalysisScope.RELEASE, d, x, AnalysisState.NOT_AFFECTED);
		assertEquals(AnalysisState.NOT_AFFECTED, rowOf(d, x).analysisState());
		assertTrue(queued(p), "the release above is told");

		UUID pinless = fx.release(org, fx.documentComponent(org), ReleaseLifecycle.ASSEMBLED);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(pinless);
		int revision = fx.metricsRevision(pinless);
		Map<String, Object> before = releaseRepository.findById(pinless).orElseThrow().getMetrics();
		analyse(org, AnalysisScope.RELEASE, pinless, x, AnalysisState.NOT_AFFECTED);
		assertEquals(revision, fx.metricsRevision(pinless));
		assertEquals(before, releaseRepository.findById(pinless).orElseThrow().getMetrics(), "control: nothing stored changes");
	}
}
