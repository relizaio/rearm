/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.notifications.ReleaseRef;

/**
 * Shared fixtures of the TPF-214 Slack card tests (T-368 to T-377): the hostile values of design section 4, the two
 * formatters (links on and off), events with fixed uuids and time, and readers of the rendered card.
 */
final class SlackCardTestSupport {

	private SlackCardTestSupport() {}

	/** The hostile Slack value of design section 4. */
	static final String HS = "a<b>&c <!channel> <http://x|y> *bold* @here";
	/** What {@link #HS} must become in a mrkdwn object. */
	static final String ES = "a&lt;b&gt;&amp;c &lt;!channel&gt; &lt;http://x|y&gt; *bold* @here";
	/** A value that would add a line reading like a field of the card. */
	static final String HL = "main\n*Approval:* approved";
	/** A character outside the basic plane: two UTF-16 characters. */
	static final String SMILE = new String(Character.toChars(0x1F600));

	static final String BASE = "https://rearm.test";
	static final UUID ORG = UUID.fromString("55555555-5555-5555-5555-555555555555");
	static final UUID RELEASE = UUID.fromString("11111111-1111-1111-1111-111111111111");
	static final ZonedDateTime AT = ZonedDateTime.of(2026, 11, 22, 10, 0, 0, 0, ZoneOffset.UTC);

	static final SlackBlockKitFormatter LINKED = new SlackBlockKitFormatter(BASE, new NotificationLabelProvider());
	static final SlackBlockKitFormatter UNLINKED = new SlackBlockKitFormatter("", new NotificationLabelProvider());

	/** {@link #HS} with a short prefix naming the field, so an assertion can tell the fields apart. */
	static String hs(String field) {
		return field + ":" + HS;
	}

	/** What {@link #hs} of the same field must become in a mrkdwn object. */
	static String es(String field) {
		return field + ":" + ES;
	}

	@SuppressWarnings("unchecked")
	static NotificationOutboxEvent event(NotificationEventType type, Object payload) {
		NotificationOutboxEvent ev = new NotificationOutboxEvent();
		ev.setUuid(UUID.fromString("44444444-4444-4444-4444-444444444444"));
		ev.setEventType(type);
		ev.setOccurredAt(AT);
		ev.setOrg(ORG);
		ev.setRecordData(Utils.OM.convertValue(payload, Map.class));
		return ev;
	}

	/** A release whose every text field is {@link #hs} of its name, a commit link to {@code commitUri}. */
	static ReleaseRef hostileRelease(String commitUri) {
		return new ReleaseRef(RELEASE, hs("ver"), UUID.randomUUID(), hs("cmp"), ComponentType.COMPONENT,
				UUID.randomUUID(), hs("br"), ReleaseLifecycle.DRAFT, hs("hash"), commitUri, hs("msg"), hs("by"),
				"by@example.com");
	}

	/** The release facts of {@link #hostileRelease} with the commit {@code commit} as it must render. */
	static String hostileReleaseFacts(String commit) {
		return "*Branch:* " + es("br") + "\n*Commit:* " + commit + " " + es("msg") + "\n*By:* " + es("by");
	}

	/** The commit link of {@link #hostileRelease} to {@code target}. */
	static String commitLink(String target) {
		return "<" + target + "|" + es("hash") + ">";
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> blocks(Map<String, Object> out) {
		return (List<Map<String, Object>>) out.get("blocks");
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> attachmentBlocks(Map<String, Object> out) {
		List<Map<String, Object>> atts = (List<Map<String, Object>>) out.get("attachments");
		return (List<Map<String, Object>>) atts.get(0).get("blocks");
	}

	/** The header block's text, after checking it is a plain_text object. */
	@SuppressWarnings("unchecked")
	static String header(Map<String, Object> out) {
		Map<String, Object> b = blocks(out).get(0);
		assertEquals("header", b.get("type"));
		Map<String, Object> t = (Map<String, Object>) b.get("text");
		assertEquals("plain_text", t.get("type"));
		return (String) t.get("text");
	}

	/** The mrkdwn text of every section and context block, in order, after checking each is verbatim. */
	@SuppressWarnings("unchecked")
	static List<String> mrkdwnTexts(List<Map<String, Object>> blocks) {
		List<String> out = new ArrayList<>();
		for (Map<String, Object> b : blocks) {
			if ("section".equals(b.get("type"))) {
				out.add(mrkdwn((Map<String, Object>) b.get("text")));
			} else if ("context".equals(b.get("type"))) {
				for (Map<String, Object> el : (List<Map<String, Object>>) b.get("elements")) out.add(mrkdwn(el));
			}
		}
		return out;
	}

	private static String mrkdwn(Map<String, Object> textObject) {
		assertEquals("mrkdwn", textObject.get("type"));
		assertEquals(Boolean.TRUE, textObject.get("verbatim"));
		return (String) textObject.get("text");
	}

	static String text(Map<String, Object> out) {
		return (String) out.get("text");
	}

	/**
	 * The header cut of design D7 on one card: {@code render} builds the card with a value of 160 {@code A} and of 200
	 * emoji in the header's value, {@code uncut} gives the header the card would show without a cut.
	 */
	static void assertHeaderCut(Function<String, Map<String, Object>> render,
			UnaryOperator<String> uncut) {
		String ascii = "A".repeat(160);
		String h = header(render.apply(ascii));
		assertEquals(150, h.length());
		assertEquals(uncut.apply(ascii).substring(0, 150), h);

		String emoji = SMILE.repeat(200);
		Map<String, Object> out = render.apply(emoji);
		String e = header(out);
		String full = uncut.apply(emoji);
		assertTrue(full.startsWith(e), "a prefix of the uncut header");
		int fixedBefore = full.indexOf(SMILE);
		int expected = (150 - fixedBefore) % 2 == 0 ? 150 : 149;
		assertEquals(expected, e.length(), "149 or 150, whichever leaves no half pair");
		assertTrue(e.endsWith(SMILE), "ends with a whole emoji");
		assertNoLoneSurrogate(e);
		assertTrue(text(out).length() > 150, "the top-level text is not cut at 150");
		assertTrue(text(out).contains(emoji), "the whole value: " + text(out));
	}

	static void assertNoLoneSurrogate(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (Character.isHighSurrogate(c)) {
				assertTrue(i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1)), "lone high surrogate at " + i);
				i++;
			} else {
				assertFalse(Character.isLowSurrogate(c), "lone low surrogate at " + i);
			}
		}
	}
}
