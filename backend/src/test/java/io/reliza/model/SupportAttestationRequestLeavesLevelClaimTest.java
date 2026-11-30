/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * FDAW-20 row 22 (REQ-12, 3.9 item 7): {@code leavesLevelClaim} is true when the request carries no level, no
 * justification, no party and no state, whatever else it carries.
 */
class SupportAttestationRequestLeavesLevelClaimTest {

	private static final JustifiedUnknownInput U = new JustifiedUnknownInput(JustifiedUnknownReason.COMMUNITY_PROJECT, null);
	private static final LocalDate D = LocalDate.of(2030, 1, 1);

	private static SupportAttestationRequest r(LevelOfSupport l, SupportState s, SupportParty p, String j,
			ZonedDateTime at, LocalDate eol, JustifiedUnknownInput u) {
		return new SupportAttestationRequest(l, s, p, j, at, null, null, eol, null, Set.of(), "reason", u, false);
	}

	@Test
	void aRequestWithNoLevelClaimMemberLeavesTheClaim() {
		assertTrue(r(null, null, null, null, null, D, null).leavesLevelClaim(), "only an endOfLifeDate");
		assertTrue(r(null, null, null, null, null, null, U).leavesLevelClaim(), "only the unknown");
		assertTrue(r(null, null, null, null, ZonedDateTime.now(), null, null).leavesLevelClaim(),
				"only assessedAt and reason");
	}

	@Test
	void aLevelAJustificationAPartyOrAStateIsAClaimAboutTheLevel() {
		assertFalse(r(LevelOfSupport.ABANDONED, null, null, null, null, D, null).leavesLevelClaim());
		assertFalse(r(null, null, null, "j", null, D, null).leavesLevelClaim());
		assertFalse(r(null, null, null, "", null, D, null).leavesLevelClaim(), "the clear of a basis included");
		assertFalse(r(null, null, SupportParty.FIRST_PARTY, null, null, D, null).leavesLevelClaim());
		assertFalse(r(null, SupportState.WITHDRAWN, null, null, null, D, null).leavesLevelClaim());
	}
}
