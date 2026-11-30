/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.HL;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.RELEASE;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.commitLink;
import static io.reliza.service.SlackCardTestSupport.es;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.SlackCardTestSupport.header;
import static io.reliza.service.SlackCardTestSupport.hostileRelease;
import static io.reliza.service.SlackCardTestSupport.hostileReleaseFacts;
import static io.reliza.service.SlackCardTestSupport.hs;
import static io.reliza.service.SlackCardTestSupport.mrkdwnTexts;
import static io.reliza.service.SlackCardTestSupport.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.notifications.ApprovalRequestEntryRef;
import io.reliza.model.dto.notifications.ApprovalRequestedPayload;
import io.reliza.model.dto.notifications.ApprovalResolvedPayload;
import io.reliza.model.dto.notifications.ApprovalResolvedPayload.Resolution;
import io.reliza.model.dto.notifications.ReleaseRef;

/**
 * TPF-214 T-372: the two approval cards with the hostile value in every value of inventory rows 24 to 27 and 13 to
 * 18, as exact text; then a value with a line break (HL) as branch name, approval name and user name: the facts keep
 * their number of lines and no forged approval line appears.
 */
class SlackApprovalCardEncodingTest {

	private static final String COMMIT = "https://git.test/r/commit/abc";
	private static final String TITLE = hs("cmp") + " " + hs("ver");
	private static final String TITLE_ES = es("cmp") + " " + es("ver");
	private static final String FACTS = hostileReleaseFacts(commitLink(COMMIT));
	private static final NotificationLabelProvider LABELS = new NotificationLabelProvider();

	private static ApprovalRequestedPayload requested(ReleaseRef r, String entry, String requester) {
		return new ApprovalRequestedPayload(r, UUID.randomUUID(), UUID.randomUUID(), requester, "rq@example.com",
				List.of(new ApprovalRequestEntryRef(UUID.randomUUID(), entry),
						new ApprovalRequestEntryRef(UUID.randomUUID(), hs("a2"))),
				List.of(UUID.randomUUID()));
	}

	private static ApprovalResolvedPayload resolved(ReleaseRef r, String entry, String resolver) {
		return new ApprovalResolvedPayload(r, UUID.randomUUID(), entry, Resolution.APPROVED, UUID.randomUUID(), resolver,
				"rs@example.com", List.of(UUID.randomUUID()));
	}

	@Test
	void approvalRequestedEncodesEveryValue() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED,
				requested(hostileRelease(COMMIT), hs("a1"), hs("rq"))));
		String prefix = ":bell: Approval requested on component release: ";
		assertEquals(CardText.cutChars(prefix + TITLE, 150), header(out));
		assertEquals(prefix + TITLE_ES, text(out));
		assertEquals(List.of("*Approvals:* " + es("a1") + ", " + es("a2") + "\n*Requested by:* " + es("rq") + "\n" + FACTS),
				mrkdwnTexts(blocks(out)));
	}

	@Test
	void approvalResolvedEncodesEveryValue() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.APPROVAL_RESOLVED,
				resolved(hostileRelease(COMMIT), hs("ap"), hs("rs"))));
		String prefix = ":white_check_mark: Approval " + LABELS.humanizeResolution(Resolution.APPROVED)
				+ " on component release: ";
		assertEquals(CardText.cutChars(prefix + TITLE, 150), header(out));
		assertEquals(prefix + TITLE_ES, text(out));
		assertEquals(List.of("*Approval:* " + es("ap") + "\n*Resolved by:* " + es("rs") + "\n" + FACTS),
				mrkdwnTexts(blocks(out)));
	}

	private static ReleaseRef release(String branch, String user) {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(), branch,
				ReleaseLifecycle.DRAFT, "abc1234", COMMIT, "fix", user, "u@example.com");
	}

	private static List<String> factLines(NotificationEventType type, Object payload) {
		return Arrays.asList(mrkdwnTexts(blocks(LINKED.format(event(type, payload)))).get(0).split("\n", -1));
	}

	@Test
	void aLineBreakInANameAddsNoLineToTheFacts() {
		List<String> plainRequested = factLines(NotificationEventType.APPROVAL_REQUESTED,
				requested(release("main", "alice"), "QA", "alice"));
		List<String> hlRequested = factLines(NotificationEventType.APPROVAL_REQUESTED,
				requested(release(HL, HL), HL, HL));
		assertEquals(plainRequested.size(), hlRequested.size(), String.join("|", hlRequested));
		assertEquals("*Branch:* main *Approval:* approved", hlRequested.get(2));

		List<String> plainResolved = factLines(NotificationEventType.APPROVAL_RESOLVED,
				resolved(release("main", "bob"), "QA", "bob"));
		List<String> hlResolved = factLines(NotificationEventType.APPROVAL_RESOLVED, resolved(release(HL, HL), HL, HL));
		assertEquals(plainResolved.size(), hlResolved.size(), String.join("|", hlResolved));
		assertEquals("*Approval:* main *Approval:* approved", hlResolved.get(0), "the card's own approval line");
		for (List<String> lines : List.of(hlRequested, hlResolved)) {
			assertEquals(0, lines.stream().filter(l -> l.startsWith("*Approval:* approved")).count(),
					String.join("|", lines));
		}
	}
}
