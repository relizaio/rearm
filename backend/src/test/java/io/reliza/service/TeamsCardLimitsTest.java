/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.ORG;
import static io.reliza.service.TeamsCardTestSupport.RELEASE;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.PackageKind;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import io.reliza.model.dto.UpdateStatus;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * TPF-216 mutation round: the limits of the Teams cards pinned on both sides of each boundary: the headline of the
 * submission and the TEA card (600 code points, at 599, 600, 601 and 602), and the label of every link of the instance
 * card (300 code points). The board headline, the two bodies and the commit message are pinned in the encoding tests.
 */
class TeamsCardLimitsTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");
	private static final UUID COMPONENT = UUID.fromString("77777777-7777-7777-7777-777777777777");
	private static final UUID RELEASE_A = UUID.fromString("88888888-8888-8888-8888-888888888888");

	private static ReleaseRef release(String version) {
		return new ReleaseRef(RELEASE, version, UUID.randomUUID(), "c", ComponentType.COMPONENT, UUID.randomUUID(), null, null,
				null, null, null, null, null);
	}

	private static ReleaseSubmissionPayload submission(ReleaseRef r) {
		return new ReleaseSubmissionPayload(r, UUID.randomUUID(), PackageKind.FDA_PREMARKET, SubmissionState.FINAL, 2,
				SubmissionActKind.FINALIZE);
	}

	private static ReleaseTeaPublicationPayload tea(ReleaseRef r) {
		return new ReleaseTeaPublicationPayload(r, UUID.randomUUID(), TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC,
				null, 0);
	}

	/** A release whose version makes the headline exactly {@code length} characters long. */
	private static ReleaseRef releaseWithHeadlineOf(int length, Function<ReleaseRef, String> headline) {
		int base = headline.apply(release("")).length();
		return release("v".repeat(length - base));
	}

	private static void assertHeadlineLimit(NotificationEventType type, Function<ReleaseRef, Object> payload,
			Function<ReleaseRef, String> headline) {
		for (int length : List.of(599, 600, 601, 602, 1500)) {
			ReleaseRef r = releaseWithHeadlineOf(length, headline);
			String full = headline.apply(r);
			assertEquals(length, full.length(), "the fixture");
			String shown = textBlocks(LINKED.format(event(type, payload.apply(r)))).get(0);
			assertEquals(full.substring(0, Math.min(length, CardText.MAX_HEADLINE)), shown, "a headline of " + length);
		}
	}

	@Test
	void theSubmissionHeadlineIsCutAt600CodePointsOnBothSides() {
		assertHeadlineLimit(NotificationEventType.RELEASE_SUBMISSION_CREATED, TeamsCardLimitsTest::submission,
				r -> submission(r).headline());
	}

	@Test
	void theTeaHeadlineIsCutAt600CodePointsOnBothSides() {
		assertHeadlineLimit(NotificationEventType.RELEASE_TEA_PUBLISHED, TeamsCardLimitsTest::tea, r -> tea(r).headline());
	}

	@Test
	void aSubmissionHeadlineIsCutBeforeItIsEscapedAndALinkSplitAtTheCutIsNotEscaped() {
		// "](" at the characters 599 and 600 of the headline: the cut leaves the bracket alone at the end
		int prefix = "Release c ".length();
		ReleaseRef split = release("v".repeat(CardText.MAX_HEADLINE - 1 - prefix) + "](vv");
		String full = submission(split).headline();
		assertEquals(']', full.charAt(CardText.MAX_HEADLINE - 1));
		assertEquals('(', full.charAt(CardText.MAX_HEADLINE));
		String shown = textBlocks(LINKED.format(event(NotificationEventType.RELEASE_SUBMISSION_CREATED, submission(split))))
				.get(0);
		assertEquals(full.substring(0, CardText.MAX_HEADLINE), shown, "the cut text ends with the bracket and has no backslash");
		ReleaseRef inside = release("v".repeat(CardText.MAX_HEADLINE - 2 - prefix) + "](vv");
		String shown2 = textBlocks(LINKED.format(event(NotificationEventType.RELEASE_SUBMISSION_CREATED, submission(inside))))
				.get(0);
		assertEquals(CardText.MAX_HEADLINE + 1, shown2.length(), "a pair inside the cut is escaped: one more character");
		assertEquals("]\\(", shown2.substring(CardText.MAX_HEADLINE - 2));
	}

	// ---------- the links of the instance card ----------

	private static Map<String, Object> instanceCard(String uri, String name, String version) {
		InstanceDeploymentItem item = new InstanceDeploymentItem(ComponentType.COMPONENT, name, "ns", UpdateStatus.CONVERGED,
				version, null, null, COMPONENT, RELEASE_A);
		InstanceDeploymentChangedPayload p = new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, uri, "i", null,
				null), 1, 1, List.of(item), List.of("CONVERGED"), NotificationSeverity.LOW);
		return LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, p));
	}

	@Test
	void everyLinkLabelOfTheInstanceCardIsCutAt300CodePointsOnBothSides() {
		for (int length : List.of(299, 300, 301, 302)) {
			String label = "x".repeat(length);
			String shown = "x".repeat(Math.min(length, 300));
			List<String> texts = textBlocks(instanceCard(label, label, label));
			String instanceLink = "[" + shown + "](" + BASE + "/instancesOfOrg/" + ORG + "/" + INSTANCE + ")";
			assertEquals("Event for the instance " + instanceLink, texts.get(0), "the instance label of " + length);
			String componentLink = "[" + shown + "](" + BASE + "/componentsOfOrg/" + ORG + "/" + COMPONENT + ")";
			String versionLink = "[" + shown + "](" + BASE + "/release/show/" + RELEASE_A + ")";
			assertEquals("\u2705 Component: " + componentLink + ". Namespace: ns. Version: " + versionLink, texts.get(texts.size() - 1),
					"the component name and the version of " + length);
		}
	}
}
