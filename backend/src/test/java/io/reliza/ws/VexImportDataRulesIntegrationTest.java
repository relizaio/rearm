/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.FindingType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SourceFormat;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData.Fetcher;
import io.reliza.model.VulnerabilityRecordData.UpstreamSource;
import io.reliza.model.VulnerabilityRecordData.VulnSourceSnapshot;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.service.VexImportService;
import io.reliza.service.VulnerabilityRecordService;

/**
 * SAFE-1 design architecture-2 section 4.2 items 12 to 14, the verdict data rules: an ORG-scope statement
 * for a PURL no release of the org has is unmatched (REQ-105); an import never moves a same-scope analysis
 * to the other suppression class (REQ-106); a statement's severity takes effect only for SELF (REQ-107),
 * through the credential-less {@code importPipeline} as well as through an upload.
 */
class VexImportDataRulesIntegrationTest extends VexImportAuthorityTestBase {

	@Autowired private VexImportService vexImportService;
	@Autowired private VulnerabilityRecordService vulnerabilityRecordService;

	// ---- item 12: REQ-105 -------------------------------------------------------------------------

	@Test
	void anOrgScopeStatementForAPurlNoReleaseHasIsUnmatched() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		UUID art = manualUpload(orgFaw, w, vex(randomPurl(), notAffected(cve())), AnalysisScope.ORG, null);
		ImportSummary s = summary(art);
		assertEquals(1, s.getStatementsTotal());
		assertEquals(1, s.getStatementsUnmatched());
		assertEquals(0, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		assertTrue(proposals(art).isEmpty(), "no proposal");
	}

	@Test
	void aReleaseWriterWithoutFawLeavesTheFindingOpenOnTheOtherProduct() throws Exception {
		World w = world();
		UUID secondRelease = otherReleaseCarrying(w, w.purl());
		UserData releaseWriter = user(w, PermissionScope.RELEASE, w.release(), PermissionType.READ_WRITE,
				PermissionFunction.RESOURCE);
		String na = cve();
		UUID art = manualUpload(releaseWriter, w, vex(w.purl(), notAffected(na)), AnalysisScope.ORG, null);

		VexStatementProposalData p = proposal(art, na);
		assertEquals(AnalysisScope.ORG, p.getScope());
		assertEquals(w.orgUuid(), p.getScopeUuid());
		assertStagedForPermission(p, "ORG NOT_AFFECTED by a release writer");
		assertTrue(vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(w.orgUuid(), w.location(), na,
				FindingType.VULNERABILITY).isEmpty(), "no ORG analysis row exists");
		assertTrue(vulnAnalysisService.findAllVulnAnalysisAffectingRelease(secondRelease).stream()
				.noneMatch(va -> na.equals(va.getFindingId())), "nothing suppresses the finding on the second product");
	}

	// ---- item 13: REQ-106 -------------------------------------------------------------------------

	private VulnAnalysisData manualAnalysis(World w, UserData who, String cve, AnalysisState state,
			AnalysisJustification justification) throws Exception {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(w.orgUuid());
		dto.setLocation(w.purl());
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(cve);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.COMPONENT);
		dto.setScopeUuid(w.a().getUuid());
		dto.setState(state);
		dto.setJustification(justification);
		dto.setSeverity(VulnerabilitySeverity.HIGH);
		return vulnAnalysisService.createVulnAnalysis(dto, WhoUpdated.getWhoUpdated(who));
	}

	private VulnAnalysis row(UUID uuid) {
		return vulnAnalysisRepository.findById(uuid).orElseThrow();
	}

	/** An org-FAW SELF upload at COMPONENT over a manual row of the other suppression class: staged, row kept. */
	private void assertSameScopeConflict(World w, UserData orgFaw, AnalysisState manual,
			AnalysisJustification manualJustification, Stmt upload) throws Exception {
		VulnAnalysisData before = manualAnalysis(w, orgFaw, upload.cve(), manual, manualJustification);
		int revision = row(before.getUuid()).getRevision();
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), upload), AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, upload.cve());
		String what = manual + " then " + upload.state();
		assertEquals(ProposalStatus.PENDING, p.getStatus(), what);
		assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), p.getDemotionReason(), what);
		assertEquals(Map.of(ImportDemotionReason.SAME_SCOPE_CONFLICT, 1), demotions(summary(art)), what);
		VulnAnalysisData after = vulnAnalysisService.getVulnAnalysisData(before.getUuid()).orElseThrow();
		assertEquals(manual, after.getAnalysisState(), what + ": state kept");
		assertEquals(VulnerabilitySeverity.HIGH, after.getSeverity(), what + ": severity kept");
		assertEquals(revision, row(before.getUuid()).getRevision(), what + ": revision kept");
	}

	@Test
	void anUploadNeverMovesASameScopeAnalysisToTheOtherSuppressionClass() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		assertSameScopeConflict(w, orgFaw, AnalysisState.EXPLOITABLE, null, notAffected(cve()));
		assertSameScopeConflict(w, orgFaw, AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
				exploitable(cve()));
	}

	@Test
	void notAffectedToFalsePositiveAtTheSameScopeAutoAccepts() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		VulnAnalysisData manual = manualAnalysis(w, orgFaw, c, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE);
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), new Stmt(c, "false_positive", null, "high")),
				AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, c);
		assertAutoAccepted(p, "NOT_AFFECTED then FALSE_POSITIVE");
		assertEquals(manual.getUuid(), p.getTargetVulnAnalysis(), "the same-scope row is updated");
		assertEquals(AnalysisState.FALSE_POSITIVE, analysisOf(p).getAnalysisState());
	}

	// ---- item 14: REQ-107 -------------------------------------------------------------------------

	/** A canonical vulnerability record of {@code cve} in the org, rated CRITICAL. */
	private void criticalRecord(World w, String cve) {
		VulnSourceSnapshot s = new VulnSourceSnapshot();
		s.setUpstreamSource(UpstreamSource.NVD);
		s.setUpstreamVulnId(cve);
		s.setFetcher(Fetcher.DEPENDENCY_TRACK);
		s.setSeverity(VulnerabilitySeverity.CRITICAL);
		vulnerabilityRecordService.upsertFromSnapshots(w.orgUuid(), Set.of(cve), new ArrayList<>(List.of(s)), WU);
		assertEquals(VulnerabilitySeverity.CRITICAL,
				vulnerabilityRecordService.getByAlias(w.orgUuid(), cve).orElseThrow().getSeverity(), "precondition");
	}

	/** The supplier importer's call: importPipeline, VENDOR, no credential. */
	private VexImportResult pipeline(World w, String doc) throws Exception {
		VexImportInput input = new VexImportInput();
		input.setOrg(w.orgUuid());
		input.setSourceArtifact(artifact(w.orgUuid(), ArtifactType.VEX, BomFormat.CYCLONEDX, false));
		input.setContent(doc);
		input.setFormat(SourceFormat.CDX_VEX);
		input.setIssuerClass(IssuerClass.VENDOR);
		input.setRestrictToRelease(w.release());
		input.setVexScope(AnalysisScope.COMPONENT);
		input.setVexImportMode(ImportMode.AUTO_ACCEPT);
		return vexImportService.importPipeline(input, WhoUpdated.getAutoWhoUpdated());
	}

	private VexStatementProposalData onlyProposal(VexImportResult r) {
		assertEquals(1, r.getCreatedProposalUuids().size(), String.valueOf(r.getCreatedProposalUuids()));
		return proposalService.getProposal(r.getCreatedProposalUuids().get(0)).orElseThrow();
	}

	@Test
	void aVendorSeverityTakesEffectOnlyWhereItChangesNothing() throws Exception {
		World w = world();
		String low = cve();
		String critical = cve();
		String unrated = cve();
		for (String c : List.of(low, critical, unrated)) criticalRecord(w, c);

		VexStatementProposalData relabelled = onlyProposal(pipeline(w, vex(w.purl(), new Stmt(low, "exploitable", null, "low"))));
		assertEquals(ProposalStatus.PENDING, relabelled.getStatus());
		assertEquals(ImportDemotionReason.SEVERITY_CHANGE.name(), relabelled.getDemotionReason());

		VexStatementProposalData same = onlyProposal(pipeline(w, vex(w.purl(),
				new Stmt(critical, "exploitable", null, "critical"))));
		assertAutoAccepted(same, "VENDOR EXPLOITABLE rated as the record");
		assertEquals(VulnerabilitySeverity.CRITICAL, analysisOf(same).getSeverity());

		VexStatementProposalData none = onlyProposal(pipeline(w, vex(w.purl(), new Stmt(unrated, "exploitable", null, null))));
		assertAutoAccepted(none, "VENDOR EXPLOITABLE without a rating");
		assertEquals(VulnerabilitySeverity.CRITICAL, none.getSeverity());
		assertEquals(VulnerabilitySeverity.CRITICAL, analysisOf(none).getSeverity());
	}

	@Test
	void aSelfUploadWithFawMayReRate() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		criticalRecord(w, c);
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), new Stmt(c, "exploitable", null, "low")),
				AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, c);
		assertAutoAccepted(p, "SELF EXPLOITABLE rated LOW by an org-FAW user");
		assertEquals(VulnerabilitySeverity.LOW, analysisOf(p).getSeverity());
	}
}
