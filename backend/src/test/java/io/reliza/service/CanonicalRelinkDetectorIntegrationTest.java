/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;

/**
 * FDAW-266 3.1 items 5 and 6 (built as FDAW-275): the detector counts only what a repoint stranded, per
 * organisation, and the one-off run re-links rows stranded before the re-link existed. Section 4 child 1.
 */
public class CanonicalRelinkDetectorIntegrationTest extends CanonicalRelinkTestBase {

	@Test
	public void nothingIsCountedAfterACorrectReLinkAlsoOnceTheOldRowIsCollected() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		setSupplier(old.getUuid(), "Acme");
		SbomComponent supported = row(o, "pkg:npm/through@2.3.8");
		UUID a2 = UUID.randomUUID();
		map(o, a2, supported.getUuid(), "pkg:npm/Through@2.3.8");
		personSupport(supported);

		repoint(o, a1);
		repoint(o, a2);

		CanonicalRelinkService.StrandedFacts facts = relinkService.strandedFacts(o);
		assertEquals(0, facts.lostSupportCount());
		assertEquals(0, facts.lostOverlayCount());
		sbomComponentService.gcOrphanedComponents(100000);
		assertFalse(sbomComponentRepository.findById(old.getUuid()).isPresent(), "the old row without support is collected");
		assertTrue(sbomComponentRepository.findById(supported.getUuid()).isPresent(), "the GC clause keeps support");
		facts = relinkService.strandedFacts(o);
		assertEquals(0, facts.lostSupportCount());
		assertEquals(0, facts.lostOverlayCount());
	}

	/** A fact with no relink row and a mapped sibling without it, as a repoint before the re-link left it. */
	private SbomComponent stranded(UUID o) {
		SbomComponent old = row(o, LOWER);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");
		SbomComponent sibling = row(o, UPPER);
		map(o, UUID.randomUUID(), sibling.getUuid(), UPPER);
		return old;
	}

	@Test
	public void aStrandedSupportRowAndAStrandedOverlayAreCounted() {
		UUID o = org.getUuid();
		SbomComponent old = stranded(o);

		CanonicalRelinkService.StrandedFacts facts = relinkService.strandedFacts(o);

		assertEquals(List.of(old.getUuid()), facts.lostSupport());
		assertEquals(List.of(LOWER), facts.lostOverlays());
		relinkService.reportStrandedFacts(o);
		assertEquals(1, warns("canonical re-link detector: org " + o, "1 stranded support row(s)",
				old.getUuid().toString(), "1 stranded MANUAL overlay(s)", LOWER).size());
	}

	@Test
	public void anOrphanWithNoMappedSiblingIsNotCounted() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");

		CanonicalRelinkService.StrandedFacts facts = relinkService.strandedFacts(o);

		assertEquals(0, facts.lostSupportCount());
		assertEquals(0, facts.lostOverlayCount());
		relinkService.reportStrandedFacts(o);
		assertEquals(0, warns("canonical re-link detector: org " + o).size(), "no WARN for a zero count");
	}

	@Test
	public void aHeldQualifierChangeIsNotCounted() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, STRIPPED);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), DISTRO_EXACT);
		personSupport(old);
		setSupplier(old.getUuid(), "Alpine");

		repoint(o, a1);

		assertEquals(RelinkSupportOutcome.QUALIFIER_CHANGE_NOT_COPIED,
				relink(o, old.getUuid(), rowOf(o, DISTRO).getUuid()).getSupportOutcome());
		CanonicalRelinkService.StrandedFacts facts = relinkService.strandedFacts(o);
		assertEquals(0, facts.lostSupportCount());
		assertEquals(0, facts.lostOverlayCount());
	}

	@Test
	public void theOneOffRunPairsAnAlreadyRepointedRowAndCopiesAsALiveRepoint() {
		UUID o = org.getUuid();
		SbomComponent old = stranded(o);
		SbomComponentSupport source = supportRow(old.getUuid());
		UUID sibling = rowOf(o, UPPER).getUuid();

		CanonicalRelinkService.StrandedFacts after = relinkService.runOneOffRelink(o);

		assertEquals(source.getSupportData(), supportOf(sibling));
		assertEquals(1, supportAudits(sibling));
		assertEquals("canonical re-link from " + old.getUuid() + ", form 2", lastSupportAudit(sibling).getReason());
		assertEquals("Acme", overlayOf(UPPER).getRecordData().supplier());
		SbomComponentRelink r = relink(o, old.getUuid(), sibling);
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(source.getRevision(), r.getSupportSourceRevision());
		assertEquals(0, after.lostSupportCount());
		assertEquals(0, after.lostOverlayCount());

		relinkService.runOneOffRelink(o);
		assertEquals(1, supportAudits(sibling), "a second run writes nothing more");
		assertEquals(1, relinkCount(o, old.getUuid()));
	}

	@Test
	public void theOneOffRunHoldsAnOldRowItPairsWithTwoRows() {
		UUID o = org.getUuid();
		SbomComponent old = stranded(o);
		SbomComponent other = row(o, MIXED);
		map(o, UUID.randomUUID(), other.getUuid(), MIXED);

		relinkService.runOneOffRelink(o);

		for (String spelling : List.of(UPPER, MIXED)) {
			UUID target = rowOf(o, spelling).getUuid();
			assertEquals(RelinkSupportOutcome.CASE_SPLIT_NOT_COPIED, relink(o, old.getUuid(), target).getSupportOutcome());
			assertEquals(null, supportRow(target));
			assertEquals("Acme", overlayOf(spelling).getRecordData().supplier());
		}
		assertEquals(0, relinkService.strandedFacts(o).lostSupportCount());
	}

	/** FDAW-288 (FDAW-285 finding 1): an older null-revision generation does not strand a carried, unedited overlay. */
	@Test
	public void aCarriedOverlayIsNotCountedWhenAnOlderRelinkGenerationHasNullRevisions() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		setSupplier(old.getUuid(), "Acme");
		int revision = overlayOf(LOWER).getRevision();
		SbomComponent target = row(o, UPPER);
		map(o, UUID.randomUUID(), target.getUuid(), UPPER);
		UUID collected = UUID.randomUUID();
		insertRelink(o, collected, LOWER, target.getUuid());
		insertRelink(o, old.getUuid(), LOWER, target.getUuid());
		SbomComponentRelink carried = relink(o, old.getUuid(), target.getUuid());
		carried.setOverlayOutcome(RelinkOverlayOutcome.COPIED);
		carried.setOverlaySourceRevision(revision);
		relinkRepository.save(carried);
		assertEquals(RelinkOverlayOutcome.NONE, relink(o, collected, target.getUuid()).getOverlayOutcome());
		assertEquals(null, relink(o, collected, target.getUuid()).getOverlaySourceRevision());

		assertEquals(0, relinkService.strandedFacts(o).lostOverlayCount());

		setSupplier(old.getUuid(), "Acme Two");
		assertEquals(List.of(LOWER), relinkService.strandedFacts(o).lostOverlays(), "an edit after the last carry counts");
	}

	private void insertRelink(UUID o, UUID oldUuid, String oldCanonical, UUID newUuid) {
		new TransactionTemplate(transactionManager).executeWithoutResult(s -> relinkRepository.insertIfAbsent(
				UUID.randomUUID(), o, oldUuid, oldCanonical, newUuid, UPPER, 2, ZonedDateTime.now()));
	}
}
