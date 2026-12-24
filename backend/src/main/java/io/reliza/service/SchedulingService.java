/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.annotation.PostConstruct;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.SchedulerGuard;
import io.reliza.service.kev.KevCatalogSyncService;
import io.reliza.service.oss.OssAnalyticsMetricsService;
import io.reliza.service.registryhash.RegistryHashFetcher;
import io.reliza.service.registryhash.RegistryHashService;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class SchedulingService {

    /**
     * Per-task batch cap used by the every-minute scheduler tick. The point isn't to
     * gate throughput but to bound the in-memory working set so a backlog (thousands of
     * stale releases / pending BOMs) can't pull everything into one pass and OOM.
     * Each task picks the {@value} oldest unprocessed rows; the next tick grabs the
     * next batch. ORDER BY clauses on each underlying query guarantee forward progress.
     *
     * <p>{@code processPendingReconciles(50)} intentionally uses a higher limit (50)
     * because each row is a cheap dedupe and the operation is non-IO-bound.
     */
    private static final int SCHEDULER_TICK_BATCH_LIMIT = 20;
    // Metrics-compute batch, split from the general tick limit when the compute
    // moved to the enrichment scheduler (operator decision): 100 releases/tick.
    // Constraint ranking behind the number: shared-tick time no longer applies
    // (own scheduler); heap is the batch of full release entities held at once
    // (fat metrics jsonb -- ~100 stays comfortably inside pod margins); DB churn
    // is a non-issue at this scale. Sequential with the enrichment pull on the
    // same tick, deliberately: less concurrent stress, and enrichment cost
    // collapses to a dirty-check once its backlog drains. 102, not 100: the
    // compute shards across the metrics compute workers (3 by default) and a
    // divisible batch keeps the shards even. Configurable via
    // relizaprops.metricsComputeBatch / METRICS_COMPUTE_BATCH, so an instance under
    // heap pressure can claim fewer releases per tick without a code change. The
    // recent lane's window and batch (TPF-138) are the two constants below it.
    @Value("${relizaprops.metricsComputeBatch:102}")
    private int metricsComputeBatchLimit;
    // TPF-138 recent lane: a release is RECENT while its created_date lies inside this window, and the
    // lane drains at most this many per tick, BEFORE the batch above. Constants, not properties
    // (operator decision 2026-10-31): the lane is a fixed fairness rule, not a per-instance tuning
    // knob. 51 = 3 workers x 17, even shards (the 102 convention above), half the normal batch.
    static final int METRICS_RECENT_WINDOW_MINUTES = 60;
    static final int METRICS_RECENT_BATCH_LIMIT = 51;

    @Autowired
    private ModelCatalogueSweepService modelCatalogueSweepService;

    @Autowired
    private DataSource dataSource;

    private final ConcurrentHashMap<AdvisoryLockKey, Connection> lockConnections = new ConcurrentHashMap<>();

    @Autowired
    ReleaseService releaseService;

    @Autowired
	SystemInfoService systemInfoService;
    
    @Autowired
	ArtifactService artifactService;

    @Autowired
    CliSessionService cliSessionService;

    @Autowired
    AgentDeliveryService agentDeliveryService;

    @Autowired
    BoardQueueAgeService boardQueueAgeService;

    @Autowired
    BoardStalenessService boardStalenessService;

    @Autowired
    AgentBoardService agentBoardService;
    
    @Autowired
    AnalyticsMetricsService analyticsMetricsService;
    
    @Autowired
    OssAnalyticsMetricsService ossAnalyticsMetricsService;

    @Autowired
    private OrgTotalsCacheService orgTotalsCacheService;
    
    @Autowired
    OrganizationService organizationService;
    
    @Autowired
    IntegrationService integrationService;

    @Autowired
    SbomComponentService sbomComponentService;

    @Autowired
    CanonicalRelinkService canonicalRelinkService;

    @Autowired
    SafetyContextRecheckService safetyContextRecheckService;

    @Autowired
    SbomOverlayRuleService sbomOverlayRuleService;

    @Autowired
    AgentSessionService agentSessionService;

    @Autowired
    SyntheticSbomService syntheticSbomService;

    @Autowired
    SyntheticOrgLock syntheticOrgLock;

    @Autowired
    ComponentLatestVersionService componentLatestVersionService;

    @Autowired
    KevCatalogSyncService kevCatalogSyncService;

    @Autowired
    VulnerabilityRecordService vulnerabilityRecordService;

    @Autowired
    AffectedRangesService affectedRangesService;


    // Gates the every-3h legacy per-artifact DTrack project phase-out
    // (deletes phased-out legacy projects on DTrack).
    @Value("${relizaprops.enableDtrackCleanupScheduler}")
    private boolean enableDtrackCleanupScheduler;

    // Number of legacy per-artifact DTrack projects phased out per tick. Kept low so
    // the migration doesn't flood DTrack's deletion queue; the every-3h cadence still
    // drains a meaningful volume over time.
    private static final int LEGACY_PHASEOUT_BATCH = 50;

    private Boolean getLock (AdvisoryLockKey alk) {
        try {
            Connection conn = dataSource.getConnection();
            conn.setAutoCommit(true);
            try (PreparedStatement stmt = conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                stmt.setLong(1, alk.getQueryVal());
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    boolean acquired = rs.getBoolean(1);
                    if (acquired) {
                        lockConnections.put(alk, conn);
                    } else {
                        conn.close();
                    }
                    return acquired;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to acquire advisory lock " + alk, e);
        }
    }
    
    private void releaseLock (AdvisoryLockKey alk) {
        Connection conn = lockConnections.remove(alk);
        if (conn == null) return;
        try (conn; PreparedStatement stmt = conn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            stmt.setLong(1, alk.getQueryVal());
            stmt.execute();
        } catch (SQLException e) {
            log.error("Failed to release advisory lock {}", alk, e);
        }
    }

    /**
     * Cancel abandoned PENDING releases, on its OWN scheduler at
     * {@code relizaprops.rejectPendingReleasesRate} (PT15M by default).
     *
     * <p>Deliberately NOT folded into the per-minute enrichment tick: this job's
     * finder ({@code record_data->>'lifecycle' = 'PENDING'} ordered by created_date)
     * has no supporting index, so it seq-scans {@code releases} -- and the steady
     * state, where nothing is abandoned, is the worst case because the LIMIT can
     * never be satisfied early. At PT15M that scan is affordable; per-minute it
     * would be the same "poll the whole estate to find the few changed rows"
     * shape the metrics finders were retired for.
     *
     * <p>Running on a separate thread from the metrics compute means it can
     * collide with it: both do read-modify-write on release rows, and
     * {@code updateReleaseLifecycle} can roll back when the compute holds the row
     * (observed live on the .8 build). Accepted: the window is small at this
     * cadence, and the per-release isolation in {@link ReleaseService#rejectPendingReleases}
     * keeps a collision to one skipped release, retried next run.
     */
    @Scheduled(fixedRateString = "${relizaprops.rejectPendingReleasesRate}")
    public void scheduleCanceltPendingReleases(){
        try {
            Boolean lock = getLock(AdvisoryLockKey.REJECT_PENDING_RELEASE);
            log.debug("release reject lock acquired {}", lock);
			if (lock) {
				try {
                    releaseService.rejectPendingReleases(SCHEDULER_TICK_BATCH_LIMIT);
				} catch (Exception e) {
					log.error("Exception in rejecting pending releases", e);
				} finally {
					releaseLock(AdvisoryLockKey.REJECT_PENDING_RELEASE);
				}
			}
		} catch (Exception e) {
			log.error("Cancel pending releases run failed with an error", e);
		}
    }
    
    /**
     * Every-minute drain. Originally just dependency-track work, now also
     * runs the SBOM-component reconcile queue -- both kinds of work share
     * the {@code RESOLVE_DEPENDENCY_TRACK_STATUS} advisory lock so that at
     * most one replica processes them at any moment, and they run serially
     * within a tick.
     */
    @Scheduled(fixedRateString = "PT1M")
    public void scheduleResolveDependencyTrackStatus () {
        try {
            Boolean lock = getLock(AdvisoryLockKey.RESOLVE_DEPENDENCY_TRACK_STATUS);
            log.debug("resolve dependency track lock acquired {}", lock);
			if (lock) {
				try {
					log.debug("starting resolve DTrack loop");
					// Each step is isolated so one failing path doesn't skip the
					// rest. Without this, a transient error in (say) the metrics
					// compute would silently delay every other step's drain by a
					// full minute, and the SBOM reconcile queue could back up
					// indefinitely behind an unrelated upstream fault.

					// Synthetic Dependency-Track is the only submission path. FRONT step: pull
					// BEAR-enriched licenses into sbom_components (stamps enriched_at) so the submit
					// gate can ship enriched components. No-op for non-BEAR orgs. Runs before submit
					// so newly-enriched components are eligible this same tick. The legacy per-artifact
					// submission is retired; its existing DTrack projects drain via
					// scheduleLegacyDtrackProjectPhaseOut.
					//
					// Both enrichment-pull and submit are gated behind a cheap per-org dirty
					// check (hasPendingSyntheticWork: two indexed EXISTS) so idle orgs skip the
					// rebom config probe, the full matchable scan, and the per-bucket re-hash.
					// ingest + fan-out always run: DTrack finishes asynchronously, so in-flight
					// (SUBMITTED) buckets must be polled every tick regardless of dirtiness.
					// Enrichment pull moved to its own scheduler
					// (scheduleEnrichmentPull): the [ENRICH-TICK] telemetry
					// measured the pass at ~25s/org during a backlog drain,
					// which stretched THIS shared tick ~4.4x and quartered the
					// cadence of everything on it (submit/ingest/fan-out/
					// reconciles). Isolated, both recover: this tick returns to
					// ~1/min and the pull gets a true per-minute cadence.

					// Submit changed buckets (idempotent via content-hash), poll submitted
					// buckets, fan findings out.
					// Per-org try/catch: one org with a pathological data shape must not
					// abort the remaining orgs' submit/ingest/fan-out for the whole tick.
					// Previously a single failure here (e.g. a query timeout) skipped every
					// org after it, so one bad org silently stalled synthetic scanning
					// estate-wide.
					try {
						for (UUID orgUuid : integrationService.listOrgsWithDtrackIntegration()) {
							runSyntheticTickForOrg(orgUuid);
						}
					} catch (Exception e) {
						log.error("synthetic DTrack submit/ingest/fan-out failed", e);
					}

						// Metrics compute moved to scheduleEnrichmentPull (operator
					// decision): it and the synthetic per-org loop were the only two
					// heavyweight tenants of this tick, and sequencing it with the
					// enrichment pull on the dedicated scheduler keeps system-wide
					// concurrency lower while freeing this tick for fan-out/ingest.

					// processPendingReconciles takes an explicit batch limit, configurable via
					// relizaprops.sbomReconcileDrainBatch (default 50). A 20k-release burst test
					// measured the drain sustaining the full configured batch per tick at 250
					// with an 11G heap: post-burst backlog cleared at ~245/min vs ~66/min at 50,
					// with zero reconcile failures and no Hikari pressure. Size to roughly match
					// expected peak ingest (releases/min) and available heap.
					try {
						sbomComponentService.processPendingReconciles(sbomReconcileDrainBatch);
					} catch (Exception e) {
						log.error("processPendingReconciles failed", e);
					}

					// Safety net for BOM artifacts no reconcile pass ever mapped
					// (2026-07-12 prod incident class): map + parse them directly
					// so bucketing/scanning picks them up. Steady state is an
					// empty indexed probe; any hit is warn-logged as an anomaly.
					try {
						sbomComponentService.sweepUnmappedBomArtifacts(25);
					} catch (Exception e) {
						log.error("sweepUnmappedBomArtifacts failed", e);
					}

					// SAFE-3 REQ-312: recheck safety levels still waiting on a reconcile the
					// completion hook missed (up to 20 releases per tick, round robin).
					try {
						safetyContextRecheckService.sweep(20);
					} catch (Exception e) {
						log.error("safetyContextRecheckService.sweep failed", e);
					}

					// GC orphaned canonical components (unreferenced + unbucketed):
					// post-sweep stripped-era leftovers that otherwise occupy the
					// enrichment window and stall counts forever with no pull path
					// able to reach them. Bounded; steady state deletes nothing.
					if (orphanedComponentGcEnabled) {
						try {
							int gcd = sbomComponentService.gcOrphanedComponents(500);
							if (gcd > 0) log.info("Orphaned-component GC removed {} unreferenced unbucketed canonical component(s)", gcd);
						} catch (Exception e) {
							log.error("gcOrphanedComponents failed", e);
						}
					}

					// Repoint component mappings written under the old
					// qualifier-stripping canonicalization onto qualifier-bearing
					// canonicals (the OSV fixed:0 false-positive class). Ordered
					// after the unmapped sweep so an artifact healed above is
					// verifiable on the same tick. Steady state is an empty index
					// range scan; each canonical is stamped once and never
					// revisited. Replaces V66's DELETE + org-wide re-enqueue,
					// which timed out on large instances.
					try {
						sbomComponentService.sweepStaleCanonicalQualifiers(200);
					} catch (Exception e) {
						log.error("sweepStaleCanonicalQualifiers failed", e);
					}

					// FDAW-266 3.1 item 6 (FDAW-275): once per process, re-link the support and MANUAL
					// overlays a repoint stranded before the re-link existed. Idempotent; steady state
					// reads the orphaned rows once and writes nothing.
					try {
						canonicalRelinkService.runOneOffRelinkOnce();
					} catch (Exception e) {
						log.error("canonical re-link one-off run failed", e);
					}

					// SAFE-12 repair job: resolve the artifact_canonical_map rows written before
					// V109 (no content digest) through the reconcile's own resolution, 500 per tick:
					// a fresh row is stamped, a row whose artifact was re-uploaded in place moves to
					// a canonical of its current content and its holders are requested. Steady state:
					// only rows of digest-less artifacts are read, with no write.
					try {
						sbomComponentService.sweepLegacyCanonicalDigests(500);
					} catch (Exception e) {
						log.error("sweepLegacyCanonicalDigests failed", e);
					}

					// Retry releases whose after-commit product auto-integration didn't fully
					// complete (e.g. transient DB-pool pressure). Idempotent; clears the
					// flow_control marker on success.
					if (autoIntegrateDrainEnabled) {
						try {
							releaseService.processPendingAutoIntegrate(SCHEDULER_TICK_BATCH_LIMIT);
						} catch (Exception e) {
							log.error("processPendingAutoIntegrate failed", e);
						}
					}
				} finally {
					releaseLock(AdvisoryLockKey.RESOLVE_DEPENDENCY_TRACK_STATUS);
				}
			}
		} catch (Exception e) {
			log.error("Resolve dependency track run failed with an error", e);
		}
    }
    
    /**
     * Latest versions of the org's components from Dependency-Track's repository metadata
     * (ComponentLatestVersionService): due after 24 h, capped per org per run, nothing to do
     * in steady state. On its own tick and lock, not the shared synthetic one: during the
     * first backfill each org spends up to relizaprops.latestVersionFetchLimit DT requests,
     * which must not stretch submit / ingest / fan-out.
     */
    @Scheduled(fixedDelayString = "${relizaprops.latestVersionRefreshDelay:PT5M}")
    public void scheduleLatestVersionRefresh () {
        try {
            Boolean lock = getLock(AdvisoryLockKey.LATEST_VERSION_REFRESH);
            if (lock) {
                try {
                    for (UUID orgUuid : integrationService.listOrgsWithDtrackIntegration()) {
                        try {
                            componentLatestVersionService.refreshOrg(orgUuid);
                        } catch (Exception e) {
                            log.error("latest-version refresh failed for org {}", orgUuid, e);
                        }
                    }
                } finally {
                    releaseLock(AdvisoryLockKey.LATEST_VERSION_REFRESH);
                }
            }
        } catch (Exception e) {
            log.error("Latest-version refresh run failed with an error", e);
        }
    }

    /**
     * Dedicated enrichment-pull tick, split from the shared synthetic tick after
     * [ENRICH-TICK] telemetry measured the pass at ~25s/org mid-drain -- on the
     * shared tick that stretched every other synthetic phase's cadence ~4.4x.
     * Own advisory lock; per-org dirty gate unchanged. Budgets are raised in
     * SbomComponentService relative to the shared-tick era, which is safe only
     * because this pass no longer taxes anyone else's cadence.
     */
    @Scheduled(fixedRateString = "PT1M")
    public void scheduleEnrichmentPull () {
        try {
            Boolean lock = getLock(AdvisoryLockKey.ENRICHMENT_PULL);
            if (lock) {
                try {
                    for (UUID orgUuid : integrationService.listOrgsWithDtrackIntegration()) {
                        try {
                            if (syntheticSbomService.hasPendingSyntheticWork(orgUuid)) {
                                sbomComponentService.pullEnrichmentForOrg(orgUuid);
                            }
                        } catch (Exception e) {
                            log.error("enrichment pull failed for org {}", orgUuid, e);
                        }
                    }
                    // Metrics compute runs here sequentially after the pull
                    // (operator decision): the two heavyweights share this
                    // dedicated tick instead of competing with fan-out/ingest,
                    // and post-drain the pull collapses to a dirty-check so the
                    // compute effectively owns the tick.
                    try {
                        releaseService.computeMetricsForAllUnprocessedReleases(Math.max(1, metricsComputeBatchLimit),
                                METRICS_RECENT_BATCH_LIMIT, METRICS_RECENT_WINDOW_MINUTES);
                    } catch (Exception e) {
                        log.error("computeMetricsForAllUnprocessedReleases failed", e);
                    }
                } finally {
                    releaseLock(AdvisoryLockKey.ENRICHMENT_PULL);
                }
            }
        } catch (Exception e) {
            log.error("scheduleEnrichmentPull failed", e);
        }
    }

    /**
     * The model catalogue's re-resolve and fold by canonical id (task RD2-26): a couple of minutes after
     * start, then daily. One replica at a time under its advisory lock.
     */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT24H")
    public void dedupModelCatalogue () {
        SchedulerGuard.runIsolated("dedupModelCatalogue", () -> {
            Boolean lock = getLock(AdvisoryLockKey.MODEL_CATALOGUE_DEDUP);
            if (lock) {
                try {
                    modelCatalogueSweepService.dedupAllOrgs();
                } finally {
                    releaseLock(AdvisoryLockKey.MODEL_CATALOGUE_DEDUP);
                }
            }
        });
    }

    /**
     * Applies pending overlay rules (task FDAW-20 3.5): every minute, one replica at a time under its own
     * advisory lock; when another replica holds it, this tick returns and the next one tries again.
     */
    @Scheduled(fixedDelayString = "PT1M")
    public void drainOverlayRules () {
        SchedulerGuard.runIsolated("drainOverlayRules", () -> {
            Boolean lock = getLock(AdvisoryLockKey.OVERLAY_RULE_DRAIN);
            if (lock) {
                try {
                    sbomOverlayRuleService.drain();
                } finally {
                    releaseLock(AdvisoryLockKey.OVERLAY_RULE_DRAIN);
                }
            }
        });
    }

    @Autowired
    RegistryHashService registryHashService;

    @Autowired
    RegistryHashFetcher registryHashFetcher;

    @Autowired
    @Qualifier("registryHashExecutor")
    TaskExecutor registryHashExecutor;

    /**
     * The package registry hash tick (FDAW-168 3.5): when the instance switch is on, it only hands one drain to the
     * single {@code registry-hashes-} thread and returns; while a drain runs the hand-over is discarded.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${relizaprops.registryHashes.fetchDelay:PT1M}")
    public void handOverRegistryHashDrain () {
        SchedulerGuard.runIsolated("handOverRegistryHashDrain", () -> {
            if (registryHashService.instanceOn()) {
                registryHashExecutor.execute(this::drainRegistryHashes);
            }
        });
    }

    /**
     * One drain of the registry hash queue, on the calling thread: the advisory lock {@code REGISTRY_HASH_FETCH(59)}
     * taken with a try-lock (another pod holding it ends the drain), released in a finally on the same thread.
     *
     * @return how many rows were looked up and written back; -1 when another holder had the lock
     */
    public int drainRegistryHashes () {
        int[] taken = {-1};
        SchedulerGuard.runIsolated("drainRegistryHashes", () -> {
            Boolean lock = getLock(AdvisoryLockKey.REGISTRY_HASH_FETCH);
            if (lock) {
                try {
                    taken[0] = registryHashFetcher.drain(
                            Instant.now().plus(registryHashService.config().getTickBudget()));
                } finally {
                    releaseLock(AdvisoryLockKey.REGISTRY_HASH_FETCH);
                }
            }
        });
        return taken[0];
    }

    @Scheduled(cron="1 0 0 * * *") // once daily at 00:00:01 (1 second past midnight)
    public void computeAnalyticsMetrics () {
        // Throwable, via SchedulerGuard: an Error escaping here reached Spring, which reports it
        // as "Unexpected error occurred in scheduled task" with no scheduler name -- ten hours of
        // a dead analytics tick looked like that one line.
        SchedulerGuard.runIsolated("computeAnalyticsMetrics", () -> {
            Boolean lock = getLock(AdvisoryLockKey.COMPUTE_ANALYTICS_METRICS);
            if (lock) {
                try {
                    // TPF-139: the analytics pass first, unchanged; then the cached Statistics
                    // totals under the same lock. Each in its own guard, so an Error contained
                    // in one does not skip the other.
                    SchedulerGuard.runIsolated("daily analytics",
                            () -> ossAnalyticsMetricsService.computeAndRecordAnalyticsMetricsForAllOrgs());
                    SchedulerGuard.runIsolated("org totals cache",
                            () -> orgTotalsCacheService.countAllOrgs());
                } finally {
                    releaseLock(AdvisoryLockKey.COMPUTE_ANALYTICS_METRICS);
                }
            }
        });
    }
    
    /**
     * Change-driven refresh of the "today" analytics rows backing the
     * findings-over-time chart (DB-only read path). Cheap when idle: one
     * grouped signal query over releases; only orgs whose signal moved since
     * their last refresh get recomputed (org-wide + all perspectives). Rate is
     * env-tunable (ANALYTICS_TODAY_REFRESH_RATE) -- default 15 min, which is
     * the chart's worst-case staleness after a metrics change.
     */
    @Scheduled(fixedRateString = "${relizaprops.analyticsTodayRefreshRate:PT15M}")
    public void refreshTodayAnalytics () {
        // Throwable, via SchedulerGuard: an Error escaping here reached Spring, which reports it
        // as "Unexpected error occurred in scheduled task" with no scheduler name -- ten hours of
        // a dead analytics tick looked like that one line.
        SchedulerGuard.runIsolated("refreshTodayAnalytics", () -> {
            Boolean lock = getLock(AdvisoryLockKey.REFRESH_TODAY_ANALYTICS);
            if (lock) {
                try {
                    ossAnalyticsMetricsService.refreshTodayAnalyticsForChangedOrgs();
                } finally {
                    releaseLock(AdvisoryLockKey.REFRESH_TODAY_ANALYTICS);
                }
            }
        });
    }
    
    /**
     * One org's share of the per-minute synthetic DTrack tick: submit, ingest,
     * fan out, stall report. A resync or force re-upload holding the org's cycle
     * lock runs its own ingest and fan-out, so the tick leaves the org to it
     * rather than writing the same buckets and artifacts concurrently. Per-org
     * try/catch: one org with a pathological data shape must not abort the
     * remaining orgs.
     */
    void runSyntheticTickForOrg(UUID orgUuid) {
        try (SyntheticOrgLock.Lease orgLock = syntheticOrgLock.tryAcquire(orgUuid)) {
            if (orgLock == null) {
                log.debug("synthetic DTrack cycle for org {} is held by a resync; skipped this tick", orgUuid);
            } else {
                if (syntheticSbomService.hasPendingSyntheticWork(orgUuid)) {
                    syntheticSbomService.submitOrg(orgUuid);
                }
                syntheticSbomService.ingestOrgBuckets(orgUuid);
                syntheticSbomService.fanOutOrg(orgUuid);
            }
        } catch (Exception e) {
            log.error("synthetic DTrack submit/ingest/fan-out failed for org {}", orgUuid, e);
        }
        // Outside the lock, on every tick: a holder that never finishes must not
        // also silence the report of the stall it causes. Read-only, rate-limited
        // and guarded internally; surfaces a stall that would otherwise be silent
        // (artifacts never reaching "scanned").
        syntheticSbomService.reportFanOutStallIfAny(orgUuid);
    }

    @Scheduled(cron="0 15 3 * * *") // once daily 3:15 AM -- separated from other daily crons
    public void scheduleSyntheticDtrackDailyResync() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.SYNC_DEPENDENCY_TRACK_DATA);
            log.debug("synthetic DTrack daily resync lock acquired {}", lock);
            if (lock) {
                try {
                    // Re-pull findings for DTrack projects re-analysed since the last
                    // successful resync (catches newly-published advisories on stable
                    // component sets). Snapshot the cutoff before the run; advance it after.
                    java.time.ZonedDateTime since = systemInfoService.getLastDtrackSync();
                    if (since == null) since = java.time.ZonedDateTime.of(1970, 1, 1, 0, 0, 0, 0, java.time.ZoneOffset.UTC);
                    java.time.ZonedDateTime runStart = java.time.ZonedDateTime.now();
                    boolean everyOrgRan = true;
                    for (UUID orgUuid : integrationService.listOrgsWithDtrackIntegration()) {
                        try {
                            if (!syntheticSbomService.resyncOrg(orgUuid, since)) everyOrgRan = false;
                        } catch (Exception e) {
                            log.error("Synthetic DTrack resync failed for org {}", orgUuid, e);
                        }
                    }
                    // An org skipped on its cycle lock never checked this window;
                    // advancing past it would lose those re-analyses for good.
                    // Tomorrow's run re-checks the window instead (unchanged
                    // buckets are left alone, so the repeat is cheap).
                    if (everyOrgRan) {
                        systemInfoService.setLastDtrackSync(runStart);
                    } else {
                        log.error("Synthetic DTrack daily resync skipped at least one org on its cycle lock; "
                                + "keeping the last sync time at {} so the next run re-checks this window", since);
                    }
                } catch (Exception e) {
                    log.error("Exception in synthetic DTrack daily resync", e);
                } finally {
                    releaseLock(AdvisoryLockKey.SYNC_DEPENDENCY_TRACK_DATA);
                }
            }
        } catch (Exception e) {
            log.error("Synthetic DTrack daily resync run failed with an error", e);
        }
    }

    /**
     * Gradual phase-out of the legacy per-artifact DTrack projects now that
     * synthetic Dependency-Track is the only submission path. Each tick deletes up
     * to {@value #LEGACY_PHASEOUT_BATCH} unique legacy projects on DTrack (globally,
     * across orgs) and clears their references off the artifacts, so the old
     * one-project-per-artifact sprawl drains without flooding DTrack's deletion
     * queue. Runs every 3 hours under the cleanup advisory lock so no two replicas
     * delete concurrently.
     *
     * <p>No coverage gate: synthetic submission/fan-out migrates artifacts to the
     * bucket model far faster than this drains, so by the time a legacy project is
     * removed its components are already covered by synthetic findings.
     */
    @Scheduled(cron="0 30 */3 * * *") // every 3 hours at HH:30
    public void scheduleLegacyDtrackProjectPhaseOut() {
        if (!enableDtrackCleanupScheduler) {
            log.debug("Legacy DTrack project phase-out is disabled");
            return;
        }
        try {
            Boolean lock = getLock(AdvisoryLockKey.CLEANUP_DEPENDENCY_TRACK_PROJECTS);
            log.debug("legacy DTrack phase-out lock acquired {}", lock);
            if (lock) {
                try {
                    integrationService.phaseOutLegacyDtrackProjects(LEGACY_PHASEOUT_BATCH);
                } catch (Exception e) {
                    log.error("Exception in legacy DTrack project phase-out", e);
                } finally {
                    releaseLock(AdvisoryLockKey.CLEANUP_DEPENDENCY_TRACK_PROJECTS);
                }
            }
        } catch (Exception e) {
            log.error("Legacy DTrack project phase-out run failed with an error", e);
        }
    }

    @Autowired
    ApiKeyAccessService apiKeyAccessService;

    /**
     * Daily retention sweep for the {@code api_key_access} audit table.
     * CI/CD pipelines polling against an org's keys can drive this table
     * to multi-GB scale; the per-request dedupe in
     * {@code ApiKeyAccessService.recordApiKeyAccess} caps inserts to <=1
     * per (key, ip) per hour, and this sweep caps the historical tail
     * at 90 days. Runs at 04:30 UTC -- well separated from the other
     * daily crons (00:00 analytics, 03:00 DTrack-project cleanup,
     * 21:50 DTrack sync) so the single-transaction DELETE doesn't
     * contend with them.
     */
    /**
     * Flush the in-memory api-key last-access accumulator. Deliberately NO
     * advisory lock: the accumulator is per-replica memory, so every replica
     * must flush its own; the SQL-side IF-NEWER guard keeps concurrent
     * replica flushes monotonic. See ApiKeyAccessService.pendingTouches for
     * why this replaced the per-request row UPDATE.
     */
    @Scheduled(fixedRateString = "PT30S")
    public void flushApiKeyLastAccessTouches() {
        try {
            apiKeyAccessService.flushPendingLastAccessTouches();
        } catch (Exception e) {
            log.error("api key last-access flush failed", e);
        }
    }

    /**
     * Agent tasks waiting in DELIVERING whose PR merged or closed without the upsert event reaching
     * the board (task 9af9d722). The event path does this at once; this catches what it missed.
     */
    @Scheduled(fixedRateString = "PT5M")
    public void scheduleAgentTaskDeliveryCheck() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.AGENT_TASK_DELIVERY);
            if (lock) {
                try {
                    int n = agentDeliveryService.sweep(io.reliza.model.WhoUpdated.getAutoWhoUpdated());
                    if (n > 0) log.info("delivery sweep moved {} agent task(s) out of DELIVERING", n);
                } catch (Exception e) {
                    log.error("Agent task delivery sweep failed", e);
                } finally {
                    releaseLock(AdvisoryLockKey.AGENT_TASK_DELIVERY);
                }
            }
        } catch (Exception e) {
            log.error("Agent task delivery sweep failed with an error", e);
        }
    }

    /**
     * Tasks that have waited on a person longer than their board allows (task 82880ea6): one
     * AGENT_TASK_QUEUE_AGE per hold, however many ticks see it. Boards with no threshold are not
     * read at all.
     */
    @Scheduled(fixedRateString = "PT1M")
    public void scheduleBoardQueueAge() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.AGENT_TASK_QUEUE_AGE);
            if (lock) {
                try {
                    int n = boardQueueAgeService.sweep(java.time.ZonedDateTime.now());
                    if (n > 0) log.debug("queue-age sweep offered {} notification(s)", n);
                } catch (Exception e) {
                    log.error("Board queue-age sweep failed", e);
                } finally {
                    releaseLock(AdvisoryLockKey.AGENT_TASK_QUEUE_AGE);
                }
            }
        } catch (Exception e) {
            log.error("Board queue-age sweep failed with an error", e);
        }
    }

    /**
     * Stale work on the boards that set a staleness block (task RD3-4): one ALERT per breach, again
     * only after the board's repeatMinutes. Boards without the block are not read.
     */
    @Scheduled(fixedRateString = "PT1M")
    public void scheduleBoardStaleness() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.AGENT_BOARD_STALENESS);
            if (lock) {
                try {
                    int n = boardStalenessService.sweep(java.time.ZonedDateTime.now());
                    if (n > 0) log.debug("staleness sweep posted {} alert(s)", n);
                } catch (Exception e) {
                    log.error("Board staleness sweep failed", e);
                } finally {
                    releaseLock(AdvisoryLockKey.AGENT_BOARD_STALENESS);
                }
            }
        } catch (Exception e) {
            log.error("Board staleness sweep failed with an error", e);
        }
    }

    /**
     * Board event logs past each board's eventRetentionDays (task 04dedcc5), so the log cannot hog
     * the database. Its own slot among the daily crons.
     */
    @Scheduled(cron="0 50 3 * * *")
    public void scheduleBoardEventRetention() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.AGENT_BOARD_EVENT_RETENTION);
            if (lock) {
                try {
                    agentBoardService.sweepEventLog(java.time.ZonedDateTime.now());
                } catch (Exception e) {
                    log.error("Board event retention sweep failed", e);
                } finally {
                    releaseLock(AdvisoryLockKey.AGENT_BOARD_EVENT_RETENTION);
                }
            }
        } catch (Exception e) {
            log.error("Board event retention sweep failed with an error", e);
        }
    }

    /** Expired pending CLI logins, and ended sessions past their retention (see CliSessionCodes). */
    @Scheduled(cron="0 40 4 * * *")
    public void purgeCliSessions() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.PURGE_CLI_SESSIONS);
            if (lock) {
                try {
                    int n = cliSessionService.purge();
                    if (n > 0) log.info("purged {} CLI login rows", n);
                } catch (Exception e) {
                    log.error("CLI session purge failed", e);
                } finally {
                    releaseLock(AdvisoryLockKey.PURGE_CLI_SESSIONS);
                }
            }
        } catch (Exception e) {
            log.error("CLI session purge failed with an error", e);
        }
    }

    @Scheduled(cron="0 30 4 * * *")
    public void purgeOldApiKeyAccessRows() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.PURGE_OLD_API_KEY_ACCESS);
            log.debug("api_key_access purge lock acquired {}", lock);
            if (lock) {
                try {
                    apiKeyAccessService.purgeOldAccessRows();
                } catch (Exception e) {
                    log.error("Exception in api_key_access retention sweep", e);
                } finally {
                    releaseLock(AdvisoryLockKey.PURGE_OLD_API_KEY_ACCESS);
                }
            }
        } catch (Exception e) {
            log.error("api_key_access retention sweep failed with an error", e);
        }
    }

    /**
     * Autoclose OPEN agent sessions idle past their org's window (task 6e7fe6fe: 24 h by default,
     * twice that while a session holds a task or a seat), warning them first. Any programmatic call
     * made with a session's id counts as activity, so a polling agent stays open without touching.
     * An OPEN session whose {@code lastActivityAt} is past the window is crashed, stalled, or abandoned --
     * leaving it OPEN distorts the dashboard's per-agent open-session
     * count and lets CEL gates that key on {@code session.status == "OPEN"}
     * keep firing against an agent that's no longer working.
     *
     * <p>BLOCKED sessions are intentionally skipped -- they're awaiting
     * operator action, not an automatic close.
     *
     * <p>Runs at the top of every hour; advisory lock prevents concurrent
     * replicas from racing.
     */
    @Scheduled(cron="0 0 * * * *")
    public void autocloseIdleAgentSessions() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.AUTOCLOSE_IDLE_AGENT_SESSIONS);
            log.debug("autoclose idle agent sessions lock acquired {}", lock);
            if (lock) {
                try {
                    // Each session is judged by its org's window (task 6e7fe6fe); the sweep also
                    // sends the warning that comes before the close.
                    AgentSessionService.IdleSweep swept = agentSessionService.idleSweep(
                            java.time.ZonedDateTime.now(), io.reliza.model.WhoUpdated.getAutoWhoUpdated());
                    if (swept.closed() > 0 || swept.warned() > 0) {
                        log.info("Agent-session idle sweep: {} closed, {} warned", swept.closed(), swept.warned());
                    }
                } catch (Exception e) {
                    log.error("Exception in agent-session autoclose sweep", e);
                } finally {
                    releaseLock(AdvisoryLockKey.AUTOCLOSE_IDLE_AGENT_SESSIONS);
                }
            }
        } catch (Exception e) {
            log.error("agent-session autoclose sweep failed with an error", e);
        }
    }

    /**
     * Daily KEV catalog sync (Phase 6a). Interval-based rather than a fixed
     * cron so a fleet of replicas restarted together doesn't synchronise their
     * fetches on one wall-clock minute; the advisory lock dedupes whichever
     * replica ticks first. The 2-minute initial delay keeps the fetch and
     * first reconcile out of pod startup. Both knobs are properties so
     * the sandbox can shorten them for verification without a code change.
     *
     * <p>Lives in the shared scheduler (not {@code saas/}) because per the V54
     * per-org refactor KEV is a both-editions feature: the shared
     * {@code KevCatalogSyncService.syncCatalog()} iterates every org with an
     * enabled KEV integration, and CE installs mirror this class directly. The
     * sync's caller contract is to hold the {@code SYNC_KEV_CATALOG} advisory
     * lock, which this does.
     */
    @Scheduled(
            fixedDelayString = "${relizaprops.kevSyncInterval:PT24H}",
            initialDelayString = "${relizaprops.kevSyncInitialDelay:PT2M}")
    public void syncKevCatalog() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.SYNC_KEV_CATALOG);
            log.debug("KEV catalog sync lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    int added = kevCatalogSyncService.syncCatalog();
                    if (added > 0) {
                        log.info("KEV catalog sync: {} newly listed CVE(s)", added);
                    }
                } catch (Exception e) {
                    log.error("Exception during KEV catalog sync", e);
                } finally {
                    releaseLock(AdvisoryLockKey.SYNC_KEV_CATALOG);
                }
            }
        } catch (Exception e) {
            log.error("KEV catalog sync run failed with an error", e);
        }
    }

    /**
     * Detect the version of Dependency-Track integrations that have none, and
     * once a day check the ones detected as version 4 for an in-place upgrade
     * ({@link IntegrationService#redetectDtrackVersions}). Undetected ones are
     * taken as Dependency-Track 5 meanwhile. The short initial delay settles
     * them soon after startup, ahead of most drains; later runs cover an
     * instance that was unreachable. Each probe is one {@code /api/version}
     * call of at most 10 seconds. Shared, not {@code saas/}: CE has the
     * integration too.
     */
    @Scheduled(
            fixedDelayString = "${relizaprops.dtrackVersionRedetectInterval:PT1H}",
            initialDelayString = "${relizaprops.dtrackVersionRedetectInitialDelay:PT30S}")
    public void redetectDtrackVersions() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.REDETECT_DTRACK_VERSIONS);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    integrationService.redetectDtrackVersions();
                } catch (Exception e) {
                    log.error("Exception during Dependency-Track version re-detection", e);
                } finally {
                    releaseLock(AdvisoryLockKey.REDETECT_DTRACK_VERSIONS);
                }
            }
        } catch (Exception e) {
            log.error("Dependency-Track version re-detection run failed with an error", e);
        }
    }

    /** Default recompute sweep schedule -- 04:55 daily. */
    private static final String DEFAULT_RECOMPUTE_VULNERABILITY_RECORDS_CRON = "0 55 4 * * *";

    /**
     * Daily recompute sweep for {@code vulnerability_records}, in three
     * phases, each failing on its own. First, rows still in the shape written
     * before the merged scores list existed: converts them, and in the same
     * recompute fills a CVSS score from a vector where no source published
     * one. Second, rows keyed by an id their own aliases outrank (a GHSA-keyed
     * row whose CVE became known): moves them to the preferred id
     * ({@link VulnerabilityRecordService#rekeyOutrankedRecords}), before the
     * third phase, so a merged record's ranges are fetched the same night.
     * Third, affected ranges that are due for a fetch
     * ({@link AffectedRangesService#refreshDueAffectedRanges}). Shared, not
     * {@code saas/}: records are shared code, so CE runs both.
     *
     * <p>Daily at 04:55 by default ({@code relizaprops.recomputeVulnerabilityRecordsCron}),
     * in the quiet-hour band with the other daily housekeeping, not hourly:
     * the finders read every row's JSONB (no index covers their
     * predicates), about 1 GB of detoast at 100k rows. The conversion and
     * the re-key are one-shot -- every write since stores the new shape and
     * the preferred id, so later runs select zero rows and they suspend their
     * scans. The ranges phase reads the table every night, resuming where the
     * previous run stopped.
     */
    @Scheduled(cron = "${relizaprops.recomputeVulnerabilityRecordsCron:" + DEFAULT_RECOMPUTE_VULNERABILITY_RECORDS_CRON + "}")
    public void recomputeVulnerabilityRecords() {
        SchedulerGuard.runIsolated("recomputeVulnerabilityRecords", () -> {
            Boolean lock = getLock(AdvisoryLockKey.RECOMPUTE_VULNERABILITY_RECORDS);
            if (lock) {
                try {
                    SchedulerGuard.runIsolated("vulnerability record score conversion",
                            vulnerabilityRecordService::convertLegacyScoreRecords);
                    SchedulerGuard.runIsolated("vulnerability record re-key",
                            vulnerabilityRecordService::rekeyOutrankedRecords);
                    SchedulerGuard.runIsolated("vulnerability record affected ranges",
                            affectedRangesService::refreshDueAffectedRanges);
                } finally {
                    releaseLock(AdvisoryLockKey.RECOMPUTE_VULNERABILITY_RECORDS);
                }
            }
        });
    }

    // =====================================================================
    // Notification pipeline + finding-change v3 drains. These drive shared
    // services (NotificationFanOutService, NotificationDeliveryWorker,
    // NotificationRetentionService, FindingChangeEventBackfillService), so
    // their ticks live here in the shared scheduler -- both editions run
    // them. Edition-specific jobs (email digest, webhook prune, license,
    // perspective analytics) stay in the SAAS-side scheduler.
    // =====================================================================

    @Autowired
    NotificationFanOutService notificationFanOutService;

    @Autowired
    NotificationDeliveryWorker notificationDeliveryWorker;

    @Autowired
    NotificationRetentionService notificationRetentionService;

    @Autowired
    FindingChangeEventBackfillService findingChangeEventBackfillService;

    /**
     * Number of pending SBOM reconciles processed per tick. Bounds the work
     * one drain claims while holding the advisory lock; raise for burst
     * ingestion (see the 20k-release note in the reconcile drain) rather
     * than shortening the tick. Configurable via
     * {@code relizaprops.sbomReconcileDrainBatch} / {@code SBOM_RECONCILE_DRAIN_BATCH}.
     */
    @Value("${relizaprops.sbomReconcileDrainBatch:50}")
    private int sbomReconcileDrainBatch;

    /**
     * Number of outbox events drained per tick. Tuned: enough to make
     * progress on realistic per-org volumes without holding the advisory
     * lock unnecessarily long. Configurable via
     * {@code relizaprops.notificationOutboxBatch} for operator tuning
     * without a redeploy.
     */
    @Value("${relizaprops.notificationOutboxBatch:50}")
    private int notificationOutboxBatch;

    /**
     * Number of channel deliveries dispatched per tick. Sized similarly to
     * the outbox batch -- same "make progress on realistic volumes; don't
     * hold the lock unnecessarily long" trade-off.
     */
    @Value("${relizaprops.notificationDeliveryBatch:50}")
    private int notificationDeliveryBatch;

    /**
     * Outbox fan-out drain. Every 5 seconds, claim the
     * {@code DRAIN_NOTIFICATION_OUTBOX} advisory lock; if successful, hand
     * a batch of PENDING events that are DUE to {@link NotificationFanOutService},
     * which writes per-channel delivery rows and flips event status to
     * FANNED_OUT in the same transaction. A vuln event whose affected releases
     * are not resolvable yet is instead left PENDING with its due time pushed
     * forward, and is withheld as SUPPRESSED if still unresolvable once its
     * attempt budget is spent.
     *
     * <p>{@code fixedDelay} (not {@code fixedRate}) so a slow batch doesn't
     * pile up ticks -- next tick begins 5 s after the previous one returns.
     * The advisory lock cross-replica-serialises the work; a single
     * batch that takes longer than the tick interval is bounded by the
     * lock anyway.
     */
    @Scheduled(fixedDelayString = "PT5S")
    public void drainNotificationOutbox() {
        if (!notificationOutboxDrainEnabled) {
            return;
        }
        try {
            Boolean lock = getLock(AdvisoryLockKey.DRAIN_NOTIFICATION_OUTBOX);
            log.debug("notification outbox lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    int processed = notificationFanOutService.drainBatch(notificationOutboxBatch);
                    if (processed > 0) {
                        log.debug("Notification outbox fan-out processed {} events", processed);
                    }
                } catch (Exception e) {
                    log.error("Exception during notification outbox fan-out", e);
                } finally {
                    releaseLock(AdvisoryLockKey.DRAIN_NOTIFICATION_OUTBOX);
                }
            }
        } catch (Exception e) {
            log.error("Notification outbox drain run failed with an error", e);
        }
    }

    /**
     * Channel delivery drain. Every 5 seconds, claim the
     * {@code DRAIN_NOTIFICATION_DELIVERIES} advisory lock; if successful,
     * hand a batch of PENDING deliveries (whose {@code next_attempt_at}
     * has elapsed) to {@link NotificationDeliveryWorker}, which dispatches
     * each through the channel-specific dispatcher.
     *
     * <p>Two ticks run in parallel -- this one and the outbox drain -- on
     * separate advisory locks. They feed each other: outbox drain writes
     * PENDING delivery rows; this drain reads them.
     */
    @Scheduled(fixedDelayString = "PT5S")
    public void drainNotificationDeliveries() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.DRAIN_NOTIFICATION_DELIVERIES);
            log.debug("notification deliveries lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    int processed = notificationDeliveryWorker.drainBatch(notificationDeliveryBatch);
                    if (processed > 0) {
                        log.debug("Notification delivery worker processed {} rows", processed);
                    }
                } catch (Exception e) {
                    log.error("Exception during notification delivery dispatch", e);
                } finally {
                    releaseLock(AdvisoryLockKey.DRAIN_NOTIFICATION_DELIVERIES);
                }
            }
        } catch (Exception e) {
            log.error("Notification delivery drain run failed with an error", e);
        }
    }

    /**
     * Daily 04:45 UTC retention sweep over the notifications tables
     * (Phase 6c, S-2): events, deliveries and read marks older than each
     * org's {@code notificationRetentionDays} window. Slotted after the
     * 04:30 api_key_access purge to keep the nightly maintenance crons
     * staggered.
     */
    @Scheduled(cron = "0 45 4 * * *")
    public void purgeNotificationRows() {
        try {
            Boolean lock = getLock(AdvisoryLockKey.PURGE_NOTIFICATION_ROWS);
            log.debug("notification retention lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    int deleted = notificationRetentionService.purgeExpired();
                    if (deleted > 0) {
                        log.info("Notification retention sweep deleted {} rows", deleted);
                    }
                } finally {
                    releaseLock(AdvisoryLockKey.PURGE_NOTIFICATION_ROWS);
                }
            }
        } catch (Exception e) {
            log.error("Notification retention sweep failed", e);
        }
    }

    /**
     * Kill switch for the resumable v3 (events-lite) backfill drain. Defaults on; an operator can disable it
     * via {@code relizaprops.findingChangeV3BackfillDrainEnabled=false} (e.g. to pause the drain during a
     * controlling-instance rollout without stopping the daily repair sweep).
     */
    /**
     * Kill switch for the auto-integrate retry drain ({@code relizaprops.autoIntegrateDrainEnabled}).
     * The tick claims queued releases and clears their markers. The test build runs no ticks at all
     * (relizaprops.schedulingEnabled, see SchedulingConfig), so tests drive claim/marker state
     * through direct processPendingAutoIntegrate calls without a tick racing them.
     */
    @Value("${relizaprops.autoIntegrateDrainEnabled:true}")
    private boolean autoIntegrateDrainEnabled;

    /**
     * Kill switch for the orphaned-component GC on the same tick
     * ({@code relizaprops.orphanedComponentGcEnabled}). A component saved in one transaction and
     * attested in a later one is unbucketed, unmapped and unsupported in between -- exactly what
     * the GC deletes. The test build runs no ticks (relizaprops.schedulingEnabled), which is what
     * keeps such fixtures intact there; direct calls to gcOrphanedComponents are unaffected.
     */
    @Value("${relizaprops.orphanedComponentGcEnabled:true}")
    private boolean orphanedComponentGcEnabled;

    @Value("${relizaprops.findingChangeV3BackfillDrainEnabled:true}")
    private boolean findingChangeV3BackfillDrainEnabled;

    /**
     * Kill switch for the notification outbox fan-out drain. Defaults on. Mirrors
     * {@code findingChangeV3BackfillDrainEnabled}. Only the scheduled path takes the
     * advisory lock, so a direct {@code drainBatch} call would contend with a live
     * tick over the same rows; the test build runs no ticks
     * (relizaprops.schedulingEnabled), so tests calling it directly are not raced.
     */
    @Value("${relizaprops.notificationOutboxDrainEnabled:true}")
    private boolean notificationOutboxDrainEnabled;

    /**
     * Max branches the v3 backfill drain processes per tick -- the per-tick CPU bound. Conservative default
     * (25); raise once the marker-table drain rate is observed to be safe on the target instance.
     */
    @Value("${relizaprops.findingChangeV3BackfillBatchPerTick:25}")
    private int findingChangeV3BackfillBatchPerTick;

    /**
     * RESUMABLE, bounded per-tick BRANCH-GRAIN v3 (events-lite) backfill DRAIN (board task #38 follow-on) --
     * supersedes the former one-shot boot backfill, which re-walked every uncertified org from ZERO on each
     * boot and (org-grain all-or-nothing certification) never certified a very large instance. Each minute,
     * claim the {@code BACKFILL_FINDING_CHANGE_V3} advisory lock (REUSED so this and the daily repair sweep
     * stay mutually exclusive cluster-wide); if acquired, drain up to
     * {@code findingChangeV3BackfillBatchPerTick} un-marked branches, marking each cleanly-completed branch
     * durably so the next tick resumes instead of restarting. Certified orgs / a wholly-drained fleet are a
     * cheap no-op (per-org {@code needsV3Backfill} short-circuit). {@code fixedDelay} (not {@code fixedRate})
     * so a slow tick does not pile up.
     */
    @Scheduled(fixedDelayString = "PT60S")
    public void drainFindingChangeV3() {
        if (!findingChangeV3BackfillDrainEnabled) {
            return;
        }
        try {
            Boolean lock = getLock(AdvisoryLockKey.BACKFILL_FINDING_CHANGE_V3);
            log.debug("finding_change_events v3 drain lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    findingChangeEventBackfillService.drainV3Backfill(findingChangeV3BackfillBatchPerTick);
                } catch (Exception e) {
                    log.error("Exception during finding_change_events v3 drain", e);
                } finally {
                    releaseLock(AdvisoryLockKey.BACKFILL_FINDING_CHANGE_V3);
                }
            }
        } catch (Exception e) {
            log.error("finding_change_events v3 drain run failed with an error", e);
        }
    }

    /**
     * Repair-sweep lookback in days. The default (2) deliberately exceeds the daily cadence so every
     * transition is re-checked by two consecutive sweeps.
     *
     * <p>This value is also the sweep's MEMORY: it never revisits a release whose last {@code metrics_audit}
     * revision is older than the window, so it bounds how long a hole can go unrepaired before it becomes
     * permanent. Raising it widens both the safety margin and the cost (measured on a 2094-release /
     * 968k-event instance: ~40s per run at full history).
     *
     * <p>The inline default matters: {@code copy-src.sh} mirrors {@code src/} to CE but NOT
     * {@code application.yaml}, and the CE chart sets no corresponding env var -- so without it the next
     * mirror produces a CE backend that cannot start. Same for the two properties below.
     */
    @Value("${relizaprops.findingChangeRepairLookbackDays:2}")
    private int findingChangeRepairLookbackDays;

    /** Effective sweep schedule, read only to report it at startup (the annotation below binds it for real). */
    @Value("${relizaprops.findingChangeRepairCron:" + DEFAULT_REPAIR_CRON + "}")
    private String findingChangeRepairCron;

    /**
     * EMERGENCY kill switch for the daily repair sweep. Defaults on, and should stay on.
     *
     * <p>Unlike the drain's switch next to it, turning THIS off is not merely a pause: the sweep is the only
     * thing that heals v3 rows a best-effort live emit dropped, and it only looks back
     * {@code findingChangeRepairLookbackDays}. Disable it for longer than that and any hole created meanwhile
     * ages out of every future sweep -- it is then permanent, reverse-replay silently reconstructs across it,
     * and only a full re-backfill recovers the history. Disabling also stops the vacuous certification of
     * never-re-scanned orgs, which is what flips their reads to v3.
     *
     * <p>The usable budget is NOT the full lookback: a hole created the moment the sweep is disabled is only
     * repairable by a run at or before that moment plus the lookback, and the first run after re-enabling is
     * up to one cron period later. So the real margin is {@code lookbackDays - cronPeriod} -- ONE day at the
     * defaults, not two.
     *
     * <p>Deliberately a boolean rather than Spring's {@code cron = "-"} disable: a task that never fires
     * cannot report that it is off, and this one must not be allowed to rot unnoticed. Every skipped run logs
     * at ERROR, which is the level operator alerting actually fires on.
     */
    @Value("${relizaprops.findingChangeRepairEnabled:true}")
    private boolean findingChangeRepairEnabled;

    /** Default sweep schedule -- 03:35 daily. Shared by the annotation and the startup report. */
    private static final String DEFAULT_REPAIR_CRON = "0 35 3 * * *";

    /**
     * Consecutive runs skipped by the kill switch in THIS process. A count of runs, not elapsed wall-clock:
     * the exposure that matters is "how many repair opportunities were missed", the process cannot observe
     * when the flag was actually flipped (it is bound at startup), and a restart resets any elapsed-time
     * measure to zero while the risk keeps accruing.
     */
    private final AtomicInteger repairSweepSkippedRuns = new AtomicInteger();

    /**
     * DAILY v3 (events-lite) repair sweep -- v3 is the sole finding-change store and its best-effort live
     * emit needs a self-heal (a dropped v3 row is otherwise a permanent hole reverse-replay reconstructs
     * across). Bounded reseed of releases re-scanned in the last {@code findingChangeRepairLookbackDays}
     * days, re-diffed from {@code metrics_audit}; any hole self-heals within a day. Each repaired release is
     * logged at INFO and the sweep emits at most ONE aggregate line per cause per run -- a sweep that repairs
     * hundreds of releases must not produce hundreds of alerts. Repairs in v3-CERTIFIED orgs are ERROR (the
     * live emit was lost); repairs in orgs still being backfilled are INFO (expected rollout). Failures are
     * reported separately so a wholly-failed run is not silent.
     * Also vacuously v3-certifies never-re-scanned orgs. Shares the {@code BACKFILL_FINDING_CHANGE_V3}
     * advisory lock with the v3 backfill drain so the two never run concurrently.
     *
     * <p>Schedule and window are operator-tunable ({@code relizaprops.findingChangeRepairCron} /
     * {@code ...LookbackDays}); default 03:35 daily over 2 days. Widening the cron cadence without widening
     * the lookback narrows the overlap the lookback exists to provide -- keep the window comfortably longer
     * than the gap between runs. {@link #reportRepairSweepConfig()} states the effective settings at startup
     * and objects to values that would silently neuter the sweep.
     */
    @Scheduled(cron = "${relizaprops.findingChangeRepairCron:" + DEFAULT_REPAIR_CRON + "}")
    public void repairFindingChangeV3() {
        if (!findingChangeRepairEnabled) {
            // ERROR, not WARN: on an ERROR-only alerting channel a WARN here would be exactly the silent rot
            // this switch was made a boolean to avoid.
            log.error("finding_change_events v3 repair sweep is DISABLED "
                    + "(relizaprops.findingChangeRepairEnabled=false) -- skipped {} consecutive run(s) in this "
                    + "process. The sweep only looks back {} day(s) and the first run after re-enabling is up "
                    + "to one cron period later, so any v3 row dropped by a live emit while it stays off ages "
                    + "out of every future sweep and becomes permanent (recoverable only by a full "
                    + "re-backfill). Re-enable well inside that margin.",
                    repairSweepSkippedRuns.incrementAndGet(), findingChangeRepairLookbackDays);
            return;
        }
        repairSweepSkippedRuns.set(0);
        try {
            Boolean lock = getLock(AdvisoryLockKey.BACKFILL_FINDING_CHANGE_V3);
            log.debug("finding_change_events v3 repair sweep lock acquired {}", lock);
            if (Boolean.TRUE.equals(lock)) {
                try {
                    findingChangeEventBackfillService.repairSweepV3(findingChangeRepairLookbackDays);
                } finally {
                    releaseLock(AdvisoryLockKey.BACKFILL_FINDING_CHANGE_V3);
                }
            }
        } catch (Exception e) {
            log.error("finding_change_events v3 repair sweep failed", e);
        }
    }

    /**
     * States the repair sweep's EFFECTIVE settings once at startup, and objects to any that would silently
     * neuter it.
     *
     * <p>Exposing the schedule as a property re-opened the hole the boolean kill switch was chosen to close:
     * Spring treats {@code cron = "-"} as "never schedule", so an operator could disable the sweep with no
     * running task left to report it -- precisely the silent rot the boolean exists to prevent. A
     * non-positive lookback is the same defect by another route: the sweep runs, walks nothing, and repairs
     * nothing, forever, while looking healthy. Neither is rejected outright (an instance must still boot
     * during an incident) but both are stated at ERROR so they cannot pass unnoticed.
     */
    @PostConstruct
    void reportRepairSweepConfig() {
        String cron = findingChangeRepairCron != null ? findingChangeRepairCron.trim() : "";
        if (!findingChangeRepairEnabled) {
            // Deliberately NOT left to the per-run reminder. That reminder is up to one cron period away --
            // a full day at the defaults -- so after a restart this line is the only immediate evidence the
            // sweep is off, which is exactly when someone is most likely to be looking at the logs.
            log.error("finding_change_events v3 repair sweep is DISABLED at startup "
                    + "(relizaprops.findingChangeRepairEnabled=false) -- nothing will heal v3 rows dropped by "
                    + "a live emit, and holes older than the {} day(s) lookback can no longer be repaired at "
                    + "all. Next per-run reminder is one '{}' period away.",
                    findingChangeRepairLookbackDays, cron);
            return;
        }
        if (Scheduled.CRON_DISABLED.equals(cron) || cron.isEmpty()) {
            log.error("finding_change_events v3 repair sweep will NEVER RUN: "
                    + "relizaprops.findingChangeRepairCron is '{}', which Spring treats as disabled. Nothing "
                    + "will heal v3 rows dropped by a live emit, and no further log line will mention it. "
                    + "Use relizaprops.findingChangeRepairEnabled=false instead -- that path reports itself.",
                    cron);
            return;
        }
        if (findingChangeRepairLookbackDays <= 0) {
            log.error("finding_change_events v3 repair sweep is configured with lookbackDays={}, so every run "
                    + "will examine an empty window and repair nothing while appearing healthy. Set "
                    + "relizaprops.findingChangeRepairLookbackDays to at least 2 (longer than the gap between "
                    + "runs).", findingChangeRepairLookbackDays);
            return;
        }
        log.info("finding_change_events v3 repair sweep enabled -- cron '{}', lookback {} day(s)",
                cron, findingChangeRepairLookbackDays);
    }

}
