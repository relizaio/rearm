/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.UserData;
import io.reliza.model.VexComplianceFramework;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;

/**
 * FDAW-222 T-2 and T-3 on the test database: a residual risk conclusion field sent at ORG or RESOURCE_GROUP scope is
 * refused on create and on update, with nothing written, before any other refusal; a write that sends none of them is
 * applied at ORG and keeps a stored (legacy, {@link LegacyOrgConclusion}) conclusion; the withdrawal stays allowed;
 * RELEASE, BRANCH and COMPONENT are unchanged.
 */
class VulnAnalysisScopeRefusalIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String REFERENCE = "SRMR-014 section 4.2";

	/** An EXPLOITABLE create of {@link #P1} / {@link #CVE_A} at the scope given, with method, risk level and controls. */
	private CreateVulnAnalysisDto dto(AnalysisScope scope, UUID scopeUuid, Consumer<CreateVulnAnalysisDto> fill) {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(P1);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(CVE_A);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(scope);
		dto.setScopeUuid(scopeUuid);
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setDetails(REACHABLE);
		dto.setResponses(List.of(AnalysisResponse.UPDATE));
		dto.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		dto.setRiskLevel(RiskLevel.MEDIUM);
		dto.setControls(List.of(SEGMENTATION));
		fill.accept(dto);
		return dto;
	}

	private CreateVulnAnalysisDto orgDto(Consumer<CreateVulnAnalysisDto> fill) {
		return dto(AnalysisScope.ORG, org.getUuid(), fill);
	}

	private static void conclusion(CreateVulnAnalysisDto d) {
		d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		d.setResidualRiskRationale(RESIDUAL);
		d.setRiskFileReference(REFERENCE);
		d.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
	}

	private void assertCreateRefused(CreateVulnAnalysisDto dto) {
		RelizaException e = assertThrows(RelizaException.class, () -> vulnAnalysisService.createVulnAnalysis(dto, WU));
		assertEquals(AssessmentFields.CONCLUSION_SCOPE_REFUSAL, e.getMessage(), dto.getScope().name());
		assertTrue(vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).isEmpty(),
				"nothing written at " + dto.getScope());
	}

	@Test
	void aCreateSendingAConclusionAtOrgIsRefusedWithNothingWritten() {
		// (a)
		assertCreateRefused(orgDto(d -> d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE)));
		// (b)
		assertCreateRefused(orgDto(d -> d.setPatchDisposition(PatchDisposition.REGULAR_CYCLE)));
		assertCreateRefused(orgDto(d -> d.setResidualRiskRationale("")));
	}

	@Test
	void aCreateSendingAConclusionAtResourceGroupWithoutAScopeUuidIsRefused() {
		// (c)
		assertCreateRefused(dto(AnalysisScope.RESOURCE_GROUP, null,
				d -> d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE)));
	}

	@Test
	void aCreateAtOrgWithoutAConclusionIsWritten() throws Exception {
		// (d)
		VulnAnalysisData v = vulnAnalysisService.createVulnAnalysis(orgDto(d -> {}), WU);
		assertEquals(AnalysisScope.ORG, v.getScope());
		assertEquals(RiskLevel.MEDIUM, v.getRiskLevel());
		assertEquals(List.of(SEGMENTATION), v.getControls());
		assertNull(v.getResidualRiskAcceptability());
	}

	@Test
	void aCreateWithAConclusionIsWrittenAtReleaseBranchAndComponent() throws Exception {
		// (e)
		World w = componentRelease(null);
		for (Object[] s : new Object[][] { { AnalysisScope.RELEASE, w.release() }, { AnalysisScope.BRANCH, w.branch() },
				{ AnalysisScope.COMPONENT, w.component() } }) {
			VulnAnalysisData v = vulnAnalysisService.createVulnAnalysis(
					dto((AnalysisScope) s[0], (UUID) s[1], VulnAnalysisScopeRefusalIntegrationTest::conclusion), WU);
			VulnAnalysisData stored = vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow();
			assertEquals(ResidualRiskAcceptability.ACCEPTABLE, stored.getResidualRiskAcceptability(), s[0].toString());
			assertEquals(RESIDUAL, stored.getResidualRiskRationale());
			assertEquals(REFERENCE, stored.getRiskFileReference());
			assertEquals(PatchDisposition.REGULAR_CYCLE, stored.getPatchDisposition());
		}
	}

	@Test
	void theScopeRefusalWinsOverTheVexFramework() throws Exception {
		// (f) the control first: without the conclusion, the same create is refused by the framework
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setVexComplianceFramework(VexComplianceFramework.CISA);
		organizationService.updateSettings(org.getUuid(), patch, WU);
		Consumer<CreateVulnAnalysisDto> noAction = d -> {
			d.setResponses(null);
			d.setRecommendation(null);
			d.setWorkaround(null);
		};
		RelizaException framework = assertThrows(RelizaException.class,
				() -> vulnAnalysisService.createVulnAnalysis(orgDto(noAction), WU));
		assertTrue(framework.getMessage().contains("CISA VEX requirement"), framework.getMessage());
		assertCreateRefused(orgDto(noAction.andThen(
				d -> d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE))));
	}

	// T-3: updates over an ORG record seeded with a legacy conclusion

	private VulnAnalysisData legacyOrg() throws RelizaException {
		return LegacyOrgConclusion.seed(vulnAnalysisService, vulnAnalysisRepository,
				orgDto(VulnAnalysisScopeRefusalIntegrationTest::conclusion), WU);
	}

	private VulnAnalysisData update(UUID record, AssessmentFields sent) throws RelizaException {
		return vulnAnalysisService.updateAnalysisState(record, AnalysisState.EXPLOITABLE, null, null, null, null, null,
				null, null, sent, WU);
	}

	private VulnAnalysis row(UUID record) {
		return vulnAnalysisRepository.findById(record).orElseThrow();
	}

	private void assertUpdateRefused(UUID record, AssessmentFields sent) {
		VulnAnalysis before = row(record);
		int entries = VulnAnalysisData.dataFromRecord(before).getAnalysisHistory().size();
		RelizaException e = assertThrows(RelizaException.class, () -> update(record, sent));
		assertEquals(AssessmentFields.CONCLUSION_SCOPE_REFUSAL, e.getMessage(), sent.toString());
		VulnAnalysis after = row(record);
		assertEquals(before.getRevision(), after.getRevision(), "revision unchanged");
		assertEquals(entries, VulnAnalysisData.dataFromRecord(after).getAnalysisHistory().size(), "nothing written");
	}

	private static AssessmentFields sent(ResidualRiskAcceptability a, String rationale, String reference,
			PatchDisposition plan) {
		return new AssessmentFields(null, null, null, a, rationale, reference, plan);
	}

	private static void assertConclusionKept(VulnAnalysisData v) {
		VulnAnalysisData.AnalysisHistory last = v.getAnalysisHistory().get(v.getAnalysisHistory().size() - 1);
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, v.getResidualRiskAcceptability());
		assertEquals(RESIDUAL, v.getResidualRiskRationale());
		assertEquals(REFERENCE, v.getRiskFileReference());
		assertEquals(PatchDisposition.REGULAR_CYCLE, v.getPatchDisposition());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, last.getResidualRiskAcceptability());
		assertEquals(RESIDUAL, last.getResidualRiskRationale());
		assertEquals(REFERENCE, last.getRiskFileReference());
		assertEquals(PatchDisposition.REGULAR_CYCLE, last.getPatchDisposition());
	}

	@Test
	void theLegacySeedHoldsTheConclusionInOneEntry() throws Exception {
		VulnAnalysisData v = legacyOrg();
		assertEquals(1, v.getAnalysisHistory().size());
		assertEquals(0, row(v.getUuid()).getRevision());
		assertConclusionKept(vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow());
	}

	@Test
	void anUpdateSendingAConclusionFieldOverALegacyOrgRecordIsRefused() throws Exception {
		UUID v = legacyOrg().getUuid();
		// (a) the acceptability already stored, sent again
		assertUpdateRefused(v, sent(ResidualRiskAcceptability.ACCEPTABLE, null, null, null));
		// (b)
		assertUpdateRefused(v, sent(null, "", null, null));
		assertUpdateRefused(v, sent(null, null, null, PatchDisposition.REGULAR_CYCLE));
		assertConclusionKept(vulnAnalysisService.getVulnAnalysisData(v).orElseThrow());
	}

	@Test
	void anUpdateSendingNoConclusionFieldIsAppliedAndKeepsTheLegacyConclusion() throws Exception {
		UUID v = legacyOrg().getUuid();
		// (c) a state change, and risk level and controls only
		VulnAnalysisData stateOnly = vulnAnalysisService.updateAnalysisState(v, AnalysisState.IN_TRIAGE, null, null,
				null, null, null, null, null, AssessmentFields.NONE, WU);
		assertEquals(AnalysisState.IN_TRIAGE, stateOnly.getAnalysisState());
		assertConclusionKept(stateOnly);
		VulnAnalysisData typed = update(v, new AssessmentFields(null, RiskLevel.HIGH, List.of()));
		assertEquals(RiskLevel.HIGH, typed.getRiskLevel());
		assertConclusionKept(typed);
		// (d) the 7-arg and the 10-arg overloads
		VulnAnalysisData seven = vulnAnalysisService.updateAnalysisState(v, AnalysisState.EXPLOITABLE, null, null,
				null, null, WU);
		assertConclusionKept(seven);
		VulnAnalysisData ten = vulnAnalysisService.updateAnalysisState(v, AnalysisState.EXPLOITABLE, null, null, null,
				null, List.of(AnalysisResponse.UPDATE), null, null, WU);
		assertConclusionKept(ten);
		VulnAnalysisData stored = vulnAnalysisService.getVulnAnalysisData(v).orElseThrow();
		assertEquals(5, stored.getAnalysisHistory().size());
		assertConclusionKept(stored);
	}

	@Test
	void aLegacyOrgConclusionCanBeWithdrawn() throws Exception {
		// (e)
		UserData actor = admin();
		UUID v = legacyOrg().getUuid();
		VulnAnalysisData after = vulnAnalysisService.clearConclusion(v, "Recorded at the wrong scope.", actor,
				WhoUpdated.getWhoUpdated(actor));
		assertNull(after.getResidualRiskAcceptability());
		assertNull(after.getResidualRiskRationale());
		assertNull(after.getRiskFileReference());
		assertNull(after.getPatchDisposition());
		assertEquals(2, vulnAnalysisService.getVulnAnalysisData(v).orElseThrow().getAnalysisHistory().size());
	}

	@Test
	void anUpdateSendingAConclusionOverAnOrgRecordWithoutOneIsRefused() throws Exception {
		// (f)
		UUID v = vulnAnalysisService.createVulnAnalysis(orgDto(d -> {}), WU).getUuid();
		assertUpdateRefused(v, sent(ResidualRiskAcceptability.ACCEPTABLE, null, null, null));
		assertNull(vulnAnalysisService.getVulnAnalysisData(v).orElseThrow().getResidualRiskAcceptability());
	}

	@Test
	void anUpdateSendingAConclusionOverAReleaseRecordIsApplied() throws Exception {
		// (g)
		UUID v = vulnAnalysisService.createVulnAnalysis(
				dto(AnalysisScope.RELEASE, componentRelease(null).release(), d -> {}), WU).getUuid();
		VulnAnalysisData after = update(v, sent(ResidualRiskAcceptability.ACCEPTABLE, null, null, null));
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, after.getResidualRiskAcceptability());
		assertEquals(2, after.getAnalysisHistory().size());
	}
}
