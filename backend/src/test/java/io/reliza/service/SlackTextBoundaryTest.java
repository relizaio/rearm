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
 * TPF-214 mutation round: the edges of the Slack builder {@link SlackText} and of the mrkdwn cut
 * {@link SlackBlockKitFormatter#capMrkdwn}: the order of the steps, the limit of each entry, the rendering of fixed
 * text and of a URL, and each bound of the three steps of the cut from both sides.
 */
class SlackTextBoundaryTest {

	private static final String TARGET = "https://rearm.test/release/show/11111111-1111-1111-1111-111111111111";

	// ---------- the builder ----------

	@Test
	void fixedTextIsNeverEncodedInEitherRendering() {
		String date = "<!date^1700000000^{date_short_pretty} {time}|2026-11-22T10:00:00Z>";
		SlackText t = new SlackText().fixed(date).fixed(" a -> b & c");
		assertEquals(date + " a -> b & c", t.plain());
		assertEquals(date + " a -> b & c", t.mrkdwn());
	}

	@Test
	void aUrlTokenHoldsTheEncodedTargetAndThePlainRenderingTheUrlAsTyped() {
		SlackText t = new SlackText().url("https://x.test/a b|c?q=1&r=2");
		assertEquals("<https://x.test/a%20b%7Cc?q=1&r=2>", t.mrkdwn(), "the ReARM-written token, & as it is in a URL");
		assertEquals("https://x.test/a b|c?q=1&r=2", t.plain(), "typed, nothing encoded");
		SlackText plain = new SlackText().url("https://x.test/?a=1&b=2<3");
		assertEquals("https://x.test/?a=1&b=2<3", plain.plain());
	}

	@Test
	void aUrlThatMayNotBeLinkedIsCutAtTheValueLimitAndEncoded() {
		String url = "javascript:" + "a".repeat(400);
		assertEquals(url.substring(0, 300), new SlackText().url(url).mrkdwn());
		assertEquals(url.substring(0, 300), new SlackText().url(url).plain());
		assertEquals("javascript:a&amp;b", new SlackText().url("javascript:a&b").mrkdwn());
		assertEquals("javascript:a b", new SlackText().url("javascript:a\nb").mrkdwn(), "one line");
	}

	@Test
	void aLinkLabelIsCutAtTheLimitOfItsEntry() {
		String label = "x".repeat(400);
		assertEquals("<" + TARGET + "|" + "x".repeat(300) + ">", new SlackText().link(TARGET, label).mrkdwn());
		assertEquals("<" + TARGET + "|" + "x".repeat(400) + ">", new SlackText().link(TARGET, label, 500).mrkdwn());
		assertEquals("<" + TARGET + "|" + "x".repeat(100) + ">", new SlackText().link(TARGET, label, 100).mrkdwn());
		assertEquals("x".repeat(100), new SlackText().link(TARGET, label, 100).plain());
		assertEquals("x".repeat(300), new SlackText().link(null, label).mrkdwn(), "no token: the label as a value");
		assertEquals("a b", new SlackText().link(null, "a\r\nb").mrkdwn(), "one line");
		assertEquals("<" + TARGET + "|a b>", new SlackText().link(TARGET, "a\r\nb").mrkdwn(), "one line in a token");
	}

	@Test
	void aValueIsMadeOneLineBeforeItIsCut() {
		String v = "a\r\n".repeat(200);
		assertEquals("a ".repeat(150), new SlackText().value(v, 300).plain());
		assertEquals("a ".repeat(150), new SlackText().value(v, 300).mrkdwn());
		assertEquals("a ".repeat(150), new SlackText().link(null, v, 300).mrkdwn());
	}

	@Test
	void aBodyHasItsLinesFixedBeforeItIsCutAndIsCutAtItsLimit() {
		String raw = "ab\r\n".repeat(1000);
		String expected = "ab\n".repeat(966) + "ab";
		assertEquals(2900, expected.length());
		assertEquals(expected, new SlackText().body(raw, 2900).plain());
		assertEquals(expected, new SlackText().body(raw, CardText.MAX_BODY).mrkdwn());
		assertEquals("x".repeat(100), new SlackText().body("x".repeat(500), 100).plain());
		assertEquals("x".repeat(2900), new SlackText().body("x".repeat(3000), CardText.MAX_BODY).plain());
	}

	@Test
	void aValueUsesTheValueLimitUnlessGivenAnother() {
		assertEquals("y".repeat(300), new SlackText().value("y".repeat(700)).plain());
		assertEquals("y".repeat(600), new SlackText().value("y".repeat(700), CardText.MAX_HEADLINE).plain());
		assertEquals("y".repeat(200), new SlackText().value("y".repeat(700), CardText.MAX_COMMIT_MESSAGE).plain());
	}

	// ---------- capMrkdwn ----------

	@Test
	void aTextNotLongerThanTheLimitIsReturnedAsItIsWhateverItEndsWith() {
		assertNull(assertDoesNotThrow(() -> SlackBlockKitFormatter.capMrkdwn(null, 3000)));
		String endsInEntityStart = "x".repeat(2998) + "&a";
		assertSame(endsInEntityStart, SlackBlockKitFormatter.capMrkdwn(endsInEntityStart, 3000));
		String endsInLessThan = "x".repeat(2999) + "<";
		assertSame(endsInLessThan, SlackBlockKitFormatter.capMrkdwn(endsInLessThan, 3000));
	}

	@Test
	void aTextOneCharacterOverTheLimitIsCut() {
		assertEquals("x".repeat(3000), SlackBlockKitFormatter.capMrkdwn("x".repeat(3001), 3000));
		assertEquals("x".repeat(2999), SlackBlockKitFormatter.capMrkdwn("x".repeat(2999) + "<y", 3000),
				"one over, ending in an opened token");
	}

	@Test
	void theCutGoesBackToBeforeTheLastOpenTokenAndNotTheFirst() {
		String s = "<https://a|b>y<https://c|d>zz";
		assertEquals("<https://a|b>y", SlackBlockKitFormatter.capMrkdwn(s, 20), "a whole token before an open one stays");
		assertEquals("<https://a|b>y<https://c|d>", SlackBlockKitFormatter.capMrkdwn(s, 27), "both whole");
		assertEquals("<https://a|b>y", SlackBlockKitFormatter.capMrkdwn(s, 26), "the second token is one short");
	}

	@Test
	void aTokenOpenedAtTheStartIsDropped() {
		assertEquals("", SlackBlockKitFormatter.capMrkdwn("<https://a|b>zz", 5));
		assertEquals("", SlackBlockKitFormatter.capMrkdwn("<https://a|b>zz", 1));
		assertEquals("<https://a|b>", SlackBlockKitFormatter.capMrkdwn("<https://a|b>zz", 13));
	}

	@Test
	void theCutGoesBackToBeforeTheLastEntityStartAndNotTheFirst() {
		assertEquals("&amp;x", SlackBlockKitFormatter.capMrkdwn("&amp;x&amZZZ", 9), "an earlier whole entity stays");
		assertEquals("", SlackBlockKitFormatter.capMrkdwn("&amp;ab", 3), "an entity opened at the start is dropped");
		assertEquals("", SlackBlockKitFormatter.capMrkdwn("&amp;ab", 1));
		assertEquals("&amp;", SlackBlockKitFormatter.capMrkdwn("&amp;ab", 5));
	}

	@Test
	void anAmpersandIsOnlyAnEntityStartInTheLastFourCharacters() {
		assertEquals("ab&cdef", SlackBlockKitFormatter.capMrkdwn("ab&cdefzz", 7), "the 5th from the end is no start");
		assertEquals("ab", SlackBlockKitFormatter.capMrkdwn("ab&cdefzz", 6), "the 4th from the end is a start");
		assertEquals("a&bcdefg", SlackBlockKitFormatter.capMrkdwn("a&bcdefghij", 8), "far from the end: kept");
	}

	@Test
	void onlyAmpersandAndAngleBracketsAreEncodedAndNothingElseOfAValueChanges() {
		String v = "a_b_ ~c~ `d` @e !f #g 'h' \"i\" [j](k) {l} |m| \\n *o* :p: \u00E9 \u202E";
		assertEquals(v, new SlackText().value(v).mrkdwn());
		assertEquals(v, new SlackText().value(v).plain());
		assertEquals(v, new SlackText().body(v, 100).mrkdwn());
		assertEquals(v, new SlackText().link(null, v).mrkdwn());
		assertEquals("<" + TARGET + "|" + v + ">", new SlackText().link(TARGET, v).mrkdwn());
		assertEquals("&amp;lt;", new SlackText().value("&lt;").mrkdwn(), "an entity typed by a member is encoded once");
		assertEquals("&amp;amp;", new SlackText().value("&amp;").mrkdwn());
	}
}
