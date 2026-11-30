/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * TPF-271: no compute that does not complete a scan persists a lastScanned other than the stored one,
 * or null when none is stored. Such a write leaves the release in the BY_UPDATE pool exactly as it
 * found it, so its fence keeps meaning something: the incident replay (a product read a child that
 * committed its firstScanned only after), a leaf with one scanned and one unscanned BOM, the triage
 * path, and a product with BOMs of its own.
 */
public class IncompleteComputeLastScannedTest extends ProductReadinessGateTestBase {

	/** Bound on every latch and future: a regression fails instead of hanging. */
	private static final long BOUND_SECONDS = 10;

	@Autowired private PlatformTransactionManager transactionManager;

	// ---- T-1324: the incident, replayed ----

	@Test
	public void t1324_incidentReplay_theProductStaysEligibleUntilItsChildrenAreReady() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 2, "L1324A", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 0, "L1324B", VulnerabilitySeverity.HIGH, null);
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		Instant seededLastScanned = storedLastScanned(p);
		Instant lastUpdatedBefore = lastUpdated(p);

		// 1: the push of a child finds P dirty and unfenced: a no-op.
		releaseRepository.touchForMetricsRecompute(p);
		assertEquals(lastUpdatedBefore, lastUpdated(p), "the push was a no-op on a dirty product");

		// 2: P computes while C2 has no firstScanned.
		assertFalse(computeOnRescan(p));
		assertEquals(seededLastScanned, storedLastScanned(p), "P keeps its stored lastScanned, not C1's");
		assertTrue(eligibleByUpdate(p), "P stays in the pool");

		// 3: C2 commits its firstScanned after P read it, and pushes nothing.
		markScanned(c2, Utils.toFractionalEpochSecond(ZonedDateTime.now()));
		assertTrue(eligibleByUpdate(p), "P is still eligible with no push after C2's commit");

		// 4: the next compute finds every child ready.
		assertTrue(computeOnRescan(p));
		assertNotNull(metricsOf(p).getFirstScanned(), "P is scanned");
		assertFalse(eligibleByUpdate(p), "P settles");
	}

	@Test
	public void t1324_incidentReplay_aChildCommittingAfterTheProductReadIt_leavesTheProductEligible() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 2, "L1324C", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 0, "L1324D", VulnerabilitySeverity.HIGH, null);
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		String pMetricsBefore = metricsText(p);
		Instant pLastUpdatedBefore = lastUpdated(p);

		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch commit = new CountDownLatch(1);
		try {
			// The child's transaction: its firstScanned and its push to P, held open.
			Future<?> childTx = uncommitted(pool, commit, () -> {
				jdbc.update("UPDATE rearm.releases SET metrics = jsonb_set(metrics, '{firstScanned}', "
						+ "to_jsonb(extract(epoch from now()))) WHERE uuid = ?", c2);
				releaseRepository.touchForMetricsRecompute(p);
			});

			Future<Boolean> firstCompute = pool.submit(() -> computeOnRescan(p));
			assertFalse(firstCompute.get(BOUND_SECONDS, TimeUnit.SECONDS),
					"P's compute does not wait for the child, and writes nothing");
			assertEquals(pMetricsBefore, metricsText(p), "P's metrics as seeded");
			assertEquals(pLastUpdatedBefore, lastUpdated(p), "P's last_updated_date as seeded");

			commit.countDown();
			childTx.get(BOUND_SECONDS, TimeUnit.SECONDS);
		} finally {
			commit.countDown();
			pool.shutdown();
			assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS));
		}

		assertTrue(eligibleByUpdate(p), "after the child's commit P is eligible");
		assertTrue(computeOnRescan(p));
		assertNotNull(metricsOf(p).getFirstScanned(), "P is scanned");
		assertFalse(eligibleByUpdate(p), "P settles");
	}

	// ---- T-1325: a leaf with one scanned and one unscanned BOM ----

	@Test
	public void t1325_aLeafWithAnUnscannedBom_keepsItsStoredLastScanned() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID r = leafWithOneScannedAndOneUnscannedBom(org, false);
		Instant seeded = storedLastScanned(r);
		assertNotNull(seeded, "sanity: lastScanned seeded");
		int revBefore = revision(r);
		int auditBefore = auditMax(r);

		assertTrue(computeOnRescan(r), "the leaf keeps computing");

		assertLeafWrittenIncomplete(r, revBefore);
		assertTrue(auditMax(r) > auditBefore, "the write leaves its audit row");
		assertEquals(seeded, storedLastScanned(r), "the stored lastScanned, not the scanned BOM's");
	}

	@Test
	public void t1325_aLeafWithAnUnscannedBomAndNoStoredMetrics_persistsNoLastScanned() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID r = leafWithOneScannedAndOneUnscannedBom(org, true);
		int revBefore = revision(r);

		assertTrue(computeOnRescan(r), "the leaf keeps computing");

		assertLeafWrittenIncomplete(r, revBefore);
		assertNull(storedLastScanned(r), "no lastScanned is invented");
	}

	private UUID leafWithOneScannedAndOneUnscannedBom(UUID org, boolean nullMetricsColumn) {
		UUID r = dirtyRelease(org, "ASSEMBLED", null);
		UUID b1 = saveUnscannedBomArtifact(org);
		markBomScanned(b1, 2);
		UUID b2 = saveUnscannedBomArtifact(org);
		attachArtifacts(r, List.of(b1, b2));
		if (nullMetricsColumn) setMetricsColumnNull(r);
		backdateLastUpdated(r, 2);
		assertTrue(eligibleByUpdate(r), "sanity: the leaf is dirty");
		return r;
	}

	private void assertLeafWrittenIncomplete(UUID r, int revBefore) {
		assertEquals(List.of("SCAN-0", "SCAN-1"), findingIds(r), "the scanned BOM's findings are written");
		assertNull(metricsOf(r).getFirstScanned(), "an unscanned BOM keeps firstScanned null");
		assertEquals(revBefore + 1, revision(r), "one metrics revision");
		assertEquals(1, failureCount(r), "fenced for one incomplete attempt");
		assertTrue(eligibleByUpdate(r), "the leaf stays in the pool");
	}

	// ---- T-1326: the triage path never moves lastScanned ----

	@Test
	public void t1326_aTriageWriteOnARowWithoutLastScanned_persistsNone() {
		UUID r = triageRow(null);

		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(reload(r)), "the triage write happens");

		assertEquals(1, metricsOf(r).getHigh().intValue(), "the counts are derived");
		assertNull(storedLastScanned(r), "no lastScanned is invented");
		assertTrue(eligibleByUpdate(r), "the dirty row stays in the pool");
	}

	@Test
	public void t1326_aTriageWriteKeepsTheStoredLastScanned() {
		ZonedDateTime anHourAgo = ZonedDateTime.now().minusHours(1);
		UUID r = triageRow(anHourAgo);
		Instant seeded = storedLastScanned(r);
		assertNotNull(seeded, "sanity: lastScanned seeded");

		assertTrue(releaseMetricsComputeService.computeReleaseMetricsOnNonRescan(reload(r)), "the triage write happens");

		assertEquals(1, metricsOf(r).getHigh().intValue(), "the counts are derived");
		assertEquals(seeded, storedLastScanned(r), "the stored lastScanned");
		assertTrue(eligibleByUpdate(r), "the dirty row stays in the pool");
	}

	/** An ASSEMBLED leaf, dirty, with one HIGH finding whose counts were never derived and no firstScanned. */
	private UUID triageRow(ZonedDateTime lastScanned) {
		UUID org = testInitializer.obtainOrganization().getUuid();
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(vulns(1, "L1326", VulnerabilitySeverity.HIGH));
		m.setLastScanned(lastScanned);
		UUID r = saveRelease(org, "ASSEMBLED", null, m, ZonedDateTime.now().minusMinutes(2));
		assertEquals(0, metricsOf(r).getHigh().intValue(), "sanity: counts not derived");
		assertTrue(eligibleByUpdate(r), "sanity: dirty");
		int revBefore = revision(r);
		assertEquals(0, revBefore, "sanity: a fresh row");
		return r;
	}

	// ---- T-1327: a product with BOMs of its own ----

	@Test
	public void t1327_aProductOverReadyChildrenWithAnUnscannedBomOfItsOwn_computesLikeALeaf() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 1, "L1327X", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1));
		UUID b1 = saveUnscannedBomArtifact(org);
		markBomScanned(b1, 1);
		UUID b2 = saveUnscannedBomArtifact(org);
		attachArtifacts(p, List.of(b1, b2));
		backdateLastUpdated(p, 2);
		Instant seeded = storedLastScanned(p);

		assertTrue(computeOnRescan(p), "every child is ready: the product computes");

		assertEquals(List.of("L1327X-0", "SCAN-0"), findingIds(p), "the child's and its own scanned BOM's findings");
		assertNull(metricsOf(p).getFirstScanned(), "its own unscanned BOM keeps firstScanned null");
		assertEquals(seeded, storedLastScanned(p), "the stored lastScanned");
		assertEquals(1, failureCount(p), "fenced for one incomplete attempt");
		assertTrue(eligibleByUpdate(p), "the product stays in the pool");
	}

	@Test
	public void t1327_aProductWithAScannedBomOfItsOwnAndAChildNotReady_waits() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 1, "L1327Y", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 0, "L1327Z", VulnerabilitySeverity.HIGH, null);
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		UUID b1 = saveUnscannedBomArtifact(org);
		markBomScanned(b1, 1);
		attachArtifacts(p, List.of(b1));
		backdateLastUpdated(p, 2);
		String metricsBefore = metricsText(p);
		int revBefore = revision(p);
		int auditBefore = auditMax(p);

		assertFalse(computeOnRescan(p), "the gate looks at the children first");

		assertEquals(metricsBefore, metricsText(p), "P's metrics byte for byte");
		assertEquals(revBefore, revision(p), "no metrics revision");
		assertEquals(auditBefore, auditMax(p), "no audit row");
		assertTrue(eligibleByUpdate(p), "P stays in the pool");
	}

	/**
	 * Runs {@code work} in a transaction on {@code pool} and keeps that transaction open, after the
	 * work, until {@code commit} is counted down (the PendingReleaseRulesTest pattern). Returns once
	 * the work is done and still uncommitted; rethrows here if it threw.
	 */
	private Future<?> uncommitted(ExecutorService pool, CountDownLatch commit, Runnable work) throws InterruptedException {
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Throwable> failed = new AtomicReference<>();
		Future<?> tx = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			try {
				work.run();
			} catch (RuntimeException | Error e) {
				failed.set(e);
				throw e;
			} finally {
				done.countDown();
			}
			try {
				if (!commit.await(BOUND_SECONDS, TimeUnit.SECONDS)) throw new IllegalStateException("commit latch timed out");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(e);
			}
		}));
		assertTrue(done.await(BOUND_SECONDS, TimeUnit.SECONDS), "the child's transaction did its work");
		if (null != failed.get()) {
			throw new IllegalStateException("the child's transaction failed", failed.get());
		}
		return tx;
	}
}
