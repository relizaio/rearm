/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * The edges of "latest" and the superseded mark (TPF-352, design 3.5; mutation round 1): the uuid tie break is the
 * order of the text (the order of the statement), not the order of {@code UUID.compareTo}; a null creation date and a
 * null line order come last; a null threshold, an unknown lifecycle name and an empty latest throw nothing; and a
 * release is never superseded by a second mark of itself, even when the two reads of its row differ.
 */
class ReleaseReferenceSupersessionsEdgeTest {

	private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
	private static final UUID LOW = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
	private static final UUID HIGH = UUID.fromString("80000000-0000-0000-0000-000000000000");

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

	private static Mark mark(UUID uuid, String lifecycle, Instant createdDate, String lineOrder) {
		return new Mark(uuid, lifecycle, createdDate, lineOrder);
	}

	@Test
	void theUuidTieBreakIsTheOrderOfTheTextNotOfUuidCompareTo() {
		Mark low = mark(LOW, "ASSEMBLED", T0, null);
		Mark high = mark(HIGH, "ASSEMBLED", T0, null);
		assertTrue(LOW.compareTo(HIGH) > 0, "UUID.compareTo reads the first half as signed: the two orders differ here");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(low, high) < 0, "7fff... text before 8000...");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(high, low) > 0);
		assertEquals(low, ReleaseReferenceSupersessions.latest(List.<BranchReleaseMark>of(high, low), ReleaseReferenceMinLifecycle.DRAFT)
				.orElseThrow(), "the pick is the same as the statement's: equal dates fall to the uuid text");
		assertEquals(ReleaseReferenceSupersession.SUPERSEDED,
				ReleaseReferenceSupersessions.ofReleaseLink(high, Optional.of(low)), "the one that sorts first supersedes");
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofReleaseLink(low, Optional.of(high)));
	}

	@Test
	void aNullLineOrderAndANullCreationDateComeLast() {
		Mark withLine = mark(LOW, "ASSEMBLED", T0, "a");
		Mark noLine = mark(HIGH, "ASSEMBLED", T0.plusSeconds(3600), null);
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(withLine, noLine) < 0, "a line order before none");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(noLine, withLine) > 0);
		Mark dated = mark(HIGH, "ASSEMBLED", T0, null);
		Mark undated = mark(LOW, "ASSEMBLED", null, null);
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(dated, undated) < 0, "a date before none");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(undated, dated) > 0);
		assertEquals(dated, ReleaseReferenceSupersessions.latest(List.<BranchReleaseMark>of(undated, dated), ReleaseReferenceMinLifecycle.DRAFT)
				.orElseThrow());
	}

	@Test
	void aLineOrderIsComparedAsPlainCharactersLikeTheStatementWithItsCCollation() {
		// the 200 characters of a line order are 0-9, a-f and '-': in the C collation '-' is below every digit
		Mark dash = mark(HIGH, "ASSEMBLED", T0, "a-b");
		Mark plain = mark(LOW, "ASSEMBLED", T0, "aab");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(plain, dash) < 0, "'a' above '-': the higher first");
		assertEquals(plain, ReleaseReferenceSupersessions.latest(List.<BranchReleaseMark>of(dash, plain), ReleaseReferenceMinLifecycle.DRAFT)
				.orElseThrow());
	}

	@Test
	void aNullThresholdAndAnUnknownLifecycleNameReachNothingAndThrowNothing() {
		Mark assembled = mark(LOW, "ASSEMBLED", T0, null);
		assertFalse(assertDoesNotThrow(() -> ReleaseReferenceSupersessions.reached(ReleaseLifecycle.GENERAL_AVAILABILITY, null)),
				"no threshold: nothing reaches it");
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> ReleaseReferenceSupersessions.latest(List.<BranchReleaseMark>of(assembled), null)),
				"a link stored without a threshold resolves to nothing");
		Mark unknown = mark(HIGH, "NOT_A_LIFECYCLE", T0.plusSeconds(60), null);
		Mark nameless = mark(HIGH, null, T0.plusSeconds(60), null);
		assertEquals(Optional.of(assembled), assertDoesNotThrow(() -> ReleaseReferenceSupersessions
				.latest(List.<BranchReleaseMark>of(unknown, nameless, assembled), ReleaseReferenceMinLifecycle.DRAFT)),
				"an unknown or missing lifecycle name is skipped, whatever its date");
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> ReleaseReferenceSupersessions
				.latest(List.<BranchReleaseMark>of(unknown, nameless), ReleaseReferenceMinLifecycle.DRAFT)));
	}

	@Test
	void anEmptyLatestThrowsNothingAndASourceIsNeverSupersededByASecondMarkOfItself() {
		Mark source = mark(LOW, "ASSEMBLED", T0, null);
		assertEquals(ReleaseReferenceSupersession.CURRENT, assertDoesNotThrow(
				() -> ReleaseReferenceSupersessions.ofReleaseLink(source, Optional.empty())));
		Mark later = mark(LOW, "ASSEMBLED", T0.plusSeconds(60), "a");
		assertTrue(ReleaseReferenceSupersessions.NEWEST_FIRST.compare(later, source) < 0, "the two reads of one row differ");
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofReleaseLink(source, Optional.of(later)),
				"the same release is not another release, whatever its second read says");
		assertEquals(ReleaseReferenceSupersession.CURRENT,
				ReleaseReferenceSupersessions.ofBranchLink(Optional.of(later), source),
				"the viewed release is the resolved one: CURRENT, whatever the second read says");
	}

	@Test
	void theValuesAreListedInTheOrderOfTheSchema() {
		assertEquals(List.of(ReleaseReferenceSupersession.CURRENT, ReleaseReferenceSupersession.SUPERSEDED,
				ReleaseReferenceSupersession.NOT_IN_EFFECT), List.of(ReleaseReferenceSupersession.values()),
				"the enum of user.graphqls lists CURRENT, SUPERSEDED, NOT_IN_EFFECT");
	}
}
