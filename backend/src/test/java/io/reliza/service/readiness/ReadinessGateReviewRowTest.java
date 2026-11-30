/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.model.SubmissionRefusal;

/**
 * FDAW-161 architecture test 2: a report whose only open rows are the REVIEW rows of an engine PASS with nothing met
 * (and of the support claim rule) does not refuse; the same row with severity MUST_FIX does, which guards the gate's
 * read of the row's severity rather than the rule's.
 */
class ReadinessGateReviewRowTest {

	static ReadinessRow endOfSupportReview() {
		return EngineCheckRuleJustifiedOnlyTest.evaluated(EngineCheckRuleJustifiedOnlyTest.rule("SUPPORT_END_DATE"),
				"PASS", 0, 5, 5);
	}

	static ReadinessRow hashReview() {
		return EngineCheckRuleJustifiedOnlyTest.evaluated(EngineCheckRuleJustifiedOnlyTest.rule("SBOM_HASH"), "PASS", 0,
				3, 3);
	}

	static ReadinessRow conflictReview() {
		return new ReadinessRow("SUPPORT_CLAIM_CONFLICT", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 5, null,
				"5 components say ...", ReadinessVerbs.ASSESS_SUPPORT, List.of(), false);
	}

	@Test
	void reviewRowsOnlyDoNotRefuse() {
		ReadinessReport r = ReadinessGateTest.report(Map.of("SUPPORT_END_DATE", endOfSupportReview(), "SBOM_HASH",
				hashReview(), "SUPPORT_CLAIM_CONFLICT", conflictReview()));
		assertEquals(Optional.empty(), ReadinessGateTest.gate(r));
	}

	@Test
	void theSameRowAsMustFixRefuses() {
		ReadinessRow review = endOfSupportReview();
		ReadinessRow mustFix = new ReadinessRow(review.rule(), ReadinessSeverity.MUST_FIX, review.outcome(),
				review.count(), review.justified(), review.text(), review.verb(), review.items(), review.itemsTruncated());
		Optional<GateRefusal> g = ReadinessGateTest.gate(ReadinessGateTest.report(Map.of("SUPPORT_END_DATE", mustFix)));
		assertTrue(g.isPresent());
		assertEquals(SubmissionRefusal.MUST_FIX_OPEN, g.get().refusal());
		assertEquals("1 must-fix item open: " + review.text(), g.get().text());
	}
}
