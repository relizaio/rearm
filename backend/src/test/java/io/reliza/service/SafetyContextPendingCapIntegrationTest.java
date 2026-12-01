/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ImportSummary;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * SAFE-8 pending cap (architecture-5 section 4.2, i1-i7b): the writer counts only rows it stores
 * PENDING, net of the PENDING rows it supersedes, under the release's pending cap key (REQ-808),
 * and a refusal rolls the whole upload back (REQ-809). The cap is 10 here.
 */
class SafetyContextPendingCapIntegrationTest extends SafetyContextImportTestBase {

	private static final int CAP = 10;
	private static final long LATCH_SECONDS = 30;
	private static final long POLL_MILLIS = 10_000;

	@Autowired private SafetyContextImportWriter writer;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private PlatformTransactionManager transactionManager;

	private int savedCap;
	/** A random tag so this test's package bases are its own. */
	private String tag;

	@BeforeEach
	void setCap() {
		savedCap = (int) ReflectionTestUtils.getField(writer, "maxPendingPerRelease");
		ReflectionTestUtils.setField(writer, "maxPendingPerRelease", CAP);
		tag = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	@AfterEach
	void restoreCap() {
		ReflectionTestUtils.setField(writer, "maxPendingPerRelease", savedCap);
	}

	/** i1 the worked example: before 9, created 4, superseded 3, after 10 = cap, stored. (REQ-808) */
	@Test
	void i1WorkedExampleAtTheCapIsStored() throws Exception {
		Map<UUID, SafetyContextProposalData> d1 = stageRows(d1(9));
		assertEquals(9, d1.size());
		ImportSummary s = stage(d2(1));
		assertNoCapRefusal(s);
		assertEquals(4, s.getProposalsCreated());
		assertEquals(6, s.getStatementsUnchanged());
		assertEquals(10, service.countPending(org, release));
		Set<String> changed = Set.of(purl("p", 7), purl("p", 8), purl("p", 9));
		for (SafetyContextProposalData p : d1.values()) {
			ProposalStatus now = service.getProposal(p.getUuid()).orElseThrow().getStatus();
			assertEquals(changed.contains(p.getComponentPurl()) ? ProposalStatus.SUPERSEDED : ProposalStatus.PENDING, now,
				p.getComponentPurl());
		}
	}

	/** i2 cap + 1: after 11, refused naming 11 and 10, rolled back. (REQ-808, REQ-809) */
	@Test
	void i2CapPlusOneIsRefusedAndRolledBack() throws Exception {
		Map<UUID, SafetyContextProposalData> d1 = stageRows(d1(9));
		Map<UUID, Integer> revisions = new HashMap<>();
		for (UUID u : d1.keySet()) revisions.put(u, revision(u));
		ImportSummary s = stage(d2(2));
		assertCapRefusal(s, 11);
		assertEquals(9, service.countPending(org, release));
		Set<UUID> all = service.listProposalsForRelease(org, release, 100, 0).stream()
			.map(SafetyContextProposalData::getUuid).collect(Collectors.toSet());
		assertEquals(d1.keySet(), all, "no proposal row of D2 in any status");
		for (UUID u : d1.keySet()) {
			assertEquals(ProposalStatus.PENDING, service.getProposal(u).orElseThrow().getStatus());
			assertEquals(revisions.get(u), revision(u), "revision unchanged");
		}
	}

	/** i3 cap - 1: after 9 - 3 + 3 = 9, stored. (REQ-808) */
	@Test
	void i3CapMinusOneIsStored() throws Exception {
		stageRows(d1(9));
		ImportSummary s = stage(d2(0));
		assertNoCapRefusal(s);
		assertEquals(3, s.getProposalsCreated());
		assertEquals(6, s.getStatementsUnchanged());
		assertEquals(9, service.countPending(org, release));
	}

	/** i4 over the cap with no growth: 15 PENDING, cap 10, identical re-upload all unchanged. (d12) */
	@Test
	void i4OverTheCapWithNoGrowthIsNotRefused() throws Exception {
		ReflectionTestUtils.setField(writer, "maxPendingPerRelease", 20);
		stageRows(d1(15));
		assertEquals(15, service.countPending(org, release));
		ReflectionTestUtils.setField(writer, "maxPendingPerRelease", CAP);
		ImportSummary s = stage(d1(15));
		assertNoCapRefusal(s);
		assertEquals(0, s.getProposalsCreated());
		assertEquals(15, s.getStatementsUnchanged());
		assertEquals(15, service.countPending(org, release));
	}

	/** i5 SBOM_PENDING rows count: 10 staged while the reconcile is pending, one more is refused. (REQ-808) */
	@Test
	void i5SbomPendingRowsCount() throws Exception {
		Map<UUID, String> inventory = new LinkedHashMap<>();
		inventory.put(pumpComponent, PUMP);
		when(sbomComponentService.resolveReleaseComponentPurls(release))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, inventory, Map.of(), true, 0));
		Map<UUID, SafetyContextProposalData> staged = stageRows(d1(10));
		assertEquals(10, staged.size());
		for (SafetyContextProposalData p : staged.values()) assertEquals(MatchStatus.SBOM_PENDING, p.getMatchStatus());
		assertEquals(10, service.countPending(org, release));
		ImportSummary s = stage(doc(List.of(asset(11, "p", "A"))));
		assertCapRefusal(s, 11);
		assertEquals(10, service.countPending(org, release));
	}

	/** i6 auto-accepted and auto-rejected candidates are not counted at 10 PENDING. (REQ-808) */
	@Test
	void i6AutoAcceptedAndAutoRejectedAreNotCounted() throws Exception {
		stageRows(d1(10));
		assertEquals(10, service.countPending(org, release));
		ImportSummary self = upload(pump(PUMP, "C"), ArtifactBelongsTo.RELEASE, null, null, HOLDS_FAW, uploader);
		assertNoCapRefusal(self);
		assertEquals(1, self.getProposalsAutoAccepted(), "SELF, NEW and matched: auto-accepted");
		assertEquals(0, self.getProposalsCreated());
		ImportSummary rejected = upload(doc(List.of(new Asset("asset-tls", "comp-tls", TLS, "IEC-61508", "SIL 2"))),
			null, null, ImportMode.REJECT, ImportAuthority.NONE, uploader);
		assertNoCapRefusal(rejected);
		assertEquals(1, rejected.getProposalsAutoRejected());
		assertEquals(0, rejected.getProposalsCreated());
		assertEquals(10, service.countPending(org, release));
	}

	/** i7a the pending cap key serializes an upload that shares no line key with the holder (F-5). (REQ-808, d11) */
	@Test
	void i7aTheCapKeySerializesUploads() throws Exception {
		stageRows(d1(9));
		WhoUpdated b = newUploader();
		String key = capKey();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch l1 = new CountDownLatch(1);
		CountDownLatch l2 = new CountDownLatch(1);
		try {
			Future<?> t0 = holdKey(pool, key, l1, l2);
			assertTrue(l1.await(LATCH_SECONDS, TimeUnit.SECONDS), "T0 holds the cap key");
			Future<ImportSummary> u1 = pool.submit(() -> stageAs(doc(List.of(asset(1, "q1", "A"))), b));
			assertTrue(awaitWaiters(key, 1), "U1 waits on the pending cap key");
			assertFalse(u1.isDone(), "U1 is blocked while T0 holds the key");
			l2.countDown();
			t0.get(LATCH_SECONDS, TimeUnit.SECONDS);
			ImportSummary s = u1.get(LATCH_SECONDS, TimeUnit.SECONDS);
			assertNoCapRefusal(s);
			assertEquals(1, s.getProposalsCreated());
			assertEquals(10, service.countPending(org, release));
		} finally {
			l1.countDown();
			l2.countDown();
			pool.shutdown();
			pool.awaitTermination(LATCH_SECONDS, TimeUnit.SECONDS);
		}
	}

	/** i7b the count is read after the cap key: of two waiting +1 uploads at 9, one is refused (F-5). (REQ-808, d11) */
	@Test
	void i7bTheCountIsReadAfterTheCapKey() throws Exception {
		stageRows(d1(9));
		WhoUpdated b = newUploader();
		WhoUpdated c = newUploader();
		String key = capKey();
		ExecutorService pool = Executors.newFixedThreadPool(3);
		CountDownLatch l1 = new CountDownLatch(1);
		CountDownLatch l2 = new CountDownLatch(1);
		try {
			Future<?> t0 = holdKey(pool, key, l1, l2);
			assertTrue(l1.await(LATCH_SECONDS, TimeUnit.SECONDS), "T0 holds the cap key");
			Map<UUID, Future<ImportSummary>> byActor = new HashMap<>();
			byActor.put(SafetyContextService.actorOf(b), pool.submit(() -> stageAs(doc(List.of(asset(1, "q1", "A"))), b)));
			byActor.put(SafetyContextService.actorOf(c), pool.submit(() -> stageAs(doc(List.of(asset(1, "q2", "A"))), c)));
			assertTrue(awaitWaiters(key, 2), "both uploads wait on the pending cap key");
			for (Future<ImportSummary> f : byActor.values()) assertFalse(f.isDone(), "blocked while T0 holds the key");
			l2.countDown();
			t0.get(LATCH_SECONDS, TimeUnit.SECONDS);
			List<UUID> stored = new ArrayList<>();
			List<UUID> refused = new ArrayList<>();
			for (Map.Entry<UUID, Future<ImportSummary>> e : byActor.entrySet()) {
				ImportSummary s = e.getValue().get(LATCH_SECONDS, TimeUnit.SECONDS);
				if (s.getProposalsCreated() == 1) {
					assertNoCapRefusal(s);
					stored.add(e.getKey());
				} else {
					assertCapRefusal(s, 11);
					refused.add(e.getKey());
				}
			}
			assertEquals(1, stored.size(), "exactly one upload stored");
			assertEquals(1, refused.size(), "exactly one upload refused");
			assertEquals(10, service.countPending(org, release));
			UUID refusedActor = refused.get(0);
			assertTrue(service.listProposalsForRelease(org, release, 100, 0).stream()
				.noneMatch(p -> refusedActor.equals(p.getUploadedBy())), "no row of the refused uploader in any status");
		} finally {
			l1.countDown();
			l2.countDown();
			pool.shutdown();
			pool.awaitTermination(LATCH_SECONDS, TimeUnit.SECONDS);
		}
	}

	// --- helpers ---

	/** The release's pending cap key; asserts it is the writer's documented key, not a hash collision. */
	private String capKey() {
		String key = SafetyContextImportWriter.pendingCapKey(new ReleaseChain(org, release, branch, component));
		assertEquals("pendingcap|" + org + "|" + release, key);
		return key;
	}

	/** T0: a transaction holding {@code key} from L1 until L2 opens. */
	private Future<?> holdKey(ExecutorService pool, String key, CountDownLatch l1, CountDownLatch l2) {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		return pool.submit(() -> tx.executeWithoutResult(status -> {
			service.lockCoarse(Set.of(key));
			l1.countDown();
			try {
				l2.await(LATCH_SECONDS, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}));
	}

	/** Polls pg_locks until {@code n} ungranted advisory waiters on {@code key} show, at most 10 s. */
	private boolean awaitWaiters(String key, int n) throws InterruptedException {
		long deadline = System.currentTimeMillis() + POLL_MILLIS;
		while (System.currentTimeMillis() < deadline) {
			Integer waiting = jdbc.queryForObject("""
				SELECT count(*) FROM pg_locks l
				WHERE l.locktype = 'advisory' AND NOT l.granted
				AND l.database = (SELECT oid FROM pg_database WHERE datname = current_database())
				AND l.classid::bigint = ?
				AND l.objid::bigint = (hashtext(?)::bigint & 4294967295)
				""", Integer.class, (long) AdvisoryLockKey.SAFETY_CONTEXT.getQueryVal(), key);
			if (waiting != null && waiting >= n) return true;
			Thread.sleep(100);
		}
		return false;
	}

	private int revision(UUID proposal) {
		return jdbc.queryForObject("SELECT revision FROM rearm.safety_context_proposals WHERE uuid = ?", Integer.class,
			proposal);
	}

	private static WhoUpdated newUploader() {
		return WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
	}

	/** A package purl of this test: base {@code <prefix><i>} under the test's random namespace. */
	private String purl(String prefix, int i) {
		return "pkg:generic/" + tag + "/" + prefix + i + "@1.0.0";
	}

	private Asset asset(int i, String prefix, String level) {
		return new Asset("asset-" + prefix + i, "comp-" + prefix + i, purl(prefix, i), "IEC-62304", level);
	}

	/** D1: {@code n} assets on package bases p1..pn, level A. */
	private String d1(int n) {
		List<Asset> assets = new ArrayList<>();
		for (int i = 1; i <= n; i++) assets.add(asset(i, "p", "A"));
		return doc(assets);
	}

	/** D2 of the worked example: p1..p6 identical, p7..p9 changed to B, {@code added} new assets. */
	private String d2(int added) {
		List<Asset> assets = new ArrayList<>();
		for (int i = 1; i <= 6; i++) assets.add(asset(i, "p", "A"));
		for (int i = 7; i <= 9; i++) assets.add(asset(i, "p", "B"));
		for (int i = 10; i < 10 + added; i++) assets.add(asset(i, "p", "A"));
		return doc(assets);
	}

	/** Stages every level of {@code json} as {@code uploader}, no binding; returns the new PENDING rows by uuid. */
	private Map<UUID, SafetyContextProposalData> stageRows(String json) throws Exception {
		Set<UUID> before = pendingUuids();
		ImportSummary s = stageAs(json, uploader);
		assertNoCapRefusal(s);
		Map<UUID, SafetyContextProposalData> out = new HashMap<>();
		for (SafetyContextProposalData p : service.listProposals(org, ProposalStatus.PENDING, 100, 0)) {
			if (!before.contains(p.getUuid())) out.put(p.getUuid(), p);
		}
		return out;
	}

	private ImportSummary stage(String json) throws Exception {
		return stageAs(json, uploader);
	}

	private ImportSummary stageAs(String json, WhoUpdated wu) throws Exception {
		return upload(json, null, null, null, ImportAuthority.NONE, wu);
	}

	private Set<UUID> pendingUuids() {
		return new HashSet<>(service.listProposals(org, ProposalStatus.PENDING, 100, 0).stream()
			.map(SafetyContextProposalData::getUuid).toList());
	}

	private static String capMessage(long after) {
		return "This upload would leave " + after + " pending safety context proposals on this release (limit " + CAP
			+ "); review or reject pending levels first. Nothing was imported.";
	}

	private static void assertCapRefusal(ImportSummary s, long after) {
		assertEquals(0, s.getProposalsCreated());
		assertEquals(List.of(capMessage(after)), s.getErrorMessages());
	}

	private static void assertNoCapRefusal(ImportSummary s) {
		List<String> messages = s.getErrorMessages() == null ? List.of() : s.getErrorMessages();
		assertTrue(messages.stream().noneMatch(m -> m.contains("Nothing was imported") || m.contains("nothing was stored")),
			String.valueOf(messages));
	}
}
