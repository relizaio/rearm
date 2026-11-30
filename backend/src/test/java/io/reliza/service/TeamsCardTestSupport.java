/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.notifications.ReleaseRef;

/**
 * Shared fixtures of the TPF-214 Teams card tests (T-379 to T-386): the hostile values of design section 4, the two
 * formatters (links on and off), and readers of the rendered card. Events with fixed uuids and time come from
 * {@link SlackCardTestSupport#event}, which builds the same {@code NotificationOutboxEvent} for either channel.
 */
final class TeamsCardTestSupport {

	private TeamsCardTestSupport() {}

	/** The hostile Teams value of design section 4. */
	static final String HT = "[click](http://evil.test) **b** _i_\n\n- item";
	/** What {@link #HT} must become as a value: one line, the link broken by one backslash. */
	static final String ET = "[click]\\(http://evil.test) **b** _i_ - item";
	/** What {@link #HT} must become as a body: its blank line kept, the link broken by one backslash. */
	static final String EB = "[click]\\(http://evil.test) **b** _i_\n\n- item";

	static final String BASE = SlackCardTestSupport.BASE;
	static final UUID ORG = SlackCardTestSupport.ORG;
	static final UUID RELEASE = SlackCardTestSupport.RELEASE;

	static final TeamsAdaptiveCardFormatter LINKED = new TeamsAdaptiveCardFormatter(BASE, new NotificationLabelProvider());
	static final TeamsAdaptiveCardFormatter UNLINKED = new TeamsAdaptiveCardFormatter("", new NotificationLabelProvider());

	/** {@link #HT} with a short prefix naming the field, so an assertion can tell the fields apart. */
	static String ht(String field) {
		return field + ":" + HT;
	}

	/** What {@link #ht} of the same field must become as a value. */
	static String et(String field) {
		return field + ":" + ET;
	}

	/** A release whose every text field is {@link #ht} of its name, with a commit link to {@code commitUri}. */
	static ReleaseRef hostileRelease(String commitUri) {
		return new ReleaseRef(RELEASE, ht("ver"), UUID.randomUUID(), ht("cmp"), ComponentType.COMPONENT,
				UUID.randomUUID(), ht("br"), ReleaseLifecycle.DRAFT, ht("hash"), commitUri, ht("msg"), ht("by"),
				"by@example.com");
	}

	/** The release title of {@link #hostileRelease} as it must render. */
	static String hostileTitle() {
		return et("cmp") + " " + et("ver");
	}

	/** The release facts of {@link #hostileRelease} as they must render: branch, commit and message, author. */
	static List<List<String>> hostileReleaseFacts() {
		return List.of(List.of("Branch", et("br")), List.of("Commit", et("hash") + " \u2014 " + et("msg")),
				List.of("By", et("by")));
	}

	/** A fact as the pair of its title and value. */
	static List<String> fact(String title, String value) {
		return List.of(title, value);
	}

	/** The adaptive card inside the envelope. */
	@SuppressWarnings("unchecked")
	static Map<String, Object> card(Map<String, Object> out) {
		assertEquals("message", out.get("type"));
		List<Map<String, Object>> atts = (List<Map<String, Object>>) out.get("attachments");
		return (Map<String, Object>) atts.get(0).get("content");
	}

	/** The text of every TextBlock of the card, in order, containers included. */
	static List<String> textBlocks(Map<String, Object> out) {
		List<String> texts = new ArrayList<>();
		walk(card(out).get("body"), texts, null);
		return texts;
	}

	/** Every fact of every FactSet of the card, in order, as the pair of its title and value. */
	static List<List<String>> facts(Map<String, Object> out) {
		List<List<String>> facts = new ArrayList<>();
		walk(card(out).get("body"), null, facts);
		return facts;
	}

	/** The url of every action of the card, in order. */
	@SuppressWarnings("unchecked")
	static List<String> actionUrls(Map<String, Object> out) {
		List<String> urls = new ArrayList<>();
		Object actions = card(out).get("actions");
		if (null == actions) return urls;
		for (Map<String, Object> a : (List<Map<String, Object>>) actions) urls.add((String) a.get("url"));
		return urls;
	}

	@SuppressWarnings("unchecked")
	private static void walk(Object node, List<String> texts, List<List<String>> facts) {
		if (node instanceof List<?> l) {
			for (Object v : l) walk(v, texts, facts);
			return;
		}
		if (!(node instanceof Map<?, ?> m)) return;
		Object type = m.get("type");
		if ("TextBlock".equals(type) && null != texts) texts.add((String) m.get("text"));
		if ("FactSet".equals(type) && null != facts) {
			for (Map<String, String> f : (List<Map<String, String>>) m.get("facts")) {
				facts.add(List.of(f.get("title"), f.get("value")));
			}
		}
		if ("Container".equals(type)) walk(m.get("items"), texts, facts);
	}
}
