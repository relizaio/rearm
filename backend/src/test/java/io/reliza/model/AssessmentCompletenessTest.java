/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static io.reliza.model.AssessmentGap.CONTROLS;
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
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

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

	/** An entry with the residual risk conclusion (ACCEPTABLE and a rationale), so the FDAW-17 cases keep their gaps. */
	private static VulnAnalysisData.AnalysisHistory entry(AnalysisState state, AnalysisJustification justification,
			String details, List<AnalysisResponse> responses, String recommendation, String workaround,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls) {
		return concluded(bare(state, justification, details, responses, recommendation, workaround, discovery, risk,
				controls), ResidualRiskAcceptability.ACCEPTABLE, RATIONALE, null);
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
