/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.UserPermission.PermissionFunction;

/**
 * SAFE-3 4.2 i24 (F-12, d14, REQ-304, REQ-307): one SAFETY_CONTEXT artifact carrying the rows of
 * several uploads. An in-place replacement is modelled as {@code addArtifactManual} performs it after
 * {@code uploadArtifact} kept the uuid: a second dispatch for the same artifact uuid with the second
 * uploader's authority. Each case on a fresh organization; every uploader is a real principal holding
 * FAW at the component unless the case removes it.
 */
class SafetyContextRecheckUploadsIntegrationTest extends SafetyContextRecheckTestBase {

	/**
	 * i24 (a): A uploaded by key K1 (SELF pump), then in place by key K2 (SELF tls, another identity),
	 * distinct lineages; K2 loses FAW. Each row is judged on its own recorded credential.
	 */
	@Test
	void i24a_eachRowIsJudgedOnItsOwnCredential() throws Exception {
		World w = pendingWorld(newOrg(), PUMP, TLS);
		ApiKey k1 = usableFreeformKey(w, componentFaw(w));
		ApiKey k2 = usableFreeformKey(w, componentFaw(w));
		UUID artifact = UUID.randomUUID();
		upload(w, principal("K1", w, k1), doc(pumpAt("class-c")), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE,
			null, artifact);
		upload(w, principal("K2", w, k2), doc(tlsAt("SIL 2")), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE,
			null, artifact);
		SafetyContextProposalData byK1 = rowOf(w, PUMP);
		SafetyContextProposalData byK2 = rowOf(w, TLS);
		assertEquals(k1.getUuid(), byK1.getUploadCredential());
		assertEquals(k2.getUuid(), byK2.getUploadCredential());
		assertNotEquals(byK1.getLineageKey(), byK2.getLineageKey(), "distinct lineages");
		assertEquals(artifact, byK2.getSourceArtifact());

		grant(k2, componentGrant(w, PermissionFunction.RESOURCE));
		settle(w, PUMP, TLS);
		recheck.afterReconcile(w.release());

		assertAcceptedByRecheck(byK1, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		assertStagedForAuthorityByRecheck(byK2, "K2 lost FAW");
	}

	/**
	 * i24 (b): one unit of two credentials. A uploaded by K2 with document D, then in place by K1 with
	 * the identical document (same hash, another lineage); K2 loses FAW. K2's rows (earlier) stage, K1's
	 * accept with CROSS_DOC_CONFLICT against K2's pending rows (O19). One answer per unit fails one side.
	 */
	@Test
	void i24b_oneUnitOfTwoCredentialsIsJudgedPerRow() throws Exception {
		World w = pendingWorld(newOrg(), PUMP, TLS);
		ApiKey k1 = usableFreeformKey(w, componentFaw(w));
		ApiKey k2 = usableFreeformKey(w, componentFaw(w));
		UUID artifact = UUID.randomUUID();
		String d = doc(UUID.randomUUID().toString(), List.of(pumpAt("class-c"), tlsAt("SIL 2")));
		upload(w, principal("K2", w, k2), d, AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, artifact);
		upload(w, principal("K1", w, k1), d, AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, artifact);
		List<SafetyContextProposalData> byK2 = rows(w).stream().filter(p -> k2.getUuid().equals(p.getUploadCredential())).toList();
		List<SafetyContextProposalData> byK1 = rows(w).stream().filter(p -> k1.getUuid().equals(p.getUploadCredential())).toList();
		assertEquals(2, byK2.size());
		assertEquals(2, byK1.size());
		assertEquals(byK2.get(0).getSourceDocumentHash(), byK1.get(0).getSourceDocumentHash(), "identical document");
		List<SafetyContextRecheckService.RecheckUnit> units = recheck.units(w.org(), w.release());
		assertEquals(List.of(new SafetyContextRecheckService.RecheckUnit(artifact, byK1.get(0).getSourceDocumentHash())),
			units, "one unit for A");

		grant(k2, componentGrant(w, PermissionFunction.RESOURCE));
		settle(w, PUMP, TLS);
		recheck.afterReconcile(w.release());

		for (SafetyContextProposalData p : byK2) assertStagedForAuthorityBesideAnAccept(p, "K2 lost FAW");
		for (SafetyContextProposalData p : byK1) {
			assertAcceptedByRecheck(p, AcceptedVia.AUTO_SELF, componentOf(w, p.getComponentPurl()));
			assertTrue(reread(p).getNotes().contains(Note.CROSS_DOC_CONFLICT), "K1 met K2's pending row (O19)");
			assertTrue(reread(p).isConflictFlag());
		}
	}

	/**
	 * i24 (c): upload order across artifacts. A by U1 (Class B), then artifact B by U2 (Class C), then A
	 * in place by U3 (Class B again, a new document). Units keyed by document version in upload order:
	 * A1 NEW accepted, B UPGRADE accepted (supersedes A1's record), A2 compared with B's record.
	 */
	@Test
	void i24c_unitsFollowTheUploadOrderOfEachDocumentVersion() throws Exception {
		World w = pendingWorld(newOrg(), PUMP);
		Principal u1 = principal("U1", w, orgFawUser(w.org()));
		Principal u2 = principal("U2", w, orgFawUser(w.org()));
		Principal u3 = principal("U3", w, orgFawUser(w.org()));
		UUID a = UUID.randomUUID();
		upload(w, u1, doc(pumpAt("class-b")), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, a);
		upload(w, u2, doc(pumpAt("class-c")), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, UUID.randomUUID());
		upload(w, u3, doc(pumpAt("class-b")), AnalysisScope.COMPONENT, ArtifactBelongsTo.RELEASE, null, a);
		SafetyContextProposalData a1 = rowsBy(w, u1.wu().getLastUpdatedBy()).get(0);
		SafetyContextProposalData b = rowsBy(w, u2.wu().getLastUpdatedBy()).get(0);
		SafetyContextProposalData a2 = rowsBy(w, u3.wu().getLastUpdatedBy()).get(0);
		assertNotEquals(a1.getSourceDocumentHash(), a2.getSourceDocumentHash(), "a new document version");
		List<SafetyContextRecheckService.RecheckUnit> units = recheck.units(w.org(), w.release());
		assertEquals(List.of(new SafetyContextRecheckService.RecheckUnit(a, a1.getSourceDocumentHash()),
			new SafetyContextRecheckService.RecheckUnit(b.getSourceArtifact(), b.getSourceDocumentHash()),
			new SafetyContextRecheckService.RecheckUnit(a, a2.getSourceDocumentHash())), units, "upload order");

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextRecordData ra1 = assertAcceptedByRecheck(a1, AcceptedVia.AUTO_SELF, componentOf(w, PUMP),
			RecordStatus.SUPERSEDED);
		assertEquals(LevelChange.NEW, reread(a1).getLevelChange());
		SafetyContextRecordData rb = assertAcceptedByRecheck(b, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		assertEquals(LevelChange.UPGRADE, reread(b).getLevelChange());
		SafetyContextRecordData oldA1 = record(ra1.getUuid());
		assertEquals(RecordStatus.SUPERSEDED, oldA1.getStatus(), "B superseded A1's record");
		assertEquals(rb.getUuid(), oldA1.getSupersededBy());
		SafetyContextProposalData second = reread(a2);
		assertEquals(ProposalStatus.PENDING, second.getStatus());
		assertEquals(GateRule.DOWNGRADE, second.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, second.getLevelChange());
		assertEquals(rb.getUuid(), second.getComparedRecordUuid(), "A's second version is compared with B's record");
		assertEquals(RecordStatus.ACTIVE, record(rb.getUuid()).getStatus(), "B's level stays shown");
	}
}
