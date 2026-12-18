/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

	private static AssessmentFields planOnly(ResidualRiskAcceptability a, PatchDisposition p) {
		return new AssessmentFields(null, null, null, a, null, null, p);
	}

	private static void assertPlan(VulnAnalysisData vad, PatchDisposition expected) {
		assertEquals(expected, vad.getPatchDisposition());
		assertEquals(expected, vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1).getPatchDisposition());
	}

	/** FDAW-218 T-3 (a): the update plan merges as the acceptability; each entry stores the effective plan. */
	@Test
	void eachEntryStoresTheEffectiveUpdatePlan() {
		VulnAnalysisData vad = created(new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A), ResidualRiskAcceptability.ACCEPTABLE, "why", "SRMR-014", PatchDisposition.NOT_NEEDED));
		assertPlan(vad, PatchDisposition.NOT_NEEDED);
		// a value replaces it
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				planOnly(null, PatchDisposition.REGULAR_CYCLE), WU);
		assertPlan(vad, PatchDisposition.REGULAR_CYCLE);
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, vad.getResidualRiskAcceptability());
		// null keeps it, and an entry written with NONE carries it forward
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null, AssessmentFields.NONE, WU);
		assertPlan(vad, PatchDisposition.REGULAR_CYCLE);
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				new AssessmentFields(null, RiskLevel.HIGH, null), WU);
		assertPlan(vad, PatchDisposition.REGULAR_CYCLE);
		vad.addAnalysisHistoryEntry(AnalysisState.RESOLVED, null, null, null, WU);
		assertPlan(vad, PatchDisposition.REGULAR_CYCLE);
		assertEquals(List.of(PatchDisposition.NOT_NEEDED, PatchDisposition.REGULAR_CYCLE, PatchDisposition.REGULAR_CYCLE,
				PatchDisposition.REGULAR_CYCLE, PatchDisposition.REGULAR_CYCLE),
				vad.getAnalysisHistory().stream().map(VulnAnalysisData.AnalysisHistory::getPatchDisposition).toList());
		// a record created without a plan has none, on the record and the entry
		assertPlan(created(new AssessmentFields(null, RiskLevel.LOW, null)), null);
		// (b) Not acceptable sent over a stored Regular update cycle stores Out-of-cycle
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				planOnly(ResidualRiskAcceptability.NOT_ACCEPTABLE, null), WU);
		assertPlan(vad, PatchDisposition.OUT_OF_CYCLE);
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, vad.getResidualRiskAcceptability());
		// the stored form reads back equal
		assertEquals(vad, storedCopy(vad));
		assertEquals(PatchDisposition.OUT_OF_CYCLE, storedCopy(vad).getAnalysisHistory().get(5).getPatchDisposition());
	}

	/** FDAW-218 T-3 (c): another plan with a stored Not acceptable is refused before anything changes. */
	@Test
	void aRefusedUpdatePlanChangesNothing() {
		VulnAnalysisData vad = created(new AssessmentFields(DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(DESIGN_A), ResidualRiskAcceptability.NOT_ACCEPTABLE, "why", "SRMR-014", null));
		assertPlan(vad, PatchDisposition.OUT_OF_CYCLE);
		VulnAnalysisData before = storedCopy(vad);
		for (AssessmentFields refused : List.of(planOnly(null, PatchDisposition.REGULAR_CYCLE),
				new AssessmentFields(DiscoveryMethod.INTERNAL_REVIEW, RiskLevel.LOW, List.of(), null, "", "",
						PatchDisposition.NOT_NEEDED),
				planOnly(ResidualRiskAcceptability.NOT_ACCEPTABLE, PatchDisposition.REGULAR_CYCLE))) {
			IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> vad.addAnalysisHistoryEntry(
					AnalysisState.RESOLVED, AnalysisJustification.CODE_NOT_REACHABLE, "d", null, null, "rec", "wa",
					refused, WU));
			assertEquals("An uncontrolled residual risk needs an out-of-cycle update.", e.getMessage());
			assertEquals(1, vad.getAnalysisHistory().size());
			assertEquals(before, vad, "every mirror field unchanged");
		}
	}

	/** FDAW-218 T-3 (d): a record written before the update plan (no key on the mirror or entries) reads null. */
	@Test
	void aRecordWrittenBeforeTheUpdatePlanReadsNull() {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("state", "EXPLOITABLE");
		entry.put("details", "before FDAW-218");
		entry.put("discoveryMethod", "SBOM_ANALYSIS");
		entry.put("riskLevel", "HIGH");
		entry.put("controls", List.of(Map.of("type", "PLANNED_UPDATE", "description", "fix in 2.1")));
		entry.put("residualRiskAcceptability", "NOT_ACCEPTABLE");
		entry.put("residualRiskRationale", "why");
		entry.put("riskFileReference", "SRMR-014");
		Map<String, Object> record = new LinkedHashMap<>();
		record.put("org", ORG.toString());
		record.put("location", "pkg:npm/vite@5.4.8");
		record.put("findingId", "CVE-2025-31125");
		record.put("findingType", "VULNERABILITY");
		record.put("scope", "ORG");
		record.put("analysisState", "EXPLOITABLE");
		record.put("discoveryMethod", "SBOM_ANALYSIS");
		record.put("riskLevel", "HIGH");
		record.put("controls", List.of(Map.of("type", "PLANNED_UPDATE", "description", "fix in 2.1")));
		record.put("residualRiskAcceptability", "NOT_ACCEPTABLE");
		record.put("residualRiskRationale", "why");
		record.put("riskFileReference", "SRMR-014");
		record.put("analysisHistory", List.of(entry));
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(UUID.randomUUID());
		va.setRecordData(record);
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		assertNull(vad.getPatchDisposition());
		VulnAnalysisData.AnalysisHistory e = vad.getAnalysisHistory().get(0);
		assertNull(e.getPatchDisposition());
		// the other fields are what they were
		assertEquals(AnalysisState.EXPLOITABLE, vad.getAnalysisState());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, vad.getResidualRiskAcceptability());
		assertEquals("why", vad.getResidualRiskRationale());
		assertEquals("SRMR-014", vad.getRiskFileReference());
		assertEquals(RiskLevel.HIGH, vad.getRiskLevel());
		assertEquals(List.of(new RiskControl(RiskControlType.PLANNED_UPDATE, "fix in 2.1")), vad.getControls());
		assertFields(e, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.HIGH,
				List.of(new RiskControl(RiskControlType.PLANNED_UPDATE, "fix in 2.1")));
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, e.getResidualRiskAcceptability());
		assertEquals("before FDAW-218", e.getDetails());
		// it still reads Out-of-cycle, and a write that sends no conclusion leaves the stored plan null
		assertEquals(PatchDisposition.OUT_OF_CYCLE, PatchDisposition.effective(vad.getResidualRiskAcceptability(),
				vad.getPatchDisposition()));
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				new AssessmentFields(null, RiskLevel.MEDIUM, null), WU);
		assertPlan(vad, null);
		// the key is written once a plan is stored
		vad.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				planOnly(ResidualRiskAcceptability.ACCEPTABLE, PatchDisposition.OUT_OF_CYCLE), WU);
		assertEquals("OUT_OF_CYCLE", vad.toRecordData().get("patchDisposition"));
	}

	/** FDAW-218 T-3 (e): the update plan takes part in equals and hashCode. */
	@Test
	void theUpdatePlanTakesPartInEquality() {
		VulnAnalysisData regular = created(planOnly(ResidualRiskAcceptability.ACCEPTABLE, PatchDisposition.REGULAR_CYCLE));
		VulnAnalysisData copy = storedCopy(regular);
		assertEquals(regular, copy);
		assertEquals(regular.hashCode(), copy.hashCode());
		VulnAnalysisData outOfCycle = storedCopy(regular);
		outOfCycle.setPatchDisposition(PatchDisposition.OUT_OF_CYCLE);
		assertNotEquals(regular, outOfCycle);
		VulnAnalysisData none = storedCopy(regular);
		none.setPatchDisposition(null);
		assertNotEquals(regular, none);
		assertNotEquals(none, regular);
	}

	/** A copy through the stored form, as a read of the row gives it. */
	private static VulnAnalysisData storedCopy(VulnAnalysisData vad) {
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(vad.getUuid());
		va.setRecordData(vad.toRecordData());
		return VulnAnalysisData.dataFromRecord(va);
	}
}
