/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-227 T-10: the carry rule of the correction/CAPA reference in {@link VulnAnalysisData}:
 * {@code addCorrectionReferenceEntry} restates the newest assessment, keeps the conclusion stamp and the awareness
 * value and sets the reference with its editor; every other writer carries the value without the editor; the keys are
 * boxed (JSON stored before FDAW-227 reads null and writes back without them) and the mirror takes part in equals;
 * {@link Awareness#assessingEntryOf} walks back over a reference entry (THREAT_MODEL threat 7).
 */
class VulnAnalysisDataCorrectionReferenceTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID EVE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, "10.0.0.1");
	private static final WhoUpdated BY_EVE = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, EVE, "10.0.0.2");
	private static final String REF = "CAPA-2026-014";
	private static final CorrectionReferenceEdit EDIT = new CorrectionReferenceEdit(EVE, "Eve Reviewer");
	private static final Awareness.Value COMPUTED = new Awareness.Value("2026-10-01T00:00:00.000000Z",
			AwarenessSource.FIRST_ATTRIBUTED, null);
	private static final Awareness.Value MANUAL = new Awareness.Value("2026-08-01T00:00:00.000000Z",
			AwarenessSource.MANUAL, "Supplier email of 2026-08-01");
	private static final AssessmentFields NOT_ACCEPTABLE = new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS,
			RiskLevel.HIGH, List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation")),
			ResidualRiskAcceptability.NOT_ACCEPTABLE, "No control in place yet.", "SRMR-014",
			PatchDisposition.OUT_OF_CYCLE);

	private static VulnAnalysisData uncontrolled() {
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				RELEASE, RELEASE, null, null, AnalysisState.EXPLOITABLE, null, "Reachable.",
				List.of(AnalysisResponse.UPDATE), "Upgrade", "Close the port", NOT_ACCEPTABLE, BY_DANA);
		vad.setSeverity(VulnerabilitySeverity.HIGH);
		vad.recordAwareness(COMPUTED, null);
		return vad;
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	private static void assertCarried(VulnAnalysisData vad, String ref) {
		assertEquals(ref, vad.getCorrectionReference());
		assertEquals(ref, last(vad).getCorrectionReference());
		assertNull(last(vad).getCorrectionReferenceEdit());
	}

	@Test
	void aReferenceEntryRestatesTheAssessment() {
		VulnAnalysisData vad = uncontrolled();
		VulnAnalysisData.AnalysisHistory before = last(vad);
		ConcludedBy concludedBy = vad.getConcludedBy();
		String concludedAt = vad.getConcludedAt();
		assertTrue(null != concludedAt);
		vad.addCorrectionReferenceEntry(REF, EDIT, BY_EVE);
		assertEquals(2, vad.getAnalysisHistory().size());
		VulnAnalysisData.AnalysisHistory e = last(vad);
		assertEquals(before.getState(), e.getState());
		assertEquals(before.getJustification(), e.getJustification());
		assertEquals(before.getDetails(), e.getDetails());
		assertEquals(before.getSeverity(), e.getSeverity());
		assertEquals(before.getResponses(), e.getResponses());
		assertEquals(before.getRecommendation(), e.getRecommendation());
		assertEquals(before.getWorkaround(), e.getWorkaround());
		assertEquals(vad.getDiscoveryMethod(), e.getDiscoveryMethod());
		assertEquals(vad.getRiskLevel(), e.getRiskLevel());
		assertEquals(vad.getControls(), e.getControls());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, e.getResidualRiskAcceptability());
		assertEquals("No control in place yet.", e.getResidualRiskRationale());
		assertEquals("SRMR-014", e.getRiskFileReference());
		assertEquals(PatchDisposition.OUT_OF_CYCLE, e.getPatchDisposition());
		assertEquals(concludedBy, e.getConcludedBy());
		assertEquals(concludedAt, e.getConcludedAt());
		assertEquals(COMPUTED.at(), e.getAwarenessAt());
		assertEquals(COMPUTED.source(), e.getAwarenessSource());
		assertNull(e.getAwarenessEdit());
		assertNull(e.getConfirmedFrom());
		assertNull(e.getImportedFrom());
		assertNull(e.getConclusionWithdrawal());
		assertSame(BY_EVE, e.getWhoUpdated());
		assertEquals(REF, e.getCorrectionReference());
		assertEquals(EDIT, e.getCorrectionReferenceEdit());
		// the record: the mirror holds the value; state, conclusion, stamp and awareness unchanged
		assertEquals(REF, vad.getCorrectionReference());
		assertEquals(AnalysisState.EXPLOITABLE, vad.getAnalysisState());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, vad.getResidualRiskAcceptability());
		assertEquals(concludedBy, vad.getConcludedBy());
		assertEquals(concludedAt, vad.getConcludedAt());
		assertEquals(COMPUTED.at(), vad.getAwarenessAt());
		// the earlier entry holds none
		assertNull(vad.getAnalysisHistory().get(0).getCorrectionReference());
		// a clear: one more entry, null value, the editor recorded
		vad.addCorrectionReferenceEntry(null, EDIT, BY_EVE);
		assertEquals(3, vad.getAnalysisHistory().size());
		assertNull(vad.getCorrectionReference());
		assertNull(last(vad).getCorrectionReference());
		assertEquals(EDIT, last(vad).getCorrectionReferenceEdit());
	}

	@Test
	void everyOtherWriterCarriesTheValueWithoutTheEditor() {
		VulnAnalysisData vad = uncontrolled();
		vad.addCorrectionReferenceEntry(REF, EDIT, BY_EVE);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Still reachable.", null, BY_DANA);
		assertCarried(vad, REF);
		vad.addAwarenessEntry(MANUAL, new AwarenessEdit(EVE, "Eve Reviewer"), BY_EVE);
		assertCarried(vad, REF);
		vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal("wrong", EVE, "Eve"), BY_EVE);
		assertCarried(vad, REF);
		vad.addAnalysisHistoryEntry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "x", null,
				BY_DANA);
		assertCarried(vad, REF);
		// and null stays null
		VulnAnalysisData none = uncontrolled();
		none.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Still reachable.", null, BY_DANA);
		assertCarried(none, null);
		none.addAwarenessEntry(MANUAL, new AwarenessEdit(EVE, "Eve Reviewer"), BY_EVE);
		assertCarried(none, null);
	}

	@Test
	void anEmptyHistoryIsRefused() {
		VulnAnalysisData vad = uncontrolled();
		vad.setAnalysisHistory(List.of());
		assertThrows(IllegalStateException.class, () -> vad.addCorrectionReferenceEntry(REF, EDIT, BY_EVE));
	}

	@Test
	void jsonRoundTripKeepsTheKeys() {
		VulnAnalysisData vad = uncontrolled();
		vad.addCorrectionReferenceEntry(REF, EDIT, BY_EVE);
		VulnAnalysisData back = Utils.OM.convertValue(vad.toRecordData(), new TypeReference<VulnAnalysisData>() {});
		assertEquals(REF, back.getCorrectionReference());
		assertEquals(REF, last(back).getCorrectionReference());
		assertEquals(EDIT, last(back).getCorrectionReferenceEdit());
		assertNull(back.getAnalysisHistory().get(0).getCorrectionReference());
		assertEquals(vad, back);
	}

	@SuppressWarnings("unchecked")
	@Test
	void jsonStoredBeforeFdaw227ReadsNullAndWritesBackWithoutTheKeys() {
		VulnAnalysisData vad = uncontrolled();
		Map<String, Object> map = vad.toRecordData();
		// a record written before FDAW-227 has no key at all
		assertFalse(map.containsKey("correctionReference"), map.keySet().toString());
		for (Map<String, Object> e : (List<Map<String, Object>>) map.get("analysisHistory")) {
			assertFalse(e.containsKey("correctionReference"), e.keySet().toString());
			assertFalse(e.containsKey("correctionReferenceEdit"), e.keySet().toString());
		}
		VulnAnalysisData back = Utils.OM.convertValue(map, new TypeReference<VulnAnalysisData>() {});
		assertNull(back.getCorrectionReference());
		assertNull(last(back).getCorrectionReference());
		assertNull(last(back).getCorrectionReferenceEdit());
		assertEquals(vad.getConcludedAt(), back.getConcludedAt());
		assertEquals(vad.getAwarenessAt(), back.getAwarenessAt());
		Map<String, Object> again = back.toRecordData();
		assertFalse(again.containsKey("correctionReference"));
		for (Map<String, Object> e : (List<Map<String, Object>>) again.get("analysisHistory")) {
			assertFalse(e.containsKey("correctionReference"));
			assertFalse(e.containsKey("correctionReferenceEdit"));
		}
		assertEquals(map, again);
	}

	@Test
	void equalsAndHashCodeSeeTheMirror() {
		VulnAnalysisData a = uncontrolled();
		VulnAnalysisData b = Utils.OM.convertValue(a.toRecordData(), new TypeReference<VulnAnalysisData>() {});
		assertEquals(a, b);
		a.addCorrectionReferenceEntry(REF, EDIT, BY_EVE);
		b.addCorrectionReferenceEntry("CAPA-2026-015", EDIT, BY_EVE);
		assertNotEquals(a, b);
		assertNotEquals(a.hashCode(), b.hashCode());
	}

	@Test
	void theAssessingEntryWalksBackOverReferenceAndAwarenessEntries() {
		VulnAnalysisData vad = uncontrolled();
		vad.addCorrectionReferenceEntry(REF, EDIT, BY_EVE);
		vad.addAwarenessEntry(MANUAL, new AwarenessEdit(EVE, "Eve Reviewer"), BY_EVE);
		vad.addCorrectionReferenceEntry("CAPA-2026-015", EDIT, BY_EVE);
		List<VulnAnalysisData.AnalysisHistory> h = vad.getAnalysisHistory();
		assertEquals(4, h.size());
		for (int i = 0; i < h.size(); i++) {
			assertSame(h.get(0), Awareness.assessingEntryOf(h, h.get(i)), "entry " + i);
		}
		// the control: a person's assessment after them is the line's own
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Still reachable.", null, BY_DANA);
		List<VulnAnalysisData.AnalysisHistory> h2 = vad.getAnalysisHistory();
		assertSame(h2.get(4), Awareness.assessingEntryOf(h2, h2.get(4)));
	}
}
