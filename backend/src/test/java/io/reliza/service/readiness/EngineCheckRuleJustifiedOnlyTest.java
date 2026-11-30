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
 * FDAW-161 3.1, architecture test 1: an engine PASS with nothing met is a REVIEW row, outcome FAIL, on every one of
 * the ten engine rows; a PASS with something met, a FAIL and a NOT_ASSESSED are unchanged.
 */
class EngineCheckRuleJustifiedOnlyTest {

	static ReadinessRow evaluated(EngineCheckRule rule, String status, int passed, int total, int justified) {
		EngineCheck c = new EngineCheck(rule.engineId(), status, passed, total, justified);
		return rule.evaluate(new ReadinessContext(null, null, null, ReadinessFixtures.checkWith(null, c, "READY"), 0,
				ReadinessFixtures.noFindings(null)));
	}

	static EngineCheckRule rule(String id) {
		return EngineCheckRules.TABLE.stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
	}

	@Test
	void endOfSupportPassWithNothingMetIsAReviewRow() {
		EngineCheckRule eos = rule("SUPPORT_END_DATE");
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 5, 5,
				"End-of-support date: 0 of 5 met, 5 justified; this check rests on justifications only",
				ReadinessVerbs.ASSESS_SUPPORT, List.of(), false), evaluated(eos, "PASS", 0, 5, 5));
	}

	@Test
	void aPassWithNothingToCheckIsAReviewRowWithNoVerb() {
		// a defensive input: the engine reports PASS only when its total is above 0
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 0, null,
				"End-of-support date: nothing on this SBOM to check", null, List.of(), false),
				evaluated(rule("SUPPORT_END_DATE"), "PASS", 0, 0, 0));
	}

	@Test
	void aPassWithNothingMetAndNothingJustifiedStopsAfterTheCount() {
		ReadinessRow r = evaluated(rule("SBOM_SUPPLIER"), "PASS", 0, 4, 0);
		assertEquals(ReadinessSeverity.REVIEW, r.severity());
		assertEquals("Supplier name: 0 of 4 met", r.text());
		assertEquals(null, r.justified());
		assertEquals(4, r.count());
	}

	@Test
	void aPassWithSomethingMetStaysAPass() {
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, 2,
				"End-of-support date: Pass - 2 justified", null, List.of(), false),
				evaluated(rule("SUPPORT_END_DATE"), "PASS", 3, 5, 2));
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
				"End-of-support date: Pass", null, List.of(), false), evaluated(rule("SUPPORT_END_DATE"), "PASS", 5, 5, 0));
	}

	@Test
	void failAndNotAssessedAreUnchanged() {
		EngineCheckRule eos = rule("SUPPORT_END_DATE");
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 0, 5,
				"End-of-support date: 0 of 5 not met, 5 justified", ReadinessVerbs.ASSESS_SUPPORT, List.of(), false),
				evaluated(eos, "FAIL", 0, 5, 5));
		assertEquals(new ReadinessRow("SUPPORT_END_DATE", ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 0, null,
				"End-of-support date: not assessed on this SBOM", ReadinessVerbs.ASSESS_SUPPORT, List.of(), false),
				evaluated(eos, "NOT_ASSESSED", 0, 0, 0));
	}

	@Test
	void everyEngineRowTakesTheSameMechanism() {
		assertEquals(10, EngineCheckRules.TABLE.size());
		for (EngineCheckRule r : EngineCheckRules.TABLE) {
			// FDAW-159 3.9: the hash row says what it counts in its own words; the mechanism is the same
			String what = EngineCheckRule.HASH_ENGINE_ID.equals(r.engineId()) ? " components have a hash" : " met";
			assertEquals(new ReadinessRow(r.id(), ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 5, 5,
					r.label() + ": 0 of 5" + what + ", 5 justified" + EngineCheckRule.REVIEW_JUSTIFIED_ONLY, r.verb(),
					List.of(), false), evaluated(r, "PASS", 0, 5, 5), r.id());
			// the rule's own severity stays MUST_FIX: a FAIL still blocks
			assertEquals(ReadinessSeverity.MUST_FIX, r.severity(), r.id());
		}
	}
}
