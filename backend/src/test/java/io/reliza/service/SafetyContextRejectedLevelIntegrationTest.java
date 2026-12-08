/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.WhoUpdated;

/**
 * SAFE-68 architecture section 4: which later uploads a reviewer's rejection holds (i1-i4, i8-i16,
 * i18-i22, i27, i28). Unless a test says otherwise the setup is a reviewer's rejection of the SELF D1
 * level class-c at the pump identity (Component scope); the clearing rows are in
 * {@link SafetyContextRejectedLevelClearingIntegrationTest}.
 */
class SafetyContextRejectedLevelIntegrationTest extends SafetyContextRejectedLevelTestBase {

	/** i1: the identical D1 again from the same uploader is unchanged, as before. */
	@Test
	void i1_identicalReuploadIsUnchanged() throws Exception {
		rejectionAtComponent();
		Upload again = self(d1(), ImportMode.STAGE);
		assertEquals(1, again.summary().getStatementsUnchanged());
		assertEquals(0, again.summary().getProposalsCreated());
	}

	/** i2: an assumption-only change that would be accepted automatically is held, as a new level. */
	@Test
	void i2_assumptionOnlyChangeIsHeld() throws Exception {
		rejectionAtComponent();
		SafetyContextProposalData row = assertHeld(wouldAutoAccept(d2()));
		assertEquals(LevelChange.NEW, row.getLevelChange());
	}

	/** i3: D1 with the pump asset entry's keys reordered is held. */
	@Test
	void i3_reorderedKeysAreHeld() throws Exception {
		rejectionAtComponent();
		String reordered = d1().replace("{\"refId\":\"asset-pump\",\"name\":\"asset-pump\",\"componentRef\":\"comp-pump\",",
			"{\"componentRef\":\"comp-pump\",\"name\":\"asset-pump\",\"refId\":\"asset-pump\",");
		assertNotEquals(d1(), reordered, "the keys moved");
		assertHeld(wouldAutoAccept(reordered));
	}

	/** i4: the Vendor path: D2 with a lowering VENDOR override, level above the scheme's lowest, is held. */
	@Test
	void i4_vendorAutomaticAcceptanceIsHeld() throws Exception {
		rejectionAtComponent();
		Upload u = uploadIn(rd, AnalysisScope.COMPONENT, d2(), ArtifactBelongsTo.RELEASE, IssuerClass.VENDOR,
			ImportMode.AUTO_ACCEPT, uploader);
		SafetyContextProposalData row = assertHeld(u);
		assertEquals(IssuerClass.VENDOR, row.getIssuerClassEffective());
	}

	/** i8: the identical D1 from another uploader is held, not unchanged. */
	@Test
	void i8_identicalLevelFromAnotherUploaderIsHeld() throws Exception {
		rejectionAtComponent();
		WhoUpdated other = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
		Upload u = uploadIn(rd, AnalysisScope.COMPONENT, d1(), ArtifactBelongsTo.RELEASE, null, ImportMode.AUTO_ACCEPT,
			other);
		assertEquals(0, u.summary().getStatementsUnchanged());
		assertHeld(u);
	}

	/** i9: a rejection by Undo this upload does not count: D2 is accepted automatically. */
	@Test
	void i9_undoneUploadDoesNotHold() throws Exception {
		Upload staged = self(d1(), ImportMode.STAGE);
		UUID row = pumpRowOf(staged).getUuid();
		service.rejectAll(org, List.of(row), "undo", RejectKind.UPLOAD_UNDONE, UUID.randomUUID(), reviewer);
		assertEquals(ProposalStatus.REJECTED, service.getProposal(row).orElseThrow().getStatus());
		assertAutoAccepted(wouldAutoAccept(d2()));
	}

	/** i10 (Stage all): D2 under mode STAGE stages with the gate's rule and USER_MODE_STAGE, as before. */
	@Test
	void i10_stageAllIsUnchanged() throws Exception {
		rejectionAtComponent();
		Upload u = self(d2(), ImportMode.STAGE);
		assertEquals(1, u.summary().getProposalsCreated());
		SafetyContextProposalData row = pumpRowOf(u);
		assertEquals(ProposalStatus.PENDING, row.getStatus());
		assertEquals(GateRule.SELF_AUTO, row.getGateRule());
		assertTrue(row.getNotes().contains(Note.USER_MODE_STAGE));
	}

	/** i10 (Reject all): D2 under mode REJECT is rejected automatically and nothing is stored, as before. */
	@Test
	void i10_rejectAllIsUnchanged() throws Exception {
		rejectionAtComponent();
		Upload u = self(d2(), ImportMode.REJECT);
		assertEquals(1, u.summary().getProposalsAutoRejected());
		assertEquals(0, u.summary().getProposalsCreated());
		assertTrue(rowsOf(u).isEmpty(), "nothing stored");
	}

	/** i11: another ranked level (class-b) is decided by the gate, not held. */
	@Test
	void i11_anotherRankedLevelIsNotHeld() throws Exception {
		rejectionAtComponent();
		Upload u = wouldAutoAccept(d2("class-b"));
		assertNotEquals(GateRule.PREVIOUSLY_REJECTED, pumpRowOf(u).getGateRule());
	}

	/** i12: a Release-scope rejection on r1 holds D1 at Release scope on r2 (same component, same purl). */
	@Test
	void i12_releaseRejectionHoldsOnAnotherRelease() throws Exception {
		rejectionAt(rd, AnalysisScope.RELEASE, d1());
		ReleaseData r2 = release(branch, PUMP, TLS);
		SafetyContextProposalData row = assertHeld(wouldAutoAcceptAt(r2, AnalysisScope.RELEASE, d1()));
		assertEquals(r2.getUuid(), row.getScopeUuid());
	}

	/** i13: a rejection of the text class-c holds the text Class C. */
	@Test
	void i13_anotherSpellingOfTheLevelIsHeld() throws Exception {
		rejectionAtComponent();
		assertHeld(wouldAutoAccept(d2("Class C")));
	}

	/** i14: another org's rejection of the same purl, scheme and asset holds nothing here. */
	@Test
	void i14_anotherOrgsRejectionDoesNotHold() throws Exception {
		UUID orgA = org;
		org = UUID.randomUUID();
		ReleaseData inB = release(branch, PUMP, TLS);
		rejectionAt(inB, AnalysisScope.COMPONENT, d1());
		org = orgA;
		assertAutoAccepted(wouldAutoAccept(d1()));
	}

	/** i15: the same uploader re-sends D1 unchanged at Release scope on the same release: held, not unchanged. */
	@Test
	void i15_anotherScopeTargetIsHeld() throws Exception {
		rejectionAtComponent();
		Upload u = wouldAutoAcceptAt(rd, AnalysisScope.RELEASE, d1());
		assertEquals(0, u.summary().getStatementsUnchanged());
		assertEquals(AnalysisScope.RELEASE, assertHeld(u).getScope());
	}

	/** i16: as i15 at Branch scope and at Organization scope. */
	@Test
	void i16_branchAndOrgScopeAreHeld() throws Exception {
		rejectionAtComponent();
		assertEquals(AnalysisScope.BRANCH, assertHeld(wouldAutoAcceptAt(rd, AnalysisScope.BRANCH, d1())).getScope());
		assertEquals(AnalysisScope.ORG, assertHeld(wouldAutoAcceptAt(rd, AnalysisScope.ORG, d1())).getScope());
	}

	/** i18: D1 with the pump asset's refId renamed (and its reference) is held. */
	@Test
	void i18_renamedAssetIsHeld() throws Exception {
		rejectionAtComponent();
		String renamed = d1().replace("asset-pump", "pump-2");
		SafetyContextProposalData row = assertHeld(wouldAutoAccept(renamed));
		assertEquals("pump-2", row.getAssetRefId());
	}

	/** i19: D1 with the blueprint's refId renamed is held. */
	@Test
	void i19_renamedBlueprintIsHeld() throws Exception {
		rejectionAtComponent();
		String renamed = d1().replace("\"refId\":\"bp-1\"", "\"refId\":\"bp-2\"");
		SafetyContextProposalData row = assertHeld(wouldAutoAccept(renamed));
		assertEquals("bp-2", row.getBlueprintRefId());
	}

	/** i20: a rejection under custom scheme Hazard Class holds the same level under hazard-class. */
	@Test
	void i20_customSchemeSpellingIsHeld() throws Exception {
		rejectionAt(rd, AnalysisScope.COMPONENT, customDoc("Hazard Class", "tier-2"));
		assertHeld(wouldAutoAccept(customDoc("hazard-class", "tier-2")));
	}

	/** i21: positive control: the same level for the pump's next version (another purl) is accepted. */
	@Test
	void i21_anotherPurlIsNotHeld() throws Exception {
		rejectionAtComponent();
		ReleaseData next = release(branch, PUMP, PUMP_NEXT);
		Upload u = wouldAutoAcceptAt(next, AnalysisScope.COMPONENT, d1().replace(PUMP, PUMP_NEXT));
		assertEquals(1, u.summary().getProposalsAutoAccepted());
		assertEquals(0, u.summary().getProposalsCreated());
	}

	/** i22: an unrankable text (a no-break space) is held after the class-c rejection. */
	@Test
	void i22_unrankableTextIsHeld() throws Exception {
		rejectionAtComponent();
		assertHeld(wouldAutoAccept(d2("Class\u00A0C")));
	}

	/** i27: a REJECTED row from before rejectKind holds only with an actor. */
	@Test
	void i27_kindlessRejectionWithActorHolds() throws Exception {
		kindlessRejection(true);
		assertHeld(wouldAutoAccept(d2()));
	}

	/** i27: the same row without an actor (the recheck's import-mode rejection shape) does not hold. */
	@Test
	void i27_kindlessRejectionWithoutActorDoesNotHold() throws Exception {
		kindlessRejection(false);
		assertAutoAccepted(wouldAutoAccept(d2()));
	}

	/** i28: a rejection of tier-2 under a custom scheme holds tier-3 of that scheme (unranked). */
	@Test
	void i28_anotherCustomLevelIsHeld() throws Exception {
		rejectionAt(rd, AnalysisScope.COMPONENT, customDoc("Hazard Class", "tier-2"));
		assertHeld(wouldAutoAccept(customDoc("Hazard Class", "tier-3")));
	}

	/** A pump document of one custom-scheme level, with a fresh assumption so no upload is unchanged. */
	private static String customDoc(String schemeName, String level) {
		return doc(List.of(new Asset("asset-pump", "comp-pump", PUMP, "custom:" + schemeName, level)),
			List.of(assumption("Custom scheme " + schemeName + " " + level)));
	}

	/** A D1 proposal at the pump identity saved REJECTED without rejectKind, with or without actedBy. */
	private void kindlessRejection(boolean withActor) throws Exception {
		Upload staged = self(d1(), ImportMode.STAGE);
		SafetyContextProposalData p = pumpRowOf(staged);
		p.setStatus(ProposalStatus.REJECTED);
		p.setRejectKind(null);
		p.setActedBy(withActor ? reviewer.getLastUpdatedBy() : null);
		p.setActedAt(Instant.now());
		service.saveProposal(p, reviewer);
		SafetyContextProposalData stored = service.getProposal(p.getUuid()).orElseThrow();
		assertEquals(ProposalStatus.REJECTED, stored.getStatus());
		assertEquals(null, stored.getRejectKind());
		assertEquals(withActor, stored.getActedBy() != null);
	}
}
