/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.exceptions.RelizaException;

/**
 * FDAW-74 row 1 (3.2, REQ-87, REQ-109): the displayed version's normalization and stored-value check, the
 * character rule and the credential rule (rule 5), each compared whole.
 */
class DisplayedVersionTest {

	static final String V1 = "GV-2.4.1 (Build 118)";
	static final String V2 = "GV-2.4.2";
	static final String SP = "R&D <b>\"5\"</b> =1+1, 'x'; \u00fc";
	static final String F1 = "=1+1";
	static final String CRED = "fw https://u:p@h.example/x";
	static final String TOK = "fw https://h.example/x?token=abc";
	static final String ENC = "fw https%3A%2F%2Fh.example%2Fx%3Fsig%3Dv";
	static final String URL = "GV-2.4.1 (https://h.example/fw)";
	static final String NOSCHEME = "fw u:p@h.example";
	static final String PCT = "GV 50% token=abc";
	static final String MAX = "9".repeat(128);
	static final String OVER = "9".repeat(129);

	static final String TOO_LONG = "The displayed version is longer than 128 characters";
	static final String BAD_CHARACTER = "The displayed version contains a character that is not allowed: "
			+ "line breaks, tabs, control and formatting characters are not accepted";
	static final String NOT_NORMALIZED = "The displayed version is stored empty or with surrounding spaces";
	static final String CREDENTIAL = "The displayed version holds a URL with a user name and password, or a "
			+ "token or signature in its query: enter the version without it";

	private static String refusal(String input) {
		return assertThrows(RelizaException.class, () -> DisplayedVersion.normalize(input), input).getMessage();
	}

	@Test
	void theFourSentencesAreAsDesigned() {
		assertEquals(TOO_LONG, DisplayedVersion.TOO_LONG);
		assertEquals(BAD_CHARACTER, DisplayedVersion.BAD_CHARACTER);
		assertEquals(NOT_NORMALIZED, DisplayedVersion.NOT_NORMALIZED);
		assertEquals(CREDENTIAL, DisplayedVersion.CREDENTIAL);
		assertEquals(128, DisplayedVersion.MAX_LENGTH);
		assertEquals("reliza:displayedVersion", DisplayedVersion.PROPERTY);
		assertEquals("Displayed version", DisplayedVersion.DOCUMENT_LABEL);
		assertEquals("Shown on the device as ", DisplayedVersion.STATEMENT_PREFIX);
	}

	@Test
	void normalizeAcceptsAndStrips() throws RelizaException {
		assertNull(DisplayedVersion.normalize(null));
		assertNull(DisplayedVersion.normalize(""));
		assertNull(DisplayedVersion.normalize("   "));
		assertEquals(V2, DisplayedVersion.normalize("  GV-2.4.2 "));
		assertEquals(V1, DisplayedVersion.normalize(V1));
		assertEquals(SP, DisplayedVersion.normalize(SP));
		assertEquals(F1, DisplayedVersion.normalize(F1));
		assertEquals(MAX, DisplayedVersion.normalize(MAX));
		assertEquals(MAX, DisplayedVersion.normalize(" " + MAX + " "));
		// the control of the no-break space cell: the plain space is accepted
		assertEquals("GV 2", DisplayedVersion.normalize("GV 2"));
	}

	@Test
	void normalizeRefusesTooLong() {
		assertEquals(TOO_LONG, refusal(OVER));
		assertEquals(TOO_LONG, refusal("9".repeat(513)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "GV\n2", "GV\t2", "GV\u00A02", "GV\u202E2", "GV\u200B2", "GV\uD8002", "GV\u03782" })
	void normalizeRefusesABadCharacter(String input) {
		assertEquals(BAD_CHARACTER, refusal(input));
	}

	@Test
	void problemOfReadsAStoredValue() {
		assertNull(DisplayedVersion.problemOf(null));
		assertNull(DisplayedVersion.problemOf(V1));
		assertNull(DisplayedVersion.problemOf(MAX));
		assertEquals(NOT_NORMALIZED, DisplayedVersion.problemOf(""));
		assertEquals(NOT_NORMALIZED, DisplayedVersion.problemOf(" GV"));
		assertEquals(NOT_NORMALIZED, DisplayedVersion.problemOf("GV "));
		assertEquals(TOO_LONG, DisplayedVersion.problemOf(OVER));
		assertEquals(BAD_CHARACTER, DisplayedVersion.problemOf("GV\n2"));
	}

	@ParameterizedTest
	@ValueSource(strings = { CRED, TOK, ENC })
	void normalizeRefusesACredentialWithoutEchoingIt(String input) {
		String message = refusal(input);
		assertEquals(CREDENTIAL, message);
		assertFalse(message.contains("h.example"));
	}

	@Test
	void ruleFiveAcceptsWhatTheTestDoesNotCatch() throws RelizaException {
		assertEquals(URL, DisplayedVersion.normalize(URL));
		assertEquals(NOSCHEME, DisplayedVersion.normalize(NOSCHEME));
		assertEquals(PCT, DisplayedVersion.normalize(PCT));
	}

	@Test
	void problemOfAppliesRuleFive() {
		assertEquals(CREDENTIAL, DisplayedVersion.problemOf(CRED));
		assertEquals(CREDENTIAL, DisplayedVersion.problemOf(TOK));
		assertNull(DisplayedVersion.problemOf(URL));
	}

	@Test
	void lengthIsAskedBeforeTheCredential() {
		String longCred = CRED + "9".repeat(129 - CRED.length());
		assertEquals(129, longCred.length());
		assertEquals(TOO_LONG, refusal(longCred));
	}
}
