/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ReleaseMetricsDto;

/**
 * TPF-271: the two package-private decisions of the readiness gate and the lastScanned rule. Plain
 * unit test, no Spring, the MetricsLossGatePredicateTest shape.
 */
class ProductReadinessGatePredicateTest {

	private static ReleaseData child(ZonedDateTime firstScanned) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setFirstScanned(firstScanned);
		ReleaseData rd = new ReleaseData();
		rd.setMetrics(m);
		return rd;
	}

	/** T-1320: ready means metrics with a firstScanned, the rollup's own test. */
	@Test
	void t1320_aProductWaitsWhileAChildHasNoMetricsOrNoFirstScanned() {
		ReleaseData ready = child(ZonedDateTime.now());
		ReleaseData notReady = child(null);
		ReleaseData noMetrics = new ReleaseData();
		noMetrics.setMetrics(null);

		assertFalse(ReleaseMetricsComputeService.hasChildWithoutFirstScanned(List.of()), "no children: nothing to wait for");
		assertFalse(ReleaseMetricsComputeService.hasChildWithoutFirstScanned(List.of(ready)), "one ready child");
		assertTrue(ReleaseMetricsComputeService.hasChildWithoutFirstScanned(List.of(ready, notReady)),
				"a child whose metrics have no firstScanned");
		assertTrue(ReleaseMetricsComputeService.hasChildWithoutFirstScanned(List.of(noMetrics)), "a child with no metrics");
	}

	@Test
	void storedLastScanned_isTheStoredOne_orNull() {
		ZonedDateTime anHourAgo = ZonedDateTime.now().minusHours(1);
		ReleaseMetricsDto stored = new ReleaseMetricsDto();
		stored.setLastScanned(anHourAgo);

		assertEquals(anHourAgo, ReleaseMetricsComputeService.storedLastScanned(stored));
		assertNull(ReleaseMetricsComputeService.storedLastScanned(new ReleaseMetricsDto()), "none stored");
		assertNull(ReleaseMetricsComputeService.storedLastScanned(null), "no stored metrics");
	}
}
