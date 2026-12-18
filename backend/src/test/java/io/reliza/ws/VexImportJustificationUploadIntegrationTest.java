/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.FindingType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.OrganizationService;

/**
 * FDAW-232 T-3 (R-6 (b), architecture 3.2 step 2): with the organization's {@code justificationMandatory} on, an
 * upload's NOT_AFFECTED statement without a justification, at a target whose record has none, stages with
 * JUSTIFICATION_REQUIRED instead of being accepted; the step acts only on what would otherwise auto-accept.
 */
class VexImportJustificationUploadIntegrationTest extends VexImportAuthorityTestBase {

	@Autowired private OrganizationService orgSettings;

	private void justificationMandatory(World w, boolean on) throws RelizaException {
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setJustificationMandatory(on);
		orgSettings.updateSettings(w.orgUuid(), patch, WU);
	}

	private ApiKey orgFawKey(World w) throws RelizaException {
		return freeformKey(w, grant(PermissionScope.ORGANIZATION, w.orgUuid(), PermissionFunction.RESOURCE,
				PermissionFunction.FINDING_ANALYSIS_WRITE));
	}

	private static Stmt notAffectedWithoutJustification(String cve) {
		return new Stmt(cve, "not_affected", null, "high");
	}

	/** A NOT_AFFECTED analysis of {@code cve} on the world's purl with a justification, at {@code scope}. */
	private void seedNotAffected(World w, String cve, AnalysisScope scope, UUID scopeUuid) throws RelizaException {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(w.orgUuid());
		d.setLocation(w.location());
		d.setLocationType(LocationType.PURL);
		d.setFindingId(cve);
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setState(AnalysisState.NOT_AFFECTED);
		d.setJustification(AnalysisJustification.CODE_NOT_PRESENT);
		d.setSeverity(VulnerabilitySeverity.HIGH);
		d.setDetails("FDAW-232 seeded analysis");
		vulnAnalysisService.createVulnAnalysis(d, WU);
	}

	/** Staged for the organization's rule: PENDING, the reason exactly JUSTIFICATION_REQUIRED, nothing written. */
	private void assertStagedForJustification(UUID art, String cve, String what) {
		VexStatementProposalData p = proposal(art, cve);
		assertEquals(ProposalStatus.PENDING, p.getStatus(), what);
		assertEquals(ImportDemotionReason.JUSTIFICATION_REQUIRED.name(), p.getDemotionReason(), what);
		assertNull(p.getTargetVulnAnalysis(), what);
		ImportSummary s = summary(art);
		assertEquals(0, s.getProposalsAutoAccepted(), what);
		assertEquals(Map.of(ImportDemotionReason.JUSTIFICATION_REQUIRED, 1), demotions(s), what);
	}

	@Test
	void anOrgFawKeyStagesANotAffectedWithoutJustification() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String na = cve();
		Map<UUID, String> before = analysisState(w);
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), notAffectedWithoutJustification(na)),
				AnalysisScope.COMPONENT, null);
		assertStagedForJustification(art, na, "(a) org-FAW key");
		assertEquals(before, analysisState(w), "(a) no analysis row");
	}

	@Test
	void withAJustificationTheStatementIsAccepted() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String na = cve();
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), notAffected(na)), AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, na);
		assertAutoAccepted(p, "(b) with a justification");
		assertEquals(AnalysisState.NOT_AFFECTED, analysisOf(p).getAnalysisState());
	}

	@Test
	void withTheSettingOffNothingChanges() throws Exception {
		World w = world();
		justificationMandatory(w, false);
		String na = cve();
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), notAffectedWithoutJustification(na)),
				AnalysisScope.COMPONENT, null);
		assertAutoAccepted(proposal(art, na), "(c) setting off");
	}

	@Test
	void aJustificationStoredAtTheTargetLetsTheStatementBeAccepted() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String na = cve();
		seedNotAffected(w, na, AnalysisScope.COMPONENT, w.a().getUuid());
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), notAffectedWithoutJustification(na)),
				AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, na);
		assertAutoAccepted(p, "(d) stored at the target");
		assertEquals(AnalysisJustification.CODE_NOT_PRESENT, analysisOf(p).getAnalysisJustification(),
				"(d) the stored justification is kept");
	}

	@Test
	void aJustificationStoredOnlyAtOrgDoesNotCount() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String na = cve();
		seedNotAffected(w, na, AnalysisScope.ORG, w.orgUuid());
		Map<UUID, String> before = analysisState(w);
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), notAffectedWithoutJustification(na)),
				AnalysisScope.COMPONENT, null);
		assertStagedForJustification(art, na, "(e) stored only at ORG");
		assertEquals(before, analysisState(w), "(e) no analysis at the COMPONENT target");
	}

	@Test
	void anAffectedStatementWithoutJustificationIsAccepted() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String ex = cve();
		UUID art = progUpload(orgFawKey(w), w, vex(w.purl(), exploitable(ex)), AnalysisScope.COMPONENT, null);
		assertAutoAccepted(proposal(art, ex), "(f) EXPLOITABLE");
	}

	@Test
	void theManualPathStagesToo() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		UserData orgFaw = orgFawUser(w);
		String na = cve();
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), notAffectedWithoutJustification(na)), AnalysisScope.COMPONENT,
				null);
		assertStagedForJustification(art, na, "(g) manual upload");
	}

	@Test
	void aFawLessKeyStagesForThePermissionOnly() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		String na = cve();
		UUID art = progUpload(componentKey(w), w, vex(w.purl(), notAffectedWithoutJustification(na)),
				AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, na);
		assertStagedForPermission(p, "(h) FAW-less key");
		assertEquals(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE.name(), p.getDemotionReason(),
				"(h) the justification step acts only on AUTO_ACCEPT");
		assertEquals(Map.of(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 1), demotions(summary(art)));
	}
}
