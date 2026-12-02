/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * SAFE-3 REQ-312: the every-minute tick ({@code scheduleResolveDependencyTrackStatus}) runs the
 * safety recheck sweep, 20 releases per tick, after the reconcile drain, under the tick's own
 * scheduler lock, and a failing sweep does not stop the steps after it.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SchedulingServiceSafetyRecheckTickTest {

	@Mock private SbomComponentService sbomComponentService;
	@Mock private SafetyContextRecheckService safetyContextRecheckService;
	@Mock private IntegrationService integrationService;
	@Mock private DataSource dataSource;
	@InjectMocks private SchedulingService schedulingService;

	@Test
	void theTickSweepsTwentyReleasesAfterTheReconcileDrain() throws Exception {
		schedulerLock(true);

		// Recorded into a plain list and checked with a standard JUnit assertEquals, not
		// only Mockito's InOrder/verify: a Mockito verification failure is
		// org.mockito.exceptions.verification.* (an AssertionError, but not an
		// org.opentest4j.AssertionFailedError), which this board's mutation rule does not
		// count as a kill on its own. assertEquals below fails with a real
		// AssertionFailedError both when sweep's argument changes (20 -> something else)
		// and when the call order changes.
		List<String> calls = new ArrayList<>();
		doAnswer(inv -> { calls.add("processPendingReconciles"); return null; })
			.when(sbomComponentService).processPendingReconciles(anyInt());
		doAnswer(inv -> { calls.add("sweep:" + inv.getArgument(0, Integer.class)); return null; })
			.when(safetyContextRecheckService).sweep(anyInt());
		doAnswer(inv -> { calls.add("sweepStaleCanonicalQualifiers"); return null; })
			.when(sbomComponentService).sweepStaleCanonicalQualifiers(anyInt());

		schedulingService.scheduleResolveDependencyTrackStatus();

		assertEquals(List.of("processPendingReconciles", "sweep:20", "sweepStaleCanonicalQualifiers"), calls,
			"the reconcile drain, the sweep(20) safety recheck and the stale-qualifier sweep must run in this order");

		// Kept as a secondary, independent check of the same contract.
		InOrder order = inOrder(sbomComponentService, safetyContextRecheckService);
		order.verify(sbomComponentService).processPendingReconciles(anyInt());
		order.verify(safetyContextRecheckService).sweep(20);
		order.verify(sbomComponentService).sweepStaleCanonicalQualifiers(anyInt());
	}

	@Test
	void aFailingSweepDoesNotStopTheStepsAfterIt() throws Exception {
		schedulerLock(true);
		doThrow(new IllegalStateException("test: sweep fails")).when(safetyContextRecheckService).sweep(20);
		AtomicBoolean qualifiersSwept = new AtomicBoolean(false);
		doAnswer(inv -> { qualifiersSwept.set(true); return null; })
			.when(sbomComponentService).sweepStaleCanonicalQualifiers(anyInt());

		schedulingService.scheduleResolveDependencyTrackStatus();

		// A standard JUnit assertion, not a Mockito verify(): see the note on the test above.
		assertTrue(qualifiersSwept.get(), "sweepStaleCanonicalQualifiers must still run after sweep(20) throws");

		verify(safetyContextRecheckService).sweep(20);
	}

	@Test
	void noSweepWhenAnotherReplicaHoldsTheTickLock() throws Exception {
		schedulerLock(false);

		schedulingService.scheduleResolveDependencyTrackStatus();

		verify(safetyContextRecheckService, never()).sweep(anyInt());
	}

	/** The tick's scheduler lock ({@code pg_try_advisory_lock}) is granted or refused. */
	private void schedulerLock(boolean granted) throws Exception {
		Connection conn = mock(Connection.class);
		PreparedStatement stmt = mock(PreparedStatement.class);
		ResultSet rs = mock(ResultSet.class);
		when(dataSource.getConnection()).thenReturn(conn);
		when(conn.prepareStatement(anyString())).thenReturn(stmt);
		when(stmt.executeQuery()).thenReturn(rs);
		when(rs.getBoolean(eq(1))).thenReturn(granted);
	}
}
