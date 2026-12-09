/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRejectionRow;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;

/**
 * SAFE-68 round 2 (tester F-1): a stored value of a hold read that does not parse reads as null (design 3.3),
 * and the parse failure is logged at warn instead of being swallowed. The log line itself is not asserted
 * (log4j2 output capture is order dependent); these pin the null reading and that one bad field does not
 * blank the others.
 */
class SafetyContextHoldReadParseTest {

	private static final String SCOPE_UUID = "00000000-0000-0000-0000-00000000000b";
	private static final String RELEASE_UUID = "00000000-0000-0000-0000-00000000000c";

	private record Row(String levelRank, String decidedAt, String scope, String scopeUuid, String releaseUuid,
			String rejectKind) implements SafetyContextRejectionRow {
		@Override public String getSchemeKey() { return "IEC-62304"; }
		@Override public String getLevelRaw() { return "Class C"; }
		@Override public String getLevelNormalized() { return "class c"; }
		@Override public String getLevelRank() { return levelRank; }
		@Override public String getDecidedAt() { return decidedAt; }
		@Override public String getScope() { return scope; }
		@Override public String getScopeUuid() { return scopeUuid; }
		@Override public String getReleaseUuid() { return releaseUuid; }
		@Override public String getRejectKind() { return rejectKind; }
		@Override public boolean getHasActor() { return true; }
	}

	@Test
	void readableRowParsesEveryField() {
		Row row = new Row("3", "2026-12-01T10:00:00Z", "COMPONENT", SCOPE_UUID, RELEASE_UUID, "REVIEWED");
		SafetyContextHoldReads.RejectionRow r = SafetyContextService.rejectionRow(row);
		LevelDecision d = r.rejection().decision();
		assertEquals(3, d.levelRank());
		assertEquals(Instant.parse("2026-12-01T10:00:00Z"), d.decidedAt());
		assertEquals(AnalysisScope.COMPONENT, d.scope());
		assertEquals(UUID.fromString(SCOPE_UUID), d.scopeUuid());
		assertEquals(RejectKind.REVIEWED, r.rejection().kind());
		assertEquals(UUID.fromString(RELEASE_UUID), r.releaseUuid());
		assertTrue(r.rejection().hasActor());
	}

	@Test
	void unreadableValuesReadAsNullWithoutThrowing() {
		Row row = new Row("three", "yesterday", "NOWHERE", "not-a-uuid", "not-a-uuid-either", "NOT_A_KIND");
		SafetyContextHoldReads.RejectionRow r = SafetyContextService.rejectionRow(row);
		LevelDecision d = r.rejection().decision();
		assertNull(d.levelRank());
		assertNull(d.decidedAt());
		assertNull(d.scope());
		assertNull(d.scopeUuid());
		assertNull(r.rejection().kind());
		assertNull(r.releaseUuid());
		assertEquals("Class C", d.levelRaw());
	}

	@Test
	void oneUnreadableFieldLeavesTheOthersRead() {
		Row row = new Row("3", "not-an-instant", "COMPONENT", SCOPE_UUID, RELEASE_UUID, "REVIEWED");
		LevelDecision d = SafetyContextService.levelDecision(row);
		assertNull(d.decidedAt());
		assertEquals(3, d.levelRank());
		assertEquals(AnalysisScope.COMPONENT, d.scope());
		assertFalse(d.scopeUuid() == null);
	}
}
