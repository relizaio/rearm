/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * FDAW-161 3.4 item 4, architecture test 6a: a SUPPORT rule is refused at save with the contradicting pair, and
 * accepted with every pair that {@link SupportClaimConflict#contradicts} calls false.
 */
class OverlayRuleValueClaimConflictTest {

	@Test
	void thePairIsRefused() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null,
						JustifiedUnknownReason.COMMUNITY_PROJECT, null).validatedFor(OverlayRuleField.SUPPORT));
		assertEquals(SupportClaimConflict.RULE_REFUSED, e.getMessage());
	}

	@Test
	void everyOtherPairIsAccepted() {
		for (LevelOfSupport l : LevelOfSupport.values()) {
			for (JustifiedUnknownReason r : new JustifiedUnknownReason[] { JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT,
					JustifiedUnknownReason.COMMUNITY_PROJECT, JustifiedUnknownReason.SUPPLIER_PUBLISHES_NO_DATE, null }) {
				if (SupportClaimConflict.contradicts(l, r)) continue;
				OverlayRuleValue v = OverlayRuleValue.support(l, l.requiresJustification() ? "upstream archived" : null,
						r, null);
				assertEquals(r, v.validatedFor(OverlayRuleField.SUPPORT).endOfSupportUnknown(), l + " " + r);
			}
		}
		// OTHER needs its text
		OverlayRuleValue other = OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null,
				JustifiedUnknownReason.OTHER, "vendor contract under negotiation");
		assertEquals(JustifiedUnknownReason.OTHER, other.validatedFor(OverlayRuleField.SUPPORT).endOfSupportUnknown());
	}
}
