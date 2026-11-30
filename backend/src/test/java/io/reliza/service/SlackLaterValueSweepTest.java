/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.HS;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.ORG;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;

/**
 * TPF-214 T-377: a sweep for values added later. For every event type the sample payload of
 * {@link SyntheticEventTemplates} is taken, and each string leaf of its JSON tree in turn is replaced with the hostile
 * value and rendered. In every mrkdwn text and in the top-level text no mention or foreign link token survives: every
 * {@code <} starts a token to the test base URI, a date token, or the sample's own commit or TEA URL.
 *
 * <p>A leaf that makes the payload unreadable renders the fallback, which is checked the same way. The readers of
 * three render-support classes (agent board, license seat, upstream alert) throw on an unreadable payload instead,
 * as they do at the base (the design changes nothing there, threat 10); for those the sweep checks that only a leaf
 * that is not free text (a uuid, an instant, an enum name) does it.
 */
class SlackLaterValueSweepTest {

	private static final List<String> ALLOWED_TOKENS = List.of("<" + BASE, "<!date^", "<https://git.example.com/commit/",
			"<https://demo.example.com/tea/");
	private static final Pattern NOT_FREE_TEXT = Pattern.compile(
			"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[A-Z][A-Z0-9_]*|\\d{4}-\\d{2}-\\d{2}T.*");

	@Test
	void noValueOfAnySampleReachesMrkdwnAsMarkup() {
		int leaves = 0;
		int unreadable = 0;
		for (NotificationEventType type : NotificationEventType.values()) {
			NotificationOutboxEvent sample = SyntheticEventTemplates.sampleEventForType(ORG, type);
			check(LINKED.format(sample), type + " sample");
			List<List<Object>> paths = new ArrayList<>();
			stringLeaves(sample.getRecordData(), new ArrayList<>(), paths);
			assertFalse(paths.isEmpty(), type + " has string leaves");
			for (List<Object> path : paths) {
				Map<String, Object> data = copy(sample.getRecordData());
				String original = replace(data, path, HS);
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
				check(out, type + " " + path);
				leaves++;
			}
		}
		assertTrue(leaves > 100, "leaves swept: " + leaves + ", unreadable: " + unreadable);
	}

	private static void check(Map<String, Object> out, String where) {
		List<String> texts = new ArrayList<>();
		texts.add((String) out.get("text"));
		mrkdwnTexts(out, texts);
		for (String t : texts) {
			if (null == t) continue;
			assertFalse(t.contains("<!channel>"), where + ": " + t);
			assertFalse(t.contains("<http://x"), where + ": " + t);
			for (int i = t.indexOf('<'); i >= 0; i = t.indexOf('<', i + 1)) {
				String rest = t.substring(i);
				if (ALLOWED_TOKENS.stream().noneMatch(rest::startsWith)) {
					fail(where + ": a token that is not ReARM's at " + i + ": " + t);
				}
			}
		}
	}

	private static void mrkdwnTexts(Object node, List<String> out) {
		if (node instanceof Map<?, ?> m) {
			if ("mrkdwn".equals(m.get("type")) && m.get("text") instanceof String s) out.add(s);
			for (Object v : m.values()) mrkdwnTexts(v, out);
		} else if (node instanceof List<?> l) {
			for (Object v : l) mrkdwnTexts(v, out);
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
