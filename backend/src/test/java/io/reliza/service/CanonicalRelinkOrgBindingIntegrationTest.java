/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;
import io.reliza.service.SbomComponentService.RelinkSupportCopy;
import io.reliza.service.SbomComponentService.RelinkSupportCopyResult;

/**
 * FDAW-266 3.1 item 3a (built as FDAW-275): every relink read and write is bound to one organisation; support rows
 * are read by their unique key and compared, and a row of another organisation ends the pair's support decision as
 * ORG_MISMATCH_NOT_COPIED while the repoint commits. Section 4 child 1, rounds 5 (F-14) and 6 (F-15); these hold
 * the threat model's child 1 mitigations.
 */
public class CanonicalRelinkOrgBindingIntegrationTest extends CanonicalRelinkTestBase {

	static final String FOO = "pkg:npm/foo@1";
	static final String FOO_UPPER = "pkg:npm/Foo@1";

	/** F-14: the one-off run of A never pairs B's row, and writes nothing in B. */
	@Test
	public void theOneOffRunOfOneOrganisationWritesNothingInAnother() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent orphan = row(a, FOO);
		SbomComponentSupport support = personSupport(orphan);
		setSupplier(orphan.getUuid(), "Acme");
		SbomComponent bRow = row(b, FOO_UPPER);
		map(b, UUID.randomUUID(), bRow.getUuid(), FOO_UPPER);

		relinkService.runOneOffRelink(a);
		relinkService.runOneOffRelink(b);
		// and the run's pairing itself, for the old row, reads candidates of A only
		assertEquals(0, relinkService.relinkOrphan(a, orphan.getUuid()).size());

		assertNull(supportRow(bRow.getUuid()));
		assertEquals(0, supportAudits(bRow.getUuid()));
		assertFalse(overlayRepository.findByOrgAndCanonicalPurlAndProvenance(b, FOO_UPPER, OverlayProvenance.MANUAL)
				.isPresent());
		assertEquals(0, overlayAudits(b, FOO_UPPER));
		assertEquals(0, relinkRowsOf(b));
		assertEquals(0, relinkRowsOf(a));
		assertEquals(support.getSupportData(), supportOf(orphan.getUuid()));
		assertEquals(support.getRevision(), supportRow(orphan.getUuid()).getRevision());
		// item 5 (i) needs a mapped row of A; A has none, so nothing is counted for A (see the coder note)
		assertEquals(0, relinkService.strandedFacts(a).lostSupportCount());
		assertEquals(0, relinkService.strandedFacts(b).lostSupportCount());
		assertEquals(0, relinkService.strandedFacts(b).lostOverlayCount());
	}

	/** F-14 control: the same with the mapped row in A pairs and copies as a live repoint. */
	@Test
	public void theOneOffRunPairsAMappedRowOfItsOwnOrganisation() {
		UUID a = org.getUuid();
		SbomComponent orphan = row(a, FOO);
		SbomComponentSupport support = personSupport(orphan);
		setSupplier(orphan.getUuid(), "Acme");
		SbomComponent mapped = row(a, FOO_UPPER);
		map(a, UUID.randomUUID(), mapped.getUuid(), FOO_UPPER);
		assertEquals(1, relinkService.strandedFacts(a).lostSupportCount());

		relinkService.runOneOffRelink(a);

		assertEquals(support.getSupportData(), supportOf(mapped.getUuid()));
		assertEquals("Acme", overlayOf(FOO_UPPER).getRecordData().supplier());
		SbomComponentRelink r = relink(a, orphan.getUuid(), mapped.getUuid());
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(0, relinkService.strandedFacts(a).lostSupportCount());
		assertEquals(0, relinkService.strandedFacts(a).lostOverlayCount());
	}

	/** F-14: the support copy write refuses a target of another org, and a source stamped another org. */
	@Test
	public void theSupportCopyWriteRefusesAcrossOrganisations() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent sourceRow = row(a, FOO);
		SbomComponentSupport source = personSupport(sourceRow);
		SbomComponent targetOfB = row(b, FOO_UPPER);
		SbomComponent targetOfA = row(a, FOO_UPPER);
		SbomComponent strayRow = row(a, "pkg:npm/bar@1");
		SbomComponentSupport stray = storeSupport(strayRow.getUuid(), b, "pkg:npm/bar@1", personData("of B"));

		RelinkSupportCopy crossTarget = copy(a, source, targetOfB);
		RelinkSupportCopy crossSource = copy(a, stray, targetOfA);

		assertEquals(RelinkSupportCopyResult.ORGANISATION_MISMATCH, crossTarget.result());
		assertEquals(RelinkSupportCopyResult.ORGANISATION_MISMATCH, crossSource.result());
		assertNull(supportRow(targetOfB.getUuid()));
		assertNull(supportRow(targetOfA.getUuid()));
		assertEquals(0, supportAudits(targetOfB.getUuid()));
		assertEquals(0, supportAudits(targetOfA.getUuid()));
		assertEquals(1, warns("organisation mismatch", targetOfB.getUuid().toString()).size());
		assertEquals(1, warns("organisation mismatch", targetOfA.getUuid().toString(), b.toString()).size());
	}

	private RelinkSupportCopy copy(UUID org, SbomComponentSupport source, SbomComponent target) {
		return new TransactionTemplate(transactionManager).execute(s ->
				sbomComponentService.copySupportForRelink(org, source, target, null, "test"));
	}

	/** F-14: a mapping of A that names B's row is moved, but no pair is admitted and nothing is copied. */
	@Test
	public void aMappingThatNamesAnotherOrganisationsRowAdmitsNoPair() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent bRow = row(b, FOO);
		SbomComponentSupport bSupport = personSupport(bRow);
		overlayService.setComponentOverlay(bRow.getUuid(), supplier("B Co"), "b", random());
		int bOverlayRevision = overlayRepository.findByOrgAndCanonicalPurlAndProvenance(b, FOO, OverlayProvenance.MANUAL)
				.orElseThrow().getRevision();
		UUID artifactOfA = UUID.randomUUID();
		ArtifactSbomComponent stray = map(a, artifactOfA, bRow.getUuid(), FOO_UPPER);

		repoint(a, artifactOfA);

		SbomComponent aRow = rowOf(a, FOO_UPPER);
		assertEquals(aRow.getUuid(), mappedTo(stray), "the mapping move is today's behaviour");
		assertNull(supportRow(aRow.getUuid()));
		assertFalse(overlayRepository.findByOrgAndCanonicalPurlAndProvenance(a, FOO_UPPER, OverlayProvenance.MANUAL)
				.isPresent());
		assertEquals(0, relinkRowsOf(a));
		assertEquals(0, relinkRowsOf(b));
		assertEquals(bSupport.getSupportData(), supportOf(bRow.getUuid()));
		assertEquals(bSupport.getRevision(), supportRow(bRow.getUuid()).getRevision());
		assertEquals(bOverlayRevision, overlayRepository.findByOrgAndCanonicalPurlAndProvenance(b, FOO,
				OverlayProvenance.MANUAL).orElseThrow().getRevision());
		assertEquals(1, warns("canonical re-link refused", bRow.getUuid().toString(), a.toString(), b.toString())
				.size());
	}

	/** F-14: B's relink row and mapping of the same canonical text neither hide nor count A's stranded overlay. */
	@Test
	public void theDetectorReadsEachOrganisationOnItsOwn() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent aOld = row(a, FOO);
		setSupplier(aOld.getUuid(), "Acme");
		int aRevision = overlayOf(FOO).getRevision();
		SbomComponent aMapped = row(a, FOO_UPPER);
		map(a, UUID.randomUUID(), aMapped.getUuid(), FOO_UPPER);
		SbomComponent bFoo = row(b, FOO);
		map(b, UUID.randomUUID(), bFoo.getUuid(), FOO);
		SbomComponent bNew = row(b, FOO_UPPER);
		new TransactionTemplate(transactionManager).executeWithoutResult(s -> relinkRepository.insertIfAbsent(
				UUID.randomUUID(), b, bFoo.getUuid(), FOO, bNew.getUuid(), FOO_UPPER, 2, ZonedDateTime.now()));
		SbomComponentRelink bRelink = relink(b, bFoo.getUuid(), bNew.getUuid());
		bRelink.setOverlaySourceRevision(aRevision);
		relinkRepository.save(bRelink);

		assertEquals(1, relinkService.strandedFacts(a).lostOverlayCount());
		assertEquals(0, relinkService.strandedFacts(b).lostOverlayCount());
		assertEquals(0, relinkService.strandedFacts(b).lostSupportCount());
	}

	/** F-15: the new row holds a support row stamped B; the repoint commits and records the mismatch. */
	@Test
	public void aTargetSupportRowOfAnotherOrganisationIsLeftAndTheRepointCommits() {
		targetSupportRowOf(testInitializer.obtainOrganization().getUuid());
	}

	/** F-15 control: the same row stamped A is the TARGET_HAD_SUPPORT case. */
	@Test
	public void aTargetSupportRowOfTheSameOrganisationIsTargetHadSupport() {
		targetSupportRowOf(org.getUuid());
	}

	private void targetSupportRowOf(UUID stamp) {
		UUID a = org.getUuid();
		boolean mismatch = !stamp.equals(a);
		SbomComponent old = row(a, LOWER);
		SbomComponent target = row(a, UPPER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		ArtifactSbomComponent m1 = map(a, a1, old.getUuid(), UPPER);
		map(a, a2, old.getUuid(), UPPER);
		canonicalMap(a, a1);
		canonicalMap(a, a2);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");
		SbomComponentSupport stamped = storeSupport(target.getUuid(), stamp, UPPER, personData("stamped"));

		verify(a, a1);

		assertEquals(target.getUuid(), mappedTo(m1), "the mappings move");
		SbomComponentRelink r = relink(a, old.getUuid(), target.getUuid());
		assertEquals(mismatch ? RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED : RelinkSupportOutcome.TARGET_HAD_SUPPORT,
				r.getSupportOutcome());
		if (mismatch) {
			assertNull(r.getSupportSourceRevision());
			assertNull(r.getSupportTargetRevision());
			assertEquals(1, warns("support row of org " + stamp, target.getUuid().toString(), a.toString()).size());
		}
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals("Acme", overlayOf(UPPER).getRecordData().supplier());
		SbomComponentSupport after = supportRow(target.getUuid());
		assertEquals(stamped.getSupportData(), after.getSupportData());
		assertEquals(stamped.getRevision(), after.getRevision());
		assertEquals(stamp, after.getOrg());
		assertEquals(0, supportAudits(target.getUuid()));
		assertNull(flowControl(a1, "canonicalFormFailureCount"), "no retry delay");

		editSupport(old.getUuid(), "edited");
		verify(a, a2);
		verify(a, a1);

		assertEquals(mismatch ? RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED : RelinkSupportOutcome.TARGET_HAD_SUPPORT,
				relink(a, old.getUuid(), target.getUuid()).getSupportOutcome());
		assertEquals(stamped.getSupportData(), supportOf(target.getUuid()));
		assertEquals(0, supportAudits(target.getUuid()));
		assertNull(flowControl(a2, "canonicalFormFailureCount"));
		assertNull(flowControl(a1, "canonicalFormFailureCount"));
	}

	/** F-15: the old row's support row is stamped B; nothing is written, and a later re-check writes nothing. */
	@Test
	public void aSourceSupportRowOfAnotherOrganisationIsNeverCopied() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent old = row(a, LOWER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(a, a1, old.getUuid(), UPPER);
		map(a, a2, old.getUuid(), UPPER);
		storeSupport(old.getUuid(), b, LOWER, personData("of B"));

		repoint(a, a1);

		UUID moved = rowOf(a, UPPER).getUuid();
		assertNull(supportRow(moved));
		SbomComponentRelink r = relink(a, old.getUuid(), moved);
		assertEquals(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED, r.getSupportOutcome());
		assertNull(r.getSupportSourceRevision());
		assertEquals(1, warns("support row of org " + b, old.getUuid().toString()).size());

		editSupport(old.getUuid(), "edited");
		repoint(a, a2);

		assertNull(supportRow(moved));
		assertEquals(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED, relink(a, old.getUuid(), moved).getSupportOutcome());
	}

	/** F-15: after a copy the new row's support row is replaced by one stamped B; the re-check writes nothing. */
	@Test
	public void aTargetRowOfAnotherOrganisationAppearingAfterACopyStopsTheReCheck() {
		UUID a = org.getUuid();
		UUID b = testInitializer.obtainOrganization().getUuid();
		SbomComponent old = row(a, LOWER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(a, a1, old.getUuid(), UPPER);
		map(a, a2, old.getUuid(), UPPER);
		personSupport(old);
		repoint(a, a1);
		UUID moved = rowOf(a, UPPER).getUuid();
		SbomComponentRelink before = relink(a, old.getUuid(), moved);
		jdbc.update("UPDATE rearm.sbom_component_support SET org = ? WHERE sbom_component_uuid = ?", b, moved);
		Optional<SbomComponentSupport> replaced = supportRowRepository.findBySbomComponentUuid(moved);
		int audits = supportAudits(moved);
		editSupport(old.getUuid(), "edited after the copy");

		repoint(a, a2);

		SbomComponentRelink r = relink(a, old.getUuid(), moved);
		assertEquals(RelinkSupportOutcome.ORG_MISMATCH_NOT_COPIED, r.getSupportOutcome());
		assertEquals(before.getSupportSourceRevision(), r.getSupportSourceRevision());
		assertEquals(before.getSupportTargetRevision(), r.getSupportTargetRevision());
		assertEquals(replaced.orElseThrow().getSupportData(), supportOf(moved));
		assertEquals(replaced.orElseThrow().getRevision(), supportRow(moved).getRevision());
		assertEquals(audits, supportAudits(moved));
		assertEquals(a2, artifactSbomComponentRepository.findByOrgAndCanonicalArtifactUuid(a, a2).get(0)
				.getCanonicalArtifactUuid());
		assertEquals(moved, artifactSbomComponentRepository.findByOrgAndCanonicalArtifactUuid(a, a2).get(0)
				.getSbomComponentUuid(), "the repoint committed");
	}
}
