/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import java.util.Map;
import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;

/** FDAW-21 row 24 (REQ-400): a draft diff stored before the value comparison reads as not compared, never null. */
class DraftDiffJsonTest {

	private static final String STORED_BEFORE = "{\"baseline\":{\"submission\":\"00000000-0000-0000-0000-000000000001\","
			+ "\"version\":1},\"added\":[],\"addedCount\":0,\"removed\":[],\"removedCount\":0,\"changed\":[],"
			+ "\"changedCount\":0,\"supportChanged\":[],\"supportChangedCount\":0,\"findingsCompared\":false,"
			+ "\"findingsAdded\":[],\"findingsAddedCount\":0,\"findingsRemoved\":[],\"findingsRemovedCount\":0}";

	@Test
	void aRecordWithoutTheValueKeysReadsNotComparedAndEmptyThroughBothMappers() throws Exception {
		DraftDiff a = Utils.OM.readValue(STORED_BEFORE, DraftDiff.class);
		assertFalse(a.valuesCompared());
		assertEquals(List.of(), a.valuesChanged());
		assertEquals(0, a.valuesChangedCount());
		DraftDiff b = Utils.JSONB_OM.readValue(STORED_BEFORE, DraftDiff.class);
		assertFalse(b.valuesCompared());
		assertEquals(List.of(), b.valuesChanged());
		// the draft record's own read: a stored map converted by the record mapper (SubmissionDraftData.dataFromRecord)
		DraftDiff c = Utils.OM.convertValue(Utils.OM.readValue(STORED_BEFORE, Map.class), DraftDiff.class);
		assertFalse(c.valuesCompared());
		assertEquals(List.of(), c.valuesChanged());
		assertEquals(0, c.valuesChangedCount());
	}

	@Test
	void theValuesRoundTrip() throws Exception {
		DraftDiff d = Utils.OM.readValue(STORED_BEFORE, DraftDiff.class).withValues(true,
				List.of(new DraftDiffValueChange("k", "supplier", null, "Acme [manual]")), 1, 1);
		DraftDiff back = Utils.JSONB_OM.readValue(Utils.JSONB_OM.writeValueAsString(d), DraftDiff.class);
		assertTrue(back.valuesCompared());
		assertEquals(d.valuesChanged(), back.valuesChanged());
		assertEquals(1, back.valuesChangedCount());
		// FDAW-372 T-7: the summary count survives the JSONB round trip
		assertEquals(1, back.summaryValuesChangedCount());
	}

	/** FDAW-372 T-7: a build made before ReARM counted value changes, or not compared, has no summary count. */
	@Test
	void theSummaryCountIsNullWhenNotCountedOrNotCompared() throws Exception {
		String comparedBefore = STORED_BEFORE.substring(0, STORED_BEFORE.length() - 1)
				+ ",\"valuesCompared\":true,\"valuesChanged\":[],\"valuesChangedCount\":2}";
		DraftDiff a = Utils.JSONB_OM.readValue(comparedBefore, DraftDiff.class);
		assertTrue(a.valuesCompared());
		assertNull(a.summaryValuesChangedCount());
		String notCompared = STORED_BEFORE.substring(0, STORED_BEFORE.length() - 1)
				+ ",\"valuesCompared\":false,\"valuesChanged\":[],\"valuesChangedCount\":0,"
				+ "\"summaryValuesChangedCount\":3}";
		assertNull(Utils.JSONB_OM.readValue(notCompared, DraftDiff.class).summaryValuesChangedCount());
		assertNull(Utils.OM.readValue(STORED_BEFORE, DraftDiff.class).withValues(false, List.of(), 0, 3)
				.summaryValuesChangedCount());
		DraftDiff fourteen = new DraftDiff(null, List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0, false, List.of(),
				0, List.of(), 0);
		assertNull(fourteen.summaryValuesChangedCount());
	}
}
