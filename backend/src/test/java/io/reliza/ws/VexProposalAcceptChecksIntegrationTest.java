/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.FindingType;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.OrganizationService;
import io.reliza.service.VulnAnalysisService;

/**
 * FDAW-232 T-7 (architecture 3.3): {@code VexStatementProposalService.accept} refuses, before anything is written, a
 * NOT_AFFECTED proposal without a justification where the organization requires one and the record at its target
 * has none, and a proposal whose free text breaks the rule; Modify then accept succeeds.
 */
class VexProposalAcceptChecksIntegrationTest extends VexImportAuthorityTestBase {

	private static final String DETAILS_TOO_LONG = "The VEX details is longer than 20000 characters";
	private static final String WORKAROUND_CHARS = "The VEX workaround holds a control or invisible formatting character";

	@Autowired private OrganizationService orgSettings;

	private void justificationMandatory(World w, boolean on) throws RelizaException {
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setJustificationMandatory(on);
		orgSettings.updateSettings(w.orgUuid(), patch, WU);
	}

	/** A PENDING proposal at component A for a fresh CVE on the world's purl, rated high. */
	private VexStatementProposalData pending(World w, AnalysisState state, AnalysisJustification justification,
			String details, String workaround) throws RelizaException {
		UUID source = artifact(w.orgUuid(), ArtifactType.VEX, BomFormat.CYCLONEDX, false);
		String cve = cve();
		VexStatementProposalData d = VexStatementProposalData.createVexStatementProposalData(w.orgUuid(), source,
				SourceFormat.CDX_VEX, UUID.randomUUID().toString(), "{}", AnalysisScope.COMPONENT, w.a().getUuid(),
				w.location(), w.purl(), LocationType.PURL, cve, List.of(), FindingType.VULNERABILITY, state,
				justification, details, VulnerabilitySeverity.HIGH, List.of(), null, workaround, List.of(),
				IssuerClass.VENDOR, ImportMode.STAGE, null);
		return proposalService.createProposal(d, WU);
	}

	private VexStatementProposalData reread(VexStatementProposalData p) {
		return proposalService.getProposal(p.getUuid()).orElseThrow();
	}

	/** Refused with {@code message}: still PENDING, no analysis, no attestation, no analysis row written. */
	private void assertRefused(World w, VexStatementProposalData p, String message) {
		Map<UUID, String> before = analysisState(w);
		RelizaException e = assertThrows(RelizaException.class, () -> proposalService.accept(p.getUuid(), WU));
		assertEquals(message, e.getMessage());
		VexStatementProposalData after = reread(p);
		assertEquals(ProposalStatus.PENDING, after.getStatus());
		assertNull(after.getTargetVulnAnalysis());
		assertNull(after.getMitigationAttestation());
		assertTrue(mitigationAttestationService.findByProposal(p.getUuid()).isEmpty(), "no attestation");
		assertEquals(before, analysisState(w), "no analysis row");
	}

	@Test
	void aNotAffectedWithoutJustificationIsRefusedThenAcceptedAfterModify() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		VexStatementProposalData p = pending(w, AnalysisState.NOT_AFFECTED, null, "not reachable", null);
		// (a)
		assertRefused(w, p, VulnAnalysisService.JUSTIFICATION_REQUIRED_MESSAGE);
		// (b)
		VexStatementProposalData modify = new VexStatementProposalData();
		modify.setAnalysisJustification(AnalysisJustification.CODE_NOT_REACHABLE);
		proposalService.updateProposal(p.getUuid(), modify, WU);
		proposalService.accept(p.getUuid(), WU);
		VexStatementProposalData after = reread(p);
		assertEquals(ProposalStatus.ACCEPTED, after.getStatus());
		assertEquals(AnalysisJustification.CODE_NOT_REACHABLE, analysisOf(after).getAnalysisJustification());
	}

	@Test
	void aJustificationStoredAtTheTargetIsEnough() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		VexStatementProposalData p = pending(w, AnalysisState.NOT_AFFECTED, null, "not reachable", null);
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(w.orgUuid());
		d.setLocation(w.location());
		d.setLocationType(LocationType.PURL);
		d.setFindingId(p.getFindingId());
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(w.a().getUuid());
		d.setState(AnalysisState.NOT_AFFECTED);
		d.setJustification(AnalysisJustification.CODE_NOT_PRESENT);
		d.setSeverity(VulnerabilitySeverity.HIGH);
		d.setDetails("FDAW-232 seeded analysis");
		vulnAnalysisService.createVulnAnalysis(d, WU);
		// (c)
		proposalService.accept(p.getUuid(), WU);
		VexStatementProposalData after = reread(p);
		assertEquals(ProposalStatus.ACCEPTED, after.getStatus());
		assertEquals(AnalysisJustification.CODE_NOT_PRESENT, analysisOf(after).getAnalysisJustification());
	}

	@Test
	void aConditionalClaimWithABadWorkaroundGetsNoAttestation() throws Exception {
		World w = world();
		// (d) EXPLOITABLE with workaround text is conditional: the accept would copy it into an attestation
		VexStatementProposalData p = pending(w, AnalysisState.EXPLOITABLE, null, null, "turn \u202E off");
		assertRefused(w, p, WORKAROUND_CHARS);
	}

	@Test
	void modifiedTextIsCheckedAtAccept() throws Exception {
		World w = world();
		// (e)
		VexStatementProposalData p = pending(w, AnalysisState.EXPLOITABLE, null, "short", null);
		VexStatementProposalData modify = new VexStatementProposalData();
		modify.setDetails("a".repeat(20_001));
		proposalService.updateProposal(p.getUuid(), modify, WU);
		assertRefused(w, p, DETAILS_TOO_LONG);
		VexStatementProposalData q = pending(w, AnalysisState.EXPLOITABLE, null, "short", null);
		VexStatementProposalData modifyQ = new VexStatementProposalData();
		modifyQ.setWorkaround("turn \u202E off");
		proposalService.updateProposal(q.getUuid(), modifyQ, WU);
		assertRefused(w, q, WORKAROUND_CHARS);
	}

	@Test
	void withTheSettingOffANotAffectedWithoutJustificationIsAccepted() throws Exception {
		World w = world();
		justificationMandatory(w, false);
		// (f)
		VexStatementProposalData p = pending(w, AnalysisState.NOT_AFFECTED, null, "not reachable", null);
		proposalService.accept(p.getUuid(), WU);
		VexStatementProposalData after = reread(p);
		assertEquals(ProposalStatus.ACCEPTED, after.getStatus());
		assertNotNull(after.getTargetVulnAnalysis());
	}

	@Test
	void theGraphqlAcceptCarriesTheRefusal() throws Exception {
		World w = world();
		justificationMandatory(w, true);
		VexStatementProposalData p = pending(w, AnalysisState.NOT_AFFECTED, null, "not reachable", null);
		// (g)
		RelizaException e = assertThrows(RelizaException.class, () -> acceptByHand(orgFawUser(w), p.getUuid(), null));
		assertEquals(VulnAnalysisService.JUSTIFICATION_REQUIRED_MESSAGE, e.getMessage());
		assertEquals(ProposalStatus.PENDING, reread(p).getStatus());
	}
}
