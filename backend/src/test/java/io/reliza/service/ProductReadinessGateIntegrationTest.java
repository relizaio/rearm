/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.Release;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * TPF-271: a scannable product release waits for its children. While a scanned child of it has no
 * firstScanned, its compute writes nothing but its fence: no findings, no metrics revision or audit
 * row, no lastScanned, no settle and no push to the products above it; at the backoff cap it still
 * nudges its settled unscanned children (TPF-68). With every child ready it computes once and settles.
 * A lifecycle below ASSEMBLED is not gated. A product that was complete and waits again keeps its row
 * byte for byte (operator decision on F-1, option 2).
 */
public class ProductReadinessGateIntegrationTest extends ProductReadinessGateTestBase {

	/** What the gate must leave as it was on a waiting product, read before its compute. */
	private record Snapshot(String metrics, int revision, int audit, Instant lastUpdated) {}

	private Snapshot snapshot(UUID release) {
		return new Snapshot(metricsText(release), revision(release), auditMax(release), lastUpdated(release));
	}

	private void assertUnchanged(Snapshot before, UUID release, String what) {
		assertEquals(before.metrics(), metricsText(release), what + ": metrics byte for byte");
		assertEquals(before.revision(), revision(release), what + ": metrics_revision");
		assertEquals(before.audit(), auditMax(release), what + ": no audit row");
		assertEquals(before.lastUpdated(), lastUpdated(release), what + ": last_updated_date");
	}

	// ---- T-1321: a child without firstScanned, the product writes nothing and stays eligible ----

	@Test
	public void t1321_aChildWithoutFirstScanned_holdsTheProduct_whichWritesOnlyItsFence() {
		gateHoldsTheProduct(false);
	}

	@Test
	public void t1321_aChildWithANullMetricsColumn_holdsTheProduct_whichWritesOnlyItsFence() {
		gateHoldsTheProduct(true);
	}

	private void gateHoldsTheProduct(boolean nullMetricsColumn) {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 2, "G1321A", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 0, "G1321B", VulnerabilitySeverity.HIGH, null);
		if (nullMetricsColumn) setMetricsColumnNull(c2);
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		UUID q = settledProductOver(org, p);
		assertTrue(eligibleByUpdate(p), "sanity: P is dirty and unfenced");
		assertFalse(eligibleByUpdate(q), "sanity: Q is settled");
		Snapshot pBefore = snapshot(p);
		Snapshot c1Before = snapshot(c1);
		Snapshot c2Before = snapshot(c2);
		Instant qBefore = lastUpdated(q);

		assertFalse(computeOnRescan(p), "a waiting product reports no change");

		assertUnchanged(pBefore, p, "P");
		assertNull(metricsOf(p).getFirstScanned(), "P has no firstScanned");
		assertEquals(1, failureCount(p), "P is fenced for one incomplete attempt");
		assertTrue(fenced(p), "P carries a fence");
		assertTrue(eligibleByUpdate(p), "P stays in the BY_UPDATE pool: no leaked lastScanned");
		assertEquals(qBefore, lastUpdated(q), "no push to the product above P");
		assertFalse(eligibleByUpdate(q), "Q is not re-queued");
		assertUnchanged(c1Before, c1, "C1");
		assertUnchanged(c2Before, c2, "C2");
	}

	// ---- T-1322: the TPF-68 nudge still runs at the backoff cap ----

	@Test
	public void t1322_atTheCap_theGateNudgesTheSettledUnscannedChild() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 2, "G1322A", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = saveScanPendingRelease(org, new ArrayList<>()).getUuid();
		releaseRepository.touchLastScanned(c2);
		assertFalse(eligibleByUpdate(c2), "sanity: C2 is settled");
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		seedLapsedFence(p, 11);
		assertTrue(eligibleByUpdate(p), "sanity: P's fence has lapsed");
		Snapshot pBefore = snapshot(p);
		long nudgesBefore = childNudges();

		assertFalse(computeOnRescan(p));

		assertUnchanged(pBefore, p, "P");
		assertEquals(12, failureCount(p), "P is fenced for its 12th attempt, the first at the cap");
		assertTrue(eligibleByUpdate(c2), "the nudged child is back in the BY_UPDATE pool");
		assertTrue(unfenced(c2), "the nudged child carries no fence");
		assertNull(metricsOf(c2).getFirstScanned(), "the nudge only re-queues the child");
		List<String> lines = nudgeLines(p);
		assertEquals(1, lines.size(), "one " + NUDGE + " line: " + lines);
		assertTrue(lines.get(0).contains(c2.toString()), "the line names the child: " + lines.get(0));
		assertEquals(nudgesBefore + 1, childNudges(), "childNudges rose by one");
	}

	// ---- T-1323: every child ready, one full compute that settles ----

	@Test
	public void t1323_everyChildReady_givesOneComputeThatSettles() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		ZonedDateTime c1First = ZonedDateTime.now().minusMinutes(10).truncatedTo(ChronoUnit.MILLIS);
		ZonedDateTime c2First = c1First.minusMinutes(30);
		UUID c1 = releaseWithFindings(org, null, 2, "G1323A", VulnerabilitySeverity.HIGH, c1First);
		UUID c2 = releaseWithFindings(org, null, 1, "G1323B", VulnerabilitySeverity.HIGH, c2First);
		UUID p = dirtyRelease(org, "ASSEMBLED", parentsOf(c1, c2));
		int revBefore = revision(p);
		int auditBefore = auditMax(p);
		Instant before = Instant.now();

		assertTrue(computeOnRescan(p), "a product over ready children computes");

		assertEquals(revBefore + 1, revision(p), "one metrics revision");
		assertEquals(revBefore, auditMax(p), "one audit row, of the replaced revision");
		assertTrue(auditMax(p) > auditBefore);
		assertEquals(List.of("G1323A-0", "G1323A-1", "G1323B-0"), findingIds(p), "the three findings roll up");
		assertEquals(c1First.toInstant(), metricsOf(p).getFirstScanned().toInstant(),
				"firstScanned is the later one of the children's");
		assertFalse(storedLastScanned(p).isBefore(before), "lastScanned is the compute's clock");
		assertTrue(unfenced(p), "the fence is dropped");
		assertFalse(eligibleByUpdate(p), "P settles");

		assertFalse(computeOnRescan(p), "a second compute right after finds nothing to change");
		assertEquals(revBefore + 1, revision(p), "and writes no revision");
	}

	// ---- T-1328: a lifecycle below ASSEMBLED is not gated ----

	@Test
	public void t1328_aDraftProduct_isNotGated_andSettlesAsToday() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 2, "G1328A", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 0, "G1328B", VulnerabilitySeverity.HIGH, null);
		UUID p = dirtyRelease(org, "DRAFT", parentsOf(c1, c2));
		Instant before = Instant.now();

		assertTrue(computeOnRescan(p), "a DRAFT product computes over the ready child");

		assertEquals(List.of("G1328A-0", "G1328A-1"), findingIds(p), "C1's findings roll up");
		assertNull(metricsOf(p).getFirstScanned(), "below ASSEMBLED the product has no firstScanned");
		assertFalse(storedLastScanned(p).isBefore(before), "a complete compute stamps the clock");
		assertTrue(unfenced(p), "no fence");
		assertFalse(eligibleByUpdate(p), "the DRAFT product settles, leaving the pool");
	}

	// ---- T-1400: a product that was complete and waits again keeps its row byte for byte ----

	@Test
	public void t1400_aCompleteProductWhoseChildLosesFirstScanned_keepsItsRowAndPushesNothing() throws Exception {
		Complete f = completeProduct("G1400A");
		// What a compute of C2 writes when a new unscanned BOM is attached to it: no firstScanned.
		ReleaseMetricsDto c2Metrics = metricsOf(f.c2());
		c2Metrics.setFirstScanned(null);
		writeMetrics(f.c2(), c2Metrics);
		releaseRepository.touchForMetricsRecompute(f.p()); // the child's push
		waitsAndKeepsItsRow(f, false);
	}

	@Test
	public void t1400_aCompleteProductThatAChildWithoutFirstScannedJoins_keepsItsRowAndPushesNothing() {
		Complete f = completeProduct("G1400B");
		UUID c3 = releaseWithFindings(f.org(), null, 1, "G1400C", VulnerabilitySeverity.CRITICAL, null);
		Release pr = reload(f.p());
		Map<String, Object> recordData = pr.getRecordData();
		recordData.put("parentReleases", parentsOf(f.c1(), f.c2(), c3));
		pr.setRecordData(recordData);
		pr.setLastUpdatedDate(ZonedDateTime.now());
		releaseRepository.save(pr);
		waitsAndKeepsItsRow(f, true);
	}

	private record Complete(UUID org, UUID c1, UUID c2, UUID p, UUID q) {}

	/** P over C1 (one MEDIUM) and C2 (one HIGH), both ready, computed complete; Q over P, settled. */
	private Complete completeProduct(String prefix) {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID c1 = releaseWithFindings(org, null, 1, prefix + "M", VulnerabilitySeverity.MEDIUM, ZonedDateTime.now());
		UUID c2 = releaseWithFindings(org, null, 1, prefix + "H", VulnerabilitySeverity.HIGH, ZonedDateTime.now());
		UUID p = saveScanPendingRelease(org, parentsOf(c1, c2)).getUuid();
		UUID q = saveScanPendingRelease(org, parentsOf(p)).getUuid();
		assertTrue(computeOnRescan(p), "sanity: P computes complete");
		assertNotNull(metricsOf(p).getFirstScanned(), "sanity: P is scanned");
		assertEquals(2, findingIds(p).size(), "sanity: P carries both findings");
		releaseRepository.touchLastScanned(q);
		assertFalse(eligibleByUpdate(q), "sanity: Q is settled");
		return new Complete(org, c1, c2, p, q);
	}

	private void waitsAndKeepsItsRow(Complete f, boolean joined) {
		assertTrue(eligibleByUpdate(f.p()), "sanity: P is dirty again");
		Snapshot before = snapshot(f.p());
		String flowBefore = flowControlText(f.p());
		Instant qBefore = lastUpdated(f.q());

		assertFalse(computeOnRescan(f.p()), "the waiting product reports no change");

		assertUnchanged(before, f.p(), "P");
		ReleaseMetricsDto m = metricsOf(f.p());
		assertNotNull(m.getFirstScanned(), "P keeps the firstScanned of its last complete compute");
		assertEquals(1, m.getHigh().intValue(), "P keeps its counts");
		if (joined) assertEquals(0, m.getCritical().intValue(), "the joining child's critical is not on P");
		assertNotEquals(flowBefore, flowControlText(f.p()), "only flow_control moved");
		assertEquals(1, failureCount(f.p()), "one incomplete attempt");
		assertTrue(fenced(f.p()));
		assertEquals(qBefore, lastUpdated(f.q()), "no push to the product above");
		assertFalse(eligibleByUpdate(f.q()), "Q is not re-queued");
		assertTrue(eligibleByUpdate(f.p()), "P stays eligible");
	}
}
