/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * TPF-214 T-365, T-366, T-367: the shared text rules of the chat cards, {@link CardText}.
 */
class CardTextTest {

	private static final String SMILE = new String(Character.toChars(0x1F600));

	// ---------- T-365: oneLine and lines ----------

	@Test
	void oneLineTurnsEachBreakingCharacterIntoOneSpace() {
		for (String c : new String[] { "\r", "\n", "\r\n", "\t", "\u0000", "\u0085", "\u2028", "\u2029" }) {
			assertEquals("a b", CardText.oneLine("a" + c + "b"), "for U+" + Integer.toHexString(c.charAt(0)));
		}
	}

	@Test
	void oneLineTurnsARunIntoOneSpaceAndLeavesTheRestAlone() {
		assertEquals("a b", CardText.oneLine("a\r\n\t\u2028\u0000b"));
		assertEquals(" a b ", CardText.oneLine("\na\n\nb\n"), "no trim");
		assertEquals("", CardText.oneLine(null));
		String plain = "my_service *bold* [x](y) <!here> " + SMILE + " \u202Eabc";
		assertEquals(plain, CardText.oneLine(plain));
	}

	@Test
	void linesKeepLineFeedsAndCollapseLongRuns() {
		assertEquals("a\nb", CardText.lines("a\r\nb"));
		assertEquals("a\nb", CardText.lines("a\rb"));
		assertEquals("a\nb", CardText.lines("a\u2028b"));
		assertEquals("a\nb", CardText.lines("a\u2029b"));
		assertEquals("a b", CardText.lines("a\tb"));
		assertEquals("a b", CardText.lines("a\u0000b"));
		assertEquals("a\n\nb", CardText.lines("a\n\n\n\n\nb"), "five LF give two");
		assertEquals("a\n\nb", CardText.lines("a\n\nb"), "two stay two");
		assertEquals("a\n\nb", CardText.lines("a\r\n\r\n\r\nb"));
		assertEquals("", CardText.lines(null));
		assertEquals("plain text", CardText.lines("plain text"));
	}

	// ---------- T-366: cut and cutChars ----------

	@Test
	void cutCountsCodePoints() {
		String v = SMILE.repeat(301);
		String c = CardText.cut(v, 300);
		assertEquals(300, c.codePointCount(0, c.length()));
		assertEquals(600, c.length());
		assertTrue(v.startsWith(c));
		String atLimit = SMILE.repeat(300);
		assertSame(atLimit, CardText.cut(atLimit, 300));
		assertNull(CardText.cut(null, 300));
		assertEquals("abc", CardText.cut("abcdef", 3));
	}

	@Test
	void theUpstreamCutIsTheSharedCutAtItsLimit() {
		String v = SMILE.repeat(150);
		assertEquals(CardText.cut(v, UpstreamAlertRenderSupport.MAX_VALUE_CODE_POINTS), UpstreamAlertRenderSupport.cut(v));
		assertEquals(200, UpstreamAlertRenderSupport.cut(v).length());
		assertNull(UpstreamAlertRenderSupport.cut(null));
	}

	@Test
	void cutCharsCountsUtf16CharactersAndNeverEndsInHalfAPair() {
		String pairs = CardText.cutChars(SMILE.repeat(200), 150);
		assertEquals(150, pairs.length());
		assertEquals(SMILE.repeat(75), pairs, "75 whole pairs");

		String odd = CardText.cutChars("a" + SMILE.repeat(200), 150);
		assertEquals(149, odd.length());
		assertEquals("a" + SMILE.repeat(74), odd, "a and 74 whole pairs");
		assertFalse(Character.isHighSurrogate(odd.charAt(odd.length() - 1)), "no lone surrogate");

		assertEquals("A".repeat(150), CardText.cutChars("A".repeat(160), 150));
		String exact = "B".repeat(150);
		assertSame(exact, CardText.cutChars(exact, 150));
		assertNull(CardText.cutChars(null, 150));
	}

	// ---------- T-367: linkTarget ----------

	@Test
	void linkTargetLeavesReArmUrlsAlone() {
		UUID u = UUID.randomUUID();
		String release = "https://rearm.test/release/show/" + u;
		assertEquals(release, CardText.linkTarget(release));
		String board = "https://rearm.test/agentBoards?tab=boards&board=" + u;
		assertEquals(board, CardText.linkTarget(board));
		assertEquals("HTTPS://X.test/a%20b", CardText.linkTarget("HTTPS://X.test/a%20b"));
		assertEquals("http://x.test/", CardText.linkTarget("http://x.test/"));
	}

	@Test
	void linkTargetPercentEncodesTheDelimiters() {
		assertEquals("https://x.test/%20%22%3C%3E%7C%5C%5E%60%7B%7D%28%29%5B%5D/end",
				CardText.linkTarget("https://x.test/ \"<>|\\^`{}()[]/end"));
	}

	@Test
	void linkTargetRefusesWhatMayNotBeLinked() {
		for (String u : new String[] { null, "", "   ", "javascript:alert(1)", "ftp://x", "data:text/html,x", "//x.test",
				"https://x.test/a\nb", "https://x.test/a\u0000b", "https://x.test/a\u2028b", "https://x.test/a\u2029b" }) {
			assertNull(CardText.linkTarget(u), String.valueOf(u));
		}
	}
}
