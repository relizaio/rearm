/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * "Latest" and the superseded mark (TPF-352, design 3.5; tests T-4520 to T-4523): the counted lifecycles, the whole
 * table of which lifecycle reaches which threshold (written out literally, not computed from the maturity), the
 * order newest first, the pick, and the two marks.
 */
class ReleaseReferenceSupersessionsTest {

	private static final ReleaseReferenceMinLifecycle DRAFT = ReleaseReferenceMinLifecycle.DRAFT;
	private static final ReleaseReferenceMinLifecycle ASSEMBLED = ReleaseReferenceMinLifecycle.ASSEMBLED;
	private static final ReleaseReferenceMinLifecycle READY = ReleaseReferenceMinLifecycle.READY_TO_SHIP;
	private static final ReleaseReferenceMinLifecycle GA = ReleaseReferenceMinLifecycle.GENERAL_AVAILABILITY;
	private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

	private record Mark(UUID uuid, String lifecycle, Instant createdDate, String lineOrder)
			implements BranchReleaseMark {
		@Override public UUID getUuid() { return uuid; }
		@Override public String getOrg() { return "org"; }
		@Override public String getComponent() { return "component"; }
		@Override public String getVersion() { return "1.0.0"; }
		@Override public String getLifecycle() { return lifecycle; }
		@Override public Instant getCreatedDate() { return createdDate; }
		@Override public String getBranch() { return "branch"; }
		@Override public String getLineOrder() { return lineOrder; }
	}

	private static Mark mark(String lifecycle, int minutes) {
		return new Mark(UUID.randomUUID(), lifecycle, T0.plusSeconds(60L * minutes), null);
	}

	private static Mark marked(UUID uuid, int minutes) {
		return new Mark(uuid, "ASSEMBLED", T0.plusSeconds(60L * minutes), null);
	}

	@Test
	void t4520_theCountedLifecyclesAreTheEightFromDraftOn() {
		assertEquals(List.of("DRAFT", "ASSEMBLED", "READY_TO_SHIP", "GENERAL_AVAILABILITY", "END_OF_MARKETING",
				"END_OF_DISTRIBUTION", "END_OF_SUPPORT", "END_OF_LIFE"), ReleaseReferenceSupersessions.COUNTED_LIFECYCLES);
	}

	@Test
	void t4521_whichLifecycleReachesWhichThresholdIsALiteralTable() {
		// rows: lifecycle; columns: DRAFT, ASSEMBLED, READY_TO_SHIP, GENERAL_AVAILABILITY
		Object[][] table = {
				{ null, false, false, false, false },
				{ ReleaseLifecycle.CANCELLED, false, false, false, false },
				{ ReleaseLifecycle.REJECTED, false, false, false, false },
				{ ReleaseLifecycle.PENDING, false, false, false, false },
				{ ReleaseLifecycle.DRAFT, true, false, false, false },
				{ ReleaseLifecycle.ASSEMBLED, true, true, false, false },
				{ ReleaseLifecycle.READY_TO_SHIP, true, true, true, false },
				{ ReleaseLifecycle.GENERAL_AVAILABILITY, true, true, true, true },
				{ ReleaseLifecycle.END_OF_MARKETING, true, true, true, true },
				{ ReleaseLifecycle.END_OF_DISTRIBUTION, true, true, true, true },
				{ ReleaseLifecycle.END_OF_SUPPORT, true, true, true, true },
				{ ReleaseLifecycle.END_OF_LIFE, true, true, true, true } };
		ReleaseReferenceMinLifecycle[] thresholds = { DRAFT, ASSEMBLED, READY, GA };
		for (Object[] row : table) {
			for (int i = 0; i < thresholds.length; i++) {
				assertEquals(row[i + 1], ReleaseReferenceSupersessions.reached((ReleaseLifecycle) row[0], thresholds[i]),
						row[0] + " against " + thresholds[i]);
			}
		}
	}

	@Test
	void t4522_newestFirstIsLineOrderThenCreationThenUuid() {
		Mark older = mark("ASSEMBLED", 1);
		Mark newer = mark("ASSEMBLED", 2);
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(newer, older) < 0, "a later creation first");
		Mark lineLow = new Mark(UUID.randomUUID(), "ASSEMBLED", T0, "a");
		Mark lineHigh = new Mark(UUID.randomUUID(), "ASSEMBLED", T0.minusSeconds(3600), "b");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(lineLow, newer) < 0,
				"a line order before one without, whatever the dates");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(lineHigh, lineLow) < 0, "the higher line order first");
		UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID high = UUID.fromString("00000000-0000-0000-0000-000000000002");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(marked(low, 5), marked(high, 5)) < 0,
				"equal dates fall to the uuid text");

		List<Mark> marks = new ArrayList<>(List.of(mark("DRAFT", 3), mark("ASSEMBLED", 2), mark("GENERAL_AVAILABILITY", 1)));
		List<BranchReleaseMark> all = List.copyOf(marks);
		assertEquals(marks.get(0), ReleaseReferenceSupersessions.latest(all, DRAFT).orElseThrow());
		assertEquals(marks.get(1), ReleaseReferenceSupersessions.latest(all, ASSEMBLED).orElseThrow());
		assertEquals(marks.get(2), ReleaseReferenceSupersessions.latest(all, READY).orElseThrow());
		assertEquals(marks.get(2), ReleaseReferenceSupersessions.latest(all, GA).orElseThrow());
		List<BranchReleaseMark> none = List.of(mark("CANCELLED", 1), mark("PENDING", 2), mark("REJECTED", 3),
				mark("NOT_A_LIFECYCLE", 4));
		assertEquals(Optional.empty(), ReleaseReferenceSupersessions.latest(none, DRAFT));
		assertEquals(Optional.empty(), ReleaseReferenceSupersessions.latest(List.of(), DRAFT));
	}

	@Test
	void t4523_theMarkOfAReleaseLinkAndOfABranchLink() {
		Mark old = mark("ASSEMBLED", 1);
		Mark current = mark("ASSEMBLED", 2);
		Mark draftAbove = mark("DRAFT", 3);
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofReleaseLink(current, Optional.of(current)), "the source is the latest");
		assertEquals(ReleaseReferenceSupersession.SUPERSEDED,
				ReleaseReferenceSupersessions.ofReleaseLink(old, Optional.of(current)), "a newer latest");
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofReleaseLink(draftAbove, Optional.of(current)), "an older latest");
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofReleaseLink(old, Optional.empty()), "no latest");

		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.of(current), null));
		assertEquals(ReleaseReferenceSupersession.NOT_IN_EFFECT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.empty(), null));
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.of(current), current), "the viewed release resolves");
		assertEquals(ReleaseReferenceSupersession.SUPERSEDED,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.of(current), old), "older than the resolved");
		assertEquals(ReleaseReferenceSupersession.NOT_IN_EFFECT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.of(current), draftAbove), "newer than the resolved");
		assertEquals(ReleaseReferenceSupersession.NOT_IN_EFFECT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.empty(), old), "nothing resolved");
	}
}
