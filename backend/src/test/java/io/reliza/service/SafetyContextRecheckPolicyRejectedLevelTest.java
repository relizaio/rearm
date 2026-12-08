/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.service.SafetyContextRecheckPolicy.Action;
import io.reliza.service.SafetyContextRecheckPolicy.InventoryCoverage;
import io.reliza.service.SafetyContextRecheckPolicy.Match;
import io.reliza.service.SafetyContextRecheckPolicy.MatchResult;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckInput;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckOutcome;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;

/**
 * SAFE-68 architecture section 4, r1-r5: the recheck applies the rejected-level hold after its import
 * mode step, only to an automatic acceptance.
 */
class SafetyContextRecheckPolicyRejectedLevelTest {

	private static final ImportVerdictResolver RESOLVER = new ImportVerdictResolver();
	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID COMP = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final MatchResult MATCHED = new MatchResult(Match.MATCHED, COMP);
	private static final ImportAuthorityCheck YES = ImportAuthorityCheck.YES;

	/** A stored SBOM_PENDING SELF row of a ranked level under {@code mode}. */
	private static SafetyContextProposalData selfRow(ImportMode mode) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(ORG);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(COMP);
		d.setComponentPurl("pkg:npm/pump@1.0.0");
		d.setSchemeKey("IEC-62304");
		d.setIssuerClassEffective(IssuerClass.SELF);
		d.setLevelNote(LevelNote.OK);
		d.setLevelRank(2);
		d.setLevelRaw("class-c");
		d.setImportMode(mode);
		d.setGateRule(GateRule.SBOM_PENDING);
		d.setMatchStatus(MatchStatus.SBOM_PENDING);
		d.setSourceAssertionHash("assert-1");
		d.setSourceDocumentHash("doc-1");
		d.setLineageKey("lineage-1");
		return d;
	}

	private static RecheckOutcome decide(ImportMode mode, ImportAuthorityCheck atImport, boolean held) {
		return SafetyContextRecheckPolicy.decide(new RecheckInput(selfRow(mode), MATCHED, atImport, YES,
			Optional.empty(), new Baseline(LevelChange.NEW, null, null), false, InventoryCoverage.ANALYSED, held),
			RESOLVER);
	}

	@Test
	void r1_aHeldAutomaticAcceptanceStagesAsPreviouslyRejected() {
		RecheckOutcome o = decide(ImportMode.AUTO_ACCEPT, YES, true);
		assertEquals(Action.STAGE, o.action());
		assertEquals(GateRule.PREVIOUSLY_REJECTED, o.gateRule());
		assertFalse(o.addNotes().contains(Note.USER_MODE_STAGE));
	}

	@Test
	void r2_anUnheldRowIsAcceptedAsBefore() {
		RecheckOutcome o = decide(ImportMode.AUTO_ACCEPT, YES, false);
		assertEquals(Action.ACCEPT, o.action());
		assertEquals(GateRule.SELF_AUTO, o.gateRule());
	}

	@Test
	void r3_stageModeKeepsItsRuleAndNote() {
		RecheckOutcome o = decide(ImportMode.STAGE, YES, true);
		assertEquals(Action.STAGE, o.action());
		assertEquals(GateRule.SELF_AUTO, o.gateRule());
		assertTrue(o.addNotes().contains(Note.USER_MODE_STAGE));
	}

	@Test
	void r4_rejectModeKeepsItsOutcome() {
		RecheckOutcome o = decide(ImportMode.REJECT, YES, true);
		assertEquals(Action.REJECT, o.action());
		assertEquals(GateRule.SELF_AUTO, o.gateRule());
	}

	@Test
	void r5_aForcedStageKeepsItsRule() {
		RecheckOutcome o = decide(ImportMode.AUTO_ACCEPT, ImportAuthorityCheck.NO, true);
		assertEquals(Action.STAGE, o.action());
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, o.gateRule());
	}
}
