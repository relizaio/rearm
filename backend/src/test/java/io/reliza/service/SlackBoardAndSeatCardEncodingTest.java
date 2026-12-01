/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.ORG;
import static io.reliza.service.SlackCardTestSupport.UNLINKED;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.es;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.SlackCardTestSupport.hs;
import static io.reliza.service.SlackCardTestSupport.mrkdwnTexts;
import static io.reliza.service.SlackCardTestSupport.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LicenseSeatEventKind;
import io.reliza.model.NotificationEventType;
import io.reliza.model.dto.notifications.AgentBoardEventPayload;
import io.reliza.model.dto.notifications.LicenseSeatEventPayload;

/**
 * TPF-214 T-374: the five agent board cards and the license seat card, with the hostile value in the task title, the
 * board name and the message, a message of two lines, and a message at the body limit.
 */
class SlackBoardAndSeatCardEncodingTest {

	private static final List<NotificationEventType> BOARD_TYPES = List.of(NotificationEventType.AGENT_BOARD_ALERT,
			NotificationEventType.AGENT_TASK_NEEDS_PERSON, NotificationEventType.AGENT_TASK_RETURNED,
			NotificationEventType.AGENT_TASK_QUEUE_AGE, NotificationEventType.AGENT_SESSION_IDLE_WARNING);
	private static final UUID TASK = UUID.fromString("12121212-1212-1212-1212-121212121212");
	private static final UUID BOARD = UUID.fromString("13131313-1313-1313-1313-131313131313");
	private static final String MESSAGE = hs("m1") + "\n" + hs("m2");
	private static final String MESSAGE_ES = es("m1") + "\n" + es("m2");

	private static AgentBoardEventPayload board(String link, String message) {
		return new AgentBoardEventPayload(BOARD, hs("board"), TASK, hs("task"), "ALERT", message, "HUMAN_GATE", "OPERATOR",
				link, 45L);
	}

	@Test
	void eachBoardCardIsALinkedHeadlineAndTheEncodedMessage() {
		for (String link : List.of(AgentBoardEventPayload.taskLink(TASK), AgentBoardEventPayload.sessionLink(TASK),
				AgentBoardEventPayload.boardLink(ORG, BOARD))) {
			for (NotificationEventType type : BOARD_TYPES) {
				AgentBoardEventPayload p = board(link, MESSAGE);
				String headline = AgentBoardRenderSupport.headline(type, p);
				String encoded = SlackBlockKitFormatter.escapeMrkdwn(headline);
				assertTrue(encoded.contains(es("task") + " \u00B7 " + es("board")), encoded);
				Map<String, Object> out = LINKED.format(event(type, p));
				assertEquals(List.of("<" + BASE + link + "|" + encoded + ">", MESSAGE_ES), mrkdwnTexts(blocks(out)),
						type.name());
				assertEquals(encoded, text(out), "the headline alone, no token, no bold");
			}
		}
	}

	@Test
	void withLinksOffTheHeadlineIsBold() {
		for (NotificationEventType type : BOARD_TYPES) {
			AgentBoardEventPayload p = board(AgentBoardEventPayload.taskLink(TASK), MESSAGE);
			String encoded = SlackBlockKitFormatter.escapeMrkdwn(AgentBoardRenderSupport.headline(type, p));
			Map<String, Object> out = UNLINKED.format(event(type, p));
			assertEquals(List.of("*" + encoded + "*", MESSAGE_ES), mrkdwnTexts(blocks(out)), type.name());
			assertEquals(encoded, text(out));
			assertFalse(text(out).contains("*" + es("task")));
		}
	}

	@Test
	void aMessageAtTheBodyLimitEndsWithAWholeEntity() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
				board(AgentBoardEventPayload.taskLink(TASK), "&".repeat(2900))));
		String context = mrkdwnTexts(blocks(out)).get(1);
		assertTrue(context.length() <= 3000, String.valueOf(context.length()));
		assertTrue(context.endsWith("&amp;"));
		assertEquals("&amp;".repeat(600), context);
	}

	private static LicenseSeatEventPayload seat(String message) {
		return new LicenseSeatEventPayload(LicenseSeatEventKind.SYNC_SKIPPED, "u@example.com", hs("group"), message,
				Instant.parse("2026-11-22T00:00:00Z"), List.of(UUID.randomUUID()));
	}

	@Test
	void theSeatCardEncodesItsBody() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat(MESSAGE)));
		assertEquals(List.of("*License seats*", MESSAGE_ES), mrkdwnTexts(blocks(out)));
		assertEquals("License seats: " + MESSAGE_ES, text(out));
	}

	@Test
	void aSeatMessageAtTheBodyLimitEndsWithAWholeEntity() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat("&".repeat(2900))));
		assertEquals("&amp;".repeat(600), mrkdwnTexts(blocks(out)).get(1));
		String text = text(out);
		assertTrue(text.length() <= 3000);
		assertTrue(text.startsWith("License seats: ") && text.endsWith("&amp;"), text);
	}
}
