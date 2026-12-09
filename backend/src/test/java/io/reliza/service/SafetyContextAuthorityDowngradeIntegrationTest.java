/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.dto.ImportSummary;

/**
 * SAFE-2 ARCHITECTURE round 3 section 3.9, combined asserts c1 to c3: SAFE-5's import authority
 * (Finding Analysis write at the target) and SAFE-2's downgrade gate together. Each holds both
 * rules: write permission never bypasses the downgrade gate, and a credential without it stages
 * with SAFE-5's demotion reason while the row still records the downgrade.
 */
class SafetyContextAuthorityDowngradeIntegrationTest extends SafetyContextImportTestBase {

	private SafetyContextRecordData activeComponentC() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		List<SafetyContextRecordData> records = active();
		assertEquals(1, records.size(), "precondition: one ACTIVE COMPONENT-scope Class C");
		assertEquals(AnalysisScope.COMPONENT, records.get(0).getScope());
		return records.get(0);
	}

	private SafetyContextProposalData onlyPending() {
		List<SafetyContextProposalData> p = pending();
		assertEquals(1, p.size(), "exactly one staged level");
		return p.get(0);
	}

	private static List<ImportSummary.ImportDemotionCount> noFaw(int count) {
		return List.of(new ImportSummary.ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, count));
	}

	@Test
	void c1WritePermissionDoesNotBypassTheGateAtReleaseScope() throws Exception {
		SafetyContextRecordData c = activeComponentC();
		ImportSummary s = uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE,
			HOLDS_FAW, uploader);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		assertEquals(List.of(), s.getDemotions() == null ? List.of() : s.getDemotions(),
			"the credential holds write: no authority demotion");
		SafetyContextProposalData p = onlyPending();
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(IssuerClass.SELF, p.getIssuerClassEffective());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(GateRule.DOWNGRADE, p.getGateRule());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		List<SafetyContextRecordData> after = active();
		assertEquals(1, after.size(), "no ACTIVE change");
		assertEquals(c.getUuid(), after.get(0).getUuid());
		assertEquals("Class C", after.get(0).getLevelNormalized());
	}

	@Test
	void c2NoWritePermissionStagesWithTheDemotionReasonAndRecordsTheDowngrade() throws Exception {
		SafetyContextRecordData c = activeComponentC();
		ImportSummary s = uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE,
			ImportAuthority.NONE, uploader);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		assertEquals(noFaw(1), s.getDemotions(), "SAFE-5's demotion reason in the summary");
		SafetyContextProposalData p = onlyPending();
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, p.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange(), "the row still records the downgrade");
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		assertEquals(c.getUuid(), active().get(0).getUuid(), "no ACTIVE change");
	}

	@Test
	void c3NoWritePermissionNextVersionLowerComparesWithTheLatestForThePackage() throws Exception {
		SafetyContextRecordData c = activeComponentC();
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		ImportSummary s = uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE,
			ImportAuthority.NONE, uploader);
		assertEquals(1, s.getProposalsCreated());
		assertEquals(0, s.getProposalsAutoAccepted());
		assertEquals(noFaw(1), s.getDemotions(), "SAFE-5's demotion reason in the summary");
		SafetyContextProposalData p = onlyPending();
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(PUMP_NEXT, p.getComponentPurl());
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, p.getGateRule());
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		assertEquals(List.of(), service.recordsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 100, 0).stream().filter(r -> PUMP_NEXT.equals(r.getComponentPurl())).toList(),
			"nothing took effect for the next version");
	}
}
