/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.FlowControl;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;

/**
 * SAFE-3 REQ-302 and REQ-303 (architecture 4.3, q4): the drain stamps the pass before it reads the
 * release; the safety hook runs after a clear that changed the row, after a dropped marker and
 * after a forced reconcile, never after a refused clear (that requeues instead); a throwing hook
 * never stops the batch. The service runs for real with mocked repositories and collaborators.
 */
class SbomReconcileSafetyHookTest {

	private SbomComponentService service;
	private SbomComponentService self;
	private ReleaseRepository releaseRepository;
	private ComponentKindPolicy componentKindPolicy;
	private SafetyContextRecheckService recheck;
	private SharedReleaseService sharedReleaseService;
	private GetComponentService getComponentService;
	private ReleaseReconcileLock releaseReconcileLock;

	@BeforeEach
	void setUp() {
		service = spy(new SbomComponentService(mock(SbomComponentRepository.class),
				mock(ArtifactSbomComponentRepository.class), mock(ReleaseArtifactIndexRepository.class),
				mock(ArtifactCanonicalMapRepository.class), mock(SbomComponentSupportRepository.class),
				mock(SbomComponentSupportAuditRepository.class)));
		self = mock(SbomComponentService.class);
		releaseRepository = mock(ReleaseRepository.class);
		componentKindPolicy = mock(ComponentKindPolicy.class);
		recheck = mock(SafetyContextRecheckService.class);
		sharedReleaseService = mock(SharedReleaseService.class);
		getComponentService = mock(GetComponentService.class);
		ReflectionTestUtils.setField(service, "self", self);
		ReflectionTestUtils.setField(service, "releaseRepository", releaseRepository);
		ReflectionTestUtils.setField(service, "componentKindPolicy", componentKindPolicy);
		ReflectionTestUtils.setField(service, "safetyContextRecheckService", recheck);
		ReflectionTestUtils.setField(service, "sharedReleaseService", sharedReleaseService);
		ReflectionTestUtils.setField(service, "getComponentService", getComponentService);
		// FDAW-448: the drain takes each release's reconcile lock; granted here
		releaseReconcileLock = mock(ReleaseReconcileLock.class);
		when(releaseReconcileLock.tryAcquire(any(UUID.class)))
				.thenAnswer(inv -> ReleaseReconcileLock.Lease.none(inv.getArgument(0)));
		ReflectionTestUtils.setField(service, "releaseReconcileLock", releaseReconcileLock);
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(true);
		doNothing().when(service).postReconcileBomDiff(any());
	}

	private void queue(UUID... releases) {
		when(releaseRepository.findUuidsOfReleasesPendingSbomReconcile(anyInt())).thenReturn(List.of(releases));
	}

	@Test
	void aClearThatChangedTheRowRunsTheHook() {
		UUID r = UUID.randomUUID();
		queue(r);
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(1);

		service.processPendingReconciles(10);

		InOrder order = inOrder(releaseRepository, self, service, recheck);
		order.verify(releaseRepository).stampSbomReconcilePassStarted(r);
		order.verify(self).reconcileReleaseSbomComponents(r);
		order.verify(releaseRepository).clearSbomReconcileRequested(r);
		order.verify(service).postReconcileBomDiff(r);
		order.verify(recheck).afterReconcile(r);
		verify(releaseRepository, never()).requeueSbomReconcile(any());
	}

	@Test
	void aRefusedClearRequeuesAndRunsNoHook() {
		UUID r = UUID.randomUUID();
		queue(r);
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(0);

		service.processPendingReconciles(10);

		verify(releaseRepository).stampSbomReconcilePassStarted(r);
		verify(releaseRepository).requeueSbomReconcile(r);
		verify(recheck, never()).afterReconcile(any());
		verify(service, never()).postReconcileBomDiff(any());
		verify(releaseRepository, never()).recordSbomReconcileFailure(any(), anyInt());
	}

	/** SAFE-36 u4 (REQ-3603): a pass with a skip keeps the marker and backs off; none clears and runs the hook. */
	@Test
	void aSkippingPassBacksOffAndKeepsTheMarker() {
		UUID r = UUID.randomUUID();
		queue(r);
		when(self.reconcileReleaseSbomComponents(r)).thenReturn(1);
		Release row = new Release();
		when(releaseRepository.findById(r)).thenReturn(Optional.of(row));

		int[][] failuresAndBackoff = { { 0, 30 }, { 3, 240 }, { 8, 3600 } };
		for (int[] fb : failuresAndBackoff) {
			row.setFlowControl(new FlowControl("2026-11-30T00:00:00+00:00", null, fb[0], null, null, null, null, null,
					null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
			service.processPendingReconciles(10);
			verify(releaseRepository).recordSbomReconcileFailure(r, fb[1]);
		}
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
		verify(recheck, never()).afterReconcile(any());
	}

	/** SAFE-36 u4 (REQ-3603): a pass with no skip clears the marker, runs the hook once and records no failure. */
	@Test
	void aCompletePassClearsAndRunsTheHookOnce() {
		UUID r = UUID.randomUUID();
		queue(r);
		when(self.reconcileReleaseSbomComponents(r)).thenReturn(0);
		when(releaseRepository.clearSbomReconcileRequested(r)).thenReturn(1);

		service.processPendingReconciles(10);

		verify(releaseRepository).clearSbomReconcileRequested(r);
		verify(recheck, times(1)).afterReconcile(r);
		verify(releaseRepository, never()).recordSbomReconcileFailure(any(), anyInt());
	}

	@Test
	void aThrowingHookDoesNotStopTheBatch() {
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		queue(first, second);
		when(releaseRepository.clearSbomReconcileRequested(any())).thenReturn(1);
		doThrow(new IllegalStateException("recheck boom")).when(recheck).afterReconcile(first);

		service.processPendingReconciles(10);

		verify(self).reconcileReleaseSbomComponents(second);
		verify(recheck).afterReconcile(second);
		verify(releaseRepository, never()).recordSbomReconcileFailure(any(), anyInt());
	}

	@Test
	void aDroppedMarkerRunsTheHookAndNoDropRunsNone() {
		UUID dropped = UUID.randomUUID();
		UUID unqueued = UUID.randomUUID();
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(false);
		when(releaseRepository.dropSbomReconcileMarker(dropped)).thenReturn(1);
		when(releaseRepository.dropSbomReconcileMarker(unqueued)).thenReturn(0);

		assertTrue(service.dropIfNotScannable(dropped));
		verify(recheck).afterReconcile(dropped);

		assertTrue(service.dropIfNotScannable(unqueued));
		verify(recheck, never()).afterReconcile(unqueued);
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
	}

	@Test
	void aThrowingHookAfterADropIsSwallowed() {
		UUID dropped = UUID.randomUUID();
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(false);
		when(releaseRepository.dropSbomReconcileMarker(dropped)).thenReturn(1);
		doThrow(new IllegalStateException("recheck boom")).when(recheck).afterReconcile(dropped);

		assertTrue(service.dropIfNotScannable(dropped));
	}

	@Test
	void aDroppedReleaseInTheDrainIsNotReconciled() {
		UUID r = UUID.randomUUID();
		queue(r);
		when(componentKindPolicy.isScannableRelease(any(UUID.class))).thenReturn(false);
		when(releaseRepository.dropSbomReconcileMarker(r)).thenReturn(1);

		service.processPendingReconciles(10);

		verify(recheck).afterReconcile(r);
		verify(releaseRepository, never()).stampSbomReconcilePassStarted(any());
		verify(self, never()).reconcileReleaseSbomComponents(any());
		verify(releaseRepository, never()).clearSbomReconcileRequested(any());
	}

	@Test
	void aScannableReleaseIsNotDropped() {
		UUID r = UUID.randomUUID();
		assertFalse(service.dropIfNotScannable(r));
		verify(releaseRepository, never()).dropSbomReconcileMarker(any());
		verify(recheck, never()).afterReconcile(any());
	}

	@Test
	void aForcedReconcileRunsTheHookAfterItFinishes() {
		UUID r = UUID.randomUUID();
		ReleaseData rd = mock(ReleaseData.class);
		UUID component = UUID.randomUUID();
		when(rd.getComponent()).thenReturn(component);
		when(sharedReleaseService.getReleaseData(r)).thenReturn(Optional.of(rd));
		when(getComponentService.getComponentData(component)).thenReturn(Optional.empty());

		service.forceReconcileWithDeps(r);

		InOrder order = inOrder(self, recheck);
		order.verify(self).reconcileReleaseSbomComponents(r);
		order.verify(recheck).afterReconcile(r);
	}

	@Test
	void aThrowingHookAfterAForcedReconcileIsSwallowed() {
		UUID r = UUID.randomUUID();
		ReleaseData rd = mock(ReleaseData.class);
		when(rd.getComponent()).thenReturn(UUID.randomUUID());
		when(sharedReleaseService.getReleaseData(r)).thenReturn(Optional.of(rd));
		when(getComponentService.getComponentData(any(UUID.class))).thenReturn(Optional.empty());
		doThrow(new IllegalStateException("recheck boom")).when(recheck).afterReconcile(r);

		service.forceReconcileWithDeps(r);

		verify(recheck).afterReconcile(r);
	}

	/** FDAW-448 4.1 item 3: a release whose pass runs elsewhere is left for the next tick; the next one is processed. */
	@Test
	void aReleaseLockedElsewhereIsLeftForTheNextTick() {
		UUID locked = UUID.randomUUID();
		UUID free = UUID.randomUUID();
		queue(locked, free);
		when(releaseReconcileLock.tryAcquire(locked)).thenReturn(null);
		when(releaseRepository.clearSbomReconcileRequested(free)).thenReturn(1);

		service.processPendingReconciles(10);

		verify(releaseRepository, never()).stampSbomReconcilePassStarted(locked);
		verify(self, never()).reconcileReleaseSbomComponents(locked);
		verify(releaseRepository, never()).recordSbomReconcileFailure(any(), anyInt());
		verify(releaseRepository).stampSbomReconcilePassStarted(free);
		verify(self).reconcileReleaseSbomComponents(free);
		verify(recheck).afterReconcile(free);
	}
}
