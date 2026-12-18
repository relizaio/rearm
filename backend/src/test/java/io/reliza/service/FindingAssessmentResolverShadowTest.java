/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.FindingAssessmentResolver.Candidates;
import io.reliza.service.FindingAssessmentResolver.Place;

/**
 * FDAW-227 T-22 (3.8 6b, pure): {@link FindingAssessmentResolver#withTarget},
 * {@link FindingAssessmentResolver#hidesUncontrolled} and {@link FindingAssessmentResolver#answeringRecordAfter}
 * over literal records. "Uncontrolled" is EXPLOITABLE with NOT_ACCEPTABLE on the mirror and the latest entry. The
 * target is {@code in_triage} unless named.
 */
class FindingAssessmentResolverShadowTest {

	private static final UUID O1 = UUID.fromString("00000000-0000-0000-0000-00000000000a");
	private static final UUID O2 = UUID.fromString("00000000-0000-0000-0000-00000000000b");
	private static final UUID P = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final UUID R2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
	private static final UUID B1 = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID C1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID BX = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
	private static final UUID CX = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
	private static final UUID X = UUID.fromString("10000000-0000-0000-0000-000000000001");
	private static final UUID Y = UUID.fromString("80000000-0000-0000-0000-000000000001");
	private static final UUID Z = UUID.fromString("90000000-0000-0000-0000-000000000001");
	private static final String P1 = "pkg:npm/vite@5.4.8";
	private static final String CVE_A = "CVE-2025-31125";
	private static final String KEY = ReleaseService.computeAnalysisKey(P1, CVE_A);
	private static final Place PLACE_P = new Place(O1, P, B1, C1);

	private static Place placeOf(UUID release) {
		return new Place(O1, release, BX, CX);
	}

	private static VulnAnalysisData rec(AnalysisScope scope, UUID scopeUuid, AnalysisState state,
			ResidualRiskAcceptability acceptability) {
		VulnAnalysisData r = VulnAnalysisData.createVulnAnalysisData(O1, P1, null, LocationType.PURL, CVE_A, null,
				FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, state, null, null, null);
		r.setResidualRiskAcceptability(acceptability);
		r.getAnalysisHistory().get(r.getAnalysisHistory().size() - 1).setResidualRiskAcceptability(acceptability);
		return r;
	}

	private static VulnAnalysisData uncontrolled(AnalysisScope scope, UUID scopeUuid) {
		return rec(scope, scopeUuid, AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
	}

	private static VulnAnalysisData target(AnalysisScope scope, UUID scopeUuid, AnalysisState state) {
		return VulnAnalysisData.createVulnAnalysisData(O1, P1, null, LocationType.PURL, CVE_A, null,
				FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, state, null, null, null);
	}

	/** FDAW-250 round 1 (T-2): an EXPLOITABLE target carrying {@code a} on its mirror, as the service's synthetic one. */
	private static VulnAnalysisData exploitable(AnalysisScope scope, UUID scopeUuid, ResidualRiskAcceptability a) {
		VulnAnalysisData t = target(scope, scopeUuid, AnalysisState.EXPLOITABLE);
		t.setResidualRiskAcceptability(a);
		return t;
	}

	private static VulnAnalysisData inTriage(AnalysisScope scope, UUID scopeUuid) {
		return target(scope, scopeUuid, AnalysisState.IN_TRIAGE);
	}

	private static FindingSourceDto source(UUID release, AnalysisState state) {
		return new FindingSourceDto(null, release, null, state, null, null);
	}

	private static VulnerabilityDto finding(Set<FindingSourceDto> sources) {
		return new VulnerabilityDto(P1, CVE_A, null, Set.of(), sources, Set.of(), null, null, null, null, null, null,
				null, null, null);
	}

	private static boolean hides(VulnerabilityDto f, Place self, Map<String, Candidates> selfCandidates,
			Map<UUID, Map<String, Candidates>> bySource, VulnAnalysisData target) {
		Map<UUID, Place> places = new HashMap<>();
		for (UUID s : bySource.keySet()) places.put(s, placeOf(s));
		return FindingAssessmentResolver.hidesUncontrolled(f, self, selfCandidates, places, bySource, target);
	}

	// ------------------------------------------------------------------ ORG-scope uncontrolled

	@Test
	void anOrgUncontrolledRecordIsHiddenByAReleaseBranchOrComponentImport() {
		Map<String, Candidates> self = Map.of(KEY, new Candidates(null, uncontrolled(AnalysisScope.ORG, O1)));
		VulnerabilityDto f = finding(Set.of());
		assertTrue(hides(f, PLACE_P, self, Map.of(), inTriage(AnalysisScope.RELEASE, P)));
		assertTrue(hides(f, PLACE_P, self, Map.of(), inTriage(AnalysisScope.BRANCH, B1)));
		assertTrue(hides(f, PLACE_P, self, Map.of(), inTriage(AnalysisScope.COMPONENT, C1)));
		for (AnalysisScope s : List.of(AnalysisScope.RELEASE, AnalysisScope.BRANCH, AnalysisScope.COMPONENT)) {
			UUID u = AnalysisScope.RELEASE == s ? P : AnalysisScope.BRANCH == s ? B1 : C1;
			// FDAW-250 round 1 (T-2): EXPLOITABLE with no conclusion hides it; with NOT_ACCEPTABLE it keeps the risk
			assertTrue(hides(f, PLACE_P, self, Map.of(), exploitable(s, u, null)), s.name());
			assertFalse(hides(f, PLACE_P, self, Map.of(), exploitable(s, u, ResidualRiskAcceptability.NOT_ACCEPTABLE)),
					s.name());
		}
		assertTrue(hides(f, PLACE_P, self, Map.of(), exploitable(AnalysisScope.RELEASE, P,
				ResidualRiskAcceptability.ACCEPTABLE)), "EXPLOITABLE with ACCEPTABLE");
		assertTrue(hides(f, PLACE_P, self, Map.of(), target(AnalysisScope.RELEASE, P, null)), "a null state");
	}

	@Test
	void aLineThatIsNotUncontrolledNowIsNotHidden() {
		VulnAnalysisData org = uncontrolled(AnalysisScope.ORG, O1);
		VulnerabilityDto f = finding(Set.of());
		Map<String, Candidates> triaged = Map.of(KEY, new Candidates(rec(AnalysisScope.RELEASE, P,
				AnalysisState.IN_TRIAGE, null), org));
		assertFalse(hides(f, PLACE_P, triaged, Map.of(), inTriage(AnalysisScope.COMPONENT, C1)));
		Map<String, Candidates> acceptable = Map.of(KEY, new Candidates(rec(AnalysisScope.RELEASE, P,
				AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.ACCEPTABLE), org));
		assertFalse(hides(f, PLACE_P, acceptable, Map.of(), inTriage(AnalysisScope.COMPONENT, C1)));
	}

	// ------------------------------------------------------------------ source-release uncontrolled

	@Test
	void aSourceReleasesUncontrolledRecordIsHiddenByAProductImport() {
		VulnerabilityDto f = finding(Set.of(source(X, AnalysisState.EXPLOITABLE)));
		Map<UUID, Map<String, Candidates>> bySource = Map.of(X, Map.of(KEY,
				new Candidates(uncontrolled(AnalysisScope.RELEASE, X), null)));
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, inTriage(AnalysisScope.RELEASE, P)));
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, inTriage(AnalysisScope.BRANCH, B1)));
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, inTriage(AnalysisScope.COMPONENT, C1)));
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, P, null)));
		assertFalse(hides(f, PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, P,
				ResidualRiskAcceptability.NOT_ACCEPTABLE)));
		Map<String, Candidates> ownAcceptable = Map.of(KEY, new Candidates(rec(AnalysisScope.RELEASE, P,
				AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.ACCEPTABLE), null));
		assertFalse(hides(f, PLACE_P, ownAcceptable, bySource, inTriage(AnalysisScope.COMPONENT, C1)));
	}

	@Test
	void sourceOrderDecidesWhichSourceAnswersFirst() {
		// X sorts before Y: a record written at X answers before Y's
		Set<FindingSourceDto> sources = new LinkedHashSet<>(List.of(source(Y, AnalysisState.EXPLOITABLE),
				source(X, AnalysisState.EXPLOITABLE)));
		VulnerabilityDto f = finding(sources);
		Map<UUID, Map<String, Candidates>> bySource = new HashMap<>();
		bySource.put(X, Map.of());
		bySource.put(Y, Map.of(KEY, new Candidates(uncontrolled(AnalysisScope.RELEASE, Y), null)));
		assertTrue(X.toString().compareTo(Y.toString()) < 0);
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, inTriage(AnalysisScope.RELEASE, X)));
		assertTrue(hides(f, PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, X, null)));
		assertFalse(hides(f, PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, X,
				ResidualRiskAcceptability.NOT_ACCEPTABLE)));
		// Z sorts after Y: Y keeps answering
		Set<FindingSourceDto> later = new LinkedHashSet<>(List.of(source(Y, AnalysisState.EXPLOITABLE),
				source(Z, AnalysisState.EXPLOITABLE)));
		Map<UUID, Map<String, Candidates>> bySourceZ = new HashMap<>();
		bySourceZ.put(Z, Map.of());
		bySourceZ.put(Y, Map.of(KEY, new Candidates(uncontrolled(AnalysisScope.RELEASE, Y), null)));
		assertTrue(Z.toString().compareTo(Y.toString()) > 0);
		assertFalse(hides(finding(later), PLACE_P, Map.of(), bySourceZ, inTriage(AnalysisScope.RELEASE, Z)));
		assertFalse(hides(finding(later), PLACE_P, Map.of(), bySourceZ, exploitable(AnalysisScope.RELEASE, Z, null)));
	}

	@Test
	void oneOfTwoLinesUncontrolledIsEnough() {
		Set<FindingSourceDto> sources = new LinkedHashSet<>(List.of(source(X, AnalysisState.EXPLOITABLE),
				source(Z, AnalysisState.IN_TRIAGE)));
		Map<UUID, Map<String, Candidates>> bySource = new HashMap<>();
		bySource.put(X, Map.of(KEY, new Candidates(uncontrolled(AnalysisScope.RELEASE, X), null)));
		bySource.put(Z, Map.of());
		assertEquals(2, FindingAssessmentResolver.resolveOne(finding(sources), P, Map.of(), bySource, null).size());
		assertTrue(hides(finding(sources), PLACE_P, Map.of(), bySource, inTriage(AnalysisScope.RELEASE, P)));
		assertTrue(hides(finding(sources), PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, P, null)));
		assertFalse(hides(finding(sources), PLACE_P, Map.of(), bySource, exploitable(AnalysisScope.RELEASE, P,
				ResidualRiskAcceptability.NOT_ACCEPTABLE)));
	}

	@Test
	void theSameSlotAsTheUncontrolledRecordHidesIt() {
		Map<String, Candidates> self = Map.of(KEY, new Candidates(uncontrolled(AnalysisScope.RELEASE, X), null));
		assertTrue(hides(finding(Set.of()), placeOf(X), self, Map.of(), inTriage(AnalysisScope.RELEASE, X)));
	}

	@Test
	void aTargetThatReachesNeitherTheReleaseNorASourceHidesNothing() {
		Map<String, Candidates> self = Map.of(KEY, new Candidates(null, uncontrolled(AnalysisScope.ORG, O1)));
		assertFalse(hides(finding(Set.of()), PLACE_P, self, Map.of(), inTriage(AnalysisScope.RELEASE, R2)));
	}

	// ------------------------------------------------------------------ withTarget

	@Test
	void withTargetWritesTheTargetAtItsSlotOnly() {
		VulnAnalysisData component = rec(AnalysisScope.COMPONENT, C1, AnalysisState.NOT_AFFECTED, null);
		VulnAnalysisData release = rec(AnalysisScope.RELEASE, P, AnalysisState.NOT_AFFECTED, null);
		VulnAnalysisData org = rec(AnalysisScope.ORG, O1, AnalysisState.NOT_AFFECTED, null);
		Map<String, Candidates> held = new HashMap<>(Map.of(KEY, new Candidates(component, org)));
		Map<String, Candidates> copy = new HashMap<>(held);
		// an ineligible narrow target: RELEASE of another release
		assertEquals(held, FindingAssessmentResolver.withTarget(held, KEY, inTriage(AnalysisScope.RELEASE, R2), PLACE_P));
		// a COMPONENT target under a held RELEASE record
		Map<String, Candidates> releaseHeld = Map.of(KEY, new Candidates(release, org));
		assertEquals(releaseHeld, FindingAssessmentResolver.withTarget(releaseHeld, KEY,
				inTriage(AnalysisScope.COMPONENT, C1), PLACE_P));
		// a RELEASE target over a held COMPONENT record
		VulnAnalysisData t = inTriage(AnalysisScope.RELEASE, P);
		Candidates c = FindingAssessmentResolver.withTarget(held, KEY, t, PLACE_P).get(KEY);
		assertSame(t, c.narrow());
		assertSame(org, c.org());
		// an ORG target of the place's org takes the ORG slot; of another org, nothing
		VulnAnalysisData o = inTriage(AnalysisScope.ORG, O1);
		Candidates co = FindingAssessmentResolver.withTarget(held, KEY, o, PLACE_P).get(KEY);
		assertSame(component, co.narrow());
		assertSame(o, co.org());
		assertEquals(held, FindingAssessmentResolver.withTarget(held, KEY, o, new Place(O2, P, B1, C1)));
		// the argument is not changed
		assertEquals(copy, held);
	}

	// ------------------------------------------------------------------ answeringRecordAfter

	@Test
	void answeringRecordAfterReadsWithTarget() {
		VulnerabilityDto f = finding(Set.of());
		VulnAnalysisData component = rec(AnalysisScope.COMPONENT, C1, AnalysisState.NOT_AFFECTED, null);
		VulnAnalysisData release = rec(AnalysisScope.RELEASE, P, AnalysisState.NOT_AFFECTED, null);
		VulnAnalysisData t = inTriage(AnalysisScope.RELEASE, P);
		assertSame(t, FindingAssessmentResolver.answeringRecordAfter(f, PLACE_P, List.of(),
				Map.of(KEY, new Candidates(component, null)), Map.of(), t));
		assertSame(release, FindingAssessmentResolver.answeringRecordAfter(f, PLACE_P, List.of(),
				Map.of(KEY, new Candidates(release, null)), Map.of(), inTriage(AnalysisScope.COMPONENT, C1)));
		VulnAnalysisData o = inTriage(AnalysisScope.ORG, O1);
		assertSame(o, FindingAssessmentResolver.answeringRecordAfter(f, PLACE_P, List.of(), Map.of(), Map.of(), o));
	}
}
