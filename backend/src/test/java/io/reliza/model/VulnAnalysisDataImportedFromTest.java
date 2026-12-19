/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.dto.VulnAnalysisWebDto;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-4: where an imported entry came from (the proposal and its VEX artifact) is on
 * that entry, round-trips through {@link Utils#OM} as the service stores a record, is not carried to a later entry,
 * reads null from a stored record without it, and is exposed per entry by the web DTO.
 */
class VulnAnalysisDataImportedFromTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
	private static final ImportedFrom FROM = new ImportedFrom(UUID.fromString("00000000-0000-0000-0000-0000000000c2"),
			UUID.fromString("00000000-0000-0000-0000-0000000000d2"));

	private static VulnAnalysisData created() {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "Not loaded.", null, null,
				null, AssessmentFields.NONE, WU);
	}

	private static Map<String, Object> stored(VulnAnalysisData vad) {
		return Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
	}

	private static VulnAnalysisData roundTrip(VulnAnalysisData vad) {
		return Utils.OM.convertValue(stored(vad), VulnAnalysisData.class);
	}

	@Test
	void anImportedEntryRoundTrips() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setImportedFrom(FROM);
		assertEquals(FROM, roundTrip(vad).getAnalysisHistory().get(0).getImportedFrom());
	}

	@Test
	void anUpdateAddsAnEntryWithoutIt() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setImportedFrom(FROM);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Reachable after all.", null, null, null, null,
				AssessmentFields.NONE, WU);
		VulnAnalysisData read = roundTrip(vad);
		assertEquals(FROM, read.getAnalysisHistory().get(0).getImportedFrom());
		assertNull(read.getAnalysisHistory().get(1).getImportedFrom());
	}

	@Test
	void aStoredRecordWithoutThePropertyReadsNull() {
		Map<String, Object> stored = stored(created());
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) stored.get("analysisHistory");
		history.get(0).remove("importedFrom");
		VulnAnalysisData read = Utils.OM.convertValue(stored, VulnAnalysisData.class);
		assertNull(read.getAnalysisHistory().get(0).getImportedFrom());
		assertEquals("Not loaded.", read.getAnalysisHistory().get(0).getDetails());
	}

	@Test
	void theWebDtoExposesBothParts() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setImportedFrom(FROM);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Reachable.", null, null, null, null,
				AssessmentFields.NONE, WU);
		VulnAnalysisWebDto web = VulnAnalysisWebDto.fromVulnAnalysisData(vad);
		assertEquals(FROM.artifact(), web.getAnalysisHistory().get(0).getImportedFromArtifact());
		assertEquals(FROM.proposal(), web.getAnalysisHistory().get(0).getImportedFromProposal());
		assertNull(web.getAnalysisHistory().get(1).getImportedFromArtifact());
		assertNull(web.getAnalysisHistory().get(1).getImportedFromProposal());
	}

	/** FDAW-219 carry-over: a withdrawal after an imported entry records the withdrawal only, not the import. */
	@Test
	void aConclusionWithdrawalEntryCarriesNoImportedFrom() {
		VulnAnalysisData vad = created();
		vad.getAnalysisHistory().get(0).setImportedFrom(FROM);
		vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal("No longer holds.", null, null), WU);
		VulnAnalysisData read = roundTrip(vad);
		assertEquals(FROM, read.getAnalysisHistory().get(0).getImportedFrom());
		assertNull(read.getAnalysisHistory().get(1).getImportedFrom());
		assertEquals("No longer holds.", read.getAnalysisHistory().get(1).getConclusionWithdrawal().reason());
	}
}
