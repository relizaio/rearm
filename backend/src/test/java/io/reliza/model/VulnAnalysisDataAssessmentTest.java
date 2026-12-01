/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * FDAW-17 / FDAW-73 row 1 (REQ-330): the typed fields on the record and on every history entry, the
 * effective (post-merge) value stored on each entry, and the legacy record read without them.
 */
class VulnAnalysisDataAssessmentTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final RiskControl DESIGN_A = new RiskControl(RiskControlType.DESIGN, "a");
	private static final RiskControl LABELING_B = new RiskControl(RiskControlType.LABELING, "b");

	private static VulnAnalysisData created(AssessmentFields assessment) {
		return VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null, LocationType.PURL,
				"CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.ORG, ORG, null, null, null,
				AnalysisState.IN_TRIAGE, null, "first", null, null, null, assessment, WU);
	}

	private static void assertFields(VulnAnalysisData.AnalysisHistory e, DiscoveryMethod m, RiskLevel r,
			List<RiskControl> controls) {
		assertEquals(m, e.getDiscoveryMethod());
		assertEquals(r, e.getRiskLevel());
		assertEquals(controls, e.getControls());
	}

	@Test
	void eachEntryStoresTheEffectiveValuesOfTheThreeFields() {
		// (a) the 20-argument factory
		VulnAnalysisData vad = created(new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A, LABELING_B)));
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, vad.getDiscoveryMethod());
		assertEquals(RiskLevel.MEDIUM, vad.getRiskLevel());
		assertEquals(List.of(DESIGN_A, LABELING_B), vad.getControls());
		assertFields(vad.getAnalysisHistory().get(0), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A, LABELING_B));

		// (b) NONE and a new state: the entry reads the stored values, the record is unchanged
		vad.addAnalysisHistoryEntry(AnalysisState.RESOLVED, null, null, null, null, null, null, AssessmentFields.NONE, WU);
		assertEquals(2, vad.getAnalysisHistory().size());
		assertFields(vad.getAnalysisHistory().get(1), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A, LABELING_B));
		assertEquals(RiskLevel.MEDIUM, vad.getRiskLevel());
		assertEquals(List.of(DESIGN_A, LABELING_B), vad.getControls());

		// (c) one field sent
		vad.addAnalysisHistoryEntry(AnalysisState.RESOLVED, null, null, null, null, null, null,
				new AssessmentFields(null, RiskLevel.HIGH, null), WU);
		assertFields(vad.getAnalysisHistory().get(2), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.HIGH,
				List.of(DESIGN_A, LABELING_B));

		// (d) an empty list clears the controls only
		vad.addAnalysisHistoryEntry(AnalysisState.RESOLVED, null, null, null, null, null, null,
				new AssessmentFields(null, null, List.of()), WU);
		assertFields(vad.getAnalysisHistory().get(3), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.HIGH, List.of());
		assertEquals(List.of(), vad.getControls());
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, vad.getDiscoveryMethod());
		assertEquals(RiskLevel.HIGH, vad.getRiskLevel());

		// (e) the existing 8-argument overload
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null, WU);
		assertFields(vad.getAnalysisHistory().get(4), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.HIGH, List.of());
	}

	private static void assertConclusion(ResidualRiskAcceptability a, String rationale, String reference,
			ResidualRiskAcceptability ea, String er, String eref) {
		assertEquals(ea, a);
		assertEquals(er, rationale);
		assertEquals(eref, reference);
	}

	/** FDAW-162 T-3: the residual risk conclusion on the record and on every entry, merged as the other typed fields. */
	@Test
	void eachEntryStoresTheEffectiveResidualRiskConclusion() {
		VulnAnalysisData vad = created(new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A), ResidualRiskAcceptability.ACCEPTABLE, "why", "SRMR-014 section 4.2"));
		assertConclusion(vad.getResidualRiskAcceptability(), vad.getResidualRiskRationale(), vad.getRiskFileReference(),
				ResidualRiskAcceptability.ACCEPTABLE, "why", "SRMR-014 section 4.2");
		VulnAnalysisData.AnalysisHistory first = vad.getAnalysisHistory().get(0);
		assertConclusion(first.getResidualRiskAcceptability(), first.getResidualRiskRationale(),
				first.getRiskFileReference(), ResidualRiskAcceptability.ACCEPTABLE, "why", "SRMR-014 section 4.2");

		// a state-only update keeps all three
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null, AssessmentFields.NONE,
				WU);
		VulnAnalysisData.AnalysisHistory second = vad.getAnalysisHistory().get(1);
		assertConclusion(second.getResidualRiskAcceptability(), second.getResidualRiskRationale(),
				second.getRiskFileReference(), ResidualRiskAcceptability.ACCEPTABLE, "why", "SRMR-014 section 4.2");

		// an empty rationale clears it on the record and the new entry, and keeps the acceptability
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				new AssessmentFields(null, null, null, null, "", null), WU);
		VulnAnalysisData.AnalysisHistory third = vad.getAnalysisHistory().get(2);
		assertConclusion(third.getResidualRiskAcceptability(), third.getResidualRiskRationale(),
				third.getRiskFileReference(), ResidualRiskAcceptability.ACCEPTABLE, null, "SRMR-014 section 4.2");
		assertNull(vad.getResidualRiskRationale());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, vad.getResidualRiskAcceptability());

		// NOT_ACCEPTABLE replaces the acceptability only
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				new AssessmentFields(null, null, null, ResidualRiskAcceptability.NOT_ACCEPTABLE, null, null), WU);
		VulnAnalysisData.AnalysisHistory fourth = vad.getAnalysisHistory().get(3);
		assertConclusion(fourth.getResidualRiskAcceptability(), fourth.getResidualRiskRationale(),
				fourth.getRiskFileReference(), ResidualRiskAcceptability.NOT_ACCEPTABLE, null, "SRMR-014 section 4.2");
		assertEquals(RiskLevel.MEDIUM, fourth.getRiskLevel());
		assertEquals(List.of(DESIGN_A), fourth.getControls());

		// a blank reference clears it; the stored form reads back equal
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				new AssessmentFields(null, null, null, null, null, "  "), WU);
		assertNull(vad.getRiskFileReference());
		assertNull(vad.getAnalysisHistory().get(4).getRiskFileReference());
		assertEquals(vad, storedCopy(vad));
		VulnAnalysisData changed = storedCopy(vad);
		changed.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		assertNotEquals(vad, changed);
	}

	@Test
	void theNineteenArgumentFactoryLeavesTheFieldsUnset() {
		// (f)
		VulnAnalysisData vad = VulnAnalysisData.createVulnAnalysisData(ORG, "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.ORG, ORG, null,
				null, null, AnalysisState.IN_TRIAGE, null, null, null, null, null, WU);
		assertNull(vad.getDiscoveryMethod());
		assertNull(vad.getRiskLevel());
		assertEquals(List.of(), vad.getControls());
		assertFields(vad.getAnalysisHistory().get(0), null, null, List.of());
	}

	@Test
	void aLegacyRecordWithoutTheKeysReadsEmptyControls() {
		// (g)
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("state", "NOT_AFFECTED");
		entry.put("details", "legacy");
		Map<String, Object> record = new LinkedHashMap<>();
		record.put("org", ORG.toString());
		record.put("location", "pkg:npm/vite@5.4.8");
		record.put("findingId", "CVE-2025-31125");
		record.put("findingType", "VULNERABILITY");
		record.put("scope", "ORG");
		record.put("analysisState", "NOT_AFFECTED");
		record.put("analysisHistory", List.of(entry));
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(UUID.randomUUID());
		va.setRecordData(record);
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		assertEquals(List.of(), vad.getControls());
		assertNull(vad.getDiscoveryMethod());
		assertNull(vad.getRiskLevel());
		assertFields(vad.getAnalysisHistory().get(0), null, null, List.of());
		// FDAW-162: a stored record without the residual risk keys reads null
		assertNull(vad.getResidualRiskAcceptability());
		assertNull(vad.getResidualRiskRationale());
		assertNull(vad.getAnalysisHistory().get(0).getResidualRiskAcceptability());
		assertNull(vad.getAnalysisHistory().get(0).getRiskFileReference());
	}

	@Test
	void theThreeFieldsTakePartInEquality() {
		// (h)
		VulnAnalysisData low = created(new AssessmentFields(null, RiskLevel.LOW, null));
		VulnAnalysisData high = storedCopy(low);
		high.setRiskLevel(RiskLevel.HIGH);
		assertNotEquals(low, high);
		VulnAnalysisData one = created(new AssessmentFields(null, null, List.of(DESIGN_A)));
		VulnAnalysisData other = storedCopy(one);
		other.setControls(List.of(new RiskControl(RiskControlType.DESIGN, "c")));
		assertNotEquals(one, other);
		// the control: an unchanged copy is equal
		assertEquals(one, storedCopy(one));
	}

	/** A copy through the stored form, as a read of the row gives it. */
	private static VulnAnalysisData storedCopy(VulnAnalysisData vad) {
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(vad.getUuid());
		va.setRecordData(vad.toRecordData());
		return VulnAnalysisData.dataFromRecord(va);
	}
}
