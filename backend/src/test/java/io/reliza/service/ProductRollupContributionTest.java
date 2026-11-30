/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * TPF-209 design rows T-394 to T-397: a nested release without triage contributes the finding to the product, so
 * a suppressing triage in another nested release no longer takes the product row out of the counts; when every
 * nested release suppresses, the row stays, suppressed, with its sources; an analysis on the product itself is
 * applied last and wins.
 */
class ProductRollupContributionTest extends ProductRollupContributionTestBase {

	// ---- T-394 ----

	static Stream<Arguments> suppressingStatesInBothOrders() {
		List<Arguments> out = new ArrayList<>();
		for (AnalysisState s : List.of(AnalysisState.FALSE_POSITIVE, AnalysisState.NOT_AFFECTED, AnalysisState.RESOLVED)) {
			for (ParentOrder o : ParentOrder.values()) {
				out.add(Arguments.of(s, o));
			}
		}
		return out.stream();
	}

	@ParameterizedTest(name = "{0}, parents {1}")
	@MethodSource("suppressingStatesInBothOrders")
	void t394_anUntriagedNestedReleaseKeepsTheProductRowOpen(AnalysisState state, ParentOrder order) throws Exception {
		Two t = operatorPart1(order, state);

		assertOpen(t.p(), t.x());
		VulnerabilityDto row = rowOf(t.p(), t.x());
		assertAll(
				() -> assertEquals(noState(), sourceStates(row, t.a()), "P's source for A has no state"),
				() -> assertEquals(Set.of(state), sourceStates(row, t.b()), "P's source for B carries B's state"));
	}

	// ---- T-395 ----

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t395_whenEveryNestedReleaseSuppressesTheRowStaysSuppressedWithTheLatestDate(ParentOrder order) throws Exception {
		Two t = operatorPart2(order);

		assertState(t.p(), t.x(), AnalysisState.FALSE_POSITIVE);
		VulnerabilityDto row = rowOf(t.p(), t.x());
		ZonedDateTime ofA = sourceDate(row, t.a());
		ZonedDateTime ofB = sourceDate(row, t.b());
		assertAll(
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(row, t.a()), "A's source kept"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(row, t.b()), "B's source kept"),
				() -> assertFalse(ofA.isEqual(ofB), "the two sources carry different dates: " + ofA + " " + ofB),
				() -> assertTrue(ofA.isAfter(ofB), "A's analysis was written second"),
				() -> assertTrue(ofA.isEqual(row.analysisDate()), "the row carries the later date, A's: " + row.analysisDate()));

		long revisions = auditRevisions(t.p());
		assertFalse(nonRescan(t.p()), "the non-rescan compute agrees with the tick: no change");
		assertEquals(revisions, auditRevisions(t.p()), "no new metrics audit revision for P");
		assertTrue(ofA.isEqual(rowOf(t.p(), t.x()).analysisDate()), "the row keeps that date");
	}

	// ---- T-396 ----

	static Stream<Arguments> mixedStates() {
		return Stream.of(
				Arguments.of(null, AnalysisState.IN_TRIAGE, AnalysisState.IN_TRIAGE),
				Arguments.of(AnalysisState.FALSE_POSITIVE, AnalysisState.EXPLOITABLE, AnalysisState.EXPLOITABLE),
				Arguments.of(AnalysisState.RESOLVED, AnalysisState.NOT_AFFECTED, AnalysisState.RESOLVED));
	}

	@ParameterizedTest(name = "A {0}, B {1} -> {2}")
	@MethodSource("mixedStates")
	void t396_raisingStatesPropagateAndTheSuppressingOrderIsTodays(AnalysisState ofA, AnalysisState ofB,
			AnalysisState expected) throws Exception {
		Two t = two(ParentOrder.A_B);
		if (null != ofA) analyse(t.org(), AnalysisScope.RELEASE, t.a(), t.x(), ofA);
		analyse(t.org(), AnalysisScope.RELEASE, t.b(), t.x(), ofB);
		tick(t.p());

		assertState(t.p(), t.x(), expected);
	}

	// ---- T-397 ----

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t397_arm1_theProductsOwnSuppressionWinsOverAnOpenNestedRelease(ParentOrder order) throws Exception {
		Two t = operatorPart1(order, AnalysisState.FALSE_POSITIVE);
		assertOpen(t.p(), t.x());

		analyse(t.org(), AnalysisScope.RELEASE, t.p(), t.x(), AnalysisState.FALSE_POSITIVE);

		assertProductOwnState(t, AnalysisState.FALSE_POSITIVE, noState());
		rescan(t.p());
		assertProductOwnState(t, AnalysisState.FALSE_POSITIVE, noState());
	}

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t397_arm2_theProductsOwnComponentAnalysisRaisesOverSuppressingNestedReleases(ParentOrder order) throws Exception {
		Two t = operatorPart2(order);
		assertState(t.p(), t.x(), AnalysisState.FALSE_POSITIVE);

		analyse(t.org(), AnalysisScope.COMPONENT, componentOf(t.p()), t.x(), AnalysisState.EXPLOITABLE);

		assertProductOwnState(t, AnalysisState.EXPLOITABLE, Set.of(AnalysisState.FALSE_POSITIVE));
		rescan(t.p());
		assertProductOwnState(t, AnalysisState.EXPLOITABLE, Set.of(AnalysisState.FALSE_POSITIVE));
	}

	/** P's row takes its own analysis; the sources keep the nested releases' states. */
	private void assertProductOwnState(Two t, AnalysisState rowState, Set<AnalysisState> ofA) {
		assertState(t.p(), t.x(), rowState);
		VulnerabilityDto row = rowOf(t.p(), t.x());
		assertAll(
				() -> assertEquals(ofA, sourceStates(row, t.a()), "P's source for A unchanged"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), sourceStates(row, t.b()), "P's source for B unchanged"));
	}
}
