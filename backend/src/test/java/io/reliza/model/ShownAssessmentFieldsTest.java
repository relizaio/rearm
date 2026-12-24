/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * FDAW-400 4.1: which state shows which typed field, the same table as the UI's visibleAssessmentFields
 * (assessmentFields.spec.ts), and what each accessor gives for a shown and a hidden field.
 */
class ShownAssessmentFieldsTest {

	private static final List<RiskControl> CONTROLS = List.of(
			new RiskControl(RiskControlType.PLANNED_UPDATE, "Upgrade axios to 0.21.2"),
			new RiskControl(RiskControlType.DESIGN, "Input length is limited"));

	/** state, discovery method shown, risk level and controls shown (FDAW-400 3.1). */
	static Stream<Arguments> table() {
		return Stream.of(
				Arguments.of(null, false, false),
				Arguments.of(AnalysisState.IN_TRIAGE, false, false),
				Arguments.of(AnalysisState.EXPLOITABLE, true, true),
				Arguments.of(AnalysisState.NOT_AFFECTED, true, false),
				Arguments.of(AnalysisState.FALSE_POSITIVE, true, false),
				Arguments.of(AnalysisState.RESOLVED, true, true));
	}

	private static VulnAnalysisData.AnalysisHistory full(AnalysisState state) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(state, null, "x", null, null);
		e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		e.setRiskLevel(RiskLevel.MEDIUM);
		e.setControls(CONTROLS);
		return e;
	}

	@ParameterizedTest
	@MethodSource("table")
	void theParityTable(AnalysisState state, boolean discovery, boolean risk) {
		assertEquals(discovery, ShownAssessmentFields.discoveryMethodShown(state));
		assertEquals(risk, ShownAssessmentFields.riskShown(state));
	}

	@ParameterizedTest
	@MethodSource("table")
	void eachAccessorGivesTheValueWhenShownAndNothingWhenHidden(AnalysisState state, boolean discovery,
			boolean risk) {
		VulnAnalysisData.AnalysisHistory e = full(state);
		assertEquals(discovery ? DiscoveryMethod.SBOM_ANALYSIS : null, ShownAssessmentFields.discoveryMethodOf(state, e));
		assertEquals(risk ? RiskLevel.MEDIUM : null, ShownAssessmentFields.riskLevelOf(state, e));
		assertEquals(risk ? CONTROLS : List.of(), ShownAssessmentFields.controlsOf(state, e));
	}

	@ParameterizedTest
	@MethodSource("table")
	void aNullEntryGivesNothingForEveryState(AnalysisState state, boolean discovery, boolean risk) {
		assertNull(ShownAssessmentFields.discoveryMethodOf(state, null));
		assertNull(ShownAssessmentFields.riskLevelOf(state, null));
		assertEquals(List.of(), ShownAssessmentFields.controlsOf(state, null));
	}
}
