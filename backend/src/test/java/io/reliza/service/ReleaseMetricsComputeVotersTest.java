/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ParentRelease;
import io.reliza.model.ReleaseData;

/**
 * TPF-221 mutation round: the voters of a product release, {@code ReleaseMetricsComputeService.directChildUuids},
 * a private static helper with no read, asked directly. The integration rows reach it only with well-formed parent
 * lists; a stored list may hold a null entry or an entry with no release, which must be skipped and not voted.
 */
class ReleaseMetricsComputeVotersTest {

	private static final UUID C1 = UUID.randomUUID();
	private static final UUID C2 = UUID.randomUUID();
	private static final UUID C3 = UUID.randomUUID();

	@SuppressWarnings("unchecked")
	private static Set<UUID> voters(ReleaseData rd) throws Exception {
		Method m = ReleaseMetricsComputeService.class.getDeclaredMethod("directChildUuids", ReleaseData.class);
		m.setAccessible(true);
		return (Set<UUID>) m.invoke(null, rd);
	}

	private static ReleaseData withParents(List<ParentRelease> parents) {
		ReleaseData rd = new ReleaseData();
		rd.setParentReleases(parents);
		return rd;
	}

	private static ParentRelease parent(UUID release) {
		return ParentRelease.minimalParentReleaseFactory(release);
	}

	@Test
	void everyDirectChildIsAVoterAndNoOtherUuidIs() throws Exception {
		Set<UUID> out = voters(withParents(List.of(parent(C1), parent(C2), parent(C3))));
		assertEquals(Set.of(C1, C2, C3), out);
	}

	@Test
	void aSingleChildIsAVoter() throws Exception {
		assertEquals(Set.of(C2), voters(withParents(List.of(parent(C2)))));
	}

	@Test
	void aLeafAndAnAbsentListHaveNoVoters() throws Exception {
		assertAll(
				() -> assertEquals(Set.of(), assertDoesNotThrow(() -> voters(withParents(List.of()))), "empty list"),
				() -> assertEquals(Set.of(), assertDoesNotThrow(() -> voters(withParents(null))), "no list"));
	}

	@Test
	void aNullEntryAndAnEntryWithNoReleaseAreSkippedAndTheOthersStillVote() throws Exception {
		List<ParentRelease> l = new ArrayList<>();
		l.add(null);
		l.add(parent(C1));
		l.add(new ParentRelease());
		l.add(parent(C2));
		l.add(null);
		Set<UUID> out = assertDoesNotThrow(() -> voters(withParents(l)));
		assertEquals(Set.of(C1, C2), out, "no null in the set, both real children in it");
	}

	@Test
	void anEntryWithNoReleaseAloneGivesAnEmptySet() throws Exception {
		Set<UUID> out = assertDoesNotThrow(() -> voters(withParents(List.of(new ParentRelease()))));
		assertEquals(Set.of(), out);
	}
}
