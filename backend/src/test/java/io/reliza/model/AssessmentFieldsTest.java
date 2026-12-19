/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
		assertNull(three.patchDisposition());
		// FDAW-218 T-1: the six-argument constructor leaves the update plan null too; NONE is seven nulls
		AssessmentFields six = new AssessmentFields(null, null, null, ResidualRiskAcceptability.ACCEPTABLE, "r", "f");
		assertNull(six.patchDisposition());
		assertEquals(new AssessmentFields(null, null, null, ResidualRiskAcceptability.ACCEPTABLE, "r", "f", null), six);
		assertEquals(new AssessmentFields(null, null, null, null, null, null, null), AssessmentFields.NONE);
		assertEquals(new AssessmentFields(null, null, null, null, null, null), AssessmentFields.NONE);
		// validated() keeps the update plan as sent
		for (PatchDisposition p : PatchDisposition.values()) {
			assertEquals(p, new AssessmentFields(null, null, null, null, null, null, p).validated().patchDisposition());
		}
		assertNull(AssessmentFields.NONE.validated().patchDisposition());
	}

	private static AssessmentFields plan(ResidualRiskAcceptability sent, PatchDisposition plan) {
		return new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.HIGH, List.of(), sent, "why", "ref", plan);
	}

	/** FDAW-218 T-2: the Out-of-cycle rule, (sent acceptability, sent plan, stored acceptability) to the result. */
	@Test
	void theUpdatePlanRuleForcesAndRefuses() {
		ResidualRiskAcceptability na = ResidualRiskAcceptability.NOT_ACCEPTABLE;
		ResidualRiskAcceptability ok = ResidualRiskAcceptability.ACCEPTABLE;
		// a sent Not acceptable without a plan stores Out-of-cycle, over any stored conclusion
		for (ResidualRiskAcceptability stored : Arrays.asList(null, ok, na)) {
			AssessmentFields forced = plan(na, null).withUpdatePlanRule(stored);
			assertEquals(PatchDisposition.OUT_OF_CYCLE, forced.patchDisposition());
			assertEquals(plan(na, PatchDisposition.OUT_OF_CYCLE), forced, "only the plan changes");
			// Not acceptable with Out-of-cycle sent: unchanged
			AssessmentFields same = plan(na, PatchDisposition.OUT_OF_CYCLE);
			assertSame(same, same.withUpdatePlanRule(stored));
			// Not acceptable with another plan: refused, with the text the caller shows
			for (PatchDisposition other : List.of(PatchDisposition.REGULAR_CYCLE, PatchDisposition.NOT_NEEDED)) {
				assertEquals("An uncontrolled residual risk needs an out-of-cycle update.",
						assertThrows(IllegalArgumentException.class, () -> plan(na, other).withUpdatePlanRule(stored))
								.getMessage());
			}
		}
		assertEquals("An uncontrolled residual risk needs an out-of-cycle update.", AssessmentFields.UPDATE_PLAN_OUT_OF_CYCLE);
		// no conclusion sent over a stored Not acceptable: another plan is refused, no plan stays null (no force)
		for (PatchDisposition other : List.of(PatchDisposition.REGULAR_CYCLE, PatchDisposition.NOT_NEEDED)) {
			assertEquals(AssessmentFields.UPDATE_PLAN_OUT_OF_CYCLE,
					assertThrows(IllegalArgumentException.class, () -> plan(null, other).withUpdatePlanRule(na)).getMessage());
		}
		AssessmentFields stateOnly = plan(null, null);
		assertSame(stateOnly, stateOnly.withUpdatePlanRule(na));
		assertNull(stateOnly.withUpdatePlanRule(na).patchDisposition());
		assertSame(AssessmentFields.NONE, AssessmentFields.NONE.withUpdatePlanRule(na));
		AssessmentFields imported = new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, List.of());
		assertSame(imported, imported.withUpdatePlanRule(na), "the import's three fields never set the plan");
		AssessmentFields keepOutOfCycle = plan(null, PatchDisposition.OUT_OF_CYCLE);
		assertSame(keepOutOfCycle, keepOutOfCycle.withUpdatePlanRule(na));
		// Acceptable sent allows any plan, also over a stored Not acceptable
		for (PatchDisposition any : PatchDisposition.values()) {
			for (ResidualRiskAcceptability stored : Arrays.asList(null, ok, na)) {
				AssessmentFields f = plan(ok, any);
				assertSame(f, f.withUpdatePlanRule(stored));
			}
		}
		AssessmentFields acceptableNoPlan = plan(ok, null);
		assertSame(acceptableNoPlan, acceptableNoPlan.withUpdatePlanRule(null));
		assertSame(acceptableNoPlan, acceptableNoPlan.withUpdatePlanRule(na));
		// No update needed without any conclusion yet: accepted (the Acceptable-only offer is a UI rule)
		AssessmentFields notNeeded = plan(null, PatchDisposition.NOT_NEEDED);
		assertSame(notNeeded, notNeeded.withUpdatePlanRule(null));
		assertSame(notNeeded, notNeeded.withUpdatePlanRule(ok));
	}

	/** FDAW-218 T-2: the effective plan over acceptability (null, ACCEPTABLE, NOT_ACCEPTABLE) x stored (null, each). */
	@Test
	void theEffectivePlanReadsNotAcceptableAsOutOfCycle() {
		List<PatchDisposition> stored = Arrays.asList(null, PatchDisposition.NOT_NEEDED, PatchDisposition.REGULAR_CYCLE,
				PatchDisposition.OUT_OF_CYCLE);
		for (PatchDisposition p : stored) {
			assertEquals(p, PatchDisposition.effective(null, p));
			assertEquals(p, PatchDisposition.effective(ResidualRiskAcceptability.ACCEPTABLE, p));
			assertEquals(PatchDisposition.OUT_OF_CYCLE, PatchDisposition.effective(ResidualRiskAcceptability.NOT_ACCEPTABLE, p));
		}
		assertEquals(List.of(PatchDisposition.NOT_NEEDED, PatchDisposition.REGULAR_CYCLE, PatchDisposition.OUT_OF_CYCLE),
				List.of(PatchDisposition.values()));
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
		// FDAW-218 T-1: a stored planned update is shown as not yet in place
		assertEquals("Planned update (not yet in place)", AssessmentLabels.of(RiskControlType.PLANNED_UPDATE));
		assertEquals(List.of("package identifier", "no assessment", "in triage", "discovery method",
				"justification or explanation", "explanation", "risk level", "controls",
				"control in place (a planned update is not one)", "response", "residual risk conclusion",
				"residual risk rationale", "update plan",
				"residual risk conclusion confirmed since the finding became exploitable again"),
				Arrays.stream(AssessmentGap.values()).map(AssessmentLabels::of).toList());
		// FDAW-162 T-4, FDAW-218 T-1: the decided labels of the residual risk conclusion and the update plan
		assertEquals("Acceptable (controlled risk)", AssessmentLabels.of(ResidualRiskAcceptability.ACCEPTABLE));
		assertEquals("Not acceptable (uncontrolled risk)", AssessmentLabels.of(ResidualRiskAcceptability.NOT_ACCEPTABLE));
		assertEquals("No update needed", AssessmentLabels.of(PatchDisposition.NOT_NEEDED));
		assertEquals("Regular update cycle", AssessmentLabels.of(PatchDisposition.REGULAR_CYCLE));
		assertEquals("Out-of-cycle update, as soon as possible", AssessmentLabels.of(PatchDisposition.OUT_OF_CYCLE));
		assertEquals("residual risk conclusion", AssessmentLabels.of(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY));
		assertEquals("residual risk rationale", AssessmentLabels.of(AssessmentGap.RESIDUAL_RISK_RATIONALE));
		// FDAW-223 T-3: the two gaps of an Acceptable conclusion; every gap has a label
		assertEquals("control in place (a planned update is not one)",
				AssessmentLabels.of(AssessmentGap.CONTROLS_NOT_IN_PLACE));
		assertEquals("update plan", AssessmentLabels.of(AssessmentGap.UPDATE_PLAN));
		for (AssessmentGap g : AssessmentGap.values()) assertFalse(AssessmentLabels.of(g).isBlank(), g.name());
	}
}
