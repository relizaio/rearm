/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;

/**
 * FDAW-266 3.1 item 4a (built as FDAW-275): a later repoint of a pair carries an edit made to the old row since the
 * last carry, by comparing revisions, and never overwrites a person's edit of the new row; the detector counts what
 * the window left behind. Section 4 child 1, F-10.
 */
public class CanonicalRelinkRecheckIntegrationTest extends CanonicalRelinkTestBase {

	/** The old row mapped from two canonical artifacts as JSONStream; the first is repointed. */
	private record Pair(UUID org, SbomComponent old, UUID a2, UUID moved) {}

	private Pair firstRepointed(boolean support, boolean overlay) {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		map(o, a2, old.getUuid(), UPPER);
		if (support) personSupport(old);
		if (overlay) setSupplier(old.getUuid(), "Acme");
		repoint(o, a1);
		return new Pair(o, old, a2, rowOf(o, UPPER).getUuid());
	}

	@Test
	public void aSupportEditBetweenTwoRepointsIsCarriedByTheSecond() {
		Pair p = firstRepointed(true, false);
		SbomComponentRelink before = relink(p.org(), p.old().getUuid(), p.moved());
		SbomComponentSupport edited = editSupport(p.old().getUuid(), "edited between the repoints");

		repoint(p.org(), p.a2());

		assertEquals(edited.getSupportData(), supportOf(p.moved()));
		assertEquals(2, supportAudits(p.moved()), "the first copy and the carry");
		SbomComponentRelink r = relink(p.org(), p.old().getUuid(), p.moved());
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals(edited.getRevision(), r.getSupportSourceRevision());
		assertEquals(supportRow(p.moved()).getRevision(), r.getSupportTargetRevision());
		assertTrue(r.getSupportTargetRevision() > before.getSupportTargetRevision());
		assertEquals(0, relinkService.strandedFacts(p.org()).lostSupportCount());
	}

	@Test
	public void anOverlayEditBetweenTwoRepointsIsCarriedByTheSecond() {
		Pair p = firstRepointed(false, true);
		int auditsBefore = auditOf(UPPER).size();
		setSupplier(p.old().getUuid(), "Acme Two");

		repoint(p.org(), p.a2());

		assertEquals("Acme Two", overlayOf(UPPER).getRecordData().supplier());
		assertEquals(auditsBefore + 1, auditOf(UPPER).size());
		SbomComponentRelink r = relink(p.org(), p.old().getUuid(), p.moved());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(overlayOf(LOWER).getRevision(), r.getOverlaySourceRevision());
		assertEquals(overlayOf(UPPER).getRevision(), r.getOverlayTargetRevision());
		assertEquals(0, relinkService.strandedFacts(p.org()).lostOverlayCount());
	}

	@Test
	public void aFirstAssessmentAfterANoneOutcomeIsCarried() {
		Pair p = firstRepointed(false, false);
		SbomComponentRelink before = relink(p.org(), p.old().getUuid(), p.moved());
		assertEquals(RelinkSupportOutcome.NONE, before.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.NONE, before.getOverlayOutcome());
		assertNull(before.getSupportSourceRevision());
		SbomComponentSupport first = personSupport(p.old());
		setSupplier(p.old().getUuid(), "Acme");

		repoint(p.org(), p.a2());

		assertEquals(first.getSupportData(), supportOf(p.moved()));
		assertEquals("Acme", overlayOf(UPPER).getRecordData().supplier());
		SbomComponentRelink r = relink(p.org(), p.old().getUuid(), p.moved());
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(first.getRevision(), r.getSupportSourceRevision());
	}

	@Test
	public void anEditOfTheNewRowIsKeptAndTheOldRowFactIsCountedOnceOrphaned() {
		Pair p = firstRepointed(true, true);
		SbomComponentRelink before = relink(p.org(), p.old().getUuid(), p.moved());
		SbomComponentSupport own = editSupport(p.moved(), "the new row assessed by a person");
		overlayService.setComponentOverlay(p.moved(), supplier("Own Co"), "own", random());
		editSupport(p.old().getUuid(), "the old row edited");
		setSupplier(p.old().getUuid(), "Acme Two");

		repoint(p.org(), p.a2());

		assertEquals(own.getSupportData(), supportOf(p.moved()));
		assertEquals("Own Co", overlayOf(UPPER).getRecordData().supplier());
		SbomComponentRelink r = relink(p.org(), p.old().getUuid(), p.moved());
		assertEquals(RelinkSupportOutcome.TARGET_HAD_SUPPORT, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.TARGET_HAD_MANUAL, r.getOverlayOutcome());
		assertEquals(before.getSupportSourceRevision(), r.getSupportSourceRevision());
		assertEquals(before.getOverlaySourceRevision(), r.getOverlaySourceRevision());
		assertEquals(1, warns("already has support", p.moved().toString()).size());

		// the last mapping has moved: the old row and its key are orphaned
		CanonicalRelinkService.StrandedFacts stranded = relinkService.strandedFacts(p.org());
		assertEquals(List.of(p.old().getUuid()), stranded.lostSupport());
		assertEquals(List.of(LOWER), stranded.lostOverlays());
	}

	@Test
	public void anEditOfTheOldRowAfterTheLastRepointIsCounted() {
		Pair p = firstRepointed(true, true);
		repoint(p.org(), p.a2());
		assertEquals(0, relinkService.strandedFacts(p.org()).lostSupportCount());
		assertEquals(0, relinkService.strandedFacts(p.org()).lostOverlayCount());

		editSupport(p.old().getUuid(), "edited after the last repoint");
		setSupplier(p.old().getUuid(), "Acme Two");

		CanonicalRelinkService.StrandedFacts stranded = relinkService.strandedFacts(p.org());
		assertEquals(1, stranded.lostSupportCount());
		assertEquals(1, stranded.lostOverlayCount());
		relinkService.reportStrandedFacts(p.org());
		assertEquals(1, warns("canonical re-link detector", p.org().toString(), p.old().getUuid().toString()).size());
	}

	@Test
	public void aHeldPairsOldRowEditIsNeitherCarriedNorCounted() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, STRIPPED);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(o, a1, old.getUuid(), DISTRO_EXACT);
		map(o, a2, old.getUuid(), DISTRO_EXACT);
		personSupport(old);
		repoint(o, a1);
		UUID moved = rowOf(o, DISTRO).getUuid();
		editSupport(old.getUuid(), "edited on a held pair");

		repoint(o, a2);

		assertNull(supportRow(moved));
		assertEquals(RelinkSupportOutcome.QUALIFIER_CHANGE_NOT_COPIED,
				relink(o, old.getUuid(), moved).getSupportOutcome());
		editSupport(old.getUuid(), "edited again after the last repoint");
		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
	}
}
