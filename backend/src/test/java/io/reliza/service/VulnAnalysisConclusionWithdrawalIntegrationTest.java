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

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentFields;
import io.reliza.model.AssessmentGap;
import io.reliza.model.ConclusionWithdrawal;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexComplianceFramework;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;

/**
 * FDAW-219 T-3: {@code VulnAnalysisService.clearConclusion} on the test database: at every scope the record and its
 * new entry lose the conclusion and keep the rest, the entry names the actor, a record without a conclusion and a
 * blank reason are refused with nothing written, a carried conclusion does not come back when the finding re-enters
 * Exploitable, and the org's VEX framework and justificationMandatory setting are not consulted.
 */
class VulnAnalysisConclusionWithdrawalIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String REASON = "Recorded at the wrong scope.";
	private static final String REFERENCE = "SRMR-014 section 4.2";

	private VulnAnalysisData analysis(UUID record) {
		return vulnAnalysisService.getVulnAnalysisData(record).orElseThrow();
	}

	private static VulnAnalysisData.AnalysisHistory last(VulnAnalysisData vad) {
		return vad.getAnalysisHistory().get(vad.getAnalysisHistory().size() - 1);
	}

	/** A complete Exploitable record at the scope given, with acceptability, rationale, reference and update plan. */
	private VulnAnalysisData concluded(AnalysisScope scope, UUID scopeUuid, String cve) throws Exception {
		if (AnalysisScope.ORG == scope) {
			// FDAW-222: an ORG conclusion can only be legacy data now
			CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
			dto.setOrg(org.getUuid());
			dto.setLocation(P1);
			dto.setLocationType(LocationType.PURL);
			dto.setFindingId(cve);
			dto.setFindingType(FindingType.VULNERABILITY);
			dto.setScope(scope);
			dto.setScopeUuid(org.getUuid());
			dto.setState(AnalysisState.EXPLOITABLE);
			dto.setDetails(REACHABLE);
			dto.setResponses(List.of(AnalysisResponse.UPDATE));
			dto.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
			dto.setRiskLevel(RiskLevel.MEDIUM);
			dto.setControls(List.of(SEGMENTATION));
			dto.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			dto.setResidualRiskRationale(RESIDUAL);
			dto.setRiskFileReference(REFERENCE);
			dto.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
			return LegacyOrgConclusion.seed(vulnAnalysisService, vulnAnalysisRepository, dto, WU);
		}
		VulnAnalysisData v = record(org, scope, scopeUuid, P1, cve, AnalysisState.EXPLOITABLE, null, REACHABLE,
				List.of(AnalysisResponse.UPDATE), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(SEGMENTATION), ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, REFERENCE);
		return vulnAnalysisService.updateAnalysisState(v.getUuid(), null, null, REACHABLE, null, null,
				List.of(AnalysisResponse.UPDATE), null, null,
				new AssessmentFields(null, null, null, null, null, null, PatchDisposition.REGULAR_CYCLE), WU);
	}

	private static void assertWithdrawn(VulnAnalysisData before, VulnAnalysisData after) {
		assertNull(after.getResidualRiskAcceptability());
		assertNull(after.getResidualRiskRationale());
		assertNull(after.getRiskFileReference());
		assertNull(after.getPatchDisposition());
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, after.getDiscoveryMethod());
		assertEquals(RiskLevel.MEDIUM, after.getRiskLevel());
		assertEquals(List.of(SEGMENTATION), after.getControls());
		assertEquals(before.getAnalysisHistory().size() + 1, after.getAnalysisHistory().size());
		VulnAnalysisData.AnalysisHistory entry = last(after);
		VulnAnalysisData.AnalysisHistory previous = last(before);
		assertNull(entry.getResidualRiskAcceptability());
		assertNull(entry.getResidualRiskRationale());
		assertNull(entry.getRiskFileReference());
		assertNull(entry.getPatchDisposition());
		assertEquals(previous.getState(), entry.getState());
		assertEquals(previous.getDetails(), entry.getDetails());
		assertEquals(previous.getResponses(), entry.getResponses());
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, entry.getDiscoveryMethod());
		assertEquals(RiskLevel.MEDIUM, entry.getRiskLevel());
		assertEquals(List.of(SEGMENTATION), entry.getControls());
		assertEquals(REASON, entry.getConclusionWithdrawal().reason());
		// the entry before keeps the conclusion that was withdrawn
		VulnAnalysisData.AnalysisHistory kept = after.getAnalysisHistory().get(after.getAnalysisHistory().size() - 2);
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, kept.getResidualRiskAcceptability());
		assertEquals(PatchDisposition.REGULAR_CYCLE, kept.getPatchDisposition());
	}

	@Test
	void aConclusionIsWithdrawnAtEveryScope() throws Exception {
		// (a) and (b)
		World w = componentRelease(null);
		UserData actor = admin();
		List<VulnAnalysisData> records = List.of(concluded(AnalysisScope.RELEASE, w.release(), CVE_A),
				concluded(AnalysisScope.BRANCH, w.branch(), CVE_A), concluded(AnalysisScope.COMPONENT, w.component(), CVE_A),
				concluded(AnalysisScope.ORG, null, CVE_A));
		for (VulnAnalysisData before : records) {
			before = analysis(before.getUuid());
			VulnAnalysisData returned = vulnAnalysisService.clearConclusion(before.getUuid(), "  " + REASON + "\n",
					actor, WhoUpdated.getWhoUpdated(actor));
			assertWithdrawn(before, returned);
			VulnAnalysisData after = analysis(before.getUuid());
			assertWithdrawn(before, after);
			ConclusionWithdrawal cw = last(after).getConclusionWithdrawal();
			assertEquals(actor.getUuid(), cw.withdrawnBy(), before.getScope().toString());
			assertEquals(actor.getName(), cw.withdrawnByName());
			assertEquals(actor.getUuid(), last(after).getWhoUpdated().getLastUpdatedBy());
			assertNull(after.getAnalysisHistory().get(0).getConclusionWithdrawal());
		}
	}

	@Test
	void aRecordWithoutAConclusionIsRefusedWithNothingWritten() throws Exception {
		// (c)
		UserData actor = admin();
		VulnAnalysisData v = record(org, AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A,
				AnalysisState.EXPLOITABLE, null, REACHABLE, List.of(AnalysisResponse.UPDATE),
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, List.of(SEGMENTATION), null, null, null);
		RelizaException e = assertThrows(RelizaException.class, () -> vulnAnalysisService.clearConclusion(v.getUuid(),
				REASON, actor, WhoUpdated.getWhoUpdated(actor)));
		assertEquals("This analysis has no residual risk conclusion to withdraw.", e.getMessage());
		assertEquals(1, analysis(v.getUuid()).getAnalysisHistory().size());
	}

	@Test
	void aBlankReasonIsRefusedWithNothingWritten() throws Exception {
		// (d)
		UserData actor = admin();
		VulnAnalysisData v = concluded(AnalysisScope.RELEASE, componentRelease(null).release(), CVE_A);
		int size = analysis(v.getUuid()).getAnalysisHistory().size();
		for (String blank : new String[] {null, "", "  \n "}) {
			RelizaException e = assertThrows(RelizaException.class, () -> vulnAnalysisService.clearConclusion(
					v.getUuid(), blank, actor, WhoUpdated.getWhoUpdated(actor)));
			assertEquals("A reason is required to withdraw a residual risk conclusion.", e.getMessage());
		}
		assertEquals("withdrawal reason holds a URL credential", assertThrows(RelizaException.class,
				() -> vulnAnalysisService.clearConclusion(v.getUuid(), "see https://u:p@host/x", actor,
						WhoUpdated.getWhoUpdated(actor))).getMessage());
		VulnAnalysisData after = analysis(v.getUuid());
		assertEquals(size, after.getAnalysisHistory().size());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, after.getResidualRiskAcceptability());
		assertEquals(PatchDisposition.REGULAR_CYCLE, after.getPatchDisposition());
	}

	@Test
	void aCarriedConclusionWithdrawnDoesNotComeBackInExploitable() throws Exception {
		// (e)
		UserData actor = admin();
		VulnAnalysisData v = record(org, AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A,
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE, "Not loaded.", null,
				DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, List.of(SEGMENTATION),
				ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, REFERENCE);
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, analysis(v.getUuid()).getResidualRiskAcceptability());
		VulnAnalysisData withdrawn = vulnAnalysisService.clearConclusion(v.getUuid(), REASON, actor,
				WhoUpdated.getWhoUpdated(actor));
		assertEquals(AnalysisState.NOT_AFFECTED, last(withdrawn).getState());
		assertEquals(AnalysisJustification.CODE_NOT_REACHABLE, last(withdrawn).getJustification());
		VulnAnalysisData exploitable = vulnAnalysisService.updateAnalysisState(v.getUuid(), AnalysisState.EXPLOITABLE,
				null, REACHABLE, null, null, List.of(AnalysisResponse.UPDATE), null, null, AssessmentFields.NONE, WU);
		VulnAnalysisData.AnalysisHistory entry = last(exploitable);
		assertNull(entry.getResidualRiskAcceptability());
		assertNull(entry.getConclusionWithdrawal());
		assertEquals(List.of(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY, AssessmentGap.RESIDUAL_RISK_RATIONALE),
				AssessmentCompleteness.gapsOf(AnalysisState.EXPLOITABLE, entry, false));
	}

	@Test
	void theVexFrameworkAndJustificationMandatoryAreNotConsulted() throws Exception {
		// (f) two legacy records written before the settings: an Exploitable one without an action statement and a
		// Not affected one without justification or details, both carrying a conclusion
		UserData actor = admin();
		UUID release = componentRelease(null).release();
		VulnAnalysisData exploitable = record(org, AnalysisScope.RELEASE, release, P1, CVE_A, AnalysisState.EXPLOITABLE,
				null, null, null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, List.of(SEGMENTATION),
				ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null);
		VulnAnalysisData notAffected = record(org, AnalysisScope.RELEASE, release, P2, CVE_B,
				AnalysisState.NOT_AFFECTED, null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null,
				ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null);
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setVexComplianceFramework(VexComplianceFramework.CISA);
		patch.setJustificationMandatory(true);
		organizationService.updateSettings(org.getUuid(), patch, WU);
		// the control: an update of the Exploitable record that keeps its VEX statement is refused by the framework
		RelizaException refused = assertThrows(RelizaException.class, () -> vulnAnalysisService.updateAnalysisState(
				exploitable.getUuid(), AnalysisState.EXPLOITABLE, null, null, null, null, WU));
		assertTrue(refused.getMessage().contains("CISA VEX requirement"), refused.getMessage());
		for (VulnAnalysisData v : List.of(exploitable, notAffected)) {
			VulnAnalysisData after = vulnAnalysisService.clearConclusion(v.getUuid(), REASON, actor,
					WhoUpdated.getWhoUpdated(actor));
			assertNull(after.getResidualRiskAcceptability());
			assertEquals(REASON, last(analysis(v.getUuid())).getConclusionWithdrawal().reason());
		}
	}
}
