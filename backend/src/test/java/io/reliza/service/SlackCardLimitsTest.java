/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.RELEASE;
import static io.reliza.service.SlackCardTestSupport.UNLINKED;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.SlackCardTestSupport.mrkdwnTexts;
import static io.reliza.service.SlackCardTestSupport.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.LicenseSeatEventKind;
import io.reliza.model.NotificationEventType;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.model.dto.notifications.AgentBoardEventPayload;
import io.reliza.model.dto.notifications.LicenseSeatEventPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * TPF-214 mutation round: the limits of CardText on the cards, from both sides and in each place a card applies
 * one: a board or seat message at the body limit, a headline at the headline limit on the submission, TEA and board
 * cards (linked, bold and top-level text), the 3000 cap of a text object and of the top-level text, and the block
 * kinds of the two cards that carry a body.
 */
class SlackCardLimitsTest {

	private static final UUID TASK = UUID.fromString("12121212-1212-1212-1212-121212121212");
	private static final UUID BOARD = UUID.fromString("13131313-1313-1313-1313-131313131313");

	private static List<Object> types(Map<String, Object> out) {
		return blocks(out).stream().map(b -> b.get("type")).toList();
	}

	private static LicenseSeatEventPayload seat(String message) {
		return new LicenseSeatEventPayload(LicenseSeatEventKind.SYNC_SKIPPED, "u@example.com", "g", message,
				Instant.parse("2026-11-22T00:00:00Z"), List.of(UUID.randomUUID()));
	}

	private static AgentBoardEventPayload board(String link, String title, String message) {
		return new AgentBoardEventPayload(BOARD, "b", TASK, title, "ALERT", message, "HUMAN_GATE", "OPERATOR", link, 45L);
	}

	private static ReleaseRef named(String componentName) {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), componentName, ComponentType.COMPONENT, UUID.randomUUID(),
				"main", ReleaseLifecycle.DRAFT, null, null, null, null, null);
	}

	// ---------- the body limit, 2900 code points ----------

	@Test
	void aSeatMessageIsCutAtTheBodyLimitInTheBlockAndInTheText() {
		for (int length : new int[] { 2899, 2900, 2901, 3000 }) {
			Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat("x".repeat(length))));
			int kept = Math.min(length, CardText.MAX_BODY);
			assertEquals(List.of("*License seats*", "x".repeat(kept)), mrkdwnTexts(blocks(out)), "for " + length);
			assertEquals("License seats: " + "x".repeat(kept), text(out), "for " + length);
			assertEquals(List.of("section", "context"), types(out));
		}
	}

	@Test
	void aBoardMessageIsCutAtTheBodyLimitAndSitsInAContextBlock() {
		for (int length : new int[] { 2899, 2900, 2901, 3000 }) {
			Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
					board(AgentBoardEventPayload.taskLink(TASK), "t", "x".repeat(length))));
			assertEquals("x".repeat(Math.min(length, CardText.MAX_BODY)), mrkdwnTexts(blocks(out)).get(1), "for " + length);
			assertEquals(List.of("section", "context"), types(out));
		}
	}

	@Test
	void aBoardMessageThatIsBlankGivesNoBodyBlock() {
		for (String message : new String[] { "", "   ", "\n \t", null }) {
			Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED,
					board(AgentBoardEventPayload.taskLink(TASK), "t", message)));
			assertEquals(List.of("section"), types(out), String.valueOf(message));
		}
	}

	// ---------- the headline limit, 600 code points ----------

	@Test
	void aBoardHeadlineIsCutAtTheHeadlineLimitLinkedBoldAndInTheText() {
		String link = AgentBoardEventPayload.taskLink(TASK);
		AgentBoardEventPayload p = board(link, "t".repeat(700), "m");
		String headline = AgentBoardRenderSupport.headline(NotificationEventType.AGENT_TASK_RETURNED, p);
		String cut = headline.substring(0, CardText.MAX_HEADLINE);
		Map<String, Object> linked = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED, p));
		assertEquals("<" + BASE + link + "|" + cut + ">", mrkdwnTexts(blocks(linked)).get(0));
		assertEquals(cut, text(linked));
		Map<String, Object> bold = UNLINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED, p));
		assertEquals("*" + cut + "*", mrkdwnTexts(blocks(bold)).get(0));
		assertEquals(cut, text(bold));
	}

	@Test
	void aBoardHeadlineOfExactlyTheLimitOrOneUnderIsKeptWhole() {
		String link = AgentBoardEventPayload.taskLink(TASK);
		AgentBoardEventPayload probe = board(link, "", "m");
		int fixedPart = AgentBoardRenderSupport.headline(NotificationEventType.AGENT_TASK_RETURNED, probe).length();
		for (int length : new int[] { CardText.MAX_HEADLINE - 1, CardText.MAX_HEADLINE }) {
			AgentBoardEventPayload p = board(link, "t".repeat(length - fixedPart), "m");
			String headline = AgentBoardRenderSupport.headline(NotificationEventType.AGENT_TASK_RETURNED, p);
			assertEquals(length, headline.length());
			Map<String, Object> out = LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED, p));
			assertEquals(headline, text(out));
			assertEquals("<" + BASE + link + "|" + headline + ">", mrkdwnTexts(blocks(out)).get(0));
		}
		AgentBoardEventPayload over = board(link, "t".repeat(CardText.MAX_HEADLINE + 1 - fixedPart), "m");
		String headline = AgentBoardRenderSupport.headline(NotificationEventType.AGENT_TASK_RETURNED, over);
		assertEquals(CardText.MAX_HEADLINE + 1, headline.length());
		assertEquals(headline.substring(0, CardText.MAX_HEADLINE),
				text(LINKED.format(event(NotificationEventType.AGENT_TASK_RETURNED, over))));
	}

	@Test
	void aSubmissionHeadlineIsCutAtTheHeadlineLimit() {
		ReleaseSubmissionPayload p = new ReleaseSubmissionPayload(named("c".repeat(700)), UUID.randomUUID(),
				PackageKind.FDA_PREMARKET, SubmissionState.FINAL, 2, SubmissionActKind.FINALIZE);
		Map<String, Object> out = LINKED.format(event(NotificationEventType.RELEASE_SUBMISSION_CREATED, p));
		assertEquals(":clipboard: " + p.headline().substring(0, CardText.MAX_HEADLINE), text(out));
	}

	@Test
	void aTeaHeadlineIsCutAtTheHeadlineLimit() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(named("c".repeat(700)), UUID.randomUUID(),
				TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC, "https://tea.test/x", 0);
		Map<String, Object> out = LINKED.format(event(NotificationEventType.RELEASE_TEA_PUBLISHED, p));
		assertEquals(":globe_with_meridians: " + p.headline().substring(0, CardText.MAX_HEADLINE), text(out));
	}

	// ---------- the 3000 cap of a text object and of the top-level text ----------

	@Test
	void aTextObjectIsCutAtThe3000CharacterCapWithoutHalfAnEntity() {
		// "x" and 800 entities of four characters: the 3000th character is the third of an entity
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat("x" + "<".repeat(800))));
		assertEquals("x" + "&lt;".repeat(749), mrkdwnTexts(blocks(out)).get(1));
	}

	@Test
	void theTopLevelTextIsCutAtThe3000CharacterCapWithoutHalfAnEntity() {
		// "License seats: xx" is 17 characters and 745 entities end at 2997; the 3001st character ends an entity
		Map<String, Object> out = LINKED.format(event(NotificationEventType.LICENSE_SEAT_EVENT, seat("xx" + "<".repeat(800))));
		assertEquals("License seats: xx" + "&lt;".repeat(745), text(out));
	}
}
