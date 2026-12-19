/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import io.reliza.model.ArtifactData;
import io.reliza.model.Organization;
import io.reliza.model.Release;

/**
 * [METRICS-STALLED] names why each sampled release is stuck: each of the three fence sites of
 * ReleaseMetricsComputeService.computeReleaseMetricsOnRescan, driven past STALL_ATTEMPTS_THRESHOLD (24)
 * with the window already elapsed, emits one line whose sample entry carries the site's reason and
 * details, and the BOM reasons carry the scan-status explainer's blocker -- or UNAVAILABLE when the
 * explainer throws or overruns its budget, without failing the compute.
 *
 * <p>The stall state lives on the shared Spring bean: every case clears the sample, opens an elapsed
 * window and runs the report on the test thread, and puts the bean back afterwards. Scheduling is off
 * (the context of ProductChildNudgeIntegrationTest) so no tick records into the sample behind the test.
 */
public class MetricsStalledReasonIntegrationTest extends ReleaseScanSelfHealTestBase {

	private static final String STALLED = "[METRICS-STALLED]";
	private static final int PAST_THRESHOLD = 30;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private CapturingAppender computeLog;
	private Object target;
	private Object savedReportExecutor;
	private Object savedSynthetic;
	private Object savedBudget;

	@BeforeEach
	public void setUp() {
		target = AopTestUtils.getUltimateTargetObject(releaseMetricsComputeService);
		savedReportExecutor = fieldOrNull("stallReportExecutor");
		savedSynthetic = fieldOrNull("syntheticSbomService");
		savedBudget = fieldOrNull("stallExplainBudget");
		// The report runs on the test thread, so the line is there when the compute returns.
		setIfPresent("stallReportExecutor", (Executor) Runnable::run);
		clearSample();
		computeLog = new CapturingAppender();
		computeLog.start();
		computeLogger().addAppender(computeLog);
	}

	@AfterEach
	public void tearDown() {
		computeLogger().removeAppender(computeLog);
		computeLog.stop();
		setIfPresent("stallReportExecutor", savedReportExecutor);
		setIfPresent("syntheticSbomService", savedSynthetic);
		setIfPresent("stallExplainBudget", savedBudget);
		clearSample();
	}

	// ---- 1. the TPF-271 readiness gate ----

	@Test
	public void readinessGate_namesTheChildrenWithoutFirstScanned_cappedWithACount() {
		Organization org = testInitializer.obtainOrganization();
		List<UUID> children = new ArrayList<>();
		for (int i = 0; i < 5; i++) children.add(saveScanPendingRelease(org.getUuid(), new ArrayList<>()).getUuid());
		List<Map<String, Object>> parents = new ArrayList<>();
		for (UUID c : children) parents.addAll(parentReleasesOf(c));
		UUID product = stalled(saveScanPendingRelease(org.getUuid(), parents));

		String entry = computeAndReadEntry(product);

		assertTrue(entry.startsWith(product + " CHILD_WITHOUT_FIRST_SCANNED children=["), entry);
		List<String> listed = listed(entry, "children");
		assertEquals(3, listed.size(), "three children listed: " + entry);
		assertTrue(children.stream().map(UUID::toString).toList().containsAll(listed), entry);
		assertTrue(entry.endsWith("(+2 more)"), "the other two are counted: " + entry);
		assertFalse(entry.contains("blocker="), "a child is a release, not a BOM: no explain: " + entry);
	}

	// ---- 2. the release-level hold ----

	@Test
	@SuppressWarnings("unchecked")
	public void heldWithNothingGathered_isParked_andNeverSampled() {
		Organization org = testInitializer.obtainOrganization();
		UUID r = stalled(saveReleaseWithFindings(org.getUuid(), "ASSEMBLED", null, 4));
		((AtomicReference<Instant>) ReflectionTestUtils.getField(target, "lastStallReport"))
				.set(Instant.now().minusSeconds(7200));

		releaseMetricsComputeService.computeReleaseMetricsOnRescan(r);

		assertEquals(List.of(), stallLines(), "a release that gathers nothing is parked, not fenced: a retry cannot "
				+ "change it, so it is no stall, even past the threshold");
		Release after = reload(r);
		assertEquals(null, after.getFlowControl().metricsComputeFailureCount(), "the park drops the fence's count");
		assertEquals(null, after.getFlowControl().metricsComputeSkipUntil(), "and the fence");
	}

	@Test
	public void heldUnscannedBomSwap_namesTheUnscannedBom_andItsBlocker() {
		Organization org = testInitializer.obtainOrganization();
		UUID r = stalled(saveReleaseWithFindings(org.getUuid(), "ASSEMBLED", null, 4));
		UUID bom = saveUnscannedBomArtifact(org.getUuid());
		attachArtifact(r, bom);

		String entry = computeAndReadEntry(r);

		assertEquals(r + " HELD_EMPTY_GATHER gathered=1 boms=[" + bom + "] blocker=UNMAPPED", entry,
				"the explainer reads the unmapped BOM as UNMAPPED, as the UI tooltip does");
	}

	// ---- 3. scan incomplete ----

	@Test
	public void scanIncomplete_namesTheUnscannedBoms_cappedWithACount_andTheFirstOnesBlocker() {
		Organization org = testInitializer.obtainOrganization();
		UUID r = stalled(saveScanPendingRelease(org.getUuid(), new ArrayList<>()));
		List<UUID> boms = new ArrayList<>();
		for (int i = 0; i < 4; i++) boms.add(saveUnscannedBomArtifact(org.getUuid()));
		attachArtifacts(r, boms);

		String entry = computeAndReadEntry(r);

		assertTrue(entry.startsWith(r + " BOM_UNSCANNED boms=["), entry);
		List<String> listed = listed(entry, "boms");
		assertEquals(3, listed.size(), entry);
		assertTrue(boms.stream().map(UUID::toString).toList().containsAll(listed), entry);
		assertTrue(entry.endsWith(" (+1 more) blocker=UNMAPPED"), entry);
	}

	@Test
	public void explainerFailure_rendersUnavailable_andTheComputeStillFences() {
		Organization org = testInitializer.obtainOrganization();
		UUID r = stalled(saveScanPendingRelease(org.getUuid(), new ArrayList<>()));
		UUID bom = saveUnscannedBomArtifact(org.getUuid());
		attachArtifact(r, bom);
		SyntheticSbomService failing = mock(SyntheticSbomService.class);
		when(failing.explainArtifactScanStatus(any(ArtifactData.class))).thenThrow(new IllegalStateException("boom"));
		setIfPresent("syntheticSbomService", failing);

		String entry = computeAndReadEntry(r);

		assertEquals(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE", entry);
		assertEquals(PAST_THRESHOLD + 1, reload(r).getFlowControl().metricsComputeFailureCount(),
				"the compute fenced as usual");
	}

	@Test
	public void slowExplainer_isCutAtTheBudget_andRendersUnavailable() {
		Organization org = testInitializer.obtainOrganization();
		UUID r = stalled(saveScanPendingRelease(org.getUuid(), new ArrayList<>()));
		UUID bom = saveUnscannedBomArtifact(org.getUuid());
		attachArtifact(r, bom);
		// The explain does not return before the assertions below are done (or 10 s): far past the budget, and a
		// report that waited for it would take the full 10 s. Released at the end so no thread is left sleeping.
		CountDownLatch explainMayReturn = new CountDownLatch(1);
		SyntheticSbomService slow = mock(SyntheticSbomService.class);
		when(slow.explainArtifactScanStatus(any(ArtifactData.class))).thenAnswer(inv -> {
			explainMayReturn.await(10, TimeUnit.SECONDS);
			return null;
		});
		setIfPresent("syntheticSbomService", slow);
		setIfPresent("stallExplainBudget", Duration.ofMillis(300));

		try {
			long started = System.nanoTime();
			String entry = computeAndReadEntry(r);
			long tookMs = (System.nanoTime() - started) / 1_000_000;

			assertEquals(r + " BOM_UNSCANNED boms=[" + bom + "] blocker=UNAVAILABLE", entry);
			assertTrue(tookMs < 4_000, "the report did not wait for the slow explain: " + tookMs + " ms");
		} finally {
			explainMayReturn.countDown();
		}
	}

	// ---- helpers ----

	private UUID stalled(Release r) {
		r.setFlowControl(fcWithFailures(PAST_THRESHOLD));
		return releaseRepository.save(r).getUuid();
	}

	/** Open an elapsed window, compute, and return the one sample entry of the release on the one line. */
	@SuppressWarnings("unchecked")
	private String computeAndReadEntry(UUID releaseUuid) {
		((AtomicReference<Instant>) ReflectionTestUtils.getField(target, "lastStallReport"))
				.set(Instant.now().minusSeconds(7200));
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(reload(releaseUuid).getUuid());
		List<String> lines = stallLines();
		assertEquals(1, lines.size(), "one stall line for the elapsed window: " + lines);
		String line = lines.get(0);
		assertTrue(line.matches("\\[METRICS-STALLED\\] windowSec=\\d+ stalledComputes=\\d+ maxAttempts=\\d+ "
				+ "childNudges=\\d+ sample=\\[.*\\]"), "the fields before sample are unchanged: " + line);
		String sample = line.substring(line.indexOf("sample=[") + "sample=[".length(), line.length() - 1);
		List<String> entries = List.of(sample.split("; "));
		assertEquals(1, entries.size(), "only this release was recorded: " + line);
		return entries.get(0);
	}

	private static List<String> listed(String entry, String key) {
		Matcher m = Pattern.compile(key + "=\\[([^\\]]*)\\]").matcher(entry);
		assertTrue(m.find(), key + " listed: " + entry);
		return List.of(m.group(1).split(","));
	}

	private Release reload(UUID releaseUuid) {
		return releaseRepository.findById(releaseUuid).orElseThrow();
	}

	private List<String> stallLines() {
		synchronized (computeLog.events) {
			return computeLog.events.stream()
					.filter(e -> e.getLevel() == Level.ERROR)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(msg -> msg.contains(STALLED))
					.collect(Collectors.toList());
		}
	}

	/** Clears the sample whatever its collection type, under its own monitor. */
	private void clearSample() {
		Object sample = ReflectionTestUtils.getField(target, "stallSample");
		synchronized (sample) {
			if (sample instanceof Map<?, ?> m) m.clear();
			else ((Collection<?>) sample).clear();
		}
	}

	private Object fieldOrNull(String name) {
		Field f = ReflectionUtils.findField(target.getClass(), name);
		return null == f ? null : ReflectionTestUtils.getField(target, name);
	}

	private void setIfPresent(String name, Object value) {
		if (null != ReflectionUtils.findField(target.getClass(), name)) ReflectionTestUtils.setField(target, name, value);
	}

	private static org.apache.logging.log4j.core.Logger computeLogger() {
		return (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}
}
