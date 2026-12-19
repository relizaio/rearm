/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * TPF-329 (architecture round 2, 3.8): the hold of an attempt that did not finish (T-3221) and the
 * existing retry schedule, which stays as it is (T-3222). Plain unit tests: no context, no database.
 */
class ReleaseMetricsClaimScheduleTest {

	/** T-3221: 600 s doubling to a day, no free attempt; 8 claims start within the first day. */
	@Test
	void t3221_theHoldOfAnUnfinishedAttempt() {
		assertEquals(600, ReleaseMetricsComputeService.metricsComputeClaimSecondsAfter(null));
		int[] expected = {600, 1_200, 2_400, 4_800, 9_600, 19_200, 38_400, 76_800, 86_400, 86_400};
		for (int k = 0; k < expected.length; k++) {
			assertEquals(expected[k], ReleaseMetricsComputeService.metricsComputeClaimSecondsAfter(k), "count " + k);
		}
		assertEquals(86_400, ReleaseMetricsComputeService.metricsComputeClaimSecondsAfter(Integer.MAX_VALUE));

		// A release whose every attempt ends the process: each claim starts when the previous hold ends.
		long start = 0;
		int claimsInFirstDay = 0;
		for (int k = 0; start < 86_400; k++) {
			claimsInFirstDay++;
			start += ReleaseMetricsComputeService.metricsComputeClaimSecondsAfter(k);
		}
		assertEquals(8, claimsInFirstDay, "claims that start within 86,400 s of the first");
	}

	/** T-3222: the retry schedule of a failed or incomplete compute is unchanged. */
	@Test
	void t3222_theExistingScheduleStays() {
		assertEquals(0, ReleaseMetricsComputeService.nextMetricsComputeBackoffSecondsAfter(null));
		int[] expected = {0, 0, 0, 0, 0, 60, 120, 240, 480, 960, 1_920, 3_600, 3_600, 3_600};
		for (int k = 0; k < expected.length; k++) {
			assertEquals(expected[k], ReleaseMetricsComputeService.nextMetricsComputeBackoffSecondsAfter(k), "count " + k);
		}
	}
}
