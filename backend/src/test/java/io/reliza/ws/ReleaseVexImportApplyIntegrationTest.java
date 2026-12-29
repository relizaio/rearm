/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import io.reliza.model.TrustAction;
import io.reliza.model.UncontrolledRisks;
import io.reliza.model.dto.ReleaseVexImport;
import io.reliza.service.VexAttestationBridge;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentGap;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ImportedFrom;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.UserData;
import io.reliza.model.VexComplianceFramework;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRefReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportSkipReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedReason;
import io.reliza.service.VulnAnalysisService;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-3, with FDAW-211 r3's (f) restated and (k) to (o): the release VEX import's
 * apply against a real database, through {@link ReleaseVexImportDataFetcher}, as a user holding Finding Analysis
 * write on the organization (the VEX artifact's storage stopped at {@code uploadArtifact}, as the SAFE-1 rig does).
 */
class ReleaseVexImportApplyIntegrationTest extends ReleaseVexImportTestBase {

	private static final RiskControl SEGMENTATION = new RiskControl(RiskControlType.COMPENSATING, "Network segmentation");
	private static final RiskControl LABEL = new RiskControl(RiskControlType.LABELING, "Stated in the instructions");

	@Autowired
	private VexAttestationBridge vexAttestationBridge;

	private VulnAnalysisData.AnalysisHistory newest(VulnAnalysisData va) {
		return va.getAnalysisHistory().get(va.getAnalysisHistory().size() - 1);
	}

	private VulnAnalysisData fresh(VulnAnalysisData va) {
		return vulnAnalysisService.getVulnAnalysisData(va.getUuid()).orElseThrow();
	}

	private VexStatementProposalData freshProposal(VexStatementProposalData p) {
		return proposalService.getProposal(p.getUuid()).orElseThrow();
	}

	// ---- (a), (b), (c) -------------------------------------------------------------------------

	@Test
	void autoAcceptAppliesTheSelectedRowsAndRecordsWhereEachEntryCameFrom() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve(), c2 = cve(), c3 = cve(), c4 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c2, VulnerabilitySeverity.HIGH), finding(w.purl(), c4, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()),
				entry(c2, exploitableAnalysis("Reachable from the service port"), "high", w.purl()),
				entry(c3, notAffectedAnalysis(), "high", w.purl()),
				entry(c4, notAffectedAnalysis(), "high", w.purl()));

		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(3, p.rows().size(), "rows " + p.rows());
		assertEquals(1, p.unmatched().size());
		assertEquals(c3, p.unmatched().get(0).findingId());
		assertEquals(ReleaseVexImportUnmatchedReason.NO_REFERENCE_MATCHED, p.unmatched().get(0).reason());
		assertEquals(ReleaseVexImportRefReason.NO_MATCHING_FINDING, p.unmatched().get(0).references().get(0).reason());
		assertTrue(p.unmatched().get(0).references().get(0).packageHasOtherFindings());
		int uploads = uploaded.size();

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(),
				List.of(row(p, c1), row(p, c2)));

		assertEquals(2, r.applied());
		assertEquals(0, r.staged());
		assertEquals(0, r.errored());
		assertTrue(r.skipped().isEmpty(), "skipped " + r.skipped());
		assertEquals(uploads + 1, uploaded.size(), "one VEX artifact stored");
		UUID art = r.artifact();
		assertEquals(uploaded.get(uploaded.size() - 1), art);
		assertTrue(rd(w.release()).getArtifacts().contains(art), "the VEX is an artifact of the release");
		assertEquals(2, proposals(art).size(), "no proposal for the unselected row");
		for (String c : List.of(c1, c2)) {
			VexStatementProposalData prop = proposal(art, c);
			assertAutoAccepted(prop, c);
			assertEquals(VexProposalAcceptedVia.IMPORT, prop.getAcceptedVia(), c);
			assertEquals(ImportPrincipal.USER, prop.getAcceptedByKind(), c);
			assertEquals(u.getUuid(), prop.getAcceptedByCredential(), c);
			VulnAnalysisData va = analysisOf(prop);
			assertEquals(AnalysisScope.RELEASE, va.getScope());
			assertEquals(w.release(), va.getScopeUuid());
			assertEquals(DiscoveryMethod.SBOM_ANALYSIS, va.getDiscoveryMethod());
			assertEquals(new ImportedFrom(prop.getUuid(), art), newest(va).getImportedFrom());
			assertEquals(u.getUuid(), newest(va).getWhoUpdated().getLastUpdatedBy());
		}
		assertNull(storedAnalysis(w, w.purl(), c4, AnalysisScope.RELEASE), "the unselected row wrote nothing");
		ImportSummary s = summary(art);
		assertEquals(ImportOverrideOutcome.NONE, s.getOverrideOutcome());
		assertTrue(s.getDemotions().isEmpty(), "demotions " + s.getDemotions());
		assertEquals(2, s.getProposalsAutoAccepted());
	}

	@Test
	void aWrongDigestIsRefusedBeforeAnythingIsStored() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		Map<UUID, String> before = analysisState(w);
		int uploads = uploaded.size();
		String other = cdxDoc(entry(c1, notAffectedAnalysis(), "low", w.purl()));
		RelizaException e = assertThrows(RelizaException.class, () -> apply(u, w, other, AnalysisScope.RELEASE,
				"AUTO_ACCEPT", p.documentDigest(), p.rows()));
		assertEquals("The file differs from the one previewed; preview it again", e.getMessage());
		assertEquals(uploads, uploaded.size(), "no artifact");
		assertEquals(before, analysisState(w), "no analysis");
	}

	@Test
	void aRowWhoseFindingIsGoneIsSkippedAndTheOthersApply() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve(), c2 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c2, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()),
				entry(c2, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		seedFindings(w.release(), finding(w.purl(), c2, VulnerabilitySeverity.HIGH));

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());

		assertEquals(1, r.skipped().size());
		assertEquals(row(p, c1).findingKey(), r.skipped().get(0).findingKey());
		assertEquals(ReleaseVexImportSkipReason.CHANGED_SINCE_PREVIEW, r.skipped().get(0).reason());
		assertEquals(1, r.applied());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));
		assertNotNull(storedAnalysis(w, w.purl(), c2, AnalysisScope.RELEASE));
	}

	// ---- (d), (e) ------------------------------------------------------------------------------

	@Test
	void stagedRowsKeepTheMethodAndALaterAcceptWritesItAndTheProvenance() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "STAGE");
		assertEquals(1, r.staged());
		assertEquals(0, r.applied());
		VexStatementProposalData prop = proposal(r.artifact(), c1);
		assertEquals(ProposalStatus.PENDING, prop.getStatus());
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, prop.getDiscoveryMethod());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));

		UserData acceptor = importer(w);
		acceptByHand(acceptor, prop.getUuid(), null);

		VexStatementProposalData accepted = freshProposal(prop);
		assertEquals(VexProposalAcceptedVia.MANUAL, accepted.getAcceptedVia());
		assertEquals(acceptor.getUuid(), accepted.getAcceptedByCredential());
		VulnAnalysisData va = analysisOf(accepted);
		assertEquals(DiscoveryMethod.SBOM_ANALYSIS, va.getDiscoveryMethod());
		assertEquals(new ImportedFrom(prop.getUuid(), r.artifact()), newest(va).getImportedFrom());
	}

	@Test
	void aConditionalClaimWaitsForItsAttestationAndThenCarriesTheProvenance() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, "{\"state\":\"not_affected\",\"justification\":\"protected_at_perimeter\"}",
				"high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertTrue(row(p, c1).needsAttestation());
		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(1, r.attestationsDeferred());
		assertEquals(0, r.applied());
		VexStatementProposalData prop = proposal(r.artifact(), c1);
		assertNotNull(prop.getMitigationAttestation());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));

		vexAttestationBridge.attestAndPropagate(prop.getMitigationAttestation(), "Perimeter firewall rule 12", WU);

		VulnAnalysisData va = storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE);
		assertNotNull(va);
		assertEquals(new ImportedFrom(prop.getUuid(), r.artifact()), newest(va).getImportedFrom());
	}

	// ---- (f) restated --------------------------------------------------------------------------

	@Test
	void anImportOverAStoredAnalysisKeepsItsRiskLevelAndControls() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		VulnAnalysisData stored = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c1, d -> {
			d.setState(AnalysisState.IN_TRIAGE);
			d.setSeverity(VulnerabilitySeverity.MEDIUM);
			d.setRiskLevel(RiskLevel.HIGH);
			d.setControls(List.of(SEGMENTATION, LABEL));
		});
		String doc = cdxDoc(entry(c1, exploitableAnalysis("New details from the import"), null, w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(TrustAction.AUTO_ACCEPT, row(p, c1).verdict());
		assertNull(row(p, c1).demotionReason());

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());

		assertEquals(1, r.applied());
		VulnAnalysisData va = fresh(stored);
		assertEquals(AnalysisState.EXPLOITABLE, va.getAnalysisState());
		assertEquals(RiskLevel.HIGH, va.getRiskLevel());
		assertEquals(List.of(SEGMENTATION, LABEL), va.getControls());
		assertEquals(AnalysisState.EXPLOITABLE, newest(va).getState());
		assertEquals("New details from the import", newest(va).getDetails());
		assertNotNull(newest(va).getImportedFrom());
	}

	// ---- (g) -----------------------------------------------------------------------------------

	@Test
	void aSelfImportOfReArmsOwnVexStoresTheOriginalDetailsAndTypedFields() throws Exception {
		World source = world();
		UserData u = importer(source);
		String c1 = cve();
		String details = "Reachable only on the service port.\nThe device closes it at boot.";
		seedFindings(source.release(), finding(source.purl(), c1, VulnerabilitySeverity.HIGH));
		createAnalysis(source, AnalysisScope.RELEASE, source.purl(), c1, d -> {
			d.setState(AnalysisState.NOT_AFFECTED);
			d.setJustification(AnalysisJustification.CODE_NOT_REACHABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setDetails(details);
			d.setDiscoveryMethod(DiscoveryMethod.SUPPLIER_NOTIFICATION);
			d.setRiskLevel(RiskLevel.LOW);
			d.setControls(List.of(SEGMENTATION, LABEL));
		});
		// The details as the record holds them (the write path may normalize them) and as the VEX carries them.
		String original = newest(storedAnalysis(source, source.purl(), c1, AnalysisScope.RELEASE)).getDetails();
		assertTrue(original.contains("\n"), "multi-line details stored: " + original);
		String exported = releaseService.generateCdxVex(rd(source.release()), true, true, null, null);
		String exportedDetail = vulnerability(Utils.OM.readTree(exported), c1).path("analysis").path("detail").asString();

		// The exporter writes the details on one line; the import takes ReARM's suffix off what it wrote.
		String onOneLine = original.replaceAll("\\s+", " ").strip();
		assertTrue(exportedDetail.startsWith(onOneLine + " | Discovery method: "), exportedDetail);
		// Over the record it was exported from: SAME (T-2 (g) on the real exporter).
		ReleaseVexImportPreview same = preview(u, source, exported, AnalysisScope.RELEASE);
		assertEquals(ReleaseVexImport.ReleaseVexImportChange.SAME, row(same, c1).change(),
				"row " + row(same, c1) + " of " + exported);
		assertTrue(row(same, c1).detailsSuffixRemoved());
		assertEquals(onOneLine, row(same, c1).details());

		World target = world();
		UserData v = importer(target);
		seedFindings(target.release(), finding(source.purl(), c1, VulnerabilitySeverity.HIGH));
		ReleaseVexImportResult r = previewAndApply(v, target, exported, AnalysisScope.RELEASE, "AUTO_ACCEPT");
		assertEquals(1, r.applied(), "result " + r);
		VulnAnalysisData va = storedAnalysis(target, source.purl(), c1, AnalysisScope.RELEASE);
		assertEquals(onOneLine, newest(va).getDetails());
		assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, va.getDiscoveryMethod());
		assertNull(va.getRiskLevel(), "a not-affected export states no risk level (FDAW-400)");
		assertEquals(List.of(), va.getControls(), "a not-affected export states no controls (FDAW-400)");
		String again = releaseService.generateCdxVex(rd(target.release()), true, true, null, null);
		assertEquals(exportedDetail,
				vulnerability(Utils.OM.readTree(again), c1).path("analysis").path("detail").asString());
	}

	private static JsonNode vulnerability(JsonNode doc, String id) {
		for (JsonNode v : doc.path("vulnerabilities")) {
			if (id.equals(v.path("id").asString())) return v;
		}
		throw new AssertionError(id + " not in " + doc);
	}

	// ---- (h) -----------------------------------------------------------------------------------

	@Test
	void oneStatementForACveLineAndItsGhsaLineStagesTwoProposals() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		String ghsa = "GHSA-" + UUID.randomUUID().toString().substring(0, 4) + "-abcd-efgh";
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), ghsa, VulnerabilitySeverity.HIGH, c1));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(2, p.rows().size());
		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "STAGE", p.documentDigest(), p.rows());
		assertEquals(2, r.staged());
		List<VexStatementProposalData> props = proposals(r.artifact());
		assertEquals(2, props.size());
		for (VexStatementProposalData prop : props) assertEquals(ProposalStatus.PENDING, prop.getStatus());
	}

	// ---- (i), (j) ------------------------------------------------------------------------------

	@Test
	void justificationMandatoryTurnedOnAfterThePreviewRefusesThatRowOnly() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve(), c2 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c2, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, "{\"state\":\"not_affected\"}", "high", w.purl()),
				entry(c2, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertNull(row(p, c1).refusal());
		settings(w, true, null);

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());

		assertEquals(1, r.skipped().size());
		assertEquals(ReleaseVexImportSkipReason.REFUSED, r.skipped().get(0).reason());
		assertEquals(VulnAnalysisService.JUSTIFICATION_REQUIRED_MESSAGE, r.skipped().get(0).message());
		assertEquals(0, r.errored());
		assertEquals(1, r.applied());
		assertEquals(1, proposals(r.artifact()).size(), "no proposal for the refused row");
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));
		assertNotNull(storedAnalysis(w, w.purl(), c2, AnalysisScope.RELEASE));
	}

	@Test
	void theFrameworkCheckAndTheTextCheckRefuseRowsSentAnyway() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve(), c2 = cve(), c3 = cve(), c4 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c2, VulnerabilitySeverity.HIGH), finding(w.purl(), c3, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c4, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, exploitableAnalysis(null), "high", w.purl()),
				entry(c2, notAffectedAnalysis(), "high", w.purl()),
				entry(c3, "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":"
						+ jsonString("Safe \u202E txt.exe") + "}", "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertNull(row(p, c1).refusal(), "no framework yet");
		assertNotNull(row(p, c3).refusal());
		assertNull(row(p, c3).details(), "the refused text is left out");
		settings(w, null, VexComplianceFramework.CISA);

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());

		Map<String, String> refused = new LinkedHashMap<>();
		r.skipped().forEach(s -> {
			assertEquals(ReleaseVexImportSkipReason.REFUSED, s.reason());
			refused.put(s.findingKey(), s.message());
		});
		assertEquals(2, refused.size(), "skipped " + r.skipped());
		assertTrue(refused.get(row(p, c1).findingKey()).startsWith("EXPLOITABLE analysis requires an action statement"));
		assertEquals("The VEX details holds a control or invisible formatting character",
				refused.get(row(p, c3).findingKey()));
		assertFalse(refused.get(row(p, c3).findingKey()).contains("\u202E"));
		assertEquals(0, r.errored());
		assertEquals(1, r.applied());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));
		assertNull(storedAnalysis(w, w.purl(), c3, AnalysisScope.RELEASE));
		assertNotNull(storedAnalysis(w, w.purl(), c2, AnalysisScope.RELEASE));
		assertEquals(1, proposals(r.artifact()).size());

		// The row the preview already refused, now with the framework on, sent anyway.
		ReleaseVexImportPreview p2 = preview(u, w, doc, AnalysisScope.RELEASE);
		assertNotNull(row(p2, c1).refusal());
		ReleaseVexImportResult r2 = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p2.documentDigest(),
				List.of(row(p2, c1)));
		assertEquals(ReleaseVexImportSkipReason.REFUSED, r2.skipped().get(0).reason());
		assertEquals(row(p2, c1).refusal(), r2.skipped().get(0).message());

		// The stored VEX is the uploaded file, byte for byte.
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Resource> files = ArgumentCaptor.forClass(Resource.class);
		verify(uploads, atLeastOnce()).uploadArtifact(any(), files.capture(), any(), any(), any(), any());
		assertArrayEquals(doc.getBytes(StandardCharsets.UTF_8), files.getValue().getContentAsByteArray());
		assertEquals("release-vex.json", files.getValue().getFilename());
	}

	// ---- (k), (l), (m): the residual risk conclusion is never sent and never changed -------------

	private void assertConclusionGapsShow(World w, String c) throws Exception {
		ResolvedFinding line = findingAssessmentResolver.resolve(rd(w.release()), null).stream()
				.filter(l -> c.equals(l.finding().vulnId())).findFirst().orElseThrow();
		List<AssessmentGap> gaps = AssessmentCompleteness.gapsOf(line.effectiveState(), line.entry(),
				line.knownExploited());
		assertTrue(gaps.contains(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY), "gaps " + gaps);
		assertTrue(gaps.contains(AssessmentGap.RESIDUAL_RISK_RATIONALE), "gaps " + gaps);
	}

	private static void assertNoConclusion(VulnAnalysisData va) {
		VulnAnalysisData.AnalysisHistory e = va.getAnalysisHistory().get(va.getAnalysisHistory().size() - 1);
		assertNull(e.getResidualRiskAcceptability());
		assertNull(e.getResidualRiskRationale());
		assertNull(e.getRiskFileReference());
		assertNull(va.getResidualRiskAcceptability());
		assertNull(va.getResidualRiskRationale());
		assertNull(va.getRiskFileReference());
	}

	@ParameterizedTest
	@EnumSource(value = AnalysisScope.class, names = { "RELEASE", "BRANCH", "COMPONENT", "ORG" })
	void anImportedExploitableOnANewRecordHasNoConclusionAndShowsTheGaps(AnalysisScope scope) throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, exploitableAnalysis("Reachable"), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, scope);
		assertEquals(TrustAction.AUTO_ACCEPT, row(p, c1).verdict());
		ReleaseVexImportResult r = apply(u, w, doc, scope, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(1, r.applied());
		VulnAnalysisData va = storedAnalysis(w, w.purl(), c1, scope);
		assertNotNull(va, scope.name());
		assertEquals(AnalysisState.EXPLOITABLE, va.getAnalysisState());
		assertNoConclusion(va);
		assertConclusionGapsShow(w, c1);
	}

	@Test
	void anImportedOpenVexAffectedOnANewRecordHasNoConclusionAndShowsTheGaps() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = "{\"@context\":\"https://openvex.dev/ns/v0.2.0\",\"@id\":\"https://example.com/vex/1\","
				+ "\"author\":\"test\",\"timestamp\":\"2026-11-01T00:00:00Z\",\"version\":1,\"statements\":[{"
				+ "\"vulnerability\":{\"name\":\"" + c1 + "\"},\"products\":[{\"@id\":\"" + w.purl() + "\"}],"
				+ "\"status\":\"affected\",\"action_statement\":\"Update to 1.0.1\"}]}";
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(1, p.rows().size(), "preview " + p);
		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(1, r.applied(), "result " + r);
		VulnAnalysisData va = storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE);
		assertEquals(AnalysisState.EXPLOITABLE, va.getAnalysisState());
		assertNoConclusion(va);
		assertConclusionGapsShow(w, c1);
	}

	/** A record holding a conclusion; at ORG one stored before FDAW-222, which the service now refuses to write. */
	private VulnAnalysisData concluded(World w, AnalysisScope scope, String c) throws RelizaException {
		return createLegacyAnalysis(w, scope, w.purl(), c, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setDetails("Stored details");
			d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			d.setResidualRiskRationale("Closed port; patched in the next release.");
			d.setRiskFileReference("RMF-12");
			d.setPatchDisposition(PatchDisposition.REGULAR_CYCLE);
		});
	}

	private static void assertConclusionKept(VulnAnalysisData va, String what) {
		VulnAnalysisData.AnalysisHistory e = va.getAnalysisHistory().get(va.getAnalysisHistory().size() - 1);
		for (Object[] pair : new Object[][] {
				{ ResidualRiskAcceptability.ACCEPTABLE, e.getResidualRiskAcceptability(), va.getResidualRiskAcceptability() },
				{ "Closed port; patched in the next release.", e.getResidualRiskRationale(), va.getResidualRiskRationale() },
				{ "RMF-12", e.getRiskFileReference(), va.getRiskFileReference() },
				{ PatchDisposition.REGULAR_CYCLE, e.getPatchDisposition(), va.getPatchDisposition() } }) {
			assertEquals(pair[0], pair[1], what + " entry");
			assertEquals(pair[0], pair[2], what + " record");
		}
	}

	@ParameterizedTest
	@EnumSource(value = AnalysisScope.class, names = { "RELEASE", "BRANCH", "COMPONENT", "ORG" })
	void anImportOverAConcludedRecordKeepsTheConclusion(AnalysisScope scope) throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		VulnAnalysisData stored = concluded(w, scope, c1);

		// (i) same suppression class: applied now
		String doc = cdxDoc(entry(c1, exploitableAnalysis("New details"), "high", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, scope, "AUTO_ACCEPT");
		assertEquals(1, r.applied(), scope + " " + r);
		VulnAnalysisData va = fresh(stored);
		assertConclusionKept(va, scope + " (i)");
		assertEquals("New details", newest(va).getDetails());

		// (ii) the other class: staged with SAME_SCOPE_CONFLICT, then accepted by hand
		String na = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, na, scope);
		assertEquals(TrustAction.STAGE, row(p, c1).verdict());
		assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), row(p, c1).demotionReason());
		ReleaseVexImportResult r2 = apply(u, w, na, scope, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(1, r2.staged());
		VexStatementProposalData prop = proposal(r2.artifact(), c1);
		assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), prop.getDemotionReason());
		acceptByHand(u, prop.getUuid(), "Reviewed");
		VulnAnalysisData after = fresh(stored);
		assertEquals(AnalysisState.NOT_AFFECTED, after.getAnalysisState());
		assertConclusionKept(after, scope + " (ii)");
	}

	@Test
	void aLegacyNotAcceptableRecordWithoutAPlanKeepsNone() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		VulnAnalysisData stored = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c1, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setResidualRiskAcceptability(ResidualRiskAcceptability.NOT_ACCEPTABLE);
			d.setResidualRiskRationale("Must be patched.");
		});
		VulnAnalysis row = vulnAnalysisRepository.findById(stored.getUuid()).orElseThrow();
		Map<String, Object> legacy = new LinkedHashMap<>(row.getRecordData());
		legacy.remove("patchDisposition");
		List<Map<String, Object>> entries = new ArrayList<>();
		for (Object e : (List<?>) legacy.get("analysisHistory")) {
			@SuppressWarnings("unchecked")
			Map<String, Object> entry = new LinkedHashMap<>((Map<String, Object>) e);
			entry.remove("patchDisposition");
			entries.add(entry);
		}
		legacy.put("analysisHistory", entries);
		row.setRecordData(legacy);
		vulnAnalysisRepository.save(row);
		assertNull(fresh(stored).getPatchDisposition());

		String doc = cdxDoc(entry(c1, exploitableAnalysis("New details"), "high", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT");
		assertEquals(1, r.applied());
		VulnAnalysisData va = fresh(stored);
		assertEquals(2, va.getAnalysisHistory().size());
		assertNull(va.getPatchDisposition());
		assertNull(newest(va).getPatchDisposition());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, va.getResidualRiskAcceptability());
	}

	@Test
	void aStagedExploitableAcceptedLaterHasNoConclusionAndShowsTheGaps() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, exploitableAnalysis("Reachable"), "high", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "STAGE");
		assertEquals(1, r.staged());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE));
		acceptByHand(u, proposal(r.artifact(), c1).getUuid(), null);
		VulnAnalysisData va = storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE);
		assertEquals(AnalysisState.EXPLOITABLE, va.getAnalysisState());
		assertNoConclusion(va);
		assertConclusionGapsShow(w, c1);
	}

	/**
	 * FDAW-250 round 1 (T-2, the tester's probe r3; FDAW-227 3.8 6b, T-20 (vi)): an {@code exploitable} statement at
	 * RELEASE would create a conclusion-less record that answers before an uncontrolled ORG record, so it is staged
	 * for a person, in the preview and in the apply alike.
	 */
	@Test
	void anExploitableStatementUnderAnUncontrolledOrgRecordIsStagedForAPerson() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		VulnAnalysisData org = createLegacyAnalysis(w, AnalysisScope.ORG, w.purl(), c1, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setDetails("Stored details");
			d.setResidualRiskAcceptability(ResidualRiskAcceptability.NOT_ACCEPTABLE);
			d.setResidualRiskRationale("Must be patched.");
		});
		String doc = cdxDoc(entry(c1, exploitableAnalysis("Reachable"), "high", w.purl()));

		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(TrustAction.STAGE, row(p, c1).verdict());
		assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), row(p, c1).demotionReason());

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		assertEquals(0, r.applied(), "result " + r);
		assertEquals(1, r.staged(), "result " + r);
		VexStatementProposalData prop = proposal(r.artifact(), c1);
		assertEquals(ProposalStatus.PENDING, prop.getStatus());
		assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), prop.getDemotionReason());
		assertNull(storedAnalysis(w, w.purl(), c1, AnalysisScope.RELEASE), "no RELEASE record");

		ResolvedFinding line = findingAssessmentResolver.resolve(rd(w.release()), null).stream()
				.filter(l -> c1.equals(l.finding().vulnId())).findFirst().orElseThrow();
		assertEquals(org.getUuid(), line.record().getUuid());
		assertTrue(UncontrolledRisks.isUncontrolled(line));
	}

	// ---- (n), (o): the stored summary records the issuer decision ------------------------------

	@Test
	void aVendorPickIsLoweredAndASeverityChangeIsTheOnlyDemotion() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve(), c2 = cve(), c3 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c2, VulnerabilitySeverity.HIGH), finding(w.purl(), c3, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()),
				entry(c2, exploitableAnalysis("Reachable"), "high", w.purl()),
				entry(c3, exploitableAnalysis("Reachable"), "low", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT",
				"issuerClass", "VENDOR");
		ImportSummary s = summary(r.artifact());
		assertEquals(ImportOverrideOutcome.LOWERED, s.getOverrideOutcome());
		assertEquals(Map.of(ImportDemotionReason.SEVERITY_CHANGE, 1), demotions(s));
		VexStatementProposalData p3 = proposal(r.artifact(), c3);
		assertEquals(ProposalStatus.PENDING, p3.getStatus());
		assertEquals(ImportDemotionReason.SEVERITY_CHANGE.name(), p3.getDemotionReason());
	}

	@Test
	void aSelfPickIsRecordedAsUnchanged() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportResult r = previewAndApply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT",
				"issuerClass", "SELF");
		assertEquals(ImportOverrideOutcome.UNCHANGED, summary(r.artifact()).getOverrideOutcome());
		assertEquals(1, r.applied());
	}

	@Test
	void anEmptySelectionIsRefused() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c1 = cve();
		seedFindings(w.release(), finding(w.purl(), c1, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c1, notAffectedAnalysis(), "high", w.purl()));
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		List<ReleaseVexImportRow> none = List.of();
		RelizaException e = assertThrows(RelizaException.class,
				() -> apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), none));
		assertEquals("Select at least one row to apply", e.getMessage());
	}
}
