/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportClaimConflict;

/**
 * FDAW-161 3.4 item 4, architecture tests 6a (service) and 6b: a SUPPORT rule with actively maintained and the
 * end-of-support reason community project is refused at create and at update; a rule stored with the pair before
 * the refusal (written here through the repository) writes no support row, leaves an earlier rule's row as it is,
 * lets the page's other rows be written, is marked applied and is not retried.
 */
class SupportRuleClaimConflictIntegrationTest extends SupportRuleTestBase {

	static OverlayRuleValue pair() {
		return withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED, JustifiedUnknownReason.COMMUNITY_PROJECT, null);
	}

	@Test
	void createAndUpdateRefuseThePair() {
		long before = ruleRepository.count();
		IllegalArgumentException created = assertThrows(IllegalArgumentException.class,
				() -> supportRule("pair", typeMatcher("npm"), pair()));
		assertEquals(SupportClaimConflict.RULE_REFUSED, created.getMessage());
		assertEquals(before, ruleRepository.count(), "no rule stored");

		SbomOverlayRule ok = supportRule("ok", typeMatcher("npm"),
				withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED, JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		IllegalArgumentException updated = assertThrows(IllegalArgumentException.class, () -> edit(ok, pair()));
		assertEquals(SupportClaimConflict.RULE_REFUSED, updated.getMessage());
		SbomOverlayRule stored = reloaded(ok);
		assertEquals(1, stored.getVersion(), "the rule is not changed");
		assertEquals(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, stored.getValueSpec().endOfSupportUnknown());
	}

	@Test
	void aStoredPairRuleWritesNothingAndIsAppliedOnce() {
		String a = key("npm");
		String b = key("npm");
		String c = key("npm");
		UUID ac = component(a);
		UUID bc = component(b);
		UUID cc = component(c);
		// an earlier rule-owned support row of another rule on a
		SbomOverlayRule earlier = supportRule("earlier", nameMatcher("npm", null, a.substring("pkg:npm/".length(),
				a.indexOf('@'))), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
						JustifiedUnknownReason.SUPPLIER_PUBLISHES_NO_DATE, null));
		drainUntilApplied(earlier);
		Snapshot aBefore = snapshot(ac);

		SbomOverlayRule supplier = supplierRule("supplier", 0, typeMatcher("npm"), "RuleCo");
		// stored as a rule saved before FDAW-161: a valid value through the verb, then the pair through the repository
		SbomOverlayRule pairRule = ruleService.create(org.getUuid(), "pair", io.reliza.model.OverlayRuleField.SUPPORT, 5,
				typeMatcher("npm"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
						JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null), random());
		SbomOverlayRule raw = reloaded(pairRule);
		raw.setValueSpec(pair());
		ruleRepository.save(raw);
		assertTrue(SupportRulePlan.contradicts(reloaded(pairRule)));

		drainUntilApplied(supplier);
		drainUntilApplied(pairRule);
		for (String k : List.of(a, b, c)) {
			assertEquals("RuleCo", ruleRowOf(k).getRecordData().supplier(), "the page's other rows are written: " + k);
		}
		assertNull(supportRow(bc), "no support row from the pair rule");
		assertNull(supportRow(cc), "no support row from the pair rule");
		assertEquals(aBefore, snapshot(ac), "the earlier rule's row is left as it is");
		SbomOverlayRule applied = reloaded(pairRule);
		assertEquals(applied.getVersion(), applied.getAppliedVersion(), "marked applied");
		assertTrue(ruleRepository.findPendingByOrg(org.getUuid()).isEmpty(), "nothing pending");

		// a second drain finds nothing pending and changes nothing
		ruleService.drain();
		assertTrue(ruleRepository.findPendingByOrg(org.getUuid()).isEmpty());
		assertEquals(aBefore, snapshot(ac));
		assertNull(supportRow(bc));
	}

	@Test
	void theWarningNamesTheRuleAndTheKeyCount() {
		UUID r = new UUID(0L, 7L);
		assertEquals("Support rule pass left 3 key(s) as they are: rule " + r + " sets actively maintained with community"
				+ " project, no support commitment; edit the rule", SbomOverlayRuleService.conflictWarning(Map.of(r, 3)));
	}
}
