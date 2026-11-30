/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.ES;
import static io.reliza.service.SlackCardTestSupport.HS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * TPF-214 T-368 and T-369: the Slack builder {@link SlackText} and the mrkdwn cut
 * {@link SlackBlockKitFormatter#capMrkdwn}.
 */
class SlackTextTest {

	private static final String TARGET = "https://rearm.test/release/show/11111111-1111-1111-1111-111111111111";
	private static final String SMILE = new String(Character.toChars(0x1F600));

	// ---------- T-368 ----------

	@Test
	void plainHoldsTheValueAsTypedAndMrkdwnHoldsItEncoded() {
		SlackText t = new SlackText().fixed("*Fixed:* ").value(HS).fixed(" ").link(TARGET, HS);
		assertEquals("*Fixed:* " + HS + " " + HS, t.plain(), "plain: the values as typed, no link token");
		assertEquals("*Fixed:* " + ES + " <" + TARGET + "|" + ES + ">", t.mrkdwn());
		assertFalse(t.mrkdwn().contains("&amp;amp;"));
	}

	@Test
	void urlAndLinkGiveATokenOnlyForALinkableTarget() {
		assertEquals("<https://tea.test/x>", new SlackText().url("https://tea.test/x").mrkdwn());
		assertEquals("https://tea.test/x", new SlackText().url("https://tea.test/x").plain());
		String refusedUrl = new SlackText().url("javascript:x").mrkdwn();
		String refusedLink = new SlackText().link("javascript:x", "label").mrkdwn();
		assertEquals("javascript:x", refusedUrl);
		assertEquals("label", refusedLink);
		assertFalse(refusedUrl.contains("<") || refusedUrl.contains(">"));
		assertFalse(refusedLink.contains("<") || refusedLink.contains(">"));
		assertEquals("label", new SlackText().link(null, "label").mrkdwn(), "no URL: the label as a value");
	}

	@Test
	void aValueIsCutBeforeItIsEncoded() {
		String m = new SlackText().value("&".repeat(400)).mrkdwn();
		assertEquals("&amp;".repeat(300), m);
		assertEquals("<<", new SlackText().value("<<<<", 2).plain());
		assertEquals("&lt;&lt;", new SlackText().value("<<<<", 2).mrkdwn());
	}

	@Test
	void aValueIsOneLineAndABodyKeepsItsLines() {
		SlackText t = new SlackText().value("main\n*Approval:* approved");
		assertEquals("main *Approval:* approved", t.mrkdwn());
		SlackText b = new SlackText().body("a<\n\n\n\nb", 100);
		assertEquals("a&lt;\n\nb", b.mrkdwn());
		assertEquals("a<\n\nb", b.plain());
	}

	@Test
	void joinPutsAFixedSeparatorBetweenParts() {
		SlackText j = SlackText.join(", ", List.of(new SlackText().value("<a>"), new SlackText().value("b&")));
		assertEquals("&lt;a&gt;, b&amp;", j.mrkdwn());
		assertEquals("<a>, b&", j.plain());
		assertEquals("", SlackText.join(", ", List.of()).mrkdwn());
	}

	@Test
	void nullValuesAreEmpty() {
		SlackText t = new SlackText().fixed(null).value(null).body(null, 10).link(null, null).url(null);
		assertEquals("", t.plain());
		assertEquals("", t.mrkdwn());
	}

	// ---------- T-369: capMrkdwn ----------

	@Test
	void aShortTextIsUnchanged() {
		String s = "x".repeat(3000);
		assertSame(s, SlackBlockKitFormatter.capMrkdwn(s, 3000));
		assertEquals("abc", SlackBlockKitFormatter.capMrkdwn("abc", 3000));
	}

	@Test
	void theCutNeverEndsInsideAnEntity() {
		for (int offset = 1; offset <= 4; offset++) {
			String prefix = "x".repeat(3000 - offset);
			String s = prefix + "&amp;" + "y".repeat(10);
			assertCut(s, prefix);
		}
		for (int offset = 1; offset <= 3; offset++) {
			String prefix = "x".repeat(3000 - offset);
			assertCut(prefix + "&lt;" + "y".repeat(10), prefix);
		}
		String whole = "x".repeat(2995) + "&amp;";
		assertEquals(whole, SlackBlockKitFormatter.capMrkdwn(whole + "zz", 3000), "a whole entity at the end stays");
	}

	@Test
	void theCutNeverEndsInsideALinkToken() {
		String prefix = "x".repeat(2980);
		String s = prefix + "<" + TARGET + "|label>" + "tail";
		assertCut(s, prefix);
		String keep = "x".repeat(3000 - ("<https://x.test/?a=1&b>").length()) + "<https://x.test/?a=1&b>";
		assertEquals(3000, keep.length());
		assertEquals(keep, SlackBlockKitFormatter.capMrkdwn(keep + "more text", 3000), "a whole token ending in &b> stays");
	}

	@Test
	void theCutNeverEndsInHalfASurrogatePair() {
		String prefix = "x".repeat(2999);
		assertCut(prefix + SMILE + "tail", prefix);
	}

	@Test
	void aBodyOfAngleBracketsGivesWholeEntities() {
		String m = SlackBlockKitFormatter.capMrkdwn(new SlackText().body("<".repeat(2900), CardText.MAX_BODY).mrkdwn(), 3000);
		assertEquals("&lt;".repeat(750), m);
	}

	private static void assertCut(String s, String expected) {
		String c = SlackBlockKitFormatter.capMrkdwn(s, 3000);
		assertEquals(expected, c);
		assertTrue(c.length() <= 3000);
		assertTrue(s.startsWith(c));
	}
}
