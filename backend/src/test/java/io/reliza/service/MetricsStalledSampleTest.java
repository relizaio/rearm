/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.service.ReleaseMetricsComputeService.StallCause;
import io.reliza.service.ReleaseMetricsComputeService.StallDetail;
import io.reliza.service.ReleaseMetricsComputeService.StallReason;

/**
 * The [METRICS-STALLED] sample without Spring: the per-cause uuid cap and its (+N more) count, the
 * SAMPLE_LIMIT on entries in insertion order, a resampled release taking its latest reason in place, the
 * reset at emit, and the blocker explain's failure modes (it throws, it is rejected, it never finishes
 * within the budget), each rendering blocker=UNAVAILABLE on a line that is still emitted. A fresh
 * {@code new ReleaseMetricsComputeService()} per case, as in ProductChildNudgeGaugeTest; with no
 * transaction manager its own explain throws, which is the failure case.
 */
class MetricsStalledSampleTest {

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender capture;
	private ReleaseMetricsComputeService fresh;

	@BeforeEach
	void setUp() {
		fresh = new ReleaseMetricsComputeService();
		ReflectionTestUtils.setField(fresh, "stallReportExecutor", (Executor) Runnable::run);
		capture = new CapturingAppender();
		capture.start();
		logger().addAppender(capture);
	}

	@AfterEach
	void tearDown() {
		logger().removeAppender(capture);
		capture.stop();
	}

	@Test
	void eachCauseListsAtMostThreeUuidsAndCountsTheRest() {
		List<UUID> five = uuids(5);
		StallCause cause = StallCause.ofUuids(StallReason.CHILD_WITHOUT_FIRST_SCANNED, five);
		assertEquals("CHILD_WITHOUT_FIRST_SCANNED children=[" + five.get(0) + "," + five.get(1) + "," + five.get(2)
				+ "] (+2 more)", cause.render());
		List<UUID> three = uuids(3);
		assertEquals("BOM_UNSCANNED boms=[" + three.get(0) + "," + three.get(1) + "," + three.get(2) + "]",
				StallCause.ofUuids(StallReason.BOM_UNSCANNED, three).render(), "exactly the cap: no count");
		// The hold reaches the line only in its swap shape (gathered>=1, an unscanned BOM): with nothing
		// gathered it is parked instead of fenced.
		UUID bom = UUID.randomUUID();
		assertEquals("HELD_EMPTY_GATHER gathered=1 boms=[" + bom + "]",
				StallCause.heldEmptyGather(1, List.of(bom)).render());
	}

	@Test
	void bothScanIncompleteCausesRenderInOneEntry() {
		UUID bom = UUID.randomUUID();
		UUID child = UUID.randomUUID();
		StallDetail d = new StallDetail(List.of(StallCause.ofUuids(StallReason.BOM_UNSCANNED, List.of(bom)),
				StallCause.ofUuids(StallReason.CHILDREN_INCOMPLETE, List.of(child))));
		assertEquals("BOM_UNSCANNED boms=[" + bom + "] CHILDREN_INCOMPLETE children=[" + child + "] blocker=SCANNED",
				d.render(Map.of(bom, "SCANNED")));
	}

	@Test
	void theSampleKeepsTheFirstFiveInOrder_aResampledReleaseTakesItsLatestReason_andEmitResets() {
		List<UUID> releases = uuids(7);
		for (UUID r : releases) record(r, 24, child());
		// The second release is observed again, now for another reason: it keeps its place.
		UUID heldBom = UUID.randomUUID();
		record(releases.get(1), 25, held(heldBom));
		openElapsedWindow();
		record(releases.get(6), 26, child());

		List<String> lines = stallLines();
		assertEquals(1, lines.size(), lines.toString());
		List<String> entries = entries(lines.get(0));
		assertEquals(5, entries.size(), "SAMPLE_LIMIT entries: " + lines.get(0));
		for (int i = 0; i < 5; i++) {
			assertTrue(entries.get(i).startsWith(releases.get(i) + " "), "insertion order: " + lines.get(0));
		}
		assertEquals(releases.get(1) + " HELD_EMPTY_GATHER gathered=1 boms=[" + heldBom + "] blocker=UNAVAILABLE",
				entries.get(1), "no transaction manager here, so the explain of its BOM fails");
		assertTrue(lines.get(0).contains("stalledComputes=9 maxAttempts=26"), lines.get(0));

		UUID next = UUID.randomUUID();
		openElapsedWindow();
		record(next, 24, child());
		List<String> after = stallLines();
		assertEquals(2, after.size(), after.toString());
		assertEquals(1, entries(after.get(1)).size(), "the sample was cleared on emit: " + after.get(1));
		assertTrue(entries(after.get(1)).get(0).startsWith(next + " "), after.get(1));
	}

	@Test
	void aThrowingExplainRendersUnavailable() {
		UUID r = UUID.randomUUID();
		UUID bom = UUID.randomUUID();
		openElapsedWindow();
		record(r, 30, unscannedBom(bom));
		assertEquals(List.of(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE"), entries(only()));
	}

	@Test
	void aRejectedExplainRendersUnavailable() {
		ReflectionTestUtils.setField(fresh, "stallExplainExecutor", (Executor) task -> {
			throw new RejectedExecutionException("full");
		});
		UUID r = UUID.randomUUID();
		UUID bom = UUID.randomUUID();
		openElapsedWindow();
		record(r, 30, unscannedBom(bom));
		assertEquals(List.of(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE"), entries(only()));
	}

	@Test
	void anExplainThatNeverFinishesIsCutAtTheBudget() {
		ReflectionTestUtils.setField(fresh, "stallExplainExecutor", (Executor) task -> { });
		ReflectionTestUtils.setField(fresh, "stallExplainBudget", Duration.ofMillis(200));
		UUID r = UUID.randomUUID();
		UUID bom = UUID.randomUUID();
		openElapsedWindow();
		long started = System.nanoTime();
		record(r, 30, unscannedBom(bom));
		long tookMs = (System.nanoTime() - started) / 1_000_000;
		assertEquals(List.of(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE"), entries(only()));
		assertTrue(tookMs < 2_000, "the budget bounds the wait: " + tookMs + " ms");
	}

	@Test
	void aReportStillRunningMeansThisWindowLogsAtOnceWithoutExplains() {
		ReflectionTestUtils.setField(fresh, "stallReportExecutor", (Executor) task -> {
			throw new RejectedExecutionException("busy");
		});
		UUID r = UUID.randomUUID();
		UUID bom = UUID.randomUUID();
		openElapsedWindow();
		record(r, 30, unscannedBom(bom));
		assertEquals(List.of(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE"), entries(only()));
	}

	// ---- helpers ----

	private static List<UUID> uuids(int n) {
		List<UUID> out = new ArrayList<>();
		for (int i = 0; i < n; i++) out.add(UUID.randomUUID());
		return out;
	}

	private static StallDetail child() {
		return StallDetail.of(StallCause.ofUuids(StallReason.CHILD_WITHOUT_FIRST_SCANNED, uuids(1)));
	}

	private static StallDetail held(UUID unscannedBom) {
		return StallDetail.of(StallCause.heldEmptyGather(1, List.of(unscannedBom)));
	}

	private static StallDetail unscannedBom(UUID bom) {
		return StallDetail.of(StallCause.ofUuids(StallReason.BOM_UNSCANNED, List.of(bom)));
	}

	private void record(UUID release, int attempts, StallDetail detail) {
		ReflectionTestUtils.invokeMethod(fresh, "recordStalledCompute", release, attempts, detail);
	}

	@SuppressWarnings("unchecked")
	private void openElapsedWindow() {
		((AtomicReference<Instant>) ReflectionTestUtils.getField(fresh, "lastStallReport"))
				.set(Instant.now().minusSeconds(7200));
	}

	private String only() {
		List<String> lines = stallLines();
		assertEquals(1, lines.size(), lines.toString());
		return lines.get(0);
	}

	private static List<String> entries(String line) {
		String sample = line.substring(line.indexOf("sample=[") + "sample=[".length(), line.length() - 1);
		return List.of(sample.split("; "));
	}

	private List<String> stallLines() {
		synchronized (capture.events) {
			return capture.events.stream()
					.filter(e -> e.getLevel() == Level.ERROR)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(msg -> msg.contains("[METRICS-STALLED]"))
					.collect(Collectors.toList());
		}
	}

	private static org.apache.logging.log4j.core.Logger logger() {
		return (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}
}
