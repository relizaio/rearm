/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.AT;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.ORG;
import static io.reliza.service.TeamsCardTestSupport.UNLINKED;
import static io.reliza.service.TeamsCardTestSupport.et;
import static io.reliza.service.TeamsCardTestSupport.ht;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * TPF-214 T-383: the two instance cards with the hostile value in every value of inventory rows 28 to 36, as exact
 * text: the title is one link to the instance with the escaped label, each item TextBlock holds its component and
 * release links with escaped labels, and in every TextBlock each {@code ](} is followed by the test base URI.
 */
class TeamsInstanceCardEncodingTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");
	private static final UUID COMPONENT = UUID.fromString("77777777-7777-7777-7777-777777777777");
	private static final UUID RELEASE_A = UUID.fromString("88888888-8888-8888-8888-888888888888");
	private static final UUID RELEASE_B = UUID.fromString("99999999-9999-9999-9999-999999999999");

	private static List<InstanceDeploymentItem> items() {
		return List.of(
				new InstanceDeploymentItem(ComponentType.COMPONENT, ht("nm1"), ht("ns1"), UpdateStatus.ERROR, ht("v1"),
						ht("fr1"), ht("rs1"), COMPONENT, RELEASE_A),
				new InstanceDeploymentItem(ComponentType.PRODUCT, ht("nm2"), ht("ns2"), UpdateStatus.CONVERGED, ht("v2"),
						ht("fr2"), ht("rs2"), COMPONENT, RELEASE_B));
	}

	private static InstanceDeploymentChangedPayload payload() {
		return new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, ht("uri"), ht("name"), ht("env"),
				"STANDALONE_INSTANCE"), 1, 2, items(), List.of("ERROR", "CONVERGED"), NotificationSeverity.HIGH);
	}

	private static String meta() {
		return InstanceDeploymentRenderSupport.summarize(items()) + "  |  Env: " + et("env") + "  |  Settled "
				+ AT.toInstant();
	}

	private static String linkedItem(String n, String glyph, String type, UUID release) {
		return glyph + " " + type + ": [" + et("nm" + n) + "](" + BASE + "/componentsOfOrg/" + ORG + "/" + COMPONENT
				+ "). Namespace: " + et("ns" + n) + ". Version: " + et("fr" + n) + " -> [" + et("v" + n) + "](" + BASE
				+ "/release/show/" + release + "). Reason: " + et("rs" + n);
	}

	private static String plainItem(String n, String glyph, String type) {
		return glyph + " " + type + ": " + et("nm" + n) + ". Namespace: " + et("ns" + n) + ". Version: " + et("fr" + n)
				+ " -> " + et("v" + n) + ". Reason: " + et("rs" + n);
	}

	@Test
	void instanceDeploymentFailedWithLinks() {
		List<String> texts = textBlocks(LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_FAILED, payload())));
		assertEquals(List.of("Deployment error on instance [" + et("uri") + "](" + BASE + "/instancesOfOrg/" + ORG + "/"
				+ INSTANCE + ")", meta(), linkedItem("1", "\u274C", "Component", RELEASE_A),
				linkedItem("2", "\u2705", "Product", RELEASE_B)), texts);
		assertEveryLinkIsReArms(texts);
	}

	@Test
	void instanceDeploymentChangedWithLinksOff() {
		List<String> texts = textBlocks(UNLINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED,
				payload())));
		assertEquals(List.of("Event for the instance " + et("uri"), meta(), plainItem("1", "\u274C", "Component"),
				plainItem("2", "\u2705", "Product")), texts);
		for (String t : texts) assertFalse(t.contains("]("), t);
	}

	@Test
	void oneTextBlockPerItemAndNoLineFeed() {
		for (TeamsAdaptiveCardFormatter f : List.of(LINKED, UNLINKED)) {
			List<String> texts = textBlocks(f.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, payload())));
			assertEquals(2 + items().size(), texts.size(), "title, meta, one per item");
			for (String t : texts) assertFalse(t.contains("\n"), t);
		}
	}

	@Test
	void theInstanceNameIsTheLabelWhenThereIsNoUri() {
		InstanceDeploymentChangedPayload p = new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, null, ht("name"),
				null, null), 0, 0, List.of(), List.of(), NotificationSeverity.LOW);
		List<String> texts = textBlocks(LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, p)));
		assertEquals("Event for the instance [" + et("name") + "](" + BASE + "/instancesOfOrg/" + ORG + "/" + INSTANCE
				+ ")", texts.get(0));
	}

	private static void assertEveryLinkIsReArms(List<String> texts) {
		int links = 0;
		for (String t : texts) {
			for (int i = t.indexOf("]("); i >= 0; i = t.indexOf("](", i + 1)) {
				assertTrue(t.startsWith(BASE + "/", i + 2), "a destination that is not ReARM's at " + i + ": " + t);
				links++;
			}
		}
		assertEquals(5, links, "the instance, and a component and a release link per item");
	}
}
