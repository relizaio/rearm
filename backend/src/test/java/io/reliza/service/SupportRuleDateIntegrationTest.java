/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportState;

/**
 * FDAW-20 row 21 (REQ-15), the date (F-11, 3.9 items 5 and 10): a rule-written row's {@code assessedAt} is the
 * rule's {@code valueChangedDate} in its {@code utcInstant} form, which a drain, a rename or a status change never
 * moves and a value change does.
 */
class SupportRuleDateIntegrationTest extends SupportRuleTestBase {

	@Test
	void theRowIsDatedWhenAPersonLastStatedTheRulesValue() {
		String k = key("npm");
		UUID c = component(k);
		SbomOverlayRule s = supportRule("s", typeMatcher("npm"), withUnknown(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		valueChangedAt(s, AT);
		drainUntilApplied(s);
		SupportData sd = supportOf(c);
		assertEquals(AT, sd.assessedAt(), "not the drain's instant");
		assertEquals(AT, sd.endOfSupportUnknown().assertedAt(), "the rule's unknown is dated the same");

		rename(s, "s renamed");
		drainUntilApplied(s);
		sd = supportOf(c);
		assertEquals(2, sd.rule().version(), "a rename writes the row (a new rule version)");
		assertEquals(AT, sd.assessedAt(), "and re-dates nothing");

		disable(s);
		drainUntilApplied(s);
		SupportData withdrawn = supportOf(c);
		assertEquals(SupportState.WITHDRAWN, withdrawn.state());
		assertEquals(AT, withdrawn.assessedAt(), "the withdrawal keeps the date");
		enable(s);
		drainUntilApplied(s);
		sd = supportOf(c);
		assertEquals(SupportState.ATTESTED, sd.state());
		assertEquals(AT, sd.assessedAt(), "a re-enable re-dates nothing");

		edit(s, OverlayRuleValue.support(LevelOfSupport.NO_LONGER_MAINTAINED, "upstream stopped",
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null));
		drainUntilApplied(s);
		String expected = reloaded(s).getValueChangedDate().toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
		assertEquals(expected, supportOf(c).assessedAt(), "a level change re-dates the row");
		assertNotEquals(AT, supportOf(c).assessedAt());
	}
}
