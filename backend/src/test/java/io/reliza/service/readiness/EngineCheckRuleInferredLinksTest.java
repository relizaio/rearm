/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.EngineCheck;
import io.reliza.service.readiness.rules.EngineCheckRule;
import io.reliza.service.readiness.rules.EngineCheckRules;

/**
 * FDAW-160 3.5 (architecture test 10): the dependency relationship row is a REVIEW row, outcome FAIL, with no verb,
 * when its engine check passes on an SBOM in which ReARM linked components no dependency entry named; every other
 * row and status is unchanged.
 */
class EngineCheckRuleInferredLinksTest {

	static final String PLURAL = "Dependency relationships: 5 components had no declared dependency relationship and"
			+ " ReARM listed them as dependencies of the node that holds them, so the dependency structure below that"
			+ " node is not determined; see the missing-information document";

	static EngineCheckRule rule(String id) {
		return EngineCheckRules.TABLE.stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
	}

	static ReadinessRow evaluate(String ruleId, String status, int passed, int total, int justified, Integer links) {
		EngineCheckRule r = rule(ruleId);
		ReadinessContext ctx = new ReadinessContext(null, null, null, ReadinessFixtures.withInferredLinks(
				ReadinessFixtures.checkWith(null, new EngineCheck(r.engineId(), status, passed, total, justified),
						"READY"), links), 0, ReadinessFixtures.noFindings(null));
		return r.evaluate(ctx);
	}

	@Test
	void constants() {
		assertEquals("fda.baseline.relationship", EngineCheckRule.RELATIONSHIP_ENGINE_ID);
		assertEquals(EngineCheckRule.RELATIONSHIP_ENGINE_ID, rule("SBOM_RELATIONSHIP").engineId());
		assertEquals("; see the missing-information document", EngineCheckRule.REVIEW_INFERRED_LINKS);
	}

	@Test
	void relationshipPassWithInferredLinksIsAReviewRow() {
		assertEquals(new ReadinessRow("SBOM_RELATIONSHIP", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 5, null,
				PLURAL, null, List.of(), false), evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 5));
	}

	@Test
	void oneInferredLinkIsSingular() {
		assertEquals("Dependency relationships: 1 component had no declared dependency relationship and ReARM listed"
				+ " them as dependencies of the node that holds them, so the dependency structure below that node is not"
				+ " determined; see the missing-information document",
				evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 1).text());
	}

	@Test
	void theEnginesJustifiedCountIsKept() {
		assertEquals(2, evaluate("SBOM_RELATIONSHIP", "PASS", 1, 3, 2, 5).justified());
	}

	@Test
	void noOrAbsentLinksPass() {
		ReadinessRow pass = new ReadinessRow("SBOM_RELATIONSHIP", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0,
				null, "Dependency relationships: Pass", null, List.of(), false);
		assertEquals(pass, evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, 0));
		assertEquals(pass, evaluate("SBOM_RELATIONSHIP", "PASS", 1, 1, 0, null));
	}

	@Test
	void aRelationshipFailIsUnchanged() {
		assertEquals(new ReadinessRow("SBOM_RELATIONSHIP", ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 1, null,
				"Dependency relationships: 1 of 1 not met", null, List.of(), false),
				evaluate("SBOM_RELATIONSHIP", "FAIL", 0, 1, 0, 5));
		assertEquals(ReadinessSeverity.MUST_FIX, evaluate("SBOM_RELATIONSHIP", "NOT_ASSESSED", 0, 0, 0, 5).severity());
	}

	@Test
	void everyOtherRowIgnoresTheLinks() {
		for (EngineCheckRule r : EngineCheckRules.TABLE) {
			if (r.id().equals("SBOM_RELATIONSHIP")) continue;
			ReadinessRow row = evaluate(r.id(), "PASS", 3, 5, 0, 5);
			assertEquals(ReadinessSeverity.MUST_FIX, row.severity(), r.id());
			assertEquals(ReadinessOutcome.PASS, row.outcome(), r.id());
			assertEquals(r.label() + ": Pass", row.text(), r.id());
		}
	}
}
