/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-3 4.2 i4, i5 and 4.4 k4, k5 (REQ-309): the recheck runs SAFE-2's downgrade gate at recheck
 * time against the scope chain and the package's latest level, exactly as an import of the same
 * level on the settled inventory would.
 */
class SafetyContextRecheckGateIntegrationTest extends SafetyContextRecheckTestBase {

	/**
	 * i4, k4: an ACTIVE COMPONENT-scope Class C; a SELF Class B at RELEASE scope uploaded while pending
	 * stages DOWNGRADE against what the release shows, and the release keeps showing C.
	 */
	@Test
	void i4_k4_lowerReleaseLevelOverComponentLevelStagesDowngrade() throws Exception {
		World w = world(newOrg());
		settle(w, PUMP);
		Principal p = fawUser(w);
		ImportSummary accepted = upload(w, p, doc(pumpAt("class-c")));
		assertEquals(1, accepted.getProposalsAutoAccepted(), "settled: the COMPONENT level takes effect");
		SafetyContextRecordData compC = activeComponentPump(w);

		pending(w, PUMP);
		upload(w, p, doc(pumpAt("class-b")), AnalysisScope.RELEASE, ArtifactBelongsTo.RELEASE, null, UUID.randomUUID());
		SafetyContextProposalData row = proposals(w, AnalysisScope.RELEASE).get(0);
		assertWaiting(row);

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData after = reread(row);
		assertEquals(ProposalStatus.PENDING, after.getStatus());
		assertEquals(GateRule.DOWNGRADE, after.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, after.getLevelChange());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, after.getComparedWith());
		assertEquals(compC.getUuid(), after.getComparedRecordUuid());
		List<SafetyContextTrustPolicy.AppliedLevel> shown = safetyContextService.levelsForRelease(w.org(), w.release(),
			false, 100, 0).stream().filter(l -> PUMP.equals(l.record().getComponentPurl())).toList();
		assertEquals(1, shown.size());
		assertEquals("Class C", shown.get(0).record().getLevelNormalized(), "the release still shows C");
		assertEquals(AnalysisScope.COMPONENT, shown.get(0).record().getScope());
	}

	/**
	 * i5, k5 (t13, cross-release): R waits with a SELF Class B for the pump's next version; meanwhile a
	 * SELF Class C for the current version is accepted on R2 of the same component (settled). The
	 * recheck of R compares with R2's record as the package's latest level and stages DOWNGRADE.
	 */
	@Test
	void i5_k5_levelAcceptedMeanwhileOnAnotherReleaseIsTheBaseline() throws Exception {
		World r = pendingWorld(newOrg(), PUMP);
		World r2 = anotherRelease(r);
		settle(r2, PUMP);
		Principal p = fawUser(r);
		upload(r, p, pumpNext("class-b"));
		SafetyContextProposalData row = rowOf(r, PUMP_NEXT);
		assertWaiting(row);

		ImportSummary meanwhile = upload(r2, p, doc(pumpAt("class-c")));
		assertEquals(1, meanwhile.getProposalsAutoAccepted());
		SafetyContextRecordData r2Record = record(rowOf(r2, PUMP).getAcceptedRecordUuid());

		settle(r, PUMP_NEXT);
		recheck.afterReconcile(r.release());

		SafetyContextProposalData after = reread(row);
		assertEquals(ProposalStatus.PENDING, after.getStatus());
		assertEquals(GateRule.DOWNGRADE, after.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, after.getLevelChange());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, after.getComparedWith());
		assertEquals(r2Record.getUuid(), after.getComparedRecordUuid(), "R2's record");
	}

	private static String pumpNext(String level) {
		return doc(new Level("asset-pump", PUMP_NEXT, IEC_62304, level));
	}

	private SafetyContextRecordData activeComponentPump(World w) {
		return active(w).stream().filter(x -> x.getScope() == AnalysisScope.COMPONENT && PUMP.equals(x.getComponentPurl()))
			.findFirst().orElseThrow();
	}
}
