/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * TPF-216 mutation round: the edges of the Teams markdown escape {@link TeamsAdaptiveCardFormatter#escapeMarkdown}
 * and of the builder {@link TeamsText} that {@code TeamsTextTest} leaves open: what follows a {@code ]}, text with
 * nothing to escape, the end of the text, the seam of every kind of piece, the link limit on both sides, the
 * separator of a join, and the order of the one-line step and the cut.
 */
class TeamsTextBoundaryTest {

	private static String escape(String text) {
		return TeamsAdaptiveCardFormatter.escapeMarkdown(text);
	}

	// ---------- escapeMarkdown ----------

	@Test
	void onlyAnOpeningParenthesisAndAColonAfterABracketGetABackslash() {
		for (char c = 0x20; c < 0x7F; c++) {
			String expected = '(' == c || ':' == c ? "]\\" + c : "]" + c;
			assertEquals(expected, escape("]" + c), "after ] comes " + c);
			assertEquals("a" + expected + "b", escape("a]" + c + "b"), "in the middle, " + c);
		}
		assertEquals("]\\(]\\:", escape("](]:"), "two in a row");
		assertEquals("]]\\((", escape("]](("), "only the bracket right before the parenthesis");
		assertEquals("\u00e9]\u00e9]\\(\u00e9", escape("\u00e9]\u00e9](\u00e9"), "non-ASCII text around");
		assertEquals("\ud83d\ude00]\\(\ud83d\ude00", escape("\ud83d\ude00](\ud83d\ude00"), "a surrogate pair around");
	}

	@Test
	void aBracketAtTheEndOfTheTextIsLeftAlone() {
		assertDoesNotThrow(() -> escape("x]"));
		assertEquals("x]", escape("x]"));
		assertEquals("]", escape("]"));
		assertEquals("]]", escape("]]"));
		assertEquals("]\\(", escape("]("));
		assertEquals("]\\:", escape("]:"));
	}

	@Test
	void textWithNothingToEscapeComesBackAsItWasTyped() {
		for (String s : List.of("   ", " ", "\n", "\t", " \n ", "\r\n", "  ]  ", " ] (x)", "[a] (b)", "[a]  (b)", "a]\n(b)",
				"\\", "]\\(", "]\\:", "\\]", "(", ":", "[", "[]", "][")) {
			assertEquals(s, escape(s), "[" + s + "]");
		}
	}

	@Test
	void anEscapedTextIsNotEscapedAgainAndALongTextIsEscapedOnce() {
		assertEquals("a]\\(b", escape(escape("a](b")), "a second pass finds nothing to do");
		String longText = "](".repeat(50_000);
		String escaped = escape(longText);
		assertEquals("]\\(".repeat(50_000), escaped);
		assertEquals(150_000, escaped.length());
		assertEquals("", escape(""));
		assertEquals("", escape(null));
	}

	// ---------- TeamsText ----------

	@Test
	void aCardTextOfOnePieceOrNoPieceRendersWithoutAnError() {
		assertDoesNotThrow(() -> new TeamsText().fixed("a").markdown());
		assertDoesNotThrow(() -> new TeamsText().fixed(null).markdown());
		assertDoesNotThrow(() -> new TeamsText().value("a").markdown());
		assertEquals("a", new TeamsText().fixed("a").markdown());
		assertEquals("", new TeamsText().fixed(null).markdown());
		assertEquals("a", new TeamsText().fixed(null).fixed("a").fixed(null).markdown());
	}

	@Test
	void everyKindOfPieceIsCheckedAtTheSeam() {
		assertEquals("[x]\\(y)", new TeamsText().fixed("[x]").body("(y)", 10).markdown(), "a body after a fixed ]");
		assertEquals("[x]\\(y)", new TeamsText().body("[x]", 10).fixed("(y)").markdown(), "a fixed ( after a body");
		assertEquals("[x]\\: y", new TeamsText().body("[x]", 10).fixed(": y").markdown());
		assertEquals("[x]\\(y)", new TeamsText().fixed("[x]").link("javascript:x", "(y)").markdown(),
				"a label with no link after a fixed ]");
		assertEquals("[x]\\(y)", new TeamsText().link("javascript:x", "[x]").fixed("(y)").markdown(),
				"a fixed ( after a label with no link");
		assertEquals("[x]\\(y)", new TeamsText().link(null, "[x]").value("(y)").markdown());
		assertEquals("[a](https://x.test/a)(y)", new TeamsText().link("https://x.test/a", "a").fixed("(y)").markdown(),
				"a link ends with its own parenthesis, not a bracket");
		assertEquals("a]b(c)", new TeamsText().value("a]b").fixed("(c)").markdown(), "] only counts at the end");
		assertEquals("a]b:c", new TeamsText().value("a]b").value(":c").markdown());
		assertEquals("[x] y", new TeamsText().value("[x]").fixed(" y").markdown());
		assertEquals("[x]y", new TeamsText().value("[x]").value("y").markdown());
	}

	@Test
	void theLinkLabelIsCutAt300CodePointsOnBothSides() {
		String target = "https://x.test/a";
		assertEquals("[" + "a".repeat(300) + "](" + target + ")",
				new TeamsText().link(target, "a".repeat(300)).markdown(), "300 stays");
		assertEquals("[" + "a".repeat(300) + "](" + target + ")",
				new TeamsText().link(target, "a".repeat(301)).markdown(), "301 is cut");
		assertEquals("[" + "a".repeat(300) + "](" + target + ")",
				new TeamsText().link(target, "a".repeat(5000)).markdown(), "5000 is cut");
		assertEquals("a".repeat(300), new TeamsText().link("javascript:x", "a".repeat(300)).markdown());
		assertEquals("a".repeat(300), new TeamsText().link("javascript:x", "a".repeat(301)).markdown());
		assertEquals("a".repeat(300), new TeamsText().link(null, "a".repeat(301)).markdown());
	}

	@Test
	void theLinkLabelLimitOfTheLongFormHoldsOnBothSides() {
		String target = "https://x.test/a";
		assertEquals("[abcde](" + target + ")", new TeamsText().link(target, "abcde", 5).markdown());
		assertEquals("[abcde](" + target + ")", new TeamsText().link(target, "abcdef", 5).markdown());
		assertEquals("[abcd](" + target + ")", new TeamsText().link(target, "abcd", 5).markdown());
		assertEquals("abcde", new TeamsText().link(null, "abcde", 5).markdown());
		assertEquals("abcde", new TeamsText().link(null, "abcdef", 5).markdown());
		assertEquals("abcd", new TeamsText().link(null, "abcd", 5).markdown());
	}

	@Test
	void theSeparatorOfAJoinIsFixedAndKeptAsItIs() {
		TeamsText parts = TeamsText.join("\n", List.of(new TeamsText().value("a"), new TeamsText().value("b")));
		assertEquals("a\nb", parts.markdown(), "a line feed of ReARM's own is not made one line");
		assertEquals("a\n\n\nb", TeamsText.join("\n\n\n", List.of(new TeamsText().value("a"),
				new TeamsText().value("b"))).markdown());
		assertEquals("[a]\\:[b]", TeamsText.join(":", List.of(new TeamsText().value("[a]"),
				new TeamsText().value("[b]"))).markdown(), "the colon after a value's bracket still gets its backslash");
		assertEquals("a|b|c", TeamsText.join("|", List.of(new TeamsText().value("a"), new TeamsText().value("b"),
				new TeamsText().value("c"))).markdown(), "n parts, n - 1 separators");
		assertEquals("a", TeamsText.join("|", List.of(new TeamsText().value("a"))).markdown());
	}

	@Test
	void aValueIsMadeOneLineBeforeItIsCut() {
		assertEquals("ab cd", new TeamsText().value("ab\n\n\ncdefg", 5).markdown(), "five characters of the one-line text");
		assertEquals("ab cd", new TeamsText().link(null, "ab\n\n\ncdefg", 5).markdown());
		assertEquals("[ab cd](https://x.test/a)", new TeamsText().link("https://x.test/a", "ab\r\n\r\ncdefg", 5).markdown());
		assertEquals("ab cd", new TeamsText().value("ab\u2028\u2029\ncdefg", 5).markdown());
	}

	@Test
	void aBlankValueOrBodyIsKeptAsTyped() {
		assertEquals("   ", new TeamsText().value("   ").markdown());
		assertEquals("   ", new TeamsText().body("   ", 10).markdown());
		assertEquals(" ", new TeamsText().value("\n").markdown(), "a line break is one space");
		assertEquals("a  b", new TeamsText().value("a ").fixed(" b").markdown(), "nothing is trimmed");
	}

	@Test
	void appendedPiecesKeepTheirKindAndAreNotMadeAgain() {
		assertEquals("[x](y)", new TeamsText().fixed("[x]").append(new TeamsText().fixed("(y)")).markdown(),
				"two pieces of ReARM's own words appended stay two pieces of its own words");
		assertEquals("[x]\\(y)", new TeamsText().append(new TeamsText().value("[x]")).fixed("(y)").markdown(),
				"an appended value is still a value at its seam");
		assertEquals("[x]\\(y)", new TeamsText().fixed("[x]").append(new TeamsText().value("(y)")).markdown());
		String escaped = "]\\(".repeat(150);
		assertEquals(escaped, new TeamsText().append(new TeamsText().value("](".repeat(150))).markdown(),
				"450 characters after the escape: not cut again at 300");
		assertEquals(escaped + ", " + escaped, TeamsText.join(", ", List.of(new TeamsText().value("](".repeat(150)),
				new TeamsText().value("](".repeat(150)))).markdown(), "a join does not cut its parts again");
		assertEquals("x" + escaped, new TeamsText().fixed("x").append(TeamsText.join(", ",
				List.of(new TeamsText().value("](".repeat(150))))).markdown());
	}

	@Test
	void aBodyHasItsLinesMadeBeforeItIsCut() {
		assertEquals("ab\n\nc", new TeamsText().body("ab\r\n\r\n\r\ncd", 5).markdown(),
				"the five characters of the lines, not of the raw text");
		assertEquals("a\n\nb", new TeamsText().body("a\n\n\n\n\nb", 100).markdown());
		assertEquals("]\\(".repeat(100), new TeamsText().body("](".repeat(150), 200).markdown(), "cut, then escaped");
	}

	@Test
	void aLinkLabelIsCutBeforeItIsEscaped() {
		String label = "](".repeat(150);
		String once = "]\\(".repeat(100);
		assertEquals("[" + once + "](https://x.test/a)", new TeamsText().link("https://x.test/a", label, 200).markdown());
		assertEquals(once, new TeamsText().link(null, label, 200).markdown());
		assertEquals(once, new TeamsText().link("javascript:x", label, 200).markdown());
	}

	@Test
	void everyMarkdownSpecialIsShownAsTypedExceptALinkAfterABracket() {
		String specials = "* _ ~ ` # > | \\ [ ] ( ) < > @ ! & : - . \" ' = + { } ^ % $ ; , ? / <at>x</at> <b>y</b> @here **b** _i_ ~~s~~ `c`";
		assertEquals(specials, escape(specials));
		assertEquals(specials, new TeamsText().value(specials).markdown());
		assertEquals(specials, new TeamsText().body(specials, 500).markdown());
		assertEquals("[a]" + " " + "(b) [c] : d", escape("[a] (b) [c] : d"), "a space after the bracket keeps it harmless");
	}
}
