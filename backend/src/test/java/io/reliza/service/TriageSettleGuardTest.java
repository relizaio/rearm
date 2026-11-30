/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.Release;

/**
 * TPF-208 (T-320): the non-rescan (triage) compute settles only a release that is already settled.
 * It applies analyses only and has not consumed what made a row dirty, so a row a push queued, or one
 * waiting for its rescan behind a backoff fence, stays queued for the tick. The guard is dirtiness,
 * not eligibility. Each case calls the compute directly on a release it has nothing to change on.
 */
class TriageSettleGuardTest extends TriageRequeueTestBase {

	private boolean computeNonRescan(UUID release) {
		Release r = releaseRepository.findById(release).orElseThrow();
		return releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(r);
	}

	private boolean dirty(UUID release) {
		return Boolean.TRUE.equals(jdbc.queryForObject("SELECT last_updated_date > to_timestamp(coalesce(cast("
				+ "metrics->>'lastScanned' as float), 0)) FROM rearm.releases WHERE uuid = ?", Boolean.class, release));
	}

	private String fence(UUID release) {
		return jdbc.queryForObject("SELECT flow_control->>'metricsComputeSkipUntil' FROM rearm.releases WHERE uuid = ?",
				String.class, release);
	}

	@Test
	void aQueuedReleaseStaysQueued() throws Exception {
		UUID r = leaf(org(), findingId());
		releaseRepository.touchForMetricsRecompute(r);
		assertTrue(queued(r), "sanity: queued");
		String lastScanned = lastScannedRaw(r);

		assertFalse(computeNonRescan(r), "nothing to change");

		assertTrue(queued(r), "still queued");
		assertEquals(lastScanned, lastScannedRaw(r), "lastScanned unchanged");
	}

	@Test
	void aSettledReleaseIsStampedAsBefore() throws Exception {
		UUID r = leaf(org(), findingId());
		String lastScanned = lastScannedRaw(r);
		Instant lastUpdated = lastUpdated(r);

		assertFalse(computeNonRescan(r), "nothing to change");

		assertFalse(queued(r), "not queued");
		assertAll(
				() -> assertTrue(Double.parseDouble(lastScannedRaw(r)) > Double.parseDouble(lastScanned), "lastScanned advanced"),
				() -> assertTrue(lastUpdated(r).isAfter(lastUpdated), "last_updated_date advanced"));
	}

	@Test
	void aDirtyReleaseBehindAFenceIsLeftAlone() throws Exception {
		UUID r = leaf(org(), findingId());
		releaseRepository.touchForMetricsRecompute(r);
		releaseRepository.recordMetricsComputeIncomplete(r, 3600);
		String fence = fence(r);
		assertNotNull(fence, "sanity: fenced");
		assertTrue(dirty(r), "sanity: dirty");
		assertFalse(queued(r), "sanity: the fence keeps it out of the pool for now");
		String lastScanned = lastScannedRaw(r);
		Instant lastUpdated = lastUpdated(r);

		assertFalse(computeNonRescan(r), "nothing to change");

		assertAll(
				() -> assertTrue(dirty(r), "last_updated_date is still later than lastScanned"),
				() -> assertEquals(fence, fence(r), "the fence is unchanged"),
				() -> assertEquals(lastScanned, lastScannedRaw(r), "lastScanned unchanged"),
				() -> assertEquals(lastUpdated, lastUpdated(r), "last_updated_date unchanged"));
	}
}
