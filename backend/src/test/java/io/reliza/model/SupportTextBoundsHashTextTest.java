/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * FDAW-159 test 14: a hash justification's explanation is printed in the FDA package, so its bound
 * ({@link SupportTextBounds#boundedHashText}) also refuses a URL credential; the end-of-support text keeps
 * {@link SupportTextBounds#boundedUnknownText}, and a SUPPORT attestation or rule pass is not refused (F-1).
 */
class SupportTextBoundsHashTextTest {

	private static String refusal(String value) {
		return assertThrows(IllegalArgumentException.class, () -> SupportTextBounds.boundedHashText(value)).getMessage();
	}

	@Test
	void theRefusalTextIsPinned() {
		assertEquals("justified unknown: the text is longer than 512 characters, holds a control character or holds a URL "
				+ "credential", SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE);
	}

	@Test
	void aUrlCredentialIsRefusedAPlainUrlPasses() {
		assertEquals(SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE, refusal("see https://u:p@host/x"));
		assertEquals(SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE, refusal("see https://user@host/x"),
				"in an http(s) URL any userinfo is a credential");
		assertEquals("see https://example.com/advisory", SupportTextBounds.boundedHashText("  see https://example.com/advisory \n"));
	}

	@Test
	void lengthAndControlFailuresUseTheSameText() {
		assertEquals(SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE, refusal("x".repeat(513)));
		assertEquals(SupportTextBounds.HASH_TEXT_REFUSED_AT_WRITE, refusal("a\u202Eb"));
		assertEquals("x".repeat(512), SupportTextBounds.boundedHashText("x".repeat(512)));
	}

	@Test
	void nullAndBlankBecomeNull() {
		assertNull(SupportTextBounds.boundedHashText(null));
		assertNull(SupportTextBounds.boundedHashText(" \t\n "));
	}

	@Test
	void boundedUnknownTextIsUnchanged() {
		assertEquals("see https://user@host/x", SupportTextBounds.boundedUnknownText("see https://user@host/x"));
		assertEquals("see https://u:p@host/x", SupportTextBounds.boundedUnknownText("see https://u:p@host/x"));
		assertEquals(SupportTextBounds.UNKNOWN_TEXT_REFUSED,
				assertThrows(IllegalArgumentException.class, () -> SupportTextBounds.boundedUnknownText("x".repeat(513)))
						.getMessage());
	}

	@Test
	void anEndOfSupportUnknownTextWithAUrlUserinfoIsNotRefused() {
		SupportAttestationRequest r = new SupportAttestationRequest(null, null, null, null, null, null, null, null, null,
				null, null, new JustifiedUnknownInput(JustifiedUnknownReason.OTHER, "see https://user@host/x"), false);
		assertEquals("see https://user@host/x", SupportTextBounds.bounded(r).endOfSupportUnknown().text());
	}
}
