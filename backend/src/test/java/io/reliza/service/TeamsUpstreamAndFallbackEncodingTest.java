/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.ET;
import static io.reliza.service.TeamsCardTestSupport.HT;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.card;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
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
 * TPF-214 T-385: the upstream alert keeps its design (its lines stay TextRuns holding supplied text as typed) and the
 * fallback escapes its key. The existing upstream tests ({@code UpstreamAlert*Test}) pass unchanged beside this one.
 */
class TeamsUpstreamAndFallbackEncodingTest {

	@Test
	@SuppressWarnings("unchecked")
	void theUpstreamLinesStayTextRunsHoldingTheSourceNameAsTyped() {
		UpstreamAlertPayload p = new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_HELD, UUID.randomUUID(), UUID.randomUUID(),
				HT, UUID.randomUUID(), UUID.randomUUID(), null, List.of(new UpstreamAlertPayload.Entry("lib", "1.0",
						UpstreamDriftKind.UNPLACEABLE, null, null, null)), 1, null, null,
				Instant.parse("2026-11-22T00:00:00Z"), List.of());
		Map<String, Object> out = LINKED.format(event(NotificationEventType.UPSTREAM_ALERT, p));
		assertEquals(List.of(UpstreamAlertRenderSupport.headline(p)), textBlocks(out));
		List<Map<String, Object>> body = (List<Map<String, Object>>) card(out).get("body");
		Map<String, Object> source = body.get(1);
		assertEquals("RichTextBlock", source.get("type"));
		List<Map<String, Object>> runs = (List<Map<String, Object>>) source.get("inlines");
		assertEquals(List.of("Source: ", HT), runs.stream().map(r -> r.get("text")).toList());
		for (Map<String, Object> run : runs) assertEquals("TextRun", run.get("type"));
	}

	@Test
	void theFallbackEscapesTheDedupKey() {
		NotificationOutboxEvent unreadable = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		unreadable.setRecordData(null);
		unreadable.setDedupKey(HT);
		assertEquals(List.of("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 " + ET),
				textBlocks(LINKED.format(unreadable)));
		NotificationOutboxEvent untyped = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		untyped.setEventType(null);
		untyped.setDedupKey(HT);
		assertEquals(List.of("ReARM notification: (unknown event type) \u2014 " + ET), textBlocks(LINKED.format(untyped)));
		NotificationOutboxEvent keyless = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		keyless.setRecordData(null);
		assertEquals(List.of("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 " + keyless.getUuid()),
				textBlocks(LINKED.format(keyless)), "no key: the event uuid");
	}
}
