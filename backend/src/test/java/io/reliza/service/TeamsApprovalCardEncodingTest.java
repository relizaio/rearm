/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.HL;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.RELEASE;
import static io.reliza.service.TeamsCardTestSupport.et;
import static io.reliza.service.TeamsCardTestSupport.fact;
import static io.reliza.service.TeamsCardTestSupport.facts;
import static io.reliza.service.TeamsCardTestSupport.hostileRelease;
import static io.reliza.service.TeamsCardTestSupport.hostileReleaseFacts;
import static io.reliza.service.TeamsCardTestSupport.hostileTitle;
import static io.reliza.service.TeamsCardTestSupport.ht;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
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
 * TPF-214 T-382: the two approval cards with the hostile value in every value of inventory rows 24 to 27 and 13 to
 * 18, as exact text; then a value with a line break (HL) as branch name, approval name and user name: every fact value
 * is one line.
 */
class TeamsApprovalCardEncodingTest {

	private static final String COMMIT = "https://git.test/r/commit/abc";
	private static final NotificationLabelProvider LABELS = new NotificationLabelProvider();

	private static ApprovalRequestedPayload requested(ReleaseRef r, String entry, String requester) {
		return new ApprovalRequestedPayload(r, UUID.randomUUID(), UUID.randomUUID(), requester, "rq@example.com",
				List.of(new ApprovalRequestEntryRef(UUID.randomUUID(), entry),
						new ApprovalRequestEntryRef(UUID.randomUUID(), ht("a2"))),
				List.of(UUID.randomUUID()));
	}

	private static ApprovalResolvedPayload resolved(ReleaseRef r, String entry, String resolver) {
		return new ApprovalResolvedPayload(r, UUID.randomUUID(), entry, Resolution.APPROVED, UUID.randomUUID(), resolver,
				"rs@example.com", List.of(UUID.randomUUID()));
	}

	private static List<List<String>> then(List<List<String>> first) {
		List<List<String>> all = new ArrayList<>(first);
		all.addAll(hostileReleaseFacts());
		return all;
	}

	@Test
	void approvalRequestedEscapesEveryValue() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED,
				requested(hostileRelease(COMMIT), ht("a1"), ht("rq"))));
		assertEquals(List.of("Approval requested on component release", hostileTitle()), textBlocks(out));
		assertEquals(then(List.of(fact("Approvals", et("a1") + ", " + et("a2")), fact("Requested by", et("rq")))),
				facts(out));
	}

	@Test
	void approvalResolvedEscapesEveryValue() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.APPROVAL_RESOLVED,
				resolved(hostileRelease(COMMIT), ht("ap"), ht("rs"))));
		assertEquals(List.of("Approval " + LABELS.humanizeResolution(Resolution.APPROVED) + " on component release",
				hostileTitle()), textBlocks(out));
		assertEquals(then(List.of(fact("Approval", et("ap")), fact("Resolved by", et("rs")))), facts(out));
	}

	private static ReleaseRef release(String branch, String user) {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(), branch,
				ReleaseLifecycle.DRAFT, "abc1234", COMMIT, "fix", user, "u@example.com");
	}

	@Test
	void aLineBreakInANameAddsNoLineToAFact() {
		List<List<String>> requested = facts(LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED,
				requested(release(HL, HL), HL, HL))));
		List<List<String>> resolved = facts(LINKED.format(event(NotificationEventType.APPROVAL_RESOLVED,
				resolved(release(HL, HL), HL, HL))));
		assertEquals(fact("Branch", "main *Approval:* approved"), requested.get(2));
		assertEquals(fact("Approval", "main *Approval:* approved"), resolved.get(0));
		for (List<List<String>> facts : List.of(requested, resolved)) {
			for (List<String> f : facts) {
				assertFalse(f.get(0).contains("\n") || f.get(1).contains("\n"), String.valueOf(f));
			}
		}
	}
}
