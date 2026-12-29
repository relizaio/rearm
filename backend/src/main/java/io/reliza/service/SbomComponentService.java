/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.hibernate.JDBCException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceContext;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.HeapPressureGuard;
import io.reliza.common.Utils;
import io.reliza.model.AcollectionData.ArtifactChangelog;
import io.reliza.model.AcollectionData.DiffComponent;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactData;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentIdentity;
import io.reliza.model.DeliverableData;
import io.reliza.model.FlowControl;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.Release;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseSbomComponent;
import io.reliza.model.OverlayRuleRef;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentData;
import io.reliza.model.SbomComponentFlowControl;
import io.reliza.model.SbomComponentPage;
import io.reliza.model.SbomComponentSupport;
import io.reliza.model.SbomComponentSupportAudit;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownField;
import io.reliza.model.JustifiedUnknownInput;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.SupportBulkAct;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportBulkOutcome;
import io.reliza.model.SupportBulkResult;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportClaimConflict;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.model.SupportStatus;
import io.reliza.model.SupportTextBounds;
import io.reliza.model.WhoUpdated;
import io.reliza.model.Rebom.ParsedBom;
import io.reliza.model.Rebom.ParsedBomComponent;
import io.reliza.model.Rebom.ParsedBomDependency;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactCanonicalMapRepository.PendingCanonicalForm;
import io.reliza.repositories.ArtifactRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository.RootCandidateRow;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentRepository.CanonicalPurlRow;
import io.reliza.repositories.SbomComponentSupportAuditRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.repositories.SupportGapRepository;
import io.reliza.repositories.SbomComponentSupportRepository.SupportPayloadRow;
import io.reliza.service.CanonicalContentPolicy.CanonicalDecision;
import io.reliza.service.CanonicalContentPolicy.CanonicalOutcome;
import io.reliza.service.CanonicalContentPolicy.LegacyDigest;
import io.reliza.service.CanonicalContentPolicy.LegacyDigestState;
import io.reliza.service.CanonicalContentPolicy.RearmDigest;
import io.reliza.service.CanonicalContentPolicy.RearmDigestState;
import io.reliza.service.CanonicalContentPolicy.ResolutionFacts;
import io.reliza.service.CanonicalContentPolicy.ResolutionSkip;
import io.reliza.util.BackoffPolicy;
import lombok.extern.slf4j.Slf4j;

/**
 * Maintains the SBOM component aggregation. As of V37 (artifact-keyed
 * shape), the per-component aggregation lives in
 * {@code artifact_sbom_components} keyed by canonical artifact — not per
 * (release, sbom_component). A release "owns" components by virtue of the
 * BOM artifacts it references (deliverables, source-code-entry artifacts,
 * release-attached artifacts), resolved through {@code artifact_canonical_map}
 * to canonical form. The per-release view is synthesized at read time.
 *
 * <p>The {@code release_artifact_index} table keeps a reverse mapping
 * release → canonical artifacts, rebuilt on every reconcile. It makes
 * impact analysis ("which releases reference this sbom_component") a
 * 1-join query instead of walking JSONB across the artifacts surface.
 *
 * <p>Reconciliation is queue-driven by {@code releases.flow_control}; the
 * every-minute Dependency-Track scheduler drains the queue under its
 * existing advisory lock. A release's reconcile is cheap when its
 * canonical artifacts have already been parsed by a prior reconcile —
 * existence check via {@code ArtifactSbomComponentRepository.existsByCanonicalArtifactUuid}
 * avoids re-parsing identical content across releases.
 *
 * <p>Since SAFE-12 "content-addressed" means keyed by the recorded content digest: each
 * {@code artifact_canonical_map} row records the REARM digest of the content its canonical
 * holds, and an artifact re-uploaded in place with other content moves to another canonical
 * (see {@link #resolveCanonicalForContent}) instead of keeping the parse of its first upload.
 */
@Slf4j
@Service
public class SbomComponentService {

	/**
	 * Generation cookie stamped onto {@code releases.sbom_schema_version}
	 * by every successful reconcile. Bumped to 3 on this V37 rewrite to
	 * the artifact-keyed shape. Future area migrations can either re-enqueue
	 * via flow_control (V25 / V27 / V28 / V37 pattern) or simply bump this
	 * constant — a catch-up scheduler can then find rows whose stored
	 * version is below the current value via the partial index.
	 */
	public static final int CURRENT_SBOM_SCHEMA_VERSION = 3;

	@Autowired private RebomService rebomService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private SupportGapRepository supportGapRepository;
	@Autowired private ArtifactService artifactService;
	@Autowired private SystemInfoService systemInfoService;
	@Autowired private SharedArtifactService sharedArtifactService;
	@Autowired private GetSourceCodeEntryService getSourceCodeEntryService;
	@Autowired private GetDeliverableService getDeliverableService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private VariantService variantService;
	// Phase 2b-2: BOM-diff now flows through the notification outbox via this
	// hook (SAAS impl writes a RELEASE_BOM_DIFF event). CE build has no impl
	// bean, so null-check before calling.
	@Autowired(required = false) private ReleaseChangeHook releaseChangeHook;
	// @Lazy: the post-reconcile pipeline calls back into AcollectionService for
	// the snapshot resolve + changelog cache; lazy keeps startup wiring cycle-safe.
	@Autowired @Lazy private AcollectionService acollectionService;
	// @Lazy: SAFE-3 REQ-303 hook after a completed reconcile; the recheck service reaches this
	// service back through SafetyContextService, so lazy keeps startup wiring cycle-safe.
	@Autowired @Lazy private SafetyContextRecheckService safetyContextRecheckService;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private ComponentKindPolicy componentKindPolicy;
	@Autowired private ReleaseReconcileLock releaseReconcileLock;
	@Autowired private CanonicalContentLocks canonicalContentLocks;
	@Autowired private ArtifactRepository artifactRepository;
	@Autowired private SupportBulkActService supportBulkActService;
	@Autowired private SbomComponentOverlayRepository sbomComponentOverlayRepository;
	// @Lazy: the rule pass writes overlay rows through SbomComponentOverlayService, which reads this service.
	@Autowired @Lazy private SbomOverlayRuleService sbomOverlayRuleService;
	// @Lazy: the re-link (FDAW-275) calls back into this service's support copy write.
	@Autowired @Lazy private CanonicalRelinkService canonicalRelinkService;

	/**
	 * Self-injection so {@link #processPendingReconciles(int)} can call the
	 * {@code @Transactional} reconcile method through Spring's proxy, and so
	 * {@link #bulkSetSbomComponentSupport} can reach
	 * {@link #setSbomComponentSupportIsolated} and pick up its REQUIRES_NEW propagation.
	 *
	 * <p>A direct {@code this.*} call bypasses AOP entirely. For the bulk path that is not a
	 * nicety: without a transaction per item, one rejected component marks the whole batch
	 * rollback-only, and catching the exception does not undo that -- every component that had
	 * already succeeded would vanish at commit, which is the opposite of skip-and-report.
	 */
	@Autowired @Lazy private SbomComponentService self;

	private static final int BASE_BACKOFF_SECONDS = 30;
	private static final int MAX_BACKOFF_SECONDS = 3600;

	// ===================================================================
	// Enrichment puller tuning (see pullEnrichmentForOrg)
	// ===================================================================
	// How many BOMs we successfully pull enriched licenses from per org per tick.
	// Each pull stamps every un-enriched component in that BOM, so this covers far
	// more than 5 components.
	// Raised 5 -> 10 alongside the V75 index on the coordinate-candidate probe:
	// the pull budget is only safe to grow once the per-canonical candidate
	// lookup is indexed (it runs hundreds of times per pulled BOM during a
	// backlog drain, on the shared scheduler tick).
	// 10 -> 25 with the dedicated scheduler (the pass no longer shares a tick
	// with submit/ingest/fan-out, so its duration only delays itself), then 30
	// per operator tuning alongside MAX_BOMS_PROBED.
	private static final int ENRICHMENT_PULL_TARGET = 30;
	// Upper bound on un-enriched candidate components fetched per org per tick.
	// Generous so we can "add one more" past BOMs still PENDING and still reach
	// the pull target.
	private static final int ENRICHMENT_CANDIDATE_WINDOW = 400;
	// Upper bound on distinct BOMs probed per org per tick — caps rebom round-trips.
	// Deliberately EQUAL to the pull target (operator tuning): probe headroom only
	// pays off when not-ready statuses interleave the candidate list, and telemetry
	// shows none on the current estate ({COMPLETED} across the board). If a mixed-
	// status backlog ever shows pulls.ok < attempted-capacity with all boms probed,
	// restore the probe cap above the pull target.
	private static final int ENRICHMENT_MAX_BOMS_PROBED = 30;
	// Per-BOM pull backoff: after pulling a BOM, do not re-pull it for this long.
	// A head component whose stored coordinates drifted from its own BOM's fresh
	// parse cannot be stamped by that pull -- and without a backoff, that BOM is
	// re-selected and re-pulled EVERY tick, monopolizing the pull budget while
	// the candidate window never advances ({COMPLETED=N} persisting at the head
	// of the 2026-07-26 stall diagnostics). In-memory: a restart merely allows
	// one redundant pull per BOM.
	private static final java.time.Duration ENRICHMENT_PULL_BACKOFF = java.time.Duration.ofMinutes(30);
	private final Map<UUID, java.time.Instant> recentlyPulledBoms = new java.util.concurrent.ConcurrentHashMap<>();
	// Consecutive pull failures (parse null/empty or exception) per BOM. A BOM
	// whose content cannot be parsed is an equally terminal dead end for its
	// candidates as one that parses-but-does-not-match -- but a single failure
	// can be a transient rebom hiccup, so strikes fire only after
	// PULL_FAILURES_BEFORE_TERMINAL consecutive failures; any success resets.
	// In-memory: a restart merely re-counts from zero.
	private static final int PULL_FAILURES_BEFORE_TERMINAL = 3;

	/**
	 * Per-tick funnel telemetry for pullEnrichmentForOrg. Every exit path of the
	 * loop increments a counter -- this subsystem's failure history is
	 * specifically SILENT exits (three of them diagnosed live in one week), so
	 * the invariant is: no branch leaves the funnel uncounted. Emitted as ONE
	 * log.error line per org per tick whenever the window is non-empty (error
	 * level by explicit operator request -- their monitoring surfaces it).
	 */
	private static final class EnrichTickStats {
		int window; int alreadyEnriched; int twinStamped;
		int resolveOk; int unresolvable; int backoffSkip; int boms;
		int stCompleted; int stPending; int stFailed; int stSkipped; int stNullMeta; int probeErr;
		int pullAttempted; int pullOk; int parseNull; int parseErr;
		int byteStamped; int coordStamped;
		int strikeMatched; int strikeUnpullable;
		long msWindow; long msTwin; long msResolve; long msPullLoop;
	}
	private final Map<UUID, Integer> pullFailureCounts = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Persistence-context flush + clear granularity for bulk inserts. Keeps the
	 * Hibernate L1 cache bounded when a single BOM yields hundreds-to-thousands
	 * of {@link ArtifactSbomComponent} rows. Picked to amortize JDBC batch
	 * overhead while still letting GC reclaim the entity references between
	 * chunks.
	 */
	private static final int FLUSH_CHUNK = 500;

	@PersistenceContext
	private EntityManager entityManager;

	private final SbomComponentRepository sbomComponentRepository;
	private final ArtifactSbomComponentRepository artifactSbomComponentRepository;
	private final ReleaseArtifactIndexRepository releaseArtifactIndexRepository;
	private final ArtifactCanonicalMapRepository artifactCanonicalMapRepository;
	private final SbomComponentSupportRepository sbomComponentSupportRepository;
	private final SbomComponentSupportAuditRepository sbomComponentSupportAuditRepository;

	SbomComponentService(
			SbomComponentRepository sbomComponentRepository,
			ArtifactSbomComponentRepository artifactSbomComponentRepository,
			ReleaseArtifactIndexRepository releaseArtifactIndexRepository,
			ArtifactCanonicalMapRepository artifactCanonicalMapRepository,
			SbomComponentSupportRepository sbomComponentSupportRepository,
			SbomComponentSupportAuditRepository sbomComponentSupportAuditRepository) {
		this.sbomComponentRepository = sbomComponentRepository;
		this.artifactSbomComponentRepository = artifactSbomComponentRepository;
		this.releaseArtifactIndexRepository = releaseArtifactIndexRepository;
		this.artifactCanonicalMapRepository = artifactCanonicalMapRepository;
		this.sbomComponentSupportRepository = sbomComponentSupportRepository;
		this.sbomComponentSupportAuditRepository = sbomComponentSupportAuditRepository;
	}

	// ===================================================================
	// Queue API (unchanged from V25/V27/V28)
	// ===================================================================

	/**
	 * Queue a release for SBOM reconcile -- unless it is not scanned at all (task RD4-11): a
	 * board's document round has no BOM to reconcile, bucket or send to Dependency-Track, and no
	 * BOM diff to notify about, so it never enters the queue.
	 */
	public void requestReconcile(UUID releaseUuid) {
		if (releaseUuid == null) return;
		if (!componentKindPolicy.isScannableRelease(releaseUuid)) return;
		releaseRepository.markSbomReconcileRequested(releaseUuid);
	}

	/**
	 * SAFE-3 REQ-320: {@link #requestReconcile} (its scannable check kept) for each release, in
	 * ascending uuid order, so one transaction marks release rows in one lock order.
	 */
	public void requestReconcileOf(Collection<UUID> releases) {
		if (releases == null || releases.isEmpty()) return;
		TreeSet<UUID> ordered = releases.stream().filter(Objects::nonNull)
				.collect(Collectors.toCollection(TreeSet::new));
		ordered.forEach(this::requestReconcile);
	}

	/**
	 * SAFE-3 REQ-319 (c), REQ-320: the releases of {@code org} whose inventory reads the
	 * deliverable (a variant's outbound list, or a release's inbound list).
	 */
	public void requestReconcileForDeliverable(UUID deliverable, UUID org) {
		if (deliverable == null || org == null) return;
		Set<UUID> releases = new HashSet<>(releaseRepository.findReleaseUuidsByDeliverableOutbound(
				deliverable.toString(), org.toString()));
		releases.addAll(releaseRepository.findReleaseUuidsByInboundDeliverable(deliverable.toString(), org.toString()));
		requestReconcileOf(releases);
	}

	/**
	 * SAFE-3 REQ-319 (d), REQ-320: the releases of {@code org} referencing the source code entry,
	 * of every component (a superset of those whose component filter reads the changed artifact).
	 */
	public void requestReconcileForSce(UUID sce, UUID org) {
		if (sce == null || org == null) return;
		requestReconcileOf(releaseRepository.findReleaseUuidsBySce(sce.toString(), org.toString()));
	}

	/**
	 * SAFE-3 REQ-321, REQ-320: every release of {@code org} holding the artifact: directly, through
	 * a source code entry, through a deliverable in a variant's outbound list or a release's inbound
	 * list, and as a synthetic artifact. The gather's SCE and deliverable statements carry no org
	 * predicate, so the ids are hydrated through the org-bound light read before any is marked.
	 */
	public void requestReconcileForArtifact(UUID artifact, UUID org) {
		if (artifact == null || org == null) return;
		Set<UUID> candidates = new HashSet<>(sharedReleaseService.gatherReleaseIdsForArtifacts(List.of(artifact), org));
		candidates.addAll(releaseRepository.findReleaseUuidsByInboundDeliverableArtifact(artifact.toString(), org.toString()));
		List<UUID> inOrg = sharedReleaseService.getReleaseDataListLight(candidates, org).stream()
				.map(ReleaseData::getUuid).toList();
		requestReconcileOf(inOrg);
	}

	/**
	 * The dequeue half of the rule above: a release that is not scanned but already sits in the
	 * queue (queued before RD4-11, or by a path that wrote the marker directly) has its marker
	 * dropped instead of being reconciled. Returns whether it was not scannable (and so skipped).
	 *
	 * <p>SAFE-3 REQ-302/REQ-303: the drop is unconditional ({@code dropSbomReconcileMarker} strips
	 * every sbomReconcile* key, the pass keys included); when it dropped a marker the safety hook
	 * runs, since no reconcile is coming for this release.
	 */
	public boolean dropIfNotScannable(UUID releaseUuid) {
		if (componentKindPolicy.isScannableRelease(releaseUuid)) return false;
		if (releaseRepository.dropSbomReconcileMarker(releaseUuid) == 1) {
			runSafetyHook(releaseUuid);
		}
		return true;
	}

	/**
	 * SAFE-3 REQ-303: best-effort safety recheck after a reconcile completed, a marker was
	 * dropped, or a forced reconcile finished. A failure is logged and never stops the caller.
	 */
	private void runSafetyHook(UUID releaseUuid) {
		try {
			safetyContextRecheckService.afterReconcile(releaseUuid);
		} catch (Exception e) {
			log.error("Safety context recheck after reconcile failed for release {}", releaseUuid, e);
		}
	}

	public void processPendingReconciles(int batchLimit) {
		// Load UUIDs only — the full Release has five JSONB columns
		// (recordData, metrics, approvalEvents, updateEvents, flowControl)
		// and Hibernate's dirty-checking snapshot deep-copies each via
		// serialize→bytes→deserialize. Batching full rows up front
		// allocated enough that the scheduler thread could OOM before
		// the per-iteration heap guard had a chance to fire. The
		// reconcile itself only needs the UUID; the FlowControl
		// failure-count read is on the rare exception path and pays
		// for one lazy findById there.
		List<UUID> pendingUuids = releaseRepository.findUuidsOfReleasesPendingSbomReconcile(batchLimit);
		if (pendingUuids.isEmpty()) return;
		log.debug("Draining {} pending SBOM reconciles", pendingUuids.size());
		int processed = 0;
		int total = pendingUuids.size();
		for (UUID releaseUuid : pendingUuids) {
			// Pre-flight free-heap guard. ParsedBom + aggregation Maps can
			// spike allocation by tens of MB per reconcile; if we're
			// already running hot, punting the next release back to the
			// queue lets the next scheduler tick try again after the GC
			// hint reclaims the previous reconcile's transient state.
			// Shared with DT batch loops via HeapPressureGuard.
			if (HeapPressureGuard.checkAndMaybeGc(log, "SBOM reconcile drain",
					String.format("before release %s (%d/%d done); remaining will be retried on the next scheduler tick.",
							releaseUuid, processed, total))) {
				// Post-GC free heap is still under the abort threshold. Before
				// abandoning the remaining batch until the next tick, give the
				// concurrent GC cycle a moment to finish and re-check once --
				// a transient spike should not cost a full batch of progress.
				try {
					Thread.sleep(2000L);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					return;
				}
				if (HeapPressureGuard.checkAndMaybeGc(log, "SBOM reconcile drain (retry)",
						String.format("still hot after GC retry before release %s (%d/%d done); abandoning batch until next tick.",
								releaseUuid, processed, total))) {
					return;
				}
			}
			// FDAW-448 3.3.1 item 3: a pass of this release running elsewhere (a draft build's catch-up) keeps it for
			// the next tick: no failure is recorded and it is not counted
			try (ReleaseReconcileLock.Lease lease = releaseReconcileLock.tryAcquire(releaseUuid)) {
				if (lease == null) {
					log.debug("SBOM reconcile of release {} is running elsewhere; left for the next tick", releaseUuid);
					continue;
				}
				PassOutcome outcome = runQueuedPass(releaseUuid);
				if (outcome != PassOutcome.FAILED) processed++;
			}
		}
	}

	/** What one queued pass of the drain did (FDAW-448 3.3.1 item 3). */
	enum PassOutcome { DROPPED, CLEARED, REQUEUED, SKIPPED, FAILED }

	/**
	 * The drain's per-release step (FDAW-448 3.3.1 item 3, extracted unchanged in effect): drop the marker of a release
	 * that is not scanned; else stamp the pass, reconcile, and back off on a skip, clear and run the hooks, or requeue
	 * when a request arrived during the pass. An exception is logged and counted as a failure, never thrown. The caller
	 * holds the release's {@link ReleaseReconcileLock}.
	 */
	PassOutcome runQueuedPass(UUID releaseUuid) {
		try {
			if (dropIfNotScannable(releaseUuid)) {
				return PassOutcome.DROPPED;
			}
			// SAFE-3 REQ-302: stamp the pass before it reads the release, so a request made
			// from here on is recorded and keeps the marker at the clear below.
			releaseRepository.stampSbomReconcilePassStarted(releaseUuid);
			int skippedArts = self.reconcileReleaseSbomComponents(releaseUuid);
			if (skippedArts > 0) {
				// Incomplete pass: keep the queue marker and back off on
				// the same schedule as a thrown failure. Clearing the
				// marker here would permanently exclude the skipped
				// artifact(s) from mapping/bucketing/scanning.
				int nextSkipAttempt = releaseRepository.findById(releaseUuid)
						.map(SbomComponentService::currentReconcileFailureCount)
						.orElse(0) + 1;
				int skipBackoff = Math.min(BASE_BACKOFF_SECONDS << Math.min(nextSkipAttempt - 1, 7),
						MAX_BACKOFF_SECONDS);
				releaseRepository.recordSbomReconcileFailure(releaseUuid, skipBackoff);
				log.warn("SBOM reconcile of release {} skipped {} BOM artifact(s) (attempt {}); retrying in {}s",
						releaseUuid, skippedArts, nextSkipAttempt, skipBackoff);
				return PassOutcome.SKIPPED;
			}
			if (releaseRepository.clearSbomReconcileRequested(releaseUuid) == 1) {
				// The release's full inventory is now rebuilt - the natural
				// "all BOMs reconciled" moment. Run the post-reconcile pipeline:
				// refresh the acollection snapshot, recompute the changelog cache,
				// and fire the once-per-release notification. Best-effort; won't
				// disturb the drain.
				postReconcileBomDiff(releaseUuid);
				runSafetyHook(releaseUuid);
				return PassOutcome.CLEARED;
			}
			// SAFE-3 REQ-302: a request arrived during the pass; keep the marker
			// (and its FIFO position) so the next tick re-runs the pass.
			releaseRepository.requeueSbomReconcile(releaseUuid);
			log.debug("SBOM reconcile of release {} re-requested during the pass; re-queued", releaseUuid);
			return PassOutcome.REQUEUED;
		} catch (Exception e) {
			int nextAttempt = releaseRepository.findById(releaseUuid)
					.map(SbomComponentService::currentReconcileFailureCount)
					.orElse(0) + 1;
			int backoff = Math.min(BASE_BACKOFF_SECONDS << Math.min(nextAttempt - 1, 7),
					MAX_BACKOFF_SECONDS);
			releaseRepository.recordSbomReconcileFailure(releaseUuid, backoff);
			log.error("SBOM reconcile failed for release {} (attempt {}, retry in {}s): {}",
					releaseUuid, nextAttempt, backoff, e.getMessage(), e);
			return PassOutcome.FAILED;
		}
	}

	/** What {@link #settleIfIndexCurrent} did (FDAW-448 3.3.1 item 4). */
	public enum SettleOutcome {
		NOT_QUEUED, BACKED_OFF, LOCKED, NOT_CURRENT, DROPPED, CLEARED, REQUEUED, SKIPPED, FAILED;

		/** The release no longer has a queued reconcile because of this call or before it. */
		public boolean settled() {
			return this == NOT_QUEUED || this == DROPPED || this == CLEARED;
		}
	}

	/**
	 * FDAW-448 3.3.1 item 4: runs the drain's own step for a queued release now, only where the stored index already
	 * equals what that step would write ({@link #indexCurrent}); everywhere else writes nothing. Under the release's
	 * {@link ReleaseReconcileLock}, taken before the check, so no drain pass runs between the check and the pass. Never
	 * throws.
	 */
	public SettleOutcome settleIfIndexCurrent(UUID release) {
		Optional<Release> row;
		try {
			row = releaseRepository.findById(release);
		} catch (Exception e) {
			log.warn("SBOM settle of release {}: the release could not be read; not settled", release, e);
			return SettleOutcome.NOT_CURRENT;
		}
		FlowControl fc = row.map(Release::getFlowControl).orElse(null);
		if (fc == null || fc.sbomReconcileRequestedAt() == null) return SettleOutcome.NOT_QUEUED;
		if (backedOff(fc.sbomReconcileSkipUntil())) return SettleOutcome.BACKED_OFF;
		try (ReleaseReconcileLock.Lease lease = releaseReconcileLock.tryAcquire(release)) {
			if (lease == null) return SettleOutcome.LOCKED;
			try {
				if (!componentKindPolicy.isScannableRelease(release)) {
					return fromPass(runQueuedPass(release));
				}
				Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(release);
				if (ord.isEmpty()) return SettleOutcome.NOT_QUEUED;
				if (!indexCurrent(ord.get())) return SettleOutcome.NOT_CURRENT;
			} catch (Exception e) {
				log.warn("SBOM settle of release {}: the index check failed; not settled", release, e);
				return SettleOutcome.NOT_CURRENT;
			}
			return fromPass(runQueuedPass(release));
		}
	}

	private static SettleOutcome fromPass(PassOutcome p) {
		return switch (p) {
			case DROPPED -> SettleOutcome.DROPPED;
			case CLEARED -> SettleOutcome.CLEARED;
			case REQUEUED -> SettleOutcome.REQUEUED;
			case SKIPPED -> SettleOutcome.SKIPPED;
			case FAILED -> SettleOutcome.FAILED;
		};
	}

	/** Whether a stored {@code sbomReconcileSkipUntil} is after now; an unreadable value counts as backed off. */
	static boolean backedOff(String skipUntil) {
		if (skipUntil == null || skipUntil.isBlank()) return false;
		try {
			return java.time.OffsetDateTime.parse(skipUntil).toInstant().isAfter(Instant.now());
		} catch (java.time.format.DateTimeParseException e) {
			return true;
		}
	}

	/**
	 * FDAW-448 3.3.1 item 1: the releases whose inventory a release's view reads: the release, then, when its
	 * component is a PRODUCT, every release of its unwind, in that order ({@link #resolveReleaseArtifacts} builds its
	 * set from it).
	 */
	public List<ReleaseData> inventorySourceReleases(ReleaseData rd) {
		List<ReleaseData> out = new ArrayList<>();
		out.add(rd);
		boolean isProduct = getComponentService.getComponentData(rd.getComponent())
				.map(cd -> cd.getType() == ComponentType.PRODUCT)
				.orElse(false);
		if (isProduct) out.addAll(sharedReleaseService.unwindReleaseDependencies(rd));
		return out;
	}

	/**
	 * FDAW-448 3.3.1 item 2: whether a pass of {@link #reconcileReleaseSbomComponents} over the release as stored would
	 * write the index rows and not-analysable count it already has, without calling rebom. Reads only; writes nothing.
	 * Mirrors the pass's collection, roles and resolution (O5 for a single REARM digest, O1 without one); any shape the
	 * pass would skip, move, parse or ask rebom about answers false. A change to the pass or to
	 * {@link #resolveCanonicalForContent} must be made here too.
	 */
	public boolean indexCurrent(ReleaseData rd) {
		UUID org = rd.getOrg();
		if (org == null) return false;
		Set<UUID> predicted = new HashSet<>();
		int notAnalysable = 0;
		for (UUID artifactUuid : collectBomArtifactUuids(rd)) {
			Optional<ArtifactData> oad = artifactService.getArtifactData(artifactUuid);
			if (oad.isEmpty()) return false;
			ArtifactData ad = oad.get();
			switch (reconcileRole(ad)) {
				case NOT_INVENTORY -> {
					if (ad.getType() == ArtifactData.ArtifactType.BOM
							&& ad.getStoredIn() == ArtifactData.StoredIn.REARM) {
						notAnalysable++;
					}
					continue;
				}
				case RETRY -> {
					return false;
				}
				case SYNTHETIC_LISTED -> {
					continue;
				}
				case INVENTORY -> {
					// resolved below
				}
			}
			RearmDigest loaded = CanonicalContentPolicy.rearmDigest(ad.getDigestRecords());
			switch (loaded.state()) {
				case SINGLE -> {
					Optional<ArtifactCanonicalMapRepository.CanonicalRow> row =
							artifactCanonicalMapRepository.findRowByArtifact(org, artifactUuid);
					if (row.isEmpty() || !loaded.digest().equals(row.get().getContentDigest())) return false;
					predicted.add(row.get().getCanonicalArtifactUuid());
				}
				case NONE -> {
					Optional<ArtifactCanonicalMap> existing = artifactCanonicalMapRepository.findByArtifactUuid(artifactUuid);
					if (existing.isEmpty()) return false;
					UUID canonical = existing.get().getCanonicalArtifactUuid();
					if (!artifactSbomComponentRepository.existsByCanonicalArtifactUuid(canonical)) return false;
					predicted.add(canonical);
				}
				default -> {
					return false;
				}
			}
		}
		Set<UUID> stored = new HashSet<>();
		for (ReleaseArtifactIndex idx : releaseArtifactIndexRepository.findByOrgAndReleaseUuidIn(org,
				List.of(rd.getUuid()))) {
			stored.add(idx.getCanonicalArtifactUuid());
		}
		return predicted.equals(stored) && notAnalysable == notAnalysableBomCountOf(rd);
	}

private static int currentReconcileFailureCount(Release r) {
		FlowControl fc = r.getFlowControl();
		if (fc == null || fc.sbomReconcileFailureCount() == null) return 0;
		return fc.sbomReconcileFailureCount();
	}

	// ===================================================================
	// Reconcile — artifact-keyed write path
	// ===================================================================

	/**
	 * Rebuild the SBOM aggregation for a release.
	 *
	 * <p>For each BOM artifact the release references, resolve to canonical
	 * via {@code artifact_canonical_map}. If the canonical hasn't been
	 * parsed yet (no rows in {@code artifact_sbom_components}), parse the
	 * BOM via rebom and write per-component rows. Then rebuild this release's
	 * {@code release_artifact_index} entries to point at the resolved
	 * canonical set, and stamp {@code releases.sbom_schema_version}.
	 *
	 * <p>The artifact rows are keyed by the recorded content digest and
	 * immutable (SAFE-12): a canonical's rows never change after its parse, and
	 * an artifact whose content changed moves to another canonical
	 * ({@link #resolveCanonicalForContent}). A reconcile on another release that
	 * shares the same BOM content reuses them without re-parsing.
	 *
	 * <p>This outer method is intentionally NOT {@code @Transactional}. Each
	 * artifact's parse + persist happens in its own short-lived transaction
	 * (via {@link #parseAndUpsertArtifactSbomComponents}), and the index
	 * rebuild + version-cookie stamp happen in a second short-lived
	 * transaction (via {@link #rebuildReleaseArtifactIndex}). The split
	 * keeps the Hibernate L1 cache bounded per artifact instead of letting
	 * it accumulate every entity loaded across all BOMs the release carries
	 * — important when one release contains many or unusually large BOMs.
	 * Idempotency across partial failure is preserved by the
	 * {@code existsByCanonicalArtifactUuid} short-circuit and by the
	 * single-transaction rebuild step at the tail.
	 *
	 * @return the number of BOM artifacts that were SKIPPED this pass (a
	 *   referenced artifact row that couldn't be read, or a row
	 *   {@link #reconcileRole} reads as {@link ReconcileRole#RETRY}: a
	 *   REARM-stored BOM without internalBom that has a BOM format or no
	 *   stored-file record). A BOM document ReARM stored without a BOM
	 *   format ({@link ReconcileRole#NOT_INVENTORY}) is not a skip: it is
	 *   counted and recorded with the index (SAFE-36). A non-zero return means the
	 *   release's component inventory is incomplete: the caller must NOT
	 *   clear the reconcile-queue marker, so the pass is retried. Without
	 *   this, a transient read anomaly during one pass silently and
	 *   permanently excluded the artifact from canonical mapping,
	 *   bucketing, and scanning (observed in prod on 2026-07-12: one SCE
	 *   fs-BOM never scanned, its release stuck in metrics-compute
	 *   retries for 11 days, and every release sharing the commit showed
	 *   a forever-pending DTrack badge).
	 *
	 * <p>{@link #indexCurrent} mirrors this; change both (FDAW-448).
	 */
	public int reconcileReleaseSbomComponents(UUID releaseUuid) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) {
			log.warn("reconcileReleaseSbomComponents called for missing release {}", releaseUuid);
			return 0;
		}
		ReleaseData rd = ord.get();
		// Not scanned (TPF-307): nothing is mapped, parsed or indexed for a release whose own artifacts
		// are never scanned. One gate for the drain, a forced call and each release of its cascade.
		if (!componentKindPolicy.isScannableRelease(rd)) return 0;
		UUID orgUuid = rd.getOrg();
		if (orgUuid == null) {
			throw new IllegalStateException(
					"reconcileReleaseSbomComponents: release " + releaseUuid + " has no org");
		}

		Map<UUID, ResolvedBom> resolved = new LinkedHashMap<>();
		int skipped = 0;
		int notAnalysable = 0;

		for (UUID artifactUuid : collectBomArtifactUuids(rd)) {
			Optional<ArtifactData> oad = artifactService.getArtifactData(artifactUuid);
			if (oad.isEmpty()) {
				// The release/SCE/deliverable references an artifact row we
				// can't read — anomalous (references are written after the
				// row). Count as a skip so the pass is retried rather than
				// silently treating the inventory as complete.
				log.warn("SBOM reconcile of release {}: referenced artifact {} not readable — pass will be retried",
						releaseUuid, artifactUuid);
				skipped++;
				continue;
			}
			ArtifactData ad = oad.get();
			switch (reconcileRole(ad)) {
				case NOT_INVENTORY -> {
					// Not inventory and not a skip (SAFE-36): non-BOM types, metadata-only or externally
					// stored BOMs (no internalBom is their permanent, correct state), and a BOM document
					// ReARM stored without a BOM format, which rebom is never asked to analyse. Only
					// the last is logged and counted.
					if (ad.getType() == ArtifactData.ArtifactType.BOM
							&& ad.getStoredIn() == ArtifactData.StoredIn.REARM) {
						log.info("SBOM reconcile of release {}: BOM artifact {} is stored without a BOM format; not inventory",
								releaseUuid, artifactUuid);
						notAnalysable++;
					}
					continue;
				}
				case RETRY -> {
					// A REARM-stored BOM that lost its file reference or its rebom pointer (legacy
					// damage, see reconcileRole): fail closed, the pass is retried.
					log.warn("SBOM reconcile of release {}: REARM-stored BOM artifact {} has no internalBom -- pass will be retried",
							releaseUuid, artifactUuid);
					skipped++;
					continue;
				}
				case SYNTHETIC_LISTED -> {
					// A document ReARM generated belongs in ReleaseData.syntheticArtifacts, which this
					// collector never reads; one sitting in an inventory list is not inventory either.
					log.warn("[SYNTHETIC-IN-INVENTORY] SBOM reconcile of release {}: synthetic artifact {} is listed as inventory; not reconciled",
							releaseUuid, artifactUuid);
					continue;
				}
				case INVENTORY -> {
					// resolved and parsed below
				}
			}

			CanonicalResolution r = resolveCanonicalForContent(ad, orgUuid, releaseUuid);
			if (r.skipped()) {
				// Not resolved this pass (rebom down, content not proven, retries exhausted): the
				// artifact keeps naming its old canonical with the complete old set (F-4), and the
				// skip keeps the release's marker. A first sight without a row is left out, as before.
				skipped++;
				if (r.canonical() != null) {
					resolved.put(artifactUuid, new ResolvedBom(r.canonical(), null, r.contentKey(), false, r.loaded()));
				}
				continue;
			}
			UUID canonicalArtifactUuid = r.canonical();
			resolved.put(artifactUuid, new ResolvedBom(canonicalArtifactUuid, r.digest(), r.contentKey(), true, r.loaded()));
			if (r.digest() != null) {
				// Resolved by content: the move transaction already wrote the canonical's rows when it
				// had none (parse first, one commit), so there is nothing left to parse here.
				continue;
			}

			// No REARM digest (O1, O2): today's path. Skip the parse if this canonical's
			// component graph is already on disk.
			if (artifactSbomComponentRepository.existsByCanonicalArtifactUuid(canonicalArtifactUuid)) {
				continue;
			}

			// Each artifact's parse runs in its own @Transactional via the Spring
			// proxy. The local ParsedBom + aggregation Maps inside the call are
			// fully GC-eligible the moment that transaction commits -- they don't
			// have to wait for the whole release reconcile to finish.
			if (self.parseAndUpsertArtifactSbomComponents(ad, canonicalArtifactUuid, orgUuid)) {
				// TPF-114 W4: the map row was committed before these component rows,
				// so a fan-out pass in between may have stamped the canonical against
				// an empty inventory. Requeue it after the parse committed (on a
				// still-pending row this only writes fanOutRequeuedAt).
				requeueFanOutForParsedCanonical(orgUuid, canonicalArtifactUuid);
			} else {
				// rebom couldn't serve the parsed BOM this pass (already
				// warn-logged inside) -- count as a skip so the pass retries.
				skipped++;
			}
		}

		// Index rebuild always runs (wholesale replacement is idempotent), but
		// the schema-version cookie is only stamped on a complete pass -- a
		// stamped release is never revisited by cookie-driven catch-up, so
		// stamping over skips would make the gap permanent. A mapping or a
		// committed digest that moved during the pass (REQ-1210) counts as one
		// more skip, so the drain keeps the marker.
		if (self.rebuildReleaseArtifactIndex(releaseUuid, orgUuid, resolved, skipped == 0, notAnalysable)) {
			skipped++;
		}
		return skipped;
	}

	/**
	 * How the SBOM reconcile reads one artifact it collected (SAFE-36): inventory, a synthetic
	 * document listed as inventory, not inventory, or a row whose pass is retried.
	 */
	public enum ReconcileRole { INVENTORY, SYNTHETIC_LISTED, NOT_INVENTORY, RETRY }

	/**
	 * The reconcile role of an artifact row, from the row alone (SAFE-36 REQ-3600), in order:
	 * <ol>
	 * <li>an {@code internalBom} with an id wins: {@link ReconcileRole#SYNTHETIC_LISTED} when it
	 * belongs to SYNTHETIC, else {@link ReconcileRole#INVENTORY}, whatever the type, format,
	 * digest records and status;</li>
	 * <li>a type BOM row stored in REARM: {@link ReconcileRole#RETRY} when it has a BOM format
	 * ({@link ArtifactService#rebomStoreable}), RETRY when it has no {@code OCI_STORAGE} digest
	 * record, else {@link ReconcileRole#NOT_INVENTORY};</li>
	 * <li>every other row: NOT_INVENTORY.</li>
	 * </ol>
	 * A format-less REARM BOM is never sent to rebom, and its {@code OCI_STORAGE} record says
	 * ReARM stored a file: the current writers of that shape are a user BOM upload with no
	 * detectable format (the upload's direct leg), an ingested document rebom could not analyse
	 * and an ingested TEA BOM outside the SBOM class ({@code UpstreamDocumentIngestion}). It is
	 * final and not inventory. The RETRY shapes are legacy damage no current writer produces:
	 * a REARM BOM with a format but no rebom pointer ({@code [BOM-POINTER-MISSING]}, logged by
	 * {@code AcollectionService}), and a format-less one without a stored-file record (the no-file
	 * writes {@code ArtifactService.rejectReArmStorageWithoutFile} now refuses). Retrying them
	 * fails closed.
	 */
	public static ReconcileRole reconcileRole(ArtifactData ad) {
		if (ad.getInternalBom() != null && ad.getInternalBom().id() != null) {
			return ad.getInternalBom().belongsTo() == Utils.ArtifactBelongsTo.SYNTHETIC
					? ReconcileRole.SYNTHETIC_LISTED : ReconcileRole.INVENTORY;
		}
		if (ad.getType() == ArtifactData.ArtifactType.BOM && ad.getStoredIn() == ArtifactData.StoredIn.REARM) {
			if (ArtifactService.rebomStoreable(ad.getType(), ad.getBomFormat())) return ReconcileRole.RETRY;
			if (!hasStoredFileRecord(ad)) return ReconcileRole.RETRY;
			return ReconcileRole.NOT_INVENTORY;
		}
		return ReconcileRole.NOT_INVENTORY;
	}

	/** Whether the row carries a digest record with scope {@code OCI_STORAGE}; null-safe over the set and each scope. */
	private static boolean hasStoredFileRecord(ArtifactData ad) {
		if (ad.getDigestRecords() == null) return false;
		for (ArtifactData.DigestRecord dr : ad.getDigestRecords()) {
			if (dr != null && dr.scope() == ArtifactData.DigestScope.OCI_STORAGE) return true;
		}
		return false;
	}

	/** TPF-114 W4, see the call site; a failure is logged and does not fail the reconcile. */
	private void requeueFanOutForParsedCanonical(UUID orgUuid, UUID canonicalArtifactUuid) {
		try {
			artifactCanonicalMapRepository.requeueFanOutForCanonical(orgUuid, canonicalArtifactUuid);
		} catch (Exception e) {
			log.error("Fan-out requeue after the parse of canonical artifact {} failed (org {})",
					canonicalArtifactUuid, orgUuid, e);
		}
	}

	/**
	 * Wipe and rewrite {@code release_artifact_index} for one release, then
	 * stamp {@code releases.sbom_schema_version}. Runs as its own
	 * transaction so the entity manager's L1 cache is fresh -- separate
	 * from any per-artifact transactions that ran earlier in the
	 * release's reconcile.
	 *
	 * <p>The release's BOM artifact set may have shifted since the last
	 * reconcile (a deliverable detached, a new SCE artifact added, etc.) --
	 * wholesale replacement keeps the index in sync with the current
	 * artifact set.
	 *
	 * <p>Drift check (SAFE-12 REQ-1210): the transaction first takes the content
	 * keys of what the pass resolved (no row lock), so under them no row of a
	 * resolved digest can move and no canonical of one can lose its rows. It then
	 * re-reads the artifacts' map rows and committed REARM records; when a
	 * canonical differs from what the pass used, a row is missing, or a current
	 * entry's committed record differs from the one it loaded, the index is
	 * written from the re-read canonicals, the release is not stamped, and the
	 * method returns true.
	 *
	 * <p>SAFE-36 REQ-3609: also records {@code notAnalysableBomCount}, the BOM documents
	 * the pass read that ReARM stored but could not analyse, in
	 * {@code flow_control.sbomNotAnalysableBomCount} (the key removed at 0), whatever
	 * {@code complete} and the drift are.
	 *
	 * @return true when the pass drifted (the caller counts one more skip)
	 */
	@Transactional
	public boolean rebuildReleaseArtifactIndex(UUID releaseUuid, UUID orgUuid, Map<UUID, ResolvedBom> resolved,
			boolean complete, int notAnalysableBomCount) {
		Map<UUID, ResolvedBom> entries = resolved == null ? Map.of() : resolved;
		canonicalContentLocks.lockKeys(orgUuid, entries.values().stream()
				.map(ResolvedBom::contentKey).filter(Objects::nonNull).distinct().toList());

		boolean drift = false;
		Set<UUID> canonicalArtifactSet = new LinkedHashSet<>();
		if (!entries.isEmpty()) {
			String uuids = joinUuids(entries.keySet());
			Map<UUID, UUID> rowCanonical = new HashMap<>();
			for (ArtifactCanonicalMapRepository.ArtifactRow row
					: artifactCanonicalMapRepository.findRowsForArtifacts(orgUuid, uuids)) {
				rowCanonical.put(row.getArtifactUuid(), row.getCanonicalArtifactUuid());
			}
			Map<UUID, List<String>> committedValues = new HashMap<>();
			for (ArtifactRepository.ArtifactRearmDigest rec : artifactRepository.findRearmDigests(uuids)) {
				committedValues.computeIfAbsent(rec.getArtifactUuid(), k -> new ArrayList<>()).add(rec.getDigest());
			}
			for (Map.Entry<UUID, ResolvedBom> e : entries.entrySet()) {
				ResolvedBom rb = e.getValue();
				UUID current = rowCanonical.get(e.getKey());
				if (current == null) {
					drift = true;
					continue;
				}
				if (!current.equals(rb.canonical())) drift = true;
				canonicalArtifactSet.add(current);
				if (rb.current()) {
					RearmDigest committed = CanonicalContentPolicy.rearmDigestOfValues(
							committedValues.getOrDefault(e.getKey(), List.of()));
					if (!CanonicalContentPolicy.sameRecord(rb.loaded(), committed)) drift = true;
				}
			}
		}

		releaseArtifactIndexRepository.deleteAllByOrgAndReleaseUuid(orgUuid, releaseUuid);
		if (!canonicalArtifactSet.isEmpty()) {
			List<ReleaseArtifactIndex> rows = new ArrayList<>(canonicalArtifactSet.size());
			for (UUID canonical : canonicalArtifactSet) {
				ReleaseArtifactIndex idx = new ReleaseArtifactIndex();
				idx.setOrg(orgUuid);
				idx.setReleaseUuid(releaseUuid);
				idx.setCanonicalArtifactUuid(canonical);
				rows.add(idx);
			}
			saveAllChunked(rows, releaseArtifactIndexRepository::saveAll);
		}
		// SAFE-36 REQ-3609: on every pass, complete or not, so the count describes the same
		// artifact set as the index just written.
		releaseRepository.updateSbomNotAnalysableBomCount(releaseUuid, notAnalysableBomCount);
		if (drift) {
			log.info("SBOM reconcile of release {}: a mapping or a committed digest moved during the pass; index written from the current rows, release not stamped",
					releaseUuid);
		}
		// Only stamp the cookie when every BOM artifact was ingested -- see
		// reconcileReleaseSbomComponents' return contract.
		if (complete && !drift) markReleaseReconciled(releaseUuid);
		return drift;
	}

	// ===================================================================
	// Enrichment puller — pulls BEAR-enriched licenses into sbom_components
	// ===================================================================

	/**
	 * Pull BEAR-enriched licenses for an org's un-enriched matchable components,
	 * stamping {@code sbom_components.enriched_at} so the synthetic Dependency-Track
	 * gate can ship them. The front step of the every-minute synthetic tick.
	 *
	 * <p>Skips entirely for orgs without BEAR configured — their components ship
	 * un-gated (see {@link SyntheticSbomService#submitOrg}) and would otherwise
	 * churn here forever (enriched_at would never be set).
	 *
	 * <p>Picks the oldest un-enriched matchable components, dedupes them to the
	 * BOMs that declare them, and probes rebom for each BOM's enrichment status.
	 * COMPLETED → parse it and stamp every component it carries; PENDING / FAILED
	 * (rebom's own scheduler retries those) / SKIPPED → skip and move to the next
	 * BOM ("add one more") until {@value #ENRICHMENT_PULL_TARGET} BOMs are pulled
	 * or candidates run out. Each pull stamps the whole BOM, so a single tick
	 * covers far more than the target component count.
	 */
	public void pullEnrichmentForOrg(UUID orgUuid) {
		if (orgUuid == null) return;
		boolean bearConfigured;
		try {
			bearConfigured = rebomService.isEnrichmentConfigured(orgUuid);
		} catch (Exception e) {
			log.error("Enrichment puller: unable to determine BEAR config for org {}: {}",
					orgUuid, e.getMessage(), e);
			return;
		}
		if (!bearConfigured) return;

		EnrichTickStats t = new EnrichTickStats();
		long ph = System.currentTimeMillis();
		List<SbomComponent> candidates = sbomComponentRepository
				.findUnenrichedMatchableByOrgOrdered(orgUuid.toString(), ENRICHMENT_CANDIDATE_WINDOW);
		t.msWindow = System.currentTimeMillis() - ph;
		t.window = candidates.size();
		if (candidates.isEmpty()) return;

		// Twin-copy first: anything in this window that shares COORDINATES with an
		// already-enriched row inherits its enrichment DB-side -- license metadata
		// is qualifier-invariant (see Utils.purlsSameCoordinates), so no rebom
		// pull is needed for those. On CI-heavy estates this collapses the bulk
		// of a historical backlog without parsing a single BOM, and shrinks the
		// residue the pull path must handle.
		ph = System.currentTimeMillis();
		t.twinStamped = twinCopyEnrichment(orgUuid, candidates);
		t.msTwin = System.currentTimeMillis() - ph;

		// Dedupe the STILL-un-enriched candidates to distinct BOMs, oldest-first,
		// bounded. BOMs in the pull backoff are skipped HERE, before they consume
		// one of the probe slots: residue components head the oldest-first window
		// and all resolve to recently-pulled BOMs, so filtering only at pull time
		// let dead BOMs fill the entire probe set and starve pullable ones deeper
		// in the window (drain decays, then cliffs to zero pulls per tick).
		ph = System.currentTimeMillis();
		Set<UUID> bomIds = new LinkedHashSet<>();
		Map<UUID, List<SbomComponent>> candidatesByBom = new HashMap<>();
		for (SbomComponent sc : candidates) {
			if (bomIds.size() >= ENRICHMENT_MAX_BOMS_PROBED) break;
			if (sc.getEnrichedAt() != null) { t.alreadyEnriched++; continue; } // twin-copy above
			UUID bomId = resolveBomForComponent(orgUuid, sc.getUuid());
			if (bomId == null) { t.unresolvable++; continue; }
			if (isInPullBackoff(bomId)) { t.backoffSkip++; continue; }
			t.resolveOk++;
			bomIds.add(bomId);
			candidatesByBom.computeIfAbsent(bomId, k -> new ArrayList<>()).add(sc);
		}
		t.boms = bomIds.size();
		t.msResolve = System.currentTimeMillis() - ph;

		ph = System.currentTimeMillis();
		int pulls = 0;
		for (UUID bomId : bomIds) {
			if (pulls >= ENRICHMENT_PULL_TARGET) break;
			if (isInPullBackoff(bomId)) { t.backoffSkip++; continue; } // belt-and-braces
			try {
				RebomService.BomMeta meta = rebomService.getBomMetadataById(bomId, orgUuid);
				RebomService.EnrichmentStatus st = meta != null ? meta.enrichmentStatus() : null;
				if (st == null) { t.stNullMeta++; continue; }
				switch (st) {
					case COMPLETED -> t.stCompleted++;
					case PENDING -> t.stPending++;
					case FAILED -> t.stFailed++;
					case SKIPPED -> t.stSkipped++;
				}
				if (st != RebomService.EnrichmentStatus.COMPLETED) {
					// PENDING / FAILED / SKIPPED — not ready; try the next BOM.
					continue;
				}
				t.pullAttempted++;
				ParsedBom parsed = rebomService.parseBom(bomId, orgUuid);
				if (parsed == null || parsed.components() == null) {
					// Previously a SILENT continue: no stamp, no strike, no
					// backoff, no pulls++, no log -- so an unparseable head BOM
					// was re-attempted every tick forever while its candidates
					// squatted in the window ({COMPLETED=N} with terminal=0 and
					// an unchanged drain rate, observed live 2026-07-26 right
					// after the terminal-state deploy).
					t.parseNull++;
					t.strikeUnpullable += handlePullFailure(orgUuid, bomId, candidatesByBom,
							"parse returned no components");
					continue;
				}
				Map<String, List<Map<String, Object>>> licByCanonical = licensesByRowKey(
						parsed.components(), candidatesByBom.getOrDefault(bomId, List.of()));
				int[] stamped = self.stampEnrichedLicenses(orgUuid, licByCanonical);
				t.byteStamped += stamped[0];
				t.coordStamped += stamped[1];
				recentlyPulledBoms.put(bomId, java.time.Instant.now());
				pullFailureCounts.remove(bomId);
				pulls++;
				t.pullOk++;
				// One-strike terminal: this candidate's OWN representative BOM has
				// now been fully pulled and stamped (byte + coordinate passes), and
				// twin-copy already ran this tick. A candidate that is STILL
				// un-enriched here is provably at a dead end -- no mechanism can
				// ever enrich it -- and without a terminal state it squats at the
				// head of the oldest-first window forever, decaying the drain
				// (observed as persistent {COMPLETED=N} residue). Terminal rows
				// keep enriched_at NULL and leave the matchable universe entirely
				// (candidate window, buckets, fan-out gate, stall counts) -- see
				// V75 / SbomComponentFlowControl.
				int terminal = 0;
				List<UUID> markedUuids = new ArrayList<>();
				for (SbomComponent cand : candidatesByBom.getOrDefault(bomId, List.of())) {
					SbomComponent fresh = sbomComponentRepository.findById(cand.getUuid()).orElse(null);
					if (fresh == null || fresh.getEnrichedAt() != null || fresh.isEnrichmentTerminal()) continue;
					int marked = sbomComponentRepository.markEnrichmentTerminal(
							fresh.getUuid(), "OWN_BOM_PULLED_UNMATCHED");
					terminal += marked;
					if (marked > 0) markedUuids.add(fresh.getUuid());
				}
				// TPF-114 W1: a terminal mark can clear a canonical's coverage gate without
				// moving any bucket date, so the canonicals holding the marked rows are
				// requeued for fan-out, after the marks committed.
				if (terminal > 0) requeueFanOutForMarkedComponents(orgUuid, markedUuids);
				t.strikeMatched += terminal;
				if (terminal > 0) {
					log.warn("Enrichment terminal: {} component(s) of bom {} (org {}) marked "
							+ "unenrichable after their own BOM pulled without matching them",
							terminal, bomId, orgUuid);
				}
			} catch (Exception e) {
				t.parseErr++;
				log.error("Enrichment pull failed for bom {} (org {}): {}",
						bomId, orgUuid, e.getMessage(), e);
				t.strikeUnpullable += handlePullFailure(orgUuid, bomId, candidatesByBom, e.getMessage());
			}
		}
		t.msPullLoop = System.currentTimeMillis() - ph;
		// debug level (operator request, after the line served its diagnostic
		// purpose at error level): enable via logger config when investigating.
		log.debug("[ENRICH-TICK] org={} window={} alreadyEnriched={} twinStamped={} "
				+ "resolve={{ok:{}, unresolvable:{}, backoffSkip:{}}} boms={} "
				+ "probeStatus={{COMPLETED:{}, PENDING:{}, FAILED:{}, SKIPPED:{}, nullMeta:{}, probeErr:{}}} "
				+ "pulls={{attempted:{}, ok:{}, parseNull:{}, parseErr:{}}} "
				+ "stamped={{byte:{}, coordinate:{}}} strikes={{matched:{}, unpullable:{}, failCounters:{}}} "
				+ "ms={{window:{}, twin:{}, resolve:{}, pullLoop:{}}}",
				orgUuid, t.window, t.alreadyEnriched, t.twinStamped,
				t.resolveOk, t.unresolvable, t.backoffSkip, t.boms,
				t.stCompleted, t.stPending, t.stFailed, t.stSkipped, t.stNullMeta, t.probeErr,
				t.pullAttempted, t.pullOk, t.parseNull, t.parseErr,
				t.byteStamped, t.coordStamped, t.strikeMatched, t.strikeUnpullable, pullFailureCounts.size(),
				t.msWindow, t.msTwin, t.msResolve, t.msPullLoop);
	}

	/**
	 * The licences of a pulled BOM by the canonical purl of the rows that carry its components. The canonical-form
	 * sweep keeps the letter case of the upload and rebom's canonical does not, so a component is listed under the
	 * sweep's key and not under rebom's, which can be another package's.
	 *
	 * <p>A candidate row of this BOM that still has no entry gets one under its own key: the licences of the component
	 * with its coordinates, or, when only rebom's lower-cased canonical matches it, an empty list. An empty list marks
	 * the row enriched and leaves its licences as they are. A row with no entry is not in its BOM.
	 */
	static Map<String, List<Map<String, Object>>> licensesByRowKey(List<ParsedBomComponent> components,
			List<SbomComponent> candidates) {
		Map<String, List<Map<String, Object>>> byKey = new LinkedHashMap<>();
		for (ParsedBomComponent pc : components) {
			if (pc == null || pc.canonicalPurl() == null) continue;
			byKey.putIfAbsent(Utils.correctedCanonicalPurl(pc.fullPurl(), pc.canonicalPurl()), pc.licenses());
		}
		List<String> missing = candidates.stream().map(SbomComponent::getCanonicalPurl)
				.filter(key -> key != null && !byKey.containsKey(key)).distinct().toList();
		if (missing.isEmpty()) return byKey;

		Map<String, List<Map<String, Object>>> byCoordinates = new HashMap<>();
		byKey.forEach((key, licenses) -> {
			String coordinates = Utils.purlSemanticKey(Utils.withoutQualifiers(key));
			if (coordinates != null) byCoordinates.putIfAbsent(coordinates, licenses == null ? List.of() : licenses);
		});
		Set<String> folded = new HashSet<>();
		for (ParsedBomComponent pc : components) {
			String form = pc == null ? null : Utils.purlFoldedCoordinates(pc.canonicalPurl());
			if (form != null) folded.add(form);
		}
		for (String key : missing) {
			String coordinates = Utils.purlSemanticKey(Utils.withoutQualifiers(key));
			String form = Utils.purlFoldedCoordinates(key);
			if (coordinates != null && byCoordinates.containsKey(coordinates)) {
				byKey.put(key, byCoordinates.get(coordinates));
			} else if (form != null && folded.contains(form)) {
				byKey.put(key, List.of());
			}
		}
		return byKey;
	}

	/**
	 * Shared dead-end handling for a BOM whose pull could not complete (parse
	 * null/empty or exception): back it off so it stops burning attempts every
	 * tick, and after {@link #PULL_FAILURES_BEFORE_TERMINAL} consecutive
	 * failures mark its window candidates enrichment-terminal
	 * (OWN_BOM_UNPULLABLE) -- they are exactly as dead-ended as
	 * pulled-but-unmatched candidates, which the one-strike path already
	 * covers. A successful pull resets the counter (see the success branch).
	 */
	private int handlePullFailure(UUID orgUuid, UUID bomId,
			Map<UUID, List<SbomComponent>> candidatesByBom, String cause) {
		recentlyPulledBoms.put(bomId, java.time.Instant.now());
		int failures = pullFailureCounts.merge(bomId, 1, Integer::sum);
		if (failures < PULL_FAILURES_BEFORE_TERMINAL) {
			log.warn("Enrichment pull for bom {} (org {}) failed ({} of {} before terminal): {}",
					bomId, orgUuid, failures, PULL_FAILURES_BEFORE_TERMINAL, cause);
			return 0;
		}
		int terminal = 0;
		List<UUID> markedUuids = new ArrayList<>();
		for (SbomComponent cand : candidatesByBom.getOrDefault(bomId, List.of())) {
			SbomComponent fresh = sbomComponentRepository.findById(cand.getUuid()).orElse(null);
			if (fresh == null || fresh.getEnrichedAt() != null || fresh.isEnrichmentTerminal()) continue;
			int marked = sbomComponentRepository.markEnrichmentTerminal(
					fresh.getUuid(), "OWN_BOM_UNPULLABLE");
			terminal += marked;
			if (marked > 0) markedUuids.add(fresh.getUuid());
		}
		// TPF-114 W2: same requeue as the pulled-unmatched marks.
		if (terminal > 0) requeueFanOutForMarkedComponents(orgUuid, markedUuids);
		pullFailureCounts.remove(bomId);
		log.warn("Enrichment terminal: {} component(s) of UNPULLABLE bom {} (org {}) marked "
				+ "unenrichable after {} consecutive failed pulls ({})",
				terminal, bomId, orgUuid, PULL_FAILURES_BEFORE_TERMINAL, cause);
		return terminal;
	}

	/**
	 * Requeue for fan-out the canonicals holding components this tick marked
	 * enrichment-terminal (TPF-114 W1/W2,
	 * ArtifactCanonicalMapRepository.requeueFanOutForComponents). Bounded by the
	 * window: at most ENRICHMENT_CANDIDATE_WINDOW uuids. A failure is logged and
	 * does not undo the marks; the canonical then waits for a covering bucket move
	 * or the operator's force re-upload.
	 */
	private void requeueFanOutForMarkedComponents(UUID orgUuid, List<UUID> markedUuids) {
		if (markedUuids.isEmpty()) return;
		try {
			artifactCanonicalMapRepository.requeueFanOutForComponents(orgUuid, markedUuids);
		} catch (Exception e) {
			log.error("Fan-out requeue after enrichment-terminal marks failed for org {}", orgUuid, e);
		}
	}

	/**
	 * Stall-report diagnostics ONLY (no behavioral change): probe the BOMs behind
	 * the oldest {@code sampleSize} un-enriched components and summarize their
	 * rebom enrichment statuses, plus estimate how many distinct BOMs back the
	 * whole backlog. Interpretation guide, since this exists to pick the fix:
	 *
	 * <ul>
	 *   <li>{@code PENDING} dominant -- rebom never enriched these (pre-BEAR
	 *       uploads) and nothing requests enrichment on the synthetic path: an
	 *       active backfill is the fix, sized by the distinct-BOM estimate.</li>
	 *   <li>{@code SKIPPED} / {@code FAILED} dominant -- terminal statuses being
	 *       treated as retry-later: terminal-status handling is the fix.</li>
	 *   <li>{@code COMPLETED} appearing at all -- the BOM was pulled but these
	 *       components did not stamp: canonical-purl encoding-era mismatch
	 *       between the fresh parse and the stored rows is the prime suspect.</li>
	 * </ul>
	 *
	 * Called only at the rate-limited (~2h) stall-report cadence; the distinct-BOM
	 * estimate is capped at {@code BOM_ESTIMATE_COMPONENT_CAP} components to bound
	 * cost on very large backlogs (reported as "&gt;=" when capped).
	 */
	public String summarizeEnrichmentStall(UUID orgUuid, int sampleSize) {
		try {
			List<SbomComponent> candidates = sbomComponentRepository
					.findUnenrichedMatchableByOrgOrdered(orgUuid.toString(), sampleSize);
			Map<String, Integer> byStatus = new LinkedHashMap<>();
			int unresolvable = 0;
			Set<UUID> seen = new HashSet<>();
			for (SbomComponent sc : candidates) {
				UUID bomId = resolveBomForComponent(orgUuid, sc.getUuid());
				if (bomId == null) { unresolvable++; continue; }
				if (!seen.add(bomId)) continue;
				try {
					RebomService.BomMeta meta = rebomService.getBomMetadataById(bomId, orgUuid);
					String st = meta != null && meta.enrichmentStatus() != null
							? meta.enrichmentStatus().name() : "UNKNOWN";
					byStatus.merge(st, 1, Integer::sum);
				} catch (Exception e) {
					byStatus.merge("PROBE_ERROR", 1, Integer::sum);
				}
			}
			String completedNote = byStatus.containsKey("COMPLETED")
					? " (COMPLETED = pullable; healthy while the head advances between reports -- "
					+ "only suspect a wedge if the oldest-created stamp is frozen across reports)"
					: "";
			// Distinct-BOM estimate: how many representative canonical artifacts
			// back the un-enriched backlog -- the unit any backfill would work in.
			long[] est = estimateDistinctBomsBehindBacklog(orgUuid);
			String bomEstimate = est[1] == 1
					? (">=" + est[0] + " (capped sample)")
					: String.valueOf(est[0]);
			long unresolvableTotal = sbomComponentRepository
					.countUnresolvableUnenriched(orgUuid.toString());
			long terminalTotal = sbomComponentRepository.countEnrichmentTerminal(orgUuid.toString());
			return String.format("oldest-%d sample -> distinct-BOM statuses %s%s%s; "
					+ "distinct BOMs behind whole backlog: %s; "
					+ "unresolvable (orphaned, GC-pending) across backlog: %d; terminal (unenrichable, excluded): %d",
					sampleSize, byStatus, completedNote,
					unresolvable > 0 ? (", " + unresolvable + " of sample with no resolvable BOM") : "",
					bomEstimate, unresolvableTotal, terminalTotal);
		} catch (Exception e) {
			return "diagnostics unavailable: " + e.getMessage();
		}
	}

	/** Cap for the distinct-BOM estimate scan, bounding report cost on huge backlogs. */
	private static final int BOM_ESTIMATE_COMPONENT_CAP = 20000;

	/** @return [distinctCount, capped(0/1)] */
	private long[] estimateDistinctBomsBehindBacklog(UUID orgUuid) {
		List<SbomComponent> backlog = sbomComponentRepository
				.findUnenrichedMatchableByOrgOrdered(orgUuid.toString(), BOM_ESTIMATE_COMPONENT_CAP);
		Set<UUID> canonicalArtifacts = new HashSet<>();
		for (SbomComponent sc : backlog) {
			var asc = artifactSbomComponentRepository
					.findFirstByOrgAndSbomComponentUuid(orgUuid, sc.getUuid());
			asc.ifPresent(a -> canonicalArtifacts.add(a.getCanonicalArtifactUuid()));
		}
		return new long[]{canonicalArtifacts.size(),
				backlog.size() >= BOM_ESTIMATE_COMPONENT_CAP ? 1 : 0};
	}

	/**
	 * Bounded GC of orphaned canonical components -- see
	 * {@code SbomComponentRepository.deleteOrphanedUnbucketedComponents} for the
	 * full safety argument (unreferenced = attributes to nothing; unbucketed =
	 * unknown to buckets/ref_maps/content hashes).
	 *
	 * @return rows deleted this pass.
	 */
	public int gcOrphanedComponents(int limit) {
		return sbomComponentRepository.deleteOrphanedUnbucketedComponents(limit);
	}

	private boolean isInPullBackoff(UUID bomId) {
		java.time.Instant pulledAt = recentlyPulledBoms.get(bomId);
		return pulledAt != null
				&& pulledAt.isAfter(java.time.Instant.now().minus(ENRICHMENT_PULL_BACKOFF));
	}

	/**
	 * Inherit enrichment across coordinate classes, DB-side: for each un-enriched
	 * candidate, if ANY already-enriched row of the org shares its COORDINATES
	 * (type/namespace/name/version -- {@link Utils#purlsSameCoordinates}, license
	 * scope only), copy licenses + stamp {@code enriched_at}. One batched lookup
	 * for the whole candidate window; matching in Java because name+version alone
	 * is NOT sufficient (same name+version under a different purl type is a
	 * different package -- the type/namespace check is what makes this safe).
	 *
	 * <p>Fill-once semantics preserved: only rows with {@code enriched_at IS NULL}
	 * are written, and a later real pull never overwrites an inherited stamp
	 * (same accepted approximation as {@code stampEnrichedLicenses}).
	 *
	 * @return components stamped by inheritance this pass.
	 */
	int twinCopyEnrichment(UUID orgUuid, List<SbomComponent> candidates) {
		Map<String, List<SbomComponent>> unenrichedByName = new HashMap<>();
		for (SbomComponent sc : candidates) {
			if (sc.getEnrichedAt() != null) continue;
			String name = coordinateName(sc);
			if (name != null) unenrichedByName.computeIfAbsent(name, k -> new ArrayList<>()).add(sc);
		}
		if (unenrichedByName.isEmpty()) return 0;
		int stamped = 0;
		try {
			for (SbomComponent twin :
					sbomComponentRepository.findCandidatesByOrgAndNames(orgUuid, unenrichedByName.keySet())) {
				if (twin.getEnrichedAt() == null) continue; // only enriched rows can donate
				String name = coordinateName(twin);
				List<SbomComponent> takers = name != null ? unenrichedByName.get(name) : null;
				if (takers == null) continue;
				for (SbomComponent taker : takers) {
					if (taker.getEnrichedAt() != null) continue;
					if (!Utils.purlsSameCoordinates(taker.getCanonicalPurl(), twin.getCanonicalPurl())) continue;
					if (twin.getLicenses() != null && !twin.getLicenses().isEmpty()) {
						taker.setLicenses(twin.getLicenses());
					}
					ZonedDateTime now = ZonedDateTime.now();
					taker.setEnrichedAt(now);
					taker.setLastUpdatedDate(now);
					try {
						sbomComponentRepository.save(taker);
						stamped++;
					} catch (OptimisticLockingFailureException | DataIntegrityViolationException ignored) {
					}
				}
			}
		} catch (Exception e) {
			log.error("Enrichment twin-copy failed for org {}: {}", orgUuid, e.getMessage(), e);
		}
		return stamped;
	}

	/** Component name for coordinate grouping: record_data first, canonical parse fallback. */
	private String coordinateName(SbomComponent sc) {
		if (sc.getRecordData() != null && sc.getRecordData().get("name") instanceof String n) return n;
		if (sc.getCanonicalPurl() == null) return null;
		try {
			return new com.github.packageurl.PackageURL(
					sc.getCanonicalPurl().replace("+", "%2B")).getName();
		} catch (com.github.packageurl.MalformedPackageURLException e) {
			return null;
		}
	}

	/**
	 * Resolve a representative BOM id for a canonical sbom_component (REQ-1215): from the canonical
	 * of a component row declaring it, page the canonical's map rows of the org and take the first
	 * artifact whose current record is SINGLE with the row's content digest (a null row digest
	 * accepts the artifact as before); its internal BOM id is the BOM to fetch. A content key is not
	 * an artifact uuid, and a legacy canonical's own artifact may now hold other content. With no
	 * match, the canonical uuid is read as an artifact, as before. Null when nothing resolves.
	 */
	private UUID resolveBomForComponent(UUID orgUuid, UUID sbomComponentUuid) {
		Optional<UUID> canonical = artifactSbomComponentRepository
				.findFirstByOrgAndSbomComponentUuid(orgUuid, sbomComponentUuid)
				.map(ArtifactSbomComponent::getCanonicalArtifactUuid);
		if (canonical.isEmpty()) return null;
		ZonedDateTime afterCreated = BEFORE_ANY_ROW;
		UUID afterUuid = ZERO_UUID;
		while (true) {
			List<ArtifactCanonicalMapRepository.CanonicalMember> page = artifactCanonicalMapRepository
					.findArtifactsOfCanonical(orgUuid, canonical.get(), afterCreated, afterUuid, ENRICHMENT_MEMBER_PAGE);
			if (page == null || page.isEmpty()) break;
			for (ArtifactCanonicalMapRepository.CanonicalMember m : page) {
				Optional<ArtifactData> oad = artifactService.getArtifactData(m.getArtifactUuid());
				if (oad.isEmpty() || oad.get().getInternalBom() == null || oad.get().getInternalBom().id() == null) continue;
				if (m.getContentDigest() != null) {
					RearmDigest rd = CanonicalContentPolicy.rearmDigest(oad.get().getDigestRecords());
					if (rd.state() != RearmDigestState.SINGLE || !m.getContentDigest().equals(rd.digest())) continue;
				}
				return oad.get().getInternalBom().id();
			}
			if (page.size() < ENRICHMENT_MEMBER_PAGE) break;
			ArtifactCanonicalMapRepository.CanonicalMember last = page.get(page.size() - 1);
			afterCreated = last.getCreatedDate().atZone(ZoneOffset.UTC);
			afterUuid = last.getUuid();
		}
		return canonical.flatMap(artifactService::getArtifactData)
				.map(ad -> ad.getInternalBom() != null ? ad.getInternalBom().id() : null)
				.orElse(null);
	}

	/**
	 * Stamp enriched licenses + {@code enriched_at} for the components of one
	 * COMPLETED BOM, in place (UPDATE, never delete+reinsert). Fill-once: a
	 * component already enriched (by a prior pull of another BOM sharing it) is
	 * left untouched, so we never re-stamp or overwrite.
	 */
	@Transactional
	public int[] stampEnrichedLicenses(UUID orgUuid, Map<String, List<Map<String, Object>>> licByCanonical) {
		int byteStamped = 0;
		int coordStamped = 0;
		if (licByCanonical == null || licByCanonical.isEmpty()) return new int[]{0, 0};
		List<String> canonicals = new ArrayList<>(licByCanonical.keySet());
		// Byte-match first; coordinate-variant rows are stamped by the pass below.
		Set<String> byteMatched = new HashSet<>();
		for (SbomComponent sc :
				sbomComponentRepository.findByOrgAndCanonicalPurlIn(orgUuid.toString(), canonicals)) {
			byteMatched.add(sc.getCanonicalPurl());
			// Fill-once: never re-stamp or overwrite an already-enriched component.
			// TODO: revisit for skip-patterned components — one skipped during this
			// BOM's enrichment keeps raw licenses but is still stamped here, so a
			// later BOM that does enrich it won't update it (accepted limitation).
			if (sc.getEnrichedAt() != null) continue;
			List<Map<String, Object>> lic = licByCanonical.get(sc.getCanonicalPurl());
			if (lic != null && !lic.isEmpty()) sc.setLicenses(lic);
			ZonedDateTime now = ZonedDateTime.now();
			sc.setEnrichedAt(now);
			sc.setLastUpdatedDate(now);
			try {
				sbomComponentRepository.save(sc);
				byteStamped++;
			} catch (OptimisticLockingFailureException | DataIntegrityViolationException ex) {
				// Lost a race with a concurrent writer (reconcile / another pull);
				// the other write wins. Re-evaluated next tick if still un-enriched.
			}
		}
		// Coordinate pass: stored canonicals may be qualifier-stripped (pre-#281
		// eras, V66 skipped) or encoding-era variants of the fresh parse's
		// canonical, so the byte match above can stamp NOTHING from a pulled BOM
		// -- diagnosed live 2026-07-26 as {COMPLETED=N} heading a 63k un-enriched
		// backlog: the same BOMs pulled every tick, zero rows stamped, window
		// never advancing. License metadata is qualifier-invariant, so stamping
		// may cross qualifier/encoding variants (purlsSameCoordinates -- license
		// scope ONLY; identity logic keeps the strict comparator).
		//
		// Batched per review: canonicals already byte-matched are skipped, and
		// the remaining names are resolved in ONE query per pulled BOM
		// (findCandidatesByOrgAndNames) with version+coordinate matching done
		// here -- the per-canonical unindexed probe was ~300 org-wide scans per
		// BOM on the shared tick during a drain.
		Map<String, List<String>> unmatchedByName = new HashMap<>();
		for (String canonical : canonicals) {
			if (byteMatched.contains(canonical)) continue;
			try {
				com.github.packageurl.PackageURL parsed =
						new com.github.packageurl.PackageURL(canonical.replace("+", "%2B"));
				if (parsed.getName() == null) continue;
				unmatchedByName.computeIfAbsent(parsed.getName(), k -> new ArrayList<>()).add(canonical);
			} catch (com.github.packageurl.MalformedPackageURLException ignored) {
			}
		}
		if (unmatchedByName.isEmpty()) return new int[]{byteStamped, coordStamped};
		try {
			for (SbomComponent candidate :
					sbomComponentRepository.findCandidatesByOrgAndNames(orgUuid, unmatchedByName.keySet())) {
				if (candidate.getEnrichedAt() != null) continue;
				if (byteMatched.contains(candidate.getCanonicalPurl())) continue;
				// Name from record_data, falling back to parsing the row's own
				// canonical -- legacy rows can have sparse record_data.
				String candName = candidate.getRecordData() != null
						&& candidate.getRecordData().get("name") instanceof String cn ? cn : null;
				if (candName == null && candidate.getCanonicalPurl() != null) {
					try {
						candName = new com.github.packageurl.PackageURL(
								candidate.getCanonicalPurl().replace("+", "%2B")).getName();
					} catch (com.github.packageurl.MalformedPackageURLException ignored) {
					}
				}
				List<String> sameName = candName != null ? unmatchedByName.get(candName) : null;
				if (sameName == null) continue;
				for (String canonical : sameName) {
					if (!Utils.purlsSameCoordinates(canonical, candidate.getCanonicalPurl())) continue;
					List<Map<String, Object>> lic = licByCanonical.get(canonical);
					if (lic != null && !lic.isEmpty()) candidate.setLicenses(lic);
					ZonedDateTime now = ZonedDateTime.now();
					candidate.setEnrichedAt(now);
					candidate.setLastUpdatedDate(now);
					try {
						sbomComponentRepository.save(candidate);
						coordStamped++;
					} catch (OptimisticLockingFailureException | DataIntegrityViolationException ignored) {
					}
					break;
				}
			}
		} catch (Exception e) {
			log.error("Coordinate-pass enrichment stamp failed (org {}): {}", orgUuid, e.getMessage(), e);
		}
		return new int[]{byteStamped, coordStamped};
	}

	/**
	 * Gives the reconciled components their RULE overlay rows (FDAW-20 3.5) once the reconcile commits, when
	 * the organization holds an ACTIVE rule. The pass runs in its own page transactions; a failure is logged
	 * and never fails the reconcile: the component then has no RULE row until a matching rule is next saved.
	 * Package-private for the vendored verbs (FDAW-151 3.2a), which run it for their one key.
	 */
	void applyOverlayRulesAfterCommit(UUID orgUuid, Collection<String> reconciledKeys) {
		// Null only in a rig that builds this service by hand without the rule service.
		if (null == sbomOverlayRuleService || reconciledKeys.isEmpty() || !sbomOverlayRuleService.hasActiveRules(orgUuid)) {
			return;
		}
		List<String> keys = List.copyOf(reconciledKeys);
		Runnable pass = () -> {
			try {
				sbomOverlayRuleService.applyToKeys(orgUuid, keys);
			} catch (RuntimeException e) {
				log.error("Overlay rule pass after reconcile failed for org {} over {} keys", orgUuid, keys.size(), e);
			}
		};
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			pass.run();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				pass.run();
			}
		});
	}

	/**
	 * Parse one canonical artifact's BOM via rebom and write the
	 * per-component {@code artifact_sbom_components} rows. Called only
	 * when the canonical's rows don't already exist on disk, and since
	 * SAFE-12 only for an artifact without a REARM digest (a digest-bearing
	 * artifact is parsed by the proven fetch and written in its move
	 * transaction, {@link #applyCanonicalMove}).
	 *
	 * <p>Annotated {@code @Transactional} so each canonical's persist runs
	 * in its own short-lived session -- see {@link #reconcileReleaseSbomComponents}
	 * for why the outer method dropped the transaction wrapper. Must be
	 * called through Spring's proxy ({@code self.*}) for the annotation to
	 * fire.
	 *
	 * @return true when the parse output was upserted (an empty BOM counts --
	 *   zero components is a legitimate parse); false when the parsed BOM
	 *   could not be fetched from rebom, so the caller can treat the
	 *   artifact as skipped-this-pass instead of silently complete.
	 */
	@Transactional
	public boolean parseAndUpsertArtifactSbomComponents(
			ArtifactData ad, UUID canonicalArtifactUuid, UUID orgUuid) {

		ParsedBom parsed;
		try {
			parsed = rebomService.parseBom(ad.getInternalBom().id(), orgUuid);
		} catch (Exception e) {
			log.error("Unable to fetch parsed BOM for artifact {} (bom {}): {}",
					ad.getUuid(), ad.getInternalBom().id(), e.getMessage(), e);
			return false;
		}
		if (parsed == null) return false;
		// The raw ParsedBom can be tens of MB for large BOMs; only the aggregation is kept.
		ParsedContent content = aggregateParsedBom(parsed);
		writeComponents(content, canonicalArtifactUuid, orgUuid, true);
		return true;
	}

	/**
	 * Aggregate a parsed BOM in memory: the components keyed by canonical purl and their in-edges
	 * (parents) keyed by target canonical purl. No database access.
	 */
	ParsedContent aggregateParsedBom(ParsedBom parsed) {
		Map<String, ComponentAggregation> componentAggs = new LinkedHashMap<>();
		if (parsed.components() != null) {
			for (ParsedBomComponent pc : parsed.components()) {
				if (pc == null || pc.canonicalPurl() == null) continue;
				ComponentAggregation agg = componentAggs.computeIfAbsent(
						pc.canonicalPurl(), k -> new ComponentAggregation(pc));
				agg.mergeSample(pc);
				agg.setExactPurl(pc.fullPurl());
			}
		}
		Map<String, Map<ParentKey, ParentEdge>> parentAggs = new LinkedHashMap<>();
		if (parsed.dependencies() != null) {
			for (ParsedBomDependency pd : parsed.dependencies()) {
				if (pd == null || pd.sourceCanonicalPurl() == null
						|| pd.targetCanonicalPurl() == null) continue;
				ParentKey key = new ParentKey(pd.sourceCanonicalPurl(), relationshipType(pd));
				ParentEdge edge = new ParentEdge(pd.sourceFullPurl(), pd.targetFullPurl());
				parentAggs.computeIfAbsent(pd.targetCanonicalPurl(), k -> new LinkedHashMap<>())
						.putIfAbsent(key, edge);
			}
		}
		return new ParsedContent(componentAggs, parentAggs);
	}

	/**
	 * Write aggregated content as {@code canonical}'s component rows inside the caller's transaction
	 * (the SAFE-12 move): the sbom_components upsert and the row inserts. A conflict is not caught:
	 * it rolls the move back and the resolution retries (REQ-1209). An empty BOM writes no row.
	 */
	public void writeCanonicalComponents(ParsedContent content, UUID canonicalArtifactUuid, UUID orgUuid) {
		writeComponents(content, canonicalArtifactUuid, orgUuid, false);
	}

	private void writeComponents(ParsedContent content, UUID canonicalArtifactUuid, UUID orgUuid,
			boolean tolerateConflicts) {
		Map<String, ComponentAggregation> componentAggs = content.components;
		Map<String, Map<ParentKey, ParentEdge>> parentAggs = content.parents;
		// Empty component list is a legitimate parse (a BOM with no deps) --
		// the artifact is fully processed, not skipped.
		if (componentAggs.isEmpty()) return;

		// Upsert canonical sbom_components and get back canonical->uuid map.
		Map<String, UUID> canonicalToUuid = upsertSbomComponents(componentAggs.values(), orgUuid);
		applyOverlayRulesAfterCommit(orgUuid, canonicalToUuid.keySet());

		// Write one artifact_sbom_components row per component in this BOM.
		List<ArtifactSbomComponent> rows = new ArrayList<>(componentAggs.size());
		for (Map.Entry<String, ComponentAggregation> e : componentAggs.entrySet()) {
			String canonical = e.getKey();
			UUID componentUuid = canonicalToUuid.get(canonical);
			if (componentUuid == null) continue;

			List<Map<String, Object>> parentsJson = renderParents(
					parentAggs.get(canonical), canonicalToUuid);

			ArtifactSbomComponent row = new ArtifactSbomComponent();
			row.setOrg(orgUuid);
			row.setCanonicalArtifactUuid(canonicalArtifactUuid);
			row.setSbomComponentUuid(componentUuid);
			row.setExactPurl(e.getValue().getExactPurl() != null
					? e.getValue().getExactPurl() : canonical);
			row.setParents(parentsJson);
			rows.add(row);
		}

		if (!tolerateConflicts) {
			saveAllChunked(rows, artifactSbomComponentRepository::saveAll);
			return;
		}
		try {
			saveAllChunked(rows, artifactSbomComponentRepository::saveAll);
		} catch (DataIntegrityViolationException dive) {
			// Lost the race with a concurrent reconcile of the same canonical --
			// per-row save in case some were inserted, ignore conflicts. Chunked
			// flush already happened on prior batches; no harm.
			for (ArtifactSbomComponent row : rows) {
				try {
					artifactSbomComponentRepository.save(row);
				} catch (DataIntegrityViolationException ignored) {
				}
			}
		}
	}

	/**
	 * Batch-save with intermediate {@code flush() + clear()} so the L1 cache
	 * doesn't hold every entity inserted by a single call. Important when
	 * one canonical artifact's BOM yields thousands of {@link ArtifactSbomComponent}
	 * rows.
	 */
	private <T> void saveAllChunked(List<T> rows, java.util.function.Function<List<T>, Iterable<T>> saver) {
		if (rows == null || rows.isEmpty()) return;
		int size = rows.size();
		for (int i = 0; i < size; i += FLUSH_CHUNK) {
			List<T> chunk = rows.subList(i, Math.min(i + FLUSH_CHUNK, size));
			saver.apply(chunk);
			entityManager.flush();
			entityManager.clear();
		}
	}

	private void markReleaseReconciled(UUID releaseUuid) {
		releaseRepository.recordSbomReconciledAtVersion(releaseUuid, CURRENT_SBOM_SCHEMA_VERSION);
	}

	// ===================================================================
	// Canonical artifact resolution (lazy, BOM artifacts only, org-scoped)
	// ===================================================================

	/**
	 * Pure canonical resolution for an artifact WITHOUT a REARM digest (or, through the unmapped
	 * sweep's old path, any artifact): digest-matches against existing artifacts, then chases the
	 * match's own mapping one hop. Since SAFE-12 a digest-bearing artifact never comes here
	 * ({@link #resolveCanonicalForContent} resolves it by the digest its map rows record); an
	 * AMBIGUOUS record is treated as no digest, so a declared value never steers a join.
	 */
	private UUID computeCanonicalArtifact(ArtifactData ad, UUID orgUuid) {
		RearmDigest rd = CanonicalContentPolicy.rearmDigest(ad.getDigestRecords());
		if (rd.state() != RearmDigestState.SINGLE) return ad.getUuid();
		Optional<Artifact> match = sharedArtifactService.findArtifactByStoredDigest(orgUuid, rd.digest());
		if (match.isEmpty()) return ad.getUuid();
		UUID matchUuid = match.get().getUuid();
		return artifactCanonicalMapRepository.findByArtifactUuid(matchUuid)
				.map(ArtifactCanonicalMap::getCanonicalArtifactUuid)
				.orElse(matchUuid);
	}

	/**
	 * What one resolution returned (REQ-1202). {@code digest} is {@code d}, null on the null-digest
	 * outcomes O1 and O2 and on a skip. {@code contentKey} is the key the index rebuild locks for
	 * this artifact: {@code key(d)} when resolved, the old row's key when skipped with a row, null
	 * otherwise. {@code loaded} is the record the resolution read (REQ-1210's drift compare).
	 */
	public record CanonicalResolution(UUID canonical, String digest, CanonicalOutcome outcome, ResolutionSkip skip,
			String contentKey, RearmDigest loaded) {

		boolean skipped() {
			return outcome == CanonicalOutcome.SKIPPED;
		}
	}

	/** One artifact as the index rebuild receives it (REQ-1210). */
	public record ResolvedBom(UUID canonical, String digest, String contentKey, boolean current, RearmDigest loaded) {}

	/** Counts of one repair-job tick (REQ-1213). */
	public record LegacyDigestSweep(int rowsRead, int stamped, int moved, int skipped) {}

	/** Why a move transaction rolled back and the resolution restarted (P6). */
	public enum MoveRetryReason { ROW_MOVED, RECORD_CHANGED, TARGET_WITHOUT_ROWS, SQL_STATE }

	/** Rolls a move transaction back so the resolution restarts from the unlocked read (3.6.3). */
	static final class CanonicalMoveRetry extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final MoveRetryReason reason;

		CanonicalMoveRetry(MoveRetryReason reason) {
			super(reason.name(), null, false, false);
			this.reason = reason;
		}

		MoveRetryReason reason() {
			return reason;
		}
	}

	/** A BOM's components and in-edges, aggregated in memory before any transaction (REQ-1209). */
	public static final class ParsedContent {
		private final Map<String, ComponentAggregation> components;
		private final Map<String, Map<ParentKey, ParentEdge>> parents;

		private ParsedContent(Map<String, ComponentAggregation> components,
				Map<String, Map<ParentKey, ParentEdge>> parents) {
			this.components = components;
			this.parents = parents;
		}

		public int componentCount() {
			return components.size();
		}
	}

	/** Content fetched and proven to be {@code digest} (REQ-1209, d12). */
	public record ContentFetch(String digest, ParsedContent content) {}

	/**
	 * Everything the move transaction re-validates, read before any lock: the artifact, its digest
	 * {@code d}, the record that gave it, and the unlocked read of its row (with the legacy
	 * derivation of a null row).
	 */
	public record MovePlan(UUID org, UUID artifact, String digest, RearmDigest loaded, boolean rowPresent,
			UUID rowCanonical, String rowDigest, LegacyDigest legacy) {

		/** The old content's digest key, when the row records or derives one. */
		String oldDigest() {
			if (!rowPresent) return null;
			if (rowDigest != null) return rowDigest;
			return legacy != null && legacy.state() == LegacyDigestState.DERIVED ? legacy.digest() : null;
		}

		/** The undecidable legacy canonical whose key the move takes, when the row's C is one. */
		UUID undecidableCanonical() {
			return rowPresent && rowDigest == null && legacy != null
					&& legacy.state() == LegacyDigestState.UNDECIDABLE ? rowCanonical : null;
		}
	}

	/** What a committed move wrote; the requests and the fan-out requeue follow its commit. */
	public record MoveResult(CanonicalOutcome outcome, UUID target, List<UUID> releasesToRequest,
			boolean componentsWritten) {}

	private record FetchResult(ContentFetch fetch, ResolutionSkip skip) {}

	/** Attempts per artifact per call before {@code RETRIES_EXHAUSTED} (REQ-1202). */
	private static final int MOVE_ATTEMPTS = 3;

	/** Page size of REQ-1206's read of the releases indexed on the old canonical. */
	private static final int MOVE_REQUEST_PAGE = 500;

	/** Page size of REQ-1215's walk over a canonical's map rows. */
	private static final int ENRICHMENT_MEMBER_PAGE = 50;

	private static final UUID ZERO_UUID = new UUID(0L, 0L);

	private static final ZonedDateTime BEFORE_ANY_ROW = ZonedDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

	/**
	 * Resolve the artifact's current content to its canonical (REQ-1202 to REQ-1209, REQ-1212,
	 * REQ-1222; protocol of architecture 3.6). Not transactional: every rebom call runs with no
	 * transaction and no lock, and the one write is the move transaction
	 * {@link #applyCanonicalMove}, reached through {@code self}. A record with no REARM digest keeps
	 * today's behavior (O1, O2), and its parse stays with the caller.
	 *
	 * @param requestingRelease the release whose pass called, excluded from the move's requests;
	 *        null from the sweeps
	 *
	 * <p>{@link #indexCurrent} mirrors this; change both (FDAW-448).
	 */
	public CanonicalResolution resolveCanonicalForContent(ArtifactData ad, UUID org, UUID requestingRelease) {
		ArtifactData current = ad;
		MoveRetryReason lastReason = null;
		for (int attempt = 1; attempt <= MOVE_ATTEMPTS; attempt++) {
			if (attempt > 1) {
				Optional<ArtifactData> reread = artifactService.getArtifactData(ad.getUuid());
				if (reread.isPresent()) current = reread.get();
			}
			RearmDigest loaded = CanonicalContentPolicy.rearmDigest(current.getDigestRecords());
			if (loaded.state() == RearmDigestState.NONE) return resolveWithoutDigest(current, org, loaded);

			// (1a) an AMBIGUOUS record's own values are never used: d is rebom's attested value
			String d;
			List<RebomService.BomMeta> attested = null;
			if (loaded.state() == RearmDigestState.AMBIGUOUS) {
				UUID serial = current.getInternalBom() != null ? current.getInternalBom().id() : null;
				List<RebomService.BomMeta> p0 = null;
				if (serial != null) {
					try {
						p0 = rebomService.resolveBomMetas(serial, org);
					} catch (Exception e) {
						log.error("[SBOM-CONTENT-NOT-PROVEN] attestation probe of artifact {} (serial {}) failed",
								current.getUuid(), serial, e);
						return skippedWithRow(current, org, loaded, ResolutionSkip.FETCH_FAILED);
					}
				}
				String single = singleDigest(p0);
				if (single == null || !loaded.values().contains(single)) {
					log.warn("[SBOM-CONTENT-NOT-PROVEN] artifact {} (serial {}) carries REARM values {} and rebom attests {}: not resolved this pass",
							current.getUuid(), serial, loaded.values(), describeMetas(p0));
					return skippedWithRow(current, org, loaded, ResolutionSkip.CONTENT_NOT_PROVEN);
				}
				d = single;
				attested = p0;
			} else {
				d = loaded.digest();
			}

			// (1) unlocked read of the row; (2) identical content: nothing to do
			Optional<ArtifactCanonicalMapRepository.CanonicalRow> row =
					artifactCanonicalMapRepository.findRowByArtifact(org, current.getUuid());
			if (row.isPresent() && d.equals(row.get().getContentDigest())) {
				return new CanonicalResolution(row.get().getCanonicalArtifactUuid(), d, CanonicalOutcome.O5,
						ResolutionSkip.NONE, CanonicalContentLocks.digestKey(org, d), loaded);
			}
			LegacyDigest legacy = LegacyDigest.NOT_LEGACY;
			if (row.isPresent() && row.get().getContentDigest() == null) {
				legacy = deriveLegacyDigest(org, row.get().getCanonicalArtifactUuid());
			}
			MovePlan plan = new MovePlan(org, current.getUuid(), d, loaded, row.isPresent(),
					row.map(ArtifactCanonicalMapRepository.CanonicalRow::getCanonicalArtifactUuid).orElse(null),
					row.map(ArtifactCanonicalMapRepository.CanonicalRow::getContentDigest).orElse(null), legacy);

			// (4) read-only plan of the target, (5) the fetch when it has no component rows
			CanonicalDecision planned = CanonicalContentPolicy.decide(readFacts(plan));
			ContentFetch fetched = null;
			if (planned.outcome() != CanonicalOutcome.O6
					&& !artifactSbomComponentRepository.existsByCanonicalArtifactUuid(planned.target())) {
				FetchResult fr = fetchContent(current, org, d, attested);
				if (fr.fetch() == null) return skippedWithRow(current, org, loaded, fr.skip());
				fetched = fr.fetch();
			}

			// (6) the move transaction
			MoveResult result;
			try {
				result = self.applyCanonicalMove(plan, fetched);
			} catch (CanonicalMoveRetry retry) {
				lastReason = retry.reason();
				noteMoveRetry(current.getUuid(), retry.reason(), attempt);
				continue;
			} catch (RuntimeException e) {
				String state = sqlState(e);
				if (state == null || !RETRYABLE_SQL_STATES.contains(state)) throw e;
				lastReason = MoveRetryReason.SQL_STATE;
				log.warn("Canonical move of artifact {} rolled back with SQLState {} (attempt {}); retrying",
						current.getUuid(), state, attempt);
				noteMoveRetry(current.getUuid(), MoveRetryReason.SQL_STATE, attempt);
				continue;
			}

			// (7) after the commit: the requests, then the fan-out requeue of freshly parsed rows
			sendMoveRequests(result.releasesToRequest(), requestingRelease);
			if (result.componentsWritten()) requeueFanOutForParsedCanonical(org, result.target());
			return new CanonicalResolution(result.target(), d, result.outcome(), ResolutionSkip.NONE,
					CanonicalContentLocks.digestKey(org, d), loaded);
		}
		log.warn("Canonical resolution of artifact {} gave up after {} attempts (last reason {}); the pass is retried",
				ad.getUuid(), MOVE_ATTEMPTS, lastReason);
		return skippedWithRow(current, org, CanonicalContentPolicy.rearmDigest(current.getDigestRecords()),
				ResolutionSkip.RETRIES_EXHAUSTED);
	}

	private static final Set<String> RETRYABLE_SQL_STATES = Set.of("40P01", "40001", "23505");

	/**
	 * Hook called once per rolled-back move attempt (P6), before the restart. Logs at WARN; public
	 * so a test spy can count the retries and their reasons.
	 */
	public void noteMoveRetry(UUID artifact, MoveRetryReason reason, int attempt) {
		log.warn("Canonical move of artifact {} restarts after attempt {}: {}", artifact, attempt, reason);
	}

	/** The SQLState in an exception's cause chain, null when there is none. */
	static String sqlState(Throwable t) {
		Set<Throwable> seen = new HashSet<>();
		for (Throwable c = t; c != null && seen.add(c); c = c.getCause()) {
			if (c instanceof SQLException se && se.getSQLState() != null) return se.getSQLState();
			if (c instanceof JDBCException je && je.getSQLState() != null) return je.getSQLState();
		}
		return null;
	}

	/** O1 and O2: today's behavior for an artifact without a REARM digest (REQ-1201). */
	private CanonicalResolution resolveWithoutDigest(ArtifactData ad, UUID org, RearmDigest loaded) {
		UUID artifactUuid = ad.getUuid();
		Optional<ArtifactCanonicalMap> existing = artifactCanonicalMapRepository.findByArtifactUuid(artifactUuid);
		if (existing.isPresent()) {
			return new CanonicalResolution(existing.get().getCanonicalArtifactUuid(), null, CanonicalOutcome.O1,
					ResolutionSkip.NONE, null, loaded);
		}
		UUID canonical = computeCanonicalArtifact(ad, org);
		ArtifactCanonicalMap row = new ArtifactCanonicalMap();
		row.setOrg(org);
		row.setArtifactUuid(artifactUuid);
		row.setCanonicalArtifactUuid(canonical);
		try {
			artifactCanonicalMapRepository.save(row);
		} catch (DataIntegrityViolationException dive) {
			canonical = artifactCanonicalMapRepository.findByArtifactUuid(artifactUuid)
					.map(ArtifactCanonicalMap::getCanonicalArtifactUuid)
					.orElse(artifactUuid);
		}
		return new CanonicalResolution(canonical, null, CanonicalOutcome.O2, ResolutionSkip.NONE, null, loaded);
	}

	/**
	 * A skipped resolution: an artifact that has a row keeps naming the row's canonical with the
	 * old content's key (REQ-1210), so the index keeps the complete old set; a first sight has none.
	 */
	private CanonicalResolution skippedWithRow(ArtifactData ad, UUID org, RearmDigest loaded, ResolutionSkip skip) {
		Optional<ArtifactCanonicalMapRepository.CanonicalRow> row =
				artifactCanonicalMapRepository.findRowByArtifact(org, ad.getUuid());
		if (row.isEmpty()) return new CanonicalResolution(null, null, CanonicalOutcome.SKIPPED, skip, null, loaded);
		UUID c = row.get().getCanonicalArtifactUuid();
		String key;
		if (row.get().getContentDigest() != null) {
			key = CanonicalContentLocks.digestKey(org, row.get().getContentDigest());
		} else {
			LegacyDigest legacy = deriveLegacyDigest(org, c);
			key = legacy.state() == LegacyDigestState.DERIVED
					? CanonicalContentLocks.digestKey(org, legacy.digest()) : CanonicalContentLocks.canonicalKey(org, c);
		}
		return new CanonicalResolution(c, null, CanonicalOutcome.SKIPPED, skip, key, loaded);
	}

	/** REQ-1211's derivation for a legacy canonical, from its first parse time and its own artifact. */
	private LegacyDigest deriveLegacyDigest(UUID org, UUID canonical) {
		Instant parsedAt = artifactSbomComponentRepository.findFirstParsedAt(org, canonical);
		ArtifactData canonicalArtifact = parsedAt == null ? null
				: artifactService.getArtifactData(canonical).orElse(null);
		return CanonicalContentPolicy.legacyContentDigest(canonical, parsedAt, canonicalArtifact);
	}

	/** The facts of a plan (or of the re-read under the locks): the target lookups are org-bound. */
	private ResolutionFacts readFacts(MovePlan plan) {
		UUID existing = artifactCanonicalMapRepository
				.findCanonicalByContentDigest(plan.org(), plan.digest(), plan.artifact()).orElse(null);
		boolean ownUuidFree = !plan.rowPresent()
				&& !artifactCanonicalMapRepository.existsByOrgAndCanonicalArtifactUuid(plan.org(), plan.artifact())
				&& !artifactSbomComponentRepository.existsByCanonicalArtifactUuid(plan.artifact());
		return new ResolutionFacts(plan.artifact(), plan.org(), plan.digest(), plan.rowCanonical(), plan.rowPresent(),
				plan.rowDigest(), plan.legacy(), existing, ownUuidFree);
	}

	/**
	 * The proven fetch (REQ-1209, d12), with no transaction and no lock: rebom's newest version under
	 * the serial is read before (P0) and after (P1) {@code parseBom}; both must be the same single
	 * row with {@code bomDigest} equal to {@code d}. A P0 that is not {@code d} stops before the
	 * parse. {@code attestedP0}, when given, is the attestation probe's answer of this attempt.
	 */
	private FetchResult fetchContent(ArtifactData ad, UUID org, String d, List<RebomService.BomMeta> attestedP0) {
		UUID serial = ad.getInternalBom() != null ? ad.getInternalBom().id() : null;
		if (serial == null) {
			log.warn("[SBOM-CONTENT-NOT-PROVEN] artifact {} has REARM digest {} but no internal BOM: not resolved this pass",
					ad.getUuid(), d);
			return new FetchResult(null, ResolutionSkip.CONTENT_NOT_PROVEN);
		}
		List<RebomService.BomMeta> p0;
		List<RebomService.BomMeta> p1 = null;
		ParsedBom parsed;
		try {
			p0 = attestedP0 != null ? attestedP0 : rebomService.resolveBomMetas(serial, org);
			if (p0 == null) {
				log.warn("Unable to probe rebom for artifact {} (bom {}): no answer", ad.getUuid(), serial);
				return new FetchResult(null, ResolutionSkip.FETCH_FAILED);
			}
			if (!d.equals(singleDigest(p0))) {
				log.warn("[SBOM-CONTENT-NOT-PROVEN] artifact {} (serial {}) has REARM digest {}; rebom's newest version is {}: not parsed this pass",
						ad.getUuid(), serial, d, describeMetas(p0));
				return new FetchResult(null, ResolutionSkip.CONTENT_NOT_PROVEN);
			}
			parsed = rebomService.parseBom(serial, org);
			if (parsed == null) {
				log.warn("Unable to fetch parsed BOM for artifact {} (bom {}): no answer", ad.getUuid(), serial);
				return new FetchResult(null, ResolutionSkip.FETCH_FAILED);
			}
			p1 = rebomService.resolveBomMetas(serial, org);
		} catch (Exception e) {
			log.error("Unable to fetch parsed BOM for artifact {} (bom {})", ad.getUuid(), serial, e);
			return new FetchResult(null, ResolutionSkip.FETCH_FAILED);
		}
		if (!d.equals(singleDigest(p1)) || !Objects.equals(p0.get(0).bomVersion(), p1.get(0).bomVersion())) {
			log.warn("[SBOM-CONTENT-NOT-PROVEN] artifact {} (serial {}) has REARM digest {}; rebom's newest version is {} before the parse, {} after: not parsed this pass",
					ad.getUuid(), serial, d, describeMetas(p0), describeMetas(p1));
			return new FetchResult(null, ResolutionSkip.CONTENT_NOT_PROVEN);
		}
		return new FetchResult(new ContentFetch(d, aggregateParsedBom(parsed)), ResolutionSkip.NONE);
	}

	/** The {@code bomDigest} of a probe answer when it is exactly one row, else null. */
	private static String singleDigest(List<RebomService.BomMeta> metas) {
		if (metas == null || metas.size() != 1 || metas.get(0) == null) return null;
		return metas.get(0).bomDigest();
	}

	private static String describeMetas(List<RebomService.BomMeta> metas) {
		if (metas == null) return "no answer";
		return metas.stream().map(m -> m == null ? "null" : "(" + m.bomVersion() + ", " + m.bomDigest() + ")")
				.collect(Collectors.joining(", ", "[", "]"));
	}

	/**
	 * The move transaction (REQ-1202 step 6; architecture 3.6): the content keys first, then the
	 * artifact's one map row FOR UPDATE, re-validation of the row and of the committed record
	 * against the plan, the decision on the re-read facts, the target's component rows when it has
	 * none, the row write, and on a last departure the re-key and delete of the old canonical. A
	 * miss throws {@link CanonicalMoveRetry} and rolls everything back. Called through {@code self}.
	 */
	@Transactional
	public MoveResult applyCanonicalMove(MovePlan plan, ContentFetch fetched) {
		UUID org = plan.org();
		UUID artifact = plan.artifact();
		List<String> digests = new ArrayList<>(2);
		digests.add(plan.digest());
		if (plan.oldDigest() != null) digests.add(plan.oldDigest());
		UUID undecidable = plan.undecidableCanonical();
		canonicalContentLocks.lockAll(org, digests, undecidable == null ? List.of() : List.of(undecidable));

		Optional<ArtifactCanonicalMapRepository.CanonicalRow> locked =
				artifactCanonicalMapRepository.findRowByArtifactForUpdate(org, artifact);
		boolean rowPresent = locked.isPresent();
		if (rowPresent != plan.rowPresent()
				|| (rowPresent && (!Objects.equals(locked.get().getCanonicalArtifactUuid(), plan.rowCanonical())
						|| !Objects.equals(locked.get().getContentDigest(), plan.rowDigest())))) {
			throw new CanonicalMoveRetry(MoveRetryReason.ROW_MOVED);
		}
		RearmDigest committed = CanonicalContentPolicy.rearmDigestOfValues(artifactRepository.findRearmDigest(artifact));
		if (!CanonicalContentPolicy.sameRecord(plan.loaded(), committed)) {
			throw new CanonicalMoveRetry(MoveRetryReason.RECORD_CHANGED);
		}

		CanonicalDecision decision = CanonicalContentPolicy.decide(readFacts(plan));
		CanonicalOutcome outcome = decision.outcome();
		UUID target = decision.target();
		if (outcome == CanonicalOutcome.O6) {
			artifactCanonicalMapRepository.stampOwnLegacyDigest(org, artifact, plan.rowCanonical(), plan.digest());
			return new MoveResult(outcome, target, List.of(), false);
		}
		boolean componentsWritten = false;
		if (!artifactSbomComponentRepository.existsByCanonicalArtifactUuid(target)) {
			if (fetched == null || !plan.digest().equals(fetched.digest())) {
				throw new CanonicalMoveRetry(MoveRetryReason.TARGET_WITHOUT_ROWS);
			}
			writeCanonicalComponents(fetched.content(), target, org);
			componentsWritten = true;
		}
		if (!rowPresent) {
			artifactCanonicalMapRepository.insertRow(UUID.randomUUID(), org, artifact, target, plan.digest());
			return new MoveResult(outcome, target, List.of(), componentsWritten);
		}

		UUID old = plan.rowCanonical();
		List<UUID> releases = new ArrayList<>();
		UUID after = ZERO_UUID;
		while (true) {
			List<UUID> page = releaseArtifactIndexRepository.findReleaseUuidsByCanonical(org, old, after,
					MOVE_REQUEST_PAGE);
			releases.addAll(page);
			if (page.size() < MOVE_REQUEST_PAGE) break;
			after = page.get(page.size() - 1);
		}
		artifactCanonicalMapRepository.moveToCanonical(org, artifact, target, plan.digest());
		if (!artifactCanonicalMapRepository.existsByOrgAndCanonicalArtifactUuid(org, old)) {
			releaseArtifactIndexRepository.rekeyCanonical(org, old, target);
			artifactSbomComponentRepository.deleteByOrgAndCanonicalArtifactUuid(org, old);
			if (outcome == CanonicalOutcome.O9) outcome = CanonicalOutcome.O11;
			else if (outcome == CanonicalOutcome.O10) outcome = CanonicalOutcome.O12;
		}
		return new MoveResult(outcome, target, releases, componentsWritten);
	}

	/**
	 * REQ-1206 after the move's commit: each release indexed on the old canonical, ascending, each in
	 * its own statement, except the release whose pass made the move. A failed request is logged and
	 * the next one is sent.
	 */
	private void sendMoveRequests(List<UUID> releases, UUID requestingRelease) {
		if (releases == null || releases.isEmpty()) return;
		for (UUID r : new TreeSet<>(releases)) {
			if (r.equals(requestingRelease)) continue;
			try {
				requestReconcile(r);
			} catch (Exception e) {
				log.error("Reconcile request for release {} after a canonical move failed", r, e);
			}
		}
	}

	// ===================================================================
	// Repair job for map rows written before V109 (REQ-1213)
	// ===================================================================

	/** Keyset cursor of the repair job over the null rows; in memory, the drain's thread only. */
	private UUID legacyCursorCanonical = ZERO_UUID;
	private UUID legacyCursorArtifact = ZERO_UUID;

	/**
	 * Resolve up to {@code batchLimit} map rows that carry no content digest, after an in-memory
	 * cursor that wraps to the start after a short page. Each row goes through
	 * {@link #resolveCanonicalForContent}: a fresh row is stamped (O6, that row only), a stale one
	 * moves (O7) to the canonical of its current content, an undecidable canonical's rows each move
	 * to their own content (O8) and the canonical is never stamped. Rows of artifacts without a REARM
	 * digest (or gone) are passed over with no write. Idempotent; one try/catch per row.
	 */
	public LegacyDigestSweep sweepLegacyCanonicalDigests(int batchLimit) {
		List<ArtifactCanonicalMapRepository.LegacyRow> rows = artifactCanonicalMapRepository
				.findLegacyRowsAfter(legacyCursorCanonical, legacyCursorArtifact, batchLimit);
		int stamped = 0;
		int moved = 0;
		int skipped = 0;
		for (ArtifactCanonicalMapRepository.LegacyRow row : rows) {
			legacyCursorCanonical = row.getCanonicalArtifactUuid();
			legacyCursorArtifact = row.getArtifactUuid();
			try {
				Optional<ArtifactData> oad = artifactService.getArtifactData(row.getArtifactUuid());
				if (oad.isEmpty()) continue;
				if (CanonicalContentPolicy.rearmDigest(oad.get().getDigestRecords()).state() == RearmDigestState.NONE) {
					continue;
				}
				CanonicalResolution r = resolveCanonicalForContent(oad.get(), row.getOrg(), null);
				if (r.outcome() == CanonicalOutcome.O6) stamped++;
				else if (r.skipped()) skipped++;
				else if (CanonicalContentPolicy.isMove(r.outcome())) moved++;
			} catch (Exception e) {
				log.error("[CANONICAL-CONTENT-REPAIR] resolution of map row of artifact {} (canonical {}, org {}) failed",
						row.getArtifactUuid(), row.getCanonicalArtifactUuid(), row.getOrg(), e);
			}
		}
		if (rows.size() < batchLimit) {
			legacyCursorCanonical = ZERO_UUID;
			legacyCursorArtifact = ZERO_UUID;
		}
		if (stamped + moved + skipped > 0) {
			log.info("[CANONICAL-CONTENT-REPAIR] read {} legacy map row(s): stamped {}, moved {}, skipped {}",
					rows.size(), stamped, moved, skipped);
		}
		return new LegacyDigestSweep(rows.size(), stamped, moved, skipped);
	}

	// ===================================================================
	// Unmapped-BOM sweep — safety net for artifacts no reconcile covered
	// ===================================================================

	/** Age before an unmapped BOM artifact is considered orphaned, not in-flight. */
	private static final int SWEEP_MIN_AGE_MINUTES = 90;

	/** Watermark scan window; bounds the rows one sweep query can touch. */
	private static final int SWEEP_WINDOW_DAYS = 30;

	/** Max empty windows advanced per tick — paces the historical catch-up. */
	private static final int SWEEP_MAX_WINDOWS_PER_TICK = 12;

	/**
	 * Heal BOM artifacts that slipped through reconcile entirely: BOM-typed,
	 * internalBom present, older than {@link #SWEEP_MIN_AGE_MINUTES}, but no
	 * {@code artifact_canonical_map} row. Fan-out and synthetic bucketing are
	 * map-driven (not release-driven), so mapping + parsing the artifact here
	 * is sufficient for it to reach DTrack scanning and receive metrics; the
	 * owning release's {@code release_artifact_index} converges on its next
	 * natural reconcile. Safety net for the 2026-07-12 prod incident class,
	 * where one SCE BOM missed every reconcile pass and sat unscanned for 11
	 * days with no signal anywhere.
	 *
	 * <p>Order matters: parse FIRST, persist the map only on parse success —
	 * a map row without component rows would stop the sweep from ever
	 * retrying the artifact while leaving it unscannable.
	 */
	/** @return number of orphan heal attempts this tick (observability + tests). */
	public int sweepUnmappedBomArtifacts(int batchLimit) {
		// Watermark-windowed scan. The old single query walked the WHOLE BOM
		// history every tick: in steady state nothing is unmapped, so the
		// LIMIT never filled and every BOM artifact ever created was
		// heap-fetched, jsonb-detoasted and anti-join-probed each minute —
		// which outgrew the 120s query timeout in production. The persisted
		// watermark (advisory-locked tick, so single-writer) records how far
		// history has been verified; each tick advances it over empty
		// windows and stops at the first window holding orphans.
		//
		// Advance rules keep it safe: an empty window advances the watermark
		// to the window end; a non-empty window does NOT advance it, so a
		// row the heal path leaves unmapped (rebom down, heap guard) is
		// rescanned next tick. Healed rows make the window empty and the
		// watermark moves past them one tick later.
		ZonedDateTime cutoff = ZonedDateTime.now().minusMinutes(SWEEP_MIN_AGE_MINUTES);
		ZonedDateTime watermark = systemInfoService.getUnmappedBomSweepWatermark();
		if (watermark == null) {
			watermark = artifactService.getOldestBomArtifactCreatedDate();
			if (watermark == null) return 0; // no BOM artifacts at all
		}
		List<UUID> orphans = List.of();
		ZonedDateTime scannedUpTo = watermark;
		int windows = 0;
		while (watermark.isBefore(cutoff) && windows++ < SWEEP_MAX_WINDOWS_PER_TICK) {
			ZonedDateTime windowEnd = watermark.plusDays(SWEEP_WINDOW_DAYS);
			if (windowEnd.isAfter(cutoff)) windowEnd = cutoff;
			orphans = artifactService.listUnmappedBomArtifactUuidsInWindow(watermark, windowEnd, batchLimit);
			scannedUpTo = windowEnd;
			if (!orphans.isEmpty()) break;
			watermark = windowEnd;
			systemInfoService.setUnmappedBomSweepWatermark(watermark);
		}
		// Tail guarantee: a window the heal path cannot empty (a BOM rebom
		// permanently fails to parse) pins the watermark, and NEW orphans —
		// this sweep's primary quarry — would otherwise wait behind it
		// indefinitely. Whenever the loop did not reach the cutoff (pinned,
		// or catch-up budget exhausted), additionally probe up to the newest
		// window, from max(scannedUpTo, cutoff - window) so the ranges stay
		// disjoint from the pinned window. The lower bound matters: an
		// earlier scannedUpTo < cutoff-window guard left a dead band at pin
		// age ~30-60d where fresh orphans were beyond the pinned window yet
		// the tail probe was suppressed. Steady state (scannedUpTo == cutoff)
		// costs zero extra queries. Accepted residual: orphans BETWEEN the
		// pinned window and this tail range wait until the poison is
		// resolved (it warn-logs every tick, so it is visible).
		ZonedDateTime tailFrom = cutoff.minusDays(SWEEP_WINDOW_DAYS);
		if (scannedUpTo.isAfter(tailFrom)) tailFrom = scannedUpTo;
		if (tailFrom.isBefore(cutoff)) {
			List<UUID> tailOrphans = artifactService.listUnmappedBomArtifactUuidsInWindow(tailFrom, cutoff, batchLimit);
			if (!tailOrphans.isEmpty()) {
				List<UUID> combined = new ArrayList<>(orphans);
				combined.addAll(tailOrphans);
				orphans = combined;
			}
		}
		for (UUID artifactUuid : orphans) {
			if (HeapPressureGuard.checkAndMaybeGc(log, "unmapped-BOM sweep",
					String.format("before artifact %s; remaining retried next tick.", artifactUuid))) {
				return orphans.size();
			}
			Optional<ArtifactData> oad = artifactService.getArtifactData(artifactUuid);
			if (oad.isEmpty()) continue;
			ArtifactData ad = oad.get();
			if (ad.getOrg() == null || ad.getInternalBom() == null || ad.getInternalBom().id() == null) continue;
			if (CanonicalContentPolicy.rearmDigest(ad.getDigestRecords()).state() != RearmDigestState.NONE) {
				// REQ-1214: the resolution parses first and writes the row in the same commit, so a
				// failed or unproven fetch leaves the artifact unmapped for the next tick.
				CanonicalResolution r = resolveCanonicalForContent(ad, ad.getOrg(), null);
				if (r.skipped()) continue;
				log.warn("Unmapped-BOM sweep healed artifact {} (org {}, canonical {}) -- no release reconcile pass had covered it",
						artifactUuid, ad.getOrg(), r.canonical());
				continue;
			}
			UUID canonical = computeCanonicalArtifact(ad, ad.getOrg());
			if (!artifactSbomComponentRepository.existsByCanonicalArtifactUuid(canonical)
					&& !self.parseAndUpsertArtifactSbomComponents(ad, canonical, ad.getOrg())) {
				// rebom parse unavailable (warn-logged inside) — leave the
				// artifact unmapped so the next sweep tick retries it.
				continue;
			}
			resolveWithoutDigest(ad, ad.getOrg(), RearmDigest.NONE);
			log.warn("Unmapped-BOM sweep healed artifact {} (org {}, canonical {}) — no release reconcile pass had covered it",
					artifactUuid, ad.getOrg(), canonical);
		}
		return orphans.size();
	}

	// ===================================================================
	// Stale-canonical-qualifier sweep - repoint mappings onto qualifier-bearing canonicals
	// ===================================================================

	/**
	 * Canonical-purl form this build writes. Bump whenever
	 * {@code Utils.CANONICAL_PRESERVED_QUALIFIERS} (and rebom's mirrored
	 * {@code PRESERVED_QUALIFIERS}) gains a type or a qualifier: every
	 * {@code artifact_canonical_map} row then falls below the current version and
	 * is re-verified lazily, without a migration.
	 */
	// v1 (never shipped to main): derived the target via Utils.canonicalizePurl,
	// whose Java PackageURL round-trip is not byte-identical to rebom's
	// packageurl-js form; on the live validation run it minted encoding-variant
	// duplicates. v2 derives byte-preserving and compares semantically, and
	// re-verifying the v1-stamped estate is precisely what heals the rows v1
	// mis-repaired.
	public static final int CANONICAL_FORM_VERSION = 2;

	/**
	 * Repoint {@code artifact_sbom_components} rows written under the old
	 * qualifier-stripping canonicalization onto the correct qualifier-bearing
	 * {@code sbom_components} row.
	 *
	 * <p>A stripped canonical merges distinct identities - {@code ...?distro=alpine-3.18}
	 * and {@code ...?distro=alpine-3.19} collapsed into one row - so Dependency-Track
	 * sees a single component and applies advisories fixed in another distro branch to
	 * both (the OSV {@code fixed:0} false-positive class).
	 *
	 * <p>The corrected canonical is derived locally by {@link Utils#canonicalizePurl}
	 * from {@code exact_purl}, which every row preserves, so this needs no rebom
	 * round-trip and no re-parse. Stripped rows left behind unreferenced are
	 * deliberately NOT deleted: {@code sbom_components} is derived data, and once no
	 * mapping points at one its findings attribute to no artifact. That is what lets
	 * this run incrementally where V66's DELETE plus org-wide release re-enqueue
	 * timed out on large instances.
	 *
	 * <p>Bounded and self-clearing: each canonical is stamped with
	 * {@link #CANONICAL_FORM_VERSION} once verified and never revisited, so the pass
	 * converges and then costs one empty index range scan per tick.
	 */
	public void sweepStaleCanonicalQualifiers(int batchLimit) {
		verifyCanonicalForms(artifactCanonicalMapRepository
				.findPendingCanonicalForm(CANONICAL_FORM_VERSION, batchLimit));
	}

	/**
	 * The body of {@link #sweepStaleCanonicalQualifiers}: repair and stamp each given
	 * canonical. Separate from the pickup so a caller can verify a chosen set -- the
	 * pickup query is database-wide and unordered, which is right for the tick and
	 * useless for asserting on one canonical.
	 */
	public void verifyCanonicalForms(List<PendingCanonicalForm> pending) {
		Set<UUID> repointedOrgs = new LinkedHashSet<>();
		try {
			verifyCanonicalForms(pending, repointedOrgs);
		} finally {
			// FDAW-266 3.1 item 5: the detector runs after a tick that repointed at least one mapping.
			if (null != canonicalRelinkService) {
				for (UUID org : repointedOrgs) canonicalRelinkService.reportStrandedFacts(org);
			}
		}
	}

	private void verifyCanonicalForms(List<PendingCanonicalForm> pending, Set<UUID> repointedOrgs) {
		for (PendingCanonicalForm p : pending) {
			if (HeapPressureGuard.checkAndMaybeGc(log, "stale-canonical-qualifier sweep",
					String.format("before canonical %s; remaining retried next tick.",
							p.getCanonicalArtifactUuid()))) {
				return;
			}
			try {
				int repaired = self.repointCanonicalArtifactQualifiers(
						p.getOrg(), p.getCanonicalArtifactUuid());
				// TPF-114 W3: a repoint moves mappings onto other components (other
				// buckets' findings, maybe another gate) without moving a bucket date,
				// so the canonical is requeued for fan-out after the repoint committed.
				if (repaired > 0) {
					repointedOrgs.add(p.getOrg());
					artifactCanonicalMapRepository.requeueFanOutForCanonical(
							p.getOrg(), p.getCanonicalArtifactUuid());
				}
				// Stamped only after a clean pass - on failure the marker stays below
				// the current version so a later tick retries this canonical.
				artifactCanonicalMapRepository.markCanonicalFormVerified(
						p.getCanonicalArtifactUuid(), CANONICAL_FORM_VERSION);
				if (repaired > 0) {
					log.warn("Stale-canonical sweep repointed {} mapping(s) of canonical artifact {} (org {}) onto qualifier-bearing canonicals",
							repaired, p.getCanonicalArtifactUuid(), p.getOrg());
				}
			} catch (Exception e) {
				log.error("Stale-canonical sweep failed for canonical artifact {} (org {}): {}",
						p.getCanonicalArtifactUuid(), p.getOrg(), e.getMessage(), e);
				delayCanonicalFormRetry(p);
			}
		}
	}

	/** Space the retries of a canonical whose verification failed; called after its transaction rolled back. */
	private void delayCanonicalFormRetry(PendingCanonicalForm p) {
		try {
			int failures = artifactCanonicalMapRepository.findCanonicalFormFailureCount(
					p.getOrg(), p.getCanonicalArtifactUuid()) + 1;
			artifactCanonicalMapRepository.recordCanonicalFormFailure(p.getOrg(), p.getCanonicalArtifactUuid(),
					BackoffPolicy.canonicalFormSkipSeconds(failures));
		} catch (Exception e) {
			log.error("Could not record the failed sweep of canonical artifact {} (org {}): {}",
					p.getCanonicalArtifactUuid(), p.getOrg(), e.getMessage(), e);
		}
	}

	/**
	 * Verify and repair one canonical artifact's component mappings.
	 *
	 * @return how many rows were repointed (0 when the canonical was already
	 *   correct, which is the steady-state outcome).
	 */
	@Transactional
	public int repointCanonicalArtifactQualifiers(UUID orgUuid, UUID canonicalArtifactUuid) {
		List<ArtifactSbomComponent> rows = artifactSbomComponentRepository
				.findByOrgAndCanonicalArtifactUuid(orgUuid, canonicalArtifactUuid);
		if (rows.isEmpty()) return 0;

		Set<UUID> componentUuids = new HashSet<>();
		for (ArtifactSbomComponent r : rows) componentUuids.add(r.getSbomComponentUuid());
		Map<UUID, SbomComponent> byUuid = new HashMap<>();
		for (SbomComponent sc : sbomComponentRepository.findAllById(componentUuids)) {
			byUuid.put(sc.getUuid(), sc);
		}

		Map<String, UUID> resolved = new HashMap<>();
		List<ArtifactSbomComponent> dirty = new ArrayList<>();
		// FDAW-275: the (old row, new row) pairs this repoint met, for the re-link below.
		Map<List<UUID>, CanonicalRelinkService.RepointPair> pairs = new LinkedHashMap<>();
		int repaired = 0;
		for (ArtifactSbomComponent r : rows) {
			boolean changed = false;
			SbomComponent current = byUuid.get(r.getSbomComponentUuid());
			// Encoding-preserving derivation + semantic trigger, both load-bearing:
			// Utils.canonicalizePurl round-trips through Java PackageURL, whose
			// toString() is not byte-identical to the packageurl-js form rebom
			// persists (epoch colons come back %3A). String-comparing that form
			// declared correct rows stale and minted encoding-variant duplicates
			// when this first ran live. The semantic guard makes encoding-variant
			// pairs compare EQUAL so only a real identity difference is repaired.
			String want = Utils.canonicalizePurlPreservingEncoding(r.getExactPurl());
			if (want != null && current != null
					&& !Utils.purlsSemanticallyEqual(want, current.getCanonicalPurl())) {
				UUID target = resolveCorrectedCanonical(orgUuid, want, current, resolved);
				// An SBOM maps a component once (artifact_sbom_components_unique). componentUuids holds the
				// components its rows have or are getting, so a row that would be a second one stays put.
				if (target != null && !target.equals(r.getSbomComponentUuid()) && componentUuids.add(target)) {
					pairs.putIfAbsent(List.of(current.getUuid(), target),
							new CanonicalRelinkService.RepointPair(current, target));
					r.setSbomComponentUuid(target);
					changed = true;
					repaired++;
				}
			}
			// Parent edges embed the parent's canonical uuid, so they go stale by the
			// same mechanism and are rewritten from their own sourceExactPurl.
			if (rewriteStaleParents(orgUuid, r, resolved)) changed = true;
			if (changed) dirty.add(r);
		}
		if (!dirty.isEmpty()) saveAllChunked(dirty, artifactSbomComponentRepository::saveAll);
		// FDAW-266 3.1 items 3 to 4a (FDAW-275): carry a person's support and the MANUAL overlay to the new rows in
		// this transaction, then give the new keys their RULE values once it commits. Null only in a rig that
		// builds this service by hand.
		if (!pairs.isEmpty() && null != canonicalRelinkService) {
			Set<String> newKeys = canonicalRelinkService.relinkRepointedPairs(orgUuid, pairs.values());
			applyOverlayRulesAfterCommit(orgUuid, newKeys);
		}
		return repaired;
	}

	/**
	 * Resolve the {@code sbom_components} row for a corrected canonical, creating it
	 * from {@code seed} (the stripped row the mapping currently points at) when it
	 * does not exist yet.
	 *
	 * <p>Licenses and {@code enriched_at} are carried across deliberately. The
	 * corrected canonical describes the same package - only the identity-bearing
	 * qualifier differs - and a cold row would be withheld by {@code submitOrg}'s
	 * enrichment gate until the puller happened to stamp it, opening a coverage gap
	 * and a burst of {@code [SYNTHETIC-STALL]} noise. This inherits the same
	 * fill-once approximation {@code stampEnrichedLicenses} already documents.
	 *
	 * <p>Not {@code enriched_at} when the new canonical differs from the seed's only in letter case or escapes
	 * ({@link #onlyCaseOrEscapesDiffer}): the puller may have stamped the seed from its BOM without licences, as a
	 * row that still waits for this move, and the new row then takes its licences on the next pull.
	 */
	private UUID resolveCorrectedCanonical(
			UUID orgUuid, String canonicalPurl, SbomComponent seed, Map<String, UUID> cache) {
		UUID cached = cache.get(canonicalPurl);
		if (cached != null) return cached;
		Optional<SbomComponent> existing =
				sbomComponentRepository.findByOrgAndCanonicalPurl(orgUuid, canonicalPurl);
		if (existing.isPresent()) {
			cache.put(canonicalPurl, existing.get().getUuid());
			return existing.get().getUuid();
		}
		// Byte-equality missed; before minting, look for an existing row whose
		// canonical is the SAME identity in a different percent-encoding era.
		// rebom's persisted canonicals are not byte-consistent (raw vs %2B '+',
		// %40 '@' namespaces), so minting on a byte miss would split the identity
		// between encoding variants -- the same duplicate class the encoding-drift
		// incident produced, just from mixed data instead of a Java round-trip.
		SbomComponent variant = findSemanticallyEqualCanonical(orgUuid, canonicalPurl);
		if (variant != null) {
			cache.put(canonicalPurl, variant.getUuid());
			return variant.getUuid();
		}
		if (seed == null) return null;
		SbomComponent created = new SbomComponent();
		created.setOrg(orgUuid);
		created.setCanonicalPurl(canonicalPurl);
		created.setRecordData(seed.getRecordData() != null
				? new HashMap<>(seed.getRecordData()) : null);
		created.setIdentities(retargetIdentities(
				seed.getIdentities(), seed.getCanonicalPurl(), canonicalPurl));
		created.setLicenses(seed.getLicenses());
		created.setEnrichedAt(onlyCaseOrEscapesDiffer(seed.getCanonicalPurl(), canonicalPurl)
				? null : seed.getEnrichedAt());
		stampTerminalIfUnmatchablePurlType(created);
		try {
			created = sbomComponentRepository.save(created);
		} catch (DataIntegrityViolationException dive) {
			// Lost the race with a concurrent reconcile or another sweep tick.
			Optional<SbomComponent> raced =
					sbomComponentRepository.findByOrgAndCanonicalPurl(orgUuid, canonicalPurl);
			if (raced.isEmpty()) return null;
			created = raced.get();
		}
		cache.put(canonicalPurl, created.getUuid());
		return created.getUuid();
	}

	/**
	 * Whether two purls are other coordinates that differ only in letter case or escapes; qualifiers do not count.
	 */
	static boolean onlyCaseOrEscapesDiffer(String a, String b) {
		String folded = Utils.purlFoldedCoordinates(a);
		if (folded == null || !folded.equals(Utils.purlFoldedCoordinates(b))) return false;
		return !Objects.equals(Utils.purlSemanticKey(Utils.withoutQualifiers(a)),
				Utils.purlSemanticKey(Utils.withoutQualifiers(b)));
	}

	/**
	 * Existing {@code sbom_components} row denoting the same identity as
	 * {@code canonicalPurl} in any percent-encoding, or null. Candidates come from
	 * the decoded name/version in record_data (encoding-independent), then each is
	 * compared semantically.
	 */
	private SbomComponent findSemanticallyEqualCanonical(UUID orgUuid, String canonicalPurl) {
		String name = null;
		String version = null;
		try {
			com.github.packageurl.PackageURL parsed =
					new com.github.packageurl.PackageURL(canonicalPurl.replace("+", "%2B"));
			name = parsed.getName();
			version = parsed.getVersion();
		} catch (com.github.packageurl.MalformedPackageURLException e) {
			return null;
		}
		if (name == null) return null;
		for (SbomComponent candidate :
				sbomComponentRepository.findCandidatesByOrgNameVersion(orgUuid, name, version)) {
			if (Utils.purlsSemanticallyEqual(canonicalPurl, candidate.getCanonicalPurl())) {
				return candidate;
			}
		}
		return null;
	}

	/** Point the canonical primary identity at the corrected purl, leaving CPEs untouched. */
	private List<ComponentIdentity> retargetIdentities(
			List<ComponentIdentity> identities, String oldCanonical, String newCanonical) {
		if (identities == null || identities.isEmpty()) return identities;
		List<ComponentIdentity> out = new ArrayList<>(identities.size());
		for (ComponentIdentity ci : identities) {
			out.add(ci != null && oldCanonical != null && oldCanonical.equals(ci.value())
					? new ComponentIdentity(ci.scheme(), newCanonical)
					: ci);
		}
		return out;
	}

	/** @return true when any parent edge was repointed. */
	private boolean rewriteStaleParents(
			UUID orgUuid, ArtifactSbomComponent row, Map<String, UUID> cache) {
		List<Map<String, Object>> parents = row.getParents();
		if (parents == null || parents.isEmpty()) return false;
		boolean changed = false;
		List<Map<String, Object>> out = new ArrayList<>(parents.size());
		for (Map<String, Object> parent : parents) {
			Map<String, Object> entry = new LinkedHashMap<>(parent);
			String declared = asNonBlankString(entry.get("sourceCanonicalPurl"));
			String want = Utils.canonicalizePurlPreservingEncoding(
					asNonBlankString(entry.get("sourceExactPurl")));
			if (want != null && declared != null && !Utils.purlsSemanticallyEqual(want, declared)) {
				SbomComponent seed = null;
				String rawUuid = asNonBlankString(entry.get("sourceSbomComponentUuid"));
				if (rawUuid != null) {
					try {
						seed = sbomComponentRepository.findById(UUID.fromString(rawUuid)).orElse(null);
					} catch (IllegalArgumentException ignored) {
						// Malformed uuid in legacy jsonb - leave the edge alone.
					}
				}
				UUID target = resolveCorrectedCanonical(orgUuid, want, seed, cache);
				if (target != null) {
					entry.put("sourceCanonicalPurl", want);
					entry.put("sourceSbomComponentUuid", target.toString());
					changed = true;
				}
			}
			out.add(entry);
		}
		if (changed) row.setParents(out);
		return changed;
	}

	private static String asNonBlankString(Object o) {
		return o instanceof String s && !s.isBlank() ? s : null;
	}

	// ===================================================================
	// Force-reconcile (operator GraphQL mutation)
	// ===================================================================

	public void forceReconcileWithDeps(UUID releaseUuid) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) {
			log.warn("forceReconcileWithDeps called for missing release {}", releaseUuid);
			return;
		}
		ReleaseData rd = ord.get();
		boolean isProduct = getComponentService.getComponentData(rd.getComponent())
				.map(cd -> cd.getType() == ComponentType.PRODUCT)
				.orElse(false);
		if (isProduct) {
			for (ReleaseData dep : sharedReleaseService.unwindReleaseDependencies(rd)) {
				try {
					self.reconcileReleaseSbomComponents(dep.getUuid());
				} catch (Exception e) {
					log.warn("Cascade reconcile of dep {} for product {} failed: {}",
							dep.getUuid(), releaseUuid, e.getMessage(), e);
				}
			}
		}
		self.reconcileReleaseSbomComponents(releaseUuid);
		runSafetyHook(releaseUuid);
	}

	// ===================================================================
	// Reconcile-driven BOM-diff: acollection changelog cache,
	// snapshot safety net, and once-per-release notification
	// ===================================================================

	/**
	 * Post-reconcile pipeline, run off the drain once a release's component
	 * inventory has been rebuilt. Three responsibilities, all best-effort:
	 *
	 * <ol>
	 * <li><b>Snapshot safety net (Phase 4a):</b> re-resolve the acollection
	 *     snapshot so the artifact list TEA reads stays current. This is the
	 *     home for the catch-all that {@code ReleaseFinalizerService.finalize
	 *     Release} used to provide before finalize became a no-op.</li>
	 * <li><b>Changelog cache (Phase 2):</b> recompute the SBOM-components
	 *     changelog as a set-difference of reconcile inventories and cache it
	 *     onto {@code acollection.artifactComparison} — for both this release
	 *     (vs its predecessor) and the next release (vs this one), since this
	 *     release's inventory change invalidates the successor's diff too.
	 *     Ungated by lifecycle so DRAFT releases also show a current changelog
	 *     in the UI.</li>
	 * <li><b>Notification (Phase 1):</b> fire the once-per-release BOM-diff
	 *     alert, gated on lifecycle {@code >= ASSEMBLED} and the one-shot
	 *     {@code flow_control.bomDiffNotifiedAt} flag, reusing the self-diff
	 *     computed for the cache.</li>
	 * </ol>
	 */
	public void postReconcileBomDiff(UUID releaseUuid) {
		// (1) Snapshot safety net — independent failure domain from the diff work.
		// Cheap-on-no-change: skips the per-artifact rebom resolve when the
		// artifact set is unchanged (the common case, since mutations already
		// resolve the snapshot synchronously via saveRelease).
		try {
			acollectionService.resolveReleaseCollectionIfArtifactsChanged(releaseUuid, WhoUpdated.getAutoWhoUpdated());
		} catch (Exception e) {
			log.warn("post-reconcile acollection resolve failed for release {}: {}",
					releaseUuid, e.getMessage());
		}

		try {
			// Light read: this path only needs record-data fields (branch,
			// lifecycle, org, component) for the diff + notification gate — no
			// metrics detail arrays or approval/update events.
			Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(releaseUuid);
			if (ord.isEmpty()) return;
			ReleaseData rd = ord.get();
			UUID branch = rd.getBranch();

			Map<String, DiffComponent> selfInventory = collectReleaseInventory(releaseUuid);

			// (2a) This release vs its lineage predecessor → cache + notification baseline.
			ArtifactChangelog selfDiff = null;
			UUID prevReleaseUuid = sharedReleaseService
					.findPreviousReleasesOfBranchForRelease(branch, releaseUuid);
			if (prevReleaseUuid != null) {
				Map<String, DiffComponent> prevInventory = collectReleaseInventory(prevReleaseUuid);
				// Only diff against a populated baseline — an empty predecessor
				// inventory usually means it just isn't reconciled yet, and
				// caching an all-"added" diff would be misleading.
				if (!selfInventory.isEmpty() && !prevInventory.isEmpty()) {
					selfDiff = diffInventories(selfInventory, prevInventory);
					acollectionService.cacheReleaseChangelog(releaseUuid, prevReleaseUuid, selfDiff);
				}
			}

			// (2b) Next release vs this one → keep the successor's cached diff fresh.
			UUID nextReleaseUuid = sharedReleaseService
					.findNextReleasesOfBranchForRelease(branch, releaseUuid);
			if (nextReleaseUuid != null) {
				Map<String, DiffComponent> nextInventory = collectReleaseInventory(nextReleaseUuid);
				if (!nextInventory.isEmpty() && !selfInventory.isEmpty()) {
					ArtifactChangelog nextDiff = diffInventories(nextInventory, selfInventory);
					acollectionService.cacheReleaseChangelog(nextReleaseUuid, releaseUuid, nextDiff);
				}
			}

			// (3) Once-per-release notification, reusing the self-diff.
			maybeFireBomDiffNotification(rd, selfDiff);
		} catch (Exception e) {
			log.warn("post-reconcile BOM-diff cache/notification failed for release {}: {}",
					releaseUuid, e.getMessage(), e);
		}
	}

	/**
	 * Once-per-release BOM-diff notification. Gate: lifecycle {@code >=
	 * ASSEMBLED} (the all-BOMs-uploaded signal) and the one-shot
	 * {@code flow_control.bomDiffNotifiedAt} flag unset. A valid {@code
	 * selfDiff} (non-null — i.e. a populated baseline was available) is
	 * required, so we don't burn the one-shot claim before a comparable
	 * predecessor inventory exists; a later reconcile retries. The atomic
	 * claim then fires {@link ReleaseChangeHook#onReleaseBomDiff}. An empty
	 * diff returns before the claim (TPF-147), so it never spends it.
	 */
	private void maybeFireBomDiffNotification(ReleaseData rd, ArtifactChangelog selfDiff) {
		if (selfDiff == null) return;
		ReleaseLifecycle lifecycle = rd.getLifecycle();
		if (lifecycle == null || lifecycle.ordinal() < ReleaseLifecycle.ASSEMBLED.ordinal()) return;
		// An empty diff is no notification and must not spend the one-shot claim (TPF-147): a later
		// reconcile that finds a real change still notifies once.
		if (CollectionUtils.isEmpty(selfDiff.added()) && CollectionUtils.isEmpty(selfDiff.removed())) return;
		// Atomic one-shot claim: 0 rows affected => a prior reconcile already notified.
		if (releaseRepository.claimBomDiffNotification(rd.getUuid()) == 0) return;
		if (releaseChangeHook != null) releaseChangeHook.onReleaseBomDiff(rd, selfDiff);
	}

	/**
	 * Set-difference two release inventories into an {@link ArtifactChangelog}:
	 * components present in {@code curr} but not {@code prev} are added,
	 * those present in {@code prev} but not {@code curr} are removed. Both maps
	 * are keyed by canonical purl (version-included), so a version bump shows
	 * as a remove of the old + add of the new — matching rebom's prior diff.
	 */
	private static ArtifactChangelog diffInventories(
			Map<String, DiffComponent> curr, Map<String, DiffComponent> prev) {
		Set<DiffComponent> added = new LinkedHashSet<>();
		for (Map.Entry<String, DiffComponent> e : curr.entrySet()) {
			if (!prev.containsKey(e.getKey())) added.add(e.getValue());
		}
		Set<DiffComponent> removed = new LinkedHashSet<>();
		for (Map.Entry<String, DiffComponent> e : prev.entrySet()) {
			if (!curr.containsKey(e.getKey())) removed.add(e.getValue());
		}
		return new ArtifactChangelog(added, removed);
	}

	/**
	 * Lean inventory for a release: maps each canonical purl (version-included)
	 * the release's BOM artifacts declare to a {@link DiffComponent} carrying
	 * that same canonical purl plus the version — matching the shape rebom's
	 * {@code bomDiff} produced (full purl in {@code purl}, version alongside),
	 * so cached changelogs and the UI rendering are unchanged. Avoids the full
	 * per-component participation/parent synthesis of
	 * {@link #listReleaseSbomComponents}; resolution mirrors that method
	 * (product releases fold in their transitive dependency inventories).
	 *
	 * <p>Besides the components flagged root, the release's own identities are
	 * left out at every version (TPF-146): the versionless key
	 * ({@link Utils#purlVersionlessKey}) of the root of each of the release's
	 * own canonical artifacts (the single flagged row without an in-edge from
	 * another component of that canonical artifact) and of each PURL identifier
	 * declared on the release's component. For a PRODUCT the set is the union
	 * over the release and every release of its dependency unwind.
	 */
	public Map<String, DiffComponent> collectReleaseInventory(UUID releaseUuid) {
		// Light read: only org / component-type / dependency record-data fields are
		// used to resolve the canonical-purl set — no metrics detail or events.
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(releaseUuid);
		if (ord.isEmpty()) return Map.of();
		ReleaseData rd = ord.get();
		UUID orgUuid = rd.getOrg();
		if (orgUuid == null) return Map.of();

		Optional<ComponentData> ownComponent = getComponentService.getComponentData(rd.getComponent());
		boolean isProduct = ownComponent
				.map(cd -> cd.getType() == ComponentType.PRODUCT)
				.orElse(false);

		Set<UUID> sourceReleaseUuids = new LinkedHashSet<>();
		sourceReleaseUuids.add(releaseUuid);
		Set<UUID> depComponentUuids = new LinkedHashSet<>();
		if (isProduct) {
			for (ReleaseData dep : sharedReleaseService.unwindReleaseDependencies(rd)) {
				sourceReleaseUuids.add(dep.getUuid());
				if (dep.getComponent() != null) depComponentUuids.add(dep.getComponent());
			}
		}

		Set<UUID> canonicalSet = new LinkedHashSet<>();
		for (ReleaseArtifactIndex idx :
				releaseArtifactIndexRepository.findByOrgAndReleaseUuidIn(orgUuid, sourceReleaseUuids)) {
			canonicalSet.add(idx.getCanonicalArtifactUuid());
		}
		if (canonicalSet.isEmpty()) return Map.of();

		List<ArtifactSbomComponent> rows = artifactSbomComponentRepository
				.findByOrgAndCanonicalArtifactUuidIn(orgUuid, canonicalSet);
		if (rows.isEmpty()) return Map.of();

		Set<UUID> componentIds = new LinkedHashSet<>();
		for (ArtifactSbomComponent r : rows) componentIds.add(r.getSbomComponentUuid());

		Map<UUID, SbomComponent> comps = findSbomComponentsByIds(componentIds, orgUuid);

		// The release's own identities (TPF-146): roots of its own canonical artifacts
		// and the PURL identifiers of its component(s), as versionless keys.
		List<ComponentData> ownComponents = new ArrayList<>();
		ownComponent.ifPresent(ownComponents::add);
		if (rd.getComponent() != null) depComponentUuids.remove(rd.getComponent());
		if (!depComponentUuids.isEmpty()) {
			ownComponents.addAll(getComponentService.getListOfComponentData(depComponentUuids));
		}
		Set<String> selfKeys = new HashSet<>(rootSelfKeys(rows, comps));
		selfKeys.addAll(identifierSelfKeys(ownComponents, orgUuid));

		Map<String, DiffComponent> out = new LinkedHashMap<>();
		int selfSkipped = 0;
		for (SbomComponent sc : comps.values()) {
			// Root components are the release's own top-level identity (the BOM's
			// metadata.component), not consumed dependencies -- exclude them so a
			// release's own purl doesn't surface as an added/removed component.
			if (isMarkedRoot(sc)) continue;
			String canonicalPurl = sc.getCanonicalPurl();
			if (canonicalPurl == null) continue;
			// The release's own package at a version no document flagged root
			// (an image-carried app jar, a deduplicated source SBOM).
			String key = Utils.purlVersionlessKey(canonicalPurl);
			if (key != null && selfKeys.contains(key)) {
				selfSkipped++;
				continue;
			}
			String version = SbomComponentData.dataFromRecord(sc).version();
			out.put(canonicalPurl, new DiffComponent(canonicalPurl, version));
		}
		log.debug("BOM-diff inventory of release {}: {} self keys {}, {} components skipped as self",
				releaseUuid, selfKeys.size(), selfKeys, selfSkipped);
		return out;
	}

	/**
	 * Versionless keys of the roots of the given canonical artifacts (TPF-146). Per canonical
	 * artifact, a root candidate is a row whose component is flagged root and that has no in-edge
	 * from another component of that canonical artifact (a self-loop or no parents pass). A
	 * canonical artifact contributes a key only when it has exactly one candidate; a flagged CPE
	 * row counts as a candidate although its key is null. Zero or several candidates: no key.
	 */
	static Set<String> rootSelfKeys(List<ArtifactSbomComponent> rows, Map<UUID, SbomComponent> comps) {
		Map<UUID, List<SbomComponent>> candidatesByCanonical = new LinkedHashMap<>();
		for (ArtifactSbomComponent r : rows) {
			SbomComponent sc = comps.get(r.getSbomComponentUuid());
			if (sc == null || !sc.isRoot()) continue;
			if (hasInEdgeFromOther(r)) continue;
			candidatesByCanonical.computeIfAbsent(r.getCanonicalArtifactUuid(), k -> new ArrayList<>()).add(sc);
		}
		Set<String> keys = new HashSet<>();
		for (List<SbomComponent> candidates : candidatesByCanonical.values()) {
			if (candidates.size() != 1) continue;
			String key = Utils.purlVersionlessKey(candidates.get(0).getCanonicalPurl());
			if (key != null) keys.add(key);
		}
		return keys;
	}

	static boolean hasInEdgeFromOther(ArtifactSbomComponent r) {
		List<Map<String, Object>> parents = r.getParents();
		if (parents == null || parents.isEmpty()) return false;
		String self = String.valueOf(r.getSbomComponentUuid());
		for (Map<String, Object> parent : parents) {
			if (parent == null) continue;
			Object source = parent.get("sourceSbomComponentUuid");
			if (source != null && !self.equals(source.toString())) return true;
		}
		return false;
	}

	/**
	 * Versionless keys of the PURL identifiers declared on the given components (TPF-146). Only
	 * components of {@code orgUuid} count; other identifier types and unparseable values add
	 * nothing.
	 */
	static Set<String> identifierSelfKeys(Collection<ComponentData> components, UUID orgUuid) {
		Set<String> keys = new HashSet<>();
		for (ComponentData cd : components) {
			if (cd == null || !orgUuid.equals(cd.getOrg())) continue;
			for (RearmIdentifier ri : cd.getIdentifiers()) {
				if (ri == null || ri.getIdType() != RearmIdentifierType.PURL || ri.getIdValue() == null) continue;
				String key = Utils.purlVersionlessKey(ri.getIdValue());
				if (key != null) keys.add(key);
			}
		}
		return keys;
	}

	// ===================================================================
	// Read API — synthesize per-release view from artifact-keyed rows
	// ===================================================================

	/**
	 * The {@code artifact_sbom_components} rows a release resolves to: itself, plus every
	 * transitive dependency when it is a PRODUCT.
	 *
	 * <p>Extracted so the release-scoped support-coverage count walks THE SAME PATH as the
	 * component list it sits above. That path is not a SQL join and cannot be made into one
	 * -- the product dependency unwind happens in Java -- so a coverage query that
	 * approximated it with "components in the org that appear in this release" would drift
	 * from the list beneath it. Reusing this method makes the two agree by construction
	 * rather than by inspection, and a test asserts the equality regardless.
	 */
	public List<ArtifactSbomComponent> resolveReleaseArtifactComponents(UUID releaseUuid) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) return List.of();
		ReleaseArtifacts artifacts = resolveReleaseArtifacts(ord.get());
		if (artifacts.canonicalArtifacts().isEmpty()) return List.of();
		return artifactSbomComponentRepository.findByOrgAndCanonicalArtifactUuidIn(
				artifacts.org(), artifacts.canonicalArtifacts());
	}

	/**
	 * The components of a release's inventory, over the same path as its component list,
	 * reduced to their canonical purls, and whether the release, or for a PRODUCT any
	 * release in its dependency unwind, still has an SBOM reconcile queued.
	 *
	 * @param reconcilePending while true the components may be stale or partial: a queued
	 *        reconcile has not indexed a new BOM yet, or the last pass skipped a BOM after
	 *        {@code release_artifact_index} already pointed at its unparsed canonical
	 * @param notAnalysableBomCount BOM documents ReARM stored but could not analyse, as the last
	 *        reconcile pass of the release and, for a PRODUCT, of each release of its dependency
	 *        unwind read them (SAFE-36); while above 0 the components are only those of the
	 *        analysed BOMs
	 * @param canonicalArtifacts the canonical artifacts the release resolved to (for a PRODUCT, those of
	 *        its whole dependency unwind), so a caller need not resolve them again (SAFE-69 F-4)
	 */
	public record ReleaseComponentPurls(UUID org, Map<UUID, String> canonicalByComponent,
			Map<UUID, LatestVersion> latestByComponent, boolean reconcilePending, int notAnalysableBomCount,
			Set<UUID> canonicalArtifacts) {
		static final ReleaseComponentPurls NONE = new ReleaseComponentPurls(null, Map.of(), Map.of(), false, 0,
				Set.of());

		/** Without canonical artifacts: {@link #canonicalArtifacts} is empty. */
		public ReleaseComponentPurls(UUID org, Map<UUID, String> canonicalByComponent,
				Map<UUID, LatestVersion> latestByComponent, boolean reconcilePending, int notAnalysableBomCount) {
			this(org, canonicalByComponent, latestByComponent, reconcilePending, notAnalysableBomCount, Set.of());
		}
	}

	/**
	 * A component's latest version from Dependency-Track's repository metadata (V92), and when
	 * it was last asked (UTC RFC-3339); either can be null.
	 */
	public record LatestVersion(String version, String checked) {}

	/**
	 * {@link ReleaseComponentPurls} of a release: its canonical artifacts, then one join for
	 * their components' canonical purls. Reads the release through the light loader: only
	 * its org, component and dependency references are used.
	 */
	public ReleaseComponentPurls resolveReleaseComponentPurls(UUID releaseUuid) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(releaseUuid);
		if (ord.isEmpty()) return ReleaseComponentPurls.NONE;
		ReleaseArtifacts artifacts = resolveReleaseArtifacts(ord.get());
		if (artifacts.org() == null) return ReleaseComponentPurls.NONE;
		Map<UUID, String> canonicalByComponent = new LinkedHashMap<>();
		Map<UUID, LatestVersion> latestByComponent = new HashMap<>();
		if (!artifacts.canonicalArtifacts().isEmpty()) {
			for (CanonicalPurlRow row : sbomComponentRepository.findCanonicalPurlsByOrgAndCanonicalArtifactUuidIn(
					artifacts.org().toString(), joinUuids(artifacts.canonicalArtifacts()))) {
				canonicalByComponent.put(row.getUuid(), row.getCanonicalPurl());
				if (row.getLatestVersion() != null || row.getLatestVersionChecked() != null) {
					latestByComponent.put(row.getUuid(), new LatestVersion(row.getLatestVersion(), row.getLatestVersionChecked()));
				}
			}
		}
		return new ReleaseComponentPurls(artifacts.org(), canonicalByComponent, latestByComponent,
				artifacts.reconcilePending(), artifacts.notAnalysableBomCount(), artifacts.canonicalArtifacts());
	}

	/**
	 * The canonical purls, as stored (a {@code pkg:} or {@code cpe:} value, version included), of the
	 * release's own SBOM main components (SAFE-69 d2): per canonical artifact of
	 * {@code canonicalArtifacts}, its one row whose component is flagged root and that has no in-edge
	 * from another component of that artifact ({@link #hasInEdgeFromOther}); an artifact with zero or
	 * several such rows adds nothing, as in {@link #rootSelfKeys}. The device view calls it for each
	 * visible counting release that is not a product, with the artifacts its {@code appliedFor} already
	 * resolved; it resolves nothing again. A null org or an empty set gives an empty set without a query.
	 */
	public Set<String> ownRootCanonicalPurls(UUID org, Set<UUID> canonicalArtifacts) {
		if (org == null || canonicalArtifacts == null || canonicalArtifacts.isEmpty()) return Set.of();
		return singleRootPurls(artifactSbomComponentRepository.findRootCandidatesByOrgAndCanonicalArtifactUuidIn(
				org.toString(), joinUuids(canonicalArtifacts)));
	}

	/**
	 * The canonical purl of each canonical artifact that has exactly one root candidate, when that purl
	 * is non-null and non-blank (SAFE-69 d2).
	 */
	static Set<String> singleRootPurls(List<RootCandidateRow> rows) {
		Map<UUID, List<RootCandidateRow>> byArtifact = new LinkedHashMap<>();
		for (RootCandidateRow row : rows) {
			byArtifact.computeIfAbsent(row.getCanonicalArtifactUuid(), k -> new ArrayList<>()).add(row);
		}
		Set<String> out = new LinkedHashSet<>();
		for (List<RootCandidateRow> candidates : byArtifact.values()) {
			if (candidates.size() != 1) continue;
			String purl = candidates.get(0).getCanonicalPurl();
			if (purl != null && !purl.isBlank()) out.add(purl);
		}
		return out;
	}

	/**
	 * The canonical artifacts a release resolves to, whether any release on the path has a reconcile queued, and
	 * the sum of their not-analysable BOM counts (SAFE-36).
	 */
	private record ReleaseArtifacts(UUID org, Set<UUID> canonicalArtifacts, boolean reconcilePending,
			int notAnalysableBomCount) {}

	private ReleaseArtifacts resolveReleaseArtifacts(ReleaseData rd) {
		UUID orgUuid = rd.getOrg();
		if (orgUuid == null) return new ReleaseArtifacts(null, Set.of(), false, 0);

		// FDAW-448: the same set, in the same order, as inventorySourceReleases (the walk of a build's catch-up)
		Set<UUID> sourceReleaseUuids = new LinkedHashSet<>();
		boolean reconcilePending = false;
		int notAnalysableBomCount = 0;
		for (ReleaseData src : inventorySourceReleases(rd)) {
			sourceReleaseUuids.add(src.getUuid());
			reconcilePending |= Boolean.TRUE.equals(src.getSbomReconcilePending());
			notAnalysableBomCount += notAnalysableBomCountOf(src);
		}

		// Resolve the union of canonical artifacts referenced by the release
		// (and, for products, every transitive dep).
		Set<UUID> canonicalSet = new LinkedHashSet<>();
		for (ReleaseArtifactIndex idx :
				releaseArtifactIndexRepository.findByOrgAndReleaseUuidIn(orgUuid, sourceReleaseUuids)) {
			canonicalSet.add(idx.getCanonicalArtifactUuid());
		}
		return new ReleaseArtifacts(orgUuid, canonicalSet, reconcilePending, notAnalysableBomCount);
	}

	private static int notAnalysableBomCountOf(ReleaseData rd) {
		return rd.getSbomNotAnalysableBomCount() == null ? 0 : rd.getSbomNotAnalysableBomCount();
	}

	/** The distinct canonical component uuids a release resolves to. */
	public Set<UUID> findReleaseComponentUuids(UUID releaseUuid) {
		Set<UUID> ids = new LinkedHashSet<>();
		for (ArtifactSbomComponent r : resolveReleaseArtifactComponents(releaseUuid)) {
			ids.add(r.getSbomComponentUuid());
		}
		return ids;
	}

	public List<ReleaseSbomComponent> listReleaseSbomComponents(UUID releaseUuid) {
		return listReleaseSbomComponents(releaseUuid, null);
	}

	/**
	 * The release's merged component rows, optionally narrowed to {@code restrictTo}.
	 *
	 * <p>{@code null} means the whole release -- the graph view, and the historical
	 * behaviour. A non-null set is a PAGE, and the narrowing happens before the bulk entity
	 * load, not after the merge: that load is the reason the unpaged call gets expensive on
	 * a large PRODUCT unwind, so filtering its result would page the output while still
	 * paying the whole BOM's cost.
	 *
	 * <p>Parents of the retained rows are still fetched even when their own row is off-page,
	 * because a parent edge renders its source's canonical purl. Dropping them would show a
	 * page whose dependency column is blank wherever the parent happened to sort onto
	 * another page.
	 */
	public List<ReleaseSbomComponent> listReleaseSbomComponents(UUID releaseUuid, Set<UUID> restrictTo) {
		return listReleaseSbomComponents(releaseUuid, restrictTo, null);
	}

	/**
	 * As above, but reusing artifact rows the caller has already resolved.
	 *
	 * <p>{@code preResolved} exists because resolving a release is NOT cheap and the paged
	 * path was doing it twice per request: once in {@code listReleaseSbomComponentPage} to
	 * get the id set the SQL slices, and again here. Each resolution loads the release, walks
	 * the PRODUCT dependency unwind, and fetches EVERY artifact_sbom_components row for the
	 * whole release -- work that the restriction then discards down to one page. Narrowing
	 * the hydration while paying for the unwind twice would have made the paged query slower
	 * than the unpaged one it replaces on exactly the large PRODUCT releases it exists for.
	 */
	public List<ReleaseSbomComponent> listReleaseSbomComponents(UUID releaseUuid,
			Set<UUID> restrictTo, List<ArtifactSbomComponent> preResolved) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(releaseUuid);
		if (ord.isEmpty()) return List.of();
		UUID orgUuid = ord.get().getOrg();
		if (orgUuid == null) return List.of();
		if (restrictTo != null && restrictTo.isEmpty()) return List.of();

		List<ArtifactSbomComponent> rows = null != preResolved
				? preResolved
				: resolveReleaseArtifactComponents(releaseUuid);
		if (rows.isEmpty()) return List.of();

		// Group rows by sbom_component_uuid to build the per-release view.
		Map<UUID, List<ArtifactSbomComponent>> byComponent = new LinkedHashMap<>();
		for (ArtifactSbomComponent r : rows) {
			if (restrictTo != null && !restrictTo.contains(r.getSbomComponentUuid())) continue;
			byComponent.computeIfAbsent(r.getSbomComponentUuid(), k -> new ArrayList<>()).add(r);
		}
		if (byComponent.isEmpty()) return List.of();

		// Bulk-fetch canonical components referenced by RETAINED rows + their parents
		// (we need their canonical purls for the rendered parent entries).
		Set<UUID> referencedIds = new HashSet<>(byComponent.keySet());
		for (List<ArtifactSbomComponent> group : byComponent.values()) {
			for (ArtifactSbomComponent r : group) {
				if (r.getParents() == null) continue;
				for (Map<String, Object> p : r.getParents()) {
					UUID src = parseUuid(p.get("sourceSbomComponentUuid"));
					if (src != null) referencedIds.add(src);
				}
			}
		}
		Map<UUID, SbomComponent> sbomCompByUuid = findSbomComponentsByIds(referencedIds, orgUuid);

		List<ReleaseSbomComponent> result = new ArrayList<>(byComponent.size());
		for (Map.Entry<UUID, List<ArtifactSbomComponent>> e : byComponent.entrySet()) {
			result.add(mergeReleaseRow(orgUuid, releaseUuid, e.getKey(), e.getValue(), sbomCompByUuid));
		}
		return result;
	}

	/**
	 * Build one synthesized per-(release, sbom_component) view by unioning
	 * the contributing canonical artifacts' rows. Each row contributes one
	 * artifact participation; each row's parents array contributes a set of
	 * declarations to the unioned parent edges.
	 */
	private ReleaseSbomComponent mergeReleaseRow(
			UUID orgUuid,
			UUID releaseUuid,
			UUID sbomComponentUuid,
			List<ArtifactSbomComponent> sourceRows,
			Map<UUID, SbomComponent> sbomCompByUuid) {

		// artifactParticipations: one entry per contributing canonical artifact.
		Map<UUID, Map<String, Object>> participationsByArtifact = new LinkedHashMap<>();
		// parents: keyed by (sourceSbomComponentUuid, relationshipType) — one
		// entry per logical edge, with declaringArtifacts collected from each
		// contributing artifact row.
		Map<String, Map<String, Object>> parentsByKey = new LinkedHashMap<>();
		ZonedDateTime earliestParsed = null;
		ZonedDateTime latestParsed = null;

		for (ArtifactSbomComponent src : sourceRows) {
			if (src.getParsedAt() != null) {
				if (earliestParsed == null || src.getParsedAt().isBefore(earliestParsed)) earliestParsed = src.getParsedAt();
				if (latestParsed == null || src.getParsedAt().isAfter(latestParsed)) latestParsed = src.getParsedAt();
			}

			// Participation: this artifact (canonical) referenced the component
			// using exact_purl.
			Map<String, Object> participation = participationsByArtifact
					.computeIfAbsent(src.getCanonicalArtifactUuid(), k -> {
						Map<String, Object> m = new LinkedHashMap<>();
						m.put("artifact", k.toString());
						m.put("exactPurls", new ArrayList<String>());
						return m;
					});
			@SuppressWarnings("unchecked")
			List<String> exactPurls = (List<String>) participation.get("exactPurls");
			if (!exactPurls.contains(src.getExactPurl())) exactPurls.add(src.getExactPurl());

			// Parents: each entry in the artifact's parents array becomes a
			// declaringArtifacts entry under the unioned edge.
			if (src.getParents() != null) {
				for (Map<String, Object> p : src.getParents()) {
					if (p == null) continue;
					String sourceCanonicalPurl = String.valueOf(p.get("sourceCanonicalPurl"));
					String relationshipType = String.valueOf(p.get("relationshipType"));
					String key = parentEdgeKey(sourceCanonicalPurl, relationshipType);
					Map<String, Object> publicEntry = parentsByKey.computeIfAbsent(key, k -> {
						Map<String, Object> m = new LinkedHashMap<>();
						m.put("sourceSbomComponentUuid", p.get("sourceSbomComponentUuid"));
						m.put("sourceCanonicalPurl", sourceCanonicalPurl);
						m.put("relationshipType", relationshipType);
						m.put("declaringArtifacts", new ArrayList<Map<String, Object>>());
						return m;
					});
					@SuppressWarnings("unchecked")
					List<Map<String, Object>> decls = (List<Map<String, Object>>) publicEntry.get("declaringArtifacts");
					Map<String, Object> decl = new LinkedHashMap<>();
					decl.put("artifact", src.getCanonicalArtifactUuid().toString());
					decl.put("sourceExactPurl", p.get("sourceExactPurl"));
					decl.put("targetExactPurl", p.get("targetExactPurl"));
					String declKey = declarationKey(decl);
					boolean seen = false;
					for (Map<String, Object> existing : decls) {
						if (declarationKey(existing).equals(declKey)) { seen = true; break; }
					}
					if (!seen) decls.add(decl);
				}
			}
		}

		// Stable sort: participations by artifact uuid, parents by source
		// canonical purl + relationship.
		List<Map<String, Object>> participationsSorted = new ArrayList<>(participationsByArtifact.values());
		participationsSorted.sort((a, b) -> String.valueOf(a.get("artifact")).compareTo(String.valueOf(b.get("artifact"))));
		// Sort exact purls inside each participation entry deterministically.
		for (Map<String, Object> part : participationsSorted) {
			@SuppressWarnings("unchecked")
			List<String> purls = (List<String>) part.get("exactPurls");
			Collections.sort(purls);
		}

		List<Map<String, Object>> parentsSorted = new ArrayList<>(parentsByKey.values());
		parentsSorted.sort((a, b) -> {
			String sa = String.valueOf(a.get("sourceCanonicalPurl"));
			String sb = String.valueOf(b.get("sourceCanonicalPurl"));
			int by = sa.compareTo(sb);
			if (by != 0) return by;
			return String.valueOf(a.get("relationshipType")).compareTo(String.valueOf(b.get("relationshipType")));
		});

		ReleaseSbomComponent merged = new ReleaseSbomComponent();
		merged.setUuid(syntheticReleaseRowUuid(releaseUuid, sbomComponentUuid));
		merged.setOrg(orgUuid);
		merged.setReleaseUuid(releaseUuid);
		merged.setSbomComponentUuid(sbomComponentUuid);
		merged.setArtifactParticipations(participationsSorted);
		merged.setParents(parentsSorted);
		if (earliestParsed != null) merged.setCreatedDate(earliestParsed);
		if (latestParsed != null) merged.setLastUpdatedDate(latestParsed);
		return merged;
	}

	private static UUID syntheticReleaseRowUuid(UUID releaseUuid, UUID sbomComponentUuid) {
		String key = releaseUuid.toString() + ":" + sbomComponentUuid.toString();
		return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
	}

	static String declarationKey(Map<String, Object> declaration) {
		return String.valueOf(declaration.get("artifact"))
				+ "\u0000" + String.valueOf(declaration.get("sourceExactPurl"))
				+ "\u0000" + String.valueOf(declaration.get("targetExactPurl"));
	}

	/** Key of one logical parent edge; U+0000 separates the two parts (never occurs in a purl or an enum name). */
	static String parentEdgeKey(String sourceCanonicalPurl, String relationshipType) {
		return sourceCanonicalPurl + "\u0000" + relationshipType;
	}

	private static UUID parseUuid(Object value) {
		if (value == null) return null;
		if (value instanceof UUID u) return u;
		if (value instanceof String s && !s.isBlank()) {
			try { return UUID.fromString(s); } catch (IllegalArgumentException iae) { return null; }
		}
		return null;
	}

	// ===================================================================
	// Misc public API
	// ===================================================================

	public Optional<SbomComponent> getSbomComponent(UUID uuid) {
		return sbomComponentRepository.findById(uuid);
	}

	public Map<UUID, SbomComponent> findSbomComponentsByIds(Collection<UUID> ids, UUID orgUuid) {
		if (ids == null || ids.isEmpty() || orgUuid == null) return Map.of();
		Map<UUID, SbomComponent> out = new LinkedHashMap<>();
		// Array-bound, not findAllById. A derived IN list binds one parameter per element
		// against the 65,535-parameter protocol cap, and this is the load the BULK write path
		// runs -- the same bug this codebase already fixed one method away on the read side.
		// The org filter moved into the query with it: the previous version read every
		// requested row and discarded the foreign ones in Java, which is the right answer
		// obtained by reading rows belonging to other organizations.
		sbomComponentRepository.findByOrgAndUuidIn(orgUuid.toString(), joinUuids(ids))
				.forEach(sc -> out.put(sc.getUuid(), sc));
		return out;
	}

	/**
	 * Bulk-load support attestations for a batch of components -- one query for an entire
	 * release's component list (or any other multi-component read), never per component.
	 * Mirrors {@link #findSbomComponentsByIds}. Components with no attestation are simply
	 * absent from the result, as are components whose attestation this build cannot read
	 * (logged, never downgraded to "not assessed"). Org-scoped in the query, not merely by
	 * caller convention.
	 */
	public Map<UUID, SupportData> findSupportByComponentIds(UUID orgUuid, Collection<UUID> ids) {
		if (orgUuid == null || ids == null || ids.isEmpty()) return Map.of();
		Map<UUID, SupportData> out = new HashMap<>();
		for (SupportPayloadRow row : sbomComponentSupportRepository
				.findRawByComponentUuids(orgUuid.toString(), joinUuids(ids))) {
			try {
				out.put(row.getComponentUuid(), SupportData.parse(row.getPayload()));
			} catch (RuntimeException e) {
				// Excluded, not downgraded: a payload this build cannot read is NOT the same
				// fact as "never assessed" and must not be served as one. The row is left
				// untouched so a newer build can still read it.
				log.warn("Unreadable support attestation for sbom component {}; excluded from"
						+ " this read: {}", row.getComponentUuid(), e.getMessage(), e);
			}
		}
		return out;
	}

	/**
	 * No persisted per-(release, sbom_component) row exists since V37 —
	 * the synthesized view is built on demand. Returns empty for code paths
	 * that still call this lookup directly; the GraphQL surface is served
	 * via {@link #listReleaseSbomComponents(UUID)}.
	 */
	public Optional<ReleaseSbomComponent> getReleaseSbomComponent(UUID uuid) {
		return Optional.empty();
	}

	public record SbomComponentSearchQuery(String name, String version) {}

	public record ComponentPurlToSbom(String purl, List<UUID> sbomComponents) {}

	/**
	 * Org-wide search backing the "which releases ship this?" lookup. Each
	 * query term is resolved one of two ways:
	 *
	 * <ul>
	 * <li><b>Purl term</b> (starts with {@code pkg:}) -- resolved against
	 *     {@code canonical_purl}. A purl that pins a version resolves to that
	 *     one canonical row; a versionless purl resolves to every version of
	 *     the coordinate.</li>
	 * <li><b>Anything else</b> -- exact match on the component name, with the
	 *     optional version filter, as before.</li>
	 * </ul>
	 *
	 * <p>The purl arm exists because the search box has always advertised
	 * "Name or Purl" while only the name path was wired up: pasting
	 * {@code pkg:npm/lodash@4.17.21} matched nothing, since a purl is never
	 * equal to a bare {@code record_data->>'name'}.
	 *
	 * <p>A purl term is self-contained, so the separate {@code version}
	 * argument is ignored for it -- splicing a version into a purl that may
	 * already carry qualifiers produces malformed input more often than it
	 * helps. Pin the version inside the purl instead.
	 *
	 * <p><b>Purl is the only identifier scheme routed here.</b>
	 * {@code canonical_purl} also stores {@code cpe:} (and, via
	 * {@link #schemeOf}, other CDX identity schemes), but those are
	 * deliberately out of scope: a pasted CPE falls through to the name path
	 * and finds nothing. Adding one is a new arm on the scheme test plus its
	 * own canonicalization -- not a behaviour change to the purl arm.
	 */
	public List<ComponentPurlToSbom> searchSbomComponentsBatch(
			List<SbomComponentSearchQuery> queries, UUID orgUuid) {
		if (queries == null || queries.isEmpty() || orgUuid == null) return List.of();
		String orgUuidStr = orgUuid.toString();
		Map<String, Set<UUID>> byCanonical = new LinkedHashMap<>();
		for (SbomComponentSearchQuery q : queries) {
			if (q == null || q.name() == null || q.name().isBlank()) continue;
			String term = q.name().strip();
			List<SbomComponent> matches = Utils.isPurl(term)
					? searchByPurlTerm(term, orgUuid, orgUuidStr)
					: sbomComponentRepository
							.searchByOrgAndNameAndOptionalVersion(orgUuidStr, term, q.version());
			for (SbomComponent sc : matches) {
				byCanonical.computeIfAbsent(sc.getCanonicalPurl(), k -> new LinkedHashSet<>())
						.add(sc.getUuid());
			}
		}
		List<ComponentPurlToSbom> out = new ArrayList<>(byCanonical.size());
		for (Map.Entry<String, Set<UUID>> e : byCanonical.entrySet()) {
			out.add(new ComponentPurlToSbom(e.getKey(), new ArrayList<>(e.getValue())));
		}
		return out;
	}

	/**
	 * Resolves a purl search term. Version-pinned purls take the unique-index
	 * lookup; versionless ones fan out over the coordinate. An unparseable
	 * purl yields no matches rather than falling back to a name lookup -- a
	 * string starting with {@code pkg:} is never a package name, so a name
	 * match would only ever produce confusing noise.
	 */
	private List<SbomComponent> searchByPurlTerm(String term, UUID orgUuid, String orgUuidStr) {
		String base = Utils.purlCoordinateBase(term);
		if (base == null) return List.of();
		String pinnedVersion = Utils.purlVersion(term);
		if (pinnedVersion == null || pinnedVersion.isEmpty()) {
			return searchCoordinate(orgUuidStr, base);
		}
		String canonical = Utils.canonicalizePurl(term);
		if (canonical != null) {
			Optional<SbomComponent> exact = sbomComponentRepository
					.findByOrgAndCanonicalPurl(orgUuid, canonical);
			if (exact.isPresent()) return List.of(exact.get());
		}
		// The exact arm only hits when the pasted purl carries the same identity
		// qualifiers the stored canonical does. Advisories quote the bare
		// coordinate -- 'pkg:deb/debian/attr@1:2.5.2-3' against a stored
		// '...@1:2.5.2-3?distro=debian-13' -- so fall back to the coordinate and
		// match the version semantically. Comparing parsed versions rather than
		// raw strings also absorbs encoding drift between eras of writer (a
		// Debian epoch colon persists as both ':' and '%3A').
		return searchCoordinate(orgUuidStr, base).stream()
				.filter(sc -> pinnedVersion.equals(Utils.purlVersion(sc.getCanonicalPurl())))
				.toList();
	}

	private List<SbomComponent> searchCoordinate(String orgUuidStr, String base) {
		return sbomComponentRepository.searchByOrgAndCanonicalPurlCoordinate(
				orgUuidStr, base, Utils.escapeSqlLikeLiteral(base));
	}

	/**
	 * Resolves a purl to the org's sbom_components row, in one indexed query over
	 * every spelling the stored canonical can have ({@link Utils#canonicalPurlSpellings}).
	 * An exact lookup of {@link Utils#canonicalizePurl} alone misses rebom's rows:
	 * its PackageURL round-trip writes a Debian {@code 5.36.0-7+deb12u3} or
	 * {@code 1:1.2.13} as {@code %2B} / {@code %3A}, where rebom keeps them raw.
	 * The caller's own bytes go first when they parse to the same identity, which
	 * covers a purl copied from a stored row whatever else it encodes.
	 */
	public UUID searchSbomComponentByPurl(String purl, UUID orgUuid) {
		if (orgUuid == null) return null;
		String canonical = Utils.canonicalizePurl(purl);
		if (canonical == null) return null;
		Set<String> spellings = new LinkedHashSet<>();
		String asGiven = Utils.canonicalizePurlPreservingEncoding(purl);
		if (asGiven != null && Utils.purlsSemanticallyEqual(asGiven, canonical)) spellings.add(asGiven);
		spellings.addAll(Utils.canonicalPurlSpellings(purl));
		Map<String, UUID> byCanonical = new HashMap<>();
		for (SbomComponent sc : sbomComponentRepository
				.findByOrgAndCanonicalPurlIn(orgUuid.toString(), spellings)) {
			byCanonical.put(sc.getCanonicalPurl(), sc.getUuid());
		}
		return spellings.stream()
				.map(byCanonical::get)
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null);
	}

	public boolean releaseHasSbomComponents(UUID releaseUuid, UUID orgUuid) {
		if (orgUuid == null || releaseUuid == null) return false;
		return releaseArtifactIndexRepository.existsByOrgAndReleaseUuid(orgUuid, releaseUuid);
	}

	/**
	 * Impact analysis: distinct release UUIDs that reference any canonical
	 * artifact whose BOM contains any of the given canonical sbom_components.
	 * Walks upward through {@code locateAllProductsOfRelease} so product
	 * releases bundling affected component releases also surface.
	 */
	public Set<UUID> findReleaseUuidsBySbomComponents(Collection<UUID> sbomComponentUuids, UUID orgUuid) {
		if (sbomComponentUuids == null || sbomComponentUuids.isEmpty() || orgUuid == null) return Set.of();
		List<UUID> directReleaseUuids = artifactSbomComponentRepository
				.findDistinctReleaseUuidsByOrgAndSbomComponentUuidIn(orgUuid, sbomComponentUuids);
		if (directReleaseUuids.isEmpty()) return Set.of();
		Set<UUID> all = new LinkedHashSet<>(directReleaseUuids);
		Set<UUID> productCircleBreaker = new HashSet<>();
		for (UUID seed : directReleaseUuids) {
			sharedReleaseService.getReleaseData(seed, orgUuid).ifPresent(rd -> {
				for (ReleaseData product : sharedReleaseService.locateAllProductsOfRelease(rd, productCircleBreaker, orgUuid)) {
					all.add(product.getUuid());
				}
			});
		}
		return all;
	}

	// ===================================================================
	// BOM artifact collection (unchanged from V25 — same set of sources)
	// ===================================================================

	/**
	 * The release's inventory BOM artifacts. Never ReleaseData.syntheticArtifacts: a document
	 * ReARM generated is not inventory, so it gets no sbom_components rows and no
	 * Dependency-Track fan-out.
	 */
	private Set<UUID> collectBomArtifactUuids(ReleaseData rd) {
		Set<UUID> artifactUuids = new LinkedHashSet<>();

		List<UUID> deliverableUuids = new ArrayList<>();
		if (rd.getInboundDeliverables() != null) deliverableUuids.addAll(rd.getInboundDeliverables());
		variantService.findBaseVariantForRelease(rd.getUuid())
				.ifPresent(v -> deliverableUuids.addAll(v.getOutboundDeliverables()));
		for (DeliverableData dd : getDeliverableService.getDeliverableDataList(deliverableUuids)) {
			if (dd.getArtifacts() != null) artifactUuids.addAll(dd.getArtifacts());
		}

		if (rd.getSourceCodeEntry() != null) {
			getSourceCodeEntryService.getSourceCodeEntryData(rd.getSourceCodeEntry())
					.ifPresent(sce -> {
						if (sce.getArtifacts() != null) {
							sce.getArtifacts().stream()
									.filter(scea -> rd.getComponent().equals(scea.componentUuid()))
									.forEach(scea -> artifactUuids.add(scea.artifactUuid()));
						}
					});
		}
		if (rd.getArtifacts() != null) artifactUuids.addAll(rd.getArtifacts());
		return artifactUuids;
	}

	// ===================================================================
	// Canonical sbom_components upsert (unchanged from V25)
	// ===================================================================

	private Map<String, UUID> upsertSbomComponents(
			Collection<ComponentAggregation> aggs, UUID orgUuid) {
		List<String> canonicals = new ArrayList<>();
		for (ComponentAggregation agg : aggs) canonicals.add(agg.sample.canonicalPurl());

		Map<String, UUID> canonicalToUuid = new HashMap<>();
		Map<String, SbomComponent> existingByCanonical = new HashMap<>();
		for (SbomComponent sc :
				sbomComponentRepository.findByOrgAndCanonicalPurlIn(orgUuid.toString(), canonicals)) {
			existingByCanonical.put(sc.getCanonicalPurl(), sc);
			canonicalToUuid.put(sc.getCanonicalPurl(), sc.getUuid());
		}

		for (ComponentAggregation agg : aggs) {
			String canonical = agg.sample.canonicalPurl();
			SbomComponent existing = existingByCanonical.get(canonical);
			if (existing != null) {
				boolean changed = false;
				if (agg.isRoot && !isMarkedRoot(existing)) {
					Map<String, Object> rec = existing.getRecordData() != null
							? new HashMap<>(existing.getRecordData())
							: new HashMap<>();
					rec.put("isRoot", true);
					existing.setRecordData(rec);
					changed = true;
				}
				// Union any newly-asserted identities (e.g. a CPE a prior ingest
				// lacked); only write when the set actually grew.
				List<ComponentIdentity> mergedIds = mergeIdentities(
						existing.getIdentities(), buildIdentities(canonical, agg.cpes));
				if (mergedIds != null) {
					existing.setIdentities(mergedIds);
					changed = true;
					// This merge is the single place a late CPE lands, and a CPE
					// is exactly what rescues an UNMATCHABLE_PURL_TYPE row (NVD
					// matches CPEs regardless of purl type). Re-evaluate ONLY
					// that reason -- V75's genuinely-unrecoverable terminal
					// reasons stay terminal.
					if (rescuesUnmatchableTerminal(existing, mergedIds)) {
						existing.setFlowControl(null);
						log.info("Cleared UNMATCHABLE_PURL_TYPE terminal on {} (org {}): "
								+ "a later ingest asserted a CPE, so the row is NVD-matchable now",
								existing.getCanonicalPurl(), orgUuid);
					}
				}
				// Licenses: reconcile only fills when the row has none — it never
				// overwrites. The enrichment puller is the sole writer of enriched
				// licenses (alongside enriched_at), so a raw re-parse must not clobber
				// a value the puller already set.
				if (agg.getLicenses() != null && !agg.getLicenses().isEmpty()) {
					boolean empty = existing.getLicenses() == null || existing.getLicenses().isEmpty();
					if (empty) {
						existing.setLicenses(agg.getLicenses());
						changed = true;
					}
				}
				if (changed) {
					existing.setLastUpdatedDate(ZonedDateTime.now());
					try { sbomComponentRepository.save(existing); }
					catch (DataIntegrityViolationException ignored) {}
				}
				continue;
			}
			SbomComponent sc = buildSbomComponent(agg, orgUuid);
			try {
				sc = sbomComponentRepository.save(sc);
				canonicalToUuid.put(canonical, sc.getUuid());
			} catch (DataIntegrityViolationException dive) {
				sbomComponentRepository.findByOrgAndCanonicalPurl(orgUuid, canonical)
						.ifPresent(rec -> canonicalToUuid.put(canonical, rec.getUuid()));
			}
		}
		return canonicalToUuid;
	}

	private boolean isMarkedRoot(SbomComponent sc) {
		return sc.isRoot();
	}

	private SbomComponent buildSbomComponent(ComponentAggregation agg, UUID orgUuid) {
		SbomComponent sc = new SbomComponent();
		sc.setOrg(orgUuid);
		sc.setCanonicalPurl(agg.sample.canonicalPurl());
		SbomComponentData data = new SbomComponentData(
				agg.sample.type(), agg.sample.group(), agg.sample.name(),
				agg.sample.version(), agg.isRoot ? Boolean.TRUE : null);
		sc.setRecordData(data.toRecordMap());
		sc.setIdentities(buildIdentities(agg.sample.canonicalPurl(), agg.cpes));
		if (agg.getLicenses() != null && !agg.getLicenses().isEmpty()) {
			sc.setLicenses(agg.getLicenses());
		}
		stampTerminalIfUnmatchablePurlType(sc);
		return sc;
	}

	/**
	 * The {@code sbom_components} row of a vendored key, found or created (FDAW-15 3.3 item 5): type
	 * {@code generic}, the purl identity only, no licences, terminal-stamped, so it never enters the
	 * enrichment window. Joins the caller's transaction, and takes the per-key lock first (reentrant within
	 * it), so a concurrent create of the key waits and finds the row. Answers the row's uuid.
	 */
	public UUID ensureVendoredComponent(UUID org, String key, String name, String version) {
		sbomComponentOverlayRepository.lockKey(AdvisoryLockKey.SBOM_COMPONENT_KEY_WRITE.getQueryVal(), org + "|" + key);
		return sbomComponentRepository.findByOrgAndCanonicalPurl(org, key).map(SbomComponent::getUuid).orElseGet(() -> {
			SbomComponent sc = new SbomComponent();
			sc.setOrg(org);
			sc.setCanonicalPurl(key);
			sc.setRecordData(new SbomComponentData("generic", null, name, version, null).toRecordMap());
			sc.setIdentities(buildIdentities(key, List.of()));
			stampTerminalIfUnmatchablePurlType(sc);
			return sbomComponentRepository.save(sc).getUuid();
		});
	}

	/** The org's rows of {@code canonicalPurls}, by canonical purl. */
	public Map<String, SbomComponent> findSbomComponentsByCanonicalPurls(UUID org, Collection<String> canonicalPurls) {
		if (canonicalPurls.isEmpty()) return Map.of();
		Map<String, SbomComponent> byKey = new HashMap<>();
		for (SbomComponent sc : sbomComponentRepository.findByOrgAndCanonicalPurlIn(org.toString(), canonicalPurls)) {
			byKey.put(sc.getCanonicalPurl(), sc);
		}
		return byKey;
	}

	/** Terminal reason for purl types no vulnerability source can ever match. */
	static final String TERMINAL_REASON_UNMATCHABLE_PURL_TYPE = "UNMATCHABLE_PURL_TYPE";

	/**
	 * True for canonical purl types that are unmatchable BY CONSTRUCTION:
	 * {@code pkg:generic} has no upstream registry, so no vulnerability source
	 * (OSS Index / OSV / GHSA ecosystems, NVD-by-CPE) indexes it and BEAR has
	 * nothing to resolve it against. Filesystem-cataloguing scanners emit
	 * thousands of such per-file rows (pkg:generic/&lt;file&gt;?path=...); left
	 * matchable they clog the enrichment candidate window, gate fan-out
	 * coverage on components that can never yield a finding, and ship inert
	 * rows to Dependency-Track.
	 *
	 * <p>A CPE identity rescues the row: NVD matching works regardless of purl
	 * type, so a CPE-bearing generic component stays matchable.
	 */
	static boolean isUnmatchablePurlType(String canonicalPurl, List<ComponentIdentity> identities) {
		if (canonicalPurl == null || !canonicalPurl.startsWith("pkg:generic/")) return false;
		if (identities != null) {
			for (ComponentIdentity id : identities) {
				if (id != null && "cpe".equals(id.scheme())) return false;
			}
		}
		return true;
	}

	/**
	 * Same timestamp shape as the SQL writers of this field
	 * ({@code markEnrichmentTerminal}, V79: {@code to_char(now(),
	 * 'YYYY-MM-DD"T"HH24:MI:SSOF')} -> e.g. {@code 2026-08-12T21:20:43+00}):
	 * second precision, minimal offset. Nothing parses the value back, but two
	 * writers of one field should not disagree on its format.
	 */
	private static final java.time.format.DateTimeFormatter TERMINAL_TS_FORMAT =
			java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssx");

	/**
	 * Mint-time twin of the V79 backfill: mark an unmatchable-by-construction
	 * row enrichment-terminal BEFORE first save, so it never enters the
	 * matchable universe (candidate window, buckets, coverage gate) at all.
	 * Same flow_control shape as {@code markEnrichmentTerminal}.
	 */
	static void stampTerminalIfUnmatchablePurlType(SbomComponent sc) {
		if (sc.isEnrichmentTerminal()) return;
		if (!isUnmatchablePurlType(sc.getCanonicalPurl(), sc.getIdentities())) return;
		sc.setFlowControl(new SbomComponentFlowControl(
				ZonedDateTime.now().format(TERMINAL_TS_FORMAT),
				TERMINAL_REASON_UNMATCHABLE_PURL_TYPE));
	}

	/**
	 * True when an identity union just made an {@code UNMATCHABLE_PURL_TYPE}
	 * terminal row matchable again -- i.e. the merged identities now carry a
	 * CPE, so the mint/backfill criterion no longer holds. Scoped to that one
	 * reason: every other terminal reason describes an unrecoverable dead end
	 * (own BOM pulled unmatched / unpullable), which a new identity cannot fix.
	 */
	static boolean rescuesUnmatchableTerminal(SbomComponent sc, List<ComponentIdentity> mergedIds) {
		return sc.getFlowControl() != null
				&& TERMINAL_REASON_UNMATCHABLE_PURL_TYPE.equals(sc.getFlowControl().enrichmentTerminalReason())
				&& !isUnmatchablePurlType(sc.getCanonicalPurl(), mergedIds);
	}

	/**
	 * Assemble the flat {scheme,value} identity union for a canonical component:
	 * the canonical primary identity (its scheme inferred from the prefix) plus
	 * every distinct CPE. De-duped by {scheme,value}, insertion-ordered so the
	 * primary stays first. Synthesised backend-side for now; will be replaced by
	 * rebom's own identities array (see Rebom.ParsedBomComponent TODO).
	 */
	private static List<ComponentIdentity> buildIdentities(
			String canonicalPurl, java.util.Collection<String> cpes) {
		List<ComponentIdentity> out = new ArrayList<>();
		java.util.Set<String> seen = new java.util.HashSet<>();
		if (canonicalPurl != null && !canonicalPurl.isBlank()) {
			addIdentity(out, seen, schemeOf(canonicalPurl), canonicalPurl);
		}
		if (cpes != null) {
			for (String cpe : cpes) {
				if (cpe != null && !cpe.isBlank()) addIdentity(out, seen, "cpe", cpe);
			}
		}
		return out;
	}

	private static void addIdentity(List<ComponentIdentity> out,
			java.util.Set<String> seen, String scheme, String value) {
		String key = scheme + '\u0001' + value;
		if (!seen.add(key)) return;
		out.add(new ComponentIdentity(scheme, value));
	}

	/** Infer the identity scheme from a self-namespacing canonical identity. */
	private static String schemeOf(String canonical) {
		if (canonical.startsWith("pkg:")) return "purl";
		if (canonical.startsWith("cpe:")) return "cpe";
		if (canonical.startsWith("swid:")) return "swid";
		if (canonical.startsWith("swhid:")) return "swhid";
		if (canonical.startsWith("gitoid:")) return "omniborid";
		if (canonical.startsWith("cdx:")) return "cdx";
		return "purl";
	}

	/**
	 * Union {@code incoming} identity entries into {@code existing} (de-dupe by
	 * {scheme,value}), returning the merged list when it grew, or null when no
	 * new identity was added (so callers can skip a no-op write).
	 */
	private static List<ComponentIdentity> mergeIdentities(
			List<ComponentIdentity> existing, List<ComponentIdentity> incoming) {
		if (incoming == null || incoming.isEmpty()) return null;
		List<ComponentIdentity> merged = existing != null
				? new ArrayList<>(existing) : new ArrayList<>();
		java.util.Set<String> seen = new java.util.HashSet<>();
		for (ComponentIdentity e : merged) {
			seen.add(e.scheme() + '\u0001' + e.value());
		}
		boolean changed = false;
		for (ComponentIdentity e : incoming) {
			String key = e.scheme() + '\u0001' + e.value();
			if (seen.add(key)) { merged.add(e); changed = true; }
		}
		return changed ? merged : null;
	}

	/**
	 * Render the parents JSONB for one target component within one BOM:
	 * one entry per (source canonical, relationshipType). The
	 * declaringArtifacts wrapper from the prior per-release shape is gone
	 * — the row's {@code canonical_artifact_uuid} field IS the declaring
	 * artifact. Source canonical UUIDs are resolved from the canonical→uuid
	 * map; entries whose source can't be resolved are dropped.
	 */
	private List<Map<String, Object>> renderParents(
			Map<ParentKey, ParentEdge> edges,
			Map<String, UUID> canonicalToUuid) {
		if (edges == null || edges.isEmpty()) return new ArrayList<>();
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map.Entry<ParentKey, ParentEdge> e : edges.entrySet()) {
			UUID sourceUuid = canonicalToUuid.get(e.getKey().sourceCanonical);
			if (sourceUuid == null) continue;
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("sourceSbomComponentUuid", sourceUuid.toString());
			entry.put("sourceCanonicalPurl", e.getKey().sourceCanonical);
			entry.put("relationshipType", e.getKey().relationshipType);
			entry.put("sourceExactPurl", e.getValue().sourceFullPurl);
			entry.put("targetExactPurl", e.getValue().targetFullPurl);
			out.add(entry);
		}
		out.sort((a, b) -> {
			int bySource = String.valueOf(a.get("sourceCanonicalPurl"))
					.compareTo(String.valueOf(b.get("sourceCanonicalPurl")));
			if (bySource != 0) return bySource;
			return String.valueOf(a.get("relationshipType"))
					.compareTo(String.valueOf(b.get("relationshipType")));
		});
		return out;
	}

	private static String relationshipType(ParsedBomDependency pd) {
		String raw = pd.relationshipType();
		if (raw == null || raw.isBlank()) return "DEPENDS_ON";
		return raw.toUpperCase();
	}

	// ===================================================================
	// Aggregation buckets (per artifact)
	// ===================================================================

	private static final class ComponentAggregation {
		final ParsedBomComponent sample;
		boolean isRoot;
		private String exactPurl;
		// Union of distinct CPE coordinates seen for this canonical across the
		// BOM's components (NVD aliases / divergent assertions). Insertion-ordered
		// so the first-seen CPE stays the primary on the synthetic component.
		final java.util.LinkedHashSet<String> cpes = new java.util.LinkedHashSet<>();
		// First non-empty declared licenses (exact CycloneDX shape), carried
		// transiently for re-emission to Dependency-Track.
		private List<Map<String, Object>> licenses;

		ComponentAggregation(ParsedBomComponent sample) {
			this.sample = sample;
			this.isRoot = Boolean.TRUE.equals(sample.isRoot());
			mergeSample(sample);
		}

		void mergeSample(ParsedBomComponent other) {
			if (Boolean.TRUE.equals(other.isRoot())) this.isRoot = true;
			if (other.cpe() != null && !other.cpe().isBlank()) this.cpes.add(other.cpe());
			if ((this.licenses == null || this.licenses.isEmpty())
					&& other.licenses() != null && !other.licenses().isEmpty()) {
				this.licenses = other.licenses();
			}
		}

		void setExactPurl(String purl) {
			if (this.exactPurl == null || purl != null) this.exactPurl = purl;
		}

		String getExactPurl() { return exactPurl; }

		List<Map<String, Object>> getLicenses() { return licenses; }
	}

	private record ParentKey(String sourceCanonical, String relationshipType) {}

	private record ParentEdge(String sourceFullPurl, String targetFullPurl) {}

	/**
	 * Manufacturer (MANUAL) attestation of a component's support level and milestone dates.
	 * The only public write path; SUPPLIER / ENRICHED writers in later slices call
	 * {@link #applySupport} with their own source so they cannot drift on the merge, save
	 * and audit semantics. Runs in one tx.
	 *
	 * @param assertedBy the authenticated user making the attestation
	 *
	 * <p>Writes a null batch id: a single-component attestation is not a sweep, and recording
	 * a batch of one would destroy the distinction the column exists to draw.
	 */
	@Transactional
	public SbomComponentSupport setSbomComponentSupport(UUID sbomComponentUuid,
			SupportAttestationRequest request, UUID assertedBy) {
		return applySupport(sbomComponentUuid, request, SupportSource.MANUAL, assertedBy, null, null, null);
	}

	/**
	 * The overlay rule pass's support write (FDAW-20 3.9 item 3): {@link #applySupport} with
	 * {@link SupportSource#RULE}, no asserter, no batch and no bulk act, so the support audit row is written as
	 * for every write and the {@code support:} fingerprint line and its count term move with it. Called inside
	 * the pass's page transaction, for a rule-owned row only ({@code SupportData.ruleOwned}); the stored
	 * {@code SupportData.rule} is {@code rule}.
	 */
	@Transactional
	public SbomComponentSupport setSbomComponentSupportByRule(UUID sbomComponentUuid,
			SupportAttestationRequest request, OverlayRuleRef rule) {
		return applySupport(sbomComponentUuid, request, SupportSource.RULE, null, null, null, rule);
	}

	/** How many times a single attestation write is retried against a concurrent writer. */
	private static final int SINGLE_WRITE_ATTEMPTS = 3;

	/**
	 * One attestation write, retried against a concurrent write to the SAME component.
	 *
	 * <p>THE RETRY LIVES HERE, not in the datafetcher, because a retry that does not reset the
	 * persistence context is decorative -- and the caller has no EntityManager to reset it
	 * with. The reasoning is the one already written out for the bulk loop below: with
	 * open-in-view on (Boot default; nothing here disables it) a non-transactional
	 * EntityManager is bound to the request thread and JpaTransactionManager.doBegin reuses
	 * the bound holder, so every attempt shares ONE persistence context. JPA requires an
	 * EntityManager to be discarded after a failed flush, so without the clear below, attempt
	 * 1 poisons the context and attempts 2 and 3 fail identically. The loop retried three
	 * times and could only ever produce the same failure.
	 *
	 * <p>Not reachable from the test suite, for the same reason as the bulk path: tests are
	 * not web requests, so no open-in-view holder is bound and REQUIRES_NEW genuinely does
	 * give a fresh EntityManager per attempt. No harness can demonstrate it, which is why this
	 * was settled by reading the transaction plumbing rather than by building one
	 * (t20260907-044617-29802).
	 *
	 * <p>REQUIRES_NEW on the isolated write is what makes each attempt its own transaction;
	 * the clear is what makes each attempt see fresh state. The clear also protects the
	 * caller's post-write RE-READ: that read goes through the same OSIV-bound EntityManager,
	 * so without it the caller can be handed a stale managed instance from the poisoned
	 * context rather than what the winning attempt actually committed. REQUIRES_NEW alone does
	 * not cover that -- it scopes the transaction, not the context the caller reads through.
	 *
	 * @throws RelizaException when every attempt loses the race
	 */
	public SbomComponentSupport setSbomComponentSupportWithRetry(UUID sbomComponentUuid,
			SupportAttestationRequest request, UUID assertedBy) throws RelizaException {
		OptimisticLockingFailureException last = null;
		for (int attempt = 0; attempt < SINGLE_WRITE_ATTEMPTS; attempt++) {
			try {
				return self.setSbomComponentSupportIsolated(sbomComponentUuid, request, assertedBy, null);
			} catch (OptimisticLockingFailureException ole) {
				last = ole;
				// Discard the poisoned context before looking again, or the next attempt
				// re-fails on the last one's flush rather than on fresh state.
				entityManager.clear();
			}
		}
		// LOGGED, with the last cause. Three consecutive failures used to produce no output at
		// all and a RelizaException carrying nothing -- and isConcurrentFirstAttestation
		// classifies by CONSTRAINT NAME, so a misclassification here would be undiagnosable
		// from the outside. The bulk path logs its failures; so does this.
		log.warn("Attestation write for sbom component {} lost {} consecutive races: {}",
				sbomComponentUuid, SINGLE_WRITE_ATTEMPTS,
				null == last ? "unknown" : last.getMessage(), last);
		throw new RelizaException("concurrent update in progress, please retry");
	}

	/**
	 * Shared write core for every support provenance. Loads the component's current
	 * attestation (if any), MERGES the staged milestone dates onto it, validates the
	 * ordering across the EFFECTIVE dates -- the value staged this call where supplied, else
	 * whatever is already stored for a milestone this call does not touch -- and appends the
	 * whole after-image to the audit history. A partial edit can therefore never leave an
	 * incoherent combination on record.
	 *
	 * <p>The attestation lives in its own row, so a concurrent BOM reconcile CANNOT conflict
	 * with it: reconcile only ever touches {@code sbom_components}. The optimistic-lock retry
	 * that the caller still performs now guards one thing only -- two attestation writes to
	 * the SAME component racing each other.
	 *
	 * <p>Runs in the caller's tx.
	 *
	 * @param batchId the sweep this write belongs to, or null when it is not part of one. Only
	 *        reaches the audit row; it is never part of the attestation itself, so it cannot
	 *        appear in an exported BOM.
	 * @param bulkAct the server-minted {@code support_bulk_acts.uuid} of the bulk call this write
	 *        belongs to, null for a single write (FDAW-14 3.2 item 5). Unlike {@code batchId} it goes
	 *        into the payload: {@code SupportData.bulkAct} when the call carried a level,
	 *        {@code JustifiedUnknown.bulkAct} when it carried the unknown. Never emitted; a
	 *        client-supplied id never reaches it.
	 * @param rule the SUPPORT rule and version a RULE write comes from (FDAW-20 3.9 item 3), null for every
	 *        other source. Stored as {@code SupportData.rule} when {@code source} is RULE; a write that keeps
	 *        the level claim keeps the stored one; any other write drops it.
	 */
	private SbomComponentSupport applySupport(UUID sbomComponentUuid,
			SupportAttestationRequest unboundedRequest, SupportSource source, UUID assertedBy,
			UUID batchId, UUID bulkAct, OverlayRuleRef rule) {
		// Bounds first, before any read: the stored-result invariant of FDAW-14 3.2 item 1, so a caller
		// that is not the resolver is bounded too. The bound keeps presence: "" stays the clear signal.
		SupportAttestationRequest request = SupportTextBounds.bounded(unboundedRequest);
		validateEndOfSupportUnknown(request);
		SbomComponent sc = sbomComponentRepository.findById(sbomComponentUuid)
				.orElseThrow(() -> new IllegalArgumentException(
						"sbom component not found: " + sbomComponentUuid));

		SbomComponentSupport row = sbomComponentSupportRepository
				.findBySbomComponentUuid(sbomComponentUuid)
				.orElseGet(() -> {
					SbomComponentSupport fresh = new SbomComponentSupport();
					fresh.setSbomComponentUuid(sbomComponentUuid);
					fresh.setOrg(sc.getOrg());
					return fresh;
				});
		SupportData existing = row.getSupportData();

		// A FRESH row must carry at least one substantive fact. Without this, an entirely
		// empty request creates an attestation -- assessmentSource=MANUAL, assessedAt=now --
		// which counts toward coverage and which the injector exports as an assessedAt
		// disclosure. A caller who sent nothing would have a record asserting a human
		// assessed the component. That is the same conjured assessment the
		// cannot-clear-an-unset-milestone guard prevents, reached through another door.
		//
		// JUSTIFICATION ALONE IS SUFFICIENT AND MUST STAY SO. "I looked, upstream publishes
		// nothing" is the case this whole storage shape exists for, and the tempting
		// shorthand -- require a level or a date -- rejects exactly it. The paired test
		// asserts BOTH directions for that reason.
		//
		// Scoped to fresh rows only: a partial write against an EXISTING attestation is the
		// PATCH contract and must keep working with any subset of fields, including none.
		//
		// A justified unknown alone is that something too (FDAW-14 3.2 item 6): "I looked, upstream
		// commits to no end of support" is an assessment of the row.
		if (null == existing
				&& null == request.levelOfSupport()
				&& null == request.endOfGuaranteedSupportDate()
				&& null == request.endOfSupportDate()
				&& null == request.endOfLifeDate()
				&& (null == request.justification() || request.justification().isBlank())
				&& null == request.endOfSupportUnknown()) {
			throw new IllegalArgumentException(
					"a first attestation must record something: supply a levelOfSupport, a"
							+ " milestone date, a justification, or a justified unknown");
		}
		Map<SupportMilestoneType, SupportMilestoneFact> existingByType =
				existing == null ? Map.of() : existing.milestones();
		// A stored end-of-support DATE is never silently superseded by a justified unknown (FDAW-14 3.2
		// item 2): the same request must remove the milestone, with the reason a removal needs.
		if (null != request.endOfSupportUnknown()
				&& existingByType.containsKey(SupportMilestoneType.END_OF_SUPPORT)
				&& !request.clearMilestones().contains(SupportMilestoneType.END_OF_SUPPORT)) {
			throw new IllegalArgumentException(END_OF_SUPPORT_DATE_OR_UNKNOWN);
		}

		Map<SupportMilestoneType, LocalDate> staged = new EnumMap<>(SupportMilestoneType.class);
		if (request.endOfGuaranteedSupportDate() != null) {
			staged.put(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT, request.endOfGuaranteedSupportDate());
		}
		if (request.endOfSupportDate() != null) {
			staged.put(SupportMilestoneType.END_OF_SUPPORT, request.endOfSupportDate());
		}
		if (request.endOfLifeDate() != null) {
			staged.put(SupportMilestoneType.END_OF_LIFE, request.endOfLifeDate());
		}
		// A CHANGED level must not INHERIT the previous claim's basis. Scoped to exactly that:
		// only when a level already exists, changes, and a basis is on the row that would
		// otherwise carry over. A FIRST attestation needs no such guard -- there is nothing to
		// inherit -- and requiring one there would be over-strict for a positive claim, which
		// FDA asks no basis for.
		//
		// A justification is the basis for one specific claim, so a changed claim invalidates
		// it. Gating this on the NEW level needing a justification was not enough: flipping
		// ABANDONED -> ACTIVELY_MAINTAINED skipped both checks, the old text survived by
		// supplied-wins merge, and the served BOM then carried "actively maintained" next to
		// "upstream archived the repository". This PR is what made that visible -- before it,
		// the field never left the database.
		boolean levelChanges = null != request.levelOfSupport() && null != existing
				&& request.levelOfSupport() != existing.levelOfSupport();
		boolean wouldInheritABasis = null != existing && null != existing.justification()
				&& !existing.justification().isBlank();
		if (levelChanges && wouldInheritABasis && null == request.justification()) {
			throw new IllegalArgumentException(
					"changing levelOfSupport to " + request.levelOfSupport()
							+ " requires a justification, or an empty one to clear the previous"
							+ " basis: a basis belongs to the claim it was written for");
		}
		if (!request.clearMilestones().isEmpty()
				&& (null == request.reason() || request.reason().isBlank())) {
			// The audit keeps after-images only, so "milestone X was removed" is recoverable
			// only by diffing consecutive rows -- and nothing there says WHY. Requiring the
			// reason at the point of removal is what makes a deletion from a regulatory
			// record attributable rather than merely traceable.
			//
			// It goes on the AUDIT ROW, not into support_data.justification. Those are
			// different facts, and an earlier revision conflated them: the removal note
			// overwrote the basis for any negative level attestation on the same row, which
			// PR 3 is about to start exporting.
			throw new IllegalArgumentException(
					"reason is required when clearing a milestone");
		}
		// Setting and clearing the same milestone in one call is a caller bug, not something
		// to resolve by precedence -- silently honouring one of them writes a regulatory fact
		// the caller did not unambiguously ask for. Clearing something that is not set is
		// rejected for a sharper reason: it would take the fresh-row branch below and CREATE
		// an attestation, stamping assessmentSource=MANUAL and assessedAt=now, which then
		// counts toward coverage and exports as "a human looked" -- an assessment conjured
		// out of a deletion nobody could have performed.
		for (SupportMilestoneType clear : request.clearMilestones()) {
			if (staged.containsKey(clear)) {
				throw new IllegalArgumentException(
						"cannot set and clear the same milestone in one call: " + clear);
			}
			if (!existingByType.containsKey(clear)) {
				throw new IllegalArgumentException(
						"cannot clear a milestone that is not set: " + clear);
			}
		}

		// Validate against the dates that will actually be STORED -- staged where supplied,
		// existing where untouched, and absent where cleared. Validating before the clears
		// were applied would let a bad date block its own removal.
		Map<SupportMilestoneType, SupportMilestoneFact> effectiveExisting =
				new EnumMap<>(SupportMilestoneType.class);
		effectiveExisting.putAll(existingByType);
		effectiveExisting.keySet().removeAll(request.clearMilestones());
		validateSupportOrdering(
				effectiveDate(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT, staged, effectiveExisting),
				effectiveDate(SupportMilestoneType.END_OF_SUPPORT, staged, effectiveExisting));

		ZonedDateTime now = ZonedDateTime.now();
		// CALLER-SUPPLIED assessment instant. "I read the vendor advisory on 12 August and
		// recorded it on 30 August" has to be expressible: forcing these equal makes ALCOA
		// Contemporaneous unsatisfiable. The system's own record time is the audit row's
		// assertedDate, written below from `now`.
		//
		// assessedAt DATES THE LEVEL-OF-SUPPORT CLAIM, so it is PRESERVED unless the caller
		// either supplies one or re-asserts the level. An earlier revision re-stamped it on
		// every write while preserving the level itself, so editing an unrelated date silently
		// moved a months-old "abandoned" attestation to today -- a claim nobody re-assessed,
		// now carrying a fresh date. A falsely dated claim is worse than an undated one: P2's
		// whole staleness answer is that a reviewer can judge a claim's age, which requires
		// the date to be true. Per-milestone lastAssessed is a different fact and DOES move,
		// because a staged date genuinely was assessed on this call.
		// TWO DIFFERENT INSTANTS. Conflating them is what this fix is about.
		//
		// thisAssessment: when THIS call's assessment happened. Every milestone staged by
		// this call gets it, because a date supplied now genuinely was assessed now.
		// Passing the preserved record-level value here instead would stamp a brand-new
		// milestone with a months-old assessment date -- asserting a human assessed a fact
		// before that fact existed, which is the same fabrication as a re-stamped level.
		String thisAssessment = utcInstant(null != request.assessedAt() ? request.assessedAt() : now);
		//
		// assessedAt: when the LEVEL-OF-SUPPORT claim was assessed. Preserved only while
		// there IS a level and this call does not re-assert it. On a row with no level the
		// field dates the assessment generally -- and the injector now publishes it as a
		// standalone disclosure -- so freezing it there would publish a stale date forever.
		//
		// AN UNKNOWN-ONLY WRITE NEVER RE-DATES OR RE-ATTRIBUTES THE LEVEL (FDAW-14 3.2 item 8). When the
		// request's only fact is the end-of-support justified unknown and the stored row holds a level,
		// the level claim -- levelOfSupport, assessedAt, assertedBy, assessmentSource -- stays as its
		// asserter left it, even when the request carries an assessedAt: that instant dates the unknown
		// (thisAssessment) and nothing else, and the caller is named on the unknown and on the audit row
		// only. Otherwise an end-of-support sweep by one user over up to 1000 rows another user attested
		// would name the sweeper as attester of every level in the addendum and the SBOM declarations.
		//
		// A PERSON'S WRITE THAT LEAVES THE LEVEL CLAIM ON A ROW A RULE WROTE KEEPS IT THE RULE'S (FDAW-20 3.9
		// item 7): a date-only or note-only write carries no level, justification, party or state, so the level
		// claim stays as the rule wrote it (source RULE, no asserter, its assessedAt and rule ref), and the
		// person is named on their own part only: the staged milestone, the unknown and the audit row. Such a
		// row is then not rule-owned (SupportData.ruleOwned), so the pass leaves it.
		boolean keepsLevelClaim = null != existing && null != existing.levelOfSupport()
				&& (request.isUnknownOnly()
						|| (SupportSource.RULE == existing.assessmentSource() && request.leavesLevelClaim()));
		String assessedAt;
		if (keepsLevelClaim && null != existing.assessedAt()) {
			assessedAt = existing.assessedAt();
		} else if (null != request.assessedAt()
				|| null == existing || null == existing.assessedAt()
				|| null == existing.levelOfSupport() || null != request.levelOfSupport()) {
			assessedAt = thisAssessment;
		} else {
			assessedAt = existing.assessedAt();
		}

		Map<SupportMilestoneType, SupportMilestoneFact> merged =
				new EnumMap<>(SupportMilestoneType.class);
		merged.putAll(existingByType);
		merged.keySet().removeAll(request.clearMilestones());
		for (Map.Entry<SupportMilestoneType, LocalDate> entry : staged.entrySet()) {
			// Omitted notes leave the existing note in place, like every other omitted
			// field. Correcting a date must not silently delete the text that justified
			// it -- that text is often the only evidence of what the assessor checked.
			SupportMilestoneFact prior = existingByType.get(entry.getKey());
			String notes = request.supportNotes() != null ? request.supportNotes()
					: (prior == null ? null : prior.notes());
			merged.put(entry.getKey(), new SupportMilestoneFact(
					entry.getValue().toString(), source, thisAssessment, assertedBy, notes));
		}

		SupportData data = new SupportData(
				request.levelOfSupport() != null || existing == null
						? request.levelOfSupport() : existing.levelOfSupport(),
				// STATE IS PRESERVED, NOT DEFAULTED, when the caller omits it -- same rule
				// as every other field here. Hard-defaulting to ATTESTED meant any later
				// partial write (correcting a date, a future SUPPLIER/ENRICHED writer)
				// silently un-retracted a WITHDRAWN attestation and republished a claim
				// the manufacturer had taken back into every exported BOM.
				request.state() != null ? request.state()
						: (existing == null ? SupportState.ATTESTED : existing.state()),
				request.party() != null || existing == null ? request.party() : existing.party(),
				// NOTE for whoever adds the next non-MANUAL writer: this overwrites the
				// record-level assessment source unconditionally. An ENRICHED touch on a
				// human-attested "nothing published" row would erase the only evidence a
				// human attested it, and drop it out of countAttestedNonRootByOrg. Decide
				// the precedence rule there. RULE (FDAW-20 3.9) is the first non-MANUAL
				// writer; its precedence is that the pass writes only rule-owned rows
				// (SupportData.ruleOwned, 3.9 item 4), so it never overwrites a person's row, and
				// a person's write that leaves the level claim keeps it the rule's (item 7). The
				// exception to the overwrite is keepsLevelClaim, above: such a write keeps the
				// stored source and asserter of a level.
				keepsLevelClaim ? existing.assessmentSource() : source,
				assessedAt,
				keepsLevelClaim ? existing.assertedBy() : assertedBy,
				// justification is the level-of-support basis ONLY. A milestone removal's
				// reason goes on the audit row, so a clear can no longer overwrite it.
				// Supplied-wins, with blank normalised to null so an explicit clear does not
				// store whitespace that would later read as a basis.
				request.justification() != null || existing == null
						? blankToNull(request.justification()) : existing.justification(),
				merged,
				mergedUnknowns(existing, request, bulkAct, assertedBy, thisAssessment),
				// The bulk label of the LEVEL: set by the call that carried a level, kept otherwise; a
				// single re-assessment of the level is no longer a bulk claim.
				null != request.levelOfSupport() ? bulkAct : (null == existing ? null : existing.bulkAct()),
				// The rule that wrote the level claim (FDAW-20 3.9 item 3): this write's when a rule made it,
				// the stored one while the claim is kept, none once a person takes the level over.
				SupportSource.RULE == source ? rule : (keepsLevelClaim ? existing.rule() : null));

		// INVARIANT ON THE STORED RESULT, not on the request. A negative claim about a named
		// third party's project must carry its basis: that is the substantiation record, the
		// per-component corroboration of the 7f narrative, and the only thing separating a
		// considered judgement from "no commits lately". FDA defines neither term.
		//
		// Checking the REQUEST was not enough, and failed in the direction that matters. A
		// partial write omitting levelOfSupport but sending justification:"" passed the
		// request check, then the merge rule (supplied-wins) blanked the stored justification
		// on an ABANDONED row -- leaving exactly the unsupported negative claim the rule
		// exists to prevent. Validate what will actually be persisted.
		if (null != data.levelOfSupport() && data.levelOfSupport().requiresJustification()
				&& (null == data.justification() || data.justification().isBlank())) {
			throw new IllegalArgumentException(
					"justification is required for levelOfSupport " + data.levelOfSupport());
		}
		// FDAW-161 3.4 item 2, also on the stored result: a bulk write that would leave the component saying actively
		// maintained with the end-of-support reason community project (one half from this act, the other already
		// stored) fails this component only. A person's single write saves it (readiness flags it); a rule's write
		// is planned around it before any write (SupportRulePlan), so it is never refused here.
		if (null != bulkAct && SupportClaimConflict.contradicts(data)) {
			throw new IllegalArgumentException(SupportClaimConflict.BULK_ROW_REFUSED);
		}

		row.setCanonicalPurl(sc.getCanonicalPurl());
		row.setSupportData(data);
		row.setLastUpdatedDate(now);
		SbomComponentSupport saved = sbomComponentSupportRepository.save(row);
		// Flush now so a concurrent write's conflict surfaces here rather than at commit.
		// TWO different conflicts are possible and both must reach the caller's retry as
		// the SAME type, because the caller cannot sensibly distinguish them:
		//
		//   * UPDATE of an existing attestation -> @Version optimistic lock failure. A
		//     mid-@Service flush throws the untranslated jakarta OptimisticLockException.
		//   * INSERT of the FIRST attestation for a component, raced by another writer ->
		//     @Version cannot help (there is no prior row); both callers take the
		//     orElseGet branch above and insert with distinct random PKs, and the
		//     sbom_component_support_component_unique constraint rejects the loser.
		//
		// The second case used to escape as a raw Hibernate ConstraintViolationException:
		// Spring's exception translation does not run here because the flush is on the
		// directly-injected EntityManager rather than a repository proxy. Two users filing
		// the first attestation on one component at the same time saw a raw database error.
		try {
			entityManager.flush();
		} catch (OptimisticLockException ole) {
			throw new ObjectOptimisticLockingFailureException(
					SbomComponentSupport.class, sbomComponentUuid, ole);
		} catch (PersistenceException pe) {
			if (isConcurrentFirstAttestation(pe)) {
				throw new ObjectOptimisticLockingFailureException(
						SbomComponentSupport.class, sbomComponentUuid, pe);
			}
			throw pe;
		}
		writeSupportAudit(saved, assertedBy, now, request.reason(), batchId);
		return saved;
	}

	/**
	 * Is this flush failure a lost race to insert the FIRST attestation for a component,
	 * as opposed to any other integrity violation? Matched on the named constraint rather
	 * than on the exception type alone, because a flush covers the whole persistence
	 * context: with open-in-view the caller may have other pending work, and treating an
	 * unrelated violation as retryable would silently retry something that can never
	 * succeed.
	 */
	private static boolean isConcurrentFirstAttestation(Throwable t) {
		for (Throwable c = t; c != null; c = c.getCause()) {
			if (c instanceof ConstraintViolationException cve
					&& null != cve.getConstraintName()
					&& cve.getConstraintName().contains("sbom_component_support_component_unique")) {
				return true;
			}
			if (c.getCause() == c) break;
		}
		return false;
	}

	private static String blankToNull(String value) {
		return (null == value || value.isBlank()) ? null : value;
	}

	static final String END_OF_SUPPORT_DATE_OR_UNKNOWN =
			"end of support: give the date or the justified unknown, not both";

	/**
	 * The end-of-support justified unknown's request rules that need no read (FDAW-14 3.2 items 1, 2,
	 * 4): an accepted code, OTHER with a text, never beside a date, and a clear with a reason. The text
	 * is already bounded. The setSbomComponentSupport resolver calls it too, before any read, so a bad
	 * request is a BAD_REQUEST and reads nothing (FDAW-183).
	 */
	public static void validateEndOfSupportUnknown(SupportAttestationRequest request) {
		JustifiedUnknownInput unknown = request.endOfSupportUnknown();
		if (null != unknown) {
			JustifiedUnknownField.END_OF_SUPPORT.validate(unknown.code(), unknown.text());
			if (null != request.endOfSupportDate()) throw new IllegalArgumentException(END_OF_SUPPORT_DATE_OR_UNKNOWN);
			if (request.clearEndOfSupportUnknown()) {
				throw new IllegalArgumentException("justified unknown: cannot set and clear it in one call");
			}
		}
		if (request.clearEndOfSupportUnknown() && (null == request.reason() || request.reason().isBlank())) {
			throw new IllegalArgumentException("justified unknown: clearing it needs a reason");
		}
	}

	/**
	 * The stored unknowns after this write: an explicit clear removes the end-of-support unknown, a
	 * date set in this write supersedes it (the fact wins, FDAW-14 3.2 item 3; the previous audit row
	 * keeps it), and a supplied one replaces it, dated {@code thisAssessment} and naming the caller and
	 * the call's bulk act.
	 */
	private static Map<JustifiedUnknownField, JustifiedUnknown> mergedUnknowns(SupportData existing,
			SupportAttestationRequest request, UUID bulkAct, UUID assertedBy, String thisAssessment) {
		Map<JustifiedUnknownField, JustifiedUnknown> unknowns = new EnumMap<>(JustifiedUnknownField.class);
		if (null != existing) unknowns.putAll(existing.unknowns());
		if (request.clearEndOfSupportUnknown() || null != request.endOfSupportDate()) {
			unknowns.remove(JustifiedUnknownField.END_OF_SUPPORT);
		}
		JustifiedUnknownInput in = request.endOfSupportUnknown();
		if (null != in) {
			unknowns.put(JustifiedUnknownField.END_OF_SUPPORT,
					new JustifiedUnknown(in.code(), in.text(), bulkAct, assertedBy, thisAssessment));
		}
		return unknowns;
	}

	/**
	 * UUIDs as one comma-joined parameter for the {@code = ANY(string_to_array(...))} queries.
	 * See those queries for why an {@code IN} list is not used: it binds one parameter per
	 * element against a 65,535 protocol cap that a large release reaches.
	 */
	/**
	 * Public because the uuid[] cast convention now has more than one caller, and a second
	 * open-coded copy of the join is a silent must-stay-in-step pair with the SQL that parses
	 * it. See the array-bound queries in SbomComponentSupportRepository for why the ids
	 * travel as one parameter.
	 */
	public static String joinUuids(Collection<UUID> uuids) {
		return uuids.stream().map(UUID::toString).collect(Collectors.joining(","));
	}

	/** RFC-3339 UTC instant. Never ZonedDateTime.toString(), which leaks a zone id. */
	private static String utcInstant(ZonedDateTime zdt) {
		return zdt.toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
	}

	private static LocalDate effectiveDate(SupportMilestoneType type,
			Map<SupportMilestoneType, LocalDate> staged,
			Map<SupportMilestoneType, SupportMilestoneFact> existing) {
		if (staged.containsKey(type)) {
			return staged.get(type);
		}
		SupportMilestoneFact f = existing.get(type);
		return f == null ? null : f.dateValue();
	}

	/**
	 * EOGS &lt;= EOS, nulls skipped -- across the EFFECTIVE dates.
	 *
	 * <p><b>END-OF-LIFE IS NOT ORDERED AGAINST EITHER</b> (operator decision D5,
	 * 2026-09-03). CycloneDX defines end-of-life as END OF SALE, which routinely precedes
	 * end of support by years, so the old EOS &lt;= EOL rule was not merely unnecessary --
	 * it REJECTED conformant data. A supplier BOM whose milestones follow the published
	 * CycloneDX definitions was refused on ingest, and the SUPPLIER writer slice calls this
	 * same path, so the guard would have blocked it outright.
	 */
	private static void validateSupportOrdering(LocalDate eogs, LocalDate eos) {
		if (eogs != null && eos != null && eogs.isAfter(eos)) {
			throw new IllegalArgumentException("endOfGuaranteedSupportDate must not be after endOfSupportDate");
		}
	}

	/** What {@link #copySupportForRelink} did. */
	enum RelinkSupportCopyResult { COPIED, TARGET_CHANGED, ORGANISATION_MISMATCH }

	/** The answer of {@link #copySupportForRelink}: the result and, when it wrote, the target row's revision. */
	record RelinkSupportCopy(RelinkSupportCopyResult result, Integer targetRevision) {}

	/**
	 * The support copy write of a canonical re-link (FDAW-266 3.1 item 4, built as FDAW-275): server-only, called
	 * only by {@code CanonicalRelinkService} (the repoint, the re-check and the one-off run) inside their
	 * transaction; no GraphQL path reaches it. {@code org} is the relink row's organisation.
	 *
	 * <p>Writes nothing and answers {@link RelinkSupportCopyResult#ORGANISATION_MISMATCH} (one WARN) when the
	 * source's, the target's and {@code org} are not all equal, or when the target's support row, read by its unique
	 * key, is of another organisation. Writes nothing and answers {@link RelinkSupportCopyResult#TARGET_CHANGED}
	 * when the target's row is not absent ({@code expectedTargetRevision} null) or not at that revision.
	 * Otherwise stores {@code source.getSupportData()} unchanged on the target's row (asserters, dates, bulk acts and
	 * the rule ref are the source's; the row's revision is the target row's own), flushes with the conflict
	 * translation of {@link #applySupport} and writes one support audit row with no asserter and no batch.
	 *
	 * <p>It skips the request path's validation: the source is a stored row that was valid when written, and the
	 * copy restates it on the identity it was about.
	 */
	RelinkSupportCopy copySupportForRelink(UUID org, SbomComponentSupport source, SbomComponent target,
			Integer expectedTargetRevision, String reason) {
		if (!org.equals(source.getOrg()) || !org.equals(target.getOrg())) {
			log.warn("canonical re-link: support copy refused, organisation mismatch: source row of org {} on row {},"
					+ " target row {} of org {}, relink org {}", source.getOrg(), source.getSbomComponentUuid(),
					target.getUuid(), target.getOrg(), org);
			return new RelinkSupportCopy(RelinkSupportCopyResult.ORGANISATION_MISMATCH, null);
		}
		Optional<SbomComponentSupport> existing = sbomComponentSupportRepository.findBySbomComponentUuid(target.getUuid());
		if (existing.isPresent() && !org.equals(existing.get().getOrg())) {
			log.warn("canonical re-link: support row of org {} on row {}, relink org {}", existing.get().getOrg(),
					target.getUuid(), org);
			return new RelinkSupportCopy(RelinkSupportCopyResult.ORGANISATION_MISMATCH, null);
		}
		boolean asExpected = null == expectedTargetRevision ? existing.isEmpty()
				: existing.isPresent() && existing.get().getRevision() == expectedTargetRevision;
		if (!asExpected) return new RelinkSupportCopy(RelinkSupportCopyResult.TARGET_CHANGED, null);
		SbomComponentSupport row = existing.orElseGet(() -> {
			SbomComponentSupport fresh = new SbomComponentSupport();
			fresh.setSbomComponentUuid(target.getUuid());
			fresh.setOrg(target.getOrg());
			return fresh;
		});
		ZonedDateTime now = ZonedDateTime.now();
		row.setCanonicalPurl(target.getCanonicalPurl());
		row.setSupportData(source.getSupportData());
		row.setLastUpdatedDate(now);
		SbomComponentSupport saved = sbomComponentSupportRepository.save(row);
		try {
			entityManager.flush();
		} catch (OptimisticLockException ole) {
			throw new ObjectOptimisticLockingFailureException(SbomComponentSupport.class, target.getUuid(), ole);
		} catch (PersistenceException pe) {
			if (isConcurrentFirstAttestation(pe)) {
				throw new ObjectOptimisticLockingFailureException(SbomComponentSupport.class, target.getUuid(), pe);
			}
			throw pe;
		}
		writeSupportAudit(saved, null, now, reason, null);
		return new RelinkSupportCopy(RelinkSupportCopyResult.COPIED, saved.getRevision());
	}

	/**
	 * Append the whole after-image to the history table. {@code assertedDate} is the SYSTEM's
	 * record of when this write happened, deliberately distinct from
	 * {@code supportData.assessedAt} (when the human assessed). {@code reason} is why the
	 * write happened, deliberately distinct from {@code supportData.justification} (the basis
	 * for the level-of-support claim) -- see {@link SupportAttestationRequest}.
	 * {@code batchId} correlates the rows of one sweep and is null for a single-component
	 * write. All three are audit-only: none reaches {@code support_data}, which is the
	 * after-image an export ships.
	 */
	private void writeSupportAudit(SbomComponentSupport row, UUID assertedBy,
			ZonedDateTime assertedDate, String reason, UUID batchId) {
		SbomComponentSupportAudit audit = new SbomComponentSupportAudit();
		audit.setSbomComponentUuid(row.getSbomComponentUuid());
		audit.setOrg(row.getOrg());
		audit.setSupportRevision(row.getRevision());
		audit.setSupportData(row.getSupportData());
		audit.setAssertedBy(assertedBy);
		audit.setAssertedDate(assertedDate);
		audit.setReason(reason);
		audit.setBatchId(batchId);
		sbomComponentSupportAuditRepository.save(audit);
	}

	/**
	 * Support-disclosure coverage for an org: how many non-root components carry a
	 * support attestation, of the total. A mostly-unattested export is an
	 * incomplete disclosure, so this feeds a pre-submission readiness signal.
	 */
	public SupportCoverage getSupportCoverage(UUID orgUuid) {
		return getSupportCoverage(orgUuid, null);
	}

	/**
	 * Support-disclosure coverage, org-wide when {@code releaseUuid} is null and scoped to one
	 * release's components when it is not. Both scopes are intended and both have a consumer:
	 * org-wide is the readiness dashboard; release-scoped is what the export gauge needs,
	 * because the number has to describe the BOM actually being served.
	 *
	 * <p>The release scope resolves its component set through
	 * {@link #findReleaseComponentUuids}, the SAME path {@code listReleaseSbomComponents}
	 * walks -- including the PRODUCT dependency unwind. Deriving it any other way would let
	 * the gauge disagree with the component list directly beneath it, which is the in-step
	 * failure this feature has already hit twice by other routes.
	 *
	 * <p>An empty release yields 0/0 rather than falling back to org scope: a release with no
	 * components has no coverage to report, and answering with the org's number would be
	 * confidently wrong.
	 */
	public SupportCoverage getSupportCoverage(UUID orgUuid, UUID releaseUuid) {
		if (null == releaseUuid) {
			long total = sbomComponentRepository.countNonRootByOrg(orgUuid.toString());
			long attested = sbomComponentSupportRepository.countAttestedNonRootByOrg(
					orgUuid.toString(),
					names(LevelOfSupport.values()), names(SupportParty.values()),
					names(SupportState.values()), names(SupportSource.values()),
					names(SupportMilestoneType.values()));
			return new SupportCoverage(total, attested);
		}
		Set<UUID> componentUuids = findReleaseComponentUuids(releaseUuid);
		if (componentUuids.isEmpty()) return new SupportCoverage(0, 0);
		// Joined into ONE parameter rather than an IN list: a PRODUCT unwind over a large
		// release can reach thousands of components, and the Postgres JDBC protocol caps a
		// statement at 65,535 bound parameters. Safe as text because these are UUIDs.
		String ids = joinUuids(componentUuids);
		long total = sbomComponentRepository.countNonRootByOrgAndComponentUuidIn(
				orgUuid.toString(), ids);
		long attested = sbomComponentSupportRepository.countAttestedNonRootByOrgAndComponentUuidIn(
				orgUuid.toString(), ids,
				names(LevelOfSupport.values()), names(SupportParty.values()),
				names(SupportState.values()), names(SupportSource.values()),
				names(SupportMilestoneType.values()));
		return new SupportCoverage(total, attested);
	}

	/**
	 * One filtered, ordered page of a release's non-root component ids.
	 *
	 * <p>Ids, deliberately. The caller hydrates only what the page contains: the merged
	 * release rows carry uuids and edges, and everything a table shows -- purl, name,
	 * version, level of support, milestone dates -- comes from two further loads keyed by
	 * component id. Filtering and slicing after those loads would mean paying the whole
	 * BOM's cost to display fifty rows, which is the cost pagination exists to avoid.
	 *
	 * <p>The release scope resolves through {@link #findReleaseComponentUuids}, the same path
	 * the unpaged list and the coverage gauge walk, PRODUCT unwind included. The gauge stays
	 * RELEASE-scoped and is not recomputed per page: "34 of 1,240 disclosed" describes the
	 * BOM being served, and a page-scoped version of it would change as the operator clicked
	 * through pages while the BOM it describes did not.
	 *
	 * @param limit page size; clamped to the range 1..{@value #RELEASE_PAGE_MAX_LIMIT}
	 * @param after uuid of the last item seen, or null for the first page; an unrecognised
	 *        cursor is rejected rather than restarting the walk
	 */
	public SbomComponentPage listReleaseSbomComponentPage(UUID orgUuid, UUID releaseUuid,
			SupportAttestationFilter attestation, String search, int limit, UUID after)
			throws RelizaException {
		return listReleaseSbomComponentPage(orgUuid, releaseUuid, attestation, search, limit, after, null, null);
	}

	/**
	 * {@link #listReleaseSbomComponentPage(UUID, UUID, SupportAttestationFilter, String, int, UUID)} narrowed to
	 * the members of one gap group (FDAW-22 3.4), ANDed with the attestation filter and the search. Without a gap
	 * the statements are the page's own, unchanged; with one they read the gap rows of one scan of the release
	 * ({@link SupportGapRepository#GAP_PAGE_ROWS}, 3.3a), so the page's total is the group's count.
	 */
	public SbomComponentPage listReleaseSbomComponentPage(UUID orgUuid, UUID releaseUuid,
			SupportAttestationFilter attestation, String search, int limit, UUID after, SupportGapFilter gap)
			throws RelizaException {
		return listReleaseSbomComponentPage(orgUuid, releaseUuid, attestation, search, limit, after, gap, null);
	}

	/**
	 * The page with both narrowings. {@code keep} removes component ids before the ids are joined; then
	 * {@code gap}, if set, reads its group's rows over the kept ids, so a gap page lists and counts only the
	 * group's members that {@code keep} keeps. A null of either leaves that narrowing out.
	 *
	 * @param gap the gap group to narrow to; null for no gap narrowing
	 * @param keep the rows to keep, by component id; null keeps every row
	 */
	public SbomComponentPage listReleaseSbomComponentPage(UUID orgUuid, UUID releaseUuid,
			SupportAttestationFilter attestation, String search, int limit, UUID after, SupportGapFilter gap,
			Predicate<UUID> keep) throws RelizaException {
		int lim = Math.min(Math.max(limit, 1), RELEASE_PAGE_MAX_LIMIT);
		SupportAttestationFilter filter =
				null == attestation ? SupportAttestationFilter.ALL : attestation;

		// The cursor's sort position. Looked up rather than carried on the wire so the cursor
		// stays an opaque id: encoding the purl into it would publish a second, redundant
		// copy of the sort key that a client could hand back inconsistently.
		//
		// A cursor that does not resolve is REJECTED, not treated as "start from the
		// beginning". Silently restarting is how a "select all unattested" walk becomes an
		// infinite loop that re-attests the first page forever. Note the component only has
		// to still EXIST -- it does not have to still match the filter, which is the whole
		// point: under UNATTESTED the caller has just attested it out of the set, and the
		// cursor must still know where it sat.
		//
		// RelizaException, not IllegalArgumentException: the latter has no handler and lands
		// in handleGeneric, which returns "Internal server error" and logs an ERROR stack
		// trace. A stale cursor is a ROUTINE event -- leave the tab open while the SBOM is
		// re-uploaded and the old canonical row is reaped -- so that would be both alert
		// noise and useless to the client. "Never a silent restart" only helps if the caller
		// can TELL a stale cursor from an outage and decide to restart the walk itself.
		//
		// Validated BEFORE the empty-release short-circuit below, so "a bad cursor always
		// errors" holds on every release rather than every non-empty one.
		String afterPurl = null;
		if (null != after) {
			SbomComponent anchor = sbomComponentRepository.findById(after)
					.filter(c -> orgUuid.equals(c.getOrg()))
					.orElseThrow(() -> new RelizaException(
							"unknown pagination cursor: " + after));
			afterPurl = anchor.getCanonicalPurl();
		}

		// Resolved ONCE here and handed back on the page, rather than via
		// findReleaseComponentUuids, so the caller's follow-up merge does not resolve the
		// release a second time. See SbomComponentPage#resolvedArtifactRows.
		List<ArtifactSbomComponent> artifactRows = resolveReleaseArtifactComponents(releaseUuid);
		Set<UUID> componentUuids = new LinkedHashSet<>();
		for (ArtifactSbomComponent r : artifactRows) componentUuids.add(r.getSbomComponentUuid());
		if (componentUuids.isEmpty()) return SbomComponentPage.empty(lim);
		if (null != keep) {
			componentUuids.removeIf(id -> !keep.test(id));
			// the resolved rows still go back, so the caller does not resolve the release again
			if (componentUuids.isEmpty()) return new SbomComponentPage(List.of(), 0, lim, null, false, artifactRows);
		}
		String ids = joinUuids(componentUuids);

		// Wrapped here rather than at the wire so the caller never has to know the match is a
		// LIKE, and so a search containing % or _ cannot silently widen the match.
		String searchLike = (null == search || search.isBlank())
				? null
				: "%" + search.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";

		String code = sqlCode(filter);
		if (null != gap) {
			SupportGapService.PageArgs g = SupportGapService.PageArgs.of(gap);
			long gapTotal = supportGapRepository.countReleaseComponentGapPage(
					orgUuid.toString(), ids, searchLike, code,
					names(LevelOfSupport.values()), names(SupportParty.values()),
					names(SupportState.values()), names(SupportSource.values()),
					names(SupportMilestoneType.values()), g.fact(), g.kind(), g.rule(), g.ruleVersion(), g.bulkAct(),
					g.basis(), g.reason(), g.form(), g.type(), g.namespaceKey(), null, null);
			List<UUID> gapFetched = supportGapRepository.findReleaseComponentGapPage(
					orgUuid.toString(), ids, searchLike, code,
					names(LevelOfSupport.values()), names(SupportParty.values()),
					names(SupportState.values()), names(SupportSource.values()),
					names(SupportMilestoneType.values()), g.fact(), g.kind(), g.rule(), g.ruleVersion(), g.bulkAct(),
					g.basis(), g.reason(), g.form(), g.type(), g.namespaceKey(), afterPurl, after, lim + 1);
			boolean gapMore = gapFetched.size() > lim;
			List<UUID> gapPage = gapMore ? List.copyOf(gapFetched.subList(0, lim)) : List.copyOf(gapFetched);
			UUID gapCursor = gapPage.isEmpty() ? null : gapPage.get(gapPage.size() - 1);
			return new SbomComponentPage(gapPage, gapTotal, lim, gapCursor, gapMore, artifactRows);
		}
		long total = sbomComponentRepository.countReleaseComponentPage(
				orgUuid.toString(), ids, searchLike, code,
				names(LevelOfSupport.values()), names(SupportParty.values()),
				names(SupportState.values()), names(SupportSource.values()),
				names(SupportMilestoneType.values()));
		// One more than the page, to learn whether another page exists without a second
		// query -- and without comparing against totalCount, which under UNATTESTED describes
		// a population that changes as the caller writes.
		List<UUID> fetched = sbomComponentRepository.findReleaseComponentPage(
				orgUuid.toString(), ids, searchLike, code,
				names(LevelOfSupport.values()), names(SupportParty.values()),
				names(SupportState.values()), names(SupportSource.values()),
				names(SupportMilestoneType.values()), afterPurl, after, lim + 1);
		boolean hasMore = fetched.size() > lim;
		List<UUID> page = hasMore ? List.copyOf(fetched.subList(0, lim)) : List.copyOf(fetched);
		UUID endCursor = page.isEmpty() ? null : page.get(page.size() - 1);
		return new SbomComponentPage(page, total, lim, endCursor, hasMore, artifactRows);
	}

	/**
	 * The SQL literal for a filter value.
	 *
	 * <p>A switch EXPRESSION with no default, deliberately. The page SQL branches on three
	 * literals and has no ELSE, so a fourth enum constant added without a matching SQL branch
	 * would make every branch false: an empty page and a zero total, with no error and no log,
	 * indistinguishable from "nothing matched". Exhaustiveness moves that from a silent
	 * runtime wrong answer to a compile error at the moment the constant is added.
	 */
	private static String sqlCode(SupportAttestationFilter f) {
		return switch (f) {
			case ALL -> SupportAttestationFilter.CODE_ALL;
			case ATTESTED -> SupportAttestationFilter.CODE_ATTESTED;
			case UNATTESTED -> SupportAttestationFilter.CODE_UNATTESTED;
		};
	}

	/**
	 * Page-size ceiling. A caller asking for the whole BOM in one page is asking for the
	 * unpaged query, which still exists for the graph view; this bound keeps a mistyped
	 * limit from turning the paged endpoint back into the thing it replaced.
	 */
	public static final int RELEASE_PAGE_MAX_LIMIT = 500;

	/**
	 * Most components one bulk support attestation may carry.
	 *
	 * <p>Public and enforced HERE, next to {@link #RELEASE_PAGE_MAX_LIMIT}, for the same two
	 * reasons that one is: a caller that is not the GraphQL resolver is bounded too, and a
	 * test can assert against the constant instead of retyping the number.
	 *
	 * <p>What it bounds is amplification, not volume. {@code RateLimitingFilter} charges one
	 * token per REQUEST, not per item, so an unbounded call buys N components of work -- each
	 * in its own REQUIRES_NEW transaction -- for the price of a one-component call, and holds
	 * a connection long enough to starve the pool for the whole tenant. Per-item rate limiting
	 * is deliberately not the answer: the amplification factor is the problem, so bound it.
	 *
	 * <p>Not the client's 5,000-id walk cap, which is ergonomics on a UI that this mutation is
	 * directly callable around. Our client batches at 200, so it never comes near this.
	 */
	public static final int BULK_SUPPORT_MAX_IDS = 1000;

	/** The most bulk act receipts one {@code supportBulkActs} read returns (FDAW-14 3.8); clamped, not refused. */
	public static final int SUPPORT_BULK_ACTS_MAX_LIMIT = 200;

	/**
	 * The selector over-cap refusal (FDAW-14 3.11): the explicit form's first clause verbatim, then
	 * where the selector matched too many and how to narrow it.
	 */
	public static String selectorOverCap(SupportBulkSelector selector, boolean releaseScope) {
		return "a bulk support attestation is limited to " + BULK_SUPPORT_MAX_IDS + " components per call;"
				+ " the selector " + selector.describe() + " matches more than " + BULK_SUPPORT_MAX_IDS + " in "
				+ (releaseScope ? "this release" : "the organization")
				+ ". Narrow it by namespace or to this release, or use Shown components.";
	}

	/**
	 * The supplier sweep's over-cap refusal (FDAW-15 3.10): {@link #selectorOverCap} names a support
	 * attestation and Shown components, which the supplier sweep does not offer.
	 */
	public static String supplierSelectorOverCap(SupportBulkSelector selector, boolean releaseScope) {
		return "a bulk supplier assignment is limited to " + BULK_SUPPORT_MAX_IDS + " components per call;"
				+ " the selector " + selector.describe() + " matches more than " + BULK_SUPPORT_MAX_IDS + " in "
				+ (releaseScope ? "this release" : "the organization")
				+ ". Narrow it by namespace or to this release.";
	}

	/** What one bulk call did: its server-minted act, how many components it matched, the per-row outcomes. */
	public record SupportBulkRun(UUID bulkAct, int matchedCount, List<SupportBulkResult> results) {}

	/** The selector count preview (FDAW-14 3.4): {@code matched} is {@code cap + 1} when over the cap. */
	public record SupportBulkSelectorCount(int matched, boolean overCap) {}

	/**
	 * The kind of a bulk support request (FDAW-14 3.2a), explicit and selector form alike: an
	 * end-of-support sweep when its only fact is the justified unknown, an assessment sweep otherwise.
	 */
	public static SupportBulkActKind bulkKindOf(SupportAttestationRequest request) {
		return request.isUnknownOnly() ? SupportBulkActKind.END_OF_SUPPORT_UNKNOWN : SupportBulkActKind.LEVEL_OF_SUPPORT;
	}

	/**
	 * Refuses a selector sweep that carries no level, no milestone date and no justified unknown
	 * (FDAW-14 3.2a, 3.11), with no database access. The explicit form keeps today's contract, where a
	 * justification alone is a sweep.
	 */
	public static void requireSelectorFact(SupportAttestationRequest request) {
		if (null == request.levelOfSupport() && null == request.endOfGuaranteedSupportDate()
				&& null == request.endOfSupportDate() && null == request.endOfLifeDate()
				&& null == request.endOfSupportUnknown()) {
			throw new IllegalArgumentException(
					"a bulk assessment needs a level of support, a milestone date or a justified unknown");
		}
	}

	/**
	 * Refuses a bulk request that itself carries both halves of a contradicting pair (FDAW-161 3.4 item 1): the level
	 * actively maintained with the end-of-support reason community project. Reads only the request, with no
	 * database access, so the resolvers run it before authorization; nothing is written and no act is recorded.
	 */
	public static void requireNoBulkClaimConflict(SupportAttestationRequest request) {
		if (null != request && SupportClaimConflict.contradicts(request.levelOfSupport(),
				null == request.endOfSupportUnknown() ? null : request.endOfSupportUnknown().code())) {
			throw new IllegalArgumentException(SupportClaimConflict.BULK_REQUEST_REFUSED);
		}
	}

	/**
	 * The non-root components of the org matching the selector, within {@code releaseComponents} when
	 * given (the release scope), at most {@code BULK_SUPPORT_MAX_IDS + 1}: the bounded count every
	 * selector path runs FIRST, after the caller's gate and before any component row is loaded
	 * (FDAW-1 F-22 item 3). Exact equality on the parsed purl fields, never a pattern from the input.
	 */
	public List<UUID> resolveSupportSelector(UUID orgUuid, SupportBulkSelector selector,
			Collection<UUID> releaseComponents) {
		String comps = null == releaseComponents ? null : joinUuids(releaseComponents);
		return sbomComponentRepository.findUuidsBySupportSelector(orgUuid.toString(), selector.type(),
				selector.namespace(), comps, BULK_SUPPORT_MAX_IDS + 1).stream().map(UUID::fromString).toList();
	}

	/** The count preview: the same bounded query, nothing written. */
	public SupportBulkSelectorCount countSupportSelector(UUID orgUuid, SupportBulkSelector selector,
			Collection<UUID> releaseComponents) {
		int matched = resolveSupportSelector(orgUuid, selector, releaseComponents).size();
		return new SupportBulkSelectorCount(matched, matched > BULK_SUPPORT_MAX_IDS);
	}

	/**
	 * A bulk support sweep by selector (FDAW-14 3.4): counted within the scope and refused over the cap
	 * before any component row is loaded, any audit written or any act recorded; then the existing
	 * per-row loop under the request's kind, with {@code batchId} = {@code bulkAct} = the act minted
	 * here, and one receipt. The caller has gated the org (ORGANIZATION WRITE) and, for the release
	 * scope, the release, and passes the release's component set.
	 */
	public SupportBulkRun bulkSetSbomComponentSupportBySelector(UUID orgUuid, SupportBulkSelector selector,
			UUID releaseUuid, Collection<UUID> releaseComponents, SupportAttestationRequest unboundedRequest,
			UUID assertedBy) {
		SupportAttestationRequest request = SupportTextBounds.bounded(unboundedRequest);
		requireNoBulkClaimConflict(request);
		requireSelectorFact(request);
		List<UUID> ids = resolveSupportSelector(orgUuid, selector, releaseComponents);
		if (ids.size() > BULK_SUPPORT_MAX_IDS) {
			throw new IllegalArgumentException(selectorOverCap(selector, null != releaseUuid));
		}
		UUID act = UUID.randomUUID();
		SupportBulkRun run = runBulk(orgUuid, ids, request, assertedBy, act, act);
		recordBulkAct(run, orgUuid, releaseUuid, selector.receipt(releaseUuid), ids, request, assertedBy, null);
		return run;
	}

	/** The newest receipts of an org; the caller gates ORGANIZATION READ. */
	public List<SupportBulkAct> listSupportBulkActs(UUID orgUuid, int limit) {
		return supportBulkActService.listNewest(orgUuid, limit);
	}

	private void recordBulkAct(SupportBulkRun run, UUID orgUuid, UUID releaseUuid, Map<String, Object> selector,
			Collection<UUID> ids, SupportAttestationRequest request, UUID assertedBy, UUID echoedBatchId) {
		int applied = (int) run.results().stream().filter(r -> SupportBulkOutcome.APPLIED == r.outcome()).count();
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("levelOfSupport", null == request.levelOfSupport() ? null : request.levelOfSupport().name());
		values.put("party", null == request.party() ? null : request.party().name());
		values.put("justification", request.justification());
		values.put("supportNotes", request.supportNotes());
		values.put("endOfGuaranteedSupportDate", Objects.toString(request.endOfGuaranteedSupportDate(), null));
		values.put("endOfSupportDate", Objects.toString(request.endOfSupportDate(), null));
		values.put("endOfLifeDate", Objects.toString(request.endOfLifeDate(), null));
		JustifiedUnknownInput unknown = request.endOfSupportUnknown();
		values.put("code", null == unknown ? null : unknown.code().name());
		values.put("text", null == unknown ? null : unknown.text());
		values.put("reason", request.reason());
		values.put("assessedAt", null == request.assessedAt() ? null : utcInstant(request.assessedAt()));
		if (null != echoedBatchId) values.put("batchId", echoedBatchId.toString());
		supportBulkActService.record(new SupportBulkActService.Receipt(run.bulkAct(), orgUuid,
				bulkKindOf(request), releaseUuid, null, selector,
				ids.stream().map(UUID::toString).toList(), applied, assertedBy, values));
	}

	/**
	 * The names this build understands for an enum, for the coverage query's validity
	 * predicates. Derived rather than hardcoded so the SQL cannot drift from the Java.
	 */
	private static List<String> names(Enum<?>[] values) {
		return Arrays.stream(values).map(Enum::name).toList();
	}

	/**
	 * Attest many components in one pass, reporting PER COMPONENT rather than as a count.
	 *
	 * <p>Three rules, carried from the deleted bulk-accept path:
	 * <ul>
	 *   <li>ROOT components are skipped -- the application itself is not a third-party
	 *       dependency to attest, and it is excluded from the coverage denominator too.</li>
	 *   <li>Already-attested components are SKIPPED, never overwritten. A bulk sweep must not
	 *       flatten a considered per-component judgement someone made earlier.</li>
	 *   <li>Therefore idempotent: a second run over the same set applies nothing.</li>
	 * </ul>
	 *
	 * <p>Each component is written in its OWN transaction, so a rejection -- a negative level
	 * with no justification, say -- fails that component and no other. A single shared
	 * transaction would mark itself rollback-only on the first failure and discard the
	 * successful writes at commit, which is the opposite of skip-and-report.
	 */
	public List<SupportBulkResult> bulkSetSbomComponentSupport(UUID orgUuid,
			Collection<UUID> sbomComponentUuids, SupportAttestationRequest request, UUID assertedBy,
			UUID batchId) {
		return bulkSetSbomComponentSupportRun(orgUuid, sbomComponentUuids, request, assertedBy, batchId).results();
	}

	/**
	 * The explicit-id form with its receipt (FDAW-14 3.4 r2): the act uuid is minted HERE, per call, and
	 * is the {@code bulkAct} of every row the call writes; the per-row audit {@code batch_id} stays the
	 * client-echoed {@code batchId}, so the n calls of one browser sweep stay correlated as today, and the
	 * receipt records that id in {@code record_data.batchId}. The echoed id never reaches a stored
	 * regulatory row.
	 */
	public SupportBulkRun bulkSetSbomComponentSupportRun(UUID orgUuid,
			Collection<UUID> sbomComponentUuids, SupportAttestationRequest unboundedRequest, UUID assertedBy,
			UUID batchId) {
		requireNoBulkClaimConflict(unboundedRequest);
		if (null == sbomComponentUuids || sbomComponentUuids.isEmpty()) {
			return new SupportBulkRun(UUID.randomUUID(), 0, List.of());
		}
		// Bound here as well as at the resolver. The resolver's check exists to refuse before
		// authorization and before any DB touch, with a message a GraphQL caller can act on;
		// this one exists so the bound is a property of the WRITE, not of one entry point into
		// it. A future caller that is not the resolver would otherwise be unbounded.
		if (sbomComponentUuids.size() > BULK_SUPPORT_MAX_IDS) {
			throw new IllegalArgumentException("a bulk support attestation is limited to "
					+ BULK_SUPPORT_MAX_IDS + " components per call; " + sbomComponentUuids.size()
					+ " were supplied");
		}
		SupportAttestationRequest request = SupportTextBounds.bounded(unboundedRequest);
		// Deduplicated: a uuid repeated in the input would otherwise be written twice, and the
		// second pass re-asserts and re-dates the attestation the first one just made.
		Set<UUID> requested = new LinkedHashSet<>(sbomComponentUuids);
		UUID act = UUID.randomUUID();
		SupportBulkRun run = runBulk(orgUuid, requested, request, assertedBy, batchId, act);
		Map<String, Object> explicit = new LinkedHashMap<>();
		explicit.put("form", SupportBulkSelector.EXPLICIT_RECEIPT_FORM);
		recordBulkAct(run, orgUuid, null, explicit, requested, request, assertedBy, batchId);
		return run;
	}

	/**
	 * The per-row loop of every bulk form, under the skip rule of the request's kind (FDAW-14 3.2a).
	 * {@code ids} are distinct; {@code batchId} reaches the audit rows only, {@code bulkAct} the payload.
	 */
	private SupportBulkRun runBulk(UUID orgUuid, Collection<UUID> ids, SupportAttestationRequest request,
			UUID assertedBy, UUID batchId, UUID bulkAct) {
		SupportBulkActKind kind = bulkKindOf(request);
		Set<UUID> requested = new LinkedHashSet<>(ids);
		Map<UUID, SbomComponent> components = findSbomComponentsByIds(requested, orgUuid);

		// "Already attested" MUST mean what the coverage gauge means, or a bulk sweep cannot
		// close exactly the gap the gauge reports. Row-existence is NOT that definition: a
		// WITHDRAWN attestation, or one carrying only machine-sourced data, is UNATTESTED on
		// the gauge, and skipping it here would leave the operator unable to fill it in.
		// An earlier revision reused the export read for this and claimed it avoided a second
		// definition of "attested" -- it did the opposite, because that read has no definition
		// at all. Parse and apply the same predicate the SQL applies. A rule-written level counts
		// (SupportData.countsAsAttested, FDAW-20 3.9 item 9), so a level sweep reports SKIPPED_ATTESTED
		// for it as for a person's and never overwrites either.
		Set<UUID> alreadyAttested = new HashSet<>();
		// Rows this pass would UN-RETRACT. Tracked separately because they need a reason and
		// an ordinary fresh attestation does not -- see the guard in the loop.
		Set<UUID> withdrawn = new HashSet<>();
		// Rows that already hold an end-of-support date or justified unknown, in any state: an
		// end-of-support sweep considers that field done, whoever considered it (FDAW-14 3.2a).
		Set<UUID> hasEndOfSupport = new HashSet<>();
		Map<UUID, String> unreadable = new LinkedHashMap<>();
		for (SupportPayloadRow existing : sbomComponentSupportRepository
				.findRawByComponentUuids(orgUuid.toString(), joinUuids(components.keySet()))) {
			try {
				SupportData sd = SupportData.parse(existing.getPayload());
				if (sd.countsAsAttested() && SupportState.WITHDRAWN != sd.state()) {
					alreadyAttested.add(existing.getComponentUuid());
				} else if (SupportState.WITHDRAWN == sd.state()) {
					withdrawn.add(existing.getComponentUuid());
				}
				if (sd.milestones().containsKey(SupportMilestoneType.END_OF_SUPPORT)
						|| sd.unknowns().containsKey(JustifiedUnknownField.END_OF_SUPPORT)) {
					hasEndOfSupport.add(existing.getComponentUuid());
				}
			} catch (RuntimeException e) {
				// Never treat an unreadable payload as "not assessed" -- that is the read-path
				// rule, and silently overwriting a claim this build cannot parse is exactly
				// the destruction it exists to prevent.
				//
				// Logged WITH the cause, per SupportData.parse's contract: the message that
				// reaches the wire is parse's own wrapper, which deliberately names no field
				// or value, so the cause here is the only record of WHICH field failed. The
				// sibling bulk read in findSupportByComponentIds does the same.
				log.warn("bulk support write: unreadable existing attestation on component {}"
						+ " in org {}; reporting FAILED and leaving it untouched",
						existing.getComponentUuid(), orgUuid, e);
				unreadable.put(existing.getComponentUuid(), e.getMessage());
			}
		}

		List<SupportBulkResult> results = new ArrayList<>();
		for (UUID uuid : requested) {
			SbomComponent sc = components.get(uuid);
			if (null == sc) {
				results.add(SupportBulkResult.failed(uuid, "component not found in this organization"));
				continue;
			}
			// Root first: root-ness is a property of the COMPONENT, not of its payload, so a
			// root with an unreadable attestation is still a root and reporting it as FAILED
			// would put a component that never needs attesting into the operator's error list.
			if (SbomComponentData.dataFromRecord(sc).root()) {
				results.add(SupportBulkResult.skipped(uuid, SupportBulkOutcome.SKIPPED_ROOT));
				continue;
			}
			if (unreadable.containsKey(uuid)) {
				results.add(SupportBulkResult.failed(uuid,
						"existing attestation cannot be read by this build: " + unreadable.get(uuid)));
				continue;
			}
			// An end-of-support sweep never replaces a stored date or a stored justification, and
			// otherwise reaches attested rows by PATCH: it is WRITEUP 6.6's second step, which has to
			// reach rows that already hold a level. An assessment sweep keeps today's whole-row skip.
			if (SupportBulkActKind.END_OF_SUPPORT_UNKNOWN == kind && hasEndOfSupport.contains(uuid)) {
				results.add(SupportBulkResult.skipped(uuid, SupportBulkOutcome.SKIPPED_HAS_END_OF_SUPPORT));
				continue;
			}
			if (SupportBulkActKind.LEVEL_OF_SUPPORT == kind && alreadyAttested.contains(uuid)) {
				results.add(SupportBulkResult.skipped(uuid, SupportBulkOutcome.SKIPPED_ATTESTED));
				continue;
			}
			// Un-retracting needs a reason, for the same argument that makes clearing need
			// one. This pass forces state=ATTESTED, so a withdrawn row silently becomes a
			// live claim again -- and the audit row is the ONLY trace that the withdrawal was
			// ever reversed. Without a reason that row records a state change and no why,
			// which for a regulatory record is the part that matters. Fresh attestations are
			// unaffected: there is nothing being reversed.
			if (withdrawn.contains(uuid)
					&& (null == request.reason() || request.reason().isBlank())) {
				results.add(SupportBulkResult.failed(uuid,
						"this component's attestation was withdrawn; supply a reason to"
								+ " re-attest it"));
				continue;
			}
			try {
				// state is forced to ATTESTED, not left null. Null PRESERVES the stored state,
				// and the row this pass is most likely to touch is a WITHDRAWN one -- the gauge
				// counts those as missing, which is why bulk re-attests them at all. Leaving it
				// null would APPLY the write and leave the component still uncounted, so the
				// sweep would report success while the number it exists to move stayed put.
				//
				// This is not the incoherent case the mutation refuses: a bulk WITHDRAWN would
				// conjure an assessment and retract it in one call. Asserting ATTESTED is just
				// what "attest these components" means.
				//
				// An end-of-support sweep forces it only on a WITHDRAWN row it re-attests: on every
				// other row the stored state is ATTESTED already (or the fresh row defaults to it),
				// and leaving state null keeps the request unknown-only, so the level claim of an
				// attested row stays as its asserter left it (FDAW-14 3.2 item 8).
				SupportAttestationRequest write = SupportBulkActKind.LEVEL_OF_SUPPORT == kind
						|| withdrawn.contains(uuid) ? withAttestedState(request) : request;
				self.setSbomComponentSupportIsolated(uuid, write, assertedBy, batchId, bulkAct);
				results.add(SupportBulkResult.applied(uuid));
			} catch (IllegalArgumentException e) {
				// Validation messages are written FOR a user and name the field at fault.
				results.add(SupportBulkResult.failed(uuid, e.getMessage()));
			} catch (RuntimeException e) {
				// Everything else -- a DataAccessException, a constraint name, a driver
				// message -- is written for an operator reading logs, not for a UI. Log the
				// detail and return something a person can act on without leaking internals.
				log.error("Bulk support attestation failed for sbom component {}: {}",
						uuid, e.getMessage(), e);
				results.add(SupportBulkResult.failed(uuid,
						"could not be written; see server logs for this component"));
				// Reset the persistence context before the next component.
				//
				// REQUIRES_NEW does NOT give each item a fresh one in production. Spring's
				// open-in-view is on (Boot default; nothing here disables it), so a
				// non-transactional EntityManager is already bound to the request thread,
				// and JpaTransactionManager.doBegin reuses a bound unsynchronized holder
				// rather than creating one. Each item gets its own TRANSACTION; all of them
				// share one persistence context.
				//
				// That matters only for a failure at flush -- an optimistic-lock conflict or
				// a unique-constraint violation on a first attestation, both translated a few
				// hundred lines above. JPA requires an EntityManager to be discarded after a
				// failed flush, so without this clear the items AFTER the failure can fail
				// spuriously against a poisoned context: one real conflict reported as a
				// whole tail of failures, which is precisely the batch-wide collapse
				// per-item isolation exists to prevent.
				//
				// NOT reachable from the test suite: tests are not web requests, so no
				// open-in-view holder is bound, so REQUIRES_NEW really does create a fresh
				// EntityManager per item there and the poisoned-context path cannot occur.
				// Safe to call unconditionally -- nothing else in a bulk mutation request is
				// holding managed entities across the loop.
				entityManager.clear();
			}
		}
		return new SupportBulkRun(bulkAct, requested.size(), results);
	}

	/** The request as a positive attestation, whatever the stored state was. */
	private static SupportAttestationRequest withAttestedState(SupportAttestationRequest r) {
		return new SupportAttestationRequest(r.levelOfSupport(), SupportState.ATTESTED, r.party(),
				r.justification(), r.assessedAt(), r.endOfGuaranteedSupportDate(),
				r.endOfSupportDate(), r.endOfLifeDate(), r.supportNotes(), r.clearMilestones(),
				r.reason(), r.endOfSupportUnknown(), r.clearEndOfSupportUnknown());
	}

	/**
	 * One component's write, in its own transaction. Called only through the self proxy from
	 * {@link #bulkSetSbomComponentSupport}; see the note on that method for why the isolation
	 * is load-bearing rather than defensive.
	 *
	 * @param batchId the sweep every component in this loop shares. REQUIRES_NEW is a
	 *        transaction boundary, not a thread one, so the id passes through unchanged.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public SbomComponentSupport setSbomComponentSupportIsolated(UUID sbomComponentUuid,
			SupportAttestationRequest request, UUID assertedBy, UUID batchId) {
		return applySupport(sbomComponentUuid, request, SupportSource.MANUAL, assertedBy, batchId, null, null);
	}

	/** As above, for a bulk loop: {@code bulkAct} is the call's server-minted act (FDAW-14 3.2 item 5). */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public SbomComponentSupport setSbomComponentSupportIsolated(UUID sbomComponentUuid,
			SupportAttestationRequest request, UUID assertedBy, UUID batchId, UUID bulkAct) {
		return applySupport(sbomComponentUuid, request, SupportSource.MANUAL, assertedBy, batchId, bulkAct, null);
	}

	/** Coverage counts for the support-disclosure completeness metric. */
	public record SupportCoverage(long total, long attested) {}

}
