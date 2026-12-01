/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.RELEASE;
import static io.reliza.service.SlackCardTestSupport.assertHeaderCut;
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
import static org.junit.jupiter.api.Assertions.assertFalse;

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
import io.reliza.model.dto.notifications.ApprovalRequestEntryRef;
import io.reliza.model.dto.notifications.ApprovalRequestedPayload;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseLifecycleChangedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * TPF-214 T-371: the seven release cards with the hostile value in every value of inventory rows 13 to 23, as exact
 * text; the commit link (clean, with delimiters, with another scheme); the commit message cut; the TEA URL as a link
 * token; the header cut of D7 on RELEASE_CREATED and on an approval card.
 */
class SlackReleaseCardEncodingTest {

	private static final String COMMIT = "https://git.test/r/commit/abc";
	private static final String TEA = "https://tea.test/tea/v1/componentRelease/" + RELEASE;
	private static final String TITLE = hs("cmp") + " " + hs("ver");
	private static final String TITLE_ES = es("cmp") + " " + es("ver");
	private static final String FACTS = hostileReleaseFacts(commitLink(COMMIT));
	private static final String ACTION = BASE + "/release/show/" + RELEASE;

	private static Map<String, Object> render(NotificationEventType type, Object payload) {
		return LINKED.format(event(type, payload));
	}

	/** The header a card shows for {@code text}: the plain text cut at 150 UTF-16 characters (D7). */
	private static String cut(String text) {
		return CardText.cutChars(text, 150);
	}

	/** Header and text of a card whose header is {@code prefix} and the release title. */
	private static void assertTitle(Map<String, Object> out, String prefix) {
		assertEquals(cut(prefix + TITLE), header(out));
		assertEquals(prefix + TITLE_ES, text(out));
	}

	@SuppressWarnings("unchecked")
	private static String button(Map<String, Object> out) {
		Map<String, Object> actions = blocks(out).get(blocks(out).size() - 1);
		assertEquals("actions", actions.get("type"));
		return (String) ((List<Map<String, Object>>) actions.get("elements")).get(0).get("url");
	}

	@Test
	void releaseCreated() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(hostileRelease(COMMIT), false));
		assertTitle(out, ":rocket: New component release created: ");
		assertEquals(List.of("*Lifecycle:* DRAFT\n" + FACTS), mrkdwnTexts(blocks(out)));
		assertEquals(ACTION, button(out));
	}

	@Test
	void releaseLifecycleChanged() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_LIFECYCLE_CHANGED,
				new ReleaseLifecycleChangedPayload(hostileRelease(COMMIT), ReleaseLifecycle.DRAFT, ReleaseLifecycle.ASSEMBLED));
		String verb = new NotificationLabelProvider().humanizeLifecycleVerb(ReleaseLifecycle.ASSEMBLED);
		assertTitle(out, ":arrows_counterclockwise: Component release " + verb + ": ");
		assertEquals(List.of("*Lifecycle:* DRAFT \u2192 ASSEMBLED\n" + FACTS), mrkdwnTexts(blocks(out)));
	}

	@Test
	void releaseBomDiff() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_BOM_DIFF, new ReleaseBomDiffPayload(
				hostileRelease(COMMIT), List.of(new BomComponentChange(hs("pa"), hs("va"))),
				List.of(new BomComponentChange(hs("pr"), hs("vr")))));
		assertTitle(out, ":mag: BOM diff on component: ");
		assertEquals(List.of(FACTS, "*Added components:*\n\u2022 " + es("pa") + " : " + es("va"),
				"*Removed components:*\n\u2022 " + es("pr") + " : " + es("vr")), mrkdwnTexts(blocks(out)));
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
			String headline = "Release " + TITLE + ": FDA premarket submission v2 " + what;
			assertEquals(headline, p.headline(), "the headline the payload composes");
			assertEquals(cut(":clipboard: " + headline), header(out));
			assertEquals(":clipboard: Release " + TITLE_ES + ": FDA premarket submission v2 " + what, text(out));
			assertEquals(List.of(FACTS), mrkdwnTexts(blocks(out)));
		}
	}

	@Test
	void releaseTeaPublished() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(hostileRelease(COMMIT), UUID.randomUUID(),
				TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC, TEA, 0);
		Map<String, Object> out = render(NotificationEventType.RELEASE_TEA_PUBLISHED, p);
		String rest = " published on TEA (collection version 3, PUBLIC)";
		assertEquals(cut(":globe_with_meridians: Release " + TITLE + rest), header(out));
		assertEquals(":globe_with_meridians: Release " + TITLE_ES + rest, text(out));
		assertEquals(List.of("*TEA URL:* <" + TEA + ">\n" + FACTS), mrkdwnTexts(blocks(out)));
	}

	@Test
	void releaseTeaHidden() {
		ReleaseTeaPublicationPayload p = new ReleaseTeaPublicationPayload(hostileRelease(COMMIT), UUID.randomUUID(),
				TeaPublicationState.HIDDEN, null, null, null, 0);
		Map<String, Object> out = render(NotificationEventType.RELEASE_TEA_HIDDEN, p);
		assertEquals(cut(":globe_with_meridians: Release " + TITLE + " hidden from TEA"), header(out));
		assertEquals(":globe_with_meridians: Release " + TITLE_ES + " hidden from TEA", text(out));
		assertEquals(List.of(FACTS), mrkdwnTexts(blocks(out)));
	}

	@Test
	void aCommitUriWithDelimitersArrivesPercentEncodedAndKeepsTheHashAsLabel() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(hostileRelease("https://git.test/r|x>y z/commit/abc"), false));
		assertEquals(List.of("*Lifecycle:* DRAFT\n" + hostileReleaseFacts(commitLink(
				"https://git.test/r%7Cx%3Ey%20z/commit/abc"))), mrkdwnTexts(blocks(out)));
	}

	@Test
	void aCommitUriOfAnotherSchemeGivesTheBareHash() {
		Map<String, Object> out = render(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(hostileRelease("javascript:alert(1)"), false));
		String facts = mrkdwnTexts(blocks(out)).get(0);
		assertEquals("*Lifecycle:* DRAFT\n" + hostileReleaseFacts(es("hash")), facts);
		assertFalse(facts.contains("javascript"));
	}

	@Test
	void theCommitMessageIsCutAt200BeforeItIsEncoded() {
		ReleaseRef r = new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(),
				null, null, "abc1234", null, "<".repeat(300), null, null);
		Map<String, Object> out = render(NotificationEventType.RELEASE_CREATED, new ReleaseCreatedPayload(r, false));
		assertEquals(List.of("*Commit:* abc1234 " + "&lt;".repeat(200)), mrkdwnTexts(blocks(out)));
	}

	private static ReleaseRef named(String componentName) {
		return new ReleaseRef(RELEASE, hs("ver"), UUID.randomUUID(), componentName, ComponentType.COMPONENT,
				UUID.randomUUID(), "main", ReleaseLifecycle.DRAFT, null, null, null, null, null);
	}

	@Test
	void theHeaderIsCutAt150CharactersOnReleaseAndApprovalCards() {
		assertHeaderCut(name -> render(NotificationEventType.RELEASE_CREATED, new ReleaseCreatedPayload(named(name), false)),
				name -> ":rocket: New component release created: " + name + " " + hs("ver"));
		assertHeaderCut(name -> render(NotificationEventType.APPROVAL_REQUESTED, new ApprovalRequestedPayload(named(name),
				UUID.randomUUID(), UUID.randomUUID(), "alice", "alice@example.com",
				List.of(new ApprovalRequestEntryRef(UUID.randomUUID(), "QA")), List.of())),
				name -> ":bell: Approval requested on component release: " + name + " " + hs("ver"));
	}
}
