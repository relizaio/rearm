/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;

/** FDAW-372 T-8: the sixth count of a Final version's diff summary, null when not counted, absent from JSON then. */
class DiffSummaryTest {

	static DraftDiff diff() {
		return new DraftDiff(new DraftDiffBaseline(java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"), 1),
				List.of(), 1, List.of(), 0, List.of(), 2, List.of(), 0, true, List.of(), 2, List.of(), 1);
	}

	@Test
	void ofKeepsTheCountOfAComparedBuild() {
		DiffSummary s = DiffSummary.of(diff().withValues(true, List.of(), 5, 2));
		assertEquals(new DiffSummary(1, 0, 2, 0, 3, 2), s);
	}

	@Test
	void ofIsNullForACompareBuiltBeforeTheCount() {
		assertNull(DiffSummary.of(diff().withValues(true, List.of(), 5, null)).valuesChanged());
	}

	@Test
	void ofIsNullWhenValuesWereNotCompared() {
		assertNull(DiffSummary.of(diff().withValues(false, List.of(), 0, 4)).valuesChanged());
		assertNull(DiffSummary.of(diff()).valuesChanged());
	}

	@Test
	void theJsonLeavesANullCountOut() throws Exception {
		assertEquals("{\"added\":1,\"removed\":0,\"changed\":2,\"supportChanged\":0,\"findingsChanged\":3}",
				Utils.OM.writeValueAsString(new DiffSummary(1, 0, 2, 0, 3)));
		assertEquals("{\"added\":1,\"removed\":0,\"changed\":2,\"supportChanged\":0,\"findingsChanged\":3,"
				+ "\"valuesChanged\":2}", Utils.OM.writeValueAsString(new DiffSummary(1, 0, 2, 0, 3, 2)));
		assertEquals("{\"added\":1,\"removed\":0,\"changed\":2,\"supportChanged\":0,\"findingsChanged\":3}",
				Utils.JSONB_OM.writeValueAsString(new DiffSummary(1, 0, 2, 0, 3)));
	}

	@Test
	void aStoredSummaryWithFiveKeysReadsNull() throws Exception {
		String stored = "{\"added\":1,\"removed\":0,\"changed\":2,\"supportChanged\":0,\"findingsChanged\":3}";
		assertEquals(new DiffSummary(1, 0, 2, 0, 3), Utils.OM.readValue(stored, DiffSummary.class));
		assertNull(Utils.JSONB_OM.readValue(stored, DiffSummary.class).valuesChanged());
	}
}
