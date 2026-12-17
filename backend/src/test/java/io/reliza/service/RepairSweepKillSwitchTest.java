package io.reliza.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Guards the repair sweep's kill switch, which is a safety control rather than a convenience: disabling the
 * sweep for longer than its lookback window makes any v3 row a live emit dropped meanwhile permanent (see
 * {@link SchedulingService#repairFindingChangeV3}). A switch that failed to disable would be bad; one that
 * failed to RE-enable would be worse, so both directions are asserted.
 *
 * <p>A plain unit test on purpose: the switch is one branch in {@link SchedulingService}, so it needs no Spring
 * context of its own (it used to boot one for a single {@code @MockitoBean}). The flags are set with
 * {@link ReflectionTestUtils}, as they were, and the backfill service is a mock, deliberately NOT the real
 * sweep, which would walk the shared test database. The {@code BACKFILL_FINDING_CHANGE_V3} advisory lock is
 * answered by a stub connection that always grants it, so lock contention cannot surface as a kill-switch
 * regression.
 */
public class RepairSweepKillSwitchTest {

	private FindingChangeEventBackfillService backfillService;
	private SchedulingService schedulingService;

	@BeforeEach
	void wire() throws SQLException {
		backfillService = mock(FindingChangeEventBackfillService.class);
		schedulingService = new SchedulingService();
		ReflectionTestUtils.setField(schedulingService, "findingChangeEventBackfillService", backfillService);
		ReflectionTestUtils.setField(schedulingService, "dataSource", lockGrantingDataSource());
	}

	/** Every {@code pg_try_advisory_lock} answers true; the unlock is a no-op. */
	private static DataSource lockGrantingDataSource() throws SQLException {
		ResultSet granted = mock(ResultSet.class);
		when(granted.next()).thenReturn(true);
		when(granted.getBoolean(1)).thenReturn(true);
		PreparedStatement statement = mock(PreparedStatement.class);
		when(statement.executeQuery()).thenReturn(granted);
		Connection connection = mock(Connection.class);
		when(connection.prepareStatement(anyString())).thenReturn(statement);
		DataSource dataSource = mock(DataSource.class);
		when(dataSource.getConnection()).thenReturn(connection);
		return dataSource;
	}

	private void setSweep(boolean enabled, int lookbackDays) {
		ReflectionTestUtils.setField(schedulingService, "findingChangeRepairEnabled", enabled);
		ReflectionTestUtils.setField(schedulingService, "findingChangeRepairLookbackDays", lookbackDays);
	}

	@Test
	void disabledSweepDoesNotTouchTheStore() {
		setSweep(false, 2);
		schedulingService.repairFindingChangeV3();
		verify(backfillService, never()).repairSweepV3(anyInt());
	}

	@Test
	void enabledSweepRunsWithTheConfiguredLookback() {
		setSweep(true, 3);
		schedulingService.repairFindingChangeV3();
		// Pins the lookback wiring too: it was a hard-coded 2 before it became tunable, and an override that
		// was silently ignored would leave an operator believing they had widened the window.
		verify(backfillService).repairSweepV3(3);
	}
}
