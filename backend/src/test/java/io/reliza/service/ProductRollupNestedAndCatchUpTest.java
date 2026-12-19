/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DependencyTrackIntegration;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * TPF-209 design rows T-398 (nested products: only direct children vote, an inner product's own suppression is
 * respected), T-399 (a product row stored under the old rule heals at its next compute of either kind, and the
 * compute is idempotent) and T-400 (a leaf without stamped voters takes today's path through both computes).
 */
class ProductRollupNestedAndCatchUpTest extends ProductRollupContributionTestBase {

	// ---- T-398 ----

	@Test
	void t398_onlyDirectChildrenVoteAndAnInnerProductsSuppressionHolds() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID a = leaf(org, x);
		UUID b = leaf(org, x);
		UUID p = product(org, a, b);
		UUID q = product(org, p);
		analyse(org, AnalysisScope.RELEASE, b, x, AnalysisState.FALSE_POSITIVE);
		tick(p);
		assertOpen(p, x);
		tick(q);

		// Step 1: the open occurrence below P reaches Q through P's row.
		assertOpen(q, x);
		assertEquals(noState(), sourceStates(rowOf(q, x), p), "step 1: Q's source for P is open");

		// Step 2: P's owner suppresses X on P; Q follows P although its source for A has no state.
		analyse(org, AnalysisScope.RELEASE, p, x, AnalysisState.FALSE_POSITIVE);
		assertState(p, x, AnalysisState.FALSE_POSITIVE);
		tick(q);
		VulnerabilityDto qRow = rowOf(q, x);
		assertState(q, x, AnalysisState.FALSE_POSITIVE);
		assertAll(
				() -> assertEquals(noState(), sourceStates(qRow, a), "step 2: Q's source for A has no state"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(qRow, p), "step 2: Q's source for P"));

		// Step 3: a second product nests P and a leaf C with X untriaged.
		UUID c = leaf(org, x);
		UUID q2 = product(org, p, c);
		VulnerabilityDto q2Row = rowOf(q2, x);
		assertOpen(q2, x);
		assertAll(
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(q2Row, p), "step 3: Q2's source for P"),
				() -> assertEquals(noState(), sourceStates(q2Row, c), "step 3: Q2's source for C has no state"));
	}

	// ---- T-399 ----

	/** The kind of compute a catch-up arm runs. */
	private enum Compute { NON_RESCAN, TICK }

	@ParameterizedTest(name = "{0}")
	@EnumSource(Compute.class)
	void t399_aRowInTheOldShapeHealsAtTheNextComputeAndTheComputeIsIdempotent(Compute compute) throws Exception {
		Two t = two(ParentOrder.A_B);
		analyse(t.org(), AnalysisScope.RELEASE, t.b(), t.x(), AnalysisState.FALSE_POSITIVE);
		ZonedDateTime ofB = rowOf(t.b(), t.x()).analysisDate();
		Set<FindingSourceDto> sources = new LinkedHashSet<>(List.of(
				new FindingSourceDto(null, t.a(), null, null, null, null),
				new FindingSourceDto(null, t.b(), null, AnalysisState.FALSE_POSITIVE, ofB, null)));
		storeRow(t.p(), withStateAndSources(rowOf(t.p(), t.x()), AnalysisState.FALSE_POSITIVE, ofB, sources));
		assertState(t.p(), t.x(), AnalysisState.FALSE_POSITIVE);
		long revisions = auditRevisions(t.p());

		boolean changed = Compute.NON_RESCAN == compute ? nonRescan(t.p()) : tick(t.p());

		assertTrue(changed, "the compute reports a change");
		assertEquals(revisions + 1, auditRevisions(t.p()), "one more metrics audit revision for P");
		assertOpen(t.p(), t.x());
		boolean again = Compute.NON_RESCAN == compute ? nonRescan(t.p()) : rescan(t.p());
		assertFalse(again, "a second run of the same compute reports no change");
		assertEquals(revisions + 1, auditRevisions(t.p()), "and writes no revision");
	}

	// ---- T-400 ----

	@Test
	void t400_aLeafWithArtifactSourcesOnlyTakesTodaysPath() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID artifact = scannedArtifact(org, x);
		UUID leaf = release(org, component(org, ComponentType.COMPONENT), List.of(), List.of());
		mergeReleaseRecord(leaf, "{\"artifacts\": [\"" + artifact + "\"]}");

		assertTrue(rescan(leaf), "sanity: the rescan compute takes the artifact's finding");
		nonRescan(leaf);
		assertLeaf(leaf, x, artifact, null);

		VulnAnalysisData analysis = analyse(org, AnalysisScope.RELEASE, leaf, x, AnalysisState.FALSE_POSITIVE);
		assertLeaf(leaf, x, artifact, AnalysisState.FALSE_POSITIVE);
		rescan(leaf);
		assertLeaf(leaf, x, artifact, AnalysisState.FALSE_POSITIVE);

		update(analysis, AnalysisState.IN_TRIAGE);
		assertLeaf(leaf, x, artifact, AnalysisState.IN_TRIAGE);
		rescan(leaf);
		assertLeaf(leaf, x, artifact, AnalysisState.IN_TRIAGE);
	}

	private void assertLeaf(UUID leaf, String x, UUID artifact, AnalysisState state) {
		assertState(leaf, x, state);
		Set<FindingSourceDto> sources = rowOf(leaf, x).sources();
		assertEquals(1, sources.size(), sources.toString());
		FindingSourceDto s = sources.iterator().next();
		assertAll(
				() -> assertEquals(artifact, s.artifact(), "the artifact source"),
				() -> assertNull(s.release(), "keeps release null"),
				() -> assertNull(s.analysisState(), "no state is written to it"));
	}

	/** A BOM artifact scanned now, holding X at {@link #PURL} with one source naming the artifact and no release. */
	private UUID scannedArtifact(UUID org, String x) throws RelizaException {
		UUID uuid = UUID.randomUUID();
		Artifact a = artifactService.createArtifact(ArtifactDto.builder().uuid(uuid).org(org)
				.type(ArtifactType.BOM).displayIdentifier("tpf209-" + suffix()).build(), WU);
		VulnerabilityDto v = new VulnerabilityDto(PURL, x, VulnerabilitySeverity.HIGH, Set.of(),
				new LinkedHashSet<>(List.of(new FindingSourceDto(uuid, null, null))), Set.of(), null, null,
				ZonedDateTime.now(), null, Set.of(), Set.of(), null, null, false);
		DependencyTrackIntegration m = new DependencyTrackIntegration();
		m.setVulnerabilityDetails(new LinkedList<>(List.of(v)));
		ZonedDateTime scanned = ZonedDateTime.now().minusMinutes(5);
		m.setFirstScanned(scanned);
		m.setLastScanned(scanned);
		m.computeMetricsFromFacts();
		sharedArtifactService.saveArtifactMetrics(a, m);
		return uuid;
	}
}
