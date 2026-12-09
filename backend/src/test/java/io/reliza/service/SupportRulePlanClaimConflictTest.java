/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-161 3.4 item 4, architecture test 6a: a SUPPORT winner stored with the contradicting pair gives no step, over
 * an absent row, over a rule-owned row of another rule and over a row it wrote itself; the same winner with another
 * reason gives the write step as before.
 */
class SupportRulePlanClaimConflictTest {

	static SbomOverlayRule rule(JustifiedUnknownReason reason) {
		SbomOverlayRule r = new SbomOverlayRule();
		r.setUuid(UUID.randomUUID());
		r.setName("npm community");
		r.setField(OverlayRuleField.SUPPORT);
		r.setVersion(1);
		r.setValueChangedDate(ZonedDateTime.parse("2026-11-20T00:00:00Z"));
		// built directly, as a rule stored before the save refused the pair
		r.setValueSpec(OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null, reason, null));
		return r;
	}

	static SupportData ruleRow(SbomOverlayRule writer, LevelOfSupport level) {
		return new SupportData(level, SupportState.ATTESTED, null, SupportSource.RULE, "2026-11-01T00:00:00Z", null,
				null, Map.of(), Map.of(), null,
				new OverlayRuleRef(OverlayRuleField.SUPPORT, writer.getUuid(), writer.getVersion(), writer.getName()));
	}

	@Test
	void aPairWinnerGivesNoStep() {
		SbomOverlayRule pair = rule(JustifiedUnknownReason.COMMUNITY_PROJECT);
		assertTrue(SupportRulePlan.contradicts(pair));
		assertNull(SupportRulePlan.plan(null, pair), "absent row");
		assertNull(SupportRulePlan.plan(ruleRow(rule(JustifiedUnknownReason.SUPPLIER_PUBLISHES_NO_DATE),
				LevelOfSupport.ACTIVELY_MAINTAINED), pair), "a row of another rule");
		assertNull(SupportRulePlan.plan(ruleRow(pair, LevelOfSupport.ACTIVELY_MAINTAINED), pair), "its own row");
	}

	@Test
	void anotherReasonWritesAsBefore() {
		SbomOverlayRule ok = rule(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT);
		assertFalse(SupportRulePlan.contradicts(ok));
		assertFalse(SupportRulePlan.contradicts(null));
		SupportRulePlan.Step step = SupportRulePlan.plan(null, ok);
		assertNotNull(step);
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, step.request().levelOfSupport());
		assertEquals(JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, step.request().endOfSupportUnknown().code());
		assertEquals(ok.getUuid(), step.rule().rule());
	}
}
