/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * TPF-214 mutation round: the edges of {@link CardText} that {@link CardTextTest} leaves open: a value that fits is
 * returned as it is on both sides of each limit, null in and null out for each rule, the scheme prefixes and a body
 * with separate runs of line breaks.
 */
class CardTextBoundaryTest {

	private static final String SMILE = new String(Character.toChars(0x1F600));

	@Test
	void cutKeepsAValueOfFewerCodePointsThanTheLimitEvenWhenItHasMoreCharacters() {
		String v = SMILE.repeat(200);
		assertEquals(400, v.length());
		assertSame(v, assertDoesNotThrow(() -> CardText.cut(v, 300)));
		assertSame(v, assertDoesNotThrow(() -> CardText.cut(v, 200)), "exactly at the limit");
		String cut = assertDoesNotThrow(() -> CardText.cut(v, 199));
		assertEquals(SMILE.repeat(199), cut, "one code point over the limit");
	}

	@Test
	void nullGoesInAndNullComesOutOfEachRuleThatTakesIt() {
		assertNull(assertDoesNotThrow(() -> CardText.cut(null, 300)));
		assertNull(assertDoesNotThrow(() -> CardText.cutChars(null, 150)));
		assertNull(assertDoesNotThrow(() -> CardText.linkTarget(null)));
		assertEquals("", assertDoesNotThrow(() -> CardText.oneLine(null)));
		assertEquals("", assertDoesNotThrow(() -> CardText.lines(null)));
	}

	@Test
	void cutCharsReturnsAValueOfExactlyTheLimitWhateverItEndsWith() {
		String endsInHighSurrogate = "ab\uD83D";
		assertEquals(3, endsInHighSurrogate.length());
		assertSame(endsInHighSurrogate, CardText.cutChars(endsInHighSurrogate, 3), "it fits, so it is not touched");
		String pair = "a" + SMILE;
		assertSame(pair, CardText.cutChars(pair, 3));
	}

	@Test
	void cutCharsCutsAValueOfOneCharacterOverTheLimit() {
		assertEquals("A".repeat(150), CardText.cutChars("A".repeat(151), 150));
		assertEquals("a" + SMILE, CardText.cutChars("a" + SMILE + "b", 3), "a whole pair at the limit stays");
		assertEquals("a", CardText.cutChars("a" + SMILE, 2), "half a pair at the limit goes");
	}

	@Test
	void cutCharsWithALimitOfZeroOrOneGivesNothingOfAPair() {
		assertEquals("", assertDoesNotThrow(() -> CardText.cutChars("abc", 0)));
		assertEquals("", assertDoesNotThrow(() -> CardText.cutChars(SMILE, 1)), "the high surrogate alone is not kept");
		assertEquals("a", assertDoesNotThrow(() -> CardText.cutChars("ab", 1)));
	}

	@Test
	void linesHandlesACarriageReturnAtTheEndAndRunsOfLineBreaksApart() {
		assertEquals("a\n", assertDoesNotThrow(() -> CardText.lines("a\r")));
		assertEquals("a\n", assertDoesNotThrow(() -> CardText.lines("a\r\n")));
		assertEquals("\n", assertDoesNotThrow(() -> CardText.lines("\r")));
		assertEquals("a\n\nb\n\nc", CardText.lines("a\n\nb\n\nc"), "each run counts from zero");
		assertEquals("a\n\nb\n\nc", CardText.lines("a\n\n\n\nb\r\n\r\n\r\nc"));
		assertEquals("a\nb\nc", CardText.lines("a\nb\nc"));
	}

	@Test
	void linkTargetRefusesASchemeThatIsNotFollowedByTwoSlashes() {
		for (String u : new String[] { "http:x", "https:x", "http:/x.test", "https:/x.test", "httpx://x.test",
				"httpsx://x.test", "http//x.test", "https//x.test", "http", "https", "htt://x.test", "xhttps://x.test", " https://x.test/", "\thttps://x.test/" }) {
			assertNull(CardText.linkTarget(u), u);
		}
		assertEquals("http://x", CardText.linkTarget("http://x"));
		assertEquals("https://x", CardText.linkTarget("https://x"));
		assertEquals("HtTpS://X", CardText.linkTarget("HtTpS://X"));
	}

	@Test
	void linkTargetLeavesUnicodeAndALongTargetAsTheyAre() {
		String unicode = "https://x.test/caf\u00E9/" + SMILE + "/\u4E2D?a=1&b=2%20c#frag/it's";
		assertEquals(unicode, CardText.linkTarget(unicode));
		String longTarget = "https://x.test/" + "a".repeat(5000);
		assertEquals(longTarget, CardText.linkTarget(longTarget), "a target is never cut");
		assertEquals("https://x.test/%25", CardText.linkTarget("https://x.test/%25"), "a percent sign is not encoded again");
		assertEquals("https://x.test/a&amp;b", CardText.linkTarget("https://x.test/a&amp;b"), "an ampersand is not encoded");
		assertNull(CardText.linkTarget(""));
		assertNull(CardText.linkTarget("\n"));
	}

	@Test
	void oneLineAndCutLeaveEmptyAndUnicodeValuesAlone() {
		assertEquals("", CardText.oneLine(""));
		assertEquals("", CardText.cut("", 300));
		assertEquals("", CardText.lines(""));
		String unicode = "caf\u00E9 \u4E2D " + SMILE + " \u202E \u00A0 \u200B";
		assertEquals(unicode, CardText.oneLine(unicode));
		assertEquals(unicode, CardText.lines(unicode));
		assertEquals(unicode, CardText.cut(unicode, 300));
	}
}
