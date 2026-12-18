/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-226 T-2: the carry rule of the awareness value in {@link VulnAnalysisData}: every writer carries it, only
 * {@code recordAwareness} sets it; {@code addAwarenessEntry} restates the newest assessment and keeps the conclusion
 * stamp; the four keys are boxed (JSON stored before FDAW-226 reads null), take part in equals and hashCode (the three
 * mirror keys) and survive the record_data path.
 */
class VulnAnalysisDataAwarenessTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID EVE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, "10.0.0.1");
	private static final WhoUpdated BY_EVE = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, EVE, "10.0.0.2");
	private static final Awareness.Value COMPUTED = new Awareness.Value("2026-10-01T00:00:00.000000Z",
			AwarenessSource.FIRST_ATTRIBUTED, null);
	private static final Awareness.Value MANUAL = new Awareness.Value("2026-08-01T00:00:00.000000Z",
			AwarenessSource.MANUAL, "Supplier email of 2026-08-01");
	private static final AwarenessEdit EDIT = new AwarenessEdit(EVE, "Eve Reviewer");
	private static final AssessmentFields CONCLUSION = new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS,
			RiskLevel.MEDIUM, List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation")),
			ResidualRiskAcceptability.ACCEPTABLE, "Isolated device network.", "SRMR-014", PatchDisposition.REGULAR_CYCLE);

	private static VulnAnalysisData exploitable() {
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				RELEASE, RELEASE, null, null, AnalysisState.EXPLOITABLE, null, "Reachable.",
				List.of(AnalysisResponse.UPDATE), "Upgrade", "Close the port", CONCLUSION, BY_DANA);
		vad.setSeverity(VulnerabilitySeverity.HIGH);
		return vad;
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	private static void assertCarries(VulnAnalysisData vad, Awareness.Value v) {
		VulnAnalysisData.AnalysisHistory e = last(vad);
		assertEquals(v.at(), e.getAwarenessAt());
		assertEquals(v.source(), e.getAwarenessSource());
		assertEquals(v.reason(), e.getAwarenessReason());
		assertNull(e.getAwarenessEdit());
		assertEquals(v.at(), vad.getAwarenessAt());
		assertEquals(v.source(), vad.getAwarenessSource());
		assertEquals(v.reason(), vad.getAwarenessReason());
	}

	// (a)

	@Test
	void everyWriterCarriesTheValue() {
		VulnAnalysisData vad = exploitable();
		assertNull(last(vad).getAwarenessAt());
		vad.recordAwareness(COMPUTED, null);
		assertCarries(vad, COMPUTED);
		vad.addAnalysisHistoryEntry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "x", null,
				BY_DANA);
		assertCarries(vad, COMPUTED);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, List.of(AnalysisResponse.UPDATE),
				null, null, new AssessmentFields(null, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, "Open",
						null, null), new ConcludedBy(EVE, "Eve"), BY_EVE);
		assertCarries(vad, COMPUTED);
		vad.addConclusionWithdrawalEntry(new ConclusionWithdrawal("wrong", EVE, "Eve"), BY_EVE);
		assertCarries(vad, COMPUTED);
		// the computed entry keeps its value; nobody rewrote it
		assertEquals(COMPUTED.at(), vad.getAnalysisHistory().get(0).getAwarenessAt());
	}

	@Test
	void entriesBeforeTheValueStayNull() {
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				RELEASE, RELEASE, null, null, AnalysisState.IN_TRIAGE, null, null, BY_DANA);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Reachable.", null,
				List.of(AnalysisResponse.UPDATE), null, null, BY_DANA);
		vad.recordAwareness(COMPUTED, null);
		assertNull(vad.getAnalysisHistory().get(0).getAwarenessAt());
		assertEquals(COMPUTED.at(), vad.getAnalysisHistory().get(1).getAwarenessAt());
	}

	// (b)

	@Test
	void anAwarenessEntryRestatesTheAssessment() {
		VulnAnalysisData vad = exploitable();
		vad.recordAwareness(COMPUTED, null);
		VulnAnalysisData.AnalysisHistory before = last(vad);
		ConcludedBy concludedBy = vad.getConcludedBy();
		String concludedAt = vad.getConcludedAt();
		assertTrue(null != concludedAt);
		vad.addAwarenessEntry(MANUAL, EDIT, BY_EVE);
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
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, e.getResidualRiskAcceptability());
		assertEquals("Isolated device network.", e.getResidualRiskRationale());
		assertEquals("SRMR-014", e.getRiskFileReference());
		assertEquals(PatchDisposition.REGULAR_CYCLE, e.getPatchDisposition());
		assertEquals(concludedBy, e.getConcludedBy());
		assertEquals(concludedAt, e.getConcludedAt());
		assertNull(e.getConfirmedFrom());
		assertNull(e.getImportedFrom());
		assertNull(e.getConclusionWithdrawal());
		assertEquals(0, e.getCreatedDate().getNano() % 1000);
		assertSame(BY_EVE, e.getWhoUpdated());
		assertEquals(MANUAL.at(), e.getAwarenessAt());
		assertEquals(AwarenessSource.MANUAL, e.getAwarenessSource());
		assertEquals(MANUAL.reason(), e.getAwarenessReason());
		assertEquals(EDIT, e.getAwarenessEdit());
		// the record's state and conclusion are unchanged; the mirror holds the new value
		assertEquals(AnalysisState.EXPLOITABLE, vad.getAnalysisState());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, vad.getResidualRiskAcceptability());
		assertEquals(concludedBy, vad.getConcludedBy());
		assertEquals(concludedAt, vad.getConcludedAt());
		assertEquals(MANUAL.at(), vad.getAwarenessAt());
		assertEquals(MANUAL.reason(), vad.getAwarenessReason());
		// the earlier entry keeps the computed value
		assertEquals(COMPUTED.at(), vad.getAnalysisHistory().get(0).getAwarenessAt());
		assertNull(vad.getAnalysisHistory().get(0).getAwarenessEdit());
		// a later state entry carries the change, without the edit
		vad.addAnalysisHistoryEntry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "x", null,
				BY_DANA);
		assertCarries(vad, MANUAL);
	}

	// (c)

	@Test
	void anEmptyHistoryIsRefused() {
		VulnAnalysisData vad = exploitable();
		vad.setAnalysisHistory(List.of());
		assertThrows(IllegalStateException.class, () -> vad.recordAwareness(COMPUTED, null));
		assertThrows(IllegalStateException.class, () -> vad.addAwarenessEntry(MANUAL, EDIT, BY_EVE));
	}

	// (d)

	@Test
	void theStampAndTheReconfirmRuleDoNotMove() {
		VulnAnalysisData vad = exploitable();
		vad.recordAwareness(COMPUTED, null);
		List<VulnAnalysisData.AnalysisHistory> h = vad.getAnalysisHistory();
		Optional<ConclusionStamps.Stamp> stamp = ConclusionStamps.stampOf(h, last(vad));
		boolean notReconfirmed = ConclusionStamps.notReconfirmed(h, last(vad));
		vad.addAwarenessEntry(MANUAL, EDIT, BY_EVE);
		List<VulnAnalysisData.AnalysisHistory> after = vad.getAnalysisHistory();
		Optional<ConclusionStamps.Stamp> stampAfter = ConclusionStamps.stampOf(after, last(vad));
		assertEquals(stamp.map(ConclusionStamps.Stamp::by), stampAfter.map(ConclusionStamps.Stamp::by));
		assertEquals(stamp.map(ConclusionStamps.Stamp::at), stampAfter.map(ConclusionStamps.Stamp::at));
		assertSame(h.get(0), stampAfter.orElseThrow().source());
		assertEquals(notReconfirmed, ConclusionStamps.notReconfirmed(after, last(vad)));

		// a carried (T1c) record: concluded, left EXPLOITABLE, back without a new conclusion
		VulnAnalysisData carried = exploitable();
		carried.recordAwareness(COMPUTED, null);
		carried.addAnalysisHistoryEntry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "x",
				null, BY_DANA);
		carried.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Reachable again.", null,
				List.of(AnalysisResponse.UPDATE), null, null, BY_DANA);
		List<VulnAnalysisData.AnalysisHistory> c = carried.getAnalysisHistory();
		assertTrue(ConclusionStamps.notReconfirmed(c, last(carried)));
		Optional<ConclusionStamps.Stamp> cs = ConclusionStamps.stampOf(c, last(carried));
		carried.addAwarenessEntry(MANUAL, EDIT, BY_EVE);
		List<VulnAnalysisData.AnalysisHistory> c2 = carried.getAnalysisHistory();
		assertTrue(ConclusionStamps.notReconfirmed(c2, last(carried)));
		assertEquals(cs.map(ConclusionStamps.Stamp::at), ConclusionStamps.stampOf(c2, last(carried))
				.map(ConclusionStamps.Stamp::at));
	}

	// (e)

	@Test
	void jsonRoundTripKeepsTheFourKeys() {
		VulnAnalysisData vad = exploitable();
		vad.recordAwareness(COMPUTED, null);
		vad.addAwarenessEntry(MANUAL, EDIT, BY_EVE);
		Map<String, Object> map = vad.toRecordData();
		VulnAnalysisData back = Utils.OM.convertValue(map, new TypeReference<VulnAnalysisData>() {});
		assertEquals(MANUAL.at(), back.getAwarenessAt());
		assertEquals(AwarenessSource.MANUAL, back.getAwarenessSource());
		assertEquals(MANUAL.reason(), back.getAwarenessReason());
		assertEquals(EDIT, last(back).getAwarenessEdit());
		assertEquals(COMPUTED.at(), back.getAnalysisHistory().get(0).getAwarenessAt());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, back.getAnalysisHistory().get(0).getAwarenessSource());
	}

	@Test
	void jsonStoredBeforeFdaw226ReadsNull() {
		VulnAnalysisData vad = exploitable();
		Map<String, Object> map = vad.toRecordData();
		map.remove("awarenessAt");
		map.remove("awarenessSource");
		map.remove("awarenessReason");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) map.get("analysisHistory");
		for (Map<String, Object> e : history) {
			e.remove("awarenessAt");
			e.remove("awarenessSource");
			e.remove("awarenessReason");
			e.remove("awarenessEdit");
		}
		VulnAnalysisData back = Utils.OM.convertValue(map, new TypeReference<VulnAnalysisData>() {});
		assertNull(back.getAwarenessAt());
		assertNull(back.getAwarenessSource());
		assertNull(back.getAwarenessReason());
		VulnAnalysisData.AnalysisHistory e = back.getAnalysisHistory().get(0);
		assertNull(e.getAwarenessAt());
		assertNull(e.getAwarenessSource());
		assertNull(e.getAwarenessReason());
		assertNull(e.getAwarenessEdit());
		assertEquals(vad.getConcludedAt(), back.getConcludedAt());
		assertEquals(vad.getResidualRiskAcceptability(), back.getResidualRiskAcceptability());
		assertEquals(vad.getAnalysisHistory().get(0).getDetails(), e.getDetails());
		VulnAnalysisData plain = Utils.OM.convertValue(vad.toRecordData(), new TypeReference<VulnAnalysisData>() {});
		assertEquals(plain, back);
	}

	@Test
	void equalsAndHashCodeSeeTheMirror() {
		VulnAnalysisData a = exploitable();
		VulnAnalysisData b = Utils.OM.convertValue(a.toRecordData(), new TypeReference<VulnAnalysisData>() {});
		assertEquals(a.toRecordData(), b.toRecordData());
		a.recordAwareness(COMPUTED, null);
		b.recordAwareness(new Awareness.Value("2026-10-02T00:00:00.000000Z", AwarenessSource.FIRST_ATTRIBUTED, null),
				null);
		assertNotEquals(a, b);
		assertNotEquals(a.hashCode(), b.hashCode());
		b.recordAwareness(COMPUTED, null);
		assertEquals(a.getAwarenessAt(), b.getAwarenessAt());
	}

	// (f)

	@Test
	void theStoredPathKeepsAComputedValueEqualToItsEntryDate() {
		VulnAnalysisData vad = exploitable();
		VulnAnalysisData.AnalysisHistory first = vad.getAnalysisHistory().get(0);
		first.setCreatedDate(ZonedDateTime.parse("2026-11-20T09:15:30.123456Z"));
		Awareness.Value recorded = Awareness.earliest(List.of(new Awareness.Candidate(
				first.getCreatedDate().toInstant(), AwarenessSource.FIRST_RECORDED))).orElseThrow();
		vad.recordAwareness(recorded, null);
		VulnAnalysisData back = VulnAnalysisDataStoredDateTest.stored(vad);
		VulnAnalysisData.AnalysisHistory storedFirst = back.getAnalysisHistory().get(0);
		assertEquals(recorded.at(), back.getAwarenessAt());
		assertEquals(recorded.at(), storedFirst.getAwarenessAt());
		assertEquals(first.getCreatedDate().toInstant(), storedFirst.getCreatedDate().toInstant());
		assertEquals(back.getAwarenessAt(), ConclusionStamps.format(storedFirst.getCreatedDate()));
	}
}
