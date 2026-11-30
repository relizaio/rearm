/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** FDAW-161 3.3, architecture test 4: the one contradicting pair, on the inputs and on the stored result. */
class SupportClaimConflictTest {

	static SupportData stored(LevelOfSupport level, SupportState state, JustifiedUnknownReason reason) {
		Map<JustifiedUnknownField, JustifiedUnknown> unknowns = null == reason ? Map.of()
				: Map.of(JustifiedUnknownField.END_OF_SUPPORT, new JustifiedUnknown(reason, null, null, UUID.randomUUID(),
						"2026-11-28T00:00:00Z"));
		return new SupportData(level, state, null, SupportSource.MANUAL, "2026-11-28T00:00:00Z", UUID.randomUUID(),
				null == level || !level.requiresJustification() ? null : "basis", Map.of(), unknowns, null);
	}

	@Test
	void theOnePairIsTrue() {
		assertTrue(SupportClaimConflict.contradicts(LevelOfSupport.ACTIVELY_MAINTAINED,
				JustifiedUnknownReason.COMMUNITY_PROJECT));
	}

	@Test
	void everyOtherPairIsFalse() {
		int pairs = 0;
		for (LevelOfSupport l : LevelOfSupport.values()) {
			for (JustifiedUnknownReason r : JustifiedUnknownReason.values()) {
				boolean pair = LevelOfSupport.ACTIVELY_MAINTAINED == l && JustifiedUnknownReason.COMMUNITY_PROJECT == r;
				assertEquals(pair, SupportClaimConflict.contradicts(l, r), l + " " + r);
				pairs++;
			}
		}
		assertEquals(LevelOfSupport.values().length * JustifiedUnknownReason.values().length, pairs);
	}

	@Test
	void aNullHalfIsFalse() {
		assertFalse(SupportClaimConflict.contradicts(null, JustifiedUnknownReason.COMMUNITY_PROJECT));
		assertFalse(SupportClaimConflict.contradicts(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		assertFalse(SupportClaimConflict.contradicts(null, null));
		assertFalse(SupportClaimConflict.contradicts((SupportData) null));
	}

	@Test
	void theStoredFormReadsALiveRowOnly() {
		assertTrue(SupportClaimConflict.contradicts(stored(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED,
				JustifiedUnknownReason.COMMUNITY_PROJECT)));
		assertFalse(SupportClaimConflict.contradicts(stored(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.WITHDRAWN,
				JustifiedUnknownReason.COMMUNITY_PROJECT)));
		assertFalse(SupportClaimConflict.contradicts(stored(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED,
				JustifiedUnknownReason.NO_COMMITTED_END_OF_SUPPORT)));
		assertFalse(SupportClaimConflict.contradicts(stored(LevelOfSupport.ACTIVELY_MAINTAINED, SupportState.ATTESTED,
				null)));
		assertFalse(SupportClaimConflict.contradicts(stored(null, SupportState.ATTESTED,
				JustifiedUnknownReason.COMMUNITY_PROJECT)));
	}
}
