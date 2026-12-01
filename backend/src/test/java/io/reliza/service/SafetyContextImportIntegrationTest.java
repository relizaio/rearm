/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;

/**
 * SAFETY_CONTEXT import against a real database. The release inventory and the scope target are
 * mocked; everything else (gate, no-op, supersede, audit path, unique indexes) is real.
 */
class SafetyContextImportIntegrationTest extends SafetyContextImportTestBase {

	@Autowired private SafetyContextImportWriter writer;
	@Autowired private SafetyContextRecheckService recheck;

	/** A COMPONENT-scope pump candidate at a given document hash, level and rank, for direct writer calls. */
	private SafetyContextProposalData writerCandidate(String docHash, String assertionHash, String levelRaw, int rank) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(component);
		d.setComponentPurl(PUMP);
		d.setSchemeKey("IEC-62304");
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId("asset-pump");
		d.setLevelRaw(levelRaw);
		d.setLevelNormalized("Class " + levelRaw.toUpperCase());
		d.setLevelRank(rank);
		d.setLevelNote(LevelNote.OK);
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setReleaseUuid(release);
		d.setReleaseComponent(component);
		d.setSourceAssertionHash(assertionHash);
		d.setSourceDocumentHash(docHash);
		d.setLineageKey("lineage-" + UUID.randomUUID());
		return d;
	}

	/**
	 * CROSS_DOC_CONFLICT marks a level change that came from a document different from the one the
	 * active record was accepted from; a lower level re-declared by the very same document is a
	 * legitimate correction, not a conflict between two sources, even though it is still a downgrade.
	 */
	@Test
	void sameDocumentReuploadIsNeverACrossDocConflictEvenOnADowngrade() throws Exception {
		service.upsertActive(writerCandidate("DOC_A", "assertion-1", "C", 2), AcceptedVia.AUTO_SELF,
			uploader.getLastUpdatedBy(), null, uploader);
		SafetyContextProposalData sameDocLower = writerCandidate("DOC_A", "assertion-2", "B", 1);
		SafetyContextTrustPolicy.ReleaseChain chain = new SafetyContextTrustPolicy.ReleaseChain(org, release, branch, component);
		writer.importAll(List.of(sameDocLower), chain, null, uploader);
		SafetyContextProposalData staged = pending().stream()
			.filter(p -> sameDocLower.getUuid().equals(p.getUuid())).findFirst().orElseThrow();
		assertEquals(LevelChange.DOWNGRADE, staged.getLevelChange(), "the level really dropped, this is not a no-op");
		assertFalse(staged.isConflictFlag(), "the active record came from this very document, so this is not a cross-document conflict");
		assertFalse(staged.getNotes().contains(Note.CROSS_DOC_CONFLICT));
	}

	@Test
	void selfAutoAcceptsWithProvenance() throws Exception {
		ImportSummary s = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(2, s.getProposalsAutoAccepted());
		List<SafetyContextRecordData> records = active();
		assertEquals(2, records.size());
		SafetyContextRecordData pump = records.stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst().orElseThrow();
		assertEquals("Class C", pump.getLevelNormalized());
		assertEquals(2, pump.getLevelRank());
		assertEquals(AcceptedVia.AUTO_SELF, pump.getAcceptedVia());
		assertEquals(GateRule.SELF_AUTO, pump.getGateRule());
		assertEquals(IssuerClass.SELF, pump.getIssuerClassEffective());
		assertEquals(pumpComponent, pump.getSbomComponentUuid());
		assertNotNull(pump.getSpecCommit());
		assertNotNull(pump.getAcceptedAt());
		assertTrue(pump.getSourceAssertionJson().contains("asset-pump"));
		assertFalse(pump.getSourceAssertionJson().contains("asset-tls"), "only the asset's own JSON is stored");
	}

	@Test
	void thirdPartyStages() throws Exception {
		ImportSummary s = upload(twoAssets("class-c"), null);
		assertEquals(2, s.getProposalsCreated());
		assertEquals(2, pending().size());
		assertTrue(active().isEmpty());
	}

	@Test
	void reuploadIsANoOp() throws Exception {
		upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		ImportSummary again = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(2, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsAutoAccepted());
		assertEquals(2, active().size());

		upload(twoAssets("class-c"), null);
		ImportSummary staged = upload(twoAssets("class-c"), null);
		assertEquals(2, staged.getStatementsUnchanged(), "identical to ACTIVE, so nothing is staged");
		assertTrue(pending().isEmpty());
	}

	@Test
	void downgradeStagesEvenForSelfAndNeedsACommentToAccept() throws Exception {
		upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		ImportSummary s = upload(twoAssets("class-b"), ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(1, s.getStatementsUnchanged());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(GateRule.DOWNGRADE, p.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());

		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, " ", reviewer));
		SafetyContextProposalData accepted = service.accept(p.getUuid(), null, "re-assessed", reviewer);
		assertEquals(ProposalStatus.ACCEPTED, accepted.getStatus());
		SafetyContextRecordData pump = active().stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst().orElseThrow();
		assertEquals("Class B", pump.getLevelNormalized());
		assertEquals(AcceptedVia.MANUAL, pump.getAcceptedVia());
		assertFalse(pump.isAcceptedByUploader());
		assertEquals("re-assessed", pump.getAcceptComment());
		List<SafetyContextRecordData> all = service.recordsApplyingTo(org, release, null, component, Set.of(PUMP, TLS), true, 100, 0);
		assertEquals(1, all.stream().filter(r -> r.getStatus() == RecordStatus.SUPERSEDED
			&& pump.getUuid().equals(r.getSupersededBy())).count(), "the old record is kept and points at the new one");
	}

	@Test
	void upgradeSupersedes() throws Exception {
		upload(twoAssets("class-b"), ArtifactBelongsTo.RELEASE);
		ImportSummary s = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsAutoAccepted());
		assertEquals(2, active().size());
		assertEquals(3, service.recordsApplyingTo(org, release, null, component, Set.of(PUMP, TLS), true, 100, 0).size());
	}

	@Test
	void differentAssetsOnOneComponentAreNotADowngrade() throws Exception {
		String json = doc(List.of(new Asset("asset-high", "comp-pump", PUMP, "IEC-62304", "C"),
			new Asset("asset-low", "comp-pump", PUMP, "IEC-62304", "A")));
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(2, s.getProposalsAutoAccepted());
		String reversed = doc(List.of(new Asset("asset-low", "comp-pump", PUMP, "IEC-62304", "A"),
			new Asset("asset-high", "comp-pump", PUMP, "IEC-62304", "C")));
		assertEquals(2, upload(reversed, ArtifactBelongsTo.RELEASE).getStatementsUnchanged(), "order does not matter");
	}

	@Test
	void vendorRuleAndIgnoredOverride() throws Exception {
		// A credential without Finding Analysis write at the target: the VENDOR override raises trust
		// over the THIRD_PARTY binding, so it is ignored (SAFE-1 REQ-103), and the levels stage.
		ImportSummary s = upload(twoAssets("class-c"), null, IssuerClass.VENDOR, null, ImportAuthority.NONE, uploader);
		assertEquals(2, s.getProposalsCreated());
		assertTrue(s.getErrorMessages().stream().anyMatch(m -> m.contains("ignored")));
		assertEquals(ImportOverrideOutcome.IGNORED, s.getOverrideOutcome());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(IssuerClass.THIRD_PARTY, p.getIssuerClassEffective());
		assertEquals(IssuerClass.VENDOR, p.getIssuerOverride());
		assertTrue(p.getNotes().contains(Note.OVERRIDE_IGNORED));
	}

	@Test
	void rejectedProposalStaysRejectedOnReupload() throws Exception {
		upload(twoAssets("class-c"), null);
		for (SafetyContextProposalData p : pending()) service.reject(p.getUuid(), "not ours", reviewer);
		ImportSummary again = upload(twoAssets("class-c"), null);
		assertEquals(2, again.getStatementsUnchanged());
		assertTrue(pending().isEmpty());
	}

	@Test
	void unmatchedNeedsAReleaseComponentToAccept() throws Exception {
		String json = doc(List.of(new Asset("asset-x", "comp-x", "pkg:npm/unknown@1.0.0", "IEC-62304", "C")));
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getStatementsUnmatched());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, null, reviewer));
		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), UUID.randomUUID(), null, reviewer));
		assertEquals(ProposalStatus.ACCEPTED, service.accept(p.getUuid(), pumpComponent, null, reviewer).getStatus());
	}

	@Test
	void sameSchemeTwiceInOneAssetStagesOneConflict() throws Exception {
		String json = """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[{"refId":"a","name":"a",
			 "componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[
			 {"scheme":"IEC-62304","level":"C"},{"scheme":"IEC-62304","level":"A"}]}}]}]}""".formatted(PUMP);
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsCreated());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(GateRule.INTRA_ASSET_CONFLICT, p.getGateRule());
		assertEquals("C | A", p.getLevelRaw());
		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, "x", reviewer),
			"a conflicting declaration cannot be accepted as one level");
	}

	@Test
	void customSchemeAndMissingComponent() throws Exception {
		String json = doc(List.of(new Asset("asset-tier", "comp-tls", TLS, "custom:acme-hazard-tier", "tier-2"),
			new Asset("asset-orphan", null, null, "IEC-62304", "C")));
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsAutoAccepted(), "SELF accepts a custom scheme");
		assertEquals(1, s.getStatementsErrored(), "an asset without a component is reported, not imported");
		assertEquals("CUSTOM:acme-hazard-tier", active().get(0).getSchemeKey());
	}

	@Test
	void userModeStageAndReject() throws Exception {
		ImportSummary staged = upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE, null, ImportMode.STAGE, uploader);
		assertEquals(2, staged.getProposalsCreated());
		assertTrue(pending().stream().allMatch(p -> p.getNotes().contains(Note.USER_MODE_STAGE)));
		ImportSummary rejected = upload(doc(List.of(new Asset("asset-z", "comp-tls", TLS, "EN-50128", "SIL 4"))),
			ArtifactBelongsTo.RELEASE, null, ImportMode.REJECT, uploader);
		assertEquals(1, rejected.getProposalsAutoRejected());
	}

	/**
	 * Note.USER_MODE_STAGE means the import mode overrode an auto-accept, not that the gate itself
	 * staged the row; a normal auto-accept and a gate-driven stage (a downgrade) must each lack it
	 * alone, not only when both conditions fail together.
	 */
	@Test
	void userModeStageNoteOnlyMarksAGateDrivenAutoAcceptOverriddenByMode() throws Exception {
		upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		SafetyContextRecordData pump = active().stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst().orElseThrow();
		assertFalse(pump.getNotes().contains(Note.USER_MODE_STAGE),
			"a normal auto-accept (no mode override) must not carry a note meant for a mode-forced stage");

		upload(twoAssets("class-b"), ArtifactBelongsTo.RELEASE);
		SafetyContextProposalData downgraded = pending().stream().filter(p -> PUMP.equals(p.getComponentPurl())).findFirst()
			.orElseThrow();
		assertEquals(GateRule.DOWNGRADE, downgraded.getGateRule());
		assertFalse(downgraded.getNotes().contains(Note.USER_MODE_STAGE),
			"the gate itself staged this for being a downgrade, not because the import mode overrode an auto-accept");
	}

	@Test
	void boundsRefuseTheWholeImport() throws Exception {
		String deep = "{\"a\":".repeat(70) + "1" + "}".repeat(70);
		ImportSummary s = upload(deep, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getStatementsErrored());
		assertTrue(s.getErrorMessages().get(0).contains("limits"));

		List<String> levels = new ArrayList<>();
		for (int i = 0; i < 9; i++) levels.add("{\"scheme\":\"IEC-62304\",\"level\":\"C\"}");
		String tooMany = """
			{"specFormat":"CycloneDX","specVersion":"2.0","definitions":{"components":[
			 {"refId":"comp-pump","type":"firmware","name":"p","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[{"refId":"a","name":"a",
			 "componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[%s]}}]}]}"""
			.formatted(PUMP, String.join(",", levels));
		ImportSummary refused = upload(tooMany, ArtifactBelongsTo.RELEASE);
		assertEquals(1, refused.getStatementsErrored());
		assertTrue(pending().isEmpty() && active().isEmpty(), "nothing is truncated or stored");
	}

	@Test
	void orgLevelUploadIsRefused() {
		assertThrows(RelizaException.class, () -> handler.verifyPreconditions(null));
	}

	@Test
	void emptyDocumentWarns() throws Exception {
		ImportSummary s = upload(doc(List.of()), ArtifactBelongsTo.RELEASE);
		assertEquals(0, s.getStatementsTotal());
		assertTrue(s.getErrorMessages().get(0).contains("no safety integrity levels"));
	}

	@Test
	void concurrentUploadsLeaveOneActivePerIdentityWithoutDeadlock() throws Exception {
		String forward = twoAssets("class-c");
		// Same identities in the opposite order with other levels: lock order must not depend on it.
		String backward = doc(List.of(new Asset("asset-tls", "comp-tls", TLS, "IEC-61508", "SIL 3"),
			new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "class-c")));
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			List<Callable<ImportSummary>> jobs = List.of(
				() -> upload(forward, ArtifactBelongsTo.RELEASE), () -> upload(forward, ArtifactBelongsTo.RELEASE),
				() -> upload(backward, ArtifactBelongsTo.RELEASE), () -> upload(forward, ArtifactBelongsTo.RELEASE));
			List<Future<ImportSummary>> results = pool.invokeAll(jobs, 120, TimeUnit.SECONDS);
			for (Future<ImportSummary> f : results) {
				ImportSummary s = f.get();
				assertEquals(0, s.getStatementsErrored(), "no import aborted: " + s.getErrorMessages());
			}
		} finally {
			pool.shutdownNow();
		}
		List<SafetyContextRecordData> records = active();
		assertEquals(2, records.size(), "one ACTIVE record per identity");
	}

	@Test
	void unrankableLevelDoesNotSilentlyReplaceARankedOne() throws Exception {
		upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		ImportSummary s = upload(twoAssets("class-c-ish"), ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getProposalsCreated());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(GateRule.UNCOMPARABLE, p.getGateRule());
		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, null, reviewer),
			"an uncomparable replacement needs a comment");
	}

	@Test
	void anErrorEntryCountsOncePerTarget() throws Exception {
		UUID other = UUID.randomUUID();
		when(scopeTargetResolver.targets(eq(org), any(), any(), eq(release)))
			.thenReturn(List.of(new MatchCandidate(AnalysisScope.COMPONENT, component),
				new MatchCandidate(AnalysisScope.COMPONENT, other)));
		String json = doc(List.of(new Asset("asset-orphan", null, null, "IEC-62304", "C")));
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(2, s.getStatementsErrored(), "one error entry, multiplied by its two targets");
		assertEquals(0, s.getProposalsCreated());
	}

	@Test
	void wideScopeWithoutWritePermissionStages() throws Exception {
		when(scopeTargetResolver.targets(eq(org), eq(AnalysisScope.ORG), any(), eq(release)))
			.thenReturn(List.of(new MatchCandidate(AnalysisScope.ORG, org)));
		ArtifactDto dto = ArtifactDto.builder().importScope(AnalysisScope.ORG).build();
		ImportSummary s = handler.dispatch(UUID.randomUUID(), dto, rd, origin(ArtifactBelongsTo.RELEASE),
			twoAssets("class-c").getBytes(StandardCharsets.UTF_8), ImportAuthority.NONE, uploader);
		assertEquals(2, s.getProposalsCreated());
		assertTrue(pending().stream().allMatch(p -> p.getGateRule() == GateRule.NO_FINDING_ANALYSIS_WRITE),
			"SAFE-1 REQ-102: no new row carries WIDE_SCOPE");
		assertEquals(List.of(new ImportSummary.ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 2)),
			s.getDemotions());
		assertTrue(active().isEmpty());
	}

	@Test
	void sameLineageReuploadSupersedesItsPendingProposal() throws Exception {
		upload(twoAssets("class-b"), null);
		ImportSummary s = upload(twoAssets("class-c"), null);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(1, s.getStatementsUnchanged());
		List<SafetyContextProposalData> pump = pending().stream().filter(p -> PUMP.equals(p.getComponentPurl())).toList();
		assertEquals(1, pump.size(), "the newer proposal replaces the older one of the same lineage");
		assertEquals("class-c", pump.get(0).getLevelRaw());
		assertEquals(1, service.listProposals(org, ProposalStatus.SUPERSEDED, 100, 0).size());
	}

	@Test
	void anotherUploaderStagesAlongsideAndBothAreFlagged() throws Exception {
		upload(twoAssets("class-b"), null);
		WhoUpdated other = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
		upload(twoAssets("class-c"), null, null, null, other);
		List<SafetyContextProposalData> pump = pending().stream().filter(p -> PUMP.equals(p.getComponentPurl())).toList();
		assertEquals(2, pump.size(), "one uploader cannot clear another's pending proposal");
		assertTrue(pump.stream().allMatch(SafetyContextProposalData::isConflictFlag));
	}

	@Test
	void decisionsNeedAPendingProposal() throws Exception {
		upload(twoAssets("class-c"), null);
		SafetyContextProposalData p = pending().get(0);
		service.reject(p.getUuid(), "no", reviewer);
		assertThrows(RelizaException.class, () -> service.reject(p.getUuid(), "again", reviewer));
		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, "late", reviewer));
	}

	@Test
	void oversizedAssetRefusesTheImport() throws Exception {
		String big = "x".repeat(SafetyContextImportService.MAX_ASSET_JSON_CHARS);
		String json = doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "C")))
			.replace("\"name\":\"asset-pump\"", "\"name\":\"" + big + "\"");
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(1, s.getStatementsErrored());
		assertTrue(active().isEmpty());
	}

	/**
	 * SAFE-3 i2 (REQ-300, O14): while the release's reconcile is queued every level waits, also one whose
	 * purl the previous inventory has; once settled, the recheck decides each against the new inventory.
	 * The rig's stand-in credential records no credential (REQ-308 kind NONE), so the matched level stays
	 * staged for authority (REQ-307); the accept with a real credential is i2 in
	 * {@code SafetyContextRecheckIntegrationTest}. The release is synthetic, so the recheck is called with
	 * its org.
	 */
	@Test
	void aPendingReconcileStagesEveryLevel() throws Exception {
		Map<UUID, String> purls = new LinkedHashMap<>();
		purls.put(pumpComponent, PUMP);
		when(sbomComponentService.resolveReleaseComponentPurls(release))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, purls, Map.of(), true, 0));
		String json = doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "IEC-62304", "C"),
			new Asset("asset-new", "comp-new", "pkg:npm/not-yet@1.0.0", "IEC-62304", "B")));
		ImportSummary s = upload(json, ArtifactBelongsTo.RELEASE);
		assertEquals(0, s.getProposalsAutoAccepted(), "a purl of the previous inventory does not match while pending");
		assertEquals(2, s.getProposalsCreated());
		assertEquals(2, s.getStatementsAwaitingReconcile());
		assertEquals(0, s.getStatementsUnmatched());
		assertEquals(2, pending().size());
		assertTrue(pending().stream().allMatch(p -> p.getMatchStatus() == MatchStatus.SBOM_PENDING
			&& p.getGateRule() == GateRule.SBOM_PENDING), "both wait");
		assertTrue(active().isEmpty(), "nothing ACTIVE while pending");

		UUID notYetComponent = UUID.randomUUID();
		when(sbomComponentService.resolveReleaseComponentPurls(release))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, Map.of(notYetComponent, "pkg:npm/not-yet@1.0.0"),
				Map.of(), false, 0));
		recheck.recheckRelease(org, release);

		SafetyContextProposalData pump = pending().stream().filter(p -> PUMP.equals(p.getComponentPurl())).findFirst()
			.orElseThrow();
		assertEquals(MatchStatus.UNMATCHED, pump.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, pump.getGateRule());
		assertEquals("Component not in the release SBOM", pump.getStatusReason());
		assertTrue(pump.getNotes().contains(Note.RECHECKED_AFTER_RECONCILE));
		SafetyContextProposalData notYet = pending().stream().filter(p -> !PUMP.equals(p.getComponentPurl())).findFirst()
			.orElseThrow();
		assertEquals(MatchStatus.MATCHED, notYet.getMatchStatus());
		assertEquals(notYetComponent, notYet.getSbomComponentUuid());
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, notYet.getGateRule(), "no recorded credential (REQ-307)");
		assertTrue(active().isEmpty());
	}

	@Test
	void aComponentLevelAppliesToEveryReleaseOfTheComponentThatHasThePackage() throws Exception {
		upload(twoAssets("class-c"), ArtifactBelongsTo.RELEASE);
		UUID otherRelease = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		List<SafetyContextRecordData> both = service.recordsApplyingTo(org, otherRelease, branch, component,
			Set.of(PUMP, TLS), false, 100, 0);
		assertEquals(2, both.size(), "uploaded on one release, applies to another release of the component");
		assertEquals(release, both.get(0).getReleaseUuid(), "the record still names the release it came from");
		assertEquals(1, service.recordsApplyingTo(org, otherRelease, branch, component, Set.of(TLS), false, 100, 0).size(),
			"only packages in the release's inventory");
		assertTrue(service.recordsApplyingTo(org, otherRelease, branch, UUID.randomUUID(), Set.of(PUMP, TLS), false, 100, 0)
			.isEmpty(), "another component's release does not get them");
	}

	@Test
	void theMostSpecificScopeWins() throws Exception {
		// SAFE-2 acceptance 1: a narrower lower level is a downgrade of what the release shows.
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData compC = active().get(0);
		ImportSummary s = uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		SafetyContextProposalData p = pending().get(0);
		assertEquals(GateRule.DOWNGRADE, p.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, p.getComparedWith());
		assertEquals(compC.getUuid(), p.getComparedRecordUuid());
		List<SafetyContextTrustPolicy.AppliedLevel> before = service.levelsApplyingTo(org, release, branch, component,
			Set.of(PUMP), false, 100, 0);
		assertEquals(1, before.size());
		assertEquals(AnalysisScope.COMPONENT, before.get(0).record().getScope());
		assertEquals("Class C", before.get(0).record().getLevelNormalized(), "the staged B does not hide the C");

		assertThrows(RelizaException.class, () -> service.accept(p.getUuid(), null, " ", reviewer));
		service.accept(p.getUuid(), null, "release-specific re-assessment", reviewer);
		List<SafetyContextTrustPolicy.AppliedLevel> after = service.levelsApplyingTo(org, release, branch, component,
			Set.of(PUMP), false, 100, 0);
		assertEquals(1, after.size(), "one level per package and scheme on a release, not one per scope");
		assertEquals(AnalysisScope.RELEASE, after.get(0).record().getScope());
		assertEquals("Class B", after.get(0).record().getLevelNormalized(), "the accepted release level overrides the component's");
		assertEquals(AnalysisScope.COMPONENT, after.get(0).overrides().getScope());
		assertEquals("Class C", after.get(0).overrides().getLevelNormalized());
		SafetyContextRecordData onAnother = service.recordsApplyingTo(org, UUID.randomUUID(), branch, component,
			Set.of(PUMP), false, 100, 0).get(0);
		assertEquals(AnalysisScope.COMPONENT, onAnother.getScope());
		assertEquals("Class C", onAnother.getLevelNormalized());
	}

	/** A page must never hold more rows than the cap, nor more than asked for when that is smaller. */
	@Test
	void listProposalsNeverExceedsThePageCapEvenWhenFarMoreRowsExist() throws Exception {
		for (int i = 0; i < 12; i++) {
			SafetyContextProposalData d = writerCandidate("DOC_CAP", "assertion-cap-" + i, "C", 2);
			d.setAssetRefId("asset-cap-" + i);
			d.setStatus(ProposalStatus.PENDING);
			service.saveProposal(d, uploader);
		}
		List<SafetyContextProposalData> page = service.listProposals(org, ProposalStatus.PENDING, 5, 0);
		assertEquals(5, page.size(), "a page must hold exactly the rows asked for, not every row up to the cap");
	}

	@Test
	void inventoryPurlsMatchTheFormTheImportStores() {
		String sbomForm = "pkg:maven/org.example/lib@1.0+build.5";
		Set<String> purls = SafetyContextService.inventoryPurls(List.of(sbomForm));
		assertTrue(purls.contains(sbomForm));
		assertTrue(purls.contains(Utils.canonicalizePurl(sbomForm)),
			"the record stores Utils.canonicalizePurl's form, so the release read must look for it too");
	}
}
