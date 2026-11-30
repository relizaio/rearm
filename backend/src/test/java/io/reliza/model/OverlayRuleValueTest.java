/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** FDAW-20 row 4 (REQ-3), the C2a cells: a SUPPLIER rule's value passes FDAW-15's supplier rule. */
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
