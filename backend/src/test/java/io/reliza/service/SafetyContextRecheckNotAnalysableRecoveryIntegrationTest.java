/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRowRef;
import io.reliza.repositories.SafetyContextProposalRepository.SbomPendingUnitRow;

/**
 * SAFE-36 architecture 4.3, s10-s14 (F-6): a level staged UNMATCHED with INVENTORY_NOT_ANALYSABLE is decided
 * again by the rematch unit, exactly as an SBOM_PENDING level, once its purl matches or the release's SBOM is
 * fully analysed; while still undecidable nothing is read for it or written. The unit selection runs against
 * the real queries. Each test owns a fresh organization.
 */
class SafetyContextRecheckNotAnalysableRecoveryIntegrationTest extends SafetyContextRecheckTestBase {

	private static boolean has(SafetyContextProposalData p, Note n) {
		return p.getNotes() != null && p.getNotes().contains(n);
	}

	private static void assertNotedUndecided(SafetyContextProposalData p) {
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.UNMATCHED, p.getMatchStatus());
		assertEquals(GateRule.UNMATCHED, p.getGateRule());
		assertTrue(has(p, Note.INVENTORY_NOT_ANALYSABLE));
		assertFalse(has(p, Note.NOT_IN_RELEASE_INVENTORY));
	}

	/** A SELF level uploaded on a release whose only BOM could not be analysed. */
	private SafetyContextProposalData notedSelfLevel(World w) throws Exception {
		settleNotAnalysable(w, 1);
		upload(w, fawUser(w), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertNotedUndecided(row);
		return row;
	}

	private void assertNoNoteOnTheAccept(SafetyContextProposalData row, SafetyContextRecordData r) {
		assertFalse(has(reread(row), Note.INVENTORY_NOT_ANALYSABLE), "the proposal lost the note");
		assertFalse(r.getNotes().contains(Note.INVENTORY_NOT_ANALYSABLE), "the record never carries it");
	}

	/** s10 (e6): k1 recovered by an analysable SBOM; the SELF level is auto-accepted as an SBOM_PENDING level was. */
	@Test
	void s10_aSelfLevelIsAutoAcceptedOnceTheSbomIsReadable() throws Exception {
		World w = world(newOrg());
		SafetyContextProposalData row = notedSelfLevel(w);
		int r0 = revision(row);
		int a0 = proposalAudits(row.getUuid());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextRecordData r = assertAcceptedByRecheck(row, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		assertNoNoteOnTheAccept(row, r);
		SafetyContextProposalData after = reread(row);
		assertEquals(LevelChange.NEW, after.getLevelChange());
		assertEquals(r0 + 1, revision(row), "one save of the proposal");
		assertEquals(a0 + 1, proposalAudits(row.getUuid()), "one new audit row");
		assertEquals(AUTO_USER, r.getLastUpdatedBy());
		assertEquals(AUTO_USER, after.getLastUpdatedBy());
	}

	/** s11 (e6): a third-party level is staged with the gate's rule, no longer as not in the SBOM. */
	@Test
	void s11_aThirdPartyLevelIsStagedWithTheGatesRule() throws Exception {
		World w = world(newOrg());
		settleNotAnalysable(w, 1);
		upload(w, fawUser(w), doc(tlsAt("SIL 2")), AnalysisScope.COMPONENT, null, null, UUID.randomUUID());
		SafetyContextProposalData row = rowOf(w, TLS);
		assertNotedUndecided(row);
		int r0 = revision(row);

		settle(w, TLS);
		recheck.afterReconcile(w.release());

		SafetyContextProposalData p = reread(row);
		assertEquals(ProposalStatus.PENDING, p.getStatus());
		assertEquals(MatchStatus.MATCHED, p.getMatchStatus());
		assertEquals(componentOf(w, TLS), p.getSbomComponentUuid());
		assertEquals(GateRule.THIRD_PARTY_STAGE, p.getGateRule());
		assertNull(p.getStatusReason());
		assertTrue(has(p, Note.RECHECKED_AFTER_RECONCILE));
		assertFalse(has(p, Note.INVENTORY_NOT_ANALYSABLE));
		assertTrue(activeAt(p).isEmpty());
		assertEquals(r0 + 1, revision(row));
	}

	/** s12 (e3): an analysable SBOM listing the purl added beside the document decides the level too. */
	@Test
	void s12_anAnalysableSbomBesideTheDocumentDecidesTheLevel() throws Exception {
		World w = world(newOrg());
		SafetyContextProposalData row = notedSelfLevel(w);

		settleNotAnalysable(w, 1, PUMP);
		recheck.afterReconcile(w.release());

		SafetyContextRecordData r = assertAcceptedByRecheck(row, AcceptedVia.AUTO_SELF, componentOf(w, PUMP));
		assertNoNoteOnTheAccept(row, r);
	}

	/** s13 (e2, REQ-307, REQ-322): nothing is read while undecidable; on recovery the authority now-check applies. */
	@Test
	void s13_noAuthorityReadWhileUndecidableAndTheNowCheckOnRecovery() throws Exception {
		World w = world(newOrg());
		settleNotAnalysable(w, 1);
		ApiKey key = usableFreeformKey(w, componentFaw(w));
		upload(w, principal("key", w, key), doc(pumpAt("class-c")));
		SafetyContextProposalData row = rowOf(w, PUMP);
		assertNotedUndecided(row);
		grant(key, componentGrant(w, PermissionFunction.RESOURCE));
		Map<UUID, List<Integer>> before = writeState(List.of(row));

		recheck.afterReconcile(w.release());
		assertEquals(before, writeState(List.of(row)), "the unit drops the row before any read");
		assertTrue(activeAt(row).isEmpty());

		settle(w, PUMP);
		recheck.afterReconcile(w.release());
		assertStagedForAuthorityByRecheck(row, "grant revoked while the SBOM was unreadable");
		assertFalse(has(reread(row), Note.INVENTORY_NOT_ANALYSABLE));
	}

	private Set<UUID> unitRefs(UUID org, UUID release, SafetyContextProposalData p) {
		return proposalRepository.findSbomPendingRefsOfUnit(org.toString(), release.toString(),
			p.getSourceArtifact() == null ? "" : p.getSourceArtifact().toString(),
			p.getSourceDocumentHash() == null ? "" : p.getSourceDocumentHash())
			.stream().map(SafetyContextRowRef::getUuid).collect(Collectors.toSet());
	}

	private List<SbomPendingUnitRow> units(UUID org, UUID release) {
		return proposalRepository.findSbomPendingUnits(org.toString(), release.toString());
	}

	/** s14 (REQ-3620): the unit queries select noted undecided rows of their release only, never NIRI rows. */
	@Test
	void s14_theUnitQueriesSelectNotedRowsOfTheirReleaseOnly() throws Exception {
		UUID org = newOrg();
		World a = world(org);
		SafetyContextProposalData ra = notedSelfLevel(a);
		World b = pendingWorld(org);
		upload(b, fawUser(b), doc(pumpAt("class-c")));
		SafetyContextProposalData rb = rowOf(b, PUMP);
		World c = world(org);
		settle(c, PUMP);
		upload(c, fawUser(c), doc(pumpAt("class-c")), AnalysisScope.COMPONENT, null, null, UUID.randomUUID());
		settleNotAnalysable(c, 1);
		recheck.afterReconcile(c.release());
		SafetyContextProposalData rc = rowOf(c, PUMP);
		assertTrue(has(rc, Note.NOT_IN_RELEASE_INVENTORY) && has(rc, Note.INVENTORY_NOT_ANALYSABLE));
		World e = world(org);
		settle(e);
		upload(e, fawUser(e), doc(pumpAt("class-c")));
		SafetyContextProposalData re = rowOf(e, PUMP);
		World f = world(newOrg());
		SafetyContextProposalData rf = notedSelfLevel(f);

		assertEquals(1, units(org, a.release()).size());
		assertEquals(Set.of(ra.getUuid()), unitRefs(org, a.release(), ra));
		assertEquals(1, units(org, b.release()).size());
		assertEquals(Set.of(rb.getUuid()), unitRefs(org, b.release(), rb));
		assertEquals(0, units(org, c.release()).size());
		assertEquals(Set.of(), unitRefs(org, c.release(), rc));
		assertEquals(0, units(org, e.release()).size());
		assertEquals(0, units(org, f.release()).size());
		assertEquals(Set.of(rf.getUuid()), unitRefs(f.org(), f.release(), rf));

		Map<UUID, List<Integer>> others = writeState(List.of(rb, rc, re, rf));
		settle(a, PUMP);
		recheck.afterReconcile(a.release());
		SafetyContextProposalData after = reread(ra);
		assertFalse(has(after, Note.INVENTORY_NOT_ANALYSABLE));
		assertEquals(ProposalStatus.ACCEPTED, after.getStatus());
		assertEquals(others, writeState(List.of(rb, rc, re, rf)));
	}
}
