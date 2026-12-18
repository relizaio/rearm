/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AssessmentFields;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;

/**
 * FDAW-222 T-1 and T-4: {@code VulnAnalysisService.refuseConclusionAtBroadScope} refuses any residual risk conclusion
 * field sent (a blank text included) at ORG and RESOURCE_GROUP, and nothing else; and the public write overloads of
 * {@code VulnAnalysisService} are pinned, so a new one is looked at against the check.
 */
class VulnAnalysisScopeRefusalTest {

	private static final List<AnalysisScope> BROAD = List.of(AnalysisScope.ORG, AnalysisScope.RESOURCE_GROUP);
	private static final List<AnalysisScope> NARROW = Arrays.asList(AnalysisScope.RELEASE, AnalysisScope.BRANCH,
			AnalysisScope.COMPONENT, null);

	private static AssessmentFields conclusion(ResidualRiskAcceptability a, String rationale, String reference,
			PatchDisposition plan) {
		return new AssessmentFields(null, null, null, a, rationale, reference, plan);
	}

	/** Each conclusion field alone, sent: refused at ORG and RESOURCE_GROUP. */
	private static List<Arguments> conclusionCases() {
		return List.of(
				Arguments.of("acceptability", conclusion(ResidualRiskAcceptability.ACCEPTABLE, null, null, null)),
				Arguments.of("rationale", conclusion(null, "x", null, null)),
				Arguments.of("blank rationale", conclusion(null, "", null, null)),
				Arguments.of("reference", conclusion(null, null, "RMF-1", null)),
				Arguments.of("blank reference", conclusion(null, null, "", null)),
				Arguments.of("update plan", conclusion(null, null, null, PatchDisposition.REGULAR_CYCLE)));
	}

	/** No conclusion field sent: allowed at every scope. */
	private static List<Arguments> otherCases() {
		return List.of(
				Arguments.of("three-argument", new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, RiskLevel.HIGH,
						List.of(new RiskControl(RiskControlType.DESIGN, "Port closed")))),
				Arguments.of("NONE", AssessmentFields.NONE));
	}

	static Stream<Arguments> refused() {
		List<Arguments> out = new ArrayList<>();
		for (AnalysisScope scope : BROAD) {
			for (Arguments c : conclusionCases()) out.add(Arguments.of(scope, c.get()[0], c.get()[1]));
		}
		return out.stream();
	}

	static Stream<Arguments> allowed() {
		List<Arguments> out = new ArrayList<>();
		for (AnalysisScope scope : BROAD) {
			for (Arguments c : otherCases()) out.add(Arguments.of(scope, c.get()[0], c.get()[1]));
		}
		for (AnalysisScope scope : NARROW) {
			for (Arguments c : conclusionCases()) out.add(Arguments.of(scope, c.get()[0], c.get()[1]));
			for (Arguments c : otherCases()) out.add(Arguments.of(scope, c.get()[0], c.get()[1]));
		}
		return out.stream();
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("refused")
	void aConclusionFieldSentAtABroadScopeIsRefused(AnalysisScope scope, String what, AssessmentFields sent) {
		RelizaException e = assertThrows(RelizaException.class,
				() -> VulnAnalysisService.refuseConclusionAtBroadScope(scope, sent));
		assertEquals(AssessmentFields.CONCLUSION_SCOPE_REFUSAL, e.getMessage(), scope + " " + what);
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("allowed")
	void anythingElseIsAllowed(AnalysisScope scope, String what, AssessmentFields sent) {
		assertDoesNotThrow(() -> VulnAnalysisService.refuseConclusionAtBroadScope(scope, sent), scope + " " + what);
	}

	@Test
	void aNullAssessmentIsTreatedAsNone() {
		for (AnalysisScope scope : BROAD) {
			assertDoesNotThrow(() -> VulnAnalysisService.refuseConclusionAtBroadScope(scope, null), scope.name());
		}
	}

	private static final String PIN = "a new write overload must delegate to the private create or the innermost "
			+ "update, where FDAW-222's scope check is (architecture 3.2)";

	private static List<Method> publicNamed(String name) {
		return Arrays.stream(VulnAnalysisService.class.getDeclaredMethods())
				.filter(m -> m.getName().equals(name) && Modifier.isPublic(m.getModifiers()) && !m.isSynthetic())
				.toList();
	}

	/** T-4: 3 public creates and 4 public updates, each @Transactional. */
	@Test
	void theWriteOverloadsArePinned() {
		List<Method> creates = publicNamed("createVulnAnalysis");
		List<Method> updates = publicNamed("updateAnalysisState");
		assertEquals(3, creates.size(), PIN);
		assertEquals(4, updates.size(), PIN);
		for (Method m : creates) assertTrue(m.isAnnotationPresent(Transactional.class), PIN + ": " + m);
		for (Method m : updates) assertTrue(m.isAnnotationPresent(Transactional.class), PIN + ": " + m);
	}
}
