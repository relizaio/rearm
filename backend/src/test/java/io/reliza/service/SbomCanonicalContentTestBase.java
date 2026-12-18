/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.AdvisoryLockKey;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ParentRelease;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.ParsedBom;
import io.reliza.model.Rebom.ParsedBomComponent;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.CanonicalContentPolicy.RearmDigest;
import io.reliza.service.RebomService.BomMeta;

import io.reliza.ws.oss.TestInitializer;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.testsupport.CapturedLoggerLevel;
import io.reliza.testsupport.TestMadeMockTracker;

/**
 * Shared rig of the SAFE-12 integration tests (architecture section 4): rebom is mocked and answers
 * {@code parseBom} and {@code resolveBomMetas} from per-test maps keyed by serial, which every
 * in-place re-upload advances together with the artifact's REARM digest. A re-upload is written as
 * the upload path writes it: {@code sharedArtifactService.saveArtifact} on the same uuid with a new
 * version, digests and the same internal BOM serial. The scheduler is off in tests, so the tests
 * call the reconcile, the drain and the sweeps directly. Every test takes a fresh org and random
 * digests, and asserts only on its own rows.
 */
@SpringBootTest(classes = App.class)
abstract class SbomCanonicalContentTestBase {

	protected static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@MockitoBean protected RebomService rebomService;
	@MockitoSpyBean protected ArtifactCanonicalMapRepository mapRepository;
	@MockitoSpyBean protected ArtifactRepository artifactRepository;

	@Autowired protected SbomComponentService sbomComponentService;
	@Autowired protected SharedArtifactService sharedArtifactService;
	@Autowired protected ArtifactService artifactService;
	@Autowired protected ReleaseService releaseService;
	@Autowired protected OssReleaseService ossReleaseService;
	@Autowired protected SharedReleaseService sharedReleaseService;
	@Autowired protected ComponentService componentService;
	@Autowired protected BranchService branchService;
	@Autowired protected TestInitializer testInitializer;
	@Autowired protected JdbcTemplate jdbcTemplate;
	@Autowired protected ReleaseArtifactIndexRepository indexRepository;
	@Autowired protected ArtifactSbomComponentRepository componentRowRepository;
	@Autowired protected ReleaseRepository releaseRepository;
	@Autowired protected CanonicalContentLocks canonicalContentLocks;
	@Autowired protected PlatformTransactionManager transactionManager;
	@Autowired protected LicenseStatus licenseStatus;

	/** rebom's parse answer per serial (the newest stored version's components). */
	protected final Map<UUID, ParsedBom> parsedBySerial = new ConcurrentHashMap<>();
	/** rebom's newest stored version per serial: (bomVersion, bomDigest). */
	protected final Map<UUID, BomMeta> metaBySerial = new ConcurrentHashMap<>();

	private boolean wasSealed;
	private boolean wasLicensed;
	protected LogCapture logs;
	/** Threads of the concurrency tests; every join has a timeout so a test never hangs. */
	protected ExecutorService pool;
	/** Fields of SbomComponentService swapped for delegating spies by a test, restored after it. */
	private final Map<String, Object> swappedFields = new ConcurrentHashMap<>();
	/** Row-lock audit (i21): artifacts whose map row a transaction touched, per transaction. */
	private final Object rowLockAuditKey = new Object();
	protected final List<String> rowLockViolations = Collections.synchronizedList(new ArrayList<>());

	@BeforeEach
	void rigUp() {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
		when(rebomService.parseBom(any(), any())).thenAnswer(inv -> parsedBySerial.get(inv.<UUID>getArgument(0)));
		when(rebomService.resolveBomMetas(any(), any())).thenAnswer(inv -> {
			BomMeta m = metaBySerial.get(inv.<UUID>getArgument(0));
			return m == null ? List.of() : List.of(m);
		});
		logs = LogCapture.of(SbomComponentService.class);
		pool = Executors.newCachedThreadPool();
	}

	@AfterEach
	void rigDown() {
		pool.shutdownNow();
		Object target = AopTestUtils.getUltimateTargetObject(sbomComponentService);
		swappedFields.forEach((field, real) -> ReflectionTestUtils.setField(target, field, real));
		swappedFields.clear();
		logs.close();
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	// ------------------------------------------------------------------ fixtures

	/** A BOM artifact: its uuid and its rebom serial (internalBom.id). */
	protected record Bom(UUID uuid, UUID serial) {}

	protected UUID newOrg() {
		return testInitializer.obtainOrganization().getUuid();
	}

	/** A COMPONENT release on a fresh component's main branch. */
	protected UUID newRelease(UUID org) throws Exception {
		return newRelease(org, ComponentType.COMPONENT, null);
	}

	/** A PRODUCT release depending on the given releases. */
	protected UUID newProductRelease(UUID org, UUID... dependencies) throws Exception {
		List<ParentRelease> parents = new LinkedList<>();
		for (UUID d : dependencies) parents.add(ParentRelease.minimalParentReleaseFactory(d));
		return newRelease(org, ComponentType.PRODUCT, parents);
	}

	private UUID newRelease(UUID org, ComponentType type, List<ParentRelease> parents) throws Exception {
		String slug = "safe-12-" + UUID.randomUUID().toString().substring(0, 8);
		UUID component = componentService.createComponent(CreateComponentDto.builder()
				.organization(org).name(slug).type(type)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		Branch branch = branchService.findBranchByName(component, "main", true, WU).get();
		ReleaseDto.ReleaseDtoBuilder b = ReleaseDto.builder()
				.component(component).branch(branch.getUuid()).org(org)
				.status(ReleaseData.ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
				.version("1.0.0");
		if (parents != null) b.parentReleases(parents);
		return ossReleaseService.createRelease(b.build(), WU).getUuid();
	}

	protected static String digest(String label) {
		return label + "-" + UUID.randomUUID();
	}

	protected static String purl(String name) {
		return "pkg:npm/" + name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0";
	}

	protected static ParsedBom parsed(String... purls) {
		List<ParsedBomComponent> components = new ArrayList<>();
		for (String p : purls) components.add(new ParsedBomComponent(p, p, "library", null, p, "1.0.0", false, null, null));
		return new ParsedBom(components, List.of());
	}

	protected static BomMeta meta(UUID serial, int version, String bomDigest) {
		return new BomMeta(null, null, null, String.valueOf(version), bomDigest, null, null, null, null, null, null,
				serial.toString(), null, null, null, null);
	}

	protected static DigestRecord rearm(String digest) {
		return new DigestRecord(DigestAlgorithm.SHA_256, digest, DigestScope.REARM);
	}

	protected static DigestRecord originalFile() {
		return new DigestRecord(DigestAlgorithm.SHA_256, UUID.randomUUID().toString().replace("-", ""),
				DigestScope.ORIGINAL_FILE);
	}

	/**
	 * A ReARM-stored BOM artifact at version 1 with REARM digest {@code digest} (null: no REARM
	 * record) and an ORIGINAL_FILE digest; rebom answers its serial with version 1 and the purls.
	 */
	protected Bom bom(UUID org, BomFormat format, String digest, String... purls) {
		UUID serial = UUID.randomUUID();
		ArtifactData ad = new ArtifactData();
		UUID uuid = UUID.randomUUID();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setOrg(org);
		ad.setType(ArtifactType.BOM);
		ad.setBomFormat(format);
		ad.setStoredIn(StoredIn.REARM);
		ad.setDisplayIdentifier("safe-12-bom-" + uuid);
		ad.setVersion("1");
		ad.setInternalBom(new InternalBom(serial, ArtifactBelongsTo.RELEASE));
		Set<DigestRecord> records = new LinkedHashSet<>();
		if (digest != null) records.add(rearm(digest));
		records.add(originalFile());
		ad.setDigestRecords(records);
		Artifact a = new Artifact();
		a.setUuid(uuid);
		sharedArtifactService.saveArtifact(a, ad, WU);
		parsedBySerial.put(serial, parsed(purls));
		if (digest != null) metaBySerial.put(serial, meta(serial, 1, digest));
		return new Bom(uuid, serial);
	}

	/**
	 * An in-place re-upload, as the upload path writes it: the same uuid and serial, the next
	 * version, REARM {@code newDigest} and a new ORIGINAL_FILE digest; both rebom maps advance to the
	 * new version, digest and components.
	 */
	protected void reupload(Bom bom, String newDigest, String... purls) {
		Artifact a = sharedArtifactService.getArtifact(bom.uuid()).orElseThrow();
		ArtifactData ad = ArtifactData.dataFromRecord(a);
		int next = Integer.parseInt(ad.getVersion()) + 1;
		ad.setVersion(String.valueOf(next));
		Set<DigestRecord> records = new LinkedHashSet<>();
		records.add(rearm(newDigest));
		records.add(originalFile());
		ad.setDigestRecords(records);
		sharedArtifactService.saveArtifact(a, ad, WU);
		advanceRebom(bom, next, newDigest, purls);
	}

	/** The content key string of {@code digest} in {@code org} (what a rebuild entry carries). */
	protected static String dkey(UUID org, String digest) {
		return CanonicalContentLocks.digestKey(org, digest);
	}

	/** A REARM record of the given values (SINGLE for one, AMBIGUOUS for two or more). */
	protected static RearmDigest values(String... digests) {
		return CanonicalContentPolicy.rearmDigestOfValues(List.of(digests));
	}

	/** Rewrites the artifact's REARM records in place as a new version; two values make it AMBIGUOUS. */
	protected void writeRearmRecords(Bom bom, String... rearmValues) {
		Artifact art = sharedArtifactService.getArtifact(bom.uuid()).orElseThrow();
		ArtifactData ad = ArtifactData.dataFromRecord(art);
		ad.setVersion(String.valueOf(Integer.parseInt(ad.getVersion()) + 1));
		Set<DigestRecord> records = new LinkedHashSet<>();
		for (String v : rearmValues) records.add(rearm(v));
		records.add(originalFile());
		ad.setDigestRecords(records);
		sharedArtifactService.saveArtifact(art, ad, WU);
	}

	/** Advance rebom's answer for the serial to a new version (what an upload stores in rebom). */
	protected void advanceRebom(Bom bom, int version, String newDigest, String... purls) {
		parsedBySerial.put(bom.serial(), parsed(purls));
		metaBySerial.put(bom.serial(), meta(bom.serial(), version, newDigest));
	}

	/** {@link #reupload} in its own committed transaction (REQUIRES_NEW), for a stub racing a pass. */
	protected void reuploadCommitted(Bom bom, String newDigest, String... purls) {
		TransactionTemplate tt = new TransactionTemplate(transactionManager);
		tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		tt.executeWithoutResult(s -> reupload(bom, newDigest, purls));
	}

	protected void attach(UUID release, Bom bom) throws Exception {
		releaseService.addArtifact(bom.uuid(), release, WU);
	}

	protected int reconcile(UUID release) {
		return sbomComponentService.reconcileReleaseSbomComponents(release);
	}

	/**
	 * One drain pass over {@code release} only, marked first: processPendingReconciles reads the
	 * pending releases through a repository that answers this release alone (other test classes leave
	 * pending releases in the shared database). Returns the skip count the drain logged (0 when it
	 * cleared the marker).
	 */
	protected int drain(UUID release) {
		sbomComponentService.requestReconcile(release);
		Object target = AopTestUtils.getUltimateTargetObject(sbomComponentService);
		Object real = ReflectionTestUtils.getField(target, "releaseRepository");
		// drain runs on actor threads too: hand the mock over so it is released with the context (FDAW-238)
		ReleaseRepository restricted = TestMadeMockTracker.track(
				Mockito.mock(ReleaseRepository.class, AdditionalAnswers.delegatesTo(real)));
		doReturn(List.of(release)).when(restricted).findUuidsOfReleasesPendingSbomReconcile(anyInt());
		int before = logs.skipCount(release).size();
		ReflectionTestUtils.setField(target, "releaseRepository", restricted);
		try {
			sbomComponentService.processPendingReconciles(1);
		} finally {
			ReflectionTestUtils.setField(target, "releaseRepository", real);
		}
		List<Integer> counts = logs.skipCount(release);
		return counts.size() > before ? counts.get(counts.size() - 1) : 0;
	}

	// ------------------------------------------------------------------ legacy rows (written before V109)

	/** Parses {@code bom}'s current rebom answer as the component rows of {@code canonical}. */
	protected void seedComponentRows(UUID org, UUID canonical, Bom bom, String minutesAgoInterval) {
		ArtifactData ad = artifactService.getArtifactData(bom.uuid()).orElseThrow();
		assertTrue(sbomComponentService.parseAndUpsertArtifactSbomComponents(ad, canonical, org));
		setParsedAt(canonical, minutesAgoInterval);
	}

	protected void setParsedAt(UUID canonical, String interval) {
		jdbcTemplate.update("UPDATE rearm.artifact_sbom_components SET parsed_at = now() - CAST(? AS interval)"
				+ " WHERE canonical_artifact_uuid = ?", interval, canonical);
	}

	protected void legacyRow(UUID org, UUID artifact, UUID canonical) {
		jdbcTemplate.update("INSERT INTO rearm.artifact_canonical_map (uuid, org, artifact_uuid, canonical_artifact_uuid,"
				+ " created_date, content_digest) VALUES (?, ?, ?, ?, now(), NULL)", UUID.randomUUID(), org, artifact, canonical);
	}

	protected void indexRow(UUID org, UUID release, UUID canonical) {
		jdbcTemplate.update("INSERT INTO rearm.release_artifact_index (uuid, org, release_uuid, canonical_artifact_uuid,"
				+ " created_date) VALUES (?, ?, ?, ?, now())", UUID.randomUUID(), org, release, canonical);
	}

	/**
	 * Adds a declared REARM record to the artifact's stored record, as a record written before the
	 * deploy could carry one (native UPDATE: the write paths refuse it now, REQ-1221).
	 */
	protected void declareRearm(UUID artifact, String digest) {
		jdbcTemplate.update("UPDATE rearm.artifacts SET record_data = jsonb_set(record_data, '{digestRecords}',"
				+ " (record_data->'digestRecords') || jsonb_build_array(jsonb_build_object('algo', 'SHA-256',"
				+ " 'digest', CAST(? AS text), 'scope', 'REARM'))) WHERE uuid = ?", digest, artifact);
	}

	// ------------------------------------------------------------------ reads

	/** One artifact's map row as stored. */
	protected record MapRow(UUID canonical, String digest, String flowControl, long xmin) {}

	protected MapRow row(UUID artifact) {
		List<MapRow> rows = jdbcTemplate.query("SELECT canonical_artifact_uuid, content_digest, flow_control::text AS fc,"
				+ " xmin::text::bigint AS x FROM rearm.artifact_canonical_map WHERE artifact_uuid = ?",
				(rs, i) -> new MapRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4)), artifact);
		return rows.isEmpty() ? null : rows.get(0);
	}

	/** The release's inventory as the matching reader sees it (canonical purls, products folded in). */
	protected Set<String> inventory(UUID release) {
		return new HashSet<>(sbomComponentService.resolveReleaseComponentPurls(release).canonicalByComponent().values());
	}

	/** The component count the release's component list shows. */
	protected int listedComponents(UUID release) {
		return sbomComponentService.listReleaseSbomComponents(release).size();
	}

	protected Set<UUID> indexCanonicals(UUID org, UUID release) {
		return indexRepository.findByOrgAndReleaseUuid(org, release).stream()
				.map(ReleaseArtifactIndex::getCanonicalArtifactUuid).collect(Collectors.toSet());
	}

	protected boolean hasComponentRows(UUID canonical) {
		return componentRowRepository.existsByCanonicalArtifactUuid(canonical);
	}

	protected int indexRowsOn(UUID canonical) {
		Integer n = jdbcTemplate.queryForObject(
				"SELECT count(*) FROM rearm.release_artifact_index WHERE canonical_artifact_uuid = ?", Integer.class, canonical);
		return n == null ? 0 : n;
	}

	protected int mapRowsOn(UUID canonical) {
		Integer n = jdbcTemplate.queryForObject(
				"SELECT count(*) FROM rearm.artifact_canonical_map WHERE canonical_artifact_uuid = ?", Integer.class, canonical);
		return n == null ? 0 : n;
	}

	protected boolean marked(UUID release) {
		Boolean m = jdbcTemplate.queryForObject("SELECT (flow_control->>'sbomReconcileRequestedAt') IS NOT NULL"
				+ " FROM rearm.releases WHERE uuid = ?", Boolean.class, release);
		return Boolean.TRUE.equals(m);
	}

	/**
	 * Drops the release's queue marker for the fixture. Unconditional (SAFE-3's
	 * {@code dropSbomReconcileMarker}): since SAFE-3 REQ-302 every request writes the row, so a
	 * fixture that requested twice carries {@code sbomReconcileRequestedAgain}, which the drain's
	 * conditional clear refuses by design.
	 */
	protected void clearMarker(UUID release) {
		releaseRepository.dropSbomReconcileMarker(release);
	}

	protected Integer failureCount(UUID release) {
		return jdbcTemplate.queryForObject("SELECT (flow_control->>'sbomReconcileFailureCount')::int"
				+ " FROM rearm.releases WHERE uuid = ?", Integer.class, release);
	}

	protected Integer schemaVersion(UUID release) {
		return jdbcTemplate.queryForObject("SELECT sbom_schema_version FROM rearm.releases WHERE uuid = ?",
				Integer.class, release);
	}

	protected UUID key(UUID org, String digest) {
		return CanonicalContentPolicy.contentKey(org, digest);
	}

	// ------------------------------------------------------------------ concurrency

	protected static final long JOIN_SECONDS = 60;

	protected <T> Future<T> async(Callable<T> body) {
		return pool.submit(body);
	}

	protected Future<Void> async(ThrowingRunnable body) {
		return pool.submit(() -> {
			body.run();
			return null;
		});
	}

	@FunctionalInterface
	protected interface ThrowingRunnable {
		void run() throws Exception;
	}

	/** The thread's result, failing the test after {@link #JOIN_SECONDS}. */
	protected static <T> T join(Future<T> f) throws Exception {
		try {
			return f.get(JOIN_SECONDS, TimeUnit.SECONDS);
		} catch (TimeoutException e) {
			f.cancel(true);
			throw new AssertionError("thread did not finish within " + JOIN_SECONDS + " s", e);
		} catch (ExecutionException e) {
			if (e.getCause() instanceof Exception ex) throw ex;
			throw e;
		}
	}

	protected static void await(CountDownLatch latch) {
		try {
			if (!latch.await(JOIN_SECONDS, TimeUnit.SECONDS)) throw new AssertionError("latch not reached");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("interrupted", e);
		}
	}

	/**
	 * Runs {@code body} on another thread inside one transaction that stays open after the body until
	 * {@link HeldTransaction#commit()}: {@code held} opens once the body's statements ran.
	 */
	protected HeldTransaction holdInTransaction(ThrowingRunnable body) {
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		Future<Void> done = async(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
			try {
				body.run();
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
			held.countDown();
			await(commit);
		}));
		return new HeldTransaction(held, commit, done);
	}

	protected record HeldTransaction(CountDownLatch held, CountDownLatch commitLatch, Future<Void> done) {
		void awaitHeld() throws Exception {
			while (!held.await(100, TimeUnit.MILLISECONDS)) {
				if (done.isDone()) join(done); // surfaces the body's failure
			}
		}

		void commit() throws Exception {
			commitLatch.countDown();
			join(done);
		}
	}

	/** The folded advisory lock value of {@code digest}'s content key in {@code org}. */
	protected int lockValue(UUID org, String digest) {
		return FoldedDigests.valueOf(mapRepository, org, digest);
	}

	/**
	 * Waits until a backend of this database waits for the content lock {@code value} (namespace
	 * 61; the two-int form shows as classid = 61, objid = the value as an oid, objsubid = 2) and
	 * returns its pid.
	 */
	protected int awaitContentLockWaiter(int value) throws InterruptedException {
		long objid = value & 0xFFFFFFFFL;
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(JOIN_SECONDS);
		while (System.nanoTime() < deadline) {
			List<Integer> pids = jdbcTemplate.queryForList("SELECT l.pid FROM pg_locks l"
					+ " JOIN pg_stat_activity a ON a.pid = l.pid"
					+ " WHERE NOT l.granted AND l.locktype = 'advisory' AND a.datname = current_database()"
					+ " AND l.classid::text::bigint = ? AND l.objid::text::bigint = ? AND l.objsubid = 2",
					Integer.class, (long) AdvisoryLockKey.SBOM_CANONICAL_CONTENT.getQueryVal(), objid);
			if (!pids.isEmpty()) return pids.get(0);
			Thread.sleep(50);
		}
		throw new AssertionError("no backend waited for content lock value " + value);
	}

	/** The ungranted locks of one backend, as "locktype classid objid objsubid". */
	protected List<String> ungrantedLocks(int pid) {
		return jdbcTemplate.queryForList("SELECT locktype || ' ' || coalesce(classid::text, '-') || ' '"
				+ " || coalesce(objid::text, '-') || ' ' || coalesce(objsubid::text, '-')"
				+ " FROM pg_locks WHERE pid = ? AND NOT granted", String.class, pid);
	}

	/** Asserts the backend waiting on content lock {@code value} waits for that advisory lock alone. */
	protected void assertWaitsOnlyForContentLock(int value) throws InterruptedException {
		int pid = awaitContentLockWaiter(value);
		List<String> waits = ungrantedLocks(pid);
		assertEquals(List.of("advisory " + AdvisoryLockKey.SBOM_CANONICAL_CONTENT.getQueryVal() + " "
				+ (value & 0xFFFFFFFFL) + " 2"), waits, "the waiting backend's ungranted locks");
	}

	/**
	 * Replaces SbomComponentService's {@code field} (a repository) by a Mockito mock delegating to
	 * the real bean, for verify; restored after the test. The Spring context is not changed.
	 */
	@SuppressWarnings("unchecked")
	protected <T> T spyServiceField(String field, Class<T> type) {
		Object target = AopTestUtils.getUltimateTargetObject(sbomComponentService);
		Object real = ReflectionTestUtils.getField(target, field);
		swappedFields.putIfAbsent(field, real);
		T spy = Mockito.mock(type, AdditionalAnswers.delegatesTo(real));
		ReflectionTestUtils.setField(target, field, spy);
		return spy;
	}

	/**
	 * Row-lock audit (architecture 4.2, i21): records, per transaction, the artifacts whose map row
	 * findRowByArtifactForUpdate, moveToCanonical, insertRow and stampOwnLegacyDigest touch; a
	 * second distinct artifact in one transaction, or a call outside one, lands in
	 * {@link #rowLockViolations}.
	 */
	protected void auditRowLocksPerTransaction() {
		doAnswer(auditing(1)).when(mapRepository).findRowByArtifactForUpdate(any(), any());
		doAnswer(auditing(1)).when(mapRepository).moveToCanonical(any(), any(), any(), any());
		doAnswer(auditing(2)).when(mapRepository).insertRow(any(), any(), any(), any(), any());
		doAnswer(auditing(1)).when(mapRepository).stampOwnLegacyDigest(any(), any(), any(), any());
	}

	/**
	 * Calls the spied bean behind a @MockitoSpyBean answer. A spy of a JPA repository (a JDK proxy)
	 * delegates to the bean through its default answer; callRealMethod would hit the abstract method.
	 */
	protected static Object callThrough(InvocationOnMock inv) throws Throwable {
		return Mockito.mockingDetails(inv.getMock()).getMockCreationSettings().getDefaultAnswer().answer(inv);
	}

	@SuppressWarnings("unchecked")
	private Answer<Object> auditing(int artifactArg) {
		return inv -> {
			UUID artifact = inv.getArgument(artifactArg);
			if (!TransactionSynchronizationManager.isSynchronizationActive()) {
				rowLockViolations.add(inv.getMethod().getName() + " outside a transaction for " + artifact);
				return callThrough(inv);
			}
			Set<UUID> touched = (Set<UUID>) TransactionSynchronizationManager.getResource(rowLockAuditKey);
			if (touched == null) {
				touched = new HashSet<>();
				TransactionSynchronizationManager.bindResource(rowLockAuditKey, touched);
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void afterCompletion(int status) {
						TransactionSynchronizationManager.unbindResourceIfPossible(rowLockAuditKey);
					}
				});
			}
			touched.add(artifact);
			if (touched.size() > 1) rowLockViolations.add(inv.getMethod().getName() + " touched " + touched);
			return callThrough(inv);
		};
	}

	/** Makes an artifact's map row legacy (content_digest NULL), as rows written before V109. */
	protected void makeLegacy(UUID artifact) {
		int n = jdbcTemplate.update("UPDATE rearm.artifact_canonical_map SET content_digest = NULL WHERE artifact_uuid = ?",
				artifact);
		assertEquals(1, n);
	}

	/** Log lines of a move rolled back with an SQLState (P6: 40P01, 40001, 23505). */
	protected List<String> sqlStateRetries() {
		return logs.messages(Level.WARN, "rolled back with SQLState");
	}

	/** Fails when any of the org's map rows names a canonical without component rows. */
	protected void assertNoRowNamesARowlessCanonical(UUID org) {
		List<String> bad = jdbcTemplate.queryForList("SELECT m.artifact_uuid::text || ' -> ' || m.canonical_artifact_uuid"
				+ " FROM rearm.artifact_canonical_map m WHERE m.org = ? AND NOT EXISTS (SELECT 1"
				+ " FROM rearm.artifact_sbom_components c WHERE c.canonical_artifact_uuid = m.canonical_artifact_uuid)",
				String.class, org);
		assertTrue(bad.isEmpty(), "map rows naming a canonical without component rows: " + bad);
	}

	protected static void failOn(List<Throwable> errors) {
		if (!errors.isEmpty()) {
			AssertionError e = new AssertionError(errors.size() + " thread failure(s), first: " + errors.get(0));
			errors.forEach(e::addSuppressed);
			throw e;
		}
	}

	// ------------------------------------------------------------------ logs

	/** Captures SbomComponentService's log lines at INFO and above, across threads. */
	protected static final class LogCapture extends AbstractAppender implements AutoCloseable {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		private final Logger logger;
		private final Level previous;
		/** FDAW-312: the level {@link CapturedLoggerLevel} raised the logger from, for {@link #close()}. */
		private Class<?> raisedOwner;
		private Level raisedFrom;

		private LogCapture(Logger logger) {
			super("safe-12-capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
			this.logger = logger;
			this.previous = logger.getLevel();
		}

		static LogCapture of(Class<?> loggerClass) {
			Logger logger = (Logger) LogManager.getLogger(loggerClass);
			LogCapture c = new LogCapture(logger);
			c.start();
			if (!logger.isEnabled(Level.INFO)) logger.setLevel(Level.INFO);
			logger.addAppender(c);
			// FDAW-312 (design 3.4.1b): the canary below showed this capture empty under the build's WARN test
			// logging (the level above is set before addAppender, which resets it): raise it after the appender.
			c.raisedOwner = loggerClass;
			c.raisedFrom = CapturedLoggerLevel.atLeast(loggerClass, Level.INFO);
			// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives INFO events
			// (the level set above) before any test asserts that a line is absent. The canary is dropped again.
			String canary = "fdaw312-canary-" + UUID.randomUUID();
			LogManager.getLogger(loggerClass).info(canary);
			if (!c.events.removeIf(e -> canary.equals(e.getMessage().getFormattedMessage()))) {
				throw new AssertionError("no INFO event reaches the capture on " + loggerClass.getName());
			}
			return c;
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}

		public List<String> messages(Level level, String... containing) {
			List<String> out = new ArrayList<>();
			synchronized (events) {
				for (LogEvent e : events) {
					if (e.getLevel() != level) continue;
					String m = e.getMessage().getFormattedMessage();
					boolean all = true;
					for (String c : containing) all &= m.contains(c);
					if (all) out.add(m);
				}
			}
			return out;
		}

		/** The move retries logged for an artifact, as their reasons. */
		public List<String> retries(UUID artifact) {
			return messages(Level.WARN, "Canonical move of artifact " + artifact + " restarts after attempt").stream()
					.map(m -> m.substring(m.lastIndexOf(": ") + 2)).toList();
		}

		/** The skip counts the drain logged for a release. */
		public List<Integer> skipCount(UUID release) {
			String prefix = "SBOM reconcile of release " + release + " skipped ";
			return messages(Level.WARN, prefix).stream()
					.map(m -> Integer.parseInt(m.substring(m.indexOf(prefix) + prefix.length()).split(" ")[0])).toList();
		}

		@Override
		public void close() {
			logger.removeAppender(this);
			if (null != raisedOwner) CapturedLoggerLevel.restore(raisedOwner, raisedFrom);
			logger.setLevel(previous);
			stop();
		}
	}
}
