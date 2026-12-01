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

/**
 * FDAW-160 3.5 (architecture test 11): a report whose only open row is the dependency relationship REVIEW row, as the
 * rule builds it from a build whose SBOM holds links ReARM inferred, does not refuse Confirm or Finalize.
 */
class ReadinessGateInferredLinksTest {

	@Test
	void theRelationshipReviewRowAloneDoesNotRefuse() {
		ReadinessRow relationship = EngineCheckRuleInferredLinksTest.evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 5);
		assertEquals(List.of(ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL),
				List.of(relationship.severity(), relationship.outcome()));
		ReadinessReport report = ReadinessGateTest.report(Map.of("SBOM_RELATIONSHIP", relationship));
		assertTrue(report.rows().contains(relationship));
		assertEquals(Optional.empty(), ReadinessGate.refusalOf(report, ReadinessService.REQUIRED_RULES));
	}

	@Test
	void theSameRowAsMustFixWouldRefuse() {
		ReadinessRow relationship = EngineCheckRuleInferredLinksTest.evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 5);
		ReadinessRow mustFix = new ReadinessRow(relationship.rule(), ReadinessSeverity.MUST_FIX, relationship.outcome(),
				relationship.count(), relationship.justified(), relationship.text(), null, List.of(), false);
		assertTrue(ReadinessGate.refusalOf(ReadinessGateTest.report(Map.of("SBOM_RELATIONSHIP", mustFix)),
				ReadinessService.REQUIRED_RULES).isPresent());
	}
}
