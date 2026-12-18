/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.AssessmentFields;
import io.reliza.model.FindingType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportedFrom;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ProposalStatus;
import io.reliza.model.Release;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.SourceFormat;
import io.reliza.model.UncontrolledRisks;
import io.reliza.model.UserData;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.service.FindingAssessmentResolver;
import io.reliza.service.LegacyOrgConclusion;
import io.reliza.service.VexImportService;

/**
 * FDAW-227 T-20 (3.8): an import never clears an uncontrolled risk on its own. (i) and (ii) step 6a over a RELEASE
 * record, through an upload and through the supplier pipeline, then a person accepts the staged statement; (iii) step
 * 6b over an ORG record that answers for the release, through both paths; (iv) the unrelated controls; (v) FDAW-250
 * round 1 (T-2): an {@code exploitable} statement under the ORG record through both paths, and its same-slot control.
 */
class VexImportUncontrolledRiskIntegrationTest extends VexImportAuthorityTestBase {

	private static final String REACHABLE = "Reachable from the service port.";
	private static final String RESIDUAL = "The service port stays open until the patch ships.";

	@Autowired private VexImportService vexImportService;
	@Autowired private FindingAssessmentResolver findingAssessmentResolver;

	private static Stmt inTriage(String cve) {
		return new Stmt(cve, "in_triage", null, "high");
	}

	/** The supplier importer's call: importPipeline, VENDOR, no credential, at the scope given. */
	private VexImportResult pipeline(World w, String doc, AnalysisScope scope) throws Exception {
		VexImportInput input = new VexImportInput();
		input.setOrg(w.orgUuid());
		input.setSourceArtifact(artifact(w.orgUuid(), ArtifactType.VEX, BomFormat.CYCLONEDX, false));
		input.setContent(doc);
		input.setFormat(SourceFormat.CDX_VEX);
		input.setIssuerClass(IssuerClass.VENDOR);
		input.setRestrictToRelease(w.release());
		input.setVexScope(scope);
		input.setVexImportMode(ImportMode.AUTO_ACCEPT);
		return vexImportService.importPipeline(input, WhoUpdated.getAutoWhoUpdated());
	}

	private VexStatementProposalData onlyProposal(VexImportResult r) {
		assertEquals(1, r.getCreatedProposalUuids().size(), String.valueOf(r.getCreatedProposalUuids()));
		return proposalService.getProposal(r.getCreatedProposalUuids().get(0)).orElseThrow();
	}

	private CreateVulnAnalysisDto dto(World w, String cve, AnalysisScope scope, UUID scopeUuid) {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(w.orgUuid());
		dto.setLocation(w.purl());
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(cve);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(scope);
		dto.setScopeUuid(scopeUuid);
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setDetails(REACHABLE);
		dto.setSeverity(VulnerabilitySeverity.HIGH);
		return dto;
	}

	/** A RELEASE record of the world's release, concluded EXPLOITABLE with NOT_ACCEPTABLE, as the dialog does. */
	private VulnAnalysisData uncontrolledReleaseRecord(World w, String cve) throws Exception {
		VulnAnalysisData v = vulnAnalysisService.createVulnAnalysis(dto(w, cve, AnalysisScope.RELEASE, w.release()), WU);
		return vulnAnalysisService.updateAnalysisState(v.getUuid(), AnalysisState.EXPLOITABLE, null, REACHABLE, null,
				null, List.of(AnalysisResponse.UPDATE), null, null, new AssessmentFields(null, null, null,
						ResidualRiskAcceptability.NOT_ACCEPTABLE, RESIDUAL, "SRMR-227 section 3",
						PatchDisposition.OUT_OF_CYCLE), WU);
	}

	/** An ORG record EXPLOITABLE with NOT_ACCEPTABLE, seeded as legacy data (FDAW-222 T-8). */
	private VulnAnalysisData uncontrolledOrgRecord(World w, String cve) throws Exception {
		CreateVulnAnalysisDto dto = dto(w, cve, AnalysisScope.ORG, w.orgUuid());
		dto.setResidualRiskAcceptability(ResidualRiskAcceptability.NOT_ACCEPTABLE);
		dto.setResidualRiskRationale(RESIDUAL);
		dto.setRiskFileReference("SRMR-227 section 3");
		return LegacyOrgConclusion.seed(vulnAnalysisService, vulnAnalysisRepository, dto, WU);
	}

	/** The release's stored findings, written as a scan writes them. */
	private void storedFindings(UUID release, String purl, String cve) {
		VulnerabilityDto f = new VulnerabilityDto(purl, cve, VulnerabilitySeverity.HIGH, Set.of(), new LinkedHashSet<>(),
				Set.of(), null, null, ZonedDateTime.parse("2026-01-01T00:00:00Z"), null, null, null, null, null, null);
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(new LinkedList<>(List.of(f)));
		m.setLastScanned(ZonedDateTime.now());
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		sharedReleaseService.saveReleaseMetrics(r, m);
	}

	private void assertKept(VulnAnalysisData before, String what) {
		VulnAnalysisData after = vulnAnalysisService.getVulnAnalysisData(before.getUuid()).orElseThrow();
		assertEquals(AnalysisState.EXPLOITABLE, after.getAnalysisState(), what);
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, after.getResidualRiskAcceptability(), what);
		assertEquals(vulnAnalysisRepository.findById(before.getUuid()).orElseThrow().getRevision(),
				vulnAnalysisRepository.findById(after.getUuid()).orElseThrow().getRevision(), what);
		assertEquals(before.getAnalysisHistory().size(), after.getAnalysisHistory().size(), what);
		assertTrue(UncontrolledRisks.isUncontrolledRecord(after), what);
	}

	private static void assertStaged(VexStatementProposalData p, ImportDemotionReason reason, String what) {
		assertEquals(ProposalStatus.PENDING, p.getStatus(), what);
		assertEquals(reason.name(), p.getDemotionReason(), what);
	}

	@Test
	void anInTriageStatementOverAnUncontrolledRecordAtItsScopeStagesAndAPersonMayAcceptIt() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		VulnAnalysisData record = uncontrolledReleaseRecord(w, c);
		int revision = vulnAnalysisRepository.findById(record.getUuid()).orElseThrow().getRevision();

		// (i) an org-FAW upload at RELEASE, issuer override VENDOR
		UUID art = manualUpload(orgFaw, w, vex(w.purl(), inTriage(c)), AnalysisScope.RELEASE, IssuerClass.VENDOR);
		VexStatementProposalData uploaded = proposal(art, c);
		assertStaged(uploaded, ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT, "(i)");
		assertEquals(Map.of(ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT, 1), demotions(summary(art)));
		assertKept(record, "(i)");
		assertEquals(revision, vulnAnalysisRepository.findById(record.getUuid()).orElseThrow().getRevision());

		// (ii) the supplier call at RELEASE
		VexImportResult r = pipeline(w, vex(w.purl(), inTriage(c)), AnalysisScope.RELEASE);
		assertStaged(onlyProposal(r), ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT, "(ii)");
		assertEquals(Map.of(ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT.name(), 1), r.getDemotionReasons());
		assertKept(record, "(ii)");

		// a person decides
		acceptByHand(orgFaw, uploaded.getUuid(), null);
		VulnAnalysisData after = vulnAnalysisService.getVulnAnalysisData(record.getUuid()).orElseThrow();
		assertEquals(AnalysisState.IN_TRIAGE, after.getAnalysisState());
		assertEquals(new ImportedFrom(uploaded.getUuid(), art),
				after.getAnalysisHistory().get(after.getAnalysisHistory().size() - 1).getImportedFrom());
		VexStatementProposalData accepted = proposalService.getProposal(uploaded.getUuid()).orElseThrow();
		assertEquals(VexProposalAcceptedVia.MANUAL, accepted.getAcceptedVia());
		assertEquals(orgFaw.getUuid(), accepted.getActedBy());
	}

	@Test
	void anInTriageStatementThatAnOrgUncontrolledRecordAnswersForStagesForAPerson() throws Exception {
		// (iii)
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		storedFindings(w.release(), w.purl(), c);
		VulnAnalysisData org = uncontrolledOrgRecord(w, c);

		VexImportResult r = pipeline(w, vex(w.purl(), inTriage(c)), AnalysisScope.COMPONENT);
		assertStaged(onlyProposal(r), ImportDemotionReason.PERSON_DECISION_REQUIRED, "supplier at COMPONENT");
		assertEquals(Map.of(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), 1), r.getDemotionReasons());

		UUID art = manualUpload(orgFaw, w, vex(w.purl(), inTriage(c)), AnalysisScope.RELEASE, null);
		assertStaged(proposal(art, c), ImportDemotionReason.PERSON_DECISION_REQUIRED, "upload at RELEASE");
		assertEquals(Map.of(ImportDemotionReason.PERSON_DECISION_REQUIRED, 1), demotions(summary(art)));

		List<VulnAnalysisData> rows = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(w.orgUuid(),
				w.location(), c, FindingType.VULNERABILITY);
		assertEquals(List.of(org.getUuid()), rows.stream().map(VulnAnalysisData::getUuid).toList(),
				"no RELEASE or COMPONENT record");
		List<ResolvedFinding> lines = findingAssessmentResolver
				.snapshot(sharedReleaseService.getReleaseData(w.release()).orElseThrow()).findings();
		assertEquals(1, lines.size());
		assertTrue(UncontrolledRisks.isUncontrolled(lines.get(0)));
		assertEquals(org.getUuid(), lines.get(0).record().getUuid());
	}

	@Test
	void unrelatedStatementsAreAccepted() throws Exception {
		// (iv)
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		storedFindings(w.release(), w.purl(), c);
		uncontrolledOrgRecord(w, c);

		String otherPurl = randomPurl();
		UUID other = otherReleaseCarrying(w, otherPurl);
		World ow = new World(w.org(), w.a(), w.branch(), other, w.bom(), w.inbound(), w.outbound(), otherPurl);
		UUID art = manualUpload(orgFaw, ow, vex(otherPurl, inTriage(c)), AnalysisScope.RELEASE, null);
		assertAutoAccepted(proposal(art, c), "another key");

		UUID unlisted = otherReleaseCarrying(w, w.purl());
		World uw = new World(w.org(), w.a(), w.branch(), unlisted, w.bom(), w.inbound(), w.outbound(), w.purl());
		UUID art2 = manualUpload(orgFaw, uw, vex(w.purl(), inTriage(c)), AnalysisScope.RELEASE, null);
		assertAutoAccepted(proposal(art2, c), "a release whose findings do not list the key");
	}

	/** One {@code exploitable} statement with a detail and a severity (FDAW-250 round 1, T-2). */
	private static String exploitableVex(String purl, String cve) {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":[{\"id\":\""
				+ cve + "\",\"ratings\":[{\"severity\":\"high\"}],\"analysis\":{\"state\":\"exploitable\",\"detail\":\""
				+ REACHABLE + "\"},\"affects\":[{\"ref\":\"" + purl + "\"}]}]}";
	}

	@Test
	void anExploitableStatementThatAnOrgUncontrolledRecordAnswersForStagesForAPerson() throws Exception {
		// (v) FDAW-250 round 1 (T-2): the write would carry no conclusion and answer first
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		storedFindings(w.release(), w.purl(), c);
		VulnAnalysisData org = uncontrolledOrgRecord(w, c);

		UUID art = manualUpload(orgFaw, w, exploitableVex(w.purl(), c), AnalysisScope.RELEASE, IssuerClass.VENDOR);
		assertStaged(proposal(art, c), ImportDemotionReason.PERSON_DECISION_REQUIRED, "upload at RELEASE");
		assertEquals(Map.of(ImportDemotionReason.PERSON_DECISION_REQUIRED, 1), demotions(summary(art)));

		VexImportResult r = pipeline(w, exploitableVex(w.purl(), c), AnalysisScope.COMPONENT);
		assertStaged(onlyProposal(r), ImportDemotionReason.PERSON_DECISION_REQUIRED, "supplier at COMPONENT");
		assertEquals(Map.of(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), 1), r.getDemotionReasons());

		List<VulnAnalysisData> rows = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(w.orgUuid(),
				w.location(), c, FindingType.VULNERABILITY);
		assertEquals(List.of(org.getUuid()), rows.stream().map(VulnAnalysisData::getUuid).toList(),
				"no RELEASE or COMPONENT record");
		List<ResolvedFinding> lines = findingAssessmentResolver
				.snapshot(sharedReleaseService.getReleaseData(w.release()).orElseThrow()).findings();
		assertEquals(1, lines.size());
		assertTrue(UncontrolledRisks.isUncontrolled(lines.get(0)));
		assertEquals(org.getUuid(), lines.get(0).record().getUuid());
	}

	@Test
	void anExploitableStatementOverTheUncontrolledRecordAtItsScopeIsAcceptedAndKeepsTheConclusion() throws Exception {
		// (v) control: the write keeps NOT_ACCEPTABLE, so the risk stays
		World w = world();
		UserData orgFaw = orgFawUser(w);
		String c = cve();
		storedFindings(w.release(), w.purl(), c);
		VulnAnalysisData record = uncontrolledReleaseRecord(w, c);

		UUID art = manualUpload(orgFaw, w, exploitableVex(w.purl(), c), AnalysisScope.RELEASE, IssuerClass.VENDOR);
		assertAutoAccepted(proposal(art, c), "exploitable at the record's own RELEASE slot");
		VulnAnalysisData after = vulnAnalysisService.getVulnAnalysisData(record.getUuid()).orElseThrow();
		assertEquals(AnalysisState.EXPLOITABLE, after.getAnalysisState());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, after.getResidualRiskAcceptability());
		assertTrue(UncontrolledRisks.isUncontrolledRecord(after));
		List<ResolvedFinding> lines = findingAssessmentResolver
				.snapshot(sharedReleaseService.getReleaseData(w.release()).orElseThrow()).findings();
		assertEquals(1, lines.size());
		assertEquals(record.getUuid(), lines.get(0).record().getUuid());
		assertTrue(UncontrolledRisks.isUncontrolled(lines.get(0)));
	}
}
