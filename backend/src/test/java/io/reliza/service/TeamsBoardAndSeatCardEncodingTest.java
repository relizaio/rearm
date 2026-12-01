/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.EB;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.ORG;
import static io.reliza.service.TeamsCardTestSupport.actionUrls;
import static io.reliza.service.TeamsCardTestSupport.et;
import static io.reliza.service.TeamsCardTestSupport.ht;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * TPF-214 T-384: the five agent board cards and the license seat card, with the hostile value in the task title, the
 * board name and the message: the headline and the body are escaped, the body keeps its blank line and is cut at 2900
 * code points, and the action URL is ReARM's link, unchanged.
 */
class TeamsBoardAndSeatCardEncodingTest {

	private static final List<NotificationEventType> BOARD_TYPES = List.of(NotificationEventType.AGENT_BOARD_ALERT,
			NotificationEventType.AGENT_TASK_NEEDS_PERSON, NotificationEventType.AGENT_TASK_RETURNED,
			NotificationEventType.AGENT_TASK_QUEUE_AGE, NotificationEventType.AGENT_SESSION_IDLE_WARNING);
	private static final UUID TASK = UUID.fromString("12121212-1212-1212-1212-121212121212");
	private static final UUID BOARD = UUID.fromString("13131313-1313-1313-1313-131313131313");
	private static final String MESSAGE = ht("m");
	private static final String MESSAGE_EB = "m:" + EB;

	private static AgentBoardEventPayload board(String link, String message) {
		return new AgentBoardEventPayload(BOARD, ht("board"), TASK, ht("task"), "ALERT", message, "HUMAN_GATE", "OPERATOR",
				link, 45L);
	}

	@Test
	void eachBoardCardEscapesItsHeadlineAndBody() {
		for (String link : List.of(AgentBoardEventPayload.taskLink(TASK), AgentBoardEventPayload.sessionLink(TASK),
				AgentBoardEventPayload.boardLink(ORG, BOARD))) {
			for (NotificationEventType type : BOARD_TYPES) {
				AgentBoardEventPayload p = board(link, MESSAGE);
				String headline = AgentBoardRenderSupport.headline(type, p);
				String what = headline.substring(0, headline.indexOf(" \u2014 "));
				Map<String, Object> out = LINKED.format(event(type, p));
				assertEquals(List.of(what + " \u2014 " + et("task") + " \u00B7 " + et("board"), MESSAGE_EB),
						textBlocks(out), type.name());
				assertEquals(List.of(BASE + link), actionUrls(out), "ReARM's link, unchanged");
			}
		}
	}

	@Test
	void aLongBodyIsCutAt2900CodePoints() {
		String smile = new String(Character.toChars(0x1F600));
		Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
				board(AgentBoardEventPayload.taskLink(TASK), smile.repeat(5000))));
		assertEquals(smile.repeat(CardText.MAX_BODY), textBlocks(out).get(1));
		Map<String, Object> links = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
				board(AgentBoardEventPayload.taskLink(TASK), "](".repeat(2500))));
		assertEquals("]\\(".repeat(1450), textBlocks(links).get(1), "cut first, then escaped");
	}

	@Test
	void aLongHeadlineIsCutAt600CodePoints() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
				new AgentBoardEventPayload(BOARD, "b", TASK, "t".repeat(1000), "ALERT", null, null, null, null, null)));
		String headline = textBlocks(out).get(0);
		assertEquals(CardText.MAX_HEADLINE, headline.codePointCount(0, headline.length()));
		assertTrue(headline.endsWith("t"), headline);
		assertEquals(List.of(), actionUrls(out), "no link, no action");
	}

	private static LicenseSeatEventPayload seat(String message) {
		return new LicenseSeatEventPayload(LicenseSeatEventKind.SYNC_SKIPPED, "u@example.com", ht("group"), message,
				Instant.parse("2026-11-22T00:00:00Z"), List.of(UUID.randomUUID()));
	}

	@Test
	void theSeatCardEscapesItsBody() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat(MESSAGE)));
		assertEquals(List.of("License seats", MESSAGE_EB), textBlocks(out));
	}

	@Test
	void aLongSeatBodyIsCutAt2900CodePoints() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat("x".repeat(5000))));
		assertEquals("x".repeat(CardText.MAX_BODY), textBlocks(out).get(1));
	}
}
