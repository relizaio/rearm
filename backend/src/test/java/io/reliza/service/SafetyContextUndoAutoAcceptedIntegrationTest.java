/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;

/**
 * SAFE-8 undo boundaries (architecture-5 section 4.2, i33 and i35; table 3.5.1 rows w7 and w3):
 * the undo does not withdraw auto-accepted levels, and a REJECTED row stored without a reject kind
 * counts as REVIEWED.
 */
class SafetyContextUndoAutoAcceptedIntegrationTest extends SafetyContextUndoTestBase {

	private static final String BY_RELEASE = """
		query($o: ID!, $r: ID!) { getSafetyContextProposalsByRelease(org: $o, release: $r) { uuid proposalStatus rejectKind } }""";

	/**
	 * i33 (w7): D1 and D2 auto-accept (FAW-holding upload, SELF binding); the undo of D2 selects
	 * nothing and its record stays ACTIVE; the corrected D3 is staged as a DOWNGRADE against it and,
	 * accepted with a comment, takes effect. d19, 3.5.1 w7.
	 */
	@Test
	void i33AutoAcceptedLevelIsNotUndone() throws Exception {
		Lineage l = new Lineage();
		SafetyContextProposalData p1 = l.uploadWithAuthority(doc(List.of(asset("f", PA, "class-b")))).get("f");
		assertEquals(1, l.last.getProposalsAutoAccepted());
		assertEquals(ProposalStatus.ACCEPTED, p1.getStatus());
		UUID e = p1.getAcceptedRecordUuid();
		assertEquals(RecordStatus.ACTIVE, record(e).getStatus());

		SafetyContextProposalData p2 = l.uploadWithAuthority(doc(List.of(asset("f", PA, "class-c")))).get("f");
		assertEquals(1, l.last.getProposalsAutoAccepted());
		assertEquals(ProposalStatus.ACCEPTED, p2.getStatus());
		UUID a = p2.getAcceptedRecordUuid();
		assertEquals(RecordStatus.ACTIVE, record(a).getStatus());
		SafetyContextRecordData superseded = record(e);
		assertEquals(RecordStatus.SUPERSEDED, superseded.getStatus());
		assertEquals(a, superseded.getSupersededBy());

		assertEquals(zeros(), counts(undo(p2)));
		assertEquals(ProposalStatus.ACCEPTED, stored(p2.getUuid()).getStatus());
		assertEquals(RecordStatus.ACTIVE, record(a).getStatus());

		SafetyContextProposalData z = l.uploadWithAuthority(doc(List.of(asset("f", PA, "class-b")))).get("f");
		assertEquals(1, l.last.getProposalsCreated());
		assertEquals(0, l.last.getProposalsAutoAccepted());
		assertEquals(ProposalStatus.PENDING, z.getStatus());
		assertEquals(LevelChange.DOWNGRADE, z.getLevelChange());
		assertEquals(a, z.getComparedRecordUuid());

		SafetyContextProposalData accepted = service.accept(z.getUuid(), null, "re-assessed", l.wu);
		assertEquals(ProposalStatus.ACCEPTED, accepted.getStatus());
		SafetyContextRecordData now = record(accepted.getAcceptedRecordUuid());
		assertEquals(RecordStatus.ACTIVE, now.getStatus());
		assertEquals("Class B", now.getLevelNormalized());
		assertEquals(RecordStatus.SUPERSEDED, record(a).getStatus());
	}

	/**
	 * i35 (legacy rejection): a REJECTED row stored without rejectKind stays a no-op on an identical
	 * re-upload, and SafetyContextEntry.rejectKind reads REVIEWED for it. REQ-820.
	 */
	@Test
	@SuppressWarnings("unchecked")
	void i35LegacyRejectionCountsAsReviewed() throws Exception {
		Lineage l = new Lineage();
		String json = doc(List.of(asset("g", PA, "class-b")));
		UUID u = l.stage(json).get("g").getUuid();
		service.reject(u, "legacy", l.wu);
		jdbc.update("UPDATE rearm.safety_context_proposals SET record_data = record_data - 'rejectKind' WHERE uuid = ?", u);
		assertFalse(recordData(u).containsKey("rejectKind"));
		assertEquals(ProposalStatus.REJECTED, stored(u).getStatus());

		assertTrue(l.stage(json).isEmpty());
		assertEquals(1, l.last.getStatementsUnchanged());
		assertEquals(0, l.last.getProposalsCreated());

		ExecutionResult r = as(caller, BY_RELEASE, Map.of("o", world.orgUuid.toString(), "r", l.rd.getUuid().toString()));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) r.getData())
			.get("getSafetyContextProposalsByRelease");
		Map<String, Object> row = rows.stream().filter(m -> u.toString().equals(m.get("uuid"))).findFirst().orElse(null);
		assertNotNull(row, rows.toString());
		assertEquals("REJECTED", row.get("proposalStatus"));
		assertEquals("REVIEWED", row.get("rejectKind"));
	}

	private SafetyContextRecordData record(UUID uuid) {
		return service.getRecord(uuid).orElseThrow();
	}
}
