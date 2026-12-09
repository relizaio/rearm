/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;

/**
 * SAFE-8 bulk reject by caller kind (architecture-5 4.2 i17, i21; table 3.5 b5, b6, b11 to b13,
 * b16): a row the caller can write is REJECTED, one the caller can only list is NOT_PERMITTED, one
 * the caller can neither list nor write is NOT_FOUND in multi-select and not selected in document
 * mode. The release tab and bulk reject agree on what is listed.
 */
class SafetyContextBulkRejectCallerKindsIntegrationTest extends SafetyContextBulkRejectTestBase {

	private static final String BY_RELEASE = """
		query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease(org: $o, release: $r) { uuid } }""";
	private static final String REJECTED = Outcome.REJECTED.name();
	private static final String NOT_PERMITTED = Outcome.NOT_PERMITTED.name();
	private static final String NOT_FOUND = Outcome.NOT_FOUND.name();

	private enum Kind { U_REL, U_COMP, U_MIX, U_ORG, ADMIN }

	/**
	 * i17 b5/b6 by caller kind (F-2): r1 RELEASE scope on R, r2 COMPONENT scope on K, r3 ORG scope,
	 * all uploaded on R (a release of K), r4 COMPONENT scope on K uploaded on R2; each caller in a
	 * fresh world. (REQ-805, d8)
	 */
	@Test
	void i17ByCallerKind() throws Exception {
		for (Kind kind : Kind.values()) byCallerKind(kind);
	}

	private void byCallerKind(Kind kind) throws Exception {
		World w = new World();
		ReleaseData r = w.release("1.0.0");
		ReleaseData r2 = w.release("1.0.1");
		UUID k = w.component;
		UUID r1 = w.pending(AnalysisScope.RELEASE, r.getUuid(), r.getUuid()).getUuid();
		UUID rr2 = w.pending(AnalysisScope.COMPONENT, k, r.getUuid()).getUuid();
		UUID r3 = w.pending(AnalysisScope.ORG, w.orgUuid, r.getUuid()).getUuid();
		UUID r4 = w.pending(AnalysisScope.COMPONENT, k, r2.getUuid()).getUuid();
		UserData caller;
		Map<UUID, String> expected;
		switch (kind) {
			case U_REL -> {
				caller = w.user(PermissionScope.RELEASE, r.getUuid(), READ);
				expected = Map.of(r1, NOT_PERMITTED, rr2, NOT_PERMITTED, r3, NOT_PERMITTED, r4, NOT_FOUND);
			}
			case U_COMP -> {
				caller = w.user(PermissionScope.COMPONENT, k, READ_WRITE);
				expected = Map.of(r1, REJECTED, rr2, REJECTED, r3, NOT_PERMITTED, r4, REJECTED);
			}
			case U_MIX -> {
				User u = w.member();
				w.grant(u, PermissionScope.ORGANIZATION, w.orgUuid, READ);
				w.grant(u, PermissionScope.COMPONENT, k, READ_WRITE);
				caller = reload(u);
				expected = Map.of(r1, REJECTED, rr2, REJECTED, r3, NOT_PERMITTED, r4, REJECTED);
			}
			case U_ORG -> {
				caller = w.orgWriter();
				expected = Map.of(r1, REJECTED, rr2, REJECTED, r3, REJECTED, r4, REJECTED);
			}
			default -> {
				caller = asAdmin(reload(w.member()));
				expected = Map.of(r1, REJECTED, rr2, REJECTED, r3, REJECTED, r4, REJECTED);
			}
		}

		Set<UUID> listed = listedByRelease(caller, w.orgUuid, r.getUuid());
		assertFalse(listed.isEmpty(), kind + ": the tab lists R's rows");

		Map<UUID, Snap> before = snap(r1, rr2, r3, r4);
		Map<String, Object> res = result(rejectSelected(caller, w.orgUuid, REASON, r1, rr2, r3, r4));
		Map<UUID, String> got = outcomes(res);
		assertEquals(expected, got, kind.name());
		assertEquals(countsOf(expected), counts(res), kind.name());
		for (UUID id : listed) {
			assertTrue(REJECTED.equals(got.get(id)) || NOT_PERMITTED.equals(got.get(id)),
				kind + ": a row the tab lists is REJECTED or NOT_PERMITTED, got " + got.get(id) + " for " + id);
		}
		UUID batch = batchOf(res);
		for (Map.Entry<UUID, String> e : expected.entrySet()) {
			if (REJECTED.equals(e.getValue())) {
				assertRejected(e.getKey(), before.get(e.getKey()), caller.getUuid(), REASON, batch, RejectKind.REVIEWED);
			} else {
				assertUnchanged(e.getKey(), before.get(e.getKey()));
			}
		}
	}

	@SuppressWarnings("unchecked")
	private Set<UUID> listedByRelease(UserData caller, UUID org, UUID release) {
		ExecutionResult er = as(caller, BY_RELEASE, Map.of("o", org.toString(), "r", release.toString()));
		assertTrue(er.getErrors().isEmpty(), er.getErrors().toString());
		List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) er.getData())
			.get("getSafetyContextProposalsByRelease");
		Set<UUID> out = new HashSet<>();
		for (Map<String, Object> row : rows) out.add(UUID.fromString((String) row.get("uuid")));
		return out;
	}

	private static List<Integer> countsOf(Map<UUID, String> expected) {
		int[] c = new int[5];
		for (String o : expected.values()) c[Outcome.valueOf(o).ordinal()]++;
		return List.of(c[Outcome.REJECTED.ordinal()], c[Outcome.ALREADY_DECIDED.ordinal()],
			c[Outcome.NOT_PERMITTED.ordinal()], c[Outcome.NOT_FOUND.ordinal()], c[Outcome.RESTORED.ordinal()]);
	}

	/** The undo world of i21: document (A, h) staged at RELEASE R and ORG, plus rows it must not touch. */
	private record DocWorld(World w, ReleaseData r, ReleaseData r2, UUID artifact, String hash, List<UUID> releaseRows,
		List<UUID> orgRows, List<UUID> others) {}

	private DocWorld docWorld() throws Exception {
		World w = new World();
		List<String> p = purls(5);
		ReleaseData r = w.release("1.0.0", p.toArray(new String[0]));
		ReleaseData r2 = w.release("1.0.1");
		UUID artifact = UUID.randomUUID();
		WhoUpdated up = uploader();
		MatchCandidate atRelease = new MatchCandidate(AnalysisScope.RELEASE, r.getUuid());
		dispatch(w, artifact, r, docOf(p.subList(0, 3), "B"), ImportAuthority.NONE, up, atRelease,
			new MatchCandidate(AnalysisScope.ORG, w.orgUuid));
		List<UUID> docRows = uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING);
		assertEquals(6, docRows.size(), "(A, h) stages 3 rows at RELEASE scope and 3 at ORG scope");
		String hash = stored(docRows.get(0)).getSourceDocumentHash();
		List<UUID> releaseRows = new ArrayList<>();
		List<UUID> orgRows = new ArrayList<>();
		for (UUID id : docRows) {
			SafetyContextProposalData d = stored(id);
			assertEquals(artifact, d.getSourceArtifact());
			assertEquals(hash, d.getSourceDocumentHash());
			(d.getScope() == AnalysisScope.RELEASE ? releaseRows : orgRows).add(id);
		}
		assertEquals(3, releaseRows.size());
		assertEquals(3, orgRows.size());
		// another artifact, then an in-place new version (A, h2), both on R
		dispatch(w, UUID.randomUUID(), r, docOf(p.subList(3, 4), "B"), ImportAuthority.NONE, up, atRelease);
		dispatch(w, artifact, r, docOf(p.subList(4, 5), "B"), ImportAuthority.NONE, up, atRelease);
		List<UUID> others = new ArrayList<>(uuidsOn(w.orgUuid, r.getUuid(), ProposalStatus.PENDING));
		others.removeAll(docRows);
		assertEquals(2, others.size(), "one row of another artifact and one of (A, h2)");
		boolean sawH2 = false;
		for (UUID id : others) {
			SafetyContextProposalData d = stored(id);
			assertNotEquals(hash, d.getSourceDocumentHash());
			if (artifact.equals(d.getSourceArtifact())) sawH2 = true;
		}
		assertTrue(sawH2, "(A, h2) staged a row");
		return new DocWorld(w, r, r2, artifact, hash, releaseRows, orgRows, others);
	}

	/**
	 * i21 b11-b13, b16 document mode (F-2): callers with read and write at R only, U-MIX-R (read at
	 * org, write at R), read and write at org, and read and write on another release R2 only; no
	 * (A, h2) or other-artifact row is touched; every rejected row is UPLOAD_UNDONE. (REQ-805,
	 * REQ-820, d8)
	 */
	@Test
	void i21DocumentModeByCallerKind() throws Exception {
		DocWorld d = docWorld();
		documentCase(d, d.w().user(PermissionScope.RELEASE, d.r().getUuid(), READ_WRITE), true, true, "R only");

		d = docWorld();
		User mix = d.w().member();
		d.w().grant(mix, PermissionScope.ORGANIZATION, d.w().orgUuid, READ);
		d.w().grant(mix, PermissionScope.RELEASE, d.r().getUuid(), READ_WRITE);
		documentCase(d, reload(mix), true, true, "U-MIX-R");

		d = docWorld();
		documentCase(d, d.w().orgWriter(), true, false, "org writer");

		d = docWorld();
		documentCase(d, d.w().user(PermissionScope.RELEASE, d.r2().getUuid(), READ_WRITE), false, false, "R2 only");
	}

	/**
	 * One document-mode call: the RELEASE rows are REJECTED when {@code writesRelease}; the ORG rows
	 * are NOT_PERMITTED when {@code orgListedOnly}, else REJECTED when the release rows are, else
	 * not selected.
	 */
	private void documentCase(DocWorld d, UserData caller, boolean writesRelease, boolean orgListedOnly, String who) {
		List<UUID> all = new ArrayList<>(d.releaseRows());
		all.addAll(d.orgRows());
		all.addAll(d.others());
		Map<UUID, Snap> before = snap(all);
		Map<String, Object> res = result(rejectDocument(caller, d.w().orgUuid, d.artifact(), d.hash(), REASON));
		Map<UUID, String> expected = new HashMap<>();
		if (writesRelease) {
			for (UUID id : d.releaseRows()) expected.put(id, REJECTED);
			for (UUID id : d.orgRows()) expected.put(id, orgListedOnly ? NOT_PERMITTED : REJECTED);
		}
		assertEquals(expected, outcomes(res), who);
		assertEquals(countsOf(expected), counts(res), who);
		UUID batch = batchOf(res);
		if (expected.isEmpty()) assertNull(batch, who + ": batch null");
		for (UUID id : all) {
			if (REJECTED.equals(expected.get(id))) {
				assertRejected(id, before.get(id), caller.getUuid(), REASON, batch, RejectKind.UPLOAD_UNDONE);
			} else {
				assertUnchanged(id, before.get(id));
			}
		}
	}
}
