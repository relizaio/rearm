/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.FlowControl.TeaActKind;
import tools.jackson.databind.JsonNode;

/**
 * The typed view of {@code releases.flow_control} with the TEA act queue keys (task TEA-7,
 * section 4.2 case 18): every key round-trips in the shape the SQL writes, an unused flow
 * contributes no key, and a key this version does not model is tolerated.
 */
class FlowControlTest {

	private static FlowControl teaAct(UUID trigger) {
		return new FlowControl(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
				"2026-10-08T04:00:00.123456+00:00", TeaActKind.HIDE, trigger, "hide-on-reject",
				"Action 'hide-on-reject' fired by rule 'rejected'", "2026-10-08T04:00:01+00:00",
				"2026-10-08T04:01:01+00:00", 2, null);
	}

	@Test
	void everyTeaActKeyRoundTrips() throws Exception {
		UUID trigger = UUID.randomUUID();
		FlowControl fc = teaAct(trigger);
		String json = Utils.OM.writeValueAsString(fc);
		JsonNode node = Utils.OM.readTree(json);
		assertEquals("HIDE", node.get("teaActKind").asText(), "the kind as its name, which the SQL compares");
		assertEquals(trigger.toString(), node.get("teaActTrigger").asText(), "the trigger as a uuid string");
		assertEquals(fc, Utils.OM.readValue(json, FlowControl.class));
	}

	@Test
	void theRowTheSqlWritesReads() throws Exception {
		UUID trigger = UUID.randomUUID();
		String row = "{\"teaActRequestedAt\": \"2026-10-08T04:00:00.123456+00:00\", \"teaActKind\": \"PUBLISH\", "
				+ "\"teaActTrigger\": \"" + trigger + "\", \"teaActTriggerName\": \"publish\", \"teaActComment\": null, "
				+ "\"teaActFailureCount\": 3, \"autoIntegrateRequestedAt\": \"2026-10-08T04:00:00+00:00\"}";
		FlowControl fc = Utils.OM.readValue(row, FlowControl.class);
		assertEquals(TeaActKind.PUBLISH, fc.teaActKind());
		assertEquals(trigger, fc.teaActTrigger());
		assertEquals(3, fc.teaActFailureCount());
		assertNull(fc.teaActComment());
		assertEquals("2026-10-08T04:00:00+00:00", fc.autoIntegrateRequestedAt(), "the other flows' keys are untouched");
	}

	@Test
	void anUnusedFlowWritesNoKey() throws Exception {
		FlowControl fc = new FlowControl("2026-10-08T04:00:00+00:00", null, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null);
		String json = Utils.OM.writeValueAsString(fc);
		assertFalse(json.contains("teaAct"), json);
	}

	/** TPF-329 T-3224: the claim keys as the claim statement writes them read, and an unused claim writes no key. */
	@Test
	void t3224_theMetricsComputeClaimKeysRead() throws Exception {
		FlowControl fc = Utils.OM.readValue("{\"metricsComputeClaimedUntil\": \"2026-12-08 05:00:00.123456+00\", "
				+ "\"metricsComputeUnfinishedCount\": 2}", FlowControl.class);
		assertEquals("2026-12-08 05:00:00.123456+00", fc.metricsComputeClaimedUntil());
		assertEquals(2, fc.metricsComputeUnfinishedCount());
		assertNull(fc.metricsComputeFailureCount(), "the failure count is a key of its own");
		String json = Utils.OM.writeValueAsString(new FlowControl(null, null, null, null, null, null, null, null, null, null,
				"2026-12-08 05:00:00+00", 3, null, null, null, null, null, null, null, null, null, null, null));
		assertFalse(json.contains("metricsComputeClaimedUntil"), json);
		assertFalse(json.contains("metricsComputeUnfinishedCount"), json);
	}

	/** SAFE-3 REQ-302 (g5): the two pass keys round-trip in the shape the SQL writes. */
	@Test
	void theReconcilePassKeysRoundTrip() throws Exception {
		FlowControl fc = new FlowControl("2026-11-25T10:00:00+00:00", null, null, "2026-11-25T10:01:00.5+00:00",
				Boolean.TRUE, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		String json = Utils.OM.writeValueAsString(fc);
		JsonNode node = Utils.OM.readTree(json);
		assertEquals("2026-11-25T10:01:00.5+00:00", node.get("sbomReconcilePassStartedAt").asText());
		assertTrue(node.get("sbomReconcileRequestedAgain").isBoolean(), "a jsonb boolean, as 'true'::jsonb writes it");
		assertEquals(fc, Utils.OM.readValue(json, FlowControl.class));

		FlowControl fromSql = Utils.OM.readValue("{\"sbomReconcileRequestedAt\": \"2026-11-25T10:00:00+00:00\", "
				+ "\"sbomReconcilePassStartedAt\": \"2026-11-25T10:01:00+00:00\", \"sbomReconcileRequestedAgain\": true}",
				FlowControl.class);
		assertEquals("2026-11-25T10:01:00+00:00", fromSql.sbomReconcilePassStartedAt());
		assertEquals(Boolean.TRUE, fromSql.sbomReconcileRequestedAgain());
		assertFalse(Utils.OM.writeValueAsString(teaAct(UUID.randomUUID())).contains("sbomReconcilePass"),
				"an unused pass writes no key");
	}

	/** SAFE-36 u5 (REQ-3610): the not-analysable BOM count round-trips, alone and beside the reconcile keys. */
	@Test
	void theNotAnalysableBomCountRoundTrips() throws Exception {
		FlowControl fc = new FlowControl(null, null, null, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, 2);
		String json = Utils.OM.writeValueAsString(fc);
		assertEquals("{\"sbomNotAnalysableBomCount\":2}", json);
		assertEquals(fc, Utils.OM.readValue(json, FlowControl.class));

		FlowControl none = new FlowControl("2026-11-30T10:00:00+00:00", null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertFalse(Utils.OM.writeValueAsString(none).contains("sbomNotAnalysableBomCount"), "absent when null");

		FlowControl fromSql = Utils.OM.readValue("{\"sbomReconcileRequestedAt\": \"2026-11-30T10:00:00+00:00\", "
				+ "\"sbomReconcileSkipUntil\": \"2026-11-30T10:01:00+00:00\", \"sbomReconcileFailureCount\": 3, "
				+ "\"sbomReconcilePassStartedAt\": \"2026-11-30T10:00:30+00:00\", \"sbomReconcileRequestedAgain\": true, "
				+ "\"sbomNotAnalysableBomCount\": 4}", FlowControl.class);
		assertEquals("2026-11-30T10:00:00+00:00", fromSql.sbomReconcileRequestedAt());
		assertEquals("2026-11-30T10:01:00+00:00", fromSql.sbomReconcileSkipUntil());
		assertEquals(3, fromSql.sbomReconcileFailureCount());
		assertEquals("2026-11-30T10:00:30+00:00", fromSql.sbomReconcilePassStartedAt());
		assertEquals(Boolean.TRUE, fromSql.sbomReconcileRequestedAgain());
		assertEquals(4, fromSql.sbomNotAnalysableBomCount());
	}

	@Test
	void anUnknownKeyIsTolerated() throws Exception {
		FlowControl fc = Utils.OM.readValue("{\"teaActKind\": \"HIDE\", \"teaActFuture\": {\"x\": 1}}", FlowControl.class);
		assertEquals(TeaActKind.HIDE, fc.teaActKind());
	}
}
