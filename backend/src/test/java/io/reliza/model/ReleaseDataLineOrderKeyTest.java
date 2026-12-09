/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Mutation-testing gap of the shape of a line order key (TPF-193, design 3.5.1): {@code ReleaseData.isLineOrderKey}
 * accepts exactly 200 characters of 0-9, a-f and -, and looks at every one of them, the first and the last too.
 */
class ReleaseDataLineOrderKeyTest {

	private static final String GOOD = "0".repeat(ReleaseData.LINE_ORDER_LENGTH);

	private static String with(int index, char c) {
		StringBuilder b = new StringBuilder(GOOD);
		b.setCharAt(index, c);
		return b.toString();
	}

	@Test
	void theKeyIsTwoHundredCharactersOfHexDigitsAndDashes() {
		assertEquals(200, ReleaseData.LINE_ORDER_LENGTH);
		assertTrue(ReleaseData.isLineOrderKey(GOOD));
		for (char c : "0123456789abcdef-".toCharArray()) {
			assertTrue(ReleaseData.isLineOrderKey(with(0, c)), "first " + c);
			assertTrue(ReleaseData.isLineOrderKey(with(199, c)), "last " + c);
		}
	}

	@Test
	void everyPositionIsLookedAt() {
		for (char bad : new char[] { 'g', 'A', '/', ':', '`', ' ', '_' }) {
			for (int i = 0; i < ReleaseData.LINE_ORDER_LENGTH; i++) {
				assertFalse(ReleaseData.isLineOrderKey(with(i, bad)), "'" + bad + "' at " + i);
			}
		}
	}

	@Test
	void nullAndTheWrongLengthAreNotKeys() {
		assertFalse(ReleaseData.isLineOrderKey(null));
		assertFalse(ReleaseData.isLineOrderKey(""));
		assertFalse(ReleaseData.isLineOrderKey(GOOD.substring(1)));
		assertFalse(ReleaseData.isLineOrderKey(GOOD + "0"));
	}
}
