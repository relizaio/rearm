/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.FlowControl;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.SbomComponentService.SettleOutcome;

/**
 * FDAW-448 4.1 item 2 (REQ-448-1, REQ-448-4): {@link SbomComponentService#settleIfIndexCurrent} runs the drain's own
 * step under the release's reconcile lock only for a queued release whose stored index the pass would leave as it is;
 * otherwise it writes nothing. Every outcome, and the lease closed on every path that took it. Built as
 * {@code SbomReconcileSafetyHookTest} builds the service, with {@link ReleaseReconcileLock} mocked.
 */
class SbomComponentServiceSettleTest {

	private static final UUID ORG = UUID.randomUUID();

	private SbomComponentService service;
	private SbomComponentService self;
	private ReleaseRepository releaseRepository;
	private ComponentKindPolicy componentKindPolicy;
	private SafetyContextRecheckService recheck;
	private SharedReleaseService sharedReleaseService;
	private ArtifactService artifactService;
	private ReleaseArtifactIndexRepository indexRepository;
	private ReleaseReconcileLock lock;
	private ReleaseReconcileLock.Lease lease;
	private UUID r;
	private ReleaseData rd;

	@BeforeEach
	void setUp() {
		indexRepository = mock(ReleaseArtifactIndexRepository.class);
		service = spy(new SbomComponentService(mock(SbomComponentRepository.class),
				mock(ArtifactSbomComponentRepository.class), indexRepository,
				mock(ArtifactCanonicalMapRepository.class), mock(SbomComponentSupportRepository.class),
				mock(SbomComponentSupportAuditRepository.class)));
		self = mock(SbomComponentService.class);
		releaseRepository = mock(ReleaseRepository.class);
		componentKindPolicy = mock(ComponentKindPolicy.class);
		recheck = mock(SafetyContextRecheckService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		artifactService = mock(ArtifactService.class);
		lock = mock(ReleaseReconcileLock.class);
		lease = mock(ReleaseReconcileLock.Lease.class);
		VariantService variantService = mock(VariantService.class);
		GetDeliverableService getDeliverableService = mock(GetDeliverableService.class);
		when(variantService.findBaseVariantForRelease(any())).thenReturn(Optional.empty());
		when(getDeliverableService.getDeliverableDataList(any())).thenReturn(List.of());
		ReflectionTestUtils.setField(service, "self", self);
		ReflectionTestUtils.setField(service, "releaseRepository", releaseRepository);
		ReflectionTestUtils.setField(service, "componentKindPolicy", componentKindPolicy);
		ReflectionTestUtils.setField(service, "safetyContextRecheckService", recheck);
		ReflectionTestUtils.setField(service, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(service, "artifactService", artifactService);
		ReflectionTestUtils.setField(service, "variantService", variantService);
		ReflectionTestUtils.setField(service, "getDeliverableService", getDeliverableService);
		ReflectionTestUtils.setField(service, "getSourceCodeEntryService", mock(GetSourceCodeEntryService.class));
		ReflectionTestUtils.setField(service, "getComponentService", mock(GetComponentService.class));
		ReflectionTestUtils.setField(service, "releaseReconcileLock", lock);
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(true);
		doNothing().when(service).postReconcileBomDiff(any());

		r = UUID.randomUUID();
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", r);
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", UUID.randomUUID());
		when(sharedReleaseService.getReleaseData(r)).thenReturn(Optional.of(rd));
		when(lock.tryAcquire(r)).thenReturn(lease);
	}

	private static FlowControl flow(String requestedAt, String skipUntil) {
		return new FlowControl(requestedAt, skipUntil, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null);
	}

	private void row(FlowControl fc) {
		Release rel = new Release();
		rel.setFlowControl(fc);
		when(releaseRepository.findById(r)).thenReturn(Optional.of(rel));
	}

	private void queued() {
		row(flow("2026-12-23T08:00:00+00:00", null));
	}

	/** F2's shape: a hand-written index row the pass would delete. */
	private void handWrittenRow() {
		ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
		idx.setOrg(ORG);
		idx.setReleaseUuid(r);
		idx.setCanonicalArtifactUuid(UUID.randomUUID());
		when(indexRepository.findByOrgAndReleaseUuidIn(eq(ORG), any())).thenReturn(List.of(idx));
	}

	private void nothingWritten() {
		verify(releaseRepository, never()).stampSbomReconcilePassStarted(any());
		verify(self, never()).reconcileReleaseSbomComponents(any());
		verify(self, never()).rebuildReleaseArtifactIndex(any(), any(), any(), anyBoolean(), anyInt());
		verify(indexRepository, never()).deleteAllByOrgAndReleaseUuid(any(), any());
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
		verify(releaseRepository, never()).requeueSbomReconcile(any());
		verify(releaseRepository, never()).recordSbomReconcileFailure(any(), anyInt());
		verify(releaseRepository, never()).dropSbomReconcileMarker(any());
		verify(recheck, never()).afterReconcile(any());
	}

	@Test
	void aReleaseWithNoMarkerIsNotQueued() {
		row(flow(null, null));
		assertEquals(SettleOutcome.NOT_QUEUED, service.settleIfIndexCurrent(r));
		assertTrue(SettleOutcome.NOT_QUEUED.settled());
		verifyNoInteractions(lock);
		nothingWritten();
	}

	@Test
	void anAbsentReleaseIsNotQueued() {
		when(releaseRepository.findById(r)).thenReturn(Optional.empty());
		assertEquals(SettleOutcome.NOT_QUEUED, service.settleIfIndexCurrent(r));
		verifyNoInteractions(lock);
	}

	@Test
	void aMarkerInBackoffIsLeft() {
		row(flow("2026-12-23T08:00:00+00:00", ZonedDateTime.now().plusHours(1).toOffsetDateTime().toString()));
		assertEquals(SettleOutcome.BACKED_OFF, service.settleIfIndexCurrent(r));
		assertFalse(SettleOutcome.BACKED_OFF.settled());
		verifyNoInteractions(lock);
		nothingWritten();
	}

	@Test
	void aBackoffInThePastDoesNotHoldTheRelease() {
		row(flow("2026-12-23T08:00:00+00:00", ZonedDateTime.now().minusHours(1).toOffsetDateTime().toString()));
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(1);
		assertEquals(SettleOutcome.CLEARED, service.settleIfIndexCurrent(r));
	}

	@Test
	void aPassRunningElsewhereIsLocked() {
		queued();
		when(lock.tryAcquire(r)).thenReturn(null);
		assertEquals(SettleOutcome.LOCKED, service.settleIfIndexCurrent(r));
		verifyNoInteractions(artifactService);
		verify(sharedReleaseService, never()).getReleaseData(any(UUID.class));
		nothingWritten();
	}

	@Test
	void aHandWrittenIndexIsNotCurrentAndNothingIsWritten() {
		queued();
		handWrittenRow();
		assertEquals(SettleOutcome.NOT_CURRENT, service.settleIfIndexCurrent(r));
		nothingWritten();
		verify(lease).close();
	}

	@Test
	void aReleaseNotScannedIsDropped() {
		queued();
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(false);
		when(releaseRepository.dropSbomReconcileMarker(r)).thenReturn(1);
		assertEquals(SettleOutcome.DROPPED, service.settleIfIndexCurrent(r));
		assertTrue(SettleOutcome.DROPPED.settled());
		verify(recheck, times(1)).afterReconcile(r);
		verify(releaseRepository, never()).stampSbomReconcilePassStarted(any());
		verify(lease).close();
	}

	@Test
	void aCurrentIndexIsClearedByTheDrainsStep() {
		queued();
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(1);
		assertEquals(SettleOutcome.CLEARED, service.settleIfIndexCurrent(r));
		assertTrue(SettleOutcome.CLEARED.settled());
		InOrder order = inOrder(lock, releaseRepository, self, service, recheck, lease);
		order.verify(lock).tryAcquire(r);
		order.verify(releaseRepository).stampSbomReconcilePassStarted(r);
		order.verify(self).reconcileReleaseSbomComponents(r);
		order.verify(releaseRepository).clearSbomReconcileRequested(r);
		order.verify(service).postReconcileBomDiff(r);
		order.verify(recheck).afterReconcile(r);
		order.verify(lease).close();
	}

	@Test
	void aRequestDuringThePassRequeues() {
		queued();
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(0);
		assertEquals(SettleOutcome.REQUEUED, service.settleIfIndexCurrent(r));
		assertFalse(SettleOutcome.REQUEUED.settled());
		verify(releaseRepository, times(1)).requeueSbomReconcile(r);
		verify(recheck, never()).afterReconcile(any());
		verify(service, never()).postReconcileBomDiff(any());
		verify(lease).close();
	}

	@Test
	void aSkippingPassBacksOff() {
		queued();
		when(self.reconcileReleaseSbomComponents(r)).thenReturn(1);
		assertEquals(SettleOutcome.SKIPPED, service.settleIfIndexCurrent(r));
		verify(releaseRepository).recordSbomReconcileFailure(r, 30);
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
		verify(lease).close();
	}

	@Test
	void aThrowingPassFailsWithoutThrowing() {
		queued();
		when(self.reconcileReleaseSbomComponents(r)).thenThrow(new IllegalStateException("boom"));
		assertEquals(SettleOutcome.FAILED, service.settleIfIndexCurrent(r));
		verify(releaseRepository).recordSbomReconcileFailure(eq(r), anyInt());
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
		verify(lease).close();
	}

	@Test
	void aThrowingCheckIsNotCurrentAndWritesNothing() {
		queued();
		doThrow(new IllegalStateException("boom")).when(service).indexCurrent(any());
		assertEquals(SettleOutcome.NOT_CURRENT, service.settleIfIndexCurrent(r));
		nothingWritten();
		verify(lease).close();
	}
}
