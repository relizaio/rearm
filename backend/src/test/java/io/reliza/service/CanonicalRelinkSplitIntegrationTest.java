/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;

/**
 * FDAW-266 3.1 items 4 (b) and 4a (built as FDAW-275): an old row that maps more than one spelling is a split, held
 * and not copied (option B of 3.1a), at the first meeting and at a later re-check; the hold is final. Section 4
 * child 1, F-9 and F-13.
 */
public class CanonicalRelinkSplitIntegrationTest extends CanonicalRelinkTestBase {

	static final String FOO_ROW = "pkg:npm/foo@1";
	static final String FOO_UPPER = "pkg:npm/Foo@1";
	static final String FOO_CAPS = "pkg:npm/FOO@1";

	/** F-9: one spelling stays on the old row, one moves: two targets, nothing copied, the overlay still is. */
	@Test
	public void twoSpellingsOfOneMergedRowCopyNoSupport() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, FOO_ROW);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(o, a1, old.getUuid(), FOO_UPPER);
		map(o, a2, old.getUuid(), FOO_ROW);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");

		assertEquals(0, repoint(o, a2), "the lower-case spelling stays on the old row");
		assertEquals(1, repoint(o, a1));

		SbomComponent moved = rowOf(o, FOO_UPPER);
		assertNull(supportRow(moved.getUuid()));
		SbomComponentRelink r = relink(o, old.getUuid(), moved.getUuid());
		assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals("Acme", overlayOf(FOO_UPPER).getRecordData().supplier());
		assertEquals(1, relinkCount(o, old.getUuid()));
	}

	/** F-9: two spellings that both move, whichever artifact goes first; the detector does not count the hold. */
	@Test
	public void twoMovingSpellingsAreBothHeldWhicheverGoesFirst() {
		for (boolean capsFirst : new boolean[] {true, false}) {
			UUID o = testInitializer.obtainOrganization().getUuid();
			SbomComponent old = row(o, FOO_ROW);
			UUID a1 = UUID.randomUUID();
			UUID a2 = UUID.randomUUID();
			map(o, a1, old.getUuid(), FOO_UPPER);
			map(o, a2, old.getUuid(), FOO_CAPS);
			personSupport(old);

			repoint(o, capsFirst ? a2 : a1);
			repoint(o, capsFirst ? a1 : a2);

			for (String spelling : new String[] {FOO_UPPER, FOO_CAPS}) {
				SbomComponent moved = rowOf(o, spelling);
				assertNull(supportRow(moved.getUuid()), spelling);
				assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED,
						relink(o, old.getUuid(), moved.getUuid()).getSupportOutcome(), spelling);
			}
			assertEquals(0, relinkService.strandedFacts(o).lostSupportCount(), "the held support is not counted");
		}
	}

	/** F-9: a third spelling mapped after a copy is held as its own pair; the earlier copy stays. */
	@Test
	public void aSpellingUploadedAfterACopyIsHeldAndTheCopyStays() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, FOO_ROW);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), FOO_UPPER);
		personSupport(old);
		repoint(o, a1);
		UUID first = rowOf(o, FOO_UPPER).getUuid();
		SbomComponentSupport copy = supportRow(first);
		UUID a3 = UUID.randomUUID();
		map(o, a3, old.getUuid(), FOO_CAPS);

		repoint(o, a3);

		UUID third = rowOf(o, FOO_CAPS).getUuid();
		assertNull(supportRow(third));
		assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED, relink(o, old.getUuid(), third).getSupportOutcome());
		assertEquals(copy.getSupportData(), supportOf(first));
		assertEquals(copy.getRevision(), supportRow(first).getRevision());
		assertEquals(RelinkSupportOutcome.COPIED, relink(o, old.getUuid(), first).getSupportOutcome());
	}

	/** The F-13 fixture: old row with a person's support and overlay, mapped from A1, A2, A3 as JSONStream. */
	private record F13(UUID org, SbomComponent old, UUID a1, UUID a2, UUID a3, UUID b) {}

	private F13 f13() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		UUID a3 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		map(o, a2, old.getUuid(), UPPER);
		map(o, a3, old.getUuid(), UPPER);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");
		repoint(o, a1);
		assertEquals(RelinkSupportOutcome.COPIED,
				relink(o, old.getUuid(), rowOf(o, UPPER).getUuid()).getSupportOutcome());
		return new F13(o, old, a1, a2, a3, UUID.randomUUID());
	}

	/** F-13: a spelling merged into the old row after the copy holds the pair at the next re-check, for good. */
	@Test
	public void aRowMergedAgainAfterACopyHoldsThePairAtTheReCheckAndTheHoldIsFinal() {
		F13 f = f13();
		UUID o = f.org();
		UUID upper = rowOf(o, UPPER).getUuid();
		SbomComponentSupport firstCopy = supportRow(upper);
		int audits = supportAudits(upper);
		SbomComponentRelink before = relink(o, f.old().getUuid(), upper);
		var bMapping = map(o, f.b(), f.old().getUuid(), MIXED);
		editSupport(f.old().getUuid(), "edited while merged");
		setSupplier(f.old().getUuid(), "Acme Two");

		repoint(o, f.a2());

		assertEquals(firstCopy.getSupportData(), supportOf(upper));
		assertEquals(firstCopy.getRevision(), supportRow(upper).getRevision());
		assertEquals(audits, supportAudits(upper));
		SbomComponentRelink r = relink(o, f.old().getUuid(), upper);
		assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED, r.getSupportOutcome());
		assertEquals(before.getSupportSourceRevision(), r.getSupportSourceRevision());
		assertEquals(before.getSupportTargetRevision(), r.getSupportTargetRevision());
		assertEquals(1, warns("merged again (2 targets)", f.old().getUuid().toString()).size());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals("Acme Two", overlayOf(UPPER).getRecordData().supplier(), "the overlay edit is carried");
		assertTrue(r.getOverlaySourceRevision() > before.getOverlaySourceRevision());

		artifactSbomComponentRepository.delete(bMapping);
		editSupport(f.old().getUuid(), "edited again");
		repoint(o, f.a3());

		assertEquals(firstCopy.getSupportData(), supportOf(upper));
		assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED,
				relink(o, f.old().getUuid(), upper).getSupportOutcome(), "the hold is final");
		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
	}

	/** F-13 variant: B is repointed as its own held pair, then the orphaned old row is edited: not counted. */
	@Test
	public void anEditAfterTheLastRepointOfARowWithTwoTargetsIsNotCounted() {
		F13 f = f13();
		UUID o = f.org();
		map(o, f.b(), f.old().getUuid(), MIXED);
		repoint(o, f.a2());
		repoint(o, f.b());
		repoint(o, f.a3());
		UUID mixed = rowOf(o, MIXED).getUuid();
		assertNull(supportRow(mixed));
		assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED,
				relink(o, f.old().getUuid(), mixed).getSupportOutcome());

		editSupport(f.old().getUuid(), "edited after the last repoint");

		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
	}

	/** F-13 variant: B maps after A2 and A3 moved with no edit; no re-check runs, the detector reads two targets. */
	@Test
	public void aLaterSpellingWithNoReCheckLeavesTheCopyAndTheDetectorReadsTwoTargets() {
		F13 f = f13();
		UUID o = f.org();
		repoint(o, f.a2());
		repoint(o, f.a3());
		map(o, f.b(), f.old().getUuid(), MIXED);
		repoint(o, f.b());

		editSupport(f.old().getUuid(), "edited after every repoint");

		assertEquals(RelinkSupportOutcome.COPIED,
				relink(o, f.old().getUuid(), rowOf(o, UPPER).getUuid()).getSupportOutcome());
		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
	}

	/** F-13 controls: without B the A2-window edit is carried, and an edit after A3 is counted once. */
	@Test
	public void withoutTheLaterSpellingTheEditIsCarriedAndALaterEditIsCounted() {
		F13 f = f13();
		UUID o = f.org();
		UUID upper = rowOf(o, UPPER).getUuid();
		SbomComponentRelink before = relink(o, f.old().getUuid(), upper);
		editSupport(f.old().getUuid(), "edited in the A2 window");

		repoint(o, f.a2());

		SbomComponentRelink r = relink(o, f.old().getUuid(), upper);
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals("edited in the A2 window", supportOf(upper).justification());
		assertTrue(r.getSupportSourceRevision() > before.getSupportSourceRevision());
		assertTrue(r.getSupportTargetRevision() > before.getSupportTargetRevision());

		repoint(o, f.a3());
		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
		editSupport(f.old().getUuid(), "edited after A3");

		assertEquals(1, relinkService.strandedFacts(o).lostSupportCount());
	}
}
