/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FlowControl;
import io.reliza.model.Organization;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * SAFE-3 REQ-302 (architecture 4.3, q1-q3): the SBOM reconcile queue never loses a request made
 * during a drain pass. Real database, real {@link ReleaseRepository} statements, each case on its
 * own fresh DRAFT release (no marker at creation).
 */
@SpringBootTest(classes = {App.class})
class ReleaseReconcileQueueIntegrationTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final AtomicInteger VERSION = new AtomicInteger();

	@Autowired private TestInitializer testInitializer;
	@Autowired private ComponentService componentService;
	@Autowired private BranchService branchService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private TransactionTemplate transactionTemplate;

	private UUID freshRelease() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component c = componentService.createComponent("safe3-queue-" + UUID.randomUUID(), org.getUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		var branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid())
				.org(org.getUuid()).branch(branch.getUuid()).version("1.0." + VERSION.incrementAndGet())
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT).build(), WU).getUuid();
		assertNull(flow(release).get("sbomReconcileRequestedAt"), "a fresh DRAFT release starts unqueued");
		return release;
	}

	/** The stored flow_control as a map (empty when the column is NULL). */
	@SuppressWarnings("unchecked")
	private Map<String, Object> flow(UUID release) {
		String json = jdbc.queryForObject("SELECT flow_control::text FROM rearm.releases WHERE uuid = ?",
				String.class, release);
		if (null == json) return Map.of();
		return Utils.OM.readValue(json, LinkedHashMap.class);
	}

	private String xmin(UUID release) {
		return jdbc.queryForObject("SELECT xmin::text FROM rearm.releases WHERE uuid = ?", String.class, release);
	}

	private static boolean hasReconcileKey(Map<String, Object> fc) {
		return fc.keySet().stream().anyMatch(k -> k.startsWith("sbomReconcile"));
	}

	@Test
	void aRequestDuringAPassKeepsTheMarkerAndItsPosition() throws RelizaException {
		UUID r = freshRelease();
		releaseRepository.markSbomReconcileRequested(r);
		Object requestedAt = flow(r).get("sbomReconcileRequestedAt");
		assertNotNull(requestedAt);

		assertEquals(1, releaseRepository.stampSbomReconcilePassStarted(r));
		assertNotNull(flow(r).get("sbomReconcilePassStartedAt"));
		releaseRepository.markSbomReconcileRequested(r);
		assertEquals(Boolean.TRUE, flow(r).get("sbomReconcileRequestedAgain"), "the re-request is recorded");

		assertEquals(0, releaseRepository.clearSbomReconcileRequested(r), "the clear is refused");
		Map<String, Object> afterClear = flow(r);
		assertEquals(requestedAt, afterClear.get("sbomReconcileRequestedAt"), "marker kept with its FIFO value");

		releaseRepository.requeueSbomReconcile(r);
		Map<String, Object> requeued = flow(r);
		assertEquals(requestedAt, requeued.get("sbomReconcileRequestedAt"), "the requeue keeps the marker");
		assertNull(requeued.get("sbomReconcilePassStartedAt"), "the requeue strips the pass stamp");
		assertNull(requeued.get("sbomReconcileRequestedAgain"), "and the re-request");

		// The next pass, with no request during it, clears.
		assertEquals(1, releaseRepository.stampSbomReconcilePassStarted(r));
		assertEquals(1, releaseRepository.clearSbomReconcileRequested(r));
		assertTrue(!hasReconcileKey(flow(r)), "no sbomReconcile* key left: " + flow(r));
	}

	@Test
	void theDropStripsEveryReconcileKeyAndReportsWhetherItDropped() throws RelizaException {
		UUID r = freshRelease();
		releaseRepository.markSbomReconcileRequested(r);
		releaseRepository.stampSbomReconcilePassStarted(r);
		releaseRepository.markSbomReconcileRequested(r);
		releaseRepository.recordSbomReconcileFailure(r, 0);
		// The failure path strips the pass keys; put them back as a pass the process died in leaves them.
		releaseRepository.stampSbomReconcilePassStarted(r);
		releaseRepository.markSbomReconcileRequested(r);
		Map<String, Object> before = flow(r);
		assertEquals(Boolean.TRUE, before.get("sbomReconcileRequestedAgain"));
		assertNotNull(before.get("sbomReconcileFailureCount"));

		assertEquals(1, releaseRepository.dropSbomReconcileMarker(r));
		assertTrue(!hasReconcileKey(flow(r)), "the drop leaves no sbomReconcile* key: " + flow(r));

		UUID unqueued = freshRelease();
		assertEquals(0, releaseRepository.dropSbomReconcileMarker(unqueued), "no marker, nothing dropped");
	}

	@Test
	void aFailureStripsThePassKeysAndKeepsTheMarker() throws RelizaException {
		UUID r = freshRelease();
		releaseRepository.markSbomReconcileRequested(r);
		Object requestedAt = flow(r).get("sbomReconcileRequestedAt");
		releaseRepository.stampSbomReconcilePassStarted(r);
		releaseRepository.markSbomReconcileRequested(r);
		releaseRepository.recordSbomReconcileFailure(r, 30);
		Map<String, Object> fc = flow(r);
		assertEquals(requestedAt, fc.get("sbomReconcileRequestedAt"));
		assertEquals(1, ((Number) fc.get("sbomReconcileFailureCount")).intValue());
		assertNull(fc.get("sbomReconcilePassStartedAt"));
		assertNull(fc.get("sbomReconcileRequestedAgain"));
	}

	/**
	 * q2 (REQ-302, d16): every request writes the row, in every state, so the requester holds the
	 * release row lock until its transaction ends. The marker keeps its first value (FIFO); a request
	 * while the marker is set records the re-request flag; the stamp removes a flag written before the
	 * pass, and a flag written during the pass refuses the clear.
	 */
	@Test
	void everyRequestWritesTheRowInEveryState() throws RelizaException {
		UUID r = freshRelease();
		releaseRepository.markSbomReconcileRequested(r);
		Object requestedAt = flow(r).get("sbomReconcileRequestedAt");
		assertNotNull(requestedAt);
		String afterFirst = xmin(r);

		releaseRepository.markSbomReconcileRequested(r);
		String afterSecond = xmin(r);
		assertNotEquals(afterFirst, afterSecond, "a request with the marker set and no pass writes the row");
		Map<String, Object> fc = flow(r);
		assertEquals(requestedAt, fc.get("sbomReconcileRequestedAt"), "the marker keeps its first value");
		assertEquals(Boolean.TRUE, fc.get("sbomReconcileRequestedAgain"), "the second request records the flag");

		assertEquals(1, releaseRepository.stampSbomReconcilePassStarted(r));
		fc = flow(r);
		assertNull(fc.get("sbomReconcileRequestedAgain"), "the stamp removes a flag written before the pass");
		assertNotNull(fc.get("sbomReconcilePassStartedAt"));
		String afterStamp = xmin(r);

		releaseRepository.markSbomReconcileRequested(r);
		String afterThird = xmin(r);
		assertNotEquals(afterStamp, afterThird, "a request during the pass writes the row");
		assertEquals(Boolean.TRUE, flow(r).get("sbomReconcileRequestedAgain"));

		releaseRepository.markSbomReconcileRequested(r);
		assertNotEquals(afterThird, xmin(r), "a request with the flag already recorded writes the row again");
		fc = flow(r);
		assertEquals(Boolean.TRUE, fc.get("sbomReconcileRequestedAgain"));
		assertEquals(requestedAt, fc.get("sbomReconcileRequestedAt"), "the marker still keeps its first value");

		assertEquals(0, releaseRepository.clearSbomReconcileRequested(r), "the re-request refuses the clear");
	}

	@Test
	void theReRequestSurvivesAWholeReleaseSave() throws RelizaException {
		UUID r = freshRelease();
		releaseRepository.markSbomReconcileRequested(r);
		releaseRepository.stampSbomReconcilePassStarted(r);
		releaseRepository.markSbomReconcileRequested(r);

		transactionTemplate.executeWithoutResult(status -> {
			Release locked = releaseRepository.findByIdWriteLocked(r).orElseThrow();
			ReleaseData rd = ReleaseData.dataFromRecord(locked);
			rd.setNotes("safe3 q3 " + UUID.randomUUID());
			// Rewrite flow_control from the typed record too (a non-reconcile key changes), so the
			// column is flushed through FlowControl: a key it did not model would be lost here.
			@SuppressWarnings("unchecked")
			Map<String, Object> fcMap = Utils.OM.convertValue(locked.getFlowControl(), LinkedHashMap.class);
			fcMap.put("bomDiffNotifiedAt", "2026-11-25T00:00:00+00:00");
			locked.setFlowControl(Utils.OM.convertValue(fcMap, FlowControl.class));
			ossReleaseService.saveRelease(locked, rd, WU);
		});

		Map<String, Object> fc = flow(r);
		assertEquals("2026-11-25T00:00:00+00:00", fc.get("bomDiffNotifiedAt"), "the save wrote flow_control");
		assertEquals(Boolean.TRUE, fc.get("sbomReconcileRequestedAgain"), "the re-request survives the save");
		assertNotNull(fc.get("sbomReconcilePassStartedAt"));
		assertEquals(0, releaseRepository.clearSbomReconcileRequested(r), "and still refuses the clear");
	}
}
