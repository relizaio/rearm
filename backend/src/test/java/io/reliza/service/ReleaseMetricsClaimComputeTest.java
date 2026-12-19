/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static io.reliza.service.ReleaseMetricsClaimTestSupport.failureCount;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.flowControlText;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.hasClaimKey;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.secondsAhead;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.unfinishedCount;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.model.Release;

/**
 * TPF-329 (architecture round 2, section 4, rig C): the real rescan compute after a claim of the tick.
 * The claim is removed inside the compute's own transaction by the statement its ending runs, and the
 * entity the compute loaded does not write it back. T-3214 and T-3215; T-3216 (the TPF-307 settle) is in
 * {@link DocumentComponentScanSkipIntegrationTest}.
 */
public class ReleaseMetricsClaimComputeTest extends ReleaseScanSelfHealTestBase {

	@Autowired private JdbcTemplate jdbc;

	private void withFailureCount(UUID release, int failures) {
		jdbc.update("UPDATE rearm.releases SET flow_control = jsonb_build_object('metricsComputeFailureCount', ?,"
				+ " 'metricsComputeSkipUntil', (now() - interval '1 second')::text) WHERE uuid = ?", failures, release);
	}

	/** T-3214: an incomplete compute after a claim ends exactly as one without a claim. */
	@Test
	public void t3214_anIncompleteComputeAfterAClaimEndsAsOneWithout() {
		UUID orgUuid = testInitializer.obtainOrganization().getUuid();
		Release child = saveScanPendingRelease(orgUuid, new ArrayList<>());
		UUID claimed = saveScanPendingRelease(orgUuid, parentReleasesOf(child.getUuid())).getUuid();
		UUID twin = saveScanPendingRelease(orgUuid, parentReleasesOf(child.getUuid())).getUuid();
		withFailureCount(claimed, 5);
		withFailureCount(twin, 5);

		assertEquals(1, releaseRepository.claimMetricsCompute(claimed, 600));
		assertEquals(1, unfinishedCount(jdbc, claimed), "sanity: claimed");
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(claimed), "(a) incomplete");
		assertFalse(releaseMetricsComputeService.computeReleaseMetricsOnRescan(twin), "(b) incomplete");

		for (UUID r : new UUID[] {claimed, twin}) {
			assertEquals(6, failureCount(jdbc, r), "counted once");
			double ahead = secondsAhead(jdbc, r, "metricsComputeSkipUntil");
			assertTrue(ahead > 50 && ahead < 70, "the delay is the schedule's 60 s: " + ahead);
			assertFalse(hasClaimKey(jdbc, r), "no claim key: " + flowControlText(jdbc, r));
		}
		assertEquals(keysOf(twin), keysOf(claimed), "(a) ends with the keys of (b)");
	}

	/** T-3215: a complete compute after a claim clears the mark, with or without a delay. */
	@Test
	public void t3215_aCompleteComputeClearsTheMark() {
		UUID orgUuid = testInitializer.obtainOrganization().getUuid();
		UUID a = saveScanPendingRelease(orgUuid, new ArrayList<>()).getUuid();
		UUID b = saveScanPendingRelease(orgUuid, new ArrayList<>()).getUuid();
		withFailureCount(b, 2);
		assertTrue(eligibleByUpdate(a) && eligibleByUpdate(b), "precondition: both in the pool");

		assertEquals(1, releaseRepository.claimMetricsCompute(a, 600));
		assertEquals(1, releaseRepository.claimMetricsCompute(b, 600));
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(a);
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(b);

		for (UUID r : new UUID[] {a, b}) {
			assertNull(flowControlText(jdbc, r), "flow_control is null");
			assertNotNull(lastScanned(releaseRepository.findById(r).orElseThrow()), "lastScanned is set");
			assertFalse(eligibleByUpdate(r), "settled, out of the pool");
		}
	}

	private String keysOf(UUID release) {
		return jdbc.queryForObject("SELECT string_agg(k, ',' ORDER BY k) FROM rearm.releases,"
				+ " jsonb_object_keys(flow_control) k WHERE uuid = ?", String.class, release);
	}
}
