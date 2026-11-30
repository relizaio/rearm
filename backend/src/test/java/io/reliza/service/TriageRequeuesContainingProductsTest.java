/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Branch;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FindingType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * TPF-208: a triage change (an analysis created or changed, at any scope) that changes the stored
 * metrics of a nested release re-queues every product release that contains it, so the next tick
 * re-rolls the product from the child's current state. Before the change only a rescan of the child
 * pushed; the triage recompute saved the child and left the product settled on the child's old
 * state.
 */
class TriageRequeuesContainingProductsTest extends TriageRequeueTestBase {

	/** The product's source for {@code child} on its row for {@code id}, and the row's own state. */
	private void assertProductShows(UUID product, UUID child, String id, AnalysisState state) {
		VulnerabilityDto row = rowOf(product, id);
		assertAll(
				() -> assertEquals(Set.of(state), sourceStates(row, child), "the product's source for the child"),
				() -> assertEquals(state, row.analysisState(), "the product's row state"));
	}

	private static Set<AnalysisState> noState() {
		return Collections.singleton(null);
	}

	/** T-316, part of it, as a reusable flow: P nests B, B triaged FALSE_POSITIVE at release scope, P ticked. */
	private record Nested(UUID org, String x, UUID b, UUID p) {}

	private Nested releaseScopeFlow() throws RelizaException {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);
		assertEquals(noState(), sourceStates(rowOf(p, x), b), "sanity: P rolled B up with no state");

		analyse(org, AnalysisScope.RELEASE, b, x, AnalysisState.FALSE_POSITIVE);

		assertEquals(AnalysisState.FALSE_POSITIVE, rowOf(b, x).analysisState(), "B's stored row takes the analysis");
		assertTrue(queued(p), "P is re-queued by the triage change of B, with no rescan of B");
		tick(p);
		assertProductShows(p, b, x, AnalysisState.FALSE_POSITIVE);
		assertFalse(queued(p), "the tick settles P");
		return new Nested(org, x, b, p);
	}

	// ---- T-316 ----

	@Test
	void aReleaseScopeTriageOfANestedReleaseReachesTheProductOnTheNextTick() throws Exception {
		releaseScopeFlow();
	}

	// ---- T-317 ----

	private record ScopeFixture(UUID org, String x, UUID b1, UUID b2, UUID d, UUID p1, UUID p2, UUID p3,
			UUID component, UUID branch1) {}

	/** Component C with B1 on its base branch and B2 on a second branch; D of another component; one product each. */
	private ScopeFixture scopeFixture() throws RelizaException {
		UUID org = org();
		String x = findingId();
		ComponentAndBranch c = component(org, ComponentType.COMPONENT);
		Branch second = branchService.createBranch("tpf208-" + suffix(), c.component().getUuid(), BranchType.REGULAR, WU);
		UUID b1 = leaf(org, c, x);
		UUID b2 = leaf(org, new ComponentAndBranch(c.component(), second), x);
		UUID d = leaf(org, x);
		return new ScopeFixture(org, x, b1, b2, d, product(org, b1), product(org, b2), product(org, d),
				c.component().getUuid(), c.branch().getUuid());
	}

	private void assertUntouched(UUID release, Instant lastUpdatedBefore, String what) {
		assertAll(
				() -> assertEquals(lastUpdatedBefore, lastUpdated(release), what + " is not re-queued"),
				() -> assertFalse(queued(release), what + " stays settled"));
	}

	@Test
	void aComponentScopeTriagePushesForExactlyTheReleasesItChanged() throws Exception {
		ScopeFixture f = scopeFixture();
		String dBefore = jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, f.d());
		Instant p3Before = lastUpdated(f.p3());

		analyse(f.org(), AnalysisScope.COMPONENT, f.component(), f.x(), AnalysisState.NOT_AFFECTED);

		assertTrue(queued(f.p1()), "P1 is re-queued");
		assertTrue(queued(f.p2()), "P2 is re-queued");
		assertEquals(dBefore, jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, f.d()),
				"D, of another component, is not recomputed into anything new");
		assertUntouched(f.p3(), p3Before, "P3");
		tick(f.p1());
		tick(f.p2());
		assertProductShows(f.p1(), f.b1(), f.x(), AnalysisState.NOT_AFFECTED);
		assertProductShows(f.p2(), f.b2(), f.x(), AnalysisState.NOT_AFFECTED);
	}

	@Test
	void aBranchScopeTriagePushesForExactlyTheReleasesItChanged() throws Exception {
		ScopeFixture f = scopeFixture();
		String b2Before = jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, f.b2());
		String dBefore = jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?", String.class, f.d());
		Instant p2Before = lastUpdated(f.p2());
		Instant p3Before = lastUpdated(f.p3());

		analyse(f.org(), AnalysisScope.BRANCH, f.branch1(), f.x(), AnalysisState.NOT_AFFECTED);

		assertTrue(queued(f.p1()), "P1 is re-queued");
		assertAll(
				() -> assertEquals(b2Before, jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?",
						String.class, f.b2()), "B2, on another branch, is unchanged"),
				() -> assertEquals(dBefore, jdbc.queryForObject("SELECT metrics::text FROM rearm.releases WHERE uuid = ?",
						String.class, f.d()), "D is unchanged"),
				() -> assertUntouched(f.p2(), p2Before, "P2"),
				() -> assertUntouched(f.p3(), p3Before, "P3"));
		tick(f.p1());
		assertProductShows(f.p1(), f.b1(), f.x(), AnalysisState.NOT_AFFECTED);
	}

	// ---- T-318 ----

	/** There is no removal of an analysis in the code; a change of state, back to IN_TRIAGE included, stands for it. */
	@Test
	void aChangeOfAnExistingAnalysisReachesTheProductEachTime() throws Exception {
		Nested n = releaseScopeFlow();
		VulnAnalysisData analysis = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndScopeAndType(
				n.org(), PURL, n.x(), AnalysisScope.RELEASE, n.b(), FindingType.VULNERABILITY).orElseThrow();

		update(analysis, AnalysisState.EXPLOITABLE);
		assertTrue(queued(n.p()), "P is re-queued by the update to EXPLOITABLE");
		tick(n.p());
		assertProductShows(n.p(), n.b(), n.x(), AnalysisState.EXPLOITABLE);

		update(analysis, AnalysisState.IN_TRIAGE);
		assertTrue(queued(n.p()), "P is re-queued by the retreat to IN_TRIAGE");
		tick(n.p());
		assertProductShows(n.p(), n.b(), n.x(), AnalysisState.IN_TRIAGE);
	}

	// ---- T-319 ----

	@Test
	void anOrganizationScopeTriageReachesTheProductsSources() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);

		analyse(org, AnalysisScope.ORG, org, x, AnalysisState.FALSE_POSITIVE);

		VulnerabilityDto before = rowOf(p, x);
		assertEquals(AnalysisState.FALSE_POSITIVE, before.analysisState(), "P's row takes the organization's analysis at once");
		assertEquals(noState(), sourceStates(before, b), "but its source for B is stale until P is re-rolled");
		assertTrue(queued(p), "P is re-queued");
		tick(p);
		assertProductShows(p, b, x, AnalysisState.FALSE_POSITIVE);
	}

	@Test
	void anOrganizationScopeTriageKeepsTheProductQueuedWhenItsOwnRecomputeChangedNothing() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);
		analyse(org, AnalysisScope.RELEASE, p, x, AnalysisState.EXPLOITABLE);
		VulnAnalysisData orgWide = analyse(org, AnalysisScope.ORG, org, x, AnalysisState.FALSE_POSITIVE);
		// Setup only, so a direct rollup and not tick(p): createVulnAnalysis is one transaction in the
		// test build, so when the update recomputes P before B, P's settle and B's push share one now()
		// and P reads as settled (design section 4, one instant per transaction).
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
		settle(p);
		assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(rowOf(p, x), b), "sanity: B's state on P's source");

		// Not transactional: each recompute of the organization-scope update commits on its own, as in
		// production. P's own analysis outranks the organization's, so P's recompute changes nothing.
		update(orgWide, AnalysisState.RESOLVED);

		assertTrue(queued(p), "P stays queued whichever of B and P the update recomputed first");
		tick(p);
		VulnerabilityDto row = rowOf(p, x);
		assertEquals(AnalysisState.EXPLOITABLE, row.analysisState(), "P keeps its own state");
		assertEquals(Set.of(AnalysisState.RESOLVED), sourceStates(row, b), "P's source for B has the organization's new state");
	}

	// ---- T-321 ----

	@Test
	void aTriageOfAFindingTheReleaseDoesNotHoldPushesNothing() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);
		var findingsBefore = metricsOf(b).getVulnerabilityDetails();
		Instant pBefore = lastUpdated(p);

		analyse(org, AnalysisScope.RELEASE, b, findingId(), AnalysisState.FALSE_POSITIVE);

		assertEquals(findingsBefore, metricsOf(b).getVulnerabilityDetails(), "B's stored findings are unchanged");
		assertUntouched(p, pBefore, "P");
	}

	@Test
	void anUnchangedRecomputeAfterATriagePushesNothing() throws Exception {
		Nested n = releaseScopeFlow();
		var findingsBefore = metricsOf(n.b()).getVulnerabilityDetails();
		Instant pBefore = lastUpdated(n.p());

		releaseService.computeReleaseMetrics(n.b(), false);

		assertEquals(findingsBefore, metricsOf(n.b()).getVulnerabilityDetails(), "B's stored findings are unchanged");
		assertUntouched(n.p(), pBefore, "P");
	}

	// ---- T-323 ----

	@Test
	void anAlreadyQueuedProductIsNotRewritten() throws Exception {
		UUID org = org();
		String x = findingId();
		String y = findingId();
		UUID b1 = leaf(org, x);
		UUID b2 = leaf(org, y);
		UUID p = product(org, b1, b2);
		Instant settled = lastUpdated(p);

		analyse(org, AnalysisScope.RELEASE, b1, x, AnalysisState.FALSE_POSITIVE);
		Instant afterFirst = lastUpdated(p);
		assertTrue(afterFirst.isAfter(settled), "the first triage re-queues P");

		analyse(org, AnalysisScope.RELEASE, b2, y, AnalysisState.FALSE_POSITIVE);
		assertEquals(AnalysisState.FALSE_POSITIVE, rowOf(b2, y).analysisState(), "sanity: B2 changed");
		assertEquals(afterFirst, lastUpdated(p), "the second triage leaves the queued P exactly as it was");
		assertTrue(queued(p), "and P is still queued");
	}

	// ---- T-324 ----

	@Test
	void aProductNestedInAProductFollowsOneLevelPerTick() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);
		UUID q = product(org, p);
		Instant qBefore = lastUpdated(q);

		analyse(org, AnalysisScope.RELEASE, b, x, AnalysisState.FALSE_POSITIVE);

		assertTrue(queued(p), "P, which nests B, is re-queued");
		assertUntouched(q, qBefore, "Q, one level further up,");
		assertTrue(tick(p), "P's rollup changes on its tick");
		assertTrue(queued(q), "and P's tick re-queues Q");
		tick(q);
		VulnerabilityDto row = rowOf(q, x);
		assertAll(
				() -> assertEquals(AnalysisState.FALSE_POSITIVE, row.analysisState(), "Q's row carries B's state"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(row, p), "Q's source for P"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(row, b), "Q's source for B"));
	}

	@Test
	void aTriageWrittenOnANestedProductQueuesTheProductAboveIt() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID b = leaf(org, x);
		UUID p = product(org, b);
		UUID q = product(org, p);

		analyse(org, AnalysisScope.RELEASE, p, x, AnalysisState.FALSE_POSITIVE);

		assertEquals(AnalysisState.FALSE_POSITIVE, rowOf(p, x).analysisState(), "sanity: P's row takes its own analysis");
		assertTrue(queued(q), "Q, which nests P, is re-queued");
		assertNull(rowOf(b, x).analysisState(), "B itself is untouched");
	}
}
