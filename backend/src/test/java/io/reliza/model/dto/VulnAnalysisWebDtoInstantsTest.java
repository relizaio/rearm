/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.CorrectionReferenceEdit;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;

/**
 * FDAW-356: {@link VulnAnalysisWebDto} on a record whose dates cannot be read: a missing date of a correction/CAPA
 * reference is null (it was an empty text), and a conclusion stamp that is not an instant gives no conclusion record,
 * whose {@code concludedAt} is non-null in the schema.
 */
class VulnAnalysisWebDtoInstantsTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID EVE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final WhoUpdated BY_EVE = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, EVE, "10.0.0.2");
	private static final ZonedDateTime AT = ZonedDateTime.parse("2026-08-31T23:59:59.999999Z");
	private static final OffsetDateTime WIRE = OffsetDateTime.of(2026, 8, 31, 23, 59, 59, 999_000_000, ZoneOffset.UTC);

	private static VulnAnalysisData uncontrolled() {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.EXPLOITABLE, null, "Reachable.", List.of(AnalysisResponse.UPDATE), "Upgrade", null,
				new AssessmentFields(null, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, "No control yet.",
						null, PatchDisposition.OUT_OF_CYCLE), BY_EVE);
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	@Test
	void theReferencesDateIsItsEntrysOrNull() {
		VulnAnalysisData vad = uncontrolled();
		vad.addCorrectionReferenceEntry("CAPA-2026-014", new CorrectionReferenceEdit(EVE, "Eve Reviewer"), BY_EVE);
		last(vad).setCreatedDate(AT);
		assertEquals(new VulnAnalysisWebDto.CorrectionReferenceRecord("CAPA-2026-014", "Eve Reviewer", WIRE),
				VulnAnalysisWebDto.CorrectionReferenceRecord.of(vad));
		last(vad).setCreatedDate(null);
		assertEquals(new VulnAnalysisWebDto.CorrectionReferenceRecord("CAPA-2026-014", "Eve Reviewer", null),
				VulnAnalysisWebDto.CorrectionReferenceRecord.of(vad));
	}

	@Test
	void aStampThatIsNotAnInstantGivesNoConclusionRecord() {
		VulnAnalysisData vad = uncontrolled();
		last(vad).setConcludedAt("2026-08-31T23:59:59.999999Z");
		assertEquals(WIRE, VulnAnalysisWebDto.ConclusionRecord.of(vad).concludedAt());
		assertEquals(WIRE, VulnAnalysisWebDto.AnalysisHistoryWebDto.fromAnalysisHistory(last(vad)).getConcludedAt());
		last(vad).setConcludedAt("yesterday");
		assertNull(VulnAnalysisWebDto.ConclusionRecord.of(vad));
		assertNull(VulnAnalysisWebDto.AnalysisHistoryWebDto.fromAnalysisHistory(last(vad)).getConcludedAt());
	}
}
