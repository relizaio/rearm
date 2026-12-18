/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * FDAW-20 row 4 (REQ-3), the C2a cells: a SUPPLIER rule's value passes FDAW-15's supplier rule; the C2b cells
 * (FDAW-59, REQ-9): a CLASSIFICATION rule sets a classification and nothing else, and no other field takes one.
 */
class OverlayRuleValueTest {

	private static String refusal(String supplier) {
		return assertThrows(IllegalArgumentException.class,
				() -> new OverlayRuleValue(supplier).validatedFor(OverlayRuleField.SUPPLIER)).getMessage();
	}

	@Test
	void aSupplierRuleNeedsASupplier() {
		assertEquals("supplier is required", refusal(null));
		assertEquals("supplier is required", refusal("  "));
	}

	@Test
	void aValueWithoutAFieldIsRefusedWithTheFieldText() {
		assertEquals("field is required", assertThrows(IllegalArgumentException.class,
				() -> new OverlayRuleValue("Acme").validatedFor(null)).getMessage());
	}

	private static String refusal(OverlayRuleValue v, OverlayRuleField field) {
		return assertThrows(IllegalArgumentException.class, () -> v.validatedFor(field)).getMessage();
	}

	@Test
	void aClassificationRuleWithoutAClassificationIsRefused() {
		assertEquals("a CLASSIFICATION rule needs a classification",
				refusal(OverlayRuleValue.classification(null), OverlayRuleField.CLASSIFICATION));
	}

	@Test
	void aClassificationRuleWithAnotherMemberIsRefused() {
		String text = "a CLASSIFICATION rule sets classification and nothing else";
		assertEquals(text, refusal(new OverlayRuleValue("Acme", null, null, null, null, ComponentClassification.DEV),
				OverlayRuleField.CLASSIFICATION));
		assertEquals(text, refusal(new OverlayRuleValue(null, LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null,
				ComponentClassification.DEV), OverlayRuleField.CLASSIFICATION));
		assertEquals(text, refusal(new OverlayRuleValue("Acme"), OverlayRuleField.CLASSIFICATION));
	}

	@Test
	void aSupplierOrSupportRuleWithAClassificationIsRefusedWithItsOwnText() {
		assertEquals("a SUPPLIER rule sets supplier and nothing else", refusal(new OverlayRuleValue("Acme", null, null,
				null, null, ComponentClassification.DEV), OverlayRuleField.SUPPLIER));
		assertEquals(OverlayRuleValue.SUPPORT_ONLY, refusal(new OverlayRuleValue(null, LevelOfSupport.ACTIVELY_MAINTAINED,
				null, null, null, ComponentClassification.RUNTIME), OverlayRuleField.SUPPORT));
	}

	@Test
	void aClassificationRuleValidatesToItsValueAndTheClassificationIsPartOfEquality() {
		assertEquals(OverlayRuleValue.classification(ComponentClassification.DEV),
				OverlayRuleValue.classification(ComponentClassification.DEV).validatedFor(OverlayRuleField.CLASSIFICATION));
		assertNotEquals(OverlayRuleValue.classification(ComponentClassification.DEV),
				OverlayRuleValue.classification(ComponentClassification.RUNTIME));
		assertNotEquals(new OverlayRuleValue("Acme"),
				new OverlayRuleValue("Acme", null, null, null, null, ComponentClassification.DEV));
	}

	@Test
	void aSupplierHoldingAnAddressOrAUrlCredentialIsRefusedWithTheSupplierContentText() {
		assertEquals("supplier holds an e-mail address or a URL credential", refusal("Acme <ops@acme.io>"));
		assertEquals("supplier holds an e-mail address or a URL credential", refusal("Acme https://u:p@h"));
	}

	@Test
	void aSupplierOverTheBoundIsRefused() {
		assertEquals("supplier is longer than 512 characters", refusal("s".repeat(513)));
	}

	@Test
	void aValidSupplierIsStripped() {
		assertEquals(new OverlayRuleValue("Acme"), new OverlayRuleValue(" Acme ").validatedFor(OverlayRuleField.SUPPLIER));
	}
}
