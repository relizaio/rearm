/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static io.reliza.service.ReleaseMetricsClaimTestSupport.claimUntilIn;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.writeDiedState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;

import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.MetricsComputeHold;

/**
 * TPF-329 (architecture round 2, section 4, rig B): the tick when its claim or its held read fails
 * (T-3219, T-3226), and the rate of the line that names a held release (T-3220).
 */
public class MetricsClaimTickFailureTest extends MetricsClaimTickTestBase {

	private static final String L1 = "Not computed again before";

	/** T-3219: a claim that cannot be written means no compute for that release; the tick goes on. */
	@Test
	void t3219_aClaimThatCannotBeWrittenMeansNoCompute() {
		List<UUID> own = ownLongAgo(2);
		UUID y = own.get(0);
		UUID x = own.get(1);
		List<UUID> byUpdate = byUpdate();
		assertTrue(byUpdate.contains(x) && byUpdate.contains(y), normalLeftovers("X and Y are not both in the lane's "
				+ LIMIT));
		ReleaseRepository failing = failingRepository();
		doThrow(new IllegalStateException("simulated claim failure")).when(failing).claimMetricsCompute(eq(x), anyInt());

		List<LogEvent> events = tickCapturingLog();

		List<UUID> seen = attemptedReleases();
		assertFalse(seen.contains(x), "X, whose claim could not be written, is not attempted");
		assertTrue(seen.contains(y), "Y is attempted");
		assertTrue(events.stream().anyMatch(e -> e.getLevel() == Level.ERROR && e.getThrown() != null
				&& e.getMessage().getFormattedMessage().contains(x.toString())),
				"the failed claim is logged at ERROR with its throwable");
	}

	/** T-3220: line L1 names a held release once per release and hold. */
	@Test
	void t3220_theHeldReleaseIsNamedOncePerHold() {
		UUID x = ownLongAgo(1).get(0);
		writeDiedState(jdbc, x, 1);
		List<UUID> held = new ArrayList<>();
		for (MetricsComputeHold h : releaseRepository.findReleasesHeldByMetricsComputeClaim(
				ReleaseService.METRICS_UNFINISHED_REPORT_LIMIT)) {
			held.add(h.getUuid());
		}
		assertTrue(held.contains(x), "precondition: X is among the held read's first "
				+ ReleaseService.METRICS_UNFINISHED_REPORT_LIMIT + ": " + held);

		List<LogEvent> first = tickCapturingLog();
		List<LogEvent> second = tickCapturingLog();

		assertEquals(1, linesNaming(first, x, L1) + linesNaming(second, x, L1), "one L1 line over two ticks");
		assertEquals(1, linesNaming(first, x, "(1 in a row)"), "it carries the count");
		String instant = jdbc.queryForObject("SELECT to_char((flow_control->>'metricsComputeClaimedUntil')::timestamptz"
				+ " AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM rearm.releases WHERE uuid = ?", String.class, x);
		assertEquals(1, linesNaming(first, x, L1 + " " + instant), "and the instant");

		claimUntilIn(jdbc, x, 1200);
		List<LogEvent> third = tickCapturingLog();

		assertEquals(1, linesNaming(third, x, L1), "a new hold is named again: two in all");
		assertFalse(attemptedReleases().contains(x), "X was held through the three ticks");
	}

	/** T-3226: a failure of the held read costs the line only. */
	@Test
	void t3226_aFailingHeldReadCostsTheLineOnly() {
		UUID y = ownLongAgo(1).get(0);
		assertTrue(byUpdate().contains(y), normalLeftovers("Y is not in the lane's " + LIMIT));
		ReleaseRepository failing = failingRepository();
		doThrow(new IllegalStateException("simulated held read failure"))
				.when(failing).findReleasesHeldByMetricsComputeClaim(anyInt());

		List<LogEvent> events = tickCapturingLog();

		assertTrue(attemptedReleases().contains(y), "Y is attempted");
		assertTrue(events.stream().anyMatch(e -> e.getLevel() == Level.ERROR && e.getThrown() != null
				&& e.getMessage().getFormattedMessage().contains("held after an unfinished metrics compute failed")),
				"the failed read is logged at ERROR with its throwable");
	}
}
