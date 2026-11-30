/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static io.reliza.service.readiness.EngineCheckRuleJustifiedOnlyTest.evaluated;
import static io.reliza.service.readiness.EngineCheckRuleJustifiedOnlyTest.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.service.readiness.rules.EngineCheckRule;

/**
 * FDAW-159 3.9, architecture test 16: on FDAW-161's REVIEW branch the hash row says how many components have a hash;
 * the end-of-support row keeps {@code met}, and a hash PASS with something present is unchanged.
 */
class EngineCheckRuleHashReviewTest {

	@Test
	void theHashEngineIdIsTheRowsOne() {
		assertEquals("fda.baseline.component-hash", EngineCheckRule.HASH_ENGINE_ID);
		assertEquals(EngineCheckRule.HASH_ENGINE_ID, rule("SBOM_HASH").engineId());
	}

	@Test
	void aHashPassWithNoHashPresentSaysSo() {
		assertEquals(new ReadinessRow("SBOM_HASH", ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 6, 6,
				"Component hash: 0 of 6 components have a hash, 6 justified; this check rests on justifications only",
				ReadinessVerbs.JUSTIFY_HASHES, List.of(), false), evaluated(rule("SBOM_HASH"), "PASS", 0, 6, 6));
	}

	@Test
	void withNothingJustifiedItStopsAfterHaveAHash() {
		assertEquals("Component hash: 0 of 4 components have a hash",
				evaluated(rule("SBOM_HASH"), "PASS", 0, 4, 0).text());
	}

	@Test
	void theEndOfSupportRowKeepsMet() {
		assertEquals("End-of-support date: 0 of 5 met, 5 justified; this check rests on justifications only",
				evaluated(rule("SUPPORT_END_DATE"), "PASS", 0, 5, 5).text());
	}

	@Test
	void aHashPassWithSomeHashesIsUnchanged() {
		assertEquals(new ReadinessRow("SBOM_HASH", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, 1,
				"Component hash: Pass - 1 justified", null, List.of(), false),
				evaluated(rule("SBOM_HASH"), "PASS", 2, 3, 1));
	}
}
