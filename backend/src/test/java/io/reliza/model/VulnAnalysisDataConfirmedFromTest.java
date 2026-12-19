/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-165 T-5: the provenance of a confirmed entry is on the first entry, round-trips through {@link Utils#OM} as the
 * service stores a record, is not carried to a later entry, and reads null from a stored record without it.
 */
class VulnAnalysisDataConfirmedFromTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID ORG_RECORD = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
	private static final ZonedDateTime ENTRY_AT = ZonedDateTime.parse("2026-10-01T08:15:42.123456Z");

	private static VulnAnalysisData created() {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "Not loaded.", null, null,
				null, AssessmentFields.NONE, WU);
	}

	/** As the service stores and reads a record: Utils.OM to a map and back. */
	private static VulnAnalysisData roundTrip(VulnAnalysisData vad) {
		Map<String, Object> stored = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		return Utils.OM.convertValue(stored, VulnAnalysisData.class);
	}

	@Test
	void aConfirmedFirstEntryRoundTrips() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setConfirmedFrom(new ConfirmedFrom(ORG_RECORD, ENTRY_AT));
		VulnAnalysisData read = roundTrip(vad);
		ConfirmedFrom from = read.getAnalysisHistory().get(0).getConfirmedFrom();
		assertEquals(ORG_RECORD, from.analysis());
		assertEquals(ENTRY_AT.toInstant(), from.entryAt().toInstant());
	}

	@Test
	void anUpdateAddsAnEntryWithoutTheProvenance() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setConfirmedFrom(new ConfirmedFrom(ORG_RECORD, ENTRY_AT));
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Reachable after all.", null, null, null, null,
				AssessmentFields.NONE, WU);
		VulnAnalysisData read = roundTrip(vad);
		assertEquals(2, read.getAnalysisHistory().size());
		assertEquals(ORG_RECORD, read.getAnalysisHistory().get(0).getConfirmedFrom().analysis());
		assertNull(read.getAnalysisHistory().get(1).getConfirmedFrom());
	}

	@Test
	void anOrdinaryEntryHasNone() {
		assertNull(roundTrip(created()).getAnalysisHistory().get(0).getConfirmedFrom());
	}

	@Test
	void aStoredRecordWithoutThePropertyReadsNull() {
		Map<String, Object> stored = Utils.OM.convertValue(created(), new TypeReference<Map<String, Object>>() {});
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) stored.get("analysisHistory");
		history.get(0).remove("confirmedFrom");
		assertEquals(false, history.get(0).containsKey("confirmedFrom"));
		VulnAnalysisData read = Utils.OM.convertValue(stored, VulnAnalysisData.class);
		assertNull(read.getAnalysisHistory().get(0).getConfirmedFrom());
		assertEquals("Not loaded.", read.getAnalysisHistory().get(0).getDetails());
	}
}
