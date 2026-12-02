/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;

/**
 * SAFE-1 design 4.2 item 18a (REQ-115): {@code VexStatementProposalService.accept} records the
 * accepting credential and how it accepted, beside {@code actedBy}; the two kept overloads record
 * MANUAL with the {@code wu} user and IMPORT with no credential; a row stored without the keys reads
 * them as null; a later attestation save carries them unchanged.
 */
class VexStatementProposalAcceptCredentialTest extends ImportAuthorityTestBase {

	private VexStatementProposalData stored(UUID proposal) {
		return VexStatementProposalData.dataFromRecord(proposalRepository.findById(proposal).orElseThrow());
	}

	@Test
	void theFullAcceptStoresTheThreeKeysAndActedBy() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
		VexStatementProposalData p = pending(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE);

		proposalService.accept(p.getUuid(), "looked at it", VexProposalAcceptedVia.MANUAL,
				new ImportCredential(ImportPrincipal.USER, u.getUuid()), manual(u));

		VexStatementProposalData d = stored(p.getUuid());
		assertEquals(ProposalStatus.ACCEPTED, d.getStatus());
		assertEquals("looked at it", d.getStatusReason());
		assertEquals(u.getUuid(), d.getActedBy());
		assertNotNull(d.getActedAt());
		assertNotNull(d.getTargetVulnAnalysis(), "the analysis was written");
		assertEquals(VexProposalAcceptedVia.MANUAL, d.getAcceptedVia());
		assertEquals(ImportPrincipal.USER, d.getAcceptedByKind());
		assertEquals(u.getUuid(), d.getAcceptedByCredential());
		// as stored in record_data, under the names the report reads
		assertEquals("MANUAL", storedKey(p.getUuid(), "acceptedVia"));
		assertEquals("USER", storedKey(p.getUuid(), "acceptedByKind"));
		assertEquals(u.getUuid().toString(), storedKey(p.getUuid(), "acceptedByCredential"));
		assertEquals(u.getUuid().toString(), storedKey(p.getUuid(), "actedBy"));
	}

	@Test
	void theKeptCommentOverloadStoresManualWithTheWhoUpdatedUser() throws Exception {
		World w = world();
		UserData u = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE, FAW);
		VexStatementProposalData p = pending(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE);

		proposalService.accept(p.getUuid(), "by hand", manual(u));

		VexStatementProposalData d = stored(p.getUuid());
		assertEquals(ProposalStatus.ACCEPTED, d.getStatus());
		assertEquals(VexProposalAcceptedVia.MANUAL, d.getAcceptedVia());
		assertEquals(ImportPrincipal.USER, d.getAcceptedByKind());
		assertEquals(u.getUuid(), d.getAcceptedByCredential());
		assertEquals(u.getUuid(), d.getActedBy());
	}

	@Test
	void theKeptImportOverloadStoresImportWithNoCredential() throws Exception {
		World w = world();
		ApiKey key = freeform(w.org(), null);
		VexStatementProposalData p = pending(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE);

		proposalService.accept(p.getUuid(), api(key.getUuid()));

		VexStatementProposalData d = stored(p.getUuid());
		assertEquals(ProposalStatus.ACCEPTED, d.getStatus());
		assertEquals(VexProposalAcceptedVia.IMPORT, d.getAcceptedVia());
		assertEquals(ImportPrincipal.NONE, d.getAcceptedByKind());
		assertNull(d.getAcceptedByCredential());
		assertEquals(key.getUuid(), d.getActedBy(), "actedBy keeps its attribution");
		assertNull(storedKey(p.getUuid(), "acceptedByCredential"));
	}

	@Test
	void aRowStoredWithoutTheKeysReadsThemAsNull() throws Exception {
		World w = world();
		UserData u = orgAdmin(w.org());
		UUID old = seedOld(proposalData(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE), ProposalStatus.ACCEPTED, manual(u));
		for (String key : REQ_115_KEYS) {
			assertFalse(storedHasKey(old, key), key + " is absent from the stored record");
		}

		VexStatementProposalData d = stored(old);
		assertEquals(ProposalStatus.ACCEPTED, d.getStatus());
		assertEquals(u.getUuid(), d.getActedBy());
		assertNull(d.getAcceptedVia());
		assertNull(d.getAcceptedByKind());
		assertNull(d.getAcceptedByCredential());
	}

	@Test
	void aLaterAttestationSaveLeavesTheKeysUnchanged() throws Exception {
		World w = world();
		ApiKey key = freeform(w.org(), null);
		UserData attester = orgAdmin(w.org());
		// NOT_AFFECTED with an environmental justification: the accept defers the analysis to an attestation
		VexStatementProposalData p = pending(w.org().getUuid(), AnalysisScope.COMPONENT, w.a().getUuid(),
				AnalysisState.NOT_AFFECTED, AnalysisJustification.PROTECTED_AT_RUNTIME);

		proposalService.accept(p.getUuid(), null, VexProposalAcceptedVia.IMPORT,
				new ImportCredential(ImportPrincipal.FREEFORM_KEY, key.getUuid()), api(key.getUuid()));
		VexStatementProposalData accepted = stored(p.getUuid());
		assertNotNull(accepted.getMitigationAttestation(), "conditional: attestation created");
		assertNull(accepted.getTargetVulnAnalysis(), "conditional: analysis deferred");

		proposalService.applyAttestedVulnAnalysis(p.getUuid(), manual(attester));

		VexStatementProposalData d = stored(p.getUuid());
		assertNotNull(d.getTargetVulnAnalysis(), "the attestation wrote the analysis");
		assertEquals(ProgrammaticType.MANUAL.name(), storedKey(p.getUuid(), "createdType"), "re-stamped by the attester");
		assertEquals(attester.getUuid().toString(), storedKey(p.getUuid(), "lastUpdatedBy"));
		assertEquals(VexProposalAcceptedVia.IMPORT, d.getAcceptedVia());
		assertEquals(ImportPrincipal.FREEFORM_KEY, d.getAcceptedByKind());
		assertEquals(key.getUuid(), d.getAcceptedByCredential());
		assertEquals(key.getUuid(), d.getActedBy());
	}
}
