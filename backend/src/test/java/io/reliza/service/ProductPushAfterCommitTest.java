/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FlowControl;
import io.reliza.model.Release;
import io.reliza.testsupport.CapturedLoggerLevel;

/**
 * TPF-272: the containing-product push and the TPF-68 nudge run after the commit of the compute that
 * caused them, each in transactions of their own, and nothing runs on a rollback. Each case runs the
 * compute inside an outer {@link TransactionTemplate} so the test can look at the rows while the
 * compute's transaction is still open (the compute joins it), then again after it committed.
 */
class ProductPushAfterCommitTest extends ProductPushTestBase {

	private static final String NUDGE = "[METRICS-NUDGE]";

	// ---- T-1341: the rescan path pushes after the commit, holding no product lock in it ----

	@Test
	void t1341_theRescanPushRunsAfterTheCommit_andUnfencesAFencedProduct() throws Exception {
		Fixture f = fixtureF();
		releaseRepository.recordMetricsComputeIncomplete(f.p2(), 3600);
		assertFalse(queued(f.p2()), "sanity: P2 is fenced out of the pool");
		changeA1(f);
		Instant p1Before = lastUpdated(f.p1());

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(f.c1()),
					"sanity: C1's metrics changed");
			assertNotLocked(f.p1());
			assertNotLocked(f.p2());
			assertEquals(p1Before, lastUpdated(f.p1()),
					"nothing touched P1 while the child's transaction is open");
		});

		assertTrue(queued(f.p1()), "after the commit P1 is back in the BY_UPDATE pool");
		assertTrue(queued(f.p2()), "after the commit the fenced P2 is back in the pool");
		assertFenceDropped(f.p2());
		tick(f.p1());
		assertTrue(hasFinding(f.p1(), f.f2()), "P1's next compute sees the child's new finding");
	}

	// ---- T-1342: a rolled back child compute pushes nothing ----

	@Test
	void t1342_aRolledBackChildComputePushesNothing() throws Exception {
		Fixture f = fixtureF();
		releaseRepository.recordMetricsComputeIncomplete(f.p2(), 3600);
		changeA1(f);
		Instant p1Before = lastUpdated(f.p1());
		String p2FlowControlBefore = flowControlText(f.p2());

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnRescan(f.c1()),
					"sanity: C1's metrics changed");
			status.setRollbackOnly();
		});

		assertEquals(p1Before, lastUpdated(f.p1()), "P1 was not touched");
		assertEquals(p2FlowControlBefore, flowControlText(f.p2()), "P2's fence was not dropped");
		assertFalse(queued(f.p1()), "P1 is still settled");
		assertFalse(hasFinding(f.c1(), f.f2()), "the child's write rolled back");
	}

	// ---- T-1343: the triage path pushes after the commit too ----

	@Test
	void t1343_theTriagePushRunsAfterTheCommit() throws Exception {
		Fixture f = fixtureF();
		String c1BeforeAnalysis = metricsText(f.c1());
		analyse(f.org(), AnalysisScope.RELEASE, f.c1(), f.f1(), AnalysisState.FALSE_POSITIVE);
		for (int i = 0; i < 3 && queued(f.p1()); i++) {
			tick(f.p1());
		}
		assertFalse(queued(f.p1()), "sanity: P1 is settled again after the analysis");
		// The triage compute must see a change: C1's stored metrics go back to before the analysis.
		jdbc.update("UPDATE rearm.releases SET metrics = CAST(? AS jsonb) WHERE uuid = ?", c1BeforeAnalysis, f.c1());

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(
					releaseRepository.findById(f.c1()).orElseThrow()), "sanity: the triage compute changed C1");
			assertNotLocked(f.p1());
		});

		assertTrue(queued(f.p1()), "after the commit the triage push put P1 back in the pool");
	}

	// ---- T-1344: the nudge runs after the product's commit, at most once per child per hour ----

	private CapturingAppender computeLog;
	private Level computeLevelBefore;

	@BeforeEach
	void attachAppender() {
		computeLog = new CapturingAppender();
		computeLog.start();
		computeLogger().addAppender(computeLog);
		computeLevelBefore = CapturedLoggerLevel.atLeast(ReleaseMetricsComputeService.class, Level.INFO);
	}

	@AfterEach
	void detachAppender() {
		computeLogger().removeAppender(computeLog);
		CapturedLoggerLevel.restore(ReleaseMetricsComputeService.class, computeLevelBefore);
		computeLog.stop();
	}

	@Test
	void t1344_theNudgeRunsAfterTheProductCommit_onceAnHourWhateverTheComputes() throws Exception {
		UUID org = org();
		UUID c = settledUnhealableChild(org);
		UUID p = productAtTheCapOver(org, c);
		long before = childNudges();

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
			assertNotLocked(c);
			assertFalse(queued(c), "the child is not nudged while the product's transaction is open");
		});

		assertTrue(queued(c), "after the product's commit the child is back in the pool");
		assertEquals(before + 1, childNudges(), "one nudge");
		List<String> lines = nudgeLines(p);
		assertEquals(1, lines.size(), "one " + NUDGE + " line: " + lines);
		assertTrue(lines.get(0).contains(c.toString()), "the line names the child: " + lines.get(0));

		// The next ticks: the child settles again without firstScanned, and the product is computed
		// again at the cap with its fence not lapsed, as the eager product pass does.
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(c);
		assertFalse(queued(c), "sanity: the child settled again");
		assertNull(metricsOf(c).getFirstScanned(), "sanity: the child is still unscanned");
		FlowControl fence = releaseRepository.findById(p).orElseThrow().getFlowControl();
		assertNotNull(fence.metricsComputeSkipUntil(), "sanity: the product is fenced");
		assertTrue(ReleaseMetricsComputeService.isAtMetricsComputeBackoffCap(fence), "sanity: still at the cap");
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
		assertEquals(before + 1, childNudges(), "no second nudge within the hour");
		assertEquals(1, nudgeLines(p).size(), "no new " + NUDGE + " line: " + nudgeLines(p));
		assertFalse(queued(c), "the child stays settled");

		// An hour later the product, its fence still not lapsed, nudges the child once more.
		recentChildNudges().put(c, Instant.now().minus(Duration.ofHours(2)));
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(p);
		assertEquals(before + 2, childNudges(), "the second nudge, once the hour is up");
		assertEquals(2, nudgeLines(p).size(), "a second " + NUDGE + " line: " + nudgeLines(p));
		assertTrue(queued(c), "the child is back in the pool");
	}

	/**
	 * A DRAFT release with no BOM, computed and settled: it can never derive firstScanned (the no-BOM
	 * anchor is lifecycle-gated), so its own compute settles it again, as in ProductChildNudgeIntegrationTest.
	 */
	private UUID settledUnhealableChild(UUID org) {
		Release r = bareRelease(org, "DRAFT", new ArrayList<>());
		UUID c = releaseRepository.save(r).getUuid();
		releaseMetricsComputeService.computeReleaseMetricsOnRescan(c);
		releaseRepository.touchLastScanned(c);
		assertFalse(queued(c), "sanity: settled");
		assertNull(metricsOf(c).getFirstScanned(), "sanity: unscanned");
		return c;
	}

	/** A product over {@code child} with 11 incomplete attempts recorded and the last fence just lapsed. */
	private UUID productAtTheCapOver(UUID org, UUID child) {
		Map<String, Object> entry = new HashMap<>();
		entry.put("release", child.toString());
		entry.put("deliverables", new ArrayList<>());
		List<Map<String, Object>> parents = new ArrayList<>();
		parents.add(entry);
		Release p = bareRelease(org, "ASSEMBLED", parents);
		String lapsed = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1).format(PG_TIMESTAMPTZ);
		p.setFlowControl(new FlowControl(null, null, null, null, null, null, null, null, null, null, lapsed, 11,
				null, null, null, null, null, null, null, null, null, null, null));
		return releaseRepository.save(p).getUuid();
	}

	private static Release bareRelease(UUID org, String lifecycle, List<Map<String, Object>> parentReleases) {
		Release r = new Release();
		r.setUuid(UUID.randomUUID());
		r.setCreatedDate(ZonedDateTime.now());
		r.setLastUpdatedDate(ZonedDateTime.now());
		r.setSchemaVersion(0);
		Map<String, Object> recordData = new HashMap<>();
		recordData.put("org", org.toString());
		recordData.put("lifecycle", lifecycle);
		recordData.put("artifacts", new ArrayList<String>());
		recordData.put("parentReleases", parentReleases);
		r.setRecordData(recordData);
		r.setMetrics(new HashMap<>());
		return r;
	}

	/** Postgres timestamptz text, the shape recordMetricsComputeIncomplete stores. */
	private static final DateTimeFormatter PG_TIMESTAMPTZ = new DateTimeFormatterBuilder()
			.appendPattern("yyyy-MM-dd HH:mm:ss")
			.optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
			.appendOffset("+HH:mm", "Z")
			.toFormatter();

	private long childNudges() {
		return ((AtomicLong) ReflectionTestUtils.getField(releaseMetricsComputeService, "childNudges")).get();
	}

	@SuppressWarnings("unchecked")
	private Map<UUID, Instant> recentChildNudges() {
		return (Map<UUID, Instant>) ReflectionTestUtils.getField(releaseMetricsComputeService, "recentChildNudges");
	}

	private void assertFenceDropped(UUID release) {
		FlowControl fc = releaseRepository.findById(release).orElseThrow().getFlowControl();
		assertTrue(fc == null || (fc.metricsComputeSkipUntil() == null && fc.metricsComputeFailureCount() == null),
				"the fence and its failure count are dropped: " + fc);
	}

	/** Minimal in-memory appender, as in ProductChildNudgeIntegrationTest. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	private static Logger computeLogger() {
		return (Logger) LogManager.getLogger(ReleaseMetricsComputeService.class);
	}

	private List<String> nudgeLines(UUID product) {
		synchronized (computeLog.events) {
			return computeLog.events.stream()
					.filter(e -> e.getLevel() == Level.INFO)
					.map(e -> e.getMessage().getFormattedMessage())
					.filter(msg -> msg.contains(NUDGE) && msg.contains(product.toString()))
					.collect(Collectors.toList());
		}
	}
}
