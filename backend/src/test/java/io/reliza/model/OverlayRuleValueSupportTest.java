/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * FDAW-20 row 4 (REQ-3), the C2c cells (3.9 item 2): a SUPPORT rule's value holds a level, the basis a negative
 * level needs and an optional end-of-support unknown, and nothing of another field.
 */
class OverlayRuleValueSupportTest {

	private static String refusal(OverlayRuleValue v, OverlayRuleField field) {
		return assertThrows(IllegalArgumentException.class, () -> v.validatedFor(field)).getMessage();
	}

	private static OverlayRuleValue support(LevelOfSupport level, String justification) {
		return OverlayRuleValue.support(level, justification, null, null);
	}

	@Test
	void aSupportRuleNeedsALevel() {
		assertEquals("a SUPPORT rule needs a levelOfSupport", refusal(support(null, "j"), OverlayRuleField.SUPPORT));
	}

	@Test
	void aNegativeLevelWithoutABasisIsRefused() {
		assertEquals("a SUPPORT rule with levelOfSupport NO_LONGER_MAINTAINED needs a justification",
				refusal(support(LevelOfSupport.NO_LONGER_MAINTAINED, null), OverlayRuleField.SUPPORT));
		assertEquals("a SUPPORT rule with levelOfSupport ABANDONED needs a justification",
				refusal(support(LevelOfSupport.ABANDONED, "   "), OverlayRuleField.SUPPORT));
	}

	@Test
	void activelyMaintainedNeedsNoBasisAndKeepsOneWhenGiven() {
		OverlayRuleValue none = support(LevelOfSupport.ACTIVELY_MAINTAINED, null).validatedFor(OverlayRuleField.SUPPORT);
		assertNull(none.justification());
		assertEquals(LevelOfSupport.ACTIVELY_MAINTAINED, none.levelOfSupport());
		assertNull(support(LevelOfSupport.ACTIVELY_MAINTAINED, "  ").validatedFor(OverlayRuleField.SUPPORT)
				.justification(), "a blank optional basis is stored as absent");
		assertEquals("upstream releases monthly", support(LevelOfSupport.ACTIVELY_MAINTAINED,
				" upstream releases monthly ").validatedFor(OverlayRuleField.SUPPORT).justification());
	}

	@Test
	void aBasisOverTheBoundIsRefusedWithTheBoundText() {
		assertEquals("justification is longer than 2048 characters",
				refusal(support(LevelOfSupport.ABANDONED, "j".repeat(2049)), OverlayRuleField.SUPPORT));
	}

	@Test
	void theUnknownIsValidatedAsAPersonsWriteValidatesIt() {
		assertEquals("justified unknown: the code OTHER needs a text", refusal(OverlayRuleValue.support(
				LevelOfSupport.ACTIVELY_MAINTAINED, null, JustifiedUnknownReason.OTHER, null), OverlayRuleField.SUPPORT));
		assertTrue(refusal(OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null,
				JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH, null), OverlayRuleField.SUPPORT)
				.startsWith("justified unknown: the code DISTRIBUTION_PUBLISHES_NO_HASH is not accepted for END_OF_SUPPORT"));
		OverlayRuleValue other = OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null,
				JustifiedUnknownReason.OTHER, " vendor gave no date ").validatedFor(OverlayRuleField.SUPPORT);
		assertEquals(JustifiedUnknownReason.OTHER, other.endOfSupportUnknown());
		assertEquals("vendor gave no date", other.endOfSupportUnknownText());
	}

	@Test
	void aMemberOfAnotherFieldIsRefusedWithThatFieldsText() {
		assertEquals("a SUPPLIER rule sets supplier and nothing else", refusal(new OverlayRuleValue("Acme",
				null, "j", null, null), OverlayRuleField.SUPPLIER));
		assertEquals("a SUPPLIER rule sets supplier and nothing else", refusal(new OverlayRuleValue("Acme",
				LevelOfSupport.ABANDONED, null, null, null), OverlayRuleField.SUPPLIER));
		assertEquals("a SUPPORT rule sets levelOfSupport, a justification and an optional end-of-support unknown"
				+ " and nothing else", refusal(new OverlayRuleValue("Acme", LevelOfSupport.ACTIVELY_MAINTAINED, null,
						null, null), OverlayRuleField.SUPPORT));
	}

	@Test
	void aSupplierRuleCarryingOnlyAnUnknownCodeOrOnlyAnUnknownTextIsRefused() {
		assertEquals("a SUPPLIER rule sets supplier and nothing else", refusal(new OverlayRuleValue("Acme", null, null,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT, null), OverlayRuleField.SUPPLIER));
		assertEquals("a SUPPLIER rule sets supplier and nothing else", refusal(new OverlayRuleValue("Acme", null, null,
				null, "vendor gave no date"), OverlayRuleField.SUPPLIER));
	}

	@Test
	void anUnknownTextWithoutACodeIsRefused() {
		assertTrue(refusal(OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null, null,
				"vendor gave no date"), OverlayRuleField.SUPPORT)
				.startsWith("justified unknown: the code null is not accepted for END_OF_SUPPORT"));
	}
}
