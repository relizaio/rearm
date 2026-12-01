/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;

/**
 * SAFE-8 undo of a wrong upload and the corrected re-upload (architecture-5 section 4.2, i28 to
 * i32; table 3.5.1 rows w5, w6, w8, w9). The undo is document-mode bulk reject through GraphQL by a
 * caller holding Finding Analysis write at organization scope.
 */
class SafetyContextUndoUploadIntegrationTest extends SafetyContextUndoTestBase {

	/** The keys injectWhoUpdatedData writes (WhoUpdated.injectWhoUpdatedIntoMap). */
	private static final Set<String> WHO_UPDATED_KEYS = Set.of(CommonVariables.LAST_UPDATED_BY_FIELD,
		CommonVariables.CREATED_TYPE_FIELD, CommonVariables.LAST_UPDATED_IP_ADDRESS_FIELD,
		CommonVariables.LAST_UPDATED_ACTOR_FIELD);

	/**
	 * i28 (w5): an undone level is staged again by the corrected upload; a level rejected by a
	 * single reject (REVIEWED) stays a no-op. REQ-820, d17.
	 */
	@Test
	void i28UndoneLevelsStageAgainReviewedStayRejected() throws Exception {
		Lineage l = new Lineage();
		String d2 = doc(List.of(asset("a1", PA, "class-a"), asset("a2", PB, "class-b"), asset("a3", PC, "class-c")));
		Map<String, SafetyContextProposalData> x = l.stage(d2);
		assertEquals(3, x.size());
		Map<String, Object> undo = undo(x.get("a1"));
		assertEquals(expect(3, 0), counts(undo));
		for (SafetyContextProposalData row : x.values()) {
			SafetyContextProposalData s = stored(row.getUuid());
			assertEquals(ProposalStatus.REJECTED, s.getStatus());
			assertEquals(RejectKind.UPLOAD_UNDONE, s.getRejectKind());
		}
		String d3 = doc(List.of(asset("a1", PA, "class-a"), asset("a2", PB, "class-b"), asset("a4", PD, "class-c")));
		Map<String, SafetyContextProposalData> z = l.stage(d3);
		assertEquals(3, l.last.getProposalsCreated());
		assertEquals(0, l.last.getStatementsUnchanged());
		assertEquals(Set.of("a1", "a2", "a4"), z.keySet());
		for (SafetyContextProposalData row : z.values()) assertEquals(ProposalStatus.PENDING, row.getStatus());
		assertFalse(z.get("a1").getUuid().equals(x.get("a1").getUuid()));
		assertFalse(z.get("a2").getUuid().equals(x.get("a2").getUuid()));
		assertEquals(3, l.pending());

		// Control: a2 rejected on its merits by a single reject before the undo.
		Lineage c = new Lineage();
		Map<String, SafetyContextProposalData> cx = c.stage(d2);
		SafetyContextProposalData reviewed = service.reject(cx.get("a2").getUuid(), "not this level", c.wu);
		assertEquals(RejectKind.REVIEWED, reviewed.getRejectKind());
		Map<String, Object> cundo = undo(cx.get("a1"));
		assertEquals(expect(2, 0), counts(cundo));
		Map<UUID, String> out = outcomes(cundo);
		assertEquals(Set.of(cx.get("a1").getUuid(), cx.get("a3").getUuid()), out.keySet());
		assertEquals(RejectKind.REVIEWED, stored(cx.get("a2").getUuid()).getRejectKind());
		Map<String, SafetyContextProposalData> cz = c.stage(d3);
		assertEquals(2, c.last.getProposalsCreated());
		assertEquals(1, c.last.getStatementsUnchanged(), "a REVIEWED rejection stays a no-op");
		assertEquals(Set.of("a1", "a4"), cz.keySet());
	}

	/**
	 * i29 (w6): the undo rejects the wrong upload's rows and restores the row it superseded to its
	 * exact earlier state (only who-updated keys differ); the corrected upload supersedes it again.
	 * The uploads carry a USER credential with Finding Analysis write in import mode STAGE, so y1
	 * holds SAFE-3's recorded credential fields (uploadCredentialKind, uploadCredential,
	 * uploadFawAtTarget YES, SAFE-3 REQ-308) and the key-by-key comparison shows the restore writes
	 * none of them (d23). REQ-821, REQ-820, REQ-807, d18, d22, d23.
	 */
	@Test
	void i29UndoRestoresSupersededRowKeyByKey() throws Exception {
		ImportAuthority credential = userCredentialWithFaw();
		Lineage l = new Lineage(credential);
		Map<String, SafetyContextProposalData> d1 = l.stage(doc(List.of(asset("b1", PA, "class-a"), asset("b2", PB, "class-b"))));
		UUID y1 = d1.get("b1").getUuid();
		UUID y2 = d1.get("b2").getUuid();
		Map<String, Object> y1AfterD1 = recordData(y1);
		assertEquals(ProposalStatus.PENDING, d1.get("b1").getStatus());
		assertEquals(ImportPrincipal.USER.name(), y1AfterD1.get("uploadCredentialKind"));
		assertEquals(credential.credential().uuid().toString(), y1AfterD1.get("uploadCredential"));
		assertEquals(ImportAuthorityCheck.YES.name(), y1AfterD1.get("uploadFawAtTarget"));

		String d2Json = doc(List.of(asset("b1", PA, "class-c"), asset("b2", PB, "class-b"), asset("b3", PC, "class-a")));
		Map<String, SafetyContextProposalData> d2 = l.stage(d2Json);
		assertEquals(Set.of("b1", "b3"), d2.keySet());
		assertEquals(1, l.last.getStatementsUnchanged());
		UUID x1 = d2.get("b1").getUuid();
		UUID x3 = d2.get("b3").getUuid();
		SafetyContextProposalData y1Superseded = stored(y1);
		assertEquals(ProposalStatus.SUPERSEDED, y1Superseded.getStatus());
		assertEquals(x1, y1Superseded.getSupersededByProposal());
		assertEquals(3, l.pending());
		int y1Rev = revision(y1);
		int y2Rev = revision(y2);
		int y1Audits = auditRows(y1);

		Map<String, Object> undo = undo(d2.get("b1"));
		assertEquals(expect(2, 1), counts(undo));
		Map<UUID, String> out = outcomes(undo);
		assertEquals(Map.of(x1, "REJECTED", x3, "REJECTED", y1, "RESTORED"), out);
		UUID batch = UUID.fromString((String) undo.get("batch"));
		assertEquals(batch, stored(x1).getRejectBatch());
		assertEquals(batch, stored(x3).getRejectBatch());

		SafetyContextProposalData y1Restored = stored(y1);
		assertEquals(ProposalStatus.PENDING, y1Restored.getStatus());
		assertNull(y1Restored.getActedAt());
		assertNull(y1Restored.getSupersededByProposal());
		assertEquals(y1Rev + 1, revision(y1));
		assertEquals(y1Audits + 1, auditRows(y1));
		assertEquals(y2Rev, revision(y2), "y2 untouched");

		Map<String, Object> y1AfterUndo = recordData(y1);
		assertEquals(caller.getUuid().toString(), y1AfterUndo.get(CommonVariables.LAST_UPDATED_BY_FIELD));
		assertEquals(withoutWhoUpdated(y1AfterD1), withoutWhoUpdated(y1AfterUndo),
			"the restored row equals its data before the wrong upload, key by key");

		Map<String, Object> audit = newestAudit(y1);
		assertEquals(ProposalStatus.SUPERSEDED.name(), audit.get("status"));
		assertEquals(x1.toString(), audit.get("supersededByProposal"));
		assertEquals(2, l.pending());

		// D3 = D2 again: x1's level staged again as z1 superseding y1, b2 unchanged, b3 staged.
		Map<String, SafetyContextProposalData> d3 = l.stage(d2Json);
		assertEquals(2, l.last.getProposalsCreated());
		assertEquals(1, l.last.getStatementsUnchanged());
		assertEquals(Set.of("b1", "b3"), d3.keySet());
		UUID z1 = d3.get("b1").getUuid();
		SafetyContextProposalData y1Again = stored(y1);
		assertEquals(ProposalStatus.SUPERSEDED, y1Again.getStatus());
		assertEquals(z1, y1Again.getSupersededByProposal());
		assertEquals(ProposalStatus.PENDING, stored(y2).getStatus());
	}

	/** i30: the undo restores at the pending cap and is not refused (restores never grow the set). REQ-821 Cap. */
	@Test
	void i30RestoreAtTheCap() throws Exception {
		Object cap = ReflectionTestUtils.getField(writer, "maxPendingPerRelease");
		ReflectionTestUtils.setField(writer, "maxPendingPerRelease", 3);
		try {
			Lineage l = new Lineage();
			Map<String, SafetyContextProposalData> d1 = l.stage(doc(List.of(asset("c1", PA, "class-a"),
				asset("c2", PB, "class-a"), asset("c3", PC, "class-a"))));
			assertEquals(3, d1.size());
			assertEquals(3, l.pending());
			Map<String, SafetyContextProposalData> d2 = l.stage(doc(List.of(asset("c1", PA, "class-b"),
				asset("c2", PB, "class-b"), asset("c3", PC, "class-b"))));
			assertEquals(3, d2.size());
			assertEquals(3, l.pending());
			for (SafetyContextProposalData y : d1.values()) {
				assertEquals(ProposalStatus.SUPERSEDED, stored(y.getUuid()).getStatus());
			}
			Map<String, Object> undo = undo(d2.get("c1"));
			assertEquals(expect(3, 3), counts(undo));
			assertEquals(3, l.pending());
			for (SafetyContextProposalData y : d1.values()) {
				assertEquals(ProposalStatus.PENDING, stored(y.getUuid()).getStatus());
			}
		} finally {
			ReflectionTestUtils.setField(writer, "maxPendingPerRelease", cap);
		}
	}

	/**
	 * i31 (w9): a chain D1 (y), D2 (x superseding y), D2' (x' superseding x). Undoing D2 first selects
	 * nothing; undoing D2' restores x; undoing D2 then restores y. REQ-821, b4, b22.
	 */
	@Test
	void i31ChainUndoneFromTheTop() throws Exception {
		Lineage l = new Lineage();
		UUID y = l.stage(doc(List.of(asset("d", PA, "class-a")))).get("d").getUuid();
		SafetyContextProposalData x = l.stage(doc(List.of(asset("d", PA, "class-b")))).get("d");
		SafetyContextProposalData xp = l.stage(doc(List.of(asset("d", PA, "class-c")))).get("d");
		assertEquals(x.getUuid(), stored(y).getSupersededByProposal());
		assertEquals(xp.getUuid(), stored(x.getUuid()).getSupersededByProposal());

		assertEquals(zeros(), counts(undo(x)));
		assertEquals(ProposalStatus.SUPERSEDED, stored(y).getStatus());
		assertEquals(ProposalStatus.SUPERSEDED, stored(x.getUuid()).getStatus());

		Map<String, Object> top = undo(xp);
		assertEquals(expect(1, 1), counts(top));
		assertEquals(Map.of(xp.getUuid(), "REJECTED", x.getUuid(), "RESTORED"), outcomes(top));
		assertEquals(ProposalStatus.SUPERSEDED, stored(y).getStatus());

		Map<String, Object> next = undo(x);
		assertEquals(expect(1, 1), counts(next));
		assertEquals(Map.of(x.getUuid(), "REJECTED", y, "RESTORED"), outcomes(next));
		assertEquals(ProposalStatus.PENDING, stored(y).getStatus());
		assertEquals(1, l.pending());
	}

	/**
	 * i32: no restore when (a) the superseding row was accepted (w8), (b) the superseded row has no
	 * pointer (superseded before SAFE-8a), (c) the superseding row is rejected by multi-select
	 * (REVIEWED). b22, b23, d17, d18.
	 */
	@Test
	void i32NotRestored() throws Exception {
		// One asset and purl per case: the level accepted in (a) is a baseline for its purl on the component.
		Lineage a = new Lineage();
		UUID ay = a.stage(doc(List.of(asset("ea", PA, "class-a")))).get("ea").getUuid();
		SafetyContextProposalData ax = a.stage(doc(List.of(asset("ea", PA, "class-b")))).get("ea");
		service.accept(ax.getUuid(), null, "reviewed", a.wu);
		assertEquals(ProposalStatus.ACCEPTED, stored(ax.getUuid()).getStatus());
		assertEquals(zeros(), counts(undo(ax)));
		assertEquals(ProposalStatus.SUPERSEDED, stored(ay).getStatus());

		Lineage b = new Lineage();
		UUID by = b.stage(doc(List.of(asset("eb", PB, "class-a")))).get("eb").getUuid();
		SafetyContextProposalData bx = b.stage(doc(List.of(asset("eb", PB, "class-b")))).get("eb");
		jdbc.update("UPDATE rearm.safety_context_proposals SET record_data = record_data - 'supersededByProposal' "
			+ "WHERE uuid = ?", by);
		assertNull(stored(by).getSupersededByProposal());
		Map<String, Object> bundo = undo(bx);
		assertEquals(expect(1, 0), counts(bundo));
		assertEquals(Map.of(bx.getUuid(), "REJECTED"), outcomes(bundo));
		assertEquals(ProposalStatus.SUPERSEDED, stored(by).getStatus());

		Lineage c = new Lineage();
		UUID cy = c.stage(doc(List.of(asset("ec", PC, "class-a")))).get("ec").getUuid();
		SafetyContextProposalData cx = c.stage(doc(List.of(asset("ec", PC, "class-b")))).get("ec");
		Map<String, Object> multi = result(rejectSelected(caller, world.orgUuid, REASON, cx.getUuid()));
		assertEquals(expect(1, 0), counts(multi));
		SafetyContextProposalData cxStored = stored(cx.getUuid());
		assertEquals(ProposalStatus.REJECTED, cxStored.getStatus());
		assertEquals(RejectKind.REVIEWED, cxStored.getRejectKind());
		assertEquals(ProposalStatus.SUPERSEDED, stored(cy).getStatus());
		assertEquals(cx.getUuid(), stored(cy).getSupersededByProposal());
		assertEquals(0, c.pending());
	}

	private static Map<String, Object> withoutWhoUpdated(Map<String, Object> recordData) {
		Map<String, Object> out = new HashMap<>(recordData);
		out.keySet().removeAll(WHO_UPDATED_KEYS);
		return out;
	}
}
