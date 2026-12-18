/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-1 design architecture-2 section 4.2 items 8 and 9 (REQ-101, REQ-102, REQ-109, REQ-115): a
 * release-bound (SELF) CycloneDX VEX with one NOT_AFFECTED and one EXPLOITABLE statement, both rated,
 * uploaded through addArtifactManual and addArtifactProgrammatic. Without Finding Analysis write at the
 * import's target nothing takes effect and both statements stage with NO_FINDING_ANALYSIS_WRITE; with it
 * they auto-accept as before, and the accepted proposal records the credential that accepted it.
 */
class VexImportAuthorityStagingIntegrationTest extends VexImportAuthorityTestBase {

	private static final List<AnalysisScope> WIDE = List.of(AnalysisScope.COMPONENT, AnalysisScope.BRANCH,
			AnalysisScope.ORG);

	@FunctionalInterface
	private interface Upload {
		UUID run(String doc, AnalysisScope scope) throws Exception;
	}

	/** Uploads at {@code scope}: no analysis row written, both statements staged for the permission. */
	private void assertStages(World w, String who, AnalysisScope scope, Upload upload) throws Exception {
		String na = cve();
		String ex = cve();
		Map<UUID, String> before = analysisState(w);
		UUID art = upload.run(vex(w.purl(), notAffected(na), exploitable(ex)), scope);
		String what = who + " at " + scope;
		assertEquals(before, analysisState(w), what + ": no analysis row inserted or updated");
		assertStagedForPermission(proposal(art, na), what + " NOT_AFFECTED");
		assertStagedForPermission(proposal(art, ex), what + " EXPLOITABLE");
		ImportSummary s = summary(art);
		assertEquals(2, s.getProposalsCreated(), what);
		assertEquals(0, s.getProposalsAutoAccepted(), what);
		assertEquals(Map.of(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 2), demotions(s), what);
	}

	/** Uploads at {@code scope}: both statements accepted at upload, as {@code kind}/{@code credential}. */
	private void assertAutoAccepts(World w, String who, AnalysisScope scope, UUID scopeUuid, Upload upload,
			ImportPrincipal kind, UUID credential) throws Exception {
		String na = cve();
		String ex = cve();
		UUID art = upload.run(vex(w.purl(), notAffected(na), exploitable(ex)), scope);
		String what = who + " at " + scope;
		for (String c : List.of(na, ex)) {
			VexStatementProposalData p = proposal(art, c);
			assertAutoAccepted(p, what + " " + c);
			assertEquals(VexProposalAcceptedVia.IMPORT, p.getAcceptedVia(), what);
			assertEquals(kind, p.getAcceptedByKind(), what);
			assertEquals(credential, p.getAcceptedByCredential(), what);
			VulnAnalysisData va = analysisOf(p);
			assertEquals(scope, va.getScope(), what);
			assertEquals(scopeUuid, va.getScopeUuid(), what);
			assertEquals(w.location(), va.getLocation(), what);
		}
		assertEquals(AnalysisState.NOT_AFFECTED, analysisOf(proposal(art, na)).getAnalysisState(), what);
		assertEquals(AnalysisState.EXPLOITABLE, analysisOf(proposal(art, ex)).getAnalysisState(), what);
		ImportSummary s = summary(art);
		assertEquals(2, s.getProposalsAutoAccepted(), what);
		assertTrue(s.getDemotions().isEmpty(), what + " demotions " + s.getDemotions());
		assertEquals(ImportOverrideOutcome.NONE, s.getOverrideOutcome(), what);
	}

	private static UUID targetOf(World w, AnalysisScope scope) {
		return switch (scope) {
			case RELEASE -> w.release();
			case COMPONENT -> w.a().getUuid();
			case BRANCH -> w.branch().getUuid();
			case ORG -> w.orgUuid();
			case RESOURCE_GROUP -> null;
		};
	}

	// ---- item 8: no Finding Analysis write at the target ---------------------------------------

	@Test
	void manualUploadersWithoutFawAtTheTargetStageAtComponentBranchAndOrg() throws Exception {
		World w = world();
		UserData releaseGrantee = releaseFawUser(w);
		UserData componentWriter = componentWriter(w);
		for (AnalysisScope scope : WIDE) {
			assertStages(w, "RELEASE-scope FAW grantee", scope, (doc, s) -> manualUpload(releaseGrantee, w, doc, s, null));
			assertStages(w, "component writer", scope, (doc, s) -> manualUpload(componentWriter, w, doc, s, null));
		}
	}

	@Test
	void programmaticKeysWithoutFawAtTheTargetStageAtComponentBranchAndOrg() throws Exception {
		World w = world();
		ApiKey componentKey = componentKey(w);
		UserData orgAdmin = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.ADMIN);
		ApiKey userKey = userKey(w, orgAdmin, grant(PermissionScope.COMPONENT, w.a().getUuid(), PermissionFunction.RESOURCE));
		ApiKey freeform = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(), PermissionFunction.RESOURCE));
		for (AnalysisScope scope : WIDE) {
			assertStages(w, "COMPONENT key", scope, (doc, s) -> progUpload(componentKey, w, doc, s, null));
			assertStages(w, "USER key, FAW-less ceiling, org-admin owner", scope,
					(doc, s) -> progUpload(userKey, w, doc, s, null));
			assertStages(w, "FREEFORM key, component READ_WRITE", scope, (doc, s) -> progUpload(freeform, w, doc, s, null));
		}
	}

	/** Through the manual path's dispatch (see {@link #dispatchAsUser}): the RELEASE-scope write recomputes r1. */
	@Test
	void theReleaseGranteeAutoAcceptsAtReleaseScopeAndIsRecordedAsTheAcceptor() throws Exception {
		World w = world();
		UserData releaseGrantee = releaseFawUser(w);
		int rowsBefore = analysisState(w).size();
		assertAutoAccepts(w, "RELEASE-scope FAW grantee", AnalysisScope.RELEASE, w.release(),
				(doc, s) -> dispatchAsUser(releaseGrantee, w, doc, s), ImportPrincipal.USER, releaseGrantee.getUuid());
		assertEquals(rowsBefore + 2, analysisState(w).size(), "one analysis per statement");
	}

	@Test
	void aComponentFawHolderStagesAtBranchScope() throws Exception {
		World w = world();
		UserData componentFaw = componentFawUser(w);
		ApiKey componentFawKey = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		assertStages(w, "COMPONENT-FAW user", AnalysisScope.BRANCH, (doc, s) -> manualUpload(componentFaw, w, doc, s, null));
		assertStages(w, "COMPONENT-FAW FREEFORM key", AnalysisScope.BRANCH,
				(doc, s) -> progUpload(componentFawKey, w, doc, s, null));
	}

	/**
	 * FDAW-232 T-4 (R-2): a key whose grant is component A only stages at ORG scope, whether the grant is a
	 * FREEFORM key's or the component-scoped ceiling of a USER key (owner holding FAW on A only, or an org admin).
	 */
	@Test
	void aComponentFawKeyStagesAtOrgScope() throws Exception {
		World w = world();
		ApiKey freeform = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		UserData componentOwner = componentFawUser(w);
		ApiKey ownerKey = userKey(w, componentOwner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		UserData orgAdmin = user(w, PermissionScope.ORGANIZATION, w.orgUuid(), PermissionType.ADMIN);
		ApiKey adminKey = userKey(w, orgAdmin, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		assertStages(w, "COMPONENT-FAW FREEFORM key", AnalysisScope.ORG, (doc, s) -> progUpload(freeform, w, doc, s, null));
		assertStages(w, "USER key, component-FAW ceiling, component-FAW owner", AnalysisScope.ORG,
				(doc, s) -> progUpload(ownerKey, w, doc, s, null));
		assertStages(w, "USER key, component-FAW ceiling, org-admin owner", AnalysisScope.ORG,
				(doc, s) -> progUpload(adminKey, w, doc, s, null));
	}

	// ---- item 9: Finding Analysis write at the target -----------------------------------------

	@Test
	void anOrgFawUserAutoAcceptsAtComponentBranchAndOrg() throws Exception {
		World w = world();
		UserData orgFaw = orgFawUser(w);
		for (AnalysisScope scope : WIDE) {
			assertAutoAccepts(w, "org-FAW user", scope, targetOf(w, scope),
					(doc, s) -> manualUpload(orgFaw, w, doc, s, null), ImportPrincipal.USER, orgFaw.getUuid());
		}
	}

	@Test
	void aComponentFawFreeformKeyAutoAcceptsAtComponentAndIsRecordedAsTheAcceptor() throws Exception {
		World w = world();
		ApiKey key = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		assertAutoAccepts(w, "COMPONENT-FAW FREEFORM key", AnalysisScope.COMPONENT, w.a().getUuid(),
				(doc, s) -> progUpload(key, w, doc, s, null), ImportPrincipal.FREEFORM_KEY, key.getUuid());
	}

	@Test
	void aUserKeyWhoseCeilingAndOwnerHoldFawIsRecordedWhileActedByIsTheOwner() throws Exception {
		World w = world();
		UserData owner = componentFawUser(w);
		ApiKey key = userKey(w, owner, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		String na = cve();
		UUID art = progUpload(key, w, vex(w.purl(), notAffected(na)), AnalysisScope.COMPONENT, null);
		VexStatementProposalData p = proposal(art, na);
		assertAutoAccepted(p, "USER key with FAW on A");
		assertEquals(VexProposalAcceptedVia.IMPORT, p.getAcceptedVia());
		assertEquals(ImportPrincipal.USER_KEY, p.getAcceptedByKind());
		assertEquals(key.getUuid(), p.getAcceptedByCredential(), "the key, not its owner");
		assertEquals(owner.getUuid(), p.getActedBy(), "actedBy stays the attribution: the owner");
		assertTrue(summary(art).getDemotions().isEmpty());
	}

	@Test
	void aPendingProposalAcceptedByHandRecordsManualAndTheAcceptor() throws Exception {
		World w = world();
		UserData writer = componentWriter(w);
		UserData acceptor = componentFawUser(w);
		String na = cve();
		UUID art = manualUpload(writer, w, vex(w.purl(), notAffected(na)), AnalysisScope.COMPONENT, null);
		VexStatementProposalData staged = proposal(art, na);
		assertStagedForPermission(staged, "component writer's upload");

		acceptByHand(acceptor, staged.getUuid(), "triaged by hand");

		VexStatementProposalData p = proposalService.getProposal(staged.getUuid()).orElseThrow();
		assertEquals(ProposalStatus.ACCEPTED, p.getStatus());
		assertEquals(VexProposalAcceptedVia.MANUAL, p.getAcceptedVia());
		assertEquals(ImportPrincipal.USER, p.getAcceptedByKind());
		assertEquals(acceptor.getUuid(), p.getAcceptedByCredential());
		assertEquals(acceptor.getUuid(), p.getActedBy());
		assertNotNull(p.getTargetVulnAnalysis());
	}

	@Test
	void anAttestedSaveOfAConditionalProposalKeepsTheAcceptingCredential() throws Exception {
		World w = world();
		ApiKey key = freeformKey(w, grant(PermissionScope.COMPONENT, w.a().getUuid(),
				PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_WRITE));
		String na = cve();
		UUID art = progUpload(key, w, vex(w.purl(), new Stmt(na, "not_affected", "protected_at_runtime", "high")),
				AnalysisScope.COMPONENT, null);
		VexStatementProposalData accepted = proposal(art, na);
		assertEquals(ProposalStatus.ACCEPTED, accepted.getStatus());
		assertNotNull(accepted.getMitigationAttestation(), "a conditional claim defers its analysis");
		assertNull(accepted.getTargetVulnAnalysis());
		assertEquals(1, summary(art).getAttestationsDeferred());

		UserData attester = orgFawUser(w);
		proposalService.applyAttestedVulnAnalysis(accepted.getUuid(), WhoUpdated.getWhoUpdated(attester));

		VexStatementProposalData after = proposalService.getProposal(accepted.getUuid()).orElseThrow();
		assertNotNull(after.getTargetVulnAnalysis(), "the deferred analysis is written");
		assertEquals(VexProposalAcceptedVia.IMPORT, after.getAcceptedVia());
		assertEquals(ImportPrincipal.FREEFORM_KEY, after.getAcceptedByKind());
		assertEquals(key.getUuid(), after.getAcceptedByCredential());
		assertNotEquals(attester.getUuid(), after.getAcceptedByCredential());
	}
}
