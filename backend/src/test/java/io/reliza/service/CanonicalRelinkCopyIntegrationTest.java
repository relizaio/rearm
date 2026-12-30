/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.reliza.model.OverlayKind;
import java.time.ZonedDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.ComponentClassification;
import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.RelinkOverlayOutcome;
import io.reliza.model.RelinkSupportOutcome;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayAudit;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentRelink;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomComponentSupportAudit;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;

/**
 * FDAW-266 3.1 item 4 (built as FDAW-275): the first meeting of a pair copies a person's support and the MANUAL
 * overlay as stored, records one relink row, and leaves rule-owned support and splits to the rule pass and to the
 * parked decision. Section 4 child 1, the first paragraph and F-12.
 */
public class CanonicalRelinkCopyIntegrationTest extends CanonicalRelinkTestBase {

	@Test
	public void aCaseOnlyPairCopiesSupportAndOverlayWithOneAuditRowEachAndOneRelinkRow() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		ArtifactSbomComponent m = map(o, a1, old.getUuid(), UPPER);
		SupportData withdrawn = new SupportData(LevelOfSupport.NO_LONGER_MAINTAINED, SupportState.WITHDRAWN,
				SupportParty.THIRD_PARTY, SupportSource.MANUAL, AT, UUID.randomUUID(), "retracted", Map.of());
		SbomComponentSupport source = storeSupport(old.getUuid(), o, LOWER, withdrawn);
		setSupplier(old.getUuid(), "Acme");

		assertEquals(1, repoint(o, a1));

		SbomComponent moved = rowOf(o, UPPER);
		assertEquals(moved.getUuid(), mappedTo(m));
		SbomComponentSupport copy = supportRow(moved.getUuid());
		assertEquals(withdrawn, copy.getSupportData(), "stored unchanged, the WITHDRAWN state kept");
		assertEquals(o, copy.getOrg());
		assertEquals(UPPER, copy.getCanonicalPurl());
		assertEquals(withdrawn, supportOf(old.getUuid()), "the old row's support is not changed");
		List<SbomComponentSupportAudit> audits = supportAudit(moved.getUuid());
		assertEquals(1, audits.size());
		assertNull(audits.get(0).getAssertedBy());
		assertEquals("canonical re-link from " + old.getUuid() + ", form 2", audits.get(0).getReason());

		assertEquals(overlayOf(LOWER).getRecordData(), overlayOf(UPPER).getRecordData());
		assertEquals(1, auditOf(UPPER).size());
		SbomComponentOverlayAudit overlayAudit = lastAudit(UPPER);
		assertNull(overlayAudit.getAssertedBy());
		assertNull(overlayAudit.getBulkAct());
		assertEquals("canonical re-link from " + old.getUuid() + ", form 2", overlayAudit.getReason());

		assertEquals(1, relinkCount(o, old.getUuid()));
		SbomComponentRelink r = relink(o, old.getUuid(), moved.getUuid());
		assertEquals(RelinkSupportOutcome.COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(source.getRevision(), r.getSupportSourceRevision());
		assertEquals(copy.getRevision(), r.getSupportTargetRevision());
		assertEquals(overlayOf(LOWER).getRevision(), r.getOverlaySourceRevision());
		assertEquals(overlayOf(UPPER).getRevision(), r.getOverlayTargetRevision());
		assertEquals(LOWER, r.getOldCanonicalPurl());
		assertEquals(UPPER, r.getNewCanonicalPurl());
		assertEquals(2, r.getCanonicalFormVersion());
	}

	@Test
	public void aSecondArtifactOfThePairWritesNoSecondCopyAndKeepsAnEditOfTheNewRow() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		UUID a2 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		map(o, a2, old.getUuid(), UPPER);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");
		repoint(o, a1);
		UUID moved = rowOf(o, UPPER).getUuid();
		SbomComponentSupport edited = editSupport(moved, "reassessed on the new identity");

		assertEquals(1, repoint(o, a2));

		assertEquals(edited.getSupportData(), supportOf(moved));
		assertEquals(edited.getRevision(), supportRow(moved).getRevision());
		assertEquals(1, supportAudits(moved), "only the first copy's audit row");
		assertEquals(1, auditOf(UPPER).size());
		assertEquals(1, relinkCount(o, old.getUuid()));
		assertEquals(RelinkSupportOutcome.COPIED, relink(o, old.getUuid(), moved).getSupportOutcome());
	}

	@Test
	public void aNewRowThatAlreadyHasSupportKeepsIt() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		SbomComponent target = row(o, UPPER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		personSupport(old);
		SbomComponentSupport own = storeSupport(target.getUuid(), o, UPPER, personData("assessed on its own"));
		setSupplier(old.getUuid(), "Acme");

		repoint(o, a1);

		assertEquals(own.getSupportData(), supportOf(target.getUuid()));
		assertEquals(own.getRevision(), supportRow(target.getUuid()).getRevision());
		assertEquals(0, supportAudits(target.getUuid()));
		SbomComponentRelink r = relink(o, old.getUuid(), target.getUuid());
		assertEquals(RelinkSupportOutcome.TARGET_HAD_SUPPORT, r.getSupportOutcome());
		assertNull(r.getSupportTargetRevision());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
		assertEquals(1, warns("already has support", target.getUuid().toString(), old.getUuid().toString()).size());
	}

	@Test
	public void ruleOwnedSupportIsNotCopiedAndTheRulePassWritesTheNewKey() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		SbomOverlayRule rule = supportRule("npm maintained", typeMatcher("npm"),
				level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		pass(LOWER);
		assertTrue(SupportData.ruleOwned(supportOf(old.getUuid())));
		int version = reloaded(rule).getVersion();

		assertEquals(1, repoint(o, a1));

		UUID moved = rowOf(o, UPPER).getUuid();
		assertEquals(RelinkSupportOutcome.RULE_OWNED_LEFT, relink(o, old.getUuid(), moved).getSupportOutcome());
		SupportData written = supportOf(moved);
		assertNotNull(written, "the rule pass after the commit wrote the new key's support");
		assertEquals(SupportSource.RULE, written.assessmentSource());
		assertEquals(rule.getUuid(), written.rule().rule());
		assertTrue(supportAudit(moved).stream().noneMatch(a -> a.getReason().startsWith("canonical re-link")));
		assertEquals(version, reloaded(rule).getVersion(), "no rule saved during the test");
	}

	@Test
	public void supplierAndClassificationRulesGiveTheNewKeyItsRuleOverlayRow() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		SbomOverlayRule supplierRule = supplierRule("npm supplier", 0, typeMatcher("npm"), "RuleCo");
		SbomOverlayRule classRule = ruleService.create(o, "npm runtime", OverlayRuleField.CLASSIFICATION, 1,
				typeMatcher("npm"), OverlayRuleValue.classification(ComponentClassification.RUNTIME), random());
		int v1 = reloaded(supplierRule).getVersion();
		int v2 = reloaded(classRule).getVersion();
		assertNull(ruleRowOf(UPPER));

		repoint(o, a1);

		SbomComponentOverlay ruleRow = ruleRowOf(UPPER);
		assertNotNull(ruleRow, "the rule pass after the repoint wrote the new key's RULE row");
		assertEquals(OverlayProvenance.RULE, ruleRow.getProvenance());
		assertEquals("RuleCo", ruleRow.getRecordData().supplier());
		assertEquals(ComponentClassification.RUNTIME, ruleRow.getRecordData().classification());
		assertEquals(v1, reloaded(supplierRule).getVersion());
		assertEquals(v2, reloaded(classRule).getVersion());
	}

	@Test
	public void aQualifierChangeCopiesTheOverlayButNoSupport() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, STRIPPED);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), DISTRO_EXACT);
		personSupport(old);
		setSupplier(old.getUuid(), "Alpine");

		assertEquals(1, repoint(o, a1));

		UUID moved = rowOf(o, DISTRO).getUuid();
		assertNull(supportRow(moved));
		assertEquals(0, supportAudits(moved));
		assertEquals("Alpine", overlayOf(DISTRO).getRecordData().supplier());
		SbomComponentRelink r = relink(o, old.getUuid(), moved);
		assertEquals(RelinkSupportOutcome.QUALIFIER_CHANGE_NOT_COPIED, r.getSupportOutcome());
		assertEquals(RelinkOverlayOutcome.COPIED, r.getOverlayOutcome());
	}

	/** F-12: every stored field of both facts is the old row's; a row today's invariant refuses is copied as stored. */
	@Test
	public void theCopiesKeepEveryStoredFieldOfTheOldRows() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		UUID alice = random();
		UUID bob = random();
		UUID act = random();
		Map<SupportMilestoneType, SupportMilestoneFact> milestones = new EnumMap<>(SupportMilestoneType.class);
		milestones.put(SupportMilestoneType.END_OF_SUPPORT,
				new SupportMilestoneFact("2030-01-01", SupportSource.MANUAL, "2026-01-01T00:00:00Z", alice, "n1"));
		milestones.put(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT,
				new SupportMilestoneFact("2029-01-01", SupportSource.MANUAL, "2026-02-01T00:00:00Z", bob, null));
		Map<JustifiedUnknownField, JustifiedUnknown> unknowns = Map.of(JustifiedUnknownField.END_OF_SUPPORT,
				new JustifiedUnknown(JustifiedUnknownReason.COMMUNITY_PROJECT, "community", act, bob, AT));
		OverlayRuleRef ref = new OverlayRuleRef(OverlayRuleField.SUPPORT, random(), 3, "an old rule");
		// ABANDONED without a justification: today's request path refuses it, the stored row is copied as is
		SupportData stored = new SupportData(LevelOfSupport.ABANDONED, SupportState.ATTESTED, SupportParty.THIRD_PARTY,
				SupportSource.RULE, "2025-12-01T00:00:00Z", alice, null, milestones, unknowns, act, ref);
		storeSupport(old.getUuid(), o, LOWER, stored);
		assertFalse(SupportData.ruleOwned(stored));
		SbomComponentOverlayData overlayData = new SbomComponentOverlayData("Acme", "MIT", null, null, null, null,
				alice, "2025-11-01T00:00:00Z", act, null, null, ComponentClassification.DEV);
		SbomComponentOverlay overlay = new SbomComponentOverlay();
		overlay.setOrg(o);
		overlay.setCanonicalPurl(LOWER);
		overlay.setKind(OverlayKind.COMPONENT);
		overlay.setRevision(7);
		overlay.setRecordData(overlayData);
		overlayRepository.save(overlay);

		repoint(o, a1);

		UUID moved = rowOf(o, UPPER).getUuid();
		SupportData copied = supportOf(moved);
		assertEquals(stored, copied);
		assertEquals(alice, copied.assertedBy());
		assertEquals("2025-12-01T00:00:00Z", copied.assessedAt());
		assertEquals(SupportSource.RULE, copied.assessmentSource());
		assertEquals(alice, copied.milestones().get(SupportMilestoneType.END_OF_SUPPORT).assertedBy());
		assertEquals(bob, copied.milestones().get(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT).assertedBy());
		assertEquals("2026-02-01T00:00:00Z",
				copied.milestones().get(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT).lastAssessed());
		assertEquals(act, copied.endOfSupportUnknown().bulkAct());
		assertEquals(bob, copied.endOfSupportUnknown().assertedBy());
		assertEquals(act, copied.bulkAct());
		assertEquals(ref, copied.rule());
		assertNull(lastSupportAudit(moved).getAssertedBy());
		assertEquals("canonical re-link from " + old.getUuid() + ", form 2", lastSupportAudit(moved).getReason());

		SbomComponentOverlay newOverlay = overlayOf(UPPER);
		assertEquals(overlayData, newOverlay.getRecordData());
		assertEquals(1, newOverlay.getRevision(), "the new key's audit maximum (none) plus one");
		assertNull(lastAudit(UPPER).getAssertedBy());
		assertNull(lastAudit(UPPER).getBulkAct());
		SbomComponentRelink r = relink(o, old.getUuid(), moved);
		assertEquals(7, r.getOverlaySourceRevision());
		assertEquals(1, r.getOverlayTargetRevision());
	}

	/** R-2: the re-link writes audit rows, so a package draft over the new key reads its facts as moved. */
	@Test
	public void aRelinkMovesTheDraftFingerprintLinesOfTheNewKey() {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		UUID a1 = UUID.randomUUID();
		map(o, a1, old.getUuid(), UPPER);
		personSupport(old);
		setSupplier(old.getUuid(), "Acme");
		ZonedDateTime builtAt = ZonedDateTime.now();
		List<String> before = overlayService.fingerprintLines(o, List.of(UPPER), Map.of());

		repoint(o, a1);

		UUID moved = rowOf(o, UPPER).getUuid();
		assertFalse(before.equals(overlayService.fingerprintLines(o, List.of(UPPER), Map.of())));
		assertEquals(1, overlayService.countAuditSince(o, List.of(UPPER), Map.of(), builtAt));
		assertTrue(supportAudit(moved).stream().allMatch(a -> a.getAssertedDate().isAfter(builtAt)));
		assertEquals(1, supportAudits(moved));
	}

	/**
	 * F-12: a person's first attestation of the new row, committed while the repoint's copy waits on it, rolls the
	 * repoint back (the sweep's backoff takes the canonical); the retry records TARGET_HAD_SUPPORT and commits.
	 */
	@Test
	public void aFirstAttestationRacingTheCopyRollsTheRepointBackAndTheRetryRecordsTargetHadSupport() throws Exception {
		UUID o = org.getUuid();
		SbomComponent old = row(o, LOWER);
		SbomComponent target = row(o, UPPER);
		UUID a1 = UUID.randomUUID();
		ArtifactSbomComponent m = map(o, a1, old.getUuid(), UPPER);
		canonicalMap(o, a1);
		personSupport(old);
		CountDownLatch inserted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<?> person = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
				storeSupport(target.getUuid(), o, UPPER, personData("first attestation"));
				// a query flushes the insert, so the row is in the database, uncommitted
				supportRowRepository.findBySbomComponentUuid(target.getUuid()).orElseThrow();
				inserted.countDown();
				try {
					release.await(30, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(inserted.await(30, TimeUnit.SECONDS));
			ExecutorService sweep = Executors.newSingleThreadExecutor();
			try {
				Future<?> tick = sweep.submit(() -> verify(o, a1));
				waitForALockWait();
				release.countDown();
				person.get(30, TimeUnit.SECONDS);
				tick.get(60, TimeUnit.SECONDS);
			} finally {
				sweep.shutdownNow();
			}
		} finally {
			release.countDown();
			pool.shutdownNow();
		}

		assertEquals(old.getUuid(), mappedTo(m), "the repoint rolled back");
		assertNull(relink(o, old.getUuid(), target.getUuid()));
		assertEquals("1", flowControl(a1, "canonicalFormFailureCount"), "the sweep's backoff took the canonical");
		assertEquals("first attestation", supportOf(target.getUuid()).justification());

		assertEquals(1, repoint(o, a1));

		assertEquals(target.getUuid(), mappedTo(m));
		assertEquals(RelinkSupportOutcome.TARGET_HAD_SUPPORT,
				relink(o, old.getUuid(), target.getUuid()).getSupportOutcome());
		assertEquals("first attestation", supportOf(target.getUuid()).justification());
	}

	/** Waits until a backend of this database waits on a lock (the copy's flush on the person's uncommitted row). */
	private void waitForALockWait() throws InterruptedException {
		for (int i = 0; i < 200; i++) {
			Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity"
					+ " WHERE datname = current_database() AND wait_event_type = 'Lock'", Integer.class);
			if (null != waiting && waiting > 0) return;
			Thread.sleep(50);
		}
		throw new AssertionError("the repoint never waited on the person's row");
	}
}
