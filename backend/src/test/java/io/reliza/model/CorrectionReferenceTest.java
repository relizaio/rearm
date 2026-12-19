/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * FDAW-227 T-9: {@link CorrectionReference#validated}: null and blank clear, a value is stripped and kept, and a value
 * over 512 characters, with a line break, a control or FORMAT character, or a URL credential is refused with a message
 * that never holds the value (THREAT_MODEL threat 6).
 */
class CorrectionReferenceTest {

	private static void refused(String value, String message) {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> CorrectionReference.validated(value));
		assertEquals(message, e.getMessage());
		assertFalse(e.getMessage().contains(value.strip()), e.getMessage());
	}

	@Test
	void nullAndBlankClear() {
		assertNull(CorrectionReference.validated(null));
		assertNull(CorrectionReference.validated(""));
		assertNull(CorrectionReference.validated("  "));
	}

	@Test
	void aValueIsStrippedAndKept() {
		assertEquals("CAPA-2026-014", CorrectionReference.validated("CAPA-2026-014"));
		assertEquals("CAPA-2026-014", CorrectionReference.validated("  CAPA-2026-014 "));
		String max = "C".repeat(512);
		assertEquals(max, CorrectionReference.validated(max));
		assertEquals("https://tracker.example.org/CAPA-14", CorrectionReference.validated(
				"https://tracker.example.org/CAPA-14"));
	}

	@Test
	void refusalsNameTheFieldNeverTheValue() {
		refused("C".repeat(513), "correction reference is longer than 512 characters");
		refused("CAPA-2026-014\nsecond line", "correction reference holds a control character");
		refused("CAPA-2026-014\u0007", "correction reference holds a control character");
		refused("CAPA-\u200B2026-014", "correction reference holds a control character");
		refused("https://u:p@example.org/x", CorrectionReference.URL_CREDENTIAL);
		assertEquals(512, CorrectionReference.MAX_LENGTH);
	}
}
