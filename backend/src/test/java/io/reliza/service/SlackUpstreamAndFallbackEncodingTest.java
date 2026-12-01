/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.ES;
import static io.reliza.service.SlackCardTestSupport.HS;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.SlackCardTestSupport.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;

/**
 * TPF-214 T-375: the upstream alert keeps its design (D9) and the fallback encodes its key. The existing upstream
 * tests ({@code UpstreamAlert*Test}) pass unchanged beside this one.
 */
class SlackUpstreamAndFallbackEncodingTest {

	@Test
	@SuppressWarnings("unchecked")
	void theUpstreamSourceNameIsAValueInTheTextAndTypedInThePlainLines() {
		UpstreamAlertPayload p = new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_HELD, UUID.randomUUID(), UUID.randomUUID(),
				HS, UUID.randomUUID(), UUID.randomUUID(), null, List.of(new UpstreamAlertPayload.Entry("lib", "1.0",
						UpstreamDriftKind.UNPLACEABLE, null, null, null)), 1, null, null,
				Instant.parse("2026-11-22T00:00:00Z"), List.of());
		Map<String, Object> out = LINKED.format(event(NotificationEventType.UPSTREAM_ALERT, p));
		String headline = UpstreamAlertRenderSupport.headline(p);
		assertEquals(headline + ": " + ES, text(out));
		Map<String, Object> head = (Map<String, Object>) blocks(out).get(0).get("text");
		assertEquals(Map.of("type", "mrkdwn", "text", "*" + headline + "*", "verbatim", true), head);
		Map<String, Object> lines = (Map<String, Object>) blocks(out).get(1).get("text");
		assertEquals("plain_text", lines.get("type"));
		assertEquals("Source: " + HS + "\nlib 1.0: held, the version cannot be placed on a line", lines.get("text"));
	}

	@Test
	void theFallbackEncodesTheDedupKey() {
		NotificationOutboxEvent unreadable = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		unreadable.setRecordData(null);
		unreadable.setDedupKey(HS);
		assertEquals("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 " + ES, text(LINKED.format(unreadable)));

		NotificationOutboxEvent untyped = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		untyped.setEventType(null);
		untyped.setDedupKey(HS);
		Map<String, Object> out = LINKED.format(untyped);
		assertEquals("ReARM notification: (unknown event type) \u2014 " + ES, text(out));
		assertEquals(null, out.get("blocks"));
	}
}
