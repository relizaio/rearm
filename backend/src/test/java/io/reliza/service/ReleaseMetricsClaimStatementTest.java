/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static io.reliza.service.ReleaseMetricsClaimTestSupport.claimedUntilText;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.failureCount;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.flowControlText;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.hasClaimKey;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.lapseClaim;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.secondsAhead;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.seedEligibleReleases;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.unfinishedCount;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.uuids;
import static io.reliza.service.ReleaseMetricsClaimTestSupport.writeDiedState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.MetricsComputeCandidate;
import io.reliza.repositories.ReleaseRepository.MetricsComputeHold;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * TPF-329 (architecture round 2, section 4, rig A): the claim statements of the release metrics tick
 * against the database, over own rows of an own organization. T-3200 to T-3208 and T-3225. The shared
 * test database holds other classes' pool rows, so membership is asked with a limit above the eligible
 * count and every "not listed" row has a control that is listed.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class ReleaseMetricsClaimStatementTest {

	private static final String OTHER_KEY_JSON = "{\"sbomReconcileRequestedAt\": \"2026-12-08 04:00:00+00\"}";

	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private TestInitializer testInitializer;
	@Autowired private JdbcTemplate jdbc;

	private UUID org;

	@BeforeEach
	void ownOrg() {
		org = testInitializer.obtainOrganization().getUuid();
	}

	@AfterEach
	void deleteOwnRows() {
		jdbc.update("DELETE FROM rearm.releases WHERE record_data->>'org' = ?", org.toString());
	}

	private UUID poolRelease() {
		return seedEligibleReleases(jdbc, org, 1, "0 seconds", "0 seconds").get(0);
	}

	private void setFlowControl(UUID release, String json) {
		jdbc.update("UPDATE rearm.releases SET flow_control = CAST(? AS jsonb) WHERE uuid = ?", json, release);
	}

	/** The JSON of a claim and a delay, as the statements write them. */
	private static String claimAndDelay(int unfinished, int failures) {
		return "{\"metricsComputeClaimedUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeUnfinishedCount\": "
				+ unfinished + ", \"metricsComputeSkipUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeFailureCount\": "
				+ failures + "}";
	}

	/** T-3200: a first claim writes the count 1 and the hold from now(), and nothing else. */
	@Test
	void t3200_aClaimWritesTheCountAndTheHold() {
		UUID r = poolRelease();
		setFlowControl(r, OTHER_KEY_JSON);

		assertEquals(1, releaseRepository.claimMetricsCompute(r, 600));

		assertEquals(1, unfinishedCount(jdbc, r));
		double ahead = secondsAhead(jdbc, r, "metricsComputeClaimedUntil");
		assertTrue(ahead > 590 && ahead < 610, "the hold is about 600 s from now(): " + ahead);
		assertNull(failureCount(jdbc, r), "no failure count");
		assertNull(jdbc.queryForObject("SELECT flow_control->>'metricsComputeSkipUntil' FROM rearm.releases WHERE uuid = ?",
				String.class, r), "no delay");
		assertEquals("2026-12-08 04:00:00+00", jdbc.queryForObject(
				"SELECT flow_control->>'sbomReconcileRequestedAt' FROM rearm.releases WHERE uuid = ?", String.class, r),
				"the other key is kept");
	}

	/** T-3201: a second claim while the first holds is refused and changes nothing. */
	@Test
	void t3201_aSecondClaimIsRefused() {
		UUID r = poolRelease();
		assertEquals(1, releaseRepository.claimMetricsCompute(r, 600));
		String instant = claimedUntilText(jdbc, r);

		assertEquals(0, releaseRepository.claimMetricsCompute(r, 600));

		assertEquals(1, unfinishedCount(jdbc, r), "the count is still 1");
		assertEquals(instant, claimedUntilText(jdbc, r), "the stored instant is unchanged");
	}

	/** T-3202: concurrent claims of one release: exactly one wins. */
	@Test
	void t3202_concurrentClaimsHaveOneWinner() throws Exception {
		UUID r = poolRelease();
		int racers = 8;
		assertEquals(1, countWinners(r, racers), "exactly one concurrent claim may win");
		assertEquals(1, unfinishedCount(jdbc, r), "and the count is 1, not the number of racers");
	}

	/** T-3203: a lapsed claim can be taken again; the count carries on. */
	@Test
	void t3203_aLapsedClaimIsTakenAndTheCountCarriesOn() {
		UUID r = poolRelease();
		writeDiedState(jdbc, r, 3);
		lapseClaim(jdbc, r);

		assertEquals(1, releaseRepository.claimMetricsCompute(r, 4800));

		assertEquals(4, unfinishedCount(jdbc, r));
		double ahead = secondsAhead(jdbc, r, "metricsComputeClaimedUntil");
		assertTrue(ahead > 4790 && ahead < 4810, "the hold is about 4800 s from now(): " + ahead);
	}

	/** T-3204: a held release is in neither finder and not eligible; after its hold it is, with its count. */
	@Test
	void t3204_aHeldReleaseIsInNoFinderUntilItsHoldPasses() {
		UUID r = poolRelease();
		UUID s = poolRelease();
		for (UUID u : List.of(r, s)) {
			assertTrue(releaseRepository.isEligibleForMetricsComputeByUpdate(u), "precondition: eligible");
			assertTrue(byUpdate().contains(u), "precondition: in the by-update finder");
			assertTrue(recent().contains(u), "precondition: in the recent finder");
		}

		writeDiedState(jdbc, r, 1);

		assertFalse(releaseRepository.isEligibleForMetricsComputeByUpdate(r), "R is held: not eligible");
		assertFalse(byUpdate().contains(r), "R is held: not in the by-update finder");
		assertFalse(recent().contains(r), "R is held: not in the recent finder");
		assertTrue(releaseRepository.isEligibleForMetricsComputeByUpdate(s), "S, without the state, is still eligible");
		assertTrue(byUpdate().contains(s), "S is still in the by-update finder");
		assertTrue(recent().contains(s), "S is still in the recent finder");

		lapseClaim(jdbc, r);

		assertTrue(releaseRepository.isEligibleForMetricsComputeByUpdate(r), "after its hold R is eligible");
		assertTrue(byUpdate().contains(r), "after its hold R is in the by-update finder");
		List<MetricsComputeCandidate> recent = releaseRepository.findReleasesForMetricsComputeRecent(60, membershipLimit());
		MetricsComputeCandidate candidate = recent.stream().filter(c -> r.equals(c.getUuid())).findFirst().orElse(null);
		assertNotNull(candidate, "after its hold R is in the recent finder");
		assertEquals(1, candidate.getMetricsComputeUnfinishedCount(), "and its candidate carries the unfinished count");
	}

	/** T-3205: the held read lists a held pool release, not an unclaimed, lapsed or settled one. */
	@Test
	void t3205_theHeldReadListsHeldPoolReleasesOnly() {
		UUID r = poolRelease();
		UUID s = poolRelease();
		UUID e = poolRelease();
		UUID q = poolRelease();
		writeDiedState(jdbc, r, 1);
		writeDiedState(jdbc, e, 2);
		lapseClaim(jdbc, e);
		writeDiedState(jdbc, q, 1);
		jdbc.update("UPDATE rearm.releases SET metrics = jsonb_build_object('lastScanned',"
				+ " extract(epoch from now() + interval '1 day')) WHERE uuid = ?", q);
		Long held = jdbc.queryForObject("SELECT count(*) FROM rearm.releases"
				+ " WHERE flow_control->>'metricsComputeClaimedUntil' IS NOT NULL", Long.class);

		List<MetricsComputeHold> holds = releaseRepository.findReleasesHeldByMetricsComputeClaim((int) (held + 10));

		MetricsComputeHold forR = holds.stream().filter(h -> r.equals(h.getUuid())).findFirst().orElse(null);
		assertNotNull(forR, "R, held and in the pool, is listed");
		assertEquals(1, forR.getUnfinishedCount());
		assertTrue(forR.getClaimedUntil().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"),
				"the instant is a UTC instant text: " + forR.getClaimedUntil());
		Double gap = jdbc.queryForObject("SELECT abs(extract(epoch from (flow_control->>'metricsComputeClaimedUntil')::timestamptz"
				+ " - CAST(? AS timestamptz))) FROM rearm.releases WHERE uuid = ?", Double.class, forR.getClaimedUntil(), r);
		assertTrue(gap < 1.0, "the text is the stored instant in UTC, to the second: " + gap);
		List<UUID> listed = holds.stream().map(MetricsComputeHold::getUuid).toList();
		assertFalse(listed.contains(s), "S has no claim");
		assertFalse(listed.contains(e), "E's claim has lapsed");
		assertFalse(listed.contains(q), "Q is held but settled, outside the pool (the limit of the read)");
	}

	/** T-3206: the incomplete record removes the claim and counts once; without a claim it is as today. */
	@Test
	void t3206_theIncompleteRecordRemovesTheClaimAndCountsOnce() {
		UUID a = poolRelease();
		setFlowControl(a, "{\"metricsComputeClaimedUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeUnfinishedCount\": 2,"
				+ " \"metricsComputeFailureCount\": 3}");
		releaseRepository.recordMetricsComputeIncomplete(a, 120);
		assertEquals(4, failureCount(jdbc, a));
		double ahead = secondsAhead(jdbc, a, "metricsComputeSkipUntil");
		assertTrue(ahead > 110 && ahead < 130, "the delay is about 120 s: " + ahead);
		assertFalse(hasClaimKey(jdbc, a), "the claim keys are gone");

		UUID b = poolRelease();
		setFlowControl(b, "{\"metricsComputeFailureCount\": 3}");
		releaseRepository.recordMetricsComputeIncomplete(b, 120);
		assertEquals(4, failureCount(jdbc, b), "as today");
		assertFalse(hasClaimKey(jdbc, b));
	}

	/** T-3207: the clear removes delay and claim, whichever is there, and leaves another key alone. */
	@Test
	void t3207_theClearRemovesDelayAndClaim() {
		String claimOnly = "{\"sbomReconcileRequestedAt\": \"2026-12-08 04:00:00+00\","
				+ " \"metricsComputeClaimedUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeUnfinishedCount\": 1}";
		String claimAndDelay = "{\"sbomReconcileRequestedAt\": \"2026-12-08 04:00:00+00\","
				+ " \"metricsComputeClaimedUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeUnfinishedCount\": 1,"
				+ " \"metricsComputeSkipUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeFailureCount\": 2}";
		String delayOnly = "{\"sbomReconcileRequestedAt\": \"2026-12-08 04:00:00+00\","
				+ " \"metricsComputeSkipUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeFailureCount\": 2}";
		for (String state : List.of(claimOnly, claimAndDelay, delayOnly, OTHER_KEY_JSON)) {
			UUID r = poolRelease();
			setFlowControl(r, state);
			releaseRepository.clearMetricsComputeBackoff(r);
			assertTrue(Boolean.TRUE.equals(jdbc.queryForObject("SELECT flow_control = CAST(? AS jsonb) FROM rearm.releases"
					+ " WHERE uuid = ?", Boolean.class, OTHER_KEY_JSON, r)),
					"from " + state + " the other key alone is left: " + flowControlText(jdbc, r));
		}
		UUID fifth = poolRelease();
		setFlowControl(fifth, "{\"metricsComputeClaimedUntil\": \"2099-01-01 00:00:00+00\", \"metricsComputeUnfinishedCount\": 1}");
		releaseRepository.clearMetricsComputeBackoff(fifth);
		assertNull(flowControlText(jdbc, fifth), "a column holding only the claim becomes SQL null");
	}

	/** T-3208: the drop removes the claim only; a second drop matches nothing. */
	@Test
	void t3208_theDropRemovesTheClaimOnly() {
		UUID r = poolRelease();
		setFlowControl(r, claimAndDelay(2, 3));

		assertEquals(1, releaseRepository.dropMetricsComputeClaim(r));
		assertFalse(hasClaimKey(jdbc, r), "the claim keys are gone");
		assertEquals(3, failureCount(jdbc, r), "the failure count is unchanged");
		assertEquals("2099-01-01 00:00:00+00", jdbc.queryForObject(
				"SELECT flow_control->>'metricsComputeSkipUntil' FROM rearm.releases WHERE uuid = ?", String.class, r),
				"the delay is unchanged");
		String after = flowControlText(jdbc, r);

		assertEquals(0, releaseRepository.dropMetricsComputeClaim(r));
		assertEquals(after, flowControlText(jdbc, r), "the row is unchanged");
	}

	/** T-3225: claim and drop of a uuid that is no release answer 0 and do not throw. */
	@Test
	void t3225_anUnknownReleaseAnswersZero() {
		UUID unknown = UUID.randomUUID();
		assertEquals(0, releaseRepository.claimMetricsCompute(unknown, 600));
		assertEquals(0, releaseRepository.dropMetricsComputeClaim(unknown));
	}

	// ---- helpers ----

	private int membershipLimit() {
		return (int) releaseRepository.countReleasesEligibleForMetricsCompute() + 10;
	}

	private List<UUID> byUpdate() {
		return uuids(releaseRepository.findReleasesForMetricsComputeByUpdate(membershipLimit()));
	}

	private List<UUID> recent() {
		return uuids(releaseRepository.findReleasesForMetricsComputeRecent(60, membershipLimit()));
	}

	/** Fires {@code racers} simultaneous claims at one release and returns how many won. */
	private int countWinners(UUID release, int racers) throws Exception {
		CountDownLatch gate = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(racers);
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < racers; i++) {
				results.add(pool.submit(() -> {
					gate.await();
					return releaseRepository.claimMetricsCompute(release, 600);
				}));
			}
			gate.countDown();
			int won = 0;
			for (Future<Integer> f : results) {
				won += f.get(60, TimeUnit.SECONDS);
			}
			return won;
		} finally {
			pool.shutdownNow();
		}
	}
}
