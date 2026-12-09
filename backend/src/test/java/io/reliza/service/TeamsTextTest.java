/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.TeamsCardTestSupport.EB;
import static io.reliza.service.TeamsCardTestSupport.ET;
import static io.reliza.service.TeamsCardTestSupport.HT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * TPF-214 T-379: the markdown escape {@link TeamsAdaptiveCardFormatter#escapeMarkdown} and the Teams builder
 * {@link TeamsText}.
 */
class TeamsTextTest {

	private static final String TARGET = "https://rearm.test/release/show/11111111-1111-1111-1111-111111111111";

	// ---------- escapeMarkdown ----------

	@Test
	void escapeMarkdownBreaksTheInlineLinkAndTheReferenceDefinition() {
		assertEquals("[t]\\(http://x)", TeamsAdaptiveCardFormatter.escapeMarkdown("[t](http://x)"));
		assertEquals("[r]\\: http://x", TeamsAdaptiveCardFormatter.escapeMarkdown("[r]: http://x"));
		assertEquals("a]\\(b]\\:c", TeamsAdaptiveCardFormatter.escapeMarkdown("a](b]:c"), "every occurrence");
	}

	@Test
	void escapeMarkdownLeavesOrdinaryNamesAlone() {
		for (String s : List.of("a]b", "my_service", "**b**", "f(x)", "[beta] (old)", "x]", "]", "")) {
			assertEquals(s, TeamsAdaptiveCardFormatter.escapeMarkdown(s));
		}
		assertEquals("", TeamsAdaptiveCardFormatter.escapeMarkdown(null));
	}

	// ---------- TeamsText ----------

	@Test
	void aValueIsOneLineAndEscaped() {
		assertEquals(ET, new TeamsText().value(HT).markdown());
		assertEquals("*Fixed:* " + ET, new TeamsText().fixed("*Fixed:* ").value(HT).markdown());
	}

	@Test
	void aBodyKeepsItsLinesAndIsEscaped() {
		assertEquals(EB, new TeamsText().body(HT, CardText.MAX_BODY).markdown());
		assertEquals("a\n\nb", new TeamsText().body("a\r\n\r\n\r\n\r\nb", 100).markdown());
	}

	@Test
	void theSeamBetweenAValueAndTheNextPieceIsEscaped() {
		assertEquals("[x]\\(y)", new TeamsText().value("[x]").fixed("(y)").markdown());
		assertEquals("[x]\\: y", new TeamsText().value("[x]").fixed(": y").markdown());
		assertEquals("[x]\\(y)", new TeamsText().value("[x]").value("(y)").markdown());
		assertEquals("[x]\\(y)", new TeamsText().fixed("[x]").value("(y)").markdown(), "a value after a fixed ]");
		assertEquals("[x]\\(y)", new TeamsText().value("[x]").value("").value(null).fixed("(y)").markdown(),
				"empty pieces between do not hide the seam");
		assertEquals("[x] (y)", new TeamsText().value("[x]").fixed(" (y)").markdown());
		assertEquals("[x](y)", new TeamsText().fixed("[x]").fixed("(y)").markdown(), "ReARM's own words are left alone");
	}

	@Test
	void aLinkHasOnlyReArmsDestination() {
		String link = new TeamsText().link(TARGET, HT).markdown();
		assertEquals("[" + ET + "](" + TARGET + ")", link);
		assertEquals(link.lastIndexOf("]("), link.indexOf("]("), "one ](");
		assertEquals(link.length() - TARGET.length() - 3, link.indexOf("]("), "and it is right before the target");
	}

	@Test
	void aLinkThatMayNotBeLinkedIsItsLabelAsAValue() {
		String refused = new TeamsText().link("javascript:x", "label").markdown();
		assertEquals("label", refused);
		assertFalse(refused.contains("]("));
		assertEquals(ET, new TeamsText().link("javascript:x", HT).markdown());
		assertEquals("label", new TeamsText().link(null, "label").markdown());
		assertEquals("[a](https://x.test/a%20b%29)", new TeamsText().link("https://x.test/a b)", "a").markdown(),
				"the target passes CardText.linkTarget");
	}

	@Test
	void aValueIsCutBeforeItIsEscaped() {
		assertEquals("]\\(".repeat(100), new TeamsText().value("](".repeat(150), 200).markdown());
		assertEquals("a".repeat(300), new TeamsText().value("a".repeat(400)).markdown(), "MAX_VALUE by default");
		String smile = new String(Character.toChars(0x1F600));
		assertEquals(smile.repeat(300), new TeamsText().value(smile.repeat(301)).markdown(), "code points");
	}

	@Test
	void joinAndAppendCopyPiecesWithoutEscapingThemAgain() {
		TeamsText j = TeamsText.join(", ", List.of(new TeamsText().value("[a](b)"), new TeamsText().value("c")));
		assertEquals("[a]\\(b), c", j.markdown());
		assertEquals("", TeamsText.join(", ", List.of()).markdown());
		TeamsText outer = new TeamsText().fixed("x ").append(new TeamsText().value("[a](b)"));
		assertEquals("x [a]\\(b)", outer.markdown());
		assertFalse(outer.markdown().contains("\\\\"), "never escaped twice");
	}

	@Test
	void nullValuesAreEmpty() {
		TeamsText t = new TeamsText().fixed(null).value(null).body(null, 10).link(null, null);
		assertEquals("", t.markdown());
		assertTrue(new TeamsText().markdown().isEmpty());
	}
}
