/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.ORG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;

/**
 * TPF-214 T-376: over one sample payload of every event type and the fallback, every mrkdwn object of the Slack
 * payload is {@code verbatim}, no plain_text object carries the key, and nothing sets {@code link_names} or
 * {@code parse}. The list comes from {@link NotificationEventType#values()}, so a type added later is included.
 */
class SlackMarkupSwitchesTest {

	@Test
	void everyMrkdwnObjectIsVerbatimAndNothingTurnsParsingOn() {
		List<NotificationOutboxEvent> events = new ArrayList<>();
		for (NotificationEventType type : NotificationEventType.values()) {
			events.add(SyntheticEventTemplates.sampleEventForType(ORG, type));
		}
		NotificationOutboxEvent fallback = SyntheticEventTemplates.sampleEventForType(ORG,
				NotificationEventType.NEW_VULN_AFFECTS_RELEASES);
		fallback.setRecordData(null);
		events.add(fallback);

		int mrkdwn = 0;
		for (NotificationOutboxEvent e : events) {
			int[] counts = new int[2];
			walk(LINKED.format(e), String.valueOf(e.getEventType()), counts);
			mrkdwn += counts[0];
			if (null != e.getRecordData()) {
				assertTrue(counts[0] > 0, e.getEventType() + " renders at least one mrkdwn object");
			}
		}
		assertTrue(mrkdwn >= NotificationEventType.values().length);
	}

	/** counts[0]: mrkdwn objects seen, counts[1]: plain_text objects seen. */
	private static void walk(Object node, String where, int[] counts) {
		if (node instanceof Map<?, ?> m) {
			assertFalse(m.containsKey("link_names"), where + " sets link_names");
			assertFalse(m.containsKey("parse"), where + " sets parse");
			Object type = m.get("type");
			if ("mrkdwn".equals(type)) {
				assertEquals(Boolean.TRUE, m.get("verbatim"), where + ": " + m);
				counts[0]++;
			} else if ("plain_text".equals(type)) {
				assertFalse(m.containsKey("verbatim"), where + ": " + m);
				counts[1]++;
			}
			for (Object v : m.values()) walk(v, where, counts);
		} else if (node instanceof List<?> l) {
			for (Object v : l) walk(v, where, counts);
		}
	}
}
