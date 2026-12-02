/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.RelizaEntity;
import io.reliza.model.SafetyContextProposalData;

/**
 * SAFE-8 bulk reject storage failure (architecture-5 section 4.2, i34; outcome b20): a failure in
 * the middle of the call rolls every row back and the caller sees only a generic error with a
 * reference. The spied AuditService throws on the audit of a chosen row, matched by uuid.
 */
class SafetyContextBulkRejectRollbackIntegrationTest extends SafetyContextUndoTestBase {

	private static final String SECRET = "secret-sql-text relation x";

	/** Every audited entity uuid, in call order, including the one the stub threw on. */
	private final List<UUID> audited = Collections.synchronizedList(new ArrayList<>());
	private final AtomicInteger thrown = new AtomicInteger();

	@AfterEach
	void realAudit() {
		doCallRealMethod().when(auditService).createAndSaveAuditRecord(any(), any());
	}

	/**
	 * Installs the stub: records each audited uuid, calls the real method, and throws on the
	 * {@code nth} audit of a row of {@code targets}.
	 */
	private void failOnNthAuditOf(Set<UUID> targets, int nth) {
		AtomicInteger hits = new AtomicInteger();
		doAnswer(inv -> {
			RelizaEntity re = inv.getArgument(1);
			audited.add(re.getUuid());
			if (targets.contains(re.getUuid()) && hits.incrementAndGet() == nth) {
				thrown.incrementAndGet();
				throw new RuntimeException(SECRET);
			}
			return inv.callRealMethod();
		}).when(auditService).createAndSaveAuditRecord(any(), any());
	}

	/** The uuids audited before the throw. */
	private List<UUID> beforeThrow() {
		assertEquals(1, thrown.get(), "the stub threw exactly once: " + audited);
		return new ArrayList<>(audited.subList(0, audited.size() - 1));
	}

	@SuppressWarnings("unchecked")
	private static void assertGenericError(ExecutionResult r) {
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		String message = r.getErrors().get(0).getMessage();
		assertTrue(message.startsWith("Internal server error (ref "), message);
		assertFalse(message.contains("secret-sql-text"), message);
		assertFalse(message.contains("Nothing was rejected"), message);
		Map<String, Object> data = (Map<String, Object>) r.getData();
		assertNull(data == null ? null : data.get("rejectSafetyContextProposals"));
	}

	/**
	 * i34 (a): multi-select of three writable PENDING rows; the audit of the second row to be audited
	 * fails after the first was saved REJECTED. Nothing is kept. REQ-806, REQ-807, d20.
	 */
	@Test
	void i34aMultiSelectRollsBack() throws Exception {
		ReleaseData rd = new Lineage().rd;
		List<UUID> r = new ArrayList<>();
		for (int i = 0; i < 3; i++) r.add(world.pending(AnalysisScope.COMPONENT, world.component, rd.getUuid()).getUuid());
		Map<UUID, Integer> revisions = new HashMap<>();
		Map<UUID, Integer> audits = new HashMap<>();
		for (UUID u : r) {
			revisions.put(u, revision(u));
			audits.put(u, auditRows(u));
		}
		Set<UUID> targets = new HashSet<>(r);
		failOnNthAuditOf(targets, 2);

		ExecutionResult res = rejectSelected(caller, world.orgUuid, REASON, r.toArray(new UUID[0]));

		List<UUID> before = beforeThrow();
		assertEquals(1, before.size(), "exactly one row audited before the throw: " + before);
		assertTrue(targets.contains(before.get(0)));
		assertGenericError(res);
		doCallRealMethod().when(auditService).createAndSaveAuditRecord(any(), any());
		for (UUID u : r) {
			SafetyContextProposalData s = stored(u);
			assertEquals(ProposalStatus.PENDING, s.getStatus());
			assertNull(s.getRejectBatch());
			assertEquals(revisions.get(u), revision(u));
			assertEquals(audits.get(u), auditRows(u));
		}
	}

	/**
	 * i34 (b): document-mode undo whose second restore fails, after the first restore was saved inside
	 * the call. Rejections and restores roll back together. REQ-806, REQ-807, REQ-821, d20.
	 */
	@Test
	void i34bUndoWithRestoreRollsBack() throws Exception {
		Lineage l = new Lineage();
		Map<String, SafetyContextProposalData> d1 = l.stage(doc(List.of(asset("b1", PA, "class-a"), asset("b2", PB, "class-a"))));
		Map<String, SafetyContextProposalData> d2 = l.stage(doc(List.of(asset("b1", PA, "class-b"), asset("b2", PB, "class-b"))));
		UUID y1 = d1.get("b1").getUuid();
		UUID y2 = d1.get("b2").getUuid();
		UUID x1 = d2.get("b1").getUuid();
		UUID x2 = d2.get("b2").getUuid();
		assertEquals(x1, stored(y1).getSupersededByProposal());
		assertEquals(x2, stored(y2).getSupersededByProposal());
		long pendingAfterD2 = l.pending();
		List<UUID> four = List.of(x1, x2, y1, y2);
		Map<UUID, Integer> revisions = new HashMap<>();
		Map<UUID, Integer> audits = new HashMap<>();
		for (UUID u : four) {
			revisions.put(u, revision(u));
			audits.put(u, auditRows(u));
		}
		failOnNthAuditOf(Set.of(y1, y2), 2);

		ExecutionResult res = rejectDocument(caller, world.orgUuid, d2.get("b1").getSourceArtifact(),
			d2.get("b1").getSourceDocumentHash(), REASON);

		List<UUID> before = beforeThrow();
		assertEquals(3, before.size(), "x1, x2 then one restore audited before the throw: " + before);
		assertEquals(Set.of(x1, x2), new HashSet<>(before.subList(0, 2)));
		assertTrue(Set.of(y1, y2).contains(before.get(2)), "a restore reached saveProposal before the failure");
		assertGenericError(res);
		doCallRealMethod().when(auditService).createAndSaveAuditRecord(any(), any());
		assertEquals(ProposalStatus.PENDING, stored(x1).getStatus());
		assertEquals(ProposalStatus.PENDING, stored(x2).getStatus());
		assertNull(stored(x1).getRejectBatch());
		assertNull(stored(x2).getRejectBatch());
		SafetyContextProposalData sy1 = stored(y1);
		SafetyContextProposalData sy2 = stored(y2);
		assertEquals(ProposalStatus.SUPERSEDED, sy1.getStatus());
		assertEquals(ProposalStatus.SUPERSEDED, sy2.getStatus());
		assertEquals(x1, sy1.getSupersededByProposal());
		assertEquals(x2, sy2.getSupersededByProposal());
		for (UUID u : four) {
			assertEquals(revisions.get(u), revision(u));
			assertEquals(audits.get(u), auditRows(u));
		}
		assertEquals(pendingAfterD2, l.pending());
	}
}
