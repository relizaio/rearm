/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.RELEASE;
import static io.reliza.service.TeamsCardTestSupport.UNLINKED;
import static io.reliza.service.TeamsCardTestSupport.actionUrls;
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
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseLifecycleChangedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;

/**
 * TPF-214 T-381: the seven release cards with the hostile value in every value of inventory rows 13 to 23, as exact
 * text of every TextBlock, fact title and fact value; row 22 (the BOM purl) is a fact title. The commit message is cut
 * at 200 code points before the escape. The commit link (row 16) is not shown on Teams.
 */
class TeamsReleaseCardEncodingTest {

	private static final String COMMIT = "https://git.test/r/commit/abc";
	private static final String TEA = "https://tea.test/tea/v1/componentRelease/" + RELEASE;
	private static final String ACTION = BASE + "/release/show/" + RELEASE;

	private static Map<String, Object> render(NotificationEventType type, Object payload) {
		return LINKED.format(event(type, payload));
	}

	private static List<List<String>> withFirst(List<String> first) {
		List<List<String>> all = new ArrayList<>();
		all.add(first);
		all.addAll(hostileReleaseFacts());
		return all;
	}

	private static void assertNoCommitLink(Map<String, Object> out) {
		assertFalse(String.valueOf(out).contains("git.test"), "the commit link is not shown on Teams");
	}

	@Test
	void releaseCreated() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(hostileRelease(COMMIT), false));
		assertEquals(List.of("New component release created", hostileTitle()), textBlocks(out));
		assertEquals(withFirst(fact("Lifecycle", "DRAFT")), facts(out));
		assertEquals(List.of(ACTION), actionUrls(out));
		assertNoCommitLink(out);
	}

	@Test
	void releaseLifecycleChanged() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_LIFECYCLE_CHANGED,
				new ReleaseLifecycleChangedPayload(hostileRelease(COMMIT), ReleaseLifecycle.DRAFT, ReleaseLifecycle.ASSEMBLED));
		String verb = new NotificationLabelProvider().humanizeLifecycleVerb(ReleaseLifecycle.ASSEMBLED);
		assertEquals(List.of("Component release " + verb, hostileTitle()), textBlocks(out));
		assertEquals(withFirst(fact("Lifecycle", "DRAFT \u2192 ASSEMBLED")), facts(out));
		assertNoCommitLink(out);
	}

	@Test
	void releaseBomDiff() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_BOM_DIFF, new ReleaseBomDiffPayload(
				hostileRelease(COMMIT), List.of(new BomComponentChange(ht("pa"), ht("va"))),
				List.of(new BomComponentChange(ht("pr"), ht("vr")))));
		assertEquals(List.of("BOM diff on component", hostileTitle(), "Added components", "Removed components"),
				textBlocks(out));
		List<List<String>> expected = new ArrayList<>(hostileReleaseFacts());
		expected.add(fact(et("pa"), et("va")));
		expected.add(fact(et("pr"), et("vr")));
		assertEquals(expected, facts(out));
	}

	@Test
	void releaseSubmissions() {
		// FDAW-93 retired SubmissionActOutcome: the two package acts are FINALIZE and CANCEL (merged in FDAW-144)
		for (SubmissionActKind act : List.of(SubmissionActKind.FINALIZE, SubmissionActKind.CANCEL)) {
			NotificationEventType type = SubmissionActKind.CANCEL == act
					? NotificationEventType.RELEASE_SUBMISSION_WITHDRAWN : NotificationEventType.RELEASE_SUBMISSION_CREATED;
			SubmissionState state = SubmissionActKind.CANCEL == act ? SubmissionState.CANCELLED : SubmissionState.FINAL;
			ReleaseSubmissionPayload p = new ReleaseSubmissionPayload(hostileRelease(COMMIT), UUID.randomUUID(),
					PackageKind.FDA_PREMARKET, state, 2, act);
			Map<String, Object> out = render(type, p);
			String what = SubmissionActKind.CANCEL == act ? "cancelled" : "finalized (new version)";
			assertEquals(List.of("Release " + hostileTitle() + ": FDA premarket submission v2 " + what), textBlocks(out));
			assertEquals(hostileReleaseFacts(), facts(out));
			assertEquals(List.of(ACTION), actionUrls(out));
		}
	}

	@Test
	void releaseTeaPublished() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(hostileRelease(COMMIT), UUID.randomUUID(),
				TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC, TEA, 0);
		Map<String, Object> out = render(NotificationEventType.RELEASE_TEA_PUBLISHED, p);
		assertEquals(List.of("Release " + hostileTitle() + " published on TEA (collection version 3, PUBLIC)"),
				textBlocks(out));
		assertEquals(withFirst(fact("TEA URL", TEA)), facts(out), "the TEA URL is a value shown as text, as at the base");
	}

	@Test
	void releaseTeaPublishedWithAHostileUrl() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(hostileRelease(COMMIT), UUID.randomUUID(),
				TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC, ht("tea"), 0);
		assertEquals(fact("TEA URL", et("tea")), facts(render(NotificationEventType.RELEASE_TEA_PUBLISHED, p)).get(0));
	}

	@Test
	void releaseTeaHidden() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(hostileRelease(COMMIT), UUID.randomUUID(),
				TeaPublicationState.HIDDEN, null, null, null, 0);
		Map<String, Object> out = render(NotificationEventType.RELEASE_TEA_HIDDEN, p);
		assertEquals(List.of("Release " + hostileTitle() + " hidden from TEA"), textBlocks(out));
		assertEquals(hostileReleaseFacts(), facts(out));
	}

	@Test
	void withLinksOffTheCardsAreTheSameWithoutTheAction() {
		Map<String, Object> out = UNLINKED.format(event(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(hostileRelease(COMMIT), false)));
		assertEquals(List.of("New component release created", hostileTitle()), textBlocks(out));
		assertEquals(withFirst(fact("Lifecycle", "DRAFT")), facts(out));
		assertEquals(List.of(), actionUrls(out));
	}

	private static ReleaseRef withMessage(String message) {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(),
				null, null, "abc1234", null, message, null, null);
	}

	@Test
	void theCommitMessageIsCutAt200BeforeItIsEscaped() {
		Map<String, Object> plain = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(withMessage("m".repeat(300)), false));
		assertEquals(List.of(fact("Commit", "abc1234 \u2014 " + "m".repeat(200))), facts(plain));
		Map<String, Object> links = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(withMessage("](".repeat(150)), false));
		assertEquals(List.of(fact("Commit", "abc1234 \u2014 " + "]\\(".repeat(100))), facts(links),
				"cut to 100 pairs first, then every pair escaped");
	}
}
