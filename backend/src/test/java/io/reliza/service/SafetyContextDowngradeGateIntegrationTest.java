/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.dto.ImportSummary;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;

/**
 * SAFE-2: the downgrade gate compares an uploaded level with what the release shows at its scope
 * or broader, with what it shows carried from another version, and with the latest level of the
 * package line, at import and again at accept, under the package line lock.
 */
class SafetyContextDowngradeGateIntegrationTest extends SafetyContextImportTestBase {

	private static final String COMMENT_NEEDED =
		"Accepting a level lower than, or not comparable with, the current one needs a comment";

	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private SafetyContextRecordRepository recordRepository;

	/** This test's PENDING proposals (its component is random), so a shared organization does not leak in. */
	private List<SafetyContextProposalData> pendingHere() {
		return pending().stream().filter(p -> component.equals(p.getReleaseComponent())).toList();
	}

	private SafetyContextProposalData onlyPending() {
		List<SafetyContextProposalData> p = pendingHere();
		assertEquals(1, p.size(), p.toString());
		return p.get(0);
	}

	private SafetyContextRecordData activePump() {
		return active().stream().filter(r -> PUMP.equals(r.getComponentPurl())).findFirst().orElseThrow();
	}

	private long activeCount() {
		return service.listRecordsForScopeTarget(org, AnalysisScope.COMPONENT.name(), component, false, 500, 0).size()
			+ service.listRecordsForScopeTarget(org, AnalysisScope.ORG.name(), org, false, 500, 0).size();
	}

	private static void assertCommentNeeded(ThrowingSupplier<?> accept) {
		RelizaException e = assertThrows(RelizaException.class, accept::get);
		assertEquals(COMMENT_NEEDED, e.getMessage());
	}

	@Test
	void componentOverOrgStages() throws Exception {
		// With Finding Analysis write at the org (SAFE-5), an ORG-scope SELF level takes effect directly.
		ImportSummary orgUpload = uploadAt(rd, AnalysisScope.ORG, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, orgUpload.getProposalsAutoAccepted());
		SafetyContextRecordData orgC = service.listRecordsForScopeTarget(org, AnalysisScope.ORG.name(), org, false, 10, 0).get(0);
		long before = activeCount();

		ImportSummary s = uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, s.getProposalsCreated());
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, p.getComparedWith());
		assertEquals(orgC.getUuid(), p.getComparedRecordUuid());
		assertEquals(before, activeCount(), "no new ACTIVE row");
	}

	@Test
	void branchOverComponentStagesEvenWithWritePermission() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);

		uploadAt(rd, AnalysisScope.BRANCH, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, ImportAuthority.NONE, uploader);
		SafetyContextProposalData byUploader = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, byUploader.getLevelChange());
		assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, byUploader.getGateRule(),
			"no write permission: the authority rule (SAFE-5) staged it first");

		// A credential holding Finding Analysis write at the target (SAFE-5's authority object, as the
		// design's c1 asks once SAFE-1/SAFE-5 has landed).
		uploadAt(rd, AnalysisScope.BRANCH, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, HOLDS_FAW, reviewer);
		SafetyContextProposalData byHolder = pendingHere().stream().filter(p -> !p.getUuid().equals(byUploader.getUuid()))
			.findFirst().orElseThrow();
		assertEquals(LevelChange.DOWNGRADE, byHolder.getLevelChange());
		assertEquals(GateRule.DOWNGRADE, byHolder.getGateRule(), "holding write does not bypass the downgrade gate");
		assertEquals(ProposalStatus.PENDING, byHolder.getStatus());
	}

	@Test
	void nextVersionLowerStagesAndSameAutoAccepts() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = activePump();
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		ImportSummary lower = uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, lower.getProposalsCreated());
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());

		ImportSummary same = uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, same.getProposalsAutoAccepted());
		SafetyContextRecordData next = service.recordsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 100, 0).stream().filter(r -> PUMP_NEXT.equals(r.getComponentPurl())).findFirst().orElseThrow();
		assertEquals(LevelChange.UNCHANGED, next.getLevelChange());
	}

	@Test
	void nextVersionAtReleaseScopeComparesWithThePreviousRelease() throws Exception {
		uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = service.listRecordsForScopeTarget(org, AnalysisScope.RELEASE.name(), release, false, 10, 0).get(0);
		assertEquals(component, c.getReleaseComponent(), "the record carries its release's component");
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		uploadAt(rd2, AnalysisScope.RELEASE, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.LATEST_FOR_PACKAGE, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		assertEquals(component, p.getReleaseComponent());
	}

	@Test
	void anotherComponentIsNotTheLine() throws Exception {
		ReleaseData other = release(UUID.randomUUID(), UUID.randomUUID(), PUMP);
		uploadAt(other, AnalysisScope.RELEASE, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		rd = release(branch, PUMP_NEXT);
		release = rd.getUuid();
		ImportSummary s = uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, s.getProposalsAutoAccepted());
		SafetyContextRecordData b = service.listRecordsForScopeTarget(org, AnalysisScope.COMPONENT.name(), component, false, 10, 0).get(0);
		assertEquals(LevelChange.NEW, b.getLevelChange());
	}

	@Test
	void acceptRechecksAtDecisionTime() throws Exception {
		uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-b"), null, uploader);
		SafetyContextProposalData staged = onlyPending();
		assertEquals(LevelChange.NEW, staged.getLevelChange());
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = service.listRecordsForScopeTarget(org, AnalysisScope.COMPONENT.name(), component, false, 10, 0).get(0);

		assertCommentNeeded(() -> service.accept(staged.getUuid(), null, null, reviewer));
		SafetyContextProposalData accepted = service.accept(staged.getUuid(), null, "accepted against the component C", reviewer);
		assertEquals(LevelChange.DOWNGRADE, accepted.getLevelChange());
		assertEquals(c.getUuid(), accepted.getComparedRecordUuid());
		assertEquals(ComparedWith.SHOWN_ON_RELEASE, accepted.getComparedWith());
		SafetyContextRecordData record = service.getRecord(accepted.getAcceptedRecordUuid()).orElseThrow();
		assertEquals(LevelChange.DOWNGRADE, record.getLevelChange());
		assertEquals(c.getUuid(), record.getComparedRecordUuid());
		assertEquals(AcceptedVia.MANUAL, record.getAcceptedVia());
	}

	@Test
	void acceptRechecksTheNextVersion() throws Exception {
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), null, uploader);
		SafetyContextProposalData staged = onlyPending();
		assertEquals(LevelChange.NEW, staged.getLevelChange());
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		assertCommentNeeded(() -> service.accept(staged.getUuid(), null, null, reviewer));
	}

	/** A Class C proposal for the pump at COMPONENT scope of {@code on}, as upsertActive takes it. */
	private SafetyContextProposalData classC(ReleaseData on) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(component);
		d.setComponentPurl(PUMP);
		d.setSchemeKey("IEC-62304");
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId("asset-pump");
		d.setLevelRaw("class-c");
		d.setLevelNormalized("Class C");
		d.setLevelRank(2);
		d.setReleaseUuid(on.getUuid());
		d.setReleaseComponent(component);
		d.setSourceAssertionHash("lock-test");
		d.setSourceDocumentHash("lock-test");
		return d;
	}

	/**
	 * Thread A holds the line lock in its own transaction; {@code b} must wait for it, then see the
	 * Class C that A commits. Returns A's record and B's result.
	 */
	private <T> T heldWhile(ThrowingSupplier<T> b, SafetyContextRecordData[] committed) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try {
			Future<?> a = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(st -> {
				SafetyContextProposalData c = classC(rd);
				service.lockCoarse(List.of(SafetyContextData.lineLockKey(c)));
				locked.countDown();
				try {
					release.await(30, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				committed[0] = service.upsertActive(c, AcceptedVia.AUTO_SELF, uploader.getLastUpdatedBy(), null, uploader);
			}));
			assertTrue(locked.await(30, TimeUnit.SECONDS));
			Future<T> fb = pool.submit(() -> {
				try {
					return b.get();
				} catch (Throwable t) {
					throw new RuntimeException(t);
				}
			});
			Thread.sleep(2000);
			assertFalse(fb.isDone(), "B waits for the line lock A holds");
			release.countDown();
			a.get(30, TimeUnit.SECONDS);
			return fb.get(30, TimeUnit.SECONDS);
		} finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void theLineLockSpansScopes() throws Exception {
		SafetyContextRecordData[] a = new SafetyContextRecordData[1];
		heldWhile(() -> uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader), a);
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(a[0].getUuid(), p.getComparedRecordUuid());
	}

	@Test
	void theLineLockSpansVersions() throws Exception {
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		SafetyContextRecordData[] a = new SafetyContextRecordData[1];
		heldWhile(() -> uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader), a);
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(a[0].getUuid(), p.getComparedRecordUuid());
	}

	@Test
	void theLineLockCoversAccept() throws Exception {
		uploadAt(rd, AnalysisScope.RELEASE, pump(PUMP, "class-b"), null, uploader);
		SafetyContextProposalData staged = onlyPending();
		SafetyContextRecordData[] a = new SafetyContextRecordData[1];
		Exception e = assertThrows(Exception.class, () -> heldWhile(
			() -> service.accept(staged.getUuid(), null, null, reviewer), a));
		Throwable cause = e;
		while (cause != null && !(cause instanceof RelizaException)) cause = cause.getCause();
		assertTrue(cause instanceof RelizaException, String.valueOf(e));
		assertEquals(COMMENT_NEEDED, cause.getMessage());
	}

	@Test
	void theViewCarriesThePreviousVersionFromTheChainOnly() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = activePump();
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		ReleaseData rd3 = release(branch, PUMP_NEXT);
		uploadAt(rd3, AnalysisScope.RELEASE, pump(PUMP_NEXT, "class-a"), ArtifactBelongsTo.RELEASE, uploader);
		service.accept(onlyPending().getUuid(), null, "rd3 only", reviewer);

		List<AppliedLevel> view = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 100, 0);
		assertEquals(1, view.size(), view.toString());
		assertTrue(view.get(0).carried());
		assertEquals(c.getUuid(), view.get(0).record().getUuid());
		assertEquals(PUMP_NEXT, view.get(0).shownForPurl());
		List<AppliedLevel> withHistory = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			true, 100, 0);
		assertEquals(1, withHistory.size(), "superseded rows of another version are not listed");
		assertTrue(withHistory.stream().noneMatch(l -> l.record().getStatus() == RecordStatus.SUPERSEDED));

		// d14: the reviewed rd3 Class A is the line's latest and nothing at ORG scope shows, so with write (SAFE-5) the ORG A takes effect.
		ImportSummary orgWide = uploadAt(rd, AnalysisScope.ORG, pump(PUMP, "class-a"), ArtifactBelongsTo.RELEASE, uploader);
		assertEquals(1, orgWide.getProposalsAutoAccepted(), orgWide.toString());
		List<AppliedLevel> later = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 100, 0);
		assertEquals(c.getUuid(), later.get(0).record().getUuid(), "X@1.0 still shows the C on rd2, so the C is carried");
	}

	@Test
	void aNarrowerAcceptanceElsewhereDoesNotLowerTheChain() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = activePump();
		ReleaseData rd3 = release(branch, PUMP);
		uploadAt(rd3, AnalysisScope.RELEASE, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextProposalData narrow = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, narrow.getLevelChange());
		service.accept(narrow.getUuid(), null, "rd3 re-assessed", reviewer);
		assertNextVersionStagesAgainst(c);
	}

	@Test
	void aNarrowerAcceptanceOnAnotherBranchDoesNotLowerTheChain() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = activePump();
		ReleaseData rd4 = release(UUID.randomUUID(), PUMP);
		uploadAt(rd4, AnalysisScope.BRANCH, pump(PUMP, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextProposalData narrow = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, narrow.getLevelChange());
		service.accept(narrow.getUuid(), null, "second branch re-assessed", reviewer);
		assertNextVersionStagesAgainst(c);
	}

	/** {@code RELEASE_TARGET_CAP} (5000) noise ACTIVE rows at the component target for {@code purl}. */
	private void seedExactlyAtTheReleaseTargetCap(String purl, int count) {
		List<SafetyContextRecord> entities = new ArrayList<>();
		Instant t = Instant.parse("2026-01-01T00:00:00Z");
		for (int i = 0; i < count; i++) {
			SafetyContextRecordData d = new SafetyContextRecordData();
			d.setUuid(UUID.randomUUID());
			d.setOrg(org);
			d.setScope(AnalysisScope.COMPONENT);
			d.setScopeUuid(component);
			d.setComponentPurl(purl);
			// Sorts after "IEC-62304" alphabetically, so the carry-heads query's line rank (ordered by
			// scheme ascending) always keeps the real pump line first, however many noise lines exist.
			d.setSchemeKey("ZZZ-noise");
			d.setBlueprintRefId("bp-1");
			d.setAssetRefId("noise-" + i);
			d.setLevelRaw("class-a");
			d.setLevelNormalized("Class A");
			d.setLevelRank(0);
			d.setReleaseUuid(release);
			d.setReleaseComponent(component);
			d.setAcceptedVia(AcceptedVia.AUTO_SELF);
			d.setAcceptedAt(t.plusSeconds(i));
			d.setStatus(RecordStatus.ACTIVE);
			SafetyContextRecord e = new SafetyContextRecord();
			e.setUuid(d.getUuid());
			e.setRecordData(d.toRecordData());
			entities.add(e);
		}
		recordRepository.saveAll(entities);
	}

	/**
	 * REQ-215: when the exact read is cut at its cap, no carried row is shown, even when the exact
	 * count lands exactly ON the cap (not only once it is exceeded) -- the read cannot tell whether
	 * it got every matching row or was truncated right at the boundary, so it must assume the worse.
	 */
	@Test
	void anExactReadLandingExactlyOnTheCapShowsNoCarriedRow() throws Exception {
		uploadAt(rd, AnalysisScope.COMPONENT, pump(PUMP, "class-c"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextRecordData c = activePump();
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		// Without the flood, rd2 shows the C carried from PUMP's version.
		List<AppliedLevel> before = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 10, 0);
		assertEquals(1, before.size());
		assertTrue(before.get(0).carried());
		assertEquals(c.getUuid(), before.get(0).record().getUuid());

		seedExactlyAtTheReleaseTargetCap(PUMP_NEXT, 5000);
		// atTargets for PUMP_NEXT now holds exactly 5000 rows (none of them the carried line's identity).
		List<AppliedLevel> atCap = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 10, 5000);
		assertTrue(atCap.isEmpty(), "landing exactly on the cap must be treated as an incomplete read, so no carry is shown: "
			+ atCap);
	}

	private void assertNextVersionStagesAgainst(SafetyContextRecordData c) throws Exception {
		ReleaseData rd2 = release(branch, PUMP_NEXT);
		List<AppliedLevel> view = service.levelsApplyingTo(org, rd2.getUuid(), branch, component, Set.of(PUMP_NEXT),
			false, 100, 0);
		assertEquals(c.getUuid(), view.get(0).record().getUuid(), "rd2 shows the C carried");
		assertTrue(view.get(0).carried());
		long before = activeCount();
		uploadAt(rd2, AnalysisScope.COMPONENT, pump(PUMP_NEXT, "class-b"), ArtifactBelongsTo.RELEASE, uploader);
		SafetyContextProposalData p = onlyPending();
		assertEquals(LevelChange.DOWNGRADE, p.getLevelChange());
		assertEquals(ComparedWith.LATEST_ON_CHAIN, p.getComparedWith());
		assertEquals(c.getUuid(), p.getComparedRecordUuid());
		assertEquals(before, activeCount(), "no new ACTIVE row");
	}
}
