/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.card;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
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
 * TPF-216 mutation round: the shape of the instance card around the text that goes into it: the colour of the title
 * by severity, the attributes of the meta line and of the items, the wrapping, and the style of the container by
 * tone. The text of every block is pinned by the encoding tests; this pins what the text block writes beside it.
 */
class TeamsCardStructureTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");

	private static Map<String, Object> instanceCard(NotificationSeverity severity, UpdateStatus status) {
		InstanceDeploymentItem item = new InstanceDeploymentItem(ComponentType.COMPONENT, "nm", "ns", status, null, null, null,
				null, null);
		InstanceDeploymentChangedPayload p = new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, null, "inst", "prod",
				null), 1, 1, List.of(item), List.of(status.name()), severity);
		return LINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, p));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> container(Map<String, Object> out) {
		List<Map<String, Object>> body = (List<Map<String, Object>>) card(out).get("body");
		assertEquals(1, body.size());
		assertEquals("Container", body.get(0).get("type"));
		return body.get(0);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> blocks(Map<String, Object> out) {
		return new ArrayList<>((List<Map<String, Object>>) container(out).get("items"));
	}

	private static List<String> attributes(Map<String, Object> block) {
		return List.of(String.valueOf(block.get("type")), String.valueOf(block.get("size")), String.valueOf(block.get("weight")),
				String.valueOf(block.get("color")), String.valueOf(block.get("wrap")), String.valueOf(block.get("isSubtle")));
	}

	@Test
	void theTitleTakesItsColourFromTheSeverity() {
		for (Map.Entry<NotificationSeverity, String> e : Map.of(NotificationSeverity.CRITICAL, "Attention",
				NotificationSeverity.HIGH, "Attention", NotificationSeverity.MEDIUM, "Warning", NotificationSeverity.LOW, "Good",
				NotificationSeverity.INFO, "Default", NotificationSeverity.NONE, "Default").entrySet()) {
			List<Map<String, Object>> blocks = blocks(instanceCard(e.getKey(), UpdateStatus.CONVERGED));
			assertEquals(List.of("TextBlock", "Large", "Bolder", e.getValue(), "true", "null"), attributes(blocks.get(0)),
					String.valueOf(e.getKey()));
		}
	}

	@Test
	void theMetaLineIsSmallLightSubtleAndTheItemsAreMedium() {
		List<Map<String, Object>> blocks = blocks(instanceCard(NotificationSeverity.HIGH, UpdateStatus.CONVERGED));
		assertEquals(3, blocks.size());
		assertEquals(List.of("TextBlock", "Small", "Lighter", "Default", "true", "true"), attributes(blocks.get(1)));
		assertEquals(List.of("TextBlock", "Medium", "Default", "Default", "true", "null"), attributes(blocks.get(2)));
	}

	@Test
	void theContainerTakesItsStyleFromTheTone() {
		assertEquals("good", container(instanceCard(NotificationSeverity.LOW, UpdateStatus.CONVERGED)).get("style"));
		assertEquals("attention", container(instanceCard(NotificationSeverity.LOW, UpdateStatus.ERROR)).get("style"));
	}
}
