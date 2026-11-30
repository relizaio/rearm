/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * TPF-183 T-203 (design 3.2): what the notification code asks of the event type. An upstream alert is actionable (sent
 * at once, outside the digest batching and the rolling cap) and names no affected component (a team's
 * owned-component subscription must not offer it).
 */
public class UpstreamAlertEventTypeTest {

	@Test
	public void anUpstreamAlertIsActionableAndHasNoAffectedComponents() {
		assertTrue(NotificationEventType.UPSTREAM_ALERT.isActionable());
		assertFalse(NotificationEventType.UPSTREAM_ALERT.carriesAffectedComponents());
		assertFalse(NotificationEventType.UPSTREAM_ALERT.isAgentBoardEvent());
	}
}
