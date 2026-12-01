/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.AT;
import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.ORG;
import static io.reliza.service.SlackCardTestSupport.UNLINKED;
import static io.reliza.service.SlackCardTestSupport.attachmentBlocks;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.es;
import static io.reliza.service.SlackCardTestSupport.event;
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
import io.reliza.model.NotificationSeverity;
import io.reliza.model.dto.UpdateStatus;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;

/**
 * TPF-214 T-373: the two instance cards with the hostile value in every value of inventory rows 28 to 36, as exact
 * text; the top-level text is the fixed sentence and the instance label, never a link token or bold marks.
 */
class SlackInstanceCardEncodingTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");
	private static final UUID COMPONENT = UUID.fromString("77777777-7777-7777-7777-777777777777");
	private static final UUID RELEASE_A = UUID.fromString("88888888-8888-8888-8888-888888888888");
	private static final UUID RELEASE_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
	private static final String DATE = "<!date^" + AT.toEpochSecond() + "^{date_short_pretty} {time}|" + AT.toInstant() + ">";

	private static List<InstanceDeploymentItem> items() {
		return List.of(
				new InstanceDeploymentItem(ComponentType.COMPONENT, hs("nm1"), hs("ns1"), UpdateStatus.ERROR, hs("v1"),
						hs("fr1"), hs("rs1"), COMPONENT, RELEASE_A),
				new InstanceDeploymentItem(ComponentType.PRODUCT, hs("nm2"), hs("ns2"), UpdateStatus.CONVERGED, hs("v2"),
						hs("fr2"), hs("rs2"), COMPONENT, RELEASE_B));
	}

	private static InstanceDeploymentChangedPayload payload() {
		return new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, hs("uri"), hs("name"), hs("env"),
				"STANDALONE_INSTANCE"), 1, 2, items(), List.of("ERROR", "CONVERGED"), NotificationSeverity.HIGH);
	}

	private static String linkedItem(String n, String emoji, String type, UUID release) {
		return "- " + emoji + " " + type + ": <" + BASE + "/componentsOfOrg/" + ORG + "/" + COMPONENT + "|" + es("nm" + n)
				+ ">. Namespace: " + es("ns" + n) + ". Version: " + es("fr" + n) + " -> <" + BASE + "/release/show/"
				+ release + "|" + es("v" + n) + ">. Reason: " + es("rs" + n);
	}

	private static String plainItem(String n, String emoji, String type) {
		return "- " + emoji + " " + type + ": " + es("nm" + n) + ". Namespace: " + es("ns" + n) + ". Version: "
				+ es("fr" + n) + " -> " + es("v" + n) + ". Reason: " + es("rs" + n);
	}

	private static String meta() {
		return InstanceDeploymentRenderSupport.summarize(items()) + "  |  Env: " + es("env") + "  |  Settled " + DATE;
	}

	@Test
	void instanceDeploymentFailedWithLinks() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_FAILED, payload()));
		assertEquals(List.of(":x: *Deployment error* on instance <" + BASE + "/instancesOfOrg/" + ORG + "/" + INSTANCE + "|"
				+ es("uri") + ">"), mrkdwnTexts(blocks(out)));
		assertEquals(List.of(meta(), linkedItem("1", ":x:", "Component", RELEASE_A) + "\n"
				+ linkedItem("2", ":white_check_mark:", "Product", RELEASE_B)), mrkdwnTexts(attachmentBlocks(out)));
		assertEquals("Deployment error on instance " + es("uri"), text(out));
	}

	@Test
	void instanceDeploymentChangedWithLinksOff() {
		Map<String, Object> out = UNLINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, payload()));
		assertEquals(List.of(":floppy_disk: *Event for the instance* *" + es("uri") + "*"), mrkdwnTexts(blocks(out)));
		assertEquals(List.of(meta(), plainItem("1", ":x:", "Component") + "\n"
				+ plainItem("2", ":white_check_mark:", "Product")), mrkdwnTexts(attachmentBlocks(out)));
		assertEquals("Event for the instance " + es("uri"), text(out));
	}

	@Test
	void theTopLevelTextHoldsNoTokenAndNoBold() {
		for (SlackBlockKitFormatter f : List.of(LINKED, UNLINKED)) {
			for (NotificationEventType type : List.of(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED,
					NotificationEventType.INSTANCE_DEPLOYMENT_FAILED)) {
				String text = text(f.format(event(type, payload())));
				String expected = (NotificationEventType.INSTANCE_DEPLOYMENT_FAILED == type
						? "Deployment error on instance " : "Event for the instance ") + es("uri");
				assertEquals(expected, text);
				assertFalse(text.contains("<") || text.contains(">"));
			}
		}
	}

	@Test
	void theInstanceNameIsTheLabelWhenThereIsNoUri() {
		InstanceDeploymentChangedPayload p = new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, null, hs("name"),
				null, null), 0, 0, List.of(), List.of(), NotificationSeverity.LOW);
		Map<String, Object> out = LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, p));
		assertEquals("Event for the instance " + es("name"), text(out));
		assertEquals(List.of(":floppy_disk: *Event for the instance* <" + BASE + "/instancesOfOrg/" + ORG + "/" + INSTANCE
				+ "|" + es("name") + ">"), mrkdwnTexts(blocks(out)));
	}
}
