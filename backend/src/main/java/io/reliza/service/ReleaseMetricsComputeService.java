/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import io.reliza.common.TxUtils;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactScanState;
import io.reliza.model.FlowControl;
import io.reliza.model.NoMatchableComponentsReason;
import io.reliza.model.ParentRelease;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.VdrAnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.BomScanTally;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.ReleaseRepository;

/**
 * Service for computing release metrics.
 * Separated from ReleaseService to ensure @Transactional annotations are properly applied via Spring AOP proxies.
 */
@Service
public class ReleaseMetricsComputeService {

	private static final Logger log = LoggerFactory.getLogger(ReleaseMetricsComputeService.class);

	@Autowired
	private ReleaseRepository repository;

	@Autowired
	private SharedReleaseService sharedReleaseService;

	/** TPF-272: the containing-product push and the TPF-68 nudge, each after its compute commits. */
	@Autowired
	private ReleaseMetricsTouchService releaseMetricsTouchService;

	@Autowired
	private ArtifactGatherService artifactGatherService;

	@Autowired
	private ArtifactService artifactService;

	@Autowired
	private VulnAnalysisService vulnAnalysisService;

	@Autowired
	private KevAssertionService kevAssertionService;

	@Autowired
	private ComponentKindPolicy componentKindPolicy;

	/** Diagnostics only: re-derives which artifacts the SCE contributed, which the union erases. */
	@Autowired
	private GetSourceCodeEntryService getSourceCodeEntryService;

	/**
	 * Diagnostics only: the read-only scan-status explainer behind the [METRICS-STALLED] blocker= field.
	 * Lazy: the synthetic pipeline reaches the release services, and this is read once per stall window.
	 */
	@Autowired
	@Lazy
	private SyntheticSbomService syntheticSbomService;

	/** Diagnostics only: the bounded read-only transaction of the [METRICS-STALLED] blocker explain. */
	@Autowired
	private PlatformTransactionManager transactionManager;

	@PersistenceContext
	private EntityManager entityManager;

	/** Bounds the uuid samples carried by the diagnostic lines. Matches RepairTally.SAMPLE_LIMIT. */
	private static final int SAMPLE_LIMIT = 5;

	@Transactional
	public Optional<Release> getReleaseWriteLocked(UUID uuid) {
		return repository.findByIdWriteLocked(uuid);
	}

	/** TPF-125: a BOM the synthetic pipeline can scan: BOM-typed and not marked not scannable. */
	static boolean isScanInput(ArtifactData ad) {
		return ad.getType() == ArtifactType.BOM
				&& (ad.getMetrics() == null || ad.getMetrics().getNotScannable() == null);
	}

	/**
	 * TPF-129: count a release's gathered artifacts as the scan pipeline sees them. The same predicate
	 * as the compute's two flags (isScanInput), over the same artifacts (gatherReleaseArtifacts), so
	 * release.bomScanState and the counts can never say something the release's firstScanned did not
	 * rest on. Non-BOM artifacts count nothing; a marked BOM counts as not scannable whatever its own
	 * firstScanned says (a legacy row of TPF-126 3.8 carries both; the marker wins, as it does for the
	 * pill and the explainer).
	 */
	static BomScanTally tallyBomScan(Collection<ArtifactData> artifacts) {
		int scannable = 0;
		int notScannable = 0;
		EnumSet<NoMatchableComponentsReason> reasons = EnumSet.noneOf(NoMatchableComponentsReason.class);
		for (ArtifactData ad : artifacts) {
			if (ad.getType() != ArtifactType.BOM) continue;
			if (isScanInput(ad)) {
				scannable++;
				continue;
			}
			notScannable++;
			NoMatchableComponentsReason reason = ad.getMetrics().getNotScannable().reason();
			if (null != reason) reasons.add(reason);
		}
		// EnumSet iterates in ordinal order, so two tallies of the same rows are equal.
		return new BomScanTally(scannable, notScannable, List.copyOf(reasons));
	}

	/**
	 * TPF-129: the tally from a fresh gather and one light read; the activation map's fallback.
	 *
	 * <p>A release that has not been saved yet (no uuid: the creation guards evaluate the release
	 * createRelease is about to write) answers the empty tally, NO_BOMS. It has never been computed,
	 * so it reads what every other metrics key reads on it (firstScanned false, the counters 0), and
	 * its gather cannot be taken: the variants that carry its outbound deliverables are created after
	 * the save, and the variant lookup is by the release's uuid.
	 */
	public BomScanTally tallyBomScanInputs(ReleaseData rd) {
		return ownBomFacts(rd).tally();
	}

	/**
	 * FDAW-2: the release's own BOMs as the VDR analysis state reads them, from one gather and one
	 * light read: the tally, the latest real artifact firstScanned among the scannable BOMs and
	 * whether any scannable BOM still lacks one -- the same predicate and loop as the compute's
	 * all-or-nothing flag. A release not saved yet answers the empty facts, as the tally does.
	 */
	VdrAnalysisState.OwnBomFacts ownBomFacts(ReleaseData rd) {
		if (null == rd.getUuid()) return new VdrAnalysisState.OwnBomFacts(BomScanTally.EMPTY, null, false);
		Set<UUID> ids = artifactGatherService.gatherReleaseArtifacts(rd);
		if (ids.isEmpty()) return new VdrAnalysisState.OwnBomFacts(BomScanTally.EMPTY, null, false);
		List<ArtifactData> arts = artifactService.getArtifactDataListLight(ids);
		ZonedDateTime latest = null;
		boolean anyUnscanned = false;
		for (ArtifactData ad : arts) {
			if (!isScanInput(ad)) continue;
			ZonedDateTime fs = null != ad.getMetrics() ? ad.getMetrics().getFirstScanned() : null;
			if (null == fs) {
				anyUnscanned = true;
			} else if (null == latest || fs.isAfter(latest)) {
				latest = fs;
			}
		}
		return new VdrAnalysisState.OwnBomFacts(tallyBomScan(arts), latest, anyUnscanned);
	}

	@Transactional
	protected boolean computeReleaseMetricsOnRescan(UUID releaseUuid) {
		// Acquire write lock to prevent concurrent modifications. Takes the uuid: the caller never
		// needs to have loaded the row, and the metrics tick does not.
		Optional<Release> lockedRelease = getReleaseWriteLocked(releaseUuid);
		if (lockedRelease.isEmpty()) {
			log.warn("Release {} no longer exists, skipping metrics computation", releaseUuid);
			return false;
		}
		Release r = lockedRelease.get();
		ZonedDateTime lastScanned = ZonedDateTime.now();
		var rd = ReleaseData.dataFromRecord(r);
		// TPF-307: a release whose own artifacts are not scanned is computed only from its pins. One that
		// pins nothing is not computed at all.
		boolean ownArtifactsScanned = componentKindPolicy.isScannableRelease(rd);
		if (!ownArtifactsScanned && !ComponentKindPolicy.hasPins(rd)) {
			return settleNotComputed(r, rd);
		}
		var originalMetrics = null != rd.getMetrics() ? rd.getMetrics().clone() : null;
		if (null == originalMetrics || null == originalMetrics.getLastScanned() || lastScanned.isAfter(originalMetrics.getLastScanned())) {
			// TPF-271: a scannable product waits for its children. While a scanned child of it has no
			// firstScanned, the product writes nothing: no findings, no revision or audit row, no tally,
			// no lastScanned, no settle, no push to its own products. It fences for retry and, at the
			// backoff cap, nudges its settled unscanned children (TPF-68), exactly as an incomplete compute.
			List<ReleaseData> scannedChildren = scannableChildrenOf(rd);
			if (isScannableLifecycle(rd.getLifecycle()) && hasChildWithoutFirstScanned(scannedChildren)) {
				fenceIncompleteCompute(r, () -> StallDetail.of(StallCause.ofUuids(
						StallReason.CHILD_WITHOUT_FIRST_SCANNED, childrenWithoutFirstScanned(scannedChildren))));
				if (isAtMetricsComputeBackoffCap(r.getFlowControl())) {
					nudgeSettledUnscannedChildren(rd, scannedChildren);
				}
				return false;
			}
			ReleaseMetricsDto rmd = new ReleaseMetricsDto();
			// TPF-307: the own artifacts of a release of a kind that is not scanned are not read. A file that is
			// never scanned would otherwise hold the release, and every release above it, pending for ever.
			Set<UUID> allReleaseArts = ownArtifactsScanned ? artifactGatherService.gatherReleaseArtifacts(rd) : Set.of();
			final ZonedDateTime[] releaseFirstScanned = { null };
			// TPF-129: every resolved artifact, for the BOM tally after the loop.
			final List<ArtifactData> resolvedArts = new ArrayList<>();
			// All-or-nothing flag for every BOM gathered for this release --
			// release-direct, SCE-attached, and outbound-deliverable BOMs all
			// flow through the same `gatherReleaseArtifacts` set. As soon as
			// any one of them lacks firstScanned (still in flight, or never
			// submitted), the release's firstScanned must remain null.
			// Matches the parent/child rollup semantic enforced below and
			// makes `release.firstScanned` a reliable "scan complete" signal
			// for CEL conditions on policy-wide rules (notably PR_COMMENT).
			final boolean[] anyBomUnscanned = { false };
			// Diagnostic counters for the metrics-loss probe: when a release loses findings with every completeness
			// flag false, the merge had nothing to merge -- the question is whether the artifacts were not
			// gathered, did not resolve, or resolved with no metrics. anyBomUnscanned cannot answer it,
			// because it is only ever set INSIDE this loop: no artifacts means no flag.
			final int[] artsResolved = { 0 };
			final int[] artsFindings = { 0 };
			final List<UUID> artsUnresolved = new ArrayList<>();
			// [METRICS-STALLED] details: the unscanned scan-input BOMs, in gather order. Memory only, no query.
			final List<UUID> unscannedBoms = new ArrayList<>();
			allReleaseArts.forEach(aid -> {
				var ad = artifactService.getArtifactData(aid);
				if (ad.isEmpty() && artsUnresolved.size() < SAMPLE_LIMIT) {
					artsUnresolved.add(aid);
				}
				if (ad.isPresent()) {
					artsResolved[0]++;
					ArtifactData artifactData = ad.get();
					resolvedArts.add(artifactData);
					ReleaseMetricsDto artifactMetrics = artifactData.getMetrics();
					if (artifactMetrics != null) {
						artsFindings[0] += countFindings(artifactMetrics);
						// Set attributedAt to artifact creation date for findings that don't have it
						artifactMetrics.setAttributedAtFallback(artifactData.getCreatedDate());
						rmd.mergeWithByContent(artifactMetrics);
					}
					// Compute release firstScanned as max of artifact firstScanned values.
					// Only the real artifact-level firstScanned counts -- set by the
					// scan-data ingestion path (SharedArtifactService) when the
					// scanner actually returns findings. No createdDate-based
					// fallback: synthesizing a firstScanned for an artifact that
					// has been submitted but not yet scanned would surface stale
					// "ready" circles in the UI before the initial scan completes.
					ZonedDateTime artFs = (artifactData.getMetrics() != null) ? artifactData.getMetrics().getFirstScanned() : null;
					// A not-scannable BOM (TPF-125) never blocks firstScanned: no scan will come.
					if (isScanInput(artifactData) && artFs == null) {
						anyBomUnscanned[0] = true;
						unscannedBoms.add(aid);
					}
					if (artFs != null && (releaseFirstScanned[0] == null || artFs.isAfter(releaseFirstScanned[0]))) {
						releaseFirstScanned[0] = artFs;
					}
				}
			});
			// TPF-129: the BOM tally, one classifier with the anchor. A not-scannable BOM (TPF-125) is
			// no scan input: a release whose BOMs are all not scannable takes the no-BOM anchor below.
			final BomScanTally tally = tallyBomScan(resolvedArts);
			rmd.setBomScan(tally);
			final boolean hasAnyBomArtifact = tally.scannableBoms() > 0;
			// RELEASE-LEVEL HOLD. A release whose gathered artifacts contribute ZERO findings, but which
			// previously HAD findings, has not remediated -- its inputs are pending or missing. Two shapes,
			// one rule:
			//   * gathered=0 -- ALL_ARTIFACTS_GONE: the artifacts were dereferenced (a rebuild repointed the
			//     SCE / cleared the list before the replacement landed; see ai-agents/all-artifacts-gone-
			//     hold-design.md). Carry-forward (#433) cannot help -- there is no replacement to seed.
			//   * gathered>=1 but every gathered BOM is unscanned -- the CI-rebuild SWAP: the old BOM was
			//     replaced by a brand-new unscanned one. #433's artifact seed covers this ONLY when its
			//     deliverable pairing succeeds; when the pairing declines (an unstable/absent CI-supplied
			//     displayIdentifier), the release collapses. This holds it regardless, with NO pairing.
			//
			// Left to the normal path either shape re-derives to a confident ZERO and emits a phantom
			// all-RESOLVED cycle -- the emit_disagreed alert. Instead HOLD the last-known findings by not
			// overwriting them. What happens next depends on the shape:
			//   * gathered>=1 (the swap): fence for retry. It self-heals the moment the BOM's scan lands
			//     (gathered contributes findings, this branch no longer fires), and surfaces in
			//     [METRICS-STALLED] if it never does -- that line is what catches a BOM that never reaches
			//     scanning.
			//   * gathered=0: PARK (2026-12-09). A retry gathers nothing again, so retrying hourly forever
			//     could never change the outcome. Only a change to the release can: an artifact attached to
			//     it or a repoint to another SCE (a release save, which moves last_updated_date), or an
			//     artifact landing or scanning on its SCE or on a deliverable of its variants (a touch,
			//     which strips the park). Each re-queues the release by itself, so the park records the
			//     last_updated_date it read and the finders skip the row until it moves
			//     (ReleaseRepository.recordMetricsHeldEmpty). One [METRICS-HELD-EMPTY] line per park, no
			//     fence, no [METRICS-STALLED] entry.
			//
			// UNION-SAFE by construction, which is what sank the earlier in-compute guards ("additions must
			// never wait; only losses may"): the trigger is artsFindings==0 -- NO gathered artifact carries
			// ANY finding -- so there is nothing to withhold. The moment any artifact contributes a finding
			// (a partial rebuild where one BOM scanned and added a new CVE while another is pending), the
			// guard does NOT fire, the normal union write runs, and that addition is published immediately;
			// the still-pending BOM's granular carry is #433's job, not this net's. A genuinely clean scan
			// (a gathered BOM that scanned to zero -- remediation) also does not fire: artsFindings==0 but
			// the gather is non-empty AND nothing is unscanned, so neither arm of the OR is true.
			// LEAF only -- a PRODUCT derives from its children (the rollup below), not its own artifacts.
			// Children that are not scanned (a board's document rounds, task RD4-11) are no input:
			// a product composed of them alone is a leaf here, like one with no children.
			// The list is the one the readiness gate (TPF-271) read above. A release whose own artifacts are
			// never read (TPF-307) has no artifact input to wait for, so it is never held.
			boolean hasChildRels = !scannedChildren.isEmpty();
			if (ownArtifactsScanned
					&& !hasChildRels
					&& isScannableLifecycle(rd.getLifecycle())
					&& countFindings(originalMetrics) > 0
					&& artsFindings[0] == 0
					&& (allReleaseArts.isEmpty() || anyBomUnscanned[0])) {
				// Hold: return WITHOUT writing, so the persisted findings stay put -- no zero, no phantom
				// emit, no settle.
				if (allReleaseArts.isEmpty()) {
					// Park: nothing gathered, so a retry cannot help; wait for the release to change.
					repository.recordMetricsHeldEmpty(r.getUuid());
					log.error("[METRICS-HELD-EMPTY] release {} had findings but gathers no artifacts; findings "
							+ "held, compute parked until the release changes", r.getUuid());
					return false;
				}
				// The swap: fence for retry exactly like a scan-incomplete release.
				fenceIncompleteCompute(r, () -> StallDetail.of(
						StallCause.heldEmptyGather(allReleaseArts.size(), unscannedBoms)));
				return false;
			}
			ReleaseMetricsDto rolledUp = rollUpProductReleaseMetrics(rd, scannedChildren);
			// Counted separately from the artifact sum: a PRODUCT release's findings come from its children,
			// not its own artifacts, so a rollup collapse would otherwise read as "artifacts empty" on the
			// loss line and send the reader to the wrong subsystem entirely.
			int rollupFindings = countFindings(rolledUp);
			rmd.mergeWithByContent(rolledUp);
			vulnAnalysisService.processReleaseMetricsDto(rd.getOrg(), r.getUuid(), AnalysisScope.RELEASE, rmd, directChildUuids(rd));
			// Stamp KEV membership onto each finding, then re-derive kevCount.
			// Done after all merges + vuln-analysis so the probe sees the final
			// alias-organized vulnerabilityDetails. This is the authoritative
			// KEV stamp for the persisted metrics. orgUuid scopes the probe to
			// this org's kev_assertions (V54 per-org refactor).
			stampKnownExploited(rd.getOrg(), rmd);
			// A finding cannot be attributed to this release before the release
			// existed. Artifact-borne findings can carry earlier stamps (a shared
			// SCE artifact attached to a newer release, or synthetic-bucket
			// findings stamped with the bucket's scan time), and product rollups
			// inherit children's stamps -- floor them all at release creation.
			// Runs on the final merged shape so every contribution is covered,
			// and is idempotent across recomputes (assembly is rebuilt fresh).
			rmd.clampAttributedAtFloor(rd.getCreatedDate());
			if (null == lastScanned) lastScanned = ZonedDateTime.now();
			// lastScanned is stamped further down, gated on scanIncomplete: a still-pending
			// scan must not record a lastScanned (see the gate after firstScanned resolves).
			// Merge artifact firstScanned into whatever rollUpProductReleaseMetrics contributed.
			// Do NOT unconditionally overwrite: for product releases with no artifacts of
			// their own, releaseFirstScanned[0] is null and would wipe the value propagated
			// from child releases. Gated on anyBomUnscanned: if any BOM on this release
			// (direct, SCE, or outbound deliverable) is still in flight we suppress the
			// merge rather than promote a partial timestamp.
			if (releaseFirstScanned[0] != null && !anyBomUnscanned[0]) {
				if (rmd.getFirstScanned() == null || releaseFirstScanned[0].isAfter(rmd.getFirstScanned())) {
					rmd.setFirstScanned(releaseFirstScanned[0]);
				}
			}
			// All-or-nothing on artifact-level scans: any unscanned BOM also clobbers
			// whatever firstScanned the product rollup contributed. Without this, a
			// product-style merge of a child release's firstScanned could land on a
			// release whose own BOMs aren't all scanned yet, and `release.firstScanned`
			// would read as "ready" too early.
			if (anyBomUnscanned[0]) {
				rmd.setFirstScanned(null);
			}
			// All-or-nothing: if any known child release lacks firstScanned, the product
			// release's firstScanned must remain null. rollUpProductReleaseMetrics signals
			// this by returning a metrics DTO with firstScanned=null when at least one
			// child is unscanned. Override here because mergeWithByContent above can't
			// distinguish "child rollup says null" from "no child contribution at all".
			boolean hasChildren = hasChildRels;
			boolean childrenIncomplete = hasChildren && rolledUp.getFirstScanned() == null;
			if (childrenIncomplete) {
				rmd.setFirstScanned(null);
			}
			// Only stamp a new lastScanned for a *complete* scan. A scan is incomplete while a
			// BOM on this release, or a child release, still lacks firstScanned. Recording
			// a new lastScanned in that state advances it past last_updated_date, which evicts
			// the release from the BY_UPDATE self-heal finder
			// (ReleaseService.computeMetricsForAllUnprocessedReleases) -- and nothing would
			// ever re-derive it: the lagging input's own scan-completion recomputes that
			// input, not this parent. TPF-271: rmd already carries a lastScanned at this
			// point (mergeWithByContent above takes the latest one of the merged artifacts
			// and children, and computeMetricsFromFacts in stampKnownExploited defaults a
			// missing one to now), so the incomplete branch must OVERWRITE it with the
			// stored one (or null when none is stored), not leave it alone. Then an
			// incomplete write leaves the release in or out of the pool exactly as it found
			// it, and its fence keeps meaning something. This must stay the last statement
			// to touch rmd.lastScanned before the save below: a merge or a
			// computeMetricsFromFacts added after it would leak again. See the matching
			// skip of touchReleaseLastScanned below.
			//
			// Lifecycle gate: only *scannable* (ASSEMBLED+) releases wait. A CANCELLED /
			// REJECTED / PENDING / DRAFT release with unscanned inputs has nothing to
			// wait for -- its BOM will never be scanned (rejectPendingReleases
			// auto-cancels abandoned CI runs every tick, minting exactly these rows) --
			// so it settles (stamps lastScanned, leaves the finders) instead of
			// squatting at the head of the finders' ASC order forever. If it's ever
			// revived, the lifecycle transition bumps last_updated_date and it
			// re-enters the queue naturally.
			boolean scanIncomplete = (anyBomUnscanned[0] || childrenIncomplete)
					&& isScannableLifecycle(rd.getLifecycle());
			rmd.setLastScanned(scanIncomplete ? storedLastScanned(originalMetrics) : lastScanned);
			// No-BOM anchor: a release that has reached a scannable lifecycle
			// (ASSEMBLED or beyond) but has no BOM artifacts attached anywhere
			// (release-direct, SCE, or outbound deliverables) is trivially
			// "scan complete" -- there is nothing for DTrack to scan.
			// Without this, releases with no scannable inputs would surface
			// "Scan pending" indefinitely, and product releases that depend
			// on them could never aggregate firstScanned under the
			// all-or-nothing rollup contract.
			//
			// Anchor to the release createdDate so the value is deterministic
			// (idempotent across rescans) and chronologically sane vs. any
			// real children's firstScanned that get max'd with it upstream.
			//
			// Skipped when childrenIncomplete is true so we don't override
			// an unscanned-child signal with a synthetic anchor.
			if (rmd.getFirstScanned() == null
					&& !childrenIncomplete
					&& !hasAnyBomArtifact
					&& isScannableLifecycle(rd.getLifecycle())
					&& rd.getCreatedDate() != null) {
				rmd.setFirstScanned(rd.getCreatedDate());
			}
			// Final safety: if every other path left rmd.firstScanned null but
			// we previously had one persisted (set by an earlier scan, or by
			// the V34 backfill on pre-bridge rows), preserve the historical
			// value rather than reverting it to null. Without this, a release
			// that's since transitioned to a non-scannable lifecycle (e.g.
			// CANCELLED) loses its firstScanned on the next scheduler tick
			// because isScannableLifecycle gates the no-BOM anchor -- and the
			// V34 backfill is silently undone on rows it just fixed.
			if (rmd.getFirstScanned() == null
					&& originalMetrics != null
					&& originalMetrics.getFirstScanned() != null
					&& !anyBomUnscanned[0]
					&& !childrenIncomplete) {
				rmd.setFirstScanned(originalMetrics.getFirstScanned());
			}
			// Backoff fence: an incomplete compute is waiting on an external event
			// (DTrack scan, child release completion). Fence the release out of the
			// metrics finders for an escalating interval so it stops consuming one of
			// the per-tick finder slots every minute -- without a fence, permanently
			// waiting rows are the oldest entries in every finder's ASC order and
			// starve younger rows behind them. The first attempts are free (grace
			// window, fence of 0s) so the healthy path -- DTrack returns within a few
			// minutes -- keeps today's per-minute retry latency. A complete compute
			// drops the fence so any future wait starts fresh.
			//
			// Child nudge (TPF-68): once a product waiting on its children has climbed to the hourly cap,
			// it re-queues each child that is settled (outside every finder pool), unfenced and still
			// without firstScanned -- the state in which nothing else would ever recompute the child,
			// e.g. when the push that should have followed its scan was missed. Read on the same
			// pre-increment flow_control fenceIncompleteCompute reads.
			if (scanIncomplete) {
				fenceIncompleteCompute(r, () -> {
					List<StallCause> causes = new ArrayList<>(2);
					if (anyBomUnscanned[0]) causes.add(StallCause.ofUuids(StallReason.BOM_UNSCANNED, unscannedBoms));
					// Defensive since TPF-271: the readiness gate above returns before this point while a
					// child lacks firstScanned, so this cause is not expected to occur.
					if (childrenIncomplete) {
						causes.add(StallCause.ofUuids(StallReason.CHILDREN_INCOMPLETE,
								childrenWithoutFirstScanned(scannedChildren)));
					}
					return new StallDetail(causes);
				});
				if (childrenIncomplete && isAtMetricsComputeBackoffCap(r.getFlowControl())) {
					nudgeSettledUnscannedChildren(rd, scannedChildren);
				}
			} else {
				repository.clearMetricsComputeBackoff(r.getUuid());
			}
			// Child-change push: ANY metrics delta on this release must reach its
			// containing products, not just the firstScanned transition. Products
			// re-derive their aggregate from children only when a finder selects
			// them, and a settled product (lastScanned stamped, row untouched) is
			// outside every finder pool -- so without this push a product's
			// aggregate freezes at whatever its children looked like when it last
			// computed, silently ignoring later child rescans that add or resolve
			// findings. touchForMetricsRecompute bumps the product row back into
			// the BY_UPDATE pool and drops its fence in one statement; multi-level
			// products chain one level per tick, and the chain terminates as soon
			// as a level's aggregate comes out unchanged.
			// Separate tag, separate condition: something in this release's artifact GRAPH points at a
			// row that is not there, whatever happened to the findings. NOT "unreachable" -- an earlier
			// comment claimed that on the grounds that ArtifactRepository declares no delete method, but
			// it extends CrudRepository, so deleteById exists, and there are no FOREIGN KEYs to constrain
			// record_data.artifacts either (house rule). It is observed in practice.
			// OUTSIDE the metrics-changed block on purpose: a release whose metrics are healthy and steady never
			// re-enters that block, which is exactly the standing population this probe exists to surface.
			// Deliberately does NOT say the RELEASE holds the bad reference: gatherReleaseArtifacts
			// unions three owners -- the release's own artifacts, the SCE's, and every variant's outbound
			// deliverables' -- so the dangling uuid may belong to any of them. The uuids are printed
			// precisely because this probe cannot name the owner and the reader has to go look.
			if (artsResolved[0] < allReleaseArts.size()) {
				log.error("[ARTIFACT-REF-MISSING] release {} v{}: {} of {} gathered artifact reference(s) "
						+ "do not resolve. The reference may be held by the release, its source code "
						+ "entry, or a variant's outbound deliverables -- unresolved (up to {}): {}",
						r.getUuid(), rd.getVersion(), allReleaseArts.size() - artsResolved[0],
						allReleaseArts.size(), SAMPLE_LIMIT, artsUnresolved);
			}
			rd.setMetrics(rmd);
			if (!rmd.equals(originalMetrics)) {
				// DIAGNOSTIC (prod incident 2026-08-13): rmd is re-derived by MERGING artifact metrics,
				// so it is only as complete as the artifacts are at this instant. When it comes out smaller
				// than what is already persisted, the release visibly loses findings -- and the resulting
				// flap is what makes the v3 live emit see an EMPTY pre-image on the next scan, misread a
				// re-appearance as a first scan, and disagree with the repair sweep.
				// rev= is the revision saveReleaseMetrics stamps THIS write's audit row with. It is NOT the
				// revision the repair sweep will report the resulting disagreement at -- hence
				// disagreesAtRev=rev+1, and do not "correct" it. An audit row holds the state its write
				// REPLACED, so the pair stamped @rev(R) has a NON-empty older side and produces no
				// disagreement; it is the RECOVERY write R+1, whose audit row holds the empty snapshot, that
				// gives the sweep an empty older side, makes the live emit misread a re-appearance as a first
				// scan, and shows up as emit_disagreed @rev(R+1). Verified against production: a sample
				// entry reading @rev3 firstScan=true corresponds to the loss logged at rev=2.
				// It is a LOWER BOUND, not an equality: if the release never recovers there is no
				// disagreement at all, and a write that stays at zero while changing firstScanned (which
				// IS in ReleaseMetricsDto.equals, unlike lastScanned) pushes the recovery out to rev+2.
				// ONE EXCEPTION: on the duplicate-revision repair path saveReleaseMetrics stamps the audit
				// row with maxAuditRevision + 1 instead, so BOTH numbers here are wrong for that write. It
				// logs its own "Duplicate metrics audit revision detected" ERROR, so it is detectable.
				// (updateMetrics bumps metrics_revision in the same statement as the write --
				// ReleaseRepository, "SET metrics_revision = metrics_revision + 1".)
				// artifactFindings vs rollupFindings says which SUBSYSTEM lost them -- a product release's
				// findings come from its children, so artifactFindings=0 is normal there and only a drop in
				// rollupFindings is meaningful.
				// READING THE LINE: gathered=0, or resolved below gathered, means the artifacts VANISHED
				// from the release rather than losing findings in place -- note anyBomUnscanned can only be
				// set for an artifact that was actually gathered, so it reads false when there is nothing to
				// flag. If instead the artifacts are all present with metrics, look for the truncation probe
				// on this release (search: was wiped by an authoritative scan result). artifactFindings is a
				// PRE-MERGE sum, so it legitimately exceeds the release total once mergeWithByContent
				// dedupes. Both completeness states have been observed in production, so a gate on
				// scanIncomplete would only ever catch some of these.
				// The completeness flags ANSWERED that question, so it is no longer open. Measured over one
				// production night (2026-08-13 overnight, 59 loss lines): 51 carried scanIncomplete=true
				// and 8 carried false, so a scan-completeness guard could address at most 51/59 ~= 86%.
				// Most of the 8 are the gathered=0 shape (7 lines), i.e. a release that lost its artifact
				// list entirely. Note that is a DATA observation, not a code property: scanIncomplete is
				// (anyBomUnscanned || childrenIncomplete) && isScannableLifecycle, so a product with no
				// artifacts and an incomplete child can be gathered=0 AND scanIncomplete=true. Keep the
				// flags -- they are what separates the two populations.
				int hadFindings = countFindings(originalMetrics);
				int nowFindings = countFindings(rmd);
				// TOTAL collapse, not any shrink. A partial drop is remediation, a VEX suppression, or the
				// alias/dedup collapse inside processReleaseMetricsDto -- all legitimate, all common, and
				// paging on them would drown the monitored channel. Everything reaching zero is the shape
				// that flaps, and it covers BOTH reachable causes: the artifact list emptied (gathered=0)
				// and the artifacts present but contributing nothing.
				boolean collapsedToZero = isTotalFindingCollapse(hadFindings, nowFindings);
				if (nowFindings < hadFindings) {
					recordFindingLoss(hadFindings, nowFindings, collapsedToZero, scanIncomplete,
							!isScannableLifecycle(rd.getLifecycle()));
				}
				// A dangling reference is a SEPARATE condition and gets its own line below -- it is not a
				// loss, and OR-ing it in here produced "[METRICS-LOSS] findings 451 -> 451" on releases that
				// lost nothing. Measured on the sandbox: 11 of 424 release->artifact references point at
				// rows that do not resolve, on releases with entirely healthy metrics.
				// ERROR-log a per-release loss ONLY for a SCANNABLE (ASSEMBLED+) release. A collapse on a
				// sub-ASSEMBLED release (PENDING = CI-created, DRAFT = manual edit) is expected pre-release
				// churn -- the artifact is dereferenced on rebuild before the replacement lands -- and is
				// deliberately NOT held (holding sub-ASSEMBLED would form the unbounded fenced-draft
				// population, all-artifacts-gone-hold-design.md 5.1). ERROR-logging it just pages on benign
				// churn: production showed 100% of collapses were lifecycle=PENDING (gauge collapses ==
				// subAssembledCollapses). The gauge still counts these via subAssembledCollapses (recorded
				// above, unconditionally) for aggregate visibility; a real ASSEMBLED+ loss still emits here.
				if (collapsedToZero && isScannableLifecycle(rd.getLifecycle())) {
					log.error("[METRICS-LOSS] {} v{} lifecycle={} rev={} disagreeAtRev>={} findings={}->{} "
							+ "| anyBomUnscanned={} childrenIncomplete={} scanIncomplete={} "
							+ "| gathered={} resolved={} artifactFindings={} rollupFindings={} hasAnyBom={}",
							r.getUuid(), rd.getVersion(), rd.getLifecycle(), r.getMetricsRevision(), r.getMetricsRevision() + 1,
							hadFindings, nowFindings,
							anyBomUnscanned[0], childrenIncomplete, scanIncomplete,
							allReleaseArts.size(), artsResolved[0], artsFindings[0],
							rollupFindings, hasAnyBomArtifact);
					logLossProvenance(r, rd, originalMetrics, allReleaseArts);
				}
				sharedReleaseService.saveReleaseMetrics(r, rmd);
				markContainingProductsStale(rd);
				return true;
			}
			// TPF-129: the findings and firstScanned are as persisted; the BOM tally may still have moved
			// (a marker landed on or left a BOM of an already anchored release, a BOM was attached or
			// removed). Write it in place: no revision, no audit row, no product push (products do not
			// read it). Absent on a legacy row is a backfill, not a change: stamped, but no trigger pass
			// for it. originalMetrics is non-null here: rmd.equals(null) is false.
			BomScanTally stored = originalMetrics.getBomScan();
			boolean tallyChanged = stored != null && !tally.equals(stored);
			if (stored == null || tallyChanged) {
				repository.stampBomScanTally(r.getUuid(), Utils.OM.writeValueAsString(tally));
			}
			if (!scanIncomplete) {
				// Complete + unchanged: settle by stamping lastScanned so the release
				// leaves the BY_UPDATE finder. While the scan is still incomplete we skip
				// the touch entirely -- touchReleaseLastScanned bumps last_updated_date and
				// lastScanned together, which would evict the release before the pending
				// child/BOM finishes and strand it in "Scan pending".
				sharedReleaseService.touchReleaseLastScanned(r.getUuid());
			}
			return tallyChanged;
		}
		return false;
	}

	// ---- hourly finding-loss gauge -------------------------------------------------------------
	// [METRICS-LOSS] fires only on a TOTAL collapse, deliberately: the "any shrink" version of that
	// predicate would have fired 4544 times against production history without once catching the shape
	// it exists for. That leaves PARTIAL losses completely invisible, so nobody knows how big that
	// population is. Since ERROR is the only log level this instance retains, per-release partial
	// reporting is not an option -- it would flood the sole alerting channel. An instance-wide gauge,
	// emitted at most hourly, sizes the population without naming releases. Same idiom as
	// [METRICS-BACKLOG] in ReleaseService.
	private final AtomicLong lossGaugeReleases = new AtomicLong();
	private final AtomicLong lossGaugeFindings = new AtomicLong();
	private final AtomicLong lossGaugeTotalCollapses = new AtomicLong();
	// Collapses on a sub-ASSEMBLED release (PENDING = CI-created, DRAFT = manual edit). These emit finding
	// changes but are deliberately NOT held -- holding them would form the unbounded fenced-draft population
	// (see all-artifacts-gone-hold-design.md 5.1). Counted as a subset of collapses so the gauge shows how
	// much of the loss volume is expected pre-release churn versus an ASSEMBLED+ collapse worth paging on.
	private final AtomicLong lossGaugeSubAssembledCollapses = new AtomicLong();
	private final AtomicLong lossGaugeScanIncomplete = new AtomicLong();
	private final AtomicReference<Instant> lastLossGaugeReport = new AtomicReference<>();
	private static final Duration LOSS_GAUGE_INTERVAL = Duration.ofHours(1);

	// Per-window budget for the PER-RELEASE loss pair ([METRICS-LOSS] + [METRICS-LOSS-PROVENANCE]).
	// Without it the pair is bounded only by the compute batch -- relizaprops.metricsComputeBatch (default 102) per
	// per-minute tick, i.e. thousands of releases an hour -- so a mass event (a Dependency-Track outage,
	// a sweep returning empty) would flood the ONLY alerting channel during exactly the incident the
	// probe exists to diagnose. Past the budget the releases are still counted and reported in aggregate
	// by the gauge, which also prints how many pairs were dropped.
	private static final int LOSS_PAIR_LINES_PER_WINDOW = 20;
	private final AtomicInteger lossPairBudget = new AtomicInteger(LOSS_PAIR_LINES_PER_WINDOW);
	private final AtomicLong lossPairSuppressed = new AtomicLong();

	// ---- hourly stall gauge --------------------------------------------------------------------
	// Same shape and the same reasoning as the loss gauge: bounded output regardless of how large the
	// stalled population turns out to be.
	private static final int STALL_ATTEMPTS_THRESHOLD = 24;
	private static final Duration STALL_GAUGE_INTERVAL = Duration.ofHours(1);
	private final AtomicLong stallObservations = new AtomicLong();
	private final AtomicInteger stallMaxAttempts = new AtomicInteger();
	// Insertion-ordered: the first SAMPLE_LIMIT releases recorded in the window, each with the reason of
	// its latest observation. Guarded by its own monitor: the metrics workers and the scheduler threads
	// all record into it.
	private final Map<UUID, StallDetail> stallSample = new LinkedHashMap<>();
	private final AtomicReference<Instant> lastStallReport = new AtomicReference<>();
	// Children re-queued by a product at the backoff cap (TPF-68), reported and reset on the stall line.
	private final AtomicLong childNudges = new AtomicLong();
	/** UUIDs listed per cause on the stall line; the rest are counted as (+N more). */
	static final int STALL_DETAIL_UUID_LIMIT = 3;
	/** Bound of every statement of one blocker explain, a SET LOCAL statement_timeout text. */
	static final String STALL_EXPLAIN_STATEMENT_TIMEOUT = "5s";
	/** Wall-clock bound of all blocker explains of one window; an explain not done by then reads UNAVAILABLE. */
	static final Duration STALL_EXPLAIN_BUDGET = Duration.ofSeconds(20);
	/** The blocker= value of an explain that failed, timed out, or did not run. */
	static final String STALL_BLOCKER_UNAVAILABLE = "UNAVAILABLE";
	// Not final, so a test can shorten the budget and put its own Executors in. The report executor
	// takes the line of a window that needs explains off the compute thread (one window at a time); the
	// explain executor runs the explains themselves so the report can stop waiting on one at the budget.
	private Duration stallExplainBudget = STALL_EXPLAIN_BUDGET;
	private Executor stallReportExecutor = daemonExecutor("metrics-stall-report-", 1);
	private Executor stallExplainExecutor = daemonExecutor("metrics-stall-explain-", SAMPLE_LIMIT);

	// TPF-272: the pushes whose product row was locked at the hand-off. Two daemon threads, as the
	// metrics workers are (ReleaseService.computeMetricsForReleaseListParallel); at most
	// MAX_PENDING_PRODUCT_PUSHES queued. Built here and not in @PostConstruct so a service made with
	// new in a unit test has one; its threads start on first use. Not final, so a unit test can put
	// its own Executor in.
	private static final int PRODUCT_PUSH_WORKERS = 2;
	private static final int MAX_PENDING_PRODUCT_PUSHES = 1000;
	private final Set<UUID> pendingProductPushes = ConcurrentHashMap.newKeySet();
	private Executor productPushExecutor = new ThreadPoolExecutor(PRODUCT_PUSH_WORKERS, PRODUCT_PUSH_WORKERS,
			0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(MAX_PENDING_PRODUCT_PUSHES), runnable -> {
				Thread t = new Thread(runnable);
				t.setName("metrics-push-" + t.threadId());
				t.setDaemon(true);
				return t;
			});

	// TPF-272: when this instance last nudged each child (TPF-68), so a child is nudged at most once per
	// CHILD_NUDGE_INTERVAL however often its product is computed (the eager product pass computes a
	// product at the cap whenever a child of it was processed, fence or not). In memory: a restart or
	// another instance can nudge once more, never more often than once per interval each.
	// Qualified: the backoff constants are declared further down, and a simple name here is a forward reference.
	private static final Duration CHILD_NUDGE_INTERVAL =
			Duration.ofSeconds(ReleaseMetricsComputeService.METRICS_BACKOFF_MAX_SECONDS);
	private static final int MAX_RECENT_CHILD_NUDGES = 10_000;
	private final Map<UUID, Instant> recentChildNudges = new ConcurrentHashMap<>();

	/**
	 * Fence a release that cannot finish its compute yet -- a child without firstScanned (the TPF-271
	 * readiness gate), a held gather whose BOM is still unscanned (the swap shape of the release-level
	 * hold), or an unscanned BOM / incomplete child -- out of the metrics finders for an escalating
	 * interval, and surface the aggregate once it has been stuck past the threshold. The held gather
	 * with NOTHING gathered (ALL_ARTIFACTS_GONE) is not fenced here since 2026-12-09: a retry cannot
	 * change it, so it is parked instead (ReleaseRepository.recordMetricsHeldEmpty) and never reaches
	 * the stall line.
	 *
	 * <p>The fence itself is by-design silent (waiting on an external event is normal), but a release
	 * incomplete for ~a day of hourly retries is stuck on something that will not arrive by itself -- a
	 * BOM artifact that never reached scanning (a 2026-07-12 production incident sat like this for 11
	 * days / 266 attempts). This replaces a per-release WARN: it was invisible (the instance this matters
	 * on retains ERROR only), and the per-release form could not be raised to ERROR safely because its
	 * volume is the size of the stalled population -- the very thing nobody knows and this line exists to
	 * measure. An aggregate answers "how many are stuck?" at one line per window whatever the answer is.
	 *
	 * <p>Shared by the three fence sites so they cannot drift; each passes why it fences, built only
	 * once the release is past the threshold (from facts the compute already holds: no query). The
	 * attempt count is read AFTER recording the increment (the DB update does not mutate the in-memory
	 * entity), matching the previous inline behaviour.
	 */
	private void fenceIncompleteCompute(Release r, Supplier<StallDetail> why) {
		repository.recordMetricsComputeIncomplete(r.getUuid(),
				nextMetricsComputeBackoffSeconds(r.getFlowControl()));
		FlowControl fc = r.getFlowControl();
		int attempts = (fc != null && fc.metricsComputeFailureCount() != null)
				? fc.metricsComputeFailureCount() : 0;
		if (attempts >= STALL_ATTEMPTS_THRESHOLD) {
			recordStalledCompute(r.getUuid(), attempts, why.get());
		}
	}

	/**
	 * Count one stalled compute and emit the aggregate when the window elapses.
	 *
	 * <p>{@code stalledComputes} counts OBSERVATIONS, not distinct releases, and is named for what it
	 * is. With the backoff capped at an hour a stuck release is recomputed roughly once per hour, so
	 * over an hour-long window the two are close -- but a release whose fence keeps being cleared (every
	 * containing product is touched on each child metrics change) is counted more than once, so treat it
	 * as an upper bound on the population and read {@code sample} for identities.
	 *
	 * <p>The line, ONE per window at ERROR; the fields before {@code sample} are unchanged:
	 * <pre>
	 * [METRICS-STALLED] windowSec=N stalledComputes=N maxAttempts=N childNudges=N sample=[ENTRY; ENTRY; ...]
	 * ENTRY = releaseUuid CAUSE [CAUSE] [blocker=STATE]
	 * CAUSE = REASON [gathered=N] [children|boms=[uuid,uuid,uuid]] [(+N more)]
	 * </pre>
	 * REASON is a {@link StallReason} name; at most {@link #STALL_DETAIL_UUID_LIMIT} uuids are listed per
	 * cause and {@code (+N more)} counts the rest; {@code gathered} (HELD_EMPTY_GATHER only) is the number
	 * of artifacts the gather returned, always 1 or more since a hold with nothing gathered is parked
	 * instead of fenced (it logs [METRICS-HELD-EMPTY] once per park and is never sampled here).
	 * {@code blocker} is present when a cause names a BOM (BOM_UNSCANNED,
	 * HELD_EMPTY_GATHER with BOMs): the {@link ArtifactScanState} of the first BOM listed, as the scan-status
	 * explainer reads it at emit time, or UNAVAILABLE. Only uuids, enum names and counts: no user text.
	 * Example:
	 * <pre>
	 * sample=[96caad0e-... BOM_UNSCANNED boms=[d333...] blocker=BLOCKED_ON_COVERAGE; 1f0e... CHILD_WITHOUT_FIRST_SCANNED children=[a1..,b2..,c3..] (+2 more); 77ab... HELD_EMPTY_GATHER gathered=1 boms=[e44f...] blocker=UNMAPPED]
	 * </pre>
	 */
	private void recordStalledCompute(UUID releaseUuid, int attempts, StallDetail detail) {
		stallObservations.incrementAndGet();
		stallMaxAttempts.accumulateAndGet(attempts, Math::max);
		synchronized (stallSample) {
			// A release already sampled keeps its place and takes its latest reason.
			if (stallSample.containsKey(releaseUuid) || stallSample.size() < SAMPLE_LIMIT) {
				stallSample.put(releaseUuid, detail);
			}
		}
		Instant last = lastStallReport.get();
		Instant now = Instant.now();
		if (null == last) {
			// First observation since boot opens the window rather than emitting a one-sample summary.
			lastStallReport.compareAndSet(null, now);
			return;
		}
		if (last.isBefore(now.minus(STALL_GAUGE_INTERVAL)) && lastStallReport.compareAndSet(last, now)) {
			Map<UUID, StallDetail> sample;
			synchronized (stallSample) {
				sample = new LinkedHashMap<>(stallSample);
				stallSample.clear();
			}
			emitStallLine(new StallWindow(Duration.between(last, now).toSeconds(), stallObservations.getAndSet(0),
					stallMaxAttempts.getAndSet(0), childNudges.getAndSet(0), sample));
		}
	}

	/** One closed stall window: the counters as they were reset, and the sample. */
	private record StallWindow(long windowSec, long stalledComputes, int maxAttempts, long childNudges,
			Map<UUID, StallDetail> sample) {}

	/**
	 * Log the window's line. A window with no BOM to explain logs here, on the caller's thread. One with
	 * BOMs to explain hands the line to the report executor, so the explains never run on the compute
	 * path (which holds the release's row lock); if a report is still running, this one logs at once with
	 * every blocker UNAVAILABLE.
	 */
	private void emitStallLine(StallWindow w) {
		if (w.sample().values().stream().noneMatch(d -> null != d.explainBom())) {
			logStallLine(w, Map.of());
			return;
		}
		try {
			stallReportExecutor.execute(() -> {
				Map<UUID, String> blockers = Map.of();
				try {
					blockers = explainStallBlockers(w.sample());
				} catch (RuntimeException e) {
					log.warn("[METRICS-STALLED] blocker explain failed; the line reports blocker=UNAVAILABLE", e);
				}
				logStallLine(w, blockers);
			});
		} catch (RejectedExecutionException e) {
			logStallLine(w, Map.of());
		}
	}

	private void logStallLine(StallWindow w, Map<UUID, String> blockers) {
		log.error("[METRICS-STALLED] windowSec={} stalledComputes={} maxAttempts={} childNudges={} sample={}",
				w.windowSec(), w.stalledComputes(), w.maxAttempts(), w.childNudges(),
				renderStallSample(w.sample(), blockers));
	}

	/**
	 * The blocker of each sampled BOM to explain, keyed by the BOM: the explain's ArtifactScanState name, or
	 * UNAVAILABLE when it threw, found no artifact, was rejected, or did not finish within what is left of
	 * {@code stallExplainBudget}. At most SAMPLE_LIMIT explains (one per sampled release), once per window.
	 */
	Map<UUID, String> explainStallBlockers(Map<UUID, StallDetail> sample) {
		Map<UUID, String> out = new LinkedHashMap<>();
		long deadline = System.nanoTime() + stallExplainBudget.toNanos();
		for (StallDetail d : sample.values()) {
			UUID bom = d.explainBom();
			if (null == bom || out.containsKey(bom)) continue;
			String blocker = STALL_BLOCKER_UNAVAILABLE;
			long remaining = deadline - System.nanoTime();
			if (remaining > 0) {
				CompletableFuture<ArtifactScanState> f = null;
				try {
					f = CompletableFuture.supplyAsync(() -> explainStallBlocker(bom), stallExplainExecutor);
					ArtifactScanState state = f.get(remaining, TimeUnit.NANOSECONDS);
					if (null != state) blocker = state.name();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					out.put(bom, blocker);
					break;
				} catch (Exception e) {
					if (null != f) f.cancel(true);
					log.warn("[METRICS-STALLED] blocker of BOM {} unavailable: {}", bom, e.toString());
				}
			}
			out.put(bom, blocker);
		}
		return out;
	}

	/**
	 * The scan state of one BOM by the read-only explainer the UI's artifactScanStatus uses
	 * (SyntheticSbomService.explainArtifactScanStatus), in its own read-only transaction with every
	 * statement bounded by STALL_EXPLAIN_STATEMENT_TIMEOUT. Its reads are the map row by artifact uuid, the
	 * org's buckets, the canonical's component rows by (org, canonical) and the components by primary key,
	 * all indexed; the bound is for the org whose buckets are large. Null when the artifact is gone.
	 */
	ArtifactScanState explainStallBlocker(UUID bomUuid) {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);
		tx.setReadOnly(true);
		tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		return tx.execute(status -> {
			entityManager.createNativeQuery("SET LOCAL statement_timeout = '"
					+ STALL_EXPLAIN_STATEMENT_TIMEOUT + "'").executeUpdate();
			Optional<ArtifactData> ad = artifactService.getArtifactData(bomUuid);
			return ad.isEmpty() ? null : syntheticSbomService.explainArtifactScanStatus(ad.get()).state();
		});
	}

	/** The sample as the stall line prints it (see recordStalledCompute for the format). */
	static String renderStallSample(Map<UUID, StallDetail> sample, Map<UUID, String> blockers) {
		return sample.entrySet().stream()
				.map(e -> e.getKey() + " " + e.getValue().render(blockers))
				.collect(Collectors.joining("; ", "[", "]"));
	}

	/** What the uuids a stall cause lists are. */
	enum StallSubject {
		CHILDREN("children"),
		BOMS("boms");

		private final String key;

		StallSubject(String key) {
			this.key = key;
		}
	}

	/** Why a release is in the [METRICS-STALLED] sample: the fence site that recorded it. */
	enum StallReason {
		/** TPF-271 readiness gate: a scanned child of this product has no firstScanned. */
		CHILD_WITHOUT_FIRST_SCANNED(StallSubject.CHILDREN),
		/**
		 * The release-level hold, swap shape: a leaf that had findings gathers artifacts that carry none
		 * while a BOM of them is unscanned. The hold with nothing gathered is parked, not fenced, so it
		 * never reaches the stall line (2026-12-09); the name is kept so the line's vocabulary is stable.
		 */
		HELD_EMPTY_GATHER(StallSubject.BOMS),
		/** Scan incomplete: a scan-input BOM of the release has no firstScanned. */
		BOM_UNSCANNED(StallSubject.BOMS),
		/** Scan incomplete: the child rollup has no firstScanned. Defensive since the TPF-271 gate. */
		CHILDREN_INCOMPLETE(StallSubject.CHILDREN);

		private final StallSubject subject;

		StallReason(StallSubject subject) {
			this.subject = subject;
		}
	}

	/**
	 * One reason a release is stuck: the first STALL_DETAIL_UUID_LIMIT uuids of what it waits on, how many
	 * there are, and, for HELD_EMPTY_GATHER only, how many artifacts the gather returned (null otherwise).
	 */
	record StallCause(StallReason reason, List<UUID> uuids, int total, Integer gathered) {

		static StallCause ofUuids(StallReason reason, List<UUID> all) {
			return new StallCause(reason, capped(all), all.size(), null);
		}

		static StallCause heldEmptyGather(int gathered, List<UUID> unscannedBoms) {
			return new StallCause(StallReason.HELD_EMPTY_GATHER, capped(unscannedBoms), unscannedBoms.size(), gathered);
		}

		private static List<UUID> capped(List<UUID> all) {
			return List.copyOf(all.subList(0, Math.min(all.size(), STALL_DETAIL_UUID_LIMIT)));
		}

		String render() {
			StringBuilder sb = new StringBuilder(reason.name());
			if (null != gathered) sb.append(" gathered=").append(gathered);
			if (!uuids.isEmpty()) {
				sb.append(' ').append(reason.subject.key).append("=[")
						.append(uuids.stream().map(UUID::toString).collect(Collectors.joining(","))).append(']');
			}
			if (total > uuids.size()) sb.append(" (+").append(total - uuids.size()).append(" more)");
			return sb.toString();
		}
	}

	/** Why one sampled release is stuck: its causes, in the order the fence site found them. */
	record StallDetail(List<StallCause> causes) {

		StallDetail {
			causes = List.copyOf(causes);
		}

		static StallDetail of(StallCause cause) {
			return new StallDetail(List.of(cause));
		}

		/** The first BOM a cause lists, the one the blocker explain reads; null when no cause lists a BOM. */
		UUID explainBom() {
			for (StallCause c : causes) {
				if (StallSubject.BOMS == c.reason().subject && !c.uuids().isEmpty()) return c.uuids().get(0);
			}
			return null;
		}

		String render(Map<UUID, String> blockers) {
			String out = causes.stream().map(StallCause::render).collect(Collectors.joining(" "));
			UUID bom = explainBom();
			return null == bom ? out : out + " blocker=" + blockers.getOrDefault(bom, STALL_BLOCKER_UNAVAILABLE);
		}
	}

	/** The uuids of the children on the list with no metrics or no firstScanned, the rollup's own test. */
	static List<UUID> childrenWithoutFirstScanned(List<ReleaseData> scannedChildren) {
		List<UUID> out = new ArrayList<>();
		for (ReleaseData child : scannedChildren) {
			if (null == child.getMetrics() || null == child.getMetrics().getFirstScanned()) out.add(child.getUuid());
		}
		return out;
	}

	private static Executor daemonExecutor(String namePrefix, int queueCapacity) {
		return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity),
				runnable -> {
					Thread t = new Thread(runnable);
					t.setName(namePrefix + t.threadId());
					t.setDaemon(true);
					return t;
				});
	}

	/**
	 * Record one finding loss for the hourly gauge, then emit if the window has elapsed.
	 *
	 * <p>{@code releasesLosingFindings} is an UPPER BOUND and is labelled as one in the output: it counts
	 * any drop in raw list size, which the alias organizer and both dedup passes can produce on a release
	 * that lost nothing. {@code totalCollapses} is the reliable subset (the population [METRICS-LOSS]
	 * already reports per release), and {@code withScanIncomplete} is the discriminator worth watching --
	 * it is the shape the whole incomplete-scan investigation is about.
	 */
	private void recordFindingLoss(int had, int now, boolean totalCollapse, boolean scanIncomplete,
			boolean subAssembled) {
		lossGaugeReleases.incrementAndGet();
		lossGaugeFindings.addAndGet(Math.max(0, had - now));
		if (totalCollapse) {
			lossGaugeTotalCollapses.incrementAndGet();
			if (subAssembled) {
				lossGaugeSubAssembledCollapses.incrementAndGet();
			}
		}
		if (scanIncomplete) {
			lossGaugeScanIncomplete.incrementAndGet();
		}
		Instant last = lastLossGaugeReport.get();
		Instant now_ = Instant.now();
		if (null == last) {
			// First loss since boot: start the window rather than emitting a one-sample summary.
			lastLossGaugeReport.compareAndSet(null, now_);
			return;
		}
		if (last.isBefore(now_.minus(LOSS_GAUGE_INTERVAL)) && lastLossGaugeReport.compareAndSet(last, now_)) {
			long collapses = lossGaugeTotalCollapses.getAndSet(0);
			long scanIncompleteCount = lossGaugeScanIncomplete.getAndSet(0);
			long anyDrop = lossGaugeReleases.getAndSet(0);
			long findingsLost = lossGaugeFindings.getAndSet(0);
			long suppressed = lossPairSuppressed.getAndSet(0);
			long subAssembledCollapses = lossGaugeSubAssembledCollapses.getAndSet(0);
			lossPairBudget.set(LOSS_PAIR_LINES_PER_WINDOW);
			// Nothing worth paging for: releasesAnyDrop alone counts benign alias/dedup shrinkage, so
			// emitting on it would train the sole alerting channel on a healthy instance.
			if (0 == collapses && 0 == scanIncompleteCount) {
				return;
			}
			// windowSec is MEASURED, not the constant: the gauge emits on the next loss, so a quiet
			// period makes the real window longer than LOSS_GAUGE_INTERVAL and a fixed denominator
			// would under-report the rate. releasesAnyDrop names its own upper-bound semantics.
			log.error("[METRICS-LOSS-GAUGE] windowSec={} releasesAnyDrop={} collapses={} subAssembledCollapses={} "
					+ "scanIncomplete={} findingsLost={} suppressedPairs={}",
					Duration.between(last, now_).toSeconds(), anyDrop, collapses, subAssembledCollapses,
					scanIncompleteCount, findingsLost, suppressed);
		}
	}

	/**
	 * Second line of the finding-loss probe: WHERE the lost findings came from, and WHAT is attached now.
	 *
	 * <p>The customer instance has no SQL and no kubectl access, so log output is the only channel and the
	 * existing [METRICS-LOSS] line has taken the investigation as far as counts can. It establishes that a
	 * release with ONE gathered, resolved, never-scanned BOM dropped its whole finding set -- but not
	 * whether that BOM is the same artifact that used to carry the findings. Those two possibilities need
	 * opposite fixes: an artifact SWAP is a release/SCE wiring problem, while the same artifact losing its
	 * findings in place is an artifact-metrics problem.
	 *
	 * <p>The persisted findings already answer it. Every finding carries {@code sources[].artifact} -- the
	 * artifact that produced it -- so the artifacts behind the LOST findings can be compared against the
	 * set gathered now. Disjoint means swapped; overlapping means lost in place.
	 *
	 * <p>Also prints what {@code gatherReleaseArtifacts} deliberately forgets: which of its three owners
	 * (the release's own list, the source-code-entry, a variant's outbound deliverables) contributed each
	 * artifact. Production shows sibling components at IDENTICAL versions losing findings in the same
	 * second, which is the signature of a SHARED source-code-entry -- an SCE is canonical per (vcs, commit)
	 * -- but the current line cannot confirm it because ownership is erased by the union.
	 *
	 * <p>Fires only where [METRICS-LOSS] already fires (a total collapse), so it adds no new log volume,
	 * and every list is bounded by SAMPLE_LIMIT.
	 */
	private void logLossProvenance(Release r, ReleaseData rd, ReleaseMetricsDto originalMetrics,
			Set<UUID> gatheredNow) {
		try {
			// Artifacts credited with the findings that were just lost.
			Set<UUID> lostFrom = new LinkedHashSet<>();
			int[] attributed = { 0, 0 };
			collectSourceArtifacts(originalMetrics, lostFrom, attributed);
			// Artifacts that BOTH resolve and can carry findings: tells "replaced by another BOM" from
			// "the BOM went and only a VDR/signature remains", and a deleted row from a lost finding set.
			Set<UUID> resolvedFindingCapable = new LinkedHashSet<>();
			for (ArtifactData fad : artifactService.getArtifactDataListLight(gatheredNow)) {
				if (ArtifactType.BOM == fad.getType()) {
					resolvedFindingCapable.add(fad.getUuid());
				}
			}
			boolean rollupLoss = null != rd.getParentReleases() && !rd.getParentReleases().isEmpty();
			String verdict = lossVerdict(lostFrom, gatheredNow, resolvedFindingCapable, rollupLoss);
			// For a release that gathered nothing, the next question is whether the artifacts that used
			// to carry the findings still EXIST. Rows still present means the release was de-referenced
			// (its artifact list was emptied); rows gone means the artifacts were deleted underneath it.
			// Those are different bugs and the counts cannot separate them.
			String lostFromState = "";
			if ("ALL_ARTIFACTS_GONE".equals(verdict)) {
				int stillExist = 0;
				for (UUID aid : lostFrom) {
					if (artifactService.getArtifactData(aid).isPresent()) stillExist++;
				}
				lostFromState = " lostFromStillExist=" + stillExist + "/" + lostFrom.size()
						+ " (" + (stillExist == lostFrom.size() ? "DEREFERENCED" : "ROWS_DELETED") + ")";
			}

			// Ownership, re-derived: gatherReleaseArtifacts unions three owners and returns a flat set.
			Set<UUID> ownRelease = (null != rd.getArtifacts()) ? new LinkedHashSet<>(rd.getArtifacts())
					: new LinkedHashSet<>();
			Set<UUID> ownSce = new LinkedHashSet<>();
			if (null != rd.getSourceCodeEntry()) {
				getSourceCodeEntryService.getSourceCodeEntryData(rd.getSourceCodeEntry())
						.ifPresent(sce -> sce.getArtifacts().stream()
								.filter(a -> a.componentUuid() == null
										|| rd.getComponent().equals(a.componentUuid()))
								.forEach(a -> ownSce.add(a.artifactUuid())));
			}

			// Age of each gathered artifact against the release, which distinguishes "attached late"
			// from "there all along" -- the artifact/release timing question the counts cannot answer.
			List<String> artDetail = new ArrayList<>();
			for (UUID aid : gatheredNow) {
				if (artDetail.size() >= SAMPLE_LIMIT) break;
				var oad = artifactService.getArtifactData(aid);
				if (oad.isEmpty()) {
					artDetail.add(aid + ":UNRESOLVED");
					continue;
				}
				ArtifactData ad = oad.get();
				String owner = ownRelease.contains(aid) ? "REL" : (ownSce.contains(aid) ? "SCE" : "DELIV");
				ReleaseMetricsDto am = ad.getMetrics();
				// created vs touched vs the release's own dates: an artifact TOUCHED long after the
				// release was created is an attach/replace after the fact, which is a different story
				// from one that has been there since the build. The counts cannot separate them.
				artDetail.add(aid + ":" + owner + ":" + ad.getType()
						+ ":created=" + ad.getCreatedDate()
						+ ":touched=" + ad.getUpdatedDate()
						+ ":firstScanned=" + (null == am ? "n/a" : am.getFirstScanned())
						+ ":lastScanned=" + (null == am ? "n/a" : am.getLastScanned())
						+ ":findings=" + countFindings(am));
			}

			// Who touched the artifact wiring, from the release's own trail. WhoUpdated.createdType
			// separates a human (MANUAL) from CI (API) from the system (AUTO).
			//
			// READ THE ABSENCE CAREFULLY -- an earlier version of this comment got it backwards and the
			// sandbox calibration then confirmed the wrong reading. ReleaseService writes NO
			// ReleaseUpdateAction.REMOVED event anywhere: replaceArtifact removes the old uuid and records
			// only ADDED for the new one, and SCE- and deliverable-level artifact changes write no
			// release-scoped event at all. So "no recent event" does NOT mean a wholesale record_data
			// overwrite. It means the change did not come through a release-DIRECT path -- which leaves
			// an SCE or deliverable mutation (the shared-SCE fan-out hypothesis) or a direct write, and
			// those are NOT distinguished here. A recent ADDED naming the currently attached artifact is
			// the positive signal: that is a release-direct attach or replace, with its actor.
			List<String> artifactEvents = new ArrayList<>();
			if (null != rd.getUpdateEvents()) {
				rd.getUpdateEvents().stream()
						.filter(e -> ReleaseData.ReleaseUpdateScope.ARTIFACT == e.rus())
						.sorted((a, b) -> b.date().compareTo(a.date()))
						.limit(SAMPLE_LIMIT)
						.forEach(e -> artifactEvents.add(e.rua() + ":" + e.objectId() + ":" + e.date()
								+ ":by=" + (null == e.wu() ? "n/a" : e.wu().getCreatedType())
								+ "/" + (null == e.wu() ? "n/a" : e.wu().getLastUpdatedBy())));
			}

			// Field names are abbreviated deliberately: the line repeats per loss and every term is
			// defined on this method, not in the log. lostFrom = artifacts credited with the findings
			// that just went; now = what is attached at this instant; owners = r(elease)/s(ce)/d(eliverable).
			log.error("[METRICS-LOSS-PROVENANCE] {} v{} lifecycle={} verdict={} lostFrom={} now={} owners=r{}/s{}/d{} "
					+ "relCreated={} relTouched={} sce={} arts={} artEvents={}",
					r.getUuid(), rd.getVersion(), rd.getLifecycle(), verdict + lostFromState,
					bounded(lostFrom), bounded(gatheredNow),
					ownRelease.size(), ownSce.size(),
					Math.max(0, gatheredNow.size() - ownRelease.size() - ownSce.size()),
					rd.getCreatedDate(), r.getLastUpdatedDate(), rd.getSourceCodeEntry(), artDetail,
					artifactEvents.isEmpty() ? "NONE_RECORDED" : artifactEvents);
		} catch (Exception e) {
			// A diagnostic must never be able to fail the compute it is describing -- but it must also
			// not fail SILENTLY. This instance retains ERROR only, so at WARN a broken probe would show
			// up as a [METRICS-LOSS] line with no companion and no explanation. Fires only when the probe
			// itself is broken, so the volume is nil.
			log.error("[METRICS-LOSS-PROVENANCE] release {}: probe failed", r.getUuid(), e);
		}
	}

	/**
	 * The provenance verdict, as a pure function so a test can exercise the SHIPPED ladder rather than a
	 * copy of it. ORDER IS LOAD-BEARING: {@code disjoint(anything, EMPTY)} is trivially true, so the
	 * empty-gather case must be decided before disjointness or a release that lost its whole artifact
	 * list reports as a swap and sends the reader hunting a replacement that never existed.
	 */
	static String lossVerdict(Set<UUID> lostFrom, Set<UUID> gatheredNow, Set<UUID> resolvedFindingCapable,
			boolean rollupLoss) {
		// PRODUCT ROLLUP FIRST. A product's findings come from its children, and the rollup KEEPS each
		// child's sources[].artifact -- so lostFrom is a list of CHILD artifacts while gatheredNow is the
		// product's own set, normally empty. Without this rung every product loss reports
		// ALL_ARTIFACTS_GONE, i.e. "its artifact list was emptied", about a release that never had one,
		// and sends the reader to artifact wiring when the defect is one level down.
		if (rollupLoss) {
			return "PRODUCT_ROLLUP";
		}
		if (lostFrom.isEmpty()) {
			return "NO_SOURCE_ATTRIBUTION";
		}
		if (gatheredNow.isEmpty()) {
			// disjoint(anything, EMPTY) is trivially true, so this MUST precede the disjointness rung or
			// a release that lost its whole list reports as a swap.
			return "ALL_ARTIFACTS_GONE";
		}
		// Still listed but the ROW is gone. gatheredNow is the pre-resolution gather set, so without this
		// rung a deleted artifact whose uuid survives in the list satisfies containsAll and reports as
		// LOST_IN_PLACE -- pointing at artifact metrics for what is a row deletion.
		if (gatheredNow.containsAll(lostFrom) && Collections.disjoint(lostFrom, resolvedFindingCapable)) {
			return "LOST_ARTIFACT_ROW_MISSING";
		}
		if (gatheredNow.containsAll(lostFrom)) {
			return "SAME_ARTIFACT_LOST_IN_PLACE";
		}
		if (!Collections.disjoint(lostFrom, gatheredNow)) {
			return "PARTIAL_OVERLAP";
		}
		// Disjoint. Only call it a SWAP if something that could actually carry findings replaced it --
		// otherwise a leftover VDR snapshot or SCE signature reads as a replacement that never happened.
		return resolvedFindingCapable.isEmpty() ? "ARTIFACTS_GONE_NON_BOM_REMAIN" : "ARTIFACTS_SWAPPED";
	}

	/** Distinct artifacts credited as the SOURCE of any finding in the snapshot. */
	private void collectSourceArtifacts(ReleaseMetricsDto m, Set<UUID> out, int[] attributed) {
		if (null == m) {
			return;
		}
		if (null != m.getVulnerabilityDetails()) {
			m.getVulnerabilityDetails().forEach(v -> addSources(v.sources(), out, attributed));
		}
		if (null != m.getViolationDetails()) {
			m.getViolationDetails().forEach(v -> addSources(v.sources(), out, attributed));
		}
		if (null != m.getWeaknessDetails()) {
			m.getWeaknessDetails().forEach(w -> addSources(w.sources(), out, attributed));
		}
	}

	/**
	 * {@code attributed} is [withArtifact, total] over findings. Null-artifact sources are minted
	 * routinely (enrichSourcesWithRelease stamps a release-only source for rollup findings and for any
	 * finding arriving without sources), so a verdict can otherwise rest on a tiny attributed minority
	 * while reading as confident. The line prints the ratio so the reader can weigh it.
	 */
	private void addSources(Set<ReleaseMetricsDto.FindingSourceDto> sources, Set<UUID> out, int[] attributed) {
		attributed[1]++;
		if (null == sources) {
			return;
		}
		boolean any = false;
		for (ReleaseMetricsDto.FindingSourceDto src : sources) {
			if (null != src.artifact()) {
				out.add(src.artifact());
				any = true;
			}
		}
		if (any) {
			attributed[0]++;
		}
	}

	private static List<UUID> bounded(Set<UUID> uuids) {
		return uuids.stream().limit(SAMPLE_LIMIT).toList();
	}

	/**
	 * Does this transition wipe out every finding the release had?
	 *
	 * <p>Package-private so it can be asserted directly: this predicate is what protects the monitored
	 * ERROR channel, and it has already been wrong once -- it gated on "fewer than before", which is true of
	 * ordinary remediation, of a VEX suppression, and of the alias/dedup collapse that runs on this very
	 * path. Widening it back would flood production with nothing left to catch it.
	 *
	 * <p>Total collapse specifically, because a dedup pass cannot produce it: each collapse group yields at
	 * least one entry, so a non-empty set cannot dedup to empty.
	 */
	boolean isTotalFindingCollapse(int had, int now) {
		return now == 0 && had > 0;
	}

	/**
	 * Findings currently carried by a metrics snapshot, across all detail lists. Diagnostic use only.
	 *
	 * <p>Counts raw list SIZES, which is not the same as distinct findings: the same compute runs
	 * {@code organizeVulnerabilitiesWithAliases} / {@code deduplicateViolations} /
	 * {@code deduplicateWeaknesses}, all of which collapse entries. So a release that merely gained alias
	 * data can shrink here with nothing lost. That is why the loss probe fires only on a TOTAL collapse --
	 * a dedup pass cannot take a non-empty set to zero.
	 *
	 * <p>NOTE {@code computeReleaseMetricsOnNonRescan} is NOT probed, and the earlier claim that it "only
	 * stamps analysisState and cannot remove findings" is WRONG: it calls the same
	 * {@code processReleaseMetricsDto}, whose first three statements are the three collapses above. It can
	 * lose entries on a triage action. Left unprobed deliberately for now, but do not repeat that claim.
	 */
	int countFindings(ReleaseMetricsDto m) {
		if (null == m) {
			return 0;
		}
		int n = 0;
		if (null != m.getVulnerabilityDetails()) {
			n += m.getVulnerabilityDetails().size();
		}
		if (null != m.getViolationDetails()) {
			n += m.getViolationDetails().size();
		}
		if (null != m.getWeaknessDetails()) {
			n += m.getWeaknessDetails().size();
		}
		return n;
	}

	@Transactional
	protected boolean computeReleaseMetricsOnNonRescan(Release r) {
		// Acquire write lock to prevent concurrent modifications
		Optional<Release> lockedRelease = getReleaseWriteLocked(r.getUuid());
		if (lockedRelease.isEmpty()) {
			log.warn("Release {} no longer exists, skipping metrics computation", r.getUuid());
			return false;
		}
		r = lockedRelease.get();
		var rd = ReleaseData.dataFromRecord(r);
		// A release that is not computed has nothing to triage (task RD4-11); one that pins is (TPF-307).
		if (!componentKindPolicy.isComputedRelease(rd)) return false;
		if (null != rd.getMetrics()) {
			ReleaseMetricsDto originalMetrics = rd.getMetrics();
			ReleaseMetricsDto clonedMetrics = originalMetrics.clone();
			vulnAnalysisService.processReleaseMetricsDto(rd.getOrg(), r.getUuid(), AnalysisScope.RELEASE, clonedMetrics, directChildUuids(rd));
			stampKnownExploited(rd.getOrg(), clonedMetrics);
			// TPF-271: a triage write applies analyses only and never moves lastScanned: computeMetricsFromFacts
			// (in stampKnownExploited) defaulted a missing one to now, which would take a dirty row out of the pool.
			clonedMetrics.setLastScanned(storedLastScanned(originalMetrics));
			if (!clonedMetrics.equals(originalMetrics)) {
				rd.setMetrics(clonedMetrics);
				sharedReleaseService.saveReleaseMetrics(r, clonedMetrics);
				// TPF-208: a triage change of this release's stored metrics re-queues the
				// products that contain it, once this transaction commits, exactly as the rescan path
				// does after a changed result. Every analysis write (any scope, the KEV
				// re-gate) reaches this compute, so this is the one seam.
				markContainingProductsStale(rd);
				return true;
			} else if (originalMetrics.getFirstScanned() != null) {
				// Settle only releases whose initial scan has completed. Touching a
				// still-scan-pending release stamps lastScanned + last_updated_date
				// together, which evicts it from the BY_UPDATE finder before its BOM /
				// children finish -- and the rescan path (which owns firstScanned)
				// would never see it again. This non-rescan path runs on analysis
				// (triage) updates, which can land while the initial scan is pending.
				// TPF-208: and settle only a row that is already settled. This compute
				// applies analyses only and has not consumed what made a row dirty (a
				// product a changed child just pushed, a release waiting for its rescan),
				// so a dirty row is left queued for the tick that rescans it.
				repository.touchLastScannedIfSettled(r.getUuid());
			}
		}
		return false;
	}

	/**
	 * Batch-resolves KEV membership across every finding on {@code rmd} and
	 * rewrites each {@link VulnerabilityDto} with the probe result, then
	 * re-derives {@code kevCount} via {@code computeMetricsFromFacts()}.
	 *
	 * <p>One {@link KevAssertionService#filterKnownExploited} round trip for the
	 * whole release: candidate CVE ids (the primary id plus every CVE-shaped
	 * alias, normalized) are unioned across all findings, probed once, then a
	 * per-finding membership check stamps {@code knownExploited}. Mirrors the
	 * read-time batching in {@code KevDataFetcher}. Records are immutable, so we
	 * rebuild the list via {@link VulnerabilityDto#withKnownExploited}.
	 *
	 * <p>Guard: if no finding carries a CVE-shaped candidate id (e.g. a release
	 * with only GHSA/OSV findings), the probe is skipped entirely -- every
	 * finding is stamped {@code FALSE} without a DB call.
	 */
	private void stampKnownExploited(UUID orgUuid, ReleaseMetricsDto rmd) {
		applyKnownExploited(orgUuid, rmd);
		// Re-derive kevCount (and the other tallies) from the freshly stamped findings.
		rmd.computeMetricsFromFacts();
	}

	/**
	 * Stamps {@code knownExploited} onto {@code rmd}'s findings and NOTHING else.
	 *
	 * <p>Split out from {@link #stampKnownExploited} so read paths can stamp
	 * without the {@code computeMetricsFromFacts()} that follows it on the write
	 * path. That recompute is right when metrics are being (re)built, and wrong
	 * on a read: it rewrites the stored tallies from whatever detail lists happen
	 * to be loaded, and -- worse -- {@code computeMetricsFromFacts} ends with
	 * "if lastScanned is null, set it to now", which would invent a scan
	 * timestamp for an artifact that has never been scanned, changing on every
	 * request. See {@link #knownExploitedStampedCopy}.
	 */
	private void applyKnownExploited(UUID orgUuid, ReleaseMetricsDto rmd) {
		List<VulnerabilityDto> findings = rmd.getVulnerabilityDetails();
		if (findings == null || findings.isEmpty()) return;
		Set<String> allCandidates = new LinkedHashSet<>();
		for (VulnerabilityDto vuln : findings) {
			allCandidates.addAll(candidateCveIds(vuln));
		}
		Set<String> listed;
		if (orgUuid == null || allCandidates.isEmpty()) {
			// No org context or no CVE-shaped ids: nothing can match the
			// per-org KEV catalog.
			listed = Set.of();
		} else {
			listed = kevAssertionService.filterKnownExploited(orgUuid, allCandidates);
		}
		List<VulnerabilityDto> stamped = new ArrayList<>(findings.size());
		for (VulnerabilityDto vuln : findings) {
			boolean kev = false;
			for (String candidate : candidateCveIds(vuln)) {
				if (listed.contains(candidate)) {
					kev = true;
					break;
				}
			}
			stamped.add(vuln.withKnownExploited(kev));
		}
		rmd.setVulnerabilityDetails(stamped);
	}

	/**
	 * A KEV-stamped COPY of {@code metrics}, for read paths that serve metrics
	 * which were never stamped at write time -- per-artifact metrics above all.
	 *
	 * <p>Artifact metrics are merged into the release aggregate and only the
	 * aggregate is stamped, so an artifact's own {@code vulnerabilityDetails}
	 * carry {@code knownExploited = false} even when the release says true for
	 * the same finding. Stamping here rather than persisting a second copy
	 * keeps a single source of truth and cannot go stale when CISA adds a CVE:
	 * {@code recomputeReleasesForNewlyKev} refreshes RELEASES, not artifacts, so
	 * a persisted artifact stamp would silently drift.
	 *
	 * <p>Clones first -- {@code ReleaseMetricsDto.clone()} goes through
	 * {@code Object.clone()}, so the caller's runtime type (e.g.
	 * {@code DependencyTrackIntegration}) is preserved -- because the argument
	 * belongs to the caller's entity and must not be mutated by a read.
	 *
	 * <p>Stamps ONLY. Deliberately does not run {@code computeMetricsFromFacts()}:
	 * that is a write-path operation which rewrites the stored tallies from the
	 * currently-loaded detail lists and defaults a null {@code lastScanned} to
	 * now -- on a read that would hand back an invented scan timestamp for an
	 * artifact that has never been scanned, different on every request.
	 */
	public ReleaseMetricsDto knownExploitedStampedCopy(UUID orgUuid, ReleaseMetricsDto metrics) {
		if (null == metrics) return null;
		ReleaseMetricsDto copy = metrics.clone();
		applyKnownExploited(orgUuid, copy);
		return copy;
	}

	/**
	 * Candidate CVE ids for one finding: normalized primary id plus each
	 * normalized CVE-shaped alias. Non-CVE ids normalize to null and are
	 * dropped, mirroring {@code KevDataFetcher.resolveKnownExploited}.
	 */
	private static Set<String> candidateCveIds(VulnerabilityDto vuln) {
		Set<String> candidates = new LinkedHashSet<>();
		String primary = KevAssertionService.normalizeCveId(vuln.vulnId());
		if (primary != null) candidates.add(primary);
		if (vuln.aliases() != null) {
			for (VulnerabilityAliasDto alias : vuln.aliases()) {
				String normalized = alias != null ? KevAssertionService.normalizeCveId(alias.aliasId()) : null;
				if (normalized != null) candidates.add(normalized);
			}
		}
		return candidates;
	}

	/**
	 * "Scannable lifecycle" = the release has reached a stage at which we
	 * expect scanning to have completed (or to be unnecessary). PENDING /
	 * DRAFT releases are still being assembled; CANCELLED / REJECTED
	 * releases never assemble. Anything ASSEMBLED-or-later is fair game
	 * for the no-BOM firstScanned anchor.
	 */
	private static boolean isScannableLifecycle(ReleaseLifecycle lc) {
		if (lc == null) return false;
		return lc.ordinal() >= ReleaseLifecycle.ASSEMBLED.ordinal();
	}

	// Escalating fence for incomplete metrics computes; mirrors the SBOM
	// reconcile backoff in SbomComponentService. The first GRACE attempts are
	// free (0s fence -- per-minute retries) so the healthy path, where DTrack
	// returns within a few minutes, keeps today's latency. After the grace
	// window the fence doubles from BASE up to MAX, so a release waiting on
	// something that never arrives retries forever without occupying finder
	// slots: 5 free ticks, then 60, 120, 240, 480, 960, 1920, 3600, 3600...
	private static final int METRICS_BACKOFF_GRACE_ATTEMPTS = 5;
	private static final int METRICS_BACKOFF_BASE_SECONDS = 60;
	private static final int METRICS_BACKOFF_MAX_SECONDS = 3600;

	/**
	 * Next fence interval given the release's current flow_control.
	 */
	static int nextMetricsComputeBackoffSeconds(FlowControl fc) {
		return nextMetricsComputeBackoffSecondsAfter(null != fc ? fc.metricsComputeFailureCount() : null);
	}

	/**
	 * The same schedule from the failure count alone ({@code flow_control.metricsComputeFailureCount},
	 * null when unset). Package visible so the poison-pill catch in
	 * {@code ReleaseService.computeMetricsForReleaseList}, which reads only that key of the
	 * flow_control, escalates on the same schedule.
	 */
	static int nextMetricsComputeBackoffSecondsAfter(Integer metricsComputeFailureCount) {
		int priorAttempts = null != metricsComputeFailureCount ? metricsComputeFailureCount : 0;
		if (priorAttempts < METRICS_BACKOFF_GRACE_ATTEMPTS) return 0;
		int escalation = priorAttempts - METRICS_BACKOFF_GRACE_ATTEMPTS;
		return Math.min(METRICS_BACKOFF_BASE_SECONDS << Math.min(escalation, 7),
				METRICS_BACKOFF_MAX_SECONDS);
	}

	// Hold of the release metrics tick's claim (TPF-329) for an attempt that did not finish:
	// the process ended during the compute, so the existing schedule (free attempts, an hourly
	// cap) would mean a restart per tick at first and 24 a day for ever. No free attempt: the
	// first hold must outlast the restart; it doubles per further unfinished attempt up to a day.
	// 600, 1200, 2400, ... 76800, then 86400: 8 claims in the first day, one a day after.
	static final int METRICS_CLAIM_BASE_SECONDS = 600;
	static final int METRICS_CLAIM_MAX_SECONDS = 86_400;

	/**
	 * The hold to claim a release with, from its unfinished count before this attempt
	 * ({@code flow_control.metricsComputeUnfinishedCount}, null when unset): what the release waits
	 * if this attempt does not finish either. Package visible for the tick in
	 * {@code ReleaseService.computeMetricsForReleaseList}.
	 */
	static int metricsComputeClaimSecondsAfter(Integer metricsComputeUnfinishedCount) {
		int unfinished = null != metricsComputeUnfinishedCount ? Math.max(0, metricsComputeUnfinishedCount) : 0;
		return Math.min(METRICS_CLAIM_BASE_SECONDS << Math.min(unfinished, 8), METRICS_CLAIM_MAX_SECONDS);
	}

	/**
	 * True once the fence computed for this flow_control is the hourly cap: from the 12th incomplete
	 * attempt on (a pre-increment failure count of 11 with the current constants). Defined through
	 * {@link #nextMetricsComputeBackoffSeconds} so the cap test moves with the schedule.
	 */
	static boolean isAtMetricsComputeBackoffCap(FlowControl fc) {
		return nextMetricsComputeBackoffSeconds(fc) >= METRICS_BACKOFF_MAX_SECONDS;
	}

	/**
	 * TPF-68: re-queue the children a product at the backoff cap is stuck on. The candidates are the
	 * product's own {@code scannedChildren} (already resolved in its organization, scannable kind)
	 * that lack firstScanned, whatever their lifecycle: the child's own compute decides whether it can
	 * heal. A scanned BOM anchors firstScanned through the artifact merge in any lifecycle, so a DRAFT
	 * or CANCELLED child whose re-queue was missed heals from the touch alone; a child that cannot heal
	 * (no BOM or an unscanned BOM below ASSEMBLED) settles again without a metrics write and without
	 * pushing this product, so the cost is one guarded touch per such child per hour. One query keeps
	 * the candidates that are settled and unfenced, and each is touched back into the BY_UPDATE pool
	 * with the statement a manual re-queue uses. The {@link #markContainingProductsStale} idiom in the
	 * other direction: uuid order, after the product's commit, one child per transaction, at most once
	 * per child per hour on this instance (TPF-272). Unlike the other
	 * metrics pushes, the candidates are deliberately NOT filtered by lifecycle or archived state
	 * (VariableQueries.METRICS_PUSH_ELIGIBLE): those pushes skip such a child, so this nudge is the
	 * only way a scanned BOM on, say, a CANCELLED child of an active product ever reaches that
	 * product, and the cost stays one guarded touch per stuck child per hour.
	 */
	private void nudgeSettledUnscannedChildren(ReleaseData product, List<ReleaseData> scannedChildren) {
		Instant now = Instant.now();
		List<UUID> candidates = scannedChildren.stream()
				.filter(c -> c.getMetrics() == null || c.getMetrics().getFirstScanned() == null)
				.map(ReleaseData::getUuid)
				.filter(c -> !nudgedWithinInterval(c, now))
				.sorted().toList();
		if (candidates.isEmpty()) return;
		UUID productUuid = product.getUuid();
		TxUtils.afterCommitOrNow(() -> nudgeAfterCommit(productUuid, candidates));
	}

	/** TPF-272: the nudge's body, after the product's commit (or at once without a transaction). */
	private void nudgeAfterCommit(UUID product, List<UUID> candidates) {
		if (recentChildNudges.size() > MAX_RECENT_CHILD_NUDGES) {
			// An entry older than the interval no longer decides anything, so dropping it changes no outcome.
			Instant now = Instant.now();
			recentChildNudges.values().removeIf(t -> t.plus(CHILD_NUDGE_INTERVAL).isBefore(now));
		}
		List<UUID> eligible;
		try {
			eligible = releaseMetricsTouchService.findSettledUnscannedAmong(candidates);
		} catch (RuntimeException e) {
			log.error("Failed to nudge the children of product {}", product, e);
			return;
		}
		for (UUID child : eligible) {
			try {
				// False when the child's row is locked, i.e. mostly a compute of it in flight, which is
				// what the nudge asks for; nothing is counted then and the next pass may nudge it.
				if (!releaseMetricsTouchService.tryNudgeChild(child)) continue;
				recentChildNudges.put(child, Instant.now());
				childNudges.incrementAndGet();
				log.info("[METRICS-NUDGE] product {} at the backoff cap nudged settled unscanned child {} back into the metrics queue",
						product, child);
			} catch (RuntimeException e) {
				log.error("Failed to nudge child {} of product {}", child, product, e);
			}
		}
	}

	/** TPF-272: true when this instance nudged the child less than CHILD_NUDGE_INTERVAL ago. */
	private boolean nudgedWithinInterval(UUID child, Instant now) {
		Instant last = recentChildNudges.get(child);
		return last != null && last.plus(CHILD_NUDGE_INTERVAL).isAfter(now);
	}

	/**
	 * Push this release's metrics change to every product release that bundles
	 * {@code rd}: bump each product back into the {@code BY_UPDATE} finder pool
	 * (and drop its fence) so its aggregate is re-derived from current child
	 * state on the next scheduler tick. Replaces the old fence-only clear,
	 * which (a) fired only on the firstScanned transition and (b) did not
	 * touch {@code last_updated_date}, so a settled product stayed outside
	 * every finder and its aggregate went permanently stale.
	 *
	 * <p>TPF-272: the push runs after the commit of the transaction that wrote the release's metrics
	 * (TxUtils.afterCommitOrNow), never on a rollback. Inside the transaction the new child row was
	 * not yet visible: a product compute in flight read the old row, the touch skipped the product
	 * (its guard, on a dirty unfenced row) and the product settled on the old child. After the commit
	 * each product, in uuid order, is locked and then touched in a transaction of its own; the lock is
	 * tried without waiting on the committing thread, and a product whose row is locked (a compute of
	 * it in flight) is handed to the push executor, which waits for that compute to commit before the
	 * guarded touch decides on what it committed. Failures are logged and never reach the commit.
	 */
	private void markContainingProductsStale(ReleaseData rd) {
		UUID org = rd.getOrg();
		UUID release = rd.getUuid();
		TxUtils.afterCommitOrNow(() -> pushToContainingProducts(org, release));
	}

	/** TPF-272: runs after the commit that wrote the release's metrics (or at once without a transaction). */
	private void pushToContainingProducts(UUID org, UUID release) {
		List<UUID> products;
		try {
			// Uuids only: the touch needs nothing else. Products that never need a refresh (PENDING,
			// CANCELLED or REJECTED, or on an archived branch or of an archived component) are not
			// selected: one product with a release per CI build otherwise re-queues its whole history.
			products = releaseMetricsTouchService.findProductsToRequeue(org, release);
		} catch (RuntimeException e) {
			log.error("Failed to read the containing products of release {}; none re-queued", release, e);
			return;
		}
		for (UUID product : products) {
			boolean done;
			try {
				// Never waits. False when the row is locked (a compute of it in flight) or gone.
				done = releaseMetricsTouchService.tryRequeueProductAfterChildCommit(product);
			} catch (RuntimeException e) {
				log.error("Failed to re-queue product {} after a metrics change of release {}; handing it to the push executor",
						product, release, e);
				done = false;
			}
			if (!done) requeueWhenUnlocked(product, release);
		}
	}

	/** TPF-272: the blocking push of a product whose row was locked, on the push executor, never on this thread. */
	private void requeueWhenUnlocked(UUID product, UUID release) {
		// One pending entry per product: a pending push of it whose task has not started yet takes its
		// lock after this commit, so it serves this child too.
		if (!pendingProductPushes.add(product)) return;
		try {
			productPushExecutor.execute(() -> {
				pendingProductPushes.remove(product);
				try {
					releaseMetricsTouchService.requeueProductAfterChildCommit(product);
				} catch (RuntimeException e) {
					log.error("Failed to re-queue product {} on the push executor", product, e);
				}
			});
		} catch (RejectedExecutionException e) {
			pendingProductPushes.remove(product);
			log.error("Push executor full: product {} not re-queued after a metrics change of release {}", product, release, e);
		}
	}

	/**
	 * The release's child releases that are computed, in order (ComponentKindPolicy.isComputedRelease).
	 * A child that is not (a board's document round, task RD4-11, or a DOCUMENT release that pins
	 * nothing, TPF-307) never gets a firstScanned, so counting it would hold every product composed of
	 * one in "Scan pending" for ever; and nothing scanned is below it. A child of a kind that is not
	 * scanned that pins releases is rolled up and waited for like any child.
	 *
	 * A child that does not resolve in the product's organization (another org's release on a
	 * legacy row, or a deleted one; task TPF-6) is left out of the rollup and named in one WARN,
	 * instead of throwing out of the metrics pass on every attempt. The lookup is the same
	 * org-scoped read as before (own org only), so no row of another
	 * organization is read.
	 *
	 * Package-private: the VDR analysis state (ReleaseService.vdrAnalysisStateOf, FDAW-2) walks the
	 * same children with the same reads.
	 */
	List<ReleaseData> scannableChildrenOf(ReleaseData rd) {
		var parents = rd.getParentReleases();
		if (parents == null || parents.isEmpty()) return List.of();
		List<ReleaseData> out = new ArrayList<>();
		List<UUID> skipped = new ArrayList<>();
		for (var p : parents) {
			UUID childUuid = null == p ? null : p.getRelease();
			Optional<ReleaseData> child = null == childUuid ? Optional.empty()
					: sharedReleaseService.getReleaseData(childUuid, rd.getOrg());
			if (child.isEmpty()) {
				skipped.add(childUuid);
				continue;
			}
			if (componentKindPolicy.isComputedRelease(child.get())) out.add(child.get());
		}
		if (!skipped.isEmpty()) {
			log.warn("Product release {} of org {}: {} of {} parent release(s) not found in this organization, left out of the metrics rollup: {}",
					rd.getUuid(), rd.getOrg(), skipped.size(), parents.size(), skipped);
		}
		return out;
	}

	/** TPF-271: whether a product must wait: a child on the list has no metrics or no firstScanned (the rollup's own test). */
	static boolean hasChildWithoutFirstScanned(List<ReleaseData> scannedChildren) {
		for (ReleaseData child : scannedChildren) {
			if (null == child.getMetrics() || null == child.getMetrics().getFirstScanned()) return true;
		}
		return false;
	}

	/** TPF-271: the lastScanned a metrics write that does not complete a scan persists: the stored one, null when there is none. */
	static ZonedDateTime storedLastScanned(ReleaseMetricsDto stored) {
		return null == stored ? null : stored.getLastScanned();
	}

	/**
	 * Settle a release that is not computed (task RD4-11; TPF-307: its own artifacts are not scanned
	 * and it pins nothing). It stores nothing derived. If its stored metrics hold a first scan or a
	 * finding (it pinned releases and no longer does, or the row is from before the kind rule), they
	 * are replaced by empty ones, as a metrics change like any other: revision, audit row,
	 * finding-change events, and a push to the releases that pin it; answers true. Otherwise nothing
	 * is derived and nothing is pushed: only the finder's watermark moves -- lastScanned, and only
	 * when the release is in the BY_UPDATE pool -- because the pool is "last_updated_date is past
	 * lastScanned", so without it the release would be re-picked every tick for ever; answers false.
	 * Any backoff fence is dropped either way: this is the dequeue drop for the metrics queue.
	 */
	private boolean settleNotComputed(Release r, ReleaseData rd) {
		repository.clearMetricsComputeBackoff(r.getUuid());
		ReleaseMetricsDto stored = rd.getMetrics();
		if (null != stored && (null != stored.getFirstScanned() || countFindings(stored) > 0)) {
			ReleaseMetricsDto empty = new ReleaseMetricsDto();
			empty.setLastScanned(ZonedDateTime.now());
			sharedReleaseService.saveReleaseMetrics(r, empty);
			markContainingProductsStale(rd);
			return true;
		}
		ZonedDateTime watermark = null == stored ? null : stored.getLastScanned();
		if (null == watermark || null == r.getLastUpdatedDate() || r.getLastUpdatedDate().isAfter(watermark)) {
			sharedReleaseService.touchReleaseLastScanned(r.getUuid());
		}
		return false;
	}

	private ReleaseMetricsDto rollUpProductReleaseMetrics(ReleaseData rd, List<ReleaseData> children) {
		ReleaseMetricsDto rmd = new ReleaseMetricsDto();
		if (children.isEmpty()) {
			return rmd;
		}
		// Track all-or-nothing for children's firstScanned: a product release's
		// "initial scan complete" signal should only fire once every known child
		// release has been scanned. If any child lacks firstScanned, the product's
		// firstScanned must stay null.
		final boolean[] allChildrenScanned = { true };
		final ZonedDateTime[] maxChildFirstScanned = { null };
		children.forEach(parentRd -> {
			ReleaseMetricsDto parentReleaseMetrics = parentRd.getMetrics();
			if (parentReleaseMetrics == null) {
				allChildrenScanned[0] = false;
				return;
			}
			parentReleaseMetrics.enrichSourcesWithRelease(parentRd.getUuid());
			rmd.mergeWithByContent(parentReleaseMetrics);
			rmd.computeMetricsFromFacts();
			ZonedDateTime childFs = parentReleaseMetrics.getFirstScanned();
			if (childFs == null) {
				allChildrenScanned[0] = false;
			} else if (maxChildFirstScanned[0] == null || childFs.isAfter(maxChildFirstScanned[0])) {
				maxChildFirstScanned[0] = childFs;
			}
		});
		// mergeWithByContent above only takes max-of-non-null for firstScanned,
		// which is wrong for the rollup contract. Override with all-or-nothing.
		//
		// Plus a lifecycle gate: a product release that hasn't reached
		// scannable lifecycle (PENDING / DRAFT) is still being assembled --
		// surfacing firstScanned while the release is in flight would fire
		// scan-complete triggers (PR_COMMENT etc.) before the release is
		// officially formed. Until the product release itself transitions to
		// ASSEMBLED+, treat its rolled-up firstScanned as not-yet-scanned
		// regardless of how complete the children are.
		boolean productScannable = isScannableLifecycle(rd.getLifecycle());
		rmd.setFirstScanned((allChildrenScanned[0] && productScannable) ? maxChildFirstScanned[0] : null);
		vulnAnalysisService.processReleaseMetricsDto(rd.getOrg(), rd.getUuid(), AnalysisScope.RELEASE, rmd);
		return rmd;
	}

	/**
	 * TPF-209: the voter releases of a product's rows, the uuids its parent list names (nulls skipped),
	 * read from the list and not from the rollup's resolved children, with no database read. A child of
	 * another organization or one that is not scanned is never merged into the rollup, so no source bears
	 * its uuid and its presence here changes nothing. Empty for a leaf.
	 */
	private static Set<UUID> directChildUuids(ReleaseData rd) {
		List<ParentRelease> parents = rd.getParentReleases();
		if (null == parents || parents.isEmpty()) return Set.of();
		Set<UUID> out = new HashSet<>();
		for (ParentRelease p : parents) {
			if (null != p && null != p.getRelease()) out.add(p.getRelease());
		}
		return out;
	}
}
