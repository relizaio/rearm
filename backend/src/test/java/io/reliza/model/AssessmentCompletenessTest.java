/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static io.reliza.model.AssessmentGap.CONTROLS;
import static io.reliza.model.AssessmentGap.CONTROLS_NOT_IN_PLACE;
import static io.reliza.model.AssessmentGap.DISCOVERY_METHOD;
import static io.reliza.model.AssessmentGap.EXPLANATION;
import static io.reliza.model.AssessmentGap.IN_TRIAGE;
import static io.reliza.model.AssessmentGap.JUSTIFICATION_OR_EXPLANATION;
import static io.reliza.model.AssessmentGap.NO_ASSESSMENT;
import static io.reliza.model.AssessmentGap.NO_PACKAGE_IDENTIFIER;
import static io.reliza.model.AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY;
import static io.reliza.model.AssessmentGap.RESIDUAL_RISK_RATIONALE;
import static io.reliza.model.AssessmentGap.RESPONSE;
import static io.reliza.model.AssessmentGap.RISK_LEVEL;
import static io.reliza.model.AssessmentGap.UPDATE_PLAN;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/** FDAW-17 / FDAW-73 row 4 (REQ-332): one cell per line of the completeness table (3.4). */
class AssessmentCompletenessTest {

	private static final String P1 = "pkg:npm/vite@5.4.8";
	private static final String CVE_A = "CVE-2025-31125";
	private static final List<RiskControl> SEGMENTATION = List.of(new RiskControl(RiskControlType.COMPENSATING,
			"Network segmentation"));

	private static final String RATIONALE = "Reachable only on the service port, which the device closes.";

	/** An entry without the residual risk conclusion (FDAW-162). */
	private static VulnAnalysisData.AnalysisHistory bare(AnalysisState state, AnalysisJustification justification,
			String details, List<AnalysisResponse> responses, String recommendation, String workaround,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(state, justification, details, null,
				responses, recommendation, workaround, null);
		e.setDiscoveryMethod(discovery);
		e.setRiskLevel(risk);
		e.setControls(controls);
		return e;
	}

	/**
	 * An entry with the residual risk conclusion (ACCEPTABLE and a rationale) and, since FDAW-223, the update plan
	 * REGULAR_CYCLE, so the FDAW-17 cases keep their gaps.
	 */
	private static VulnAnalysisData.AnalysisHistory entry(AnalysisState state, AnalysisJustification justification,
			String details, List<AnalysisResponse> responses, String recommendation, String workaround,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls) {
		return planned(concluded(bare(state, justification, details, responses, recommendation, workaround, discovery,
				risk, controls), ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null), PatchDisposition.REGULAR_CYCLE);
	}

	/** {@code e} with the stored update plan given (FDAW-223). */
	private static VulnAnalysisData.AnalysisHistory planned(VulnAnalysisData.AnalysisHistory e, PatchDisposition plan) {
		e.setPatchDisposition(plan);
		return e;
	}

	private static VulnAnalysisData.AnalysisHistory concluded(VulnAnalysisData.AnalysisHistory e,
			ResidualRiskAcceptability acceptability, String rationale, String reference) {
		e.setResidualRiskAcceptability(acceptability);
		e.setResidualRiskRationale(rationale);
		e.setRiskFileReference(reference);
		return e;
	}

	/** Complete EXPLOITABLE: discovery, risk, a control, a response and the details given. */
	private static VulnAnalysisData.AnalysisHistory exploitable(String details) {
		return entry(AnalysisState.EXPLOITABLE, null, details, List.of(AnalysisResponse.UPDATE), null, null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, SEGMENTATION);
	}

	private static VulnAnalysisData.AnalysisHistory decided(AnalysisState state, AnalysisJustification justification,
			String details, DiscoveryMethod discovery) {
		return entry(state, justification, details, List.of(), null, null, discovery, null, List.of());
	}

	private static ResolvedFinding line(String purl, String vulnId, VulnAnalysisData.AnalysisHistory e,
			AnalysisState state) {
		VulnerabilityDto f = new VulnerabilityDto(purl, vulnId, null, Set.of(), Set.of(), Set.of(), state, null, null,
				null, null, null, null, null, null);
		return new ResolvedFinding(f, state, List.of(), null, e, state);
	}

	/** An EXPLOITABLE entry with every answer but the given response fields, concluded with {@code rationale}. */
	private static VulnAnalysisData.AnalysisHistory exploitableWith(List<AnalysisResponse> responses, String recommendation,
			String workaround, String details, String rationale) {
		return planned(concluded(bare(AnalysisState.EXPLOITABLE, null, details, responses, recommendation, workaround,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, SEGMENTATION), ResidualRiskAcceptability.ACCEPTABLE,
				rationale, null), PatchDisposition.REGULAR_CYCLE);
	}

	private static VulnAnalysisData.AnalysisHistory empty(AnalysisState state) {
		return bare(state, null, null, List.of(), null, null, null, null, List.of());
	}

	/**
	 * FDAW-169 T-1: the parity case table. The rearm UI mirrors gapsOf in ui/src/utils/assessmentFields.ts
	 * assessmentGapsOf, and assessmentFields.spec.ts holds the same cases with the same numbers: change both.
	 */
	static Stream<Arguments> parityCases() {
		AnalysisState na = AnalysisState.NOT_AFFECTED;
		AnalysisState fp = AnalysisState.FALSE_POSITIVE;
		AnalysisState res = AnalysisState.RESOLVED;
		AnalysisState ex = AnalysisState.EXPLOITABLE;
		AnalysisState tr = AnalysisState.IN_TRIAGE;
		DiscoveryMethod m = DiscoveryMethod.SBOM_ANALYSIS;
		AnalysisJustification j = AnalysisJustification.CODE_NOT_PRESENT;
		return Stream.of(
				Arguments.of(1, null, empty(na), false, List.of(NO_ASSESSMENT)),
				Arguments.of(2, tr, empty(tr), false, List.of(IN_TRIAGE)),
				Arguments.of(3, na, empty(na), false, List.of(DISCOVERY_METHOD, JUSTIFICATION_OR_EXPLANATION)),
				Arguments.of(4, na, bare(na, j, null, List.of(), null, null, m, null, List.of()), false, List.of()),
				Arguments.of(5, fp, bare(fp, null, "  ", List.of(), null, null, m, null, List.of()), false,
						List.of(JUSTIFICATION_OR_EXPLANATION)),
				Arguments.of(6, res, bare(res, null, null, List.of(), null, null, m, null, List.of()), false,
						List.of(EXPLANATION)),
				Arguments.of(7, res, bare(res, null, "Fixed in 5.4.9", List.of(), null, null, m, null, List.of()), false,
						List.of()),
				Arguments.of(8, ex, empty(ex), false, List.of(DISCOVERY_METHOD, RISK_LEVEL, CONTROLS, RESPONSE,
						RESIDUAL_RISK_ACCEPTABILITY, RESIDUAL_RISK_RATIONALE)),
				Arguments.of(9, ex, exploitableWith(List.of(), null, "Disable the port", null, RATIONALE), false, List.of()),
				Arguments.of(10, ex, exploitableWith(List.of(AnalysisResponse.UPDATE), null, null, null, "  "), false,
						List.of(RESIDUAL_RISK_RATIONALE)),
				Arguments.of(11, na, bare(na, j, null, List.of(), null, null, m, null, List.of()), true, List.of(EXPLANATION)),
				Arguments.of(12, res, bare(res, null, null, List.of(), null, null, m, null, List.of()), true,
						List.of(EXPLANATION)),
				Arguments.of(13, tr, empty(tr), true, List.of(IN_TRIAGE)),
				Arguments.of(14, ex, exploitableWith(List.of(AnalysisResponse.UPDATE), null, null, "Reachable via port",
						RATIONALE), true, List.of()));
	}

	@ParameterizedTest(name = "case {0}")
	@MethodSource("parityCases")
	void theParityCaseTableMatchesTheUiMirror(int n, AnalysisState state, VulnAnalysisData.AnalysisHistory entry,
			boolean kev, List<AssessmentGap> gaps) {
		assertEquals(gaps, AssessmentCompleteness.gapsOf(state, entry, kev), "case " + n);
	}

	@Test
	void aLineWithoutAPackageIdentifierHasThatGapAlone() {
		VulnAnalysisData.AnalysisHistory complete = exploitable("x");
		for (String purl : new String[] {null, "", "   "}) {
			ResolvedFinding l = line(purl, CVE_A, complete, AnalysisState.EXPLOITABLE);
			assertEquals(List.of(NO_PACKAGE_IDENTIFIER), AssessmentCompleteness.gapsOf(l, false), "purl " + purl);
			assertEquals(List.of(NO_PACKAGE_IDENTIFIER), AssessmentCompleteness.gapsOf(l, true), "purl " + purl);
		}
		assertEquals(List.of(NO_PACKAGE_IDENTIFIER),
				AssessmentCompleteness.gapsOf(line(P1, null, complete, AnalysisState.EXPLOITABLE), true));
		assertEquals(List.of(NO_PACKAGE_IDENTIFIER), AssessmentCompleteness.gapsOf(line(null, CVE_A, null, null), false));
		// the positive controls: identified, the overload delegates
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(line(P1, CVE_A, complete, AnalysisState.EXPLOITABLE), false));
		assertEquals(List.of(DISCOVERY_METHOD, RISK_LEVEL, CONTROLS, RESPONSE), AssessmentCompleteness.gapsOf(
				line(P1, CVE_A, entry(AnalysisState.EXPLOITABLE, null, null, List.of(), null, null, null, null, List.of()),
						AnalysisState.EXPLOITABLE), false));
	}

	@Test
	void noRecordOrTriageIsNotAnAssessment() {
		assertEquals(List.of(NO_ASSESSMENT), AssessmentCompleteness.gapsOf(null, null, false));
		assertEquals(List.of(NO_ASSESSMENT), AssessmentCompleteness.gapsOf(AnalysisState.NOT_AFFECTED, null, false));
		assertEquals(List.of(NO_ASSESSMENT), AssessmentCompleteness.gapsOf(null, null, true));
		VulnAnalysisData.AnalysisHistory triage = entry(AnalysisState.IN_TRIAGE, AnalysisJustification.CODE_NOT_PRESENT,
				"x", List.of(AnalysisResponse.UPDATE), "r", "w", DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION);
		assertEquals(List.of(IN_TRIAGE), AssessmentCompleteness.gapsOf(AnalysisState.IN_TRIAGE, triage, false));
		assertEquals(List.of(IN_TRIAGE), AssessmentCompleteness.gapsOf(AnalysisState.IN_TRIAGE, triage, true));
	}

	@Test
	void exploitableNeedsDiscoveryRiskControlsAndAnAction() {
		AnalysisState s = AnalysisState.EXPLOITABLE;
		assertEquals(List.of(DISCOVERY_METHOD, RISK_LEVEL, CONTROLS, RESPONSE), AssessmentCompleteness.gapsOf(s,
				entry(s, null, null, List.of(), "", " ", null, null, List.of()), false));
		assertEquals(List.of(DISCOVERY_METHOD), AssessmentCompleteness.gapsOf(s,
				entry(s, null, "x", List.of(AnalysisResponse.UPDATE), null, null, null, RiskLevel.LOW, SEGMENTATION), false));
		assertEquals(List.of(RISK_LEVEL), AssessmentCompleteness.gapsOf(s, entry(s, null, "x",
				List.of(AnalysisResponse.UPDATE), null, null, DiscoveryMethod.SBOM_ANALYSIS, null, SEGMENTATION), false));
		assertEquals(List.of(CONTROLS), AssessmentCompleteness.gapsOf(s, entry(s, null, "x",
				List.of(AnalysisResponse.UPDATE), null, null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, List.of()), false));
		assertEquals(List.of(RESPONSE), AssessmentCompleteness.gapsOf(s, entry(s, null, "x", List.of(), null, null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION), false));
		// the action, three ways, each alone
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, entry(s, null, "x", List.of(AnalysisResponse.UPDATE),
				null, null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION), false));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, entry(s, null, "x", List.of(), "Upgrade", null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION), false));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, entry(s, null, "x", List.of(), null, "Disable X",
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION), false));
		assertEquals(List.of(RESPONSE), AssessmentCompleteness.gapsOf(s, entry(s, null, "x", List.of(), "  ", null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, SEGMENTATION), false));
	}

	/** FDAW-162 T-1 (a) to (e), (h): an exploitable finding needs the residual risk conclusion and its rationale. */
	@Test
	void exploitableNeedsAResidualRiskConclusionAndItsRationale() {
		AnalysisState s = AnalysisState.EXPLOITABLE;
		// (a) complete; (h) no risk file reference is no gap
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable("x"), false));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, concluded(exploitable("x"),
				ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, "SRMR-014 section 4.2"), false));
		// (b) no acceptability
		assertEquals(List.of(RESIDUAL_RISK_ACCEPTABILITY), AssessmentCompleteness.gapsOf(s,
				concluded(exploitable("x"), null, RATIONALE, null), false));
		// (c) a rationale of white space only is none
		assertEquals(List.of(RESIDUAL_RISK_RATIONALE), AssessmentCompleteness.gapsOf(s,
				concluded(exploitable("x"), ResidualRiskAcceptability.ACCEPTABLE, "  \n", null), false));
		assertEquals(List.of(RESIDUAL_RISK_RATIONALE), AssessmentCompleteness.gapsOf(s,
				concluded(exploitable("x"), ResidualRiskAcceptability.ACCEPTABLE, null, null), false));
		// (d) neither, and no risk level: in enum order
		assertEquals(List.of(RISK_LEVEL, RESIDUAL_RISK_ACCEPTABILITY, RESIDUAL_RISK_RATIONALE),
				AssessmentCompleteness.gapsOf(s, bare(s, null, "x", List.of(AnalysisResponse.UPDATE), null, null,
						DiscoveryMethod.SBOM_ANALYSIS, null, SEGMENTATION), false));
		// (e) the gate needs a conclusion, not a favourable one
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, concluded(exploitable("x"),
				ResidualRiskAcceptability.NOT_ACCEPTABLE, RATIONALE, null), false));
	}

	/** An otherwise complete EXPLOITABLE entry (rationale set) with the conclusion, controls and stored plan given. */
	private static VulnAnalysisData.AnalysisHistory exploitable(ResidualRiskAcceptability conclusion,
			PatchDisposition plan, RiskControlType... controls) {
		List<RiskControl> list = new ArrayList<>();
		for (RiskControlType t : controls) list.add(new RiskControl(t, "Control"));
		return planned(concluded(bare(AnalysisState.EXPLOITABLE, null, "x", List.of(AnalysisResponse.UPDATE), null, null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, list), conclusion, RATIONALE, null), plan);
	}

	/**
	 * FDAW-223 T-2 (a) to (j): an Acceptable conclusion needs a control in place (a planned update is not one) and an
	 * update plan; Not acceptable, no conclusion and the other states are not asked for either.
	 */
	@Test
	void anAcceptableConclusionNeedsAControlInPlaceAndAnUpdatePlan() {
		AnalysisState s = AnalysisState.EXPLOITABLE;
		ResidualRiskAcceptability acc = ResidualRiskAcceptability.ACCEPTABLE;
		ResidualRiskAcceptability notAcc = ResidualRiskAcceptability.NOT_ACCEPTABLE;
		PatchDisposition regular = PatchDisposition.REGULAR_CYCLE;
		RiskControlType planned = RiskControlType.PLANNED_UPDATE;
		// (a), (b) every control a planned update
		assertEquals(List.of(CONTROLS_NOT_IN_PLACE), AssessmentCompleteness.gapsOf(s, exploitable(acc, regular,
				planned), false), "(a)");
		assertEquals(List.of(CONTROLS_NOT_IN_PLACE), AssessmentCompleteness.gapsOf(s, exploitable(acc, regular,
				planned, planned), false), "(b)");
		// (c), (d) a control in place beside it, or labeling alone
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(acc, regular, planned,
				RiskControlType.DESIGN), false), "(c)");
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(acc, regular, RiskControlType.LABELING),
				false), "(d)");
		// (e) no control: the CONTROLS gap only
		assertEquals(List.of(CONTROLS), AssessmentCompleteness.gapsOf(s, exploitable(acc, regular), false), "(e)");
		// (f) Not acceptable with only a planned update and no stored plan is complete
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(notAcc, null, planned), false), "(f)");
		// (g) Acceptable without a plan; any stored plan meets it
		assertEquals(List.of(UPDATE_PLAN), AssessmentCompleteness.gapsOf(s, exploitable(acc, null,
				RiskControlType.COMPENSATING), false), "(g)");
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(acc, PatchDisposition.NOT_NEEDED,
				RiskControlType.COMPENSATING), false), "(g) not needed");
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(acc, PatchDisposition.OUT_OF_CYCLE,
				RiskControlType.COMPENSATING), false), "(g) out of cycle");
		// (h) no conclusion yet: rows 7 and 11 do not apply
		assertEquals(List.of(RESIDUAL_RISK_ACCEPTABILITY), AssessmentCompleteness.gapsOf(s, exploitable(null, null,
				planned), false), "(h)");
		// (i) both, in enum order
		assertEquals(List.of(CONTROLS_NOT_IN_PLACE, UPDATE_PLAN), AssessmentCompleteness.gapsOf(s, exploitable(acc,
				null, planned), false), "(i)");
		assertEquals(List.of(CONTROLS_NOT_IN_PLACE, UPDATE_PLAN), AssessmentCompleteness.gapsOf(s, exploitable(acc,
				null, planned), true), "(i) kev");
		// (j) not affected with a carried Acceptable conclusion and no plan: the rows are EXPLOITABLE only
		AnalysisState na = AnalysisState.NOT_AFFECTED;
		VulnAnalysisData.AnalysisHistory carried = planned(concluded(bare(na, AnalysisJustification.CODE_NOT_PRESENT,
				"x", List.of(), null, null, DiscoveryMethod.SBOM_ANALYSIS, null, List.of(new RiskControl(planned,
						"Control"))), acc, RATIONALE, null), null);
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(na, carried, false), "(j)");
	}

	/** FDAW-162 T-1 (f), (g): no other state asks for the conclusion; a complete KEV exploitable line has no gap. */
	@Test
	void onlyAnExploitableFindingIsAskedForTheConclusion() {
		for (AnalysisState s : List.of(AnalysisState.NOT_AFFECTED, AnalysisState.FALSE_POSITIVE)) {
			assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, bare(s, AnalysisJustification.CODE_NOT_PRESENT,
					"x", List.of(), null, null, DiscoveryMethod.SBOM_ANALYSIS, null, List.of()), false), s.name());
		}
		AnalysisState r = AnalysisState.RESOLVED;
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(r, bare(r, null, "Fixed in 5.4.9", List.of(), null, null,
				DiscoveryMethod.SBOM_ANALYSIS, null, List.of()), false));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, exploitable("x"), true));
		assertEquals(List.of(EXPLANATION, RESIDUAL_RISK_ACCEPTABILITY, RESIDUAL_RISK_RATIONALE),
				AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, bare(AnalysisState.EXPLOITABLE, null, " ",
						List.of(AnalysisResponse.UPDATE), null, null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW,
						SEGMENTATION), true));
	}

	@Test
	void aKevFindingAlsoNeedsAnExplanation() {
		AnalysisState s = AnalysisState.EXPLOITABLE;
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable(" "), false));
		assertEquals(List.of(EXPLANATION), AssessmentCompleteness.gapsOf(s, exploitable(" "), true));
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(s, exploitable("x"), true));
		assertEquals(List.of(DISCOVERY_METHOD, EXPLANATION, RISK_LEVEL, CONTROLS, RESPONSE),
				AssessmentCompleteness.gapsOf(s, entry(s, null, null, List.of(), null, null, null, null, List.of()), true));
	}

	@Test
	void notAffectedAndFalsePositiveNeedAJustificationOrAnExplanation() {
		for (AnalysisState s : List.of(AnalysisState.NOT_AFFECTED, AnalysisState.FALSE_POSITIVE)) {
			assertEquals(List.of(), AssessmentCompleteness.gapsOf(s,
					decided(s, AnalysisJustification.CODE_NOT_PRESENT, " ", DiscoveryMethod.SBOM_ANALYSIS), false), s.name());
			assertEquals(List.of(), AssessmentCompleteness.gapsOf(s,
					decided(s, null, "x", DiscoveryMethod.SBOM_ANALYSIS), false), s.name());
			assertEquals(List.of(JUSTIFICATION_OR_EXPLANATION), AssessmentCompleteness.gapsOf(s,
					decided(s, null, null, DiscoveryMethod.SBOM_ANALYSIS), false), s.name());
		}
		AnalysisState na = AnalysisState.NOT_AFFECTED;
		assertEquals(List.of(DISCOVERY_METHOD, JUSTIFICATION_OR_EXPLANATION),
				AssessmentCompleteness.gapsOf(na, decided(na, null, null, null), false));
		assertEquals(List.of(EXPLANATION), AssessmentCompleteness.gapsOf(na,
				decided(na, AnalysisJustification.CODE_NOT_PRESENT, null, DiscoveryMethod.SBOM_ANALYSIS), true));
		assertEquals(List.of(JUSTIFICATION_OR_EXPLANATION, EXPLANATION),
				AssessmentCompleteness.gapsOf(na, decided(na, null, null, DiscoveryMethod.SBOM_ANALYSIS), true));
		// risk level and controls are not asked of a finding that does not affect the device
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(na,
				decided(na, AnalysisJustification.CODE_NOT_PRESENT, "x", DiscoveryMethod.SBOM_ANALYSIS), false));
	}

	@Test
	void resolvedNeedsAnExplanationOnce() {
		AnalysisState r = AnalysisState.RESOLVED;
		assertEquals(List.of(), AssessmentCompleteness.gapsOf(r,
				decided(r, null, "Fixed in 5.4.9", DiscoveryMethod.SBOM_ANALYSIS), false));
		assertEquals(List.of(EXPLANATION), AssessmentCompleteness.gapsOf(r,
				decided(r, null, " ", DiscoveryMethod.SBOM_ANALYSIS), false));
		assertEquals(List.of(EXPLANATION), AssessmentCompleteness.gapsOf(r,
				decided(r, null, " ", DiscoveryMethod.SBOM_ANALYSIS), true));
		assertEquals(List.of(DISCOVERY_METHOD), AssessmentCompleteness.gapsOf(r,
				decided(r, null, "Fixed in 5.4.9", null), false));
	}
}
