/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-219 T-2: {@link VulnAnalysisData#addConclusionWithdrawalEntry} clears the conclusion of the record, appends one
 * entry that copies the VEX statement of the newest entry and records the withdrawal, touches nothing else, and the new
 * {@code conclusionWithdrawal} key is boxed (an entry stored without it reads null under Jackson 3).
 */
class VulnAnalysisDataConclusionWithdrawalTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID RELEASE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID ORG_RECORD = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
	private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final ConclusionWithdrawal WITHDRAWAL = new ConclusionWithdrawal("wrong scope", ACTOR, "Ana");
	private static final List<RiskControl> CONTROLS = List.of(
			new RiskControl(RiskControlType.COMPENSATING, "Network isolation."));
	private static final AssessmentFields FULL = new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
			CONTROLS, ResidualRiskAcceptability.ACCEPTABLE, "Isolated device network.", "RMF-12 4.2",
			PatchDisposition.REGULAR_CYCLE);

	/** An Exploitable record, completely assessed, with every conclusion field. */
	private static VulnAnalysisData exploitable() {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE, RELEASE, RELEASE, null,
				null, AnalysisState.EXPLOITABLE, null, "Reachable through the dev server.",
				List.of(AnalysisResponse.UPDATE), "Upgrade to 5.4.9.", "Disable the dev server.", FULL, WU);
	}

	/** As the service stores and reads a record: Utils.OM to a map and back. */
	private static VulnAnalysisData roundTrip(VulnAnalysisData vad) {
		Map<String, Object> stored = Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {});
		return Utils.OM.convertValue(stored, VulnAnalysisData.class);
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	private static String json(Object o) {
		return Utils.OM.writeValueAsString(o);
	}

	@Test
	void theRecordLosesItsConclusionAndKeepsItsTypedFields() {
		VulnAnalysisData vad = exploitable();
		assertTrue(vad.holdsResidualRiskConclusion());
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		assertNull(vad.getResidualRiskAcceptability());
		assertNull(vad.getResidualRiskRationale());
		assertNull(vad.getRiskFileReference());
		assertNull(vad.getPatchDisposition());
		assertFalse(vad.holdsResidualRiskConclusion());
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, vad.getDiscoveryMethod());
		assertEquals(RiskLevel.MEDIUM, vad.getRiskLevel());
		assertEquals(CONTROLS, vad.getControls());
		assertEquals(2, vad.getAnalysisHistory().size());
	}

	@Test
	void theNewEntryCopiesTheVexStatementAndRecordsTheWithdrawal() {
		VulnAnalysisData vad = exploitable();
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, AnalysisJustification.CODE_NOT_REACHABLE,
				"Still reachable.", VulnerabilitySeverity.HIGH, List.of(AnalysisResponse.WORKAROUND_AVAILABLE),
				"Upgrade soon.", "Block port 5173.", AssessmentFields.NONE, WU);
		VulnAnalysisData.AnalysisHistory previous = last(vad);
		previous.setConfirmedFrom(new ConfirmedFrom(ORG_RECORD, ZonedDateTime.now()));
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		VulnAnalysisData.AnalysisHistory entry = last(vad);
		assertNull(entry.getResidualRiskAcceptability());
		assertNull(entry.getResidualRiskRationale());
		assertNull(entry.getRiskFileReference());
		assertNull(entry.getPatchDisposition());
		assertEquals(vad.getDiscoveryMethod(), entry.getDiscoveryMethod());
		assertEquals(vad.getRiskLevel(), entry.getRiskLevel());
		assertEquals(vad.getControls(), entry.getControls());
		assertEquals(previous.getState(), entry.getState());
		assertEquals(previous.getJustification(), entry.getJustification());
		assertEquals(previous.getDetails(), entry.getDetails());
		assertEquals(previous.getSeverity(), entry.getSeverity());
		assertEquals(previous.getResponses(), entry.getResponses());
		assertEquals(previous.getRecommendation(), entry.getRecommendation());
		assertEquals(previous.getWorkaround(), entry.getWorkaround());
		assertNull(entry.getConfirmedFrom());
		assertEquals(WITHDRAWAL, entry.getConclusionWithdrawal());
		assertEquals(WU, entry.getWhoUpdated());
		// the responses list is a copy, not the previous entry's list
		entry.getResponses().clear();
		assertEquals(List.of(AnalysisResponse.WORKAROUND_AVAILABLE), previous.getResponses());
	}

	@Test
	void earlierEntriesAreNotTouched() {
		VulnAnalysisData vad = exploitable();
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Second look.", null, null, null, null,
				AssessmentFields.NONE, WU);
		List<String> before = new ArrayList<>();
		vad.getAnalysisHistory().forEach(h -> before.add(json(h)));
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		assertEquals(before.size() + 1, vad.getAnalysisHistory().size());
		for (int i = 0; i < before.size(); i++) {
			assertEquals(before.get(i), json(vad.getAnalysisHistory().get(i)));
		}
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, vad.getAnalysisHistory().get(1).getResidualRiskAcceptability());
	}

	@Test
	void theRecordMirrorOfTheVexStatementIsNotWritten() {
		VulnAnalysisData vad = exploitable();
		// a state-only update: the entry stores no responses, the mirror keeps the earlier ones
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				AssessmentFields.NONE, WU);
		assertNotEquals(vad.getResponses(), last(vad).getResponses());
		AnalysisState state = vad.getAnalysisState();
		AnalysisJustification justification = vad.getAnalysisJustification();
		VulnerabilitySeverity severity = vad.getSeverity();
		List<AnalysisResponse> responses = List.copyOf(vad.getResponses());
		String recommendation = vad.getRecommendation();
		String workaround = vad.getWorkaround();
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		assertEquals(state, vad.getAnalysisState());
		assertEquals(justification, vad.getAnalysisJustification());
		assertEquals(severity, vad.getSeverity());
		assertEquals(responses, vad.getResponses());
		assertEquals(recommendation, vad.getRecommendation());
		assertEquals(workaround, vad.getWorkaround());
		assertTrue(last(vad).getResponses().isEmpty());
	}

	@Test
	void theWithdrawalRoundTrips() {
		VulnAnalysisData vad = exploitable();
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		VulnAnalysisData read = roundTrip(vad);
		assertEquals(WITHDRAWAL, last(read).getConclusionWithdrawal());
		assertNull(read.getAnalysisHistory().get(0).getConclusionWithdrawal());
		assertNull(read.getResidualRiskAcceptability());
	}

	@Test
	void anEntryStoredWithoutTheKeyReadsNull() {
		Map<String, Object> stored = Utils.OM.convertValue(exploitable(),
				new TypeReference<Map<String, Object>>() {});
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> history = (List<Map<String, Object>>) stored.get("analysisHistory");
		history.get(0).remove("conclusionWithdrawal");
		assertFalse(history.get(0).containsKey("conclusionWithdrawal"));
		VulnAnalysisData read = Utils.OM.convertValue(stored, VulnAnalysisData.class);
		VulnAnalysisData.AnalysisHistory entry = read.getAnalysisHistory().get(0);
		assertNull(entry.getConclusionWithdrawal());
		VulnAnalysisData.AnalysisHistory original = exploitable().getAnalysisHistory().get(0);
		assertEquals(original.getState(), entry.getState());
		assertEquals(original.getDetails(), entry.getDetails());
		assertEquals(original.getResponses(), entry.getResponses());
		assertEquals(original.getRecommendation(), entry.getRecommendation());
		assertEquals(original.getWorkaround(), entry.getWorkaround());
		assertEquals(original.getDiscoveryMethod(), entry.getDiscoveryMethod());
		assertEquals(original.getRiskLevel(), entry.getRiskLevel());
		assertEquals(original.getControls(), entry.getControls());
		assertEquals(original.getResidualRiskAcceptability(), entry.getResidualRiskAcceptability());
		assertEquals(original.getResidualRiskRationale(), entry.getResidualRiskRationale());
		assertEquals(original.getRiskFileReference(), entry.getRiskFileReference());
		assertEquals(original.getPatchDisposition(), entry.getPatchDisposition());
	}

	@Test
	void aStoredEntryJsonFromBeforeFdaw219ReadsNull() {
		String oldEntry = "{\"state\":\"EXPLOITABLE\",\"details\":\"Reachable.\",\"createdDate\":\"2026-10-01T08:15:42Z\","
				+ "\"responses\":[\"UPDATE\"],\"residualRiskAcceptability\":\"ACCEPTABLE\","
				+ "\"residualRiskRationale\":\"Isolated.\",\"confirmedFrom\":null}";
		VulnAnalysisData.AnalysisHistory entry = Utils.OM.readValue(oldEntry, VulnAnalysisData.AnalysisHistory.class);
		assertNull(entry.getConclusionWithdrawal());
		assertEquals(AnalysisState.EXPLOITABLE, entry.getState());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, entry.getResidualRiskAcceptability());
		assertEquals("Isolated.", entry.getResidualRiskRationale());
	}

	@Test
	void anOrdinaryUpdateAfterAWithdrawalCarriesNoWithdrawalAndStoresANewConclusion() {
		VulnAnalysisData vad = exploitable();
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "Re-assessed.", null, null, null, null,
				new AssessmentFields(null, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, "Exposed.", null,
						PatchDisposition.OUT_OF_CYCLE), WU);
		VulnAnalysisData.AnalysisHistory entry = last(vad);
		assertNull(entry.getConclusionWithdrawal());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, entry.getResidualRiskAcceptability());
		assertEquals("Exposed.", entry.getResidualRiskRationale());
		assertEquals(PatchDisposition.OUT_OF_CYCLE, entry.getPatchDisposition());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, vad.getResidualRiskAcceptability());
		assertNull(vad.getRiskFileReference());
	}

	@Test
	void anExploitableWithdrawalAddsExactlyTheTwoConclusionGaps() {
		VulnAnalysisData vad = exploitable();
		List<AssessmentGap> before = AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, last(vad), false);
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		List<AssessmentGap> after = AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, last(vad), false);
		List<AssessmentGap> expected = new ArrayList<>(before);
		expected.add(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY);
		expected.add(AssessmentGap.RESIDUAL_RISK_RATIONALE);
		assertEquals(List.of(), before);
		assertEquals(expected, after);
	}

	@Test
	void aNotAffectedWithdrawalChangesNoGap() {
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				RELEASE, RELEASE, null, null, AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
				"Not loaded.", null, null, null, FULL, WU);
		List<AssessmentGap> before = AssessmentCompleteness.gapsOf(AnalysisState.NOT_AFFECTED, last(vad), false);
		vad.addConclusionWithdrawalEntry(WITHDRAWAL, WU);
		assertEquals(before, AssessmentCompleteness.gapsOf(AnalysisState.NOT_AFFECTED, last(vad), false));
	}

	@Test
	void aRecordWithoutAConclusionHoldsNone() {
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				RELEASE, RELEASE, null, null, AnalysisState.EXPLOITABLE, null, "Reachable.", null, null, null,
				new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.LOW, CONTROLS), WU);
		assertFalse(vad.holdsResidualRiskConclusion());
		vad.setPatchDisposition(PatchDisposition.NOT_NEEDED);
		assertTrue(vad.holdsResidualRiskConclusion());
	}
}
