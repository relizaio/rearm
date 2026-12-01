/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;
import io.reliza.ws.SafetyContextDataFetcher;

/**
 * SAFE-8 bulk reject outcomes by row state and the request's validation (architecture-5 4.2 i18,
 * i19, i20, i22; table 3.5 b2, b3, b7, b9, b15, b19).
 */
class SafetyContextBulkRejectOutcomesIntegrationTest extends SafetyContextBulkRejectTestBase {

	private static final String REJECTED = Outcome.REJECTED.name();
	private static final String ALREADY_DECIDED = Outcome.ALREADY_DECIDED.name();

	@Autowired SafetyContextDataFetcher fetcher;
	@Autowired SafetyContextRecheckService recheck;

	private Integer savedMaxDocumentRows;

	@AfterEach
	void restoreDocumentLimit() {
		if (savedMaxDocumentRows != null) {
			ReflectionTestUtils.setField(fetcherTarget(), "maxDocumentRows", savedMaxDocumentRows);
			savedMaxDocumentRows = null;
		}
	}

	private Object fetcherTarget() {
		return AopTestUtils.getUltimateTargetObject(fetcher);
	}

	/** uuid to reported status of a bulk reject result (null for NOT_FOUND). */
	@SuppressWarnings("unchecked")
	private static Map<UUID, String> statuses(Map<String, Object> result) {
		Map<UUID, String> out = new HashMap<>();
		for (Map<String, Object> row : (List<Map<String, Object>>) result.get("rows")) {
			out.put(UUID.fromString((String) row.get("uuid")), (String) row.get("status"));
		}
		return out;
	}

	/** {@code n} PENDING rows of one staged document on a new release of {@code w}. */
	private List<UUID> stagedRows(World w, int n) throws Exception {
		List<String> p = purls(n);
		ReleaseData r = w.release("1.0.0", p.toArray(new String[0]));
		w.stageUpload(r, docOf(p, "B"), uploader());
		List<UUID> rows = uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING);
		assertEquals(n, rows.size());
		return rows;
	}

	/**
	 * i18 b2: a row accepted by another reviewer after the caller's list was read comes back
	 * ALREADY_DECIDED with status ACCEPTED; its record stays ACTIVE. (REQ-805, d6)
	 */
	@Test
	void i18AcceptedByAnotherReviewerIsAlreadyDecided() throws Exception {
		World w = new World();
		List<UUID> rows = stagedRows(w, 2);
		UUID accepted = rows.get(0);
		UUID pending = rows.get(1);
		UserData caller = w.orgWriter();
		UserData other = w.orgWriter();
		service.accept(accepted, null, "ok", WhoUpdated.getWhoUpdated(other));
		Map<UUID, Snap> before = snap(accepted, pending);
		Map<String, Object> res = result(rejectSelected(caller, w.orgUuid, REASON, accepted, pending));
		assertEquals(Map.of(accepted, ALREADY_DECIDED, pending, REJECTED), outcomes(res));
		assertEquals(ProposalStatus.ACCEPTED.name(), statuses(res).get(accepted));
		assertEquals(List.of(1, 1, 0, 0, 0), counts(res));
		assertRejected(pending, before.get(pending), caller.getUuid(), REASON, batchOf(res), RejectKind.REVIEWED);
		assertUnchanged(accepted, before.get(accepted));
		SafetyContextProposalData d = stored(accepted);
		assertEquals(other.getUuid(), d.getActedBy());
		assertEquals(RecordStatus.ACTIVE, service.getRecord(d.getAcceptedRecordUuid()).orElseThrow().getStatus());
	}

	/**
	 * i19 b3: the same call twice; the second answers ALREADY_DECIDED REJECTED for every row, writes
	 * nothing and has no batch. (REQ-805)
	 */
	@Test
	void i19SecondSubmitIsAlreadyDecided() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0");
		UUID x = w.pending(AnalysisScope.COMPONENT, w.component, r.getUuid()).getUuid();
		UUID y = w.pending(AnalysisScope.COMPONENT, w.component, r.getUuid()).getUuid();
		UserData caller = w.orgWriter();
		Map<UUID, Snap> before = snap(x, y);
		Map<String, Object> first = result(rejectSelected(caller, w.orgUuid, REASON, x, y));
		assertEquals(Map.of(x, REJECTED, y, REJECTED), outcomes(first));
		assertEquals(List.of(2, 0, 0, 0, 0), counts(first));
		UUID batch = batchOf(first);
		assertRejected(x, before.get(x), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		assertRejected(y, before.get(y), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);

		Map<UUID, Snap> afterFirst = snap(x, y);
		Map<String, Object> second = result(rejectSelected(caller, w.orgUuid, REASON, x, y));
		assertEquals(Map.of(x, ALREADY_DECIDED, y, ALREADY_DECIDED), outcomes(second));
		assertEquals(Map.of(x, ProposalStatus.REJECTED.name(), y, ProposalStatus.REJECTED.name()), statuses(second));
		assertEquals(List.of(0, 2, 0, 0, 0), counts(second));
		assertNull(batchOf(second), "batch null");
		for (UUID id : List.of(x, y)) {
			assertEquals(afterFirst.get(id).revision(), revision(id), "no empty revision of " + id);
			assertEquals(afterFirst.get(id).audits(), auditRows(id), "no new audit row for " + id);
			assertEquals(batch, stored(id).getRejectBatch(), "first batch kept on " + id);
		}
	}

	/**
	 * i20 b7, b9: a PENDING row awaiting its SBOM and a row with an intra-asset conflict are REJECTED.
	 * (REQ-805) b8 is {@link #i20NotInReleaseInventoryRowIsRejected}.
	 */
	@Test
	void i20SbomPendingAndConflictRowsAreRejected() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0");
		SafetyContextProposalData sbom = w.pending(AnalysisScope.COMPONENT, w.component, r.getUuid());
		sbom.setMatchStatus(MatchStatus.SBOM_PENDING);
		sbom.setGateRule(GateRule.SBOM_PENDING);
		service.saveProposal(sbom, WU);
		SafetyContextProposalData conflict = w.pending(AnalysisScope.COMPONENT, w.component, r.getUuid());
		conflict.setMatchStatus(MatchStatus.MATCHED);
		conflict.setGateRule(GateRule.INTRA_ASSET_CONFLICT);
		service.saveProposal(conflict, WU);
		UserData caller = w.orgWriter();
		Map<UUID, Snap> before = snap(sbom.getUuid(), conflict.getUuid());
		Map<String, Object> res = result(rejectSelected(caller, w.orgUuid, REASON, sbom.getUuid(), conflict.getUuid()));
		assertEquals(Map.of(sbom.getUuid(), REJECTED, conflict.getUuid(), REJECTED), outcomes(res));
		assertEquals(List.of(2, 0, 0, 0, 0), counts(res));
		UUID batch = batchOf(res);
		for (UUID id : before.keySet()) {
			assertRejected(id, before.get(id), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
		}
	}

	/**
	 * i20 b8: a PENDING row SAFE-3's recheck flagged NOT_IN_RELEASE_INVENTORY is REJECTED. The note
	 * comes from SAFE-3's own path, not a direct setup: a MATCHED row staged on a release whose
	 * settled inventory then drops its purl is unmatched and noted by {@code afterReconcile}
	 * (SAFE-3 REQ-310). (REQ-805)
	 */
	@Test
	void i20NotInReleaseInventoryRowIsRejected() throws Exception {
		World w = new World();
		List<String> p = purls(2);
		ReleaseData r = w.release("1.0.0", p.toArray(new String[0]));
		w.stageUpload(r, docOf(p, "B"), uploader());
		List<UUID> rows = uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING);
		assertEquals(2, rows.size());
		for (UUID id : rows) assertEquals(MatchStatus.MATCHED, stored(id).getMatchStatus());
		String kept = p.get(1);
		when(sbomComponentService.resolveReleaseComponentPurls(r.getUuid())).thenReturn(
			new SbomComponentService.ReleaseComponentPurls(w.orgUuid, Map.of(UUID.randomUUID(), kept), Map.of(), false, 0));
		recheck.afterReconcile(r.getUuid());
		UUID flagged = null;
		for (UUID id : rows) {
			if (!kept.equals(stored(id).getComponentPurl())) flagged = id;
		}
		SafetyContextProposalData f = stored(flagged);
		assertEquals(ProposalStatus.PENDING, f.getStatus());
		assertEquals(MatchStatus.UNMATCHED, f.getMatchStatus());
		assertTrue(f.getNotes().contains(Note.NOT_IN_RELEASE_INVENTORY), "flagged by SAFE-3's recheck");

		UserData caller = w.orgWriter();
		Map<UUID, Snap> before = snap(flagged);
		Map<String, Object> res = result(rejectSelected(caller, w.orgUuid, REASON, flagged));
		assertEquals(Map.of(flagged, REJECTED), outcomes(res));
		assertEquals(List.of(1, 0, 0, 0, 0), counts(res));
		assertRejected(flagged, before.get(flagged), caller.getUuid(), REASON, batchOf(res), RejectKind.REVIEWED);
		assertTrue(stored(flagged).getNotes().contains(Note.NOT_IN_RELEASE_INVENTORY), "the note is kept");
	}

	/**
	 * i22 b15, b19: each REQ-804 validation text refuses the whole call and changes nothing; a
	 * document with no PENDING row answers zeros. (REQ-804)
	 */
	@Test
	void i22ValidationAndEmptyDocument() throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0");
		UUID x = w.pending(AnalysisScope.COMPONENT, w.component, r.getUuid()).getUuid();
		UserData caller = w.orgWriter();
		Map<UUID, Snap> before = snap(x);
		String org = w.orgUuid.toString();
		String artifact = UUID.randomUUID().toString();
		List<String> one = List.of(x.toString());
		List<String> many = new ArrayList<>(one);
		while (many.size() < 501) many.add(UUID.randomUUID().toString());
		String chooseOne = "Choose either proposals or one uploaded document";

		assertEquals(chooseOne, error(as(caller, BULK, Map.of("o", org, "s", Map.of(), "r", REASON))), "neither");
		assertEquals(chooseOne, error(as(caller, BULK, Map.of("o", org, "s", Map.of("proposals", one,
			"sourceArtifact", artifact, "sourceDocumentHash", "h"), "r", REASON))), "both");
		assertEquals(chooseOne, error(as(caller, BULK, Map.of("o", org, "s", Map.of("sourceArtifact", artifact),
			"r", REASON))), "artifact without hash");
		assertEquals("Select at most 500 proposals at a time", error(as(caller, BULK, Map.of("o", org,
			"s", Map.of("proposals", many), "r", REASON))), "501 uuids");
		assertEquals("A reason is needed to reject several levels at once", error(as(caller, BULK, Map.of("o", org,
			"s", Map.of("proposals", one), "r", "   "))), "blank reason");
		assertEquals("The reason is longer than 2000 characters", error(as(caller, BULK, Map.of("o", org,
			"s", Map.of("proposals", one), "r", "r".repeat(2001)))), "reason too long");
		assertAllUnchanged(before);

		Map<String, Object> empty = result(rejectDocument(caller, w.orgUuid, UUID.randomUUID(), "no-such-hash", REASON));
		assertEquals(List.of(0, 0, 0, 0, 0), counts(empty));
		assertTrue(outcomes(empty).isEmpty(), "rows empty");
		assertNull(batchOf(empty), "batch null");
		assertAllUnchanged(before);
	}

	/**
	 * i22 the more-than-limit refusal, with the document read limit lowered to 3: a document of 4
	 * PENDING rows is refused for callers who can list them, and answered with zeros for a caller who
	 * can neither list nor write any. (REQ-804)
	 */
	@Test
	void i22DocumentOverTheReadLimit() throws Exception {
		World w = new World();
		List<String> p = purls(4);
		ReleaseData r = w.release("1.0.0", p.toArray(new String[0]));
		ReleaseData r2 = w.release("1.0.1");
		w.stageUpload(r, docOf(p, "B"), uploader());
		List<UUID> rows = uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING);
		assertEquals(4, rows.size());
		SafetyContextProposalData first = stored(rows.get(0));
		Map<UUID, Snap> before = snap(rows);
		savedMaxDocumentRows = (Integer) ReflectionTestUtils.getField(fetcherTarget(), "maxDocumentRows");
		ReflectionTestUtils.setField(fetcherTarget(), "maxDocumentRows", 3);

		String tooLarge = "This document has more than 10000 pending levels; select them in parts";
		UserData writer = w.orgWriter();
		UserData lister = w.user(PermissionScope.RELEASE, r.getUuid(), READ);
		UserData neither = w.user(PermissionScope.RELEASE, r2.getUuid(), READ_WRITE);
		assertEquals(tooLarge, error(rejectDocument(writer, w.orgUuid, first.getSourceArtifact(),
			first.getSourceDocumentHash(), REASON)), "writer");
		assertEquals(tooLarge, error(rejectDocument(lister, w.orgUuid, first.getSourceArtifact(),
			first.getSourceDocumentHash(), REASON)), "lister");
		Map<String, Object> zeros = result(rejectDocument(neither, w.orgUuid, first.getSourceArtifact(),
			first.getSourceDocumentHash(), REASON));
		assertEquals(List.of(0, 0, 0, 0, 0), counts(zeros));
		assertTrue(outcomes(zeros).isEmpty(), "rows empty");
		assertNull(batchOf(zeros), "batch null");
		assertAllUnchanged(before);
	}
}
