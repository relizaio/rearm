/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** FDAW-17 / FDAW-73 row 2 (REQ-330): the form of the typed fields, and their labels. */
class AssessmentFieldsTest {

	private static AssessmentFields of(RiskControl... controls) {
		return new AssessmentFields(null, null, Arrays.asList(controls));
	}

	private static List<RiskControl> design(int n) {
		List<RiskControl> out = new ArrayList<>();
		for (int i = 0; i < n; i++) out.add(new RiskControl(RiskControlType.DESIGN, "c" + i));
		return out;
	}

	private static String refusal(AssessmentFields f) {
		return assertThrows(IllegalArgumentException.class, f::validated).getMessage();
	}

	@Test
	void tenControlsPassAndElevenAreRefused() {
		assertEquals(design(10), new AssessmentFields(null, null, design(10)).validated().controls());
		assertEquals("controls: at most 10 controls per assessment",
				refusal(new AssessmentFields(null, null, design(11))));
	}

	@Test
	void aControlNeedsATypeAndADescription() {
		assertEquals("control type is required", refusal(of(new RiskControl(null, "x"))));
		assertEquals("control description is required", refusal(of(new RiskControl(RiskControlType.DESIGN, "   "))));
		assertEquals("control description is required", refusal(of(new RiskControl(RiskControlType.DESIGN, null))));
	}

	@Test
	void aDescriptionIsOneLineOfAtMost2048Characters() {
		String max = "d".repeat(2048);
		assertEquals(max, of(new RiskControl(RiskControlType.DESIGN, max)).validated().controls().get(0).description());
		assertEquals("control description is longer than 2048 characters",
				refusal(of(new RiskControl(RiskControlType.DESIGN, "d".repeat(2049)))));
		for (String s : List.of("a\nRisk level: Low", "a\tb", "a\rb")) {
			assertEquals("control description holds a control character",
					refusal(of(new RiskControl(RiskControlType.DESIGN, s))), s);
		}
		assertEquals("x", of(new RiskControl(RiskControlType.DESIGN, "  x  ")).validated().controls().get(0).description());
	}

	@Test
	void entriesKeepTheirOrderAndDuplicates() {
		RiskControl a = new RiskControl(RiskControlType.DESIGN, "a");
		assertEquals(List.of(a, a), of(a, a).validated().controls());
		RiskControl b = new RiskControl(RiskControlType.COMPENSATING, "b");
		assertEquals(List.of(b, a), of(b, a).validated().controls());
	}

	@Test
	void nullAndEmptyControlsStayDistinct() {
		assertNull(new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, null, null).validated().controls());
		assertEquals(List.of(), new AssessmentFields(null, null, List.of()).validated().controls());
		assertNotEquals(new AssessmentFields(null, null, null).validated(),
				new AssessmentFields(null, null, List.of()).validated());
		assertEquals(AssessmentFields.NONE, AssessmentFields.NONE.validated());
	}

	private static AssessmentFields concluding(String rationale, String reference) {
		return new AssessmentFields(null, null, null, ResidualRiskAcceptability.ACCEPTABLE, rationale, reference);
	}

	/** FDAW-162 T-2: the rationale is multi-line text of at most 2048 characters. */
	@Test
	void theRationaleIsTextOfAtMost2048Characters() {
		String max = "r".repeat(2048);
		assertEquals(max, concluding(max, null).validated().residualRiskRationale());
		assertEquals("residual risk rationale is longer than 2048 characters",
				refusal(concluding("r".repeat(2049), null)));
		assertEquals("line one\n\tline two", concluding("line one\n\tline two", null).validated()
				.residualRiskRationale());
		for (String s : List.of("a\u202Eb", "a\u0007b")) {
			assertEquals("residual risk rationale holds a control character", refusal(concluding(s, null)), s);
		}
		// controls null: the old early return is gone, so the refusal still happens
		assertEquals("residual risk rationale is longer than 2048 characters",
				refusal(new AssessmentFields(null, null, null, null, "r".repeat(2049), null)));
	}

	/** FDAW-162 T-2: the reference is one line of at most 512 characters. */
	@Test
	void theReferenceIsOneLineOfAtMost512Characters() {
		String max = "s".repeat(512);
		assertEquals(max, concluding(null, max).validated().riskFileReference());
		assertEquals("risk file reference is longer than 512 characters", refusal(concluding(null, "s".repeat(513))));
		assertEquals("risk file reference holds a control character",
				refusal(concluding(null, "SRMR-014\nsection 4.2")));
		assertEquals("risk file reference holds a control character", refusal(concluding(null, "a\tb")));
		// a leading or trailing line feed is stripped first, so it passes
		assertEquals("SRMR-014 section 4.2", concluding(null, "\nSRMR-014 section 4.2\n").validated()
				.riskFileReference());
	}

	/** FDAW-162 T-2: a URL credential is refused in each text; a URL without one passes. */
	@Test
	void aUrlCredentialIsRefusedInEitherText() {
		assertEquals("residual risk rationale holds a URL credential",
				refusal(concluding("see https://u:p@host/x", null)));
		assertEquals("risk file reference holds a URL credential", refusal(concluding(null, "see https://u:p@host/x")));
		assertEquals("https://host/srmr#4.2", concluding("https://host/srmr#4.2", "https://host/srmr#4.2").validated()
				.residualRiskRationale());
		assertEquals("https://host/srmr#4.2", concluding(null, "https://host/srmr#4.2").validated().riskFileReference());
	}

	/** FDAW-162 T-2: presence: null stays null, a blank stays "", both are stripped; the three-argument form sends none. */
	@Test
	void theConclusionKeepsPresence() {
		AssessmentFields blank = concluding("   ", " \t ").validated();
		assertEquals("", blank.residualRiskRationale());
		assertEquals("", blank.riskFileReference());
		AssessmentFields none = concluding(null, null).validated();
		assertNull(none.residualRiskRationale());
		assertNull(none.riskFileReference());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, none.residualRiskAcceptability());
		AssessmentFields stripped = concluding("  why  ", "  SRMR-014  ").validated();
		assertEquals("why", stripped.residualRiskRationale());
		assertEquals("SRMR-014", stripped.riskFileReference());
		AssessmentFields three = new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, List.of());
		assertNull(three.residualRiskAcceptability());
		assertNull(three.residualRiskRationale());
		assertNull(three.riskFileReference());
		assertEquals(new AssessmentFields(null, null, null, null, null, null), AssessmentFields.NONE);
	}

	@Test
	void everyLabelIsItsLiteral() {
		assertEquals("SBOM analysis", AssessmentLabels.of(DiscoveryMethod.SBOM_ANALYSIS));
		assertEquals("Security testing", AssessmentLabels.of(DiscoveryMethod.SECURITY_TESTING));
		assertEquals("Supplier notification", AssessmentLabels.of(DiscoveryMethod.SUPPLIER_NOTIFICATION));
		assertEquals("External report", AssessmentLabels.of(DiscoveryMethod.EXTERNAL_REPORT));
		assertEquals("Internal review", AssessmentLabels.of(DiscoveryMethod.INTERNAL_REVIEW));
		assertEquals("High", AssessmentLabels.of(RiskLevel.HIGH));
		assertEquals("Medium", AssessmentLabels.of(RiskLevel.MEDIUM));
		assertEquals("Low", AssessmentLabels.of(RiskLevel.LOW));
		assertEquals("Negligible", AssessmentLabels.of(RiskLevel.NEGLIGIBLE));
		assertEquals("Design", AssessmentLabels.of(RiskControlType.DESIGN));
		assertEquals("Compensating", AssessmentLabels.of(RiskControlType.COMPENSATING));
		assertEquals("Labeling", AssessmentLabels.of(RiskControlType.LABELING));
		assertEquals("Planned update", AssessmentLabels.of(RiskControlType.PLANNED_UPDATE));
		assertEquals(List.of("package identifier", "no assessment", "in triage", "discovery method",
				"justification or explanation", "explanation", "risk level", "controls", "response",
				"residual risk acceptability", "residual risk rationale"),
				Arrays.stream(AssessmentGap.values()).map(AssessmentLabels::of).toList());
		// FDAW-162 T-4
		assertEquals("Acceptable", AssessmentLabels.of(ResidualRiskAcceptability.ACCEPTABLE));
		assertEquals("Not acceptable", AssessmentLabels.of(ResidualRiskAcceptability.NOT_ACCEPTABLE));
		assertEquals("residual risk acceptability", AssessmentLabels.of(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY));
		assertEquals("residual risk rationale", AssessmentLabels.of(AssessmentGap.RESIDUAL_RISK_RATIONALE));
	}
}
