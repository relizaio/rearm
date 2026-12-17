/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static io.reliza.service.ReleaseMetricsClaimTestSupport.claimedUntilText;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.failureCount;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.hasClaimKey;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.lapseClaim;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.secondsAhead;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.unfinishedCount;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.writeDiedState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.repositories.ReleaseRepository.MetricsComputeCandidate;

/**
 * TPF-329 (architecture round 2, section 4, rig B): the tick with its claim. T-3210 to T-3213, T-3217 and
 * T-3218; the failure seams and the log rate are in {@link MetricsClaimTickFailureTest}.
 */
public class MetricsClaimTickTest extends MetricsClaimTickTestBase {

	/** T-3210: a held release is not attempted, and the release behind it is, in the same tick. */
	@Test
	void t3210_aHeldReleaseIsSkippedAndTheOneBehindItRuns() {
		List<UUID> own = ownLongAgo(2);
		UUID y = own.get(0);
		UUID x = own.get(1);
		List<UUID> byUpdate = byUpdate();
		assertTrue(byUpdate.contains(x) && byUpdate.contains(y), normalLeftovers("X and Y are not both in the lane's "
				+ LIMIT));
		assertTrue(byUpdate.indexOf(x) < byUpdate.indexOf(y), "precondition: X is ahead of Y");

		writeDiedState(jdbc, x, 1);
		String instant = claimedUntilText(jdbc, x);

		tick();

		List<UUID> seen = attemptedReleases();
		assertEquals(1, Collections.frequency(seen, y), "Y, behind X, is attempted once");
		assertFalse(seen.contains(x), "X, held, is not attempted");
		assertEquals(1, unfinishedCount(jdbc, x), "X's count is unchanged");
		assertEquals(instant, claimedUntilText(jdbc, x), "X's instant is unchanged");
	}

	/** T-3211: after its hold, a release with an unfinished attempt runs alone, after the shards, on the tick's thread. */
	@Test
	void t3211_aRetryRunsAloneAfterTheShards() {
		List<UUID> own = ownLongAgo(5);
		UUID x = own.get(4);
		List<UUID> unclaimed = own.subList(0, 4);
		writeDiedState(jdbc, x, 1);
		lapseClaim(jdbc, x);
		List<UUID> byUpdate = byUpdate();
		assertTrue(byUpdate.containsAll(own), normalLeftovers("not all five own rows are in the lane's " + LIMIT));
		for (UUID u : unclaimed) {
			assertTrue(byUpdate.indexOf(x) < byUpdate.indexOf(u), "precondition: X is first among the own rows");
		}
		String testThread = Thread.currentThread().getName();

		List<LogEvent> events = tickCapturingLog();

		List<Attempt> attempts = attemptsSnapshot();
		List<UUID> seen = attemptedReleases();
		assertEquals(1, Collections.frequency(seen, x), "X is attempted once");
		Attempt ofX = attempts.get(seen.indexOf(x));
		assertEquals(testThread, ofX.thread(), "X runs on the tick's own thread");
		assertFalse(ofX.thread().startsWith("metrics-compute-"), "not on a worker");
		boolean onAWorker = false;
		for (UUID u : unclaimed) {
			assertTrue(seen.contains(u), "every unclaimed own row is attempted");
			assertTrue(seen.indexOf(u) < seen.indexOf(x), "X comes after every unclaimed own row");
			onAWorker |= attempts.get(seen.indexOf(u)).thread().startsWith("metrics-compute-");
		}
		assertTrue(onAWorker, "control: the lane was dealt to the workers");
		assertEquals(1, linesNaming(events, x, "computing again after 1 unfinished attempt(s)"), "one L2 line names X");
	}

	/** T-3212: the eager product pass reads no condition, so only the refused claim keeps a held product out. */
	@Test
	void t3212_theClaimRefusesAHeldProductOfTheEagerPass() {
		UUID c = ReleaseMetricsClaimTestSupport.seedEligibleReleases(jdbc, org, 1, "3 hours", "2 hours").get(0);
		UUID p = settledProductOver(c);
		UUID p2 = settledProductOver(c);
		writeDiedState(jdbc, p, 2);
		String instant = claimedUntilText(jdbc, p);
		List<MetricsComputeCandidate> candidates = releaseRepository.findProductMetricsCandidatesByRelease(org.toString(),
				c.toString());
		List<UUID> read = ReleaseMetricsClaimTestSupport.uuids(candidates);
		assertTrue(read.contains(p) && read.contains(p2), "precondition: the product read returns P and P2: " + read);

		List<LogEvent> events = capturingLog(() -> ReflectionTestUtils.invokeMethod(releaseServiceTarget,
				"computeMetricsForReleaseList", candidates, ConcurrentHashMap.<UUID>newKeySet()));

		List<UUID> seen = attemptedReleases();
		assertTrue(seen.contains(p2), "P2 is attempted");
		assertFalse(seen.contains(p), "P, held, is not attempted");
		assertEquals(2, unfinishedCount(jdbc, p), "P's count is unchanged");
		assertEquals(instant, claimedUntilText(jdbc, p), "P's instant is unchanged");
		assertEquals(1, linesNaming(events, p, "not computed in this pass"), "one L3 line names P");
	}

	/** T-3213: a compute that throws gets the delay and the count of today, once, and keeps no claim. */
	@Test
	void t3213_aThrowingComputeIsFencedAsToday() {
		List<UUID> own = ownLongAgo(2);
		UUID y = own.get(0);
		UUID x = own.get(1);
		for (int i = 0; i < 5; i++) releaseRepository.recordMetricsComputeIncomplete(x, 0);
		assertEquals(5, failureCount(jdbc, x), "sanity: X has five failures");
		List<UUID> byUpdate = byUpdate();
		assertTrue(byUpdate.contains(x) && byUpdate.contains(y), normalLeftovers("X and Y are not both in the lane's "
				+ LIMIT));
		Set<UUID> throwing = Set.of(x, y);
		computeBehaviour = r -> {
			if (throwing.contains(r)) throw new IllegalStateException("simulated metrics compute failure");
			return false;
		};

		tick();

		assertTrue(attemptedReleases().containsAll(throwing), "both were attempted");
		assertEquals(6, failureCount(jdbc, x), "X: counted once");
		double ahead = secondsAhead(jdbc, x, "metricsComputeSkipUntil");
		assertTrue(ahead > 50 && ahead < 70, "X: the schedule's 60 s: " + ahead);
		assertFalse(hasClaimKey(jdbc, x), "X keeps no claim");
		assertEquals(1, failureCount(jdbc, y), "Y: counted once");
		assertTrue(releaseRepository.isEligibleForMetricsComputeByUpdate(y), "Y: a free attempt, eligible");
		assertFalse(hasClaimKey(jdbc, y), "Y keeps no claim");
	}

	/** T-3217: the claim is committed before the compute starts, and the loop drops it after a return. */
	@Test
	void t3217_theClaimIsCommittedBeforeTheCompute() throws Exception {
		UUID x = ownLongAgo(1).get(0);
		assertTrue(byUpdate().contains(x), normalLeftovers("X is not in the lane's " + LIMIT));
		List<Integer> countsInside = Collections.synchronizedList(new ArrayList<>());
		List<Double> aheadInside = Collections.synchronizedList(new ArrayList<>());
		ExecutorService other = Executors.newSingleThreadExecutor();
		try {
			computeBehaviour = r -> {
				if (!x.equals(r)) return false;
				try {
					// another thread, so another connection: it cannot join a transaction around the loop
					other.submit(() -> {
						countsInside.add(unfinishedCount(jdbc, x));
						aheadInside.add(secondsAhead(jdbc, x, "metricsComputeClaimedUntil"));
					}).get(30, TimeUnit.SECONDS);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
				return false;
			};

			tick();
		} finally {
			other.shutdownNow();
		}

		assertEquals(List.of(1), countsInside, "inside the compute the committed row carries the claim");
		assertTrue(aheadInside.get(0) > 0, "and its instant is in the future: " + aheadInside.get(0));
		assertFalse(hasClaimKey(jdbc, x), "after the tick no claim key is left");
		assertTrue(releaseRepository.isEligibleForMetricsComputeByUpdate(x), "X is still eligible");
	}

	/** T-3218: a claim is written only for a release that is started. */
	@Test
	void t3218_aReleaseThatIsNotStartedCarriesNoClaim() {
		List<UUID> blockers = ownLongAgo(102);
		List<UUID> own = ReleaseMetricsClaimTestSupport.seedEligibleReleases(jdbc, org, 52, "59 minutes", "0 seconds");
		List<UUID> recent = recent();
		assertEquals(own.subList(0, RECENT_LIMIT), recent, "precondition: the recent lane lists exactly the "
				+ RECENT_LIMIT + " oldest own recent rows");
		assertFalse(byUpdate().contains(own.get(51)), "precondition: the youngest is not in the normal lane");
		assertTrue(blockers.stream().anyMatch(byUpdate()::contains), normalLeftovers("no blocker is in the normal lane"));

		tick();

		Set<UUID> seen = new HashSet<>(attemptedReleases());
		assertFalse(seen.contains(own.get(51)), "the youngest recent row is not attempted");
		assertFalse(hasClaimKey(jdbc, own.get(51)), "and carries no claim");
		int attemptedOwn = 0;
		for (UUID u : own) {
			if (!seen.contains(u)) continue;
			attemptedOwn++;
			assertFalse(hasClaimKey(jdbc, u), "an attempted row keeps no claim after the tick");
		}
		assertEquals(RECENT_LIMIT, attemptedOwn, "control: the lane attempted its cap");
	}

	// ---- helpers ----

	/** A settled product release of the org over {@code child} (lastScanned a day ahead). */
	private UUID settledProductOver(UUID child) {
		return jdbc.queryForObject("INSERT INTO rearm.releases (uuid, revision, schema_version, metrics_revision,"
				+ " created_date, last_updated_date, record_data, metrics) SELECT gen_random_uuid(), 0, 0, 0, now(), now(),"
				+ " jsonb_build_object('org', ?::text, 'lifecycle', 'ASSEMBLED', 'artifacts', '[]'::jsonb,"
				+ " 'parentReleases', jsonb_build_array(jsonb_build_object('release', ?::text))),"
				+ " jsonb_build_object('lastScanned', extract(epoch from now() + interval '1 day')) RETURNING uuid",
				UUID.class, org.toString(), child.toString());
	}
}
