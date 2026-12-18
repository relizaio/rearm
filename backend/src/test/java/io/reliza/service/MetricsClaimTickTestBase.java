/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.repositories.ReleaseRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-329 (architecture round 2, section 4, rig B): the release metrics tick with its claim. The tick is
 * called directly with {@code (102, 51, 60)}, scheduling off; the compute is a spy that records each
 * attempt (release and thread) and then does what the test asks, by default return false without a
 * write. This is the rig of {@link MetricsRecentLaneTickTest} (same context: same spy, same property).
 *
 * <p>The shared test database holds other classes' pool rows, so own rows are touched more than two
 * hours ago and every row asserts, before the tick, that the finders list what it relies on.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public abstract class MetricsClaimTickTestBase {

	protected static final int LIMIT = 102;
	protected static final int RECENT_LIMIT = SchedulingService.METRICS_RECENT_BATCH_LIMIT;
	protected static final int WINDOW = SchedulingService.METRICS_RECENT_WINDOW_MINUTES;
	protected static final String TAG = "[METRICS-UNFINISHED]";

	@Autowired protected ReleaseService releaseService;
	@Autowired protected ReleaseRepository releaseRepository;
	@Autowired protected TestInitializer testInitializer;
	@Autowired protected JdbcTemplate jdbc;

	@MockitoSpyBean protected ReleaseMetricsComputeService releaseMetricsComputeService;

	/** One call of the compute: which release, on which thread. */
	protected record Attempt(UUID release, String thread) {}

	protected UUID org;
	private final List<Attempt> attempted = new LinkedList<>();
	/** What the spied compute does after recording the attempt; may throw. */
	protected volatile Function<UUID, Boolean> computeBehaviour;
	protected Object releaseServiceTarget;
	private Object realRepository;

	protected static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new LinkedList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
		List<LogEvent> snapshot() {
			synchronized (events) { return new ArrayList<>(events); }
		}
	}

	@BeforeEach
	void setUpTick() {
		org = testInitializer.obtainOrganization().getUuid();
		synchronized (attempted) { attempted.clear(); }
		computeBehaviour = r -> false;
		doAnswer(inv -> {
			UUID r = inv.getArgument(0);
			synchronized (attempted) { attempted.add(new Attempt(r, Thread.currentThread().getName())); }
			return computeBehaviour.apply(r);
		}).when(releaseMetricsComputeService).computeReleaseMetricsOnRescan(any(UUID.class));
		releaseServiceTarget = AopTestUtils.getUltimateTargetObject(releaseService);
		realRepository = ReflectionTestUtils.getField(releaseServiceTarget, "repository");
	}

	@AfterEach
	void tearDownTick() {
		ReflectionTestUtils.setField(releaseServiceTarget, "repository", realRepository);
		Mockito.reset(releaseMetricsComputeService);
		jdbc.update("DELETE FROM rearm.releases WHERE record_data->>'org' = ?", org.toString());
	}

	protected void tick() {
		releaseService.computeMetricsForAllUnprocessedReleases(LIMIT, RECENT_LIMIT, WINDOW);
	}

	/** Runs the tick with the ReleaseService logger captured and returns its events. */
	protected List<LogEvent> tickCapturingLog() {
		return capturingLog(this::tick);
	}

	/** Runs {@code body} with the ReleaseService logger captured and returns its events. */
	protected static List<LogEvent> capturingLog(Runnable body) {
		CapturingAppender log = new CapturingAppender();
		log.start();
		Logger logger = (Logger) LogManager.getLogger(ReleaseService.class);
		logger.addAppender(log);
		try {
			body.run();
		} finally {
			logger.removeAppender(log);
			log.stop();
		}
		return log.snapshot();
	}

	/** The repository of the tick replaced by a mock that delegates to the real one; restored after the test. */
	protected ReleaseRepository failingRepository() {
		ReleaseRepository failing = Mockito.mock(ReleaseRepository.class,
				AdditionalAnswers.delegatesTo((ReleaseRepository) realRepository));
		ReflectionTestUtils.setField(releaseServiceTarget, "repository", failing);
		return failing;
	}

	protected List<Attempt> attemptsSnapshot() {
		synchronized (attempted) { return new ArrayList<>(attempted); }
	}

	protected List<UUID> attemptedReleases() {
		List<UUID> out = new ArrayList<>();
		for (Attempt a : attemptsSnapshot()) out.add(a.release());
		return out;
	}

	protected List<UUID> byUpdate() {
		return ReleaseMetricsClaimTestSupport.uuids(releaseRepository.findReleasesForMetricsComputeByUpdate(LIMIT));
	}

	protected List<UUID> recent() {
		return ReleaseMetricsClaimTestSupport.uuids(releaseRepository.findReleasesForMetricsComputeRecent(WINDOW, RECENT_LIMIT));
	}

	/** n own pool releases touched more than two hours ago, the last of them the oldest-touched. */
	protected List<UUID> ownLongAgo(int n) {
		List<UUID> own = ReleaseMetricsClaimTestSupport.seedEligibleReleases(jdbc, org, n, "3 hours", "2 hours");
		List<UUID> youngestFirst = new ArrayList<>(own);
		ReleaseMetricsClaimTestSupport.touchedLongAgo(jdbc, youngestFirst);
		return own;
	}

	protected String normalLeftovers(String what) {
		Long old = jdbc.queryForObject("SELECT count(*) FROM rearm.releases WHERE record_data->>'org' <> ?"
				+ " AND last_updated_date < now() - interval '2 hours'"
				+ " AND last_updated_date > to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0))",
				Long.class, org.toString());
		return "precondition: " + what + "; the shared test database holds leftover eligible rows touched more than"
				+ " two hours ago (count = " + old + ")";
	}

	/** The ERROR events of the tag that name {@code release} and contain {@code fragment}. */
	protected static long linesNaming(List<LogEvent> events, UUID release, String fragment) {
		return events.stream().filter(e -> e.getLevel() == Level.ERROR).map(e -> e.getMessage().getFormattedMessage())
				.filter(m -> m.contains(TAG) && m.contains(release.toString()) && m.contains(fragment)).count();
	}
}
