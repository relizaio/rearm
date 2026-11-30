/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.CheckSummary;
import io.reliza.service.readiness.rules.EngineCheckRule;

/**
 * FDAW-161 merged after FDAW-160: the two REVIEW branches of an engine row side by side. A relationship PASS that no
 * component meets is the zero-met row whatever the inferred links (it is the stronger statement); a relationship PASS
 * that some component meets, over inferred links, is FDAW-160's row; and the check summary counts FDAW-160's row in
 * review, which FDAW-160 left in failed until this count existed.
 */
class EngineCheckRuleReviewBranchesTest {

	@Test
	void aRelationshipPassThatNoComponentMeetsIsTheZeroMetRowEvenWithInferredLinks() {
		ReadinessRow r = EngineCheckRuleInferredLinksTest.evaluate("SBOM_RELATIONSHIP", "PASS", 0, 4, 4, 5);
		assertEquals(ReadinessSeverity.REVIEW, r.severity());
		assertEquals(ReadinessOutcome.FAIL, r.outcome());
		assertEquals(4, r.count());
		assertTrue(r.text().endsWith(EngineCheckRule.REVIEW_JUSTIFIED_ONLY), r.text());
	}

	@Test
	void aRelationshipPassThatSomeComponentMeetsOverInferredLinksIsTheInferredRow() {
		ReadinessRow r = EngineCheckRuleInferredLinksTest.evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 5);
		assertEquals(EngineCheckRuleInferredLinksTest.PLURAL, r.text());
		assertEquals(ReadinessSeverity.REVIEW, r.severity());
	}

	@Test
	void theInferredRowCountsInReview() {
		List<ReadinessRow> rows = new ArrayList<>(CheckSummariesTest.report(null).rows());
		ReadinessRow inferred = EngineCheckRuleInferredLinksTest.evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 5);
		rows.replaceAll(r -> "SBOM_RELATIONSHIP".equals(r.rule()) ? inferred : r);
		CheckSummary s = CheckSummaries.of(ReadinessFixtures.passingCheck(CheckSummariesTest.PIN),
				new ReadinessReport("4", rows));
		assertEquals(List.of(9, 0, 0, 1), List.of(s.passed(), s.passedWithJustified(), s.failed(), s.review()));
	}
}
