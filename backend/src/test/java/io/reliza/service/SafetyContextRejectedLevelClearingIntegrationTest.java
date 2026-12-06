/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;

/**
 * SAFE-68 architecture section 4: what ends a rejection's hold (i5-i7, i17, i23-i26, i29). Only a
 * reviewer's acceptance of the level, after the rejection, at a target in the rejection's clearing set
 * and on its chain, clears it.
 */
class SafetyContextRejectedLevelClearingIntegrationTest extends SafetyContextRejectedLevelTestBase {

	/** i5: an acceptance made before the rejection does not clear it; the level in force stays. */
	@Test
	void i5_anAcceptanceBeforeTheRejectionDoesNotClear() throws Exception {
		SafetyContextProposalData accepted = manualAcceptanceAt(rd, AnalysisScope.COMPONENT, d0());
		rejectionAtComponent();
		SafetyContextProposalData row = assertHeld(wouldAutoAccept(d2()));
		assertEquals(LevelChange.UNCHANGED, row.getLevelChange());
		SafetyContextRecordData active = service.findActiveAtIdentity(row).orElseThrow();
		assertEquals(accepted.getAcceptedRecordUuid(), active.getUuid(), "the ACTIVE record is unchanged");
	}

	/** i6: a reviewer accepts the held row at the rejection's target; the next upload is accepted automatically. */
	@Test
	void i6_anAcceptanceAtTheRejectionsTargetClears() throws Exception {
		rejectionAtComponent();
		Upload held = wouldAutoAccept(d2());
		assertHeld(held);
		acceptPumpRowOf(held);
		SafetyContextProposalData row = assertAutoAccepted(wouldAutoAccept(d3()));
		assertEquals(GateRule.SELF_AUTO, row.getGateRule());
	}

	/** i7: an automatic acceptance after the rejection (the pre-SAFE-68 gap) does not clear it. */
	@Test
	void i7_anAutomaticAcceptanceDoesNotClear() throws Exception {
		SafetyContextProposalData rejected = rejectionAtComponent();
		SafetyContextRecordData auto = service.upsertActive(rejected, AcceptedVia.AUTO_SELF, rejected.getUploadedBy(),
			null, uploader);
		assertEquals(AcceptedVia.AUTO_SELF, auto.getAcceptedVia());
		assertHeld(wouldAutoAccept(d2()));
	}

	/** i17: a Release-scope acceptance on r2 is narrower than the Component-scope rejection: still held. */
	@Test
	void i17_aNarrowerAcceptanceDoesNotClear() throws Exception {
		rejectionAtComponent();
		ReleaseData r2 = release(branch, PUMP, TLS);
		Upload heldOnR2 = wouldAutoAcceptAt(r2, AnalysisScope.RELEASE, d1());
		assertHeld(heldOnR2);
		acceptPumpRowOf(heldOnR2);
		assertHeld(wouldAutoAccept(d3()));
	}

	/** i23: an acceptance at another component (same purl) does not clear a rejection on this component. */
	@Test
	void i23_anAcceptanceOnAnotherComponentDoesNotClear() throws Exception {
		rejectionAtComponent();
		UUID otherComponent = UUID.randomUUID();
		ReleaseData onY = release(otherComponent, UUID.randomUUID(), PUMP, TLS);
		SafetyContextProposalData accepted = manualAcceptanceAt(onY, AnalysisScope.COMPONENT, d0());
		assertEquals(otherComponent, accepted.getScopeUuid());
		assertHeld(wouldAutoAccept(d2()));
	}

	/** i24: a Release-scope acceptance on the setup release is narrower than the rejection: still held. */
	@Test
	void i24_aReleaseAcceptanceDoesNotClearAComponentRejection() throws Exception {
		rejectionAtComponent();
		manualAcceptanceAt(rd, AnalysisScope.RELEASE, d0());
		assertHeld(wouldAutoAccept(d2()));
	}

	/** i25: an Organization-scope acceptance after the rejection clears it. */
	@Test
	void i25_anOrgAcceptanceClears() throws Exception {
		rejectionAtComponent();
		manualAcceptanceAt(rd, AnalysisScope.ORG, d0());
		assertAutoAccepted(wouldAutoAccept(d2()));
	}

	/** i26: a Component-scope acceptance clears a Release-scope rejection on that component's release. */
	@Test
	void i26_aComponentAcceptanceClearsAReleaseRejection() throws Exception {
		rejectionAt(rd, AnalysisScope.RELEASE, d1());
		manualAcceptanceAt(rd, AnalysisScope.COMPONENT, d0());
		ReleaseData r2 = release(branch, PUMP, TLS);
		assertAutoAccepted(wouldAutoAcceptAt(r2, AnalysisScope.RELEASE, d1()));
	}

	/**
	 * i29: a Branch-scope rejection is not cleared by a Component-scope acceptance (that needs no
	 * organization grant), and is cleared by an Organization-scope one.
	 */
	@Test
	void i29_aBranchRejectionIsClearedAtTheOrgNotAtTheComponent() throws Exception {
		rejectionAt(rd, AnalysisScope.BRANCH, d1());
		Upload held = wouldAutoAccept(d2());
		assertHeld(held);
		acceptPumpRowOf(held);
		assertHeld(wouldAutoAccept(d3()));
		manualAcceptanceAt(rd, AnalysisScope.ORG, d0());
		Upload last = wouldAutoAccept(d4());
		assertAutoAccepted(last);
		List<SafetyContextProposalData> superseded = service.listProposals(org, ProposalStatus.SUPERSEDED, 100, 0);
		assertEquals(1, superseded.stream().filter(p -> p.getGateRule() == GateRule.PREVIOUSLY_REJECTED).count(),
			"the D3 row held before the org acceptance is superseded by the last upload of its lineage");
	}
}
