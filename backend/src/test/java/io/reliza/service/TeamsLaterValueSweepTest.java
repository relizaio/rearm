/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.HT;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.ORG;
import static io.reliza.service.TeamsCardTestSupport.card;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;

/**
 * TPF-214 T-386: a sweep for values added later. For every event type ({@link NotificationEventType#values()}, so a
 * type added later is included) the sample payload of {@link SyntheticEventTemplates} is taken, and each string leaf
 * of its JSON tree in turn is replaced with the hostile value and rendered. In every TextBlock text, fact title and
 * fact value no foreign link survives: every {@code ](} is followed by the test base URI. No text holds a line feed
 * except the two stand-alone bodies (the board and seat messages, the TextBlocks after the headline of those cards).
 *
 * <p>A leaf that makes the payload unreadable renders the fallback, which is checked the same way. The readers of
 * three render-support classes (agent board, license seat, upstream alert) throw on an unreadable payload instead,
 * as they do at the base (the design changes nothing there, threat 10); for those the sweep checks that only a leaf
 * that is not free text (a uuid, an instant, an enum name) does it.
 */
class TeamsLaterValueSweepTest {

	private static final Set<NotificationEventType> WITH_BODY = Set.of(NotificationEventType.LICENSE_SEAT_EVENT,
			NotificationEventType.AGENT_BOARD_ALERT, NotificationEventType.AGENT_TASK_NEEDS_PERSON,
			NotificationEventType.AGENT_TASK_RETURNED, NotificationEventType.AGENT_TASK_QUEUE_AGE,
			NotificationEventType.AGENT_SESSION_IDLE_WARNING);
	private static final Pattern NOT_FREE_TEXT = Pattern.compile(
			"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[A-Z][A-Z0-9_]*|\\d{4}-\\d{2}-\\d{2}T.*");

	@Test
	void noValueOfAnySampleReachesATeamsCardAsALink() {
		int leaves = 0;
		int unreadable = 0;
		for (NotificationEventType type : NotificationEventType.values()) {
			NotificationOutboxEvent sample = SyntheticEventTemplates.sampleEventForType(ORG, type);
			check(LINKED.format(sample), type, type + " sample");
			List<List<Object>> paths = new ArrayList<>();
			stringLeaves(sample.getRecordData(), new ArrayList<>(), paths);
			assertFalse(paths.isEmpty(), type + " has string leaves");
			for (List<Object> path : paths) {
				Map<String, Object> data = copy(sample.getRecordData());
				String original = replace(data, path, HT);
				NotificationOutboxEvent e = SyntheticEventTemplates.sampleEventForType(ORG, type);
				e.setRecordData(data);
				Map<String, Object> out;
				try {
					out = LINKED.format(e);
				} catch (RuntimeException ex) {
					assertTrue(NOT_FREE_TEXT.matcher(original).matches(),
							type + " " + path + " (" + original + ") throws on a free-text leaf: " + ex);
					unreadable++;
					continue;
				}
				check(out, type, type + " " + path);
				leaves++;
			}
		}
		assertTrue(leaves > 100, "leaves swept: " + leaves + ", unreadable: " + unreadable);
	}

	private static void check(Map<String, Object> out, NotificationEventType type, String where) {
		List<String> texts = new ArrayList<>();
		List<String> bodies = new ArrayList<>();
		markdownTexts(card(out).get("body"), texts, bodies, WITH_BODY.contains(type));
		List<String> all = new ArrayList<>(texts);
		all.addAll(bodies);
		assertFalse(all.isEmpty(), where + " renders text");
		for (String t : all) {
			if (null == t) continue;
			assertFalse(t.contains("](http://evil.test"), where + ": " + t);
			for (int i = t.indexOf("]("); i >= 0; i = t.indexOf("](", i + 1)) {
				if (!t.startsWith(BASE + "/", i + 2)) fail(where + ": a link that is not ReARM's at " + i + ": " + t);
			}
		}
		for (String t : texts) {
			if (null != t) assertFalse(t.contains("\n"), where + ": a line feed in a value: " + t);
		}
	}

	/**
	 * Every TextBlock text, fact title and fact value of the card into {@code texts}; when the card has a stand-alone
	 * body, every TextBlock after its first goes to {@code bodies} instead.
	 */
	@SuppressWarnings("unchecked")
	private static void markdownTexts(Object node, List<String> texts, List<String> bodies, boolean withBody) {
		if (node instanceof List<?> l) {
			for (Object v : l) markdownTexts(v, texts, bodies, withBody);
			return;
		}
		if (!(node instanceof Map<?, ?> m)) return;
		Object type = m.get("type");
		if ("TextBlock".equals(type)) {
			boolean body = withBody && texts.size() + bodies.size() > 0;
			(body ? bodies : texts).add((String) m.get("text"));
		} else if ("FactSet".equals(type)) {
			for (Map<String, String> f : (List<Map<String, String>>) m.get("facts")) {
				texts.add(f.get("title"));
				texts.add(f.get("value"));
			}
		} else if ("Container".equals(type)) {
			markdownTexts(m.get("items"), texts, bodies, withBody);
		}
	}

	private static void stringLeaves(Object node, List<Object> path, List<List<Object>> out) {
		if (node instanceof Map<?, ?> m) {
			for (Map.Entry<?, ?> en : m.entrySet()) {
				List<Object> p = new ArrayList<>(path);
				p.add(en.getKey());
				stringLeaves(en.getValue(), p, out);
			}
		} else if (node instanceof List<?> l) {
			for (int i = 0; i < l.size(); i++) {
				List<Object> p = new ArrayList<>(path);
				p.add(i);
				stringLeaves(l.get(i), p, out);
			}
		} else if (node instanceof String) {
			out.add(path);
		}
	}

	@SuppressWarnings("unchecked")
	private static <T> T copy(T node) {
		if (node instanceof Map<?, ?> m) {
			Map<Object, Object> c = new LinkedHashMap<>();
			for (Map.Entry<?, ?> en : m.entrySet()) c.put(en.getKey(), copy(en.getValue()));
			return (T) c;
		}
		if (node instanceof List<?> l) {
			List<Object> c = new ArrayList<>();
			for (Object v : l) c.add(copy(v));
			return (T) c;
		}
		return node;
	}

	@SuppressWarnings("unchecked")
	private static String replace(Map<String, Object> data, List<Object> path, String value) {
		Object node = data;
		for (int i = 0; i < path.size() - 1; i++) {
			Object k = path.get(i);
			node = k instanceof Integer idx ? ((List<Object>) node).get(idx) : ((Map<String, Object>) node).get(k);
		}
		Object last = path.get(path.size() - 1);
		if (last instanceof Integer idx) return (String) ((List<Object>) node).set(idx, value);
		return (String) ((Map<String, Object>) node).put((String) last, value);
	}
}
