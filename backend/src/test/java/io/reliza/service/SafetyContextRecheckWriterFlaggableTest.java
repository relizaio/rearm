/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;

/**
 * SAFE-36 u7 (REQ-3619) and u8 (REQ-3620): the in-memory twins of the proposal flag page and of the
 * rematch unit queries, on proposals built in memory. No Spring.
 */
class SafetyContextRecheckWriterFlaggableTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID RELEASE = UUID.randomUUID();

	private static SafetyContextProposalData row(ProposalStatus status, MatchStatus match, Note... notes) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setOrg(ORG);
		d.setReleaseUuid(RELEASE);
		d.setStatus(status);
		d.setMatchStatus(match);
		d.setNotes(new ArrayList<>(List.of(notes)));
		return d;
	}

	private static SafetyContextProposalData withNullNotes(ProposalStatus status, MatchStatus match) {
		SafetyContextProposalData d = row(status, match);
		d.setNotes(null);
		return d;
	}

	private static boolean flaggable(SafetyContextProposalData d) {
		return SafetyContextRecheckWriter.isFlaggable(d, ORG, RELEASE);
	}

	private static boolean rematchable(SafetyContextProposalData d) {
		return SafetyContextRecheckWriter.isRematchable(d, ORG, RELEASE);
	}

	@Test
	void u7TheFlagPageReadsPendingMatchedOrUnmatchedRowsAndNotedRows() {
		assertTrue(flaggable(row(ProposalStatus.PENDING, MatchStatus.MATCHED)));
		assertTrue(flaggable(withNullNotes(ProposalStatus.PENDING, MatchStatus.UNMATCHED)));
		assertTrue(flaggable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED)));
		assertTrue(flaggable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.RECHECKED_AFTER_RECONCILE)));
		assertTrue(flaggable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.INVENTORY_NOT_ANALYSABLE)));
		assertTrue(flaggable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.NOT_IN_RELEASE_INVENTORY)));
	}

	@Test
	void u7TheFlagPageLeavesOtherRowsOut() {
		assertFalse(flaggable(row(ProposalStatus.PENDING, MatchStatus.SBOM_PENDING)));
		assertFalse(flaggable(row(ProposalStatus.PENDING, MatchStatus.AMBIGUOUS)));
		for (ProposalStatus s : new ProposalStatus[] { ProposalStatus.ACCEPTED, ProposalStatus.REJECTED, ProposalStatus.SUPERSEDED }) {
			assertFalse(flaggable(row(s, MatchStatus.UNMATCHED, Note.INVENTORY_NOT_ANALYSABLE)), s.name());
		}
		SafetyContextProposalData pending = row(ProposalStatus.PENDING, MatchStatus.UNMATCHED);
		assertFalse(SafetyContextRecheckWriter.isFlaggable(pending, UUID.randomUUID(), RELEASE), "another org");
		assertFalse(SafetyContextRecheckWriter.isFlaggable(pending, ORG, UUID.randomUUID()), "another release");
	}

	@Test
	void u8TheRematchUnitReadsSbomPendingRowsAndUndecidedNotedRows() {
		assertTrue(rematchable(withNullNotes(ProposalStatus.PENDING, MatchStatus.SBOM_PENDING)));
		assertTrue(rematchable(row(ProposalStatus.PENDING, MatchStatus.SBOM_PENDING)));
		assertTrue(rematchable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.INVENTORY_NOT_ANALYSABLE)));
		assertTrue(rematchable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.RECHECKED_AFTER_RECONCILE,
				Note.INVENTORY_NOT_ANALYSABLE)));
	}

	@Test
	void u8TheRematchUnitLeavesOtherRowsOut() {
		assertFalse(rematchable(withNullNotes(ProposalStatus.PENDING, MatchStatus.UNMATCHED)));
		assertFalse(rematchable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.RECHECKED_AFTER_RECONCILE)));
		assertFalse(rematchable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.NOT_IN_RELEASE_INVENTORY)));
		assertFalse(rematchable(row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.NOT_IN_RELEASE_INVENTORY,
				Note.INVENTORY_NOT_ANALYSABLE)));
		assertFalse(rematchable(row(ProposalStatus.PENDING, MatchStatus.MATCHED, Note.INVENTORY_NOT_ANALYSABLE)));
		assertFalse(rematchable(row(ProposalStatus.PENDING, MatchStatus.AMBIGUOUS, Note.INVENTORY_NOT_ANALYSABLE)));
		for (ProposalStatus s : new ProposalStatus[] { ProposalStatus.ACCEPTED, ProposalStatus.REJECTED, ProposalStatus.SUPERSEDED }) {
			assertFalse(rematchable(row(s, MatchStatus.UNMATCHED, Note.INVENTORY_NOT_ANALYSABLE)), s.name());
			assertFalse(rematchable(row(s, MatchStatus.SBOM_PENDING)), s.name() + " SBOM_PENDING");
		}
		SafetyContextProposalData noted = row(ProposalStatus.PENDING, MatchStatus.UNMATCHED, Note.INVENTORY_NOT_ANALYSABLE);
		assertFalse(SafetyContextRecheckWriter.isRematchable(noted, UUID.randomUUID(), RELEASE), "another org");
		assertFalse(SafetyContextRecheckWriter.isRematchable(noted, ORG, UUID.randomUUID()), "another release");
	}
}
