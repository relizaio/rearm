/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * FDAW-220 T-4: {@link AssessmentCompleteness#gapsOf(ResolvedFinding, boolean)} adds
 * {@link AssessmentGap#CONCLUSION_NOT_RECONFIRMED} for an exploitable line whose conclusion was recorded before the
 * finding last became exploitable; the three-argument overload, which the dialogs mirror, never has it.
 */
class AssessmentCompletenessReconfirmTest {

	private static final String P1 = "pkg:npm/vite@5.4.8";
	private static final String CVE_A = "CVE-2025-31125";
	private static final ZonedDateTime T0 = ZonedDateTime.of(2026, 11, 10, 9, 0, 0, 0, ZoneOffset.UTC);
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL,
			UUID.fromString("00000000-0000-0000-0000-0000000000d1"), null);

	/** A complete exploitable entry on day {@code day}. */
	private static VulnAnalysisData.AnalysisHistory exploitable(int day) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(AnalysisState.EXPLOITABLE, null,
				"Reachable only from the service port.", null, List.of(AnalysisResponse.UPDATE), null, null, BY_DANA);
		e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		e.setRiskLevel(RiskLevel.MEDIUM);
		e.setControls(List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation")));
		e.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		e.setResidualRiskRationale("Reachable only on the service port, which the device closes.");
		// FDAW-223: an Acceptable conclusion needs an update plan (UPDATE_PLAN)
		e.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		e.setCreatedDate(T0.plusDays(day));
		return e;
	}

	/** EXPLOITABLE -> NOT_AFFECTED -> EXPLOITABLE, the conclusion of the first entry carried (legacy, derived). */
	private static List<VulnAnalysisData.AnalysisHistory> roundTrip() {
		VulnAnalysisData.AnalysisHistory na = exploitable(1);
		na.setState(AnalysisState.NOT_AFFECTED);
		na.setJustification(AnalysisJustification.CODE_NOT_PRESENT);
		return List.of(exploitable(0), na, exploitable(2));
	}

	private static ResolvedFinding line(String purl, List<VulnAnalysisData.AnalysisHistory> history,
			AnalysisState effective) {
		VulnerabilityDto finding = new VulnerabilityDto(purl, CVE_A, null, Set.of(), Set.of(), Set.of(), effective,
				null, null, null, null, null, null, null, false);
		VulnAnalysisData record = VulnAnalysisData.createVulnAnalysisData(UUID.randomUUID(), P1, null,
				LocationType.PURL, CVE_A, List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, UUID.randomUUID(),
				null, null, null, AnalysisState.EXPLOITABLE, null, null, null, null, null, BY_DANA);
		record.setAnalysisHistory(new ArrayList<>(history));
		return new ResolvedFinding(finding, effective, List.of(), record, history.get(history.size() - 1), effective);
	}

	@Test
	void aCarriedConclusionIsTheOnlyGapOfAnOtherwiseCompleteLine() {
		List<VulnAnalysisData.AnalysisHistory> h = roundTrip();
		assertEquals(List.of(AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(line(P1, h, AnalysisState.EXPLOITABLE), false));
		// with other gaps it comes last, in enum order
		h.get(2).setRiskLevel(null);
		assertEquals(List.of(AssessmentGap.RISK_LEVEL, AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(line(P1, h, AnalysisState.EXPLOITABLE), true));
	}

	/**
	 * FDAW-223 T-2 (k): the four-argument overload goes through the same rows, so a carried Acceptable conclusion
	 * resting on a planned update alone lists CONTROLS_NOT_IN_PLACE together with CONCLUSION_NOT_RECONFIRMED.
	 */
	@Test
	void aCarriedAcceptableConclusionOnAPlannedUpdateAloneHasBothGaps() {
		List<VulnAnalysisData.AnalysisHistory> h = roundTrip();
		for (VulnAnalysisData.AnalysisHistory e : h) {
			e.setControls(List.of(new RiskControl(RiskControlType.PLANNED_UPDATE, "Upgrade in the next release")));
		}
		assertEquals(List.of(AssessmentGap.CONTROLS_NOT_IN_PLACE, AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, h, h.get(2), false));
		assertEquals(List.of(AssessmentGap.CONTROLS_NOT_IN_PLACE, AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(line(P1, h, AnalysisState.EXPLOITABLE), false));
	}

	@Test
	void aLineThatIsNotExploitableHasNoSuchGap() {
		List<VulnAnalysisData.AnalysisHistory> h = roundTrip();
		assertFalse(AssessmentCompleteness.gapsOf(line(P1, h, AnalysisState.NOT_AFFECTED), false)
				.contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED));
	}

	@Test
	void anUnidentifiedLineHasOnlyThePackageIdentifierGap() {
		assertEquals(List.of(AssessmentGap.NO_PACKAGE_IDENTIFIER),
				AssessmentCompleteness.gapsOf(line(null, roundTrip(), AnalysisState.EXPLOITABLE), false));
	}

	/**
	 * Round 4 (tester T-1): the four-argument overload is the three-argument one with a null history, adds the gap over
	 * the carried history, and the {@code ResolvedFinding} overload gives the same lists as it over the line's record.
	 */
	@Test
	void theFourArgumentOverloadDecidesTheGapOverTheHistory() {
		List<VulnAnalysisData.AnalysisHistory> h = roundTrip();
		for (boolean kev : new boolean[] { false, true }) {
			for (AnalysisState state : AnalysisState.values()) {
				assertEquals(AssessmentCompleteness.gapsOf(state, h.get(2), kev),
						AssessmentCompleteness.gapsOf(state, null, h.get(2), kev), state + " kev " + kev);
			}
		}
		assertEquals(List.of(AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, h, h.get(2), false));
		h.get(2).setRiskLevel(null);
		assertEquals(List.of(AssessmentGap.RISK_LEVEL, AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
				AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, h, h.get(2), false));
		assertFalse(AssessmentCompleteness.gapsOf(AnalysisState.NOT_AFFECTED, h, h.get(2), false)
				.contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED));
		// staying exploitable: the history is read and there is no gap
		List<VulnAnalysisData.AnalysisHistory> kept = List.of(exploitable(0), exploitable(1));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, kept, kept.get(1), false));
		// the ResolvedFinding overload is the four-argument one over its record's history
		for (AnalysisState state : List.of(AnalysisState.EXPLOITABLE, AnalysisState.NOT_AFFECTED)) {
			for (boolean kev : new boolean[] { false, true }) {
				ResolvedFinding l = line(P1, h, state);
				assertEquals(AssessmentCompleteness.gapsOf(state, l.record().getAnalysisHistory(), l.entry(), kev),
						AssessmentCompleteness.gapsOf(l, kev), state + " kev " + kev);
			}
		}
	}

	@Test
	void theThreeArgumentOverloadNeverHasIt() {
		List<VulnAnalysisData.AnalysisHistory> h = roundTrip();
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, h.get(2), false));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, h.get(2), true).stream()
				.filter(g -> AssessmentGap.CONCLUSION_NOT_RECONFIRMED == g).toList());
	}
}
