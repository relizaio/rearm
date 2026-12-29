/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.Release;
import io.reliza.repositories.dao.DateCountDao;
import jakarta.persistence.LockModeType;

public interface ReleaseRepository extends CrudRepository<Release, UUID> {

	@Transactional
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query(value = "SELECT i FROM Release i where uuid = :uuid")
	public Optional<Release> findByIdWriteLocked(UUID uuid);

	/**
	 * Commit ids of a branch's recent releases, projected. See
	 * {@code VariableQueries.FIND_BRANCH_HISTORY_COMMIT_IDS} for why this is not a row read.
	 * Each row is (sourceCodeEntry uuid as text, commits array as jsonb text).
	 */
	@Query(value = VariableQueries.FIND_BRANCH_HISTORY_COMMIT_IDS, nativeQuery = true)
	List<Object[]> findBranchHistoryCommitIds(@Param("branch") String branch, @Param("horizon") int horizon);
	
	@Query(
			value = VariableQueries.FIND_RELEASE_BY_ID_AND_ORG,
			nativeQuery = true)
	public Optional<Release> findReleaseByIdAndOrg(UUID releaseUuid, String orgUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_BRANCH,
			nativeQuery = true)
	List<Release> findReleasesOfBranch(String branchUuidAsString, String limitAsStr, String offsetAsStr);

	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_BRANCH_UP_TO_DATE,
			nativeQuery = true)
	List<Release> findReleasesOfBranchUpToDate(String branchUuidAsString, ZonedDateTime upToDate, String limitAsStr, String offsetAsStr);

	/** The branch's releases that carry a line order, highest first (TPF-182, design 3.5.1). */
	@Query(
			value = VariableQueries.FIND_LINE_ORDERED_RELEASES_OF_BRANCH,
			nativeQuery = true)
	List<Release> findLineOrderedReleasesOfBranch(String branchUuidAsString, String limitAsStr);

	/** {@link #findLineOrderedReleasesOfBranch} among the releases created before {@code upToDate}. */
	@Query(
			value = VariableQueries.FIND_LINE_ORDERED_RELEASES_OF_BRANCH_UP_TO_DATE,
			nativeQuery = true)
	List<Release> findLineOrderedReleasesOfBranchUpToDate(String branchUuidAsString, ZonedDateTime upToDate, String limitAsStr);

	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_BRANCH_WHERE_IN_SCE,
			nativeQuery = true)
	List<Release> findReleasesOfBranchWhereInSce(String branchUuidAsString, List<String> sces, String limitAsStr, String offsetAsStr);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_ORG,
			nativeQuery = true)
	List<Release> findReleasesOfOrg(String orgUuidAsString);

	@Query(
			value = VariableQueries.FIND_APPROVAL_CANDIDATE_RELEASES,
			nativeQuery = true)
	List<Release> findApprovalCandidateReleases(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuidsAsStrings") Collection<String> componentUuidsAsStrings,
			@Param("lifecyclesAsStrings") Collection<String> lifecyclesAsStrings,
			@Param("limitAsStr") String limitAsStr,
			@Param("offsetAsStr") String offsetAsStr);
	
	@Query(
			value = VariableQueries.FIND_ALL_PRODUCT_RELEASES_OF_ORG,
			nativeQuery = true)
	List<Release> findProductReleasesOfOrg(String orgUuidAsString, String limitAsStr, String offsetAsStr);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_COMPONENT,
			nativeQuery = true)
	List<Release> findReleasesOfComponent(String componentUuidAsString, String limitAsStr, String offsetAsStr);

	/**
	 * Batched (component_uuid, lifecycle) projection across many components in a single
	 * round-trip. Backs the synthetic {@code Component.effectiveLifecycle} GraphQL field
	 * so the components-list resolver doesn't need to N+1 per-component release lookups.
	 * Each row is a {@code String[2]} of [componentUuidAsString, lifecycle].
	 */
	@Query(
			value = VariableQueries.FIND_RELEASE_LIFECYCLES_BY_COMPONENTS,
			nativeQuery = true)
	List<Object[]> findReleaseLifecyclesByComponents(@Param("componentUuidsAsStrings") java.util.Collection<String> componentUuidsAsStrings);

	@Query(
			value = VariableQueries.COUNT_RELEASES_OF_ORG_BY_DATE,
			nativeQuery = true)
	List<DateCountDao> countReleasesOfOrgByDate(String orgUuidAsString, ZonedDateTime cutOffDate, String tz);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_ORG_BETWEEN_DATES,
			nativeQuery = true)
	List<Release> findReleasesOfOrgBetweenDates(String orgUuidAsString, ZonedDateTime startDate, ZonedDateTime endDate);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_COMPONENT_BETWEEN_DATES,
			nativeQuery = true)
	List<Release> findReleasesOfComponentBetweenDates(String componentUuidAsString, ZonedDateTime startDate, ZonedDateTime endDate);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_BRANCH_BETWEEN_DATES,
			nativeQuery = true)
	List<Release> findReleasesOfBranchBetweenDates(String branchUuidAsString, ZonedDateTime startDate, ZonedDateTime endDate);
	
	@Query(
			value = VariableQueries.COUNT_RELEASES_OF_COMPONENT_BY_DATE,
			nativeQuery = true)
	List<DateCountDao> countReleasesOfComponentByDate(String componentUuidAsString, ZonedDateTime cutOffDate, String tz);
	
	@Query(
			value = VariableQueries.COUNT_RELEASES_OF_BRANCH_BY_DATE,
			nativeQuery = true)
	List<DateCountDao> countReleasesOfBranchByDate(String branchUuidAsString, ZonedDateTime cutOffDate, String tz);
	
	@Query(
			value = VariableQueries.FIND_RELEASES_BY_DELIVERABLE_AND_ORG,
			nativeQuery = true)
	List<Release> findReleasesByDeliverable(String deliverableUuidAsString, String orgUuidAsString);
	
	/**
	 * This only locates releases by artifacts directly attached to release and not to its deliverables
	 * @param artifactUuidAsString
	 * @param orgUuidAsString
	 * @return
	 */
	@Query(
			value = VariableQueries.FIND_RELEASES_BY_ARTIFACT_AND_ORG,
			nativeQuery = true)
	List<Release> findReleasesByReleaseArtifact(String artifactUuidAsString, String orgUuidAsString);

	/** Uuid-only {@link #findReleasesByReleaseArtifact}, for the affected-release gather. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_ARTIFACT_AND_ORG,
			nativeQuery = true)
	List<UUID> findReleaseUuidsByReleaseArtifact(String artifactUuidAsString, String orgUuidAsString);

	/**
	 * Every release listing the artifact directly, in any organization: rule B's holder read
	 * (SCORE-52 ADR-8), which must see a listing of another organization to fail closed on it.
	 */
	@Query(
			value = VariableQueries.FIND_RELEASES_HOLDING_ARTIFACT,
			nativeQuery = true)
	List<Release> findReleasesHoldingArtifact(@Param("artUuidAsString") String artUuidAsString);

	@Query(
			value = VariableQueries.FIND_RELEASES_BY_SYNTHETIC_ARTIFACT_AND_ORG,
			nativeQuery = true)
	List<Release> findReleasesBySyntheticArtifact(String artifactUuidAsString, String orgUuidAsString);

	/** Uuid-only {@link #findReleasesBySyntheticArtifact}, for the affected-release gather. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_SYNTHETIC_ARTIFACT_AND_ORG,
			nativeQuery = true)
	List<UUID> findReleaseUuidsBySyntheticArtifact(String artifactUuidAsString, String orgUuidAsString);

	// SAFE-3 inventory holders (REQ-320): uuid-only, org-bound reads for the reconcile requests
	// where inventory sources are saved (SbomComponentService.requestReconcileFor*).

	/** Releases of the org whose variant lists the deliverable as outbound; uuid-only {@link #findReleasesByDeliverable}. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_DELIVERABLE_OUTBOUND,
			nativeQuery = true)
	List<UUID> findReleaseUuidsByDeliverableOutbound(String deliverableUuidAsString, String orgUuidAsString);

	/** Releases of the org listing the deliverable in inboundDeliverables. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_INBOUND_DELIVERABLE,
			nativeQuery = true)
	List<UUID> findReleaseUuidsByInboundDeliverable(String deliverableUuidAsString, String orgUuidAsString);

	/** Releases of the org listing as inbound a deliverable of the org that lists the artifact. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_INBOUND_DELIVERABLE_ARTIFACT,
			nativeQuery = true)
	List<UUID> findReleaseUuidsByInboundDeliverableArtifact(String artifactUuidAsString, String orgUuidAsString);

	/** Releases of the org referencing the source code entry, any component. */
	@Query(
			value = VariableQueries.FIND_RELEASE_UUIDS_BY_SCE,
			nativeQuery = true)
	List<UUID> findReleaseUuidsBySce(String sceUuidAsString, String orgUuidAsString);

	@Query(
			value = VariableQueries.FIND_PENDING_RELEASES_AFTER_CUTOFF,
			nativeQuery = true)
	List<Release> findPendingReleasesAfterCutoff(String lifecycle, String cutOffDate, int limit);
	
	@Query(
			value = VariableQueries.FIND_ALL_RELEASES_OF_ORG_BY_VERSION,
			nativeQuery = true)
	List<Release> findReleasesOfOrgByVersion(String orgUuidAsString, String version);

	@Query(
			value = VariableQueries.FIND_RELEASES_BY_SCE_AND_ORG,
			nativeQuery = true)
	List<Release> findReleaseBySce(String sceUuidAsString, String orgUuidAsString);

	@Query(
			value = VariableQueries.FIND_LATEST_RELEASE_BY_SCE_AND_ORG,
			nativeQuery = true)
	Optional<Release> findLatestReleaseBySce(String sceUuidAsString, String orgUuidAsString);

	/**
	 * Batched variant of {@link #findReleaseBySce}: releases of the org
	 * whose primary sourceCodeEntry OR commits[] list matches any of the
	 * given SCE UUIDs, in one round-trip. Both predicate branches are
	 * index-backed (see {@code FIND_RELEASES_BY_SCES_AND_ORG}).
	 */
	@Query(
			value = VariableQueries.FIND_RELEASES_BY_SCES_AND_ORG,
			nativeQuery = true)
	List<Release> findReleasesByScesIncludingCommits(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("sceUuidsAsStrings") String[] sceUuidsAsStrings);

	/**
	 * Find every release whose primary sourceCodeEntry is one of the given
	 * SCE UUIDs in a single round-trip. Hits the
	 * {@code releases_source_code_entry} expression index added in V30.
	 * Used by the PR aggregator to fan-in attributed releases for a PR's
	 * commits list.
	 */
	@Query(value = "SELECT * FROM rearm.releases r "
			+ "WHERE r.record_data->>'sourceCodeEntry' IN (:scesAsStrings)",
			nativeQuery = true)
	List<Release> findReleasesBySces(@Param("scesAsStrings") Collection<String> scesAsStrings);

	@Query(
			value = VariableQueries.FIND_RELEASE_BY_COMPONENT_AND_VERSION,
			nativeQuery = true)
	Optional<Release> findByComponentAndVersion(String compUuidAsString, String version);
	
	@Query(
			value = VariableQueries.FIND_PRODUCTS_THAT_HAVE_THIS_RELEASE,
			nativeQuery = true)
	List<Release> findProductsByRelease(String orgUuidAsString, String releaseUuidAsString);	

	/**
	 * The uuids of {@link #findProductsByRelease} a metrics push may re-queue, without loading the
	 * rows: products that are PENDING, CANCELLED or REJECTED, or on an archived branch or of an
	 * archived component, are left out (VariableQueries.METRICS_PUSH_ELIGIBLE).
	 */
	@Query(
			value = VariableQueries.FIND_PRODUCT_UUIDS_TO_REQUEUE_THAT_HAVE_THIS_RELEASE,
			nativeQuery = true)
	List<UUID> findProductUuidsToRequeueByRelease(String orgUuidAsString, String releaseUuidAsString);

	/** The products of {@link #findProductsByRelease} as metrics candidates, for the tick's product cascade. */
	@Query(
			value = VariableQueries.FIND_PRODUCT_METRICS_CANDIDATES_THAT_HAVE_THIS_RELEASE,
			nativeQuery = true)
	List<MetricsComputeCandidate> findProductMetricsCandidatesByRelease(String orgUuidAsString, String releaseUuidAsString);

	/** The organization of one release, read from its record without loading the row. */
	@Query(value = VariableQueries.FIND_ORG_OF_RELEASE, nativeQuery = true)
	Optional<String> findOrgOfRelease(@Param("uuid") UUID uuid);

	@Query(
			value = VariableQueries.FIND_PRODUCTS_THAT_HAVE_THESE_RELEASES,
			nativeQuery = true)
	List<Release> findProductsByReleases(String orgUuidAsString, String releaseArrString);	
	
	@Query(
		value = VariableQueries.LIST_RELEASES_BY_COMPONENT,
		nativeQuery = true
	)
	List<Release> listReleasesByComponent(String compUuidAsString);
	
	@Query(
		value = VariableQueries.LIST_RELEASES_BY_COMPONENTS,
		nativeQuery = true
	)
	List<Release> listReleasesByComponents(Collection<UUID> componentUuids);

	@Query(
			value = VariableQueries.FIND_RELEASES_OF_BRANCH_BETWEEN_DATES,
			nativeQuery = true)
	List<Release> findReleasesOfBranchBetweenDates(String branchUuidAsString, String fromDate, String toDate);
	
	@Query(
			value = VariableQueries.FIND_PREVIOUS_RELEASES_OF_BRANCH_FOR_RELEASE,
			nativeQuery = true)
	UUID findPreviousReleasesOfBranchForRelease(String branch, UUID release);
	
	@Query(
			value = VariableQueries.FIND_NEXT_RELEASES_OF_BRANCH_FOR_RELEASE,
			nativeQuery = true)
	UUID findNextReleasesOfBranchForRelease(String branch, UUID release);
	
	@Query(
			value = VariableQueries.FIND_LATEST_RELEASE_BEFORE_TIMESTAMP,
			nativeQuery = true)
	UUID findLatestReleaseBeforeTimestamp(String branchUuidAsString, String timestamp);

	@Query(
			value = VariableQueries.FIND_LATEST_RELEASE_AT_OR_BEFORE_TIMESTAMP,
			nativeQuery = true)
	UUID findLatestReleaseAtOrBeforeTimestamp(@Param("branchUuidAsString") String branchUuidAsString, @Param("timestamp") String timestamp);

	@Query(
			value = VariableQueries.FIND_LATEST_RELEASES_AT_OR_BEFORE_TIMESTAMP_BATCH,
			nativeQuery = true)
	List<Release> findLatestReleasesAtOrBeforeTimestampBatch(@Param("branchUuidStrings") String[] branchUuidStrings, @Param("timestamp") String timestamp);
	
	@Query(
			value = VariableQueries.FIND_DISTINCT_RELEASE_TAG_KEYS_OF_ORG,
			nativeQuery = true)
	List<String> findDistrinctReleaseKeysOfOrg(String orgUuidAsString);

	@Query(
			value = VariableQueries.FIND_RELEASES_BY_TAG_KEY,
			nativeQuery = true)
	List<Release> findReleasesByTagKey(String orgUuidAsString, String tagKey);

	@Query(
			value = VariableQueries.FIND_BRANCH_RELEASES_BY_TAG_KEY,
			nativeQuery = true)
	List<Release> findBranchReleasesByTagKey(String orgUuidAsString, String branchUuidAsString, String tagKey);
	
	@Query(
			value = VariableQueries.FIND_RELEASES_BY_TAG_KEY_VALUE,
			nativeQuery = true)
	List<Release> findReleasesByTagKeyAndValue(String orgUuidAsString, String tagKey, String tagValue);
	
	@Query(
			value = VariableQueries.FIND_BRANCH_RELEASES_BY_TAG_KEY_VALUE,
			nativeQuery = true)
	List<Release> findBranchReleasesByTagKeyAndValue(String orgUuidAsString, String branchUuidAsString, String tagKey, String tagValue);

	/**
	 * Per-org (org, SUM(metrics_revision), assembled_count) rows backing the
	 * today-analytics refresh change signal -- see the SQL comment in
	 * {@link VariableQueries#ORG_METRICS_SIGNALS}. Each row is
	 * [String orgUuid, Number revSum, Number assembledCount, Number maxUpdatedEpoch].
	 */
	@Query(
			value = VariableQueries.ORG_METRICS_SIGNALS,
			nativeQuery = true)
	List<Object[]> findOrgMetricsSignals();
	
	/**
	 * What the metrics tick reads of a release it picked: its uuid, the failure count the
	 * poison-pill fence escalates on ({@code flow_control.metricsComputeFailureCount}, null when
	 * unset) and whether it is a product (a non-empty {@code parentReleases}, for drain mode). The
	 * compute itself locks and reloads the row, so the tick never needs the entity.
	 */
	interface MetricsComputeCandidate {
		UUID getUuid();
		Integer getMetricsComputeFailureCount();
		/** {@code flow_control.metricsComputeUnfinishedCount} (TPF-329), null when unset. */
		Integer getMetricsComputeUnfinishedCount();
		Boolean getProduct();
	}

	/**
	 * A release the metrics tick holds after an attempt that did not finish (TPF-329), for the
	 * [METRICS-UNFINISHED] log line: its uuid, its unfinished count and the end of its hold as a
	 * UTC instant text ({@code ...Z}).
	 */
	interface MetricsComputeHold {
		UUID getUuid();
		Integer getUnfinishedCount();
		String getClaimedUntil();
	}

	/**
	 * What the board snapshot reads of a document release (TPF-279): its uuid, the stored specification name
	 * (null when the document names none) and whether a later version replaced it ({@code supersededBy} set,
	 * the test of {@code DocumentRef.superseded()}, task RD4-7). No entity, so nothing of the release's record,
	 * metrics or events is loaded or kept in the persistence context.
	 */
	interface DocumentMark {
		UUID getUuid();
		String getSpecification();
		Boolean getSuperseded();
	}

	/**
	 * The document marks of these releases in one statement (TPF-279), whatever their number. {@code uuids} is
	 * one comma-separated text of release uuids (the pattern of
	 * {@code SbomComponentSupportRepository.findRawByComponentUuids}): uuids of stored records, never request
	 * text. A release without a document object (absent or JSON null) and an unknown uuid return no row.
	 */
	@Query(value = """
			SELECT r.uuid AS "uuid",
			       r.record_data->'document'->>'specification' AS "specification",
			       (r.record_data->'document'->>'supersededBy') IS NOT NULL AS "superseded"
			FROM rearm.releases r
			WHERE r.uuid = ANY(CAST(string_to_array(:uuids, ',') AS uuid[]))
			  AND jsonb_typeof(r.record_data->'document') = 'object'
			""", nativeQuery = true)
	List<DocumentMark> findDocumentMarks(@Param("uuids") String uuids);

	/** The label of a draft's first SUBMISSION update event on its release (FDAW-343): no entity, no metrics. */
	interface DraftEventLabel {
		UUID getRelease();
		UUID getDraft();
		String getLabel();
	}

	/**
	 * For each (release, draft) of these releases of {@code org}, the first update event of scope {@code scope}
	 * whose objectId is one of {@code drafts}, in stored order: its oldValue when set, else its newValue
	 * (SubmissionService.discarded). {@code releases} and {@code drafts} are comma-joined uuids of stored rows,
	 * never request text; {@code org} and {@code scope} are passed, not written in the SQL. A release of another
	 * org, an unknown uuid and an update_events that is not an array return no row.
	 */
	@Query(value = """
			SELECT DISTINCT ON (r.uuid, e.ev->>'objectId')
			       r.uuid AS "release",
			       CAST(e.ev->>'objectId' AS uuid) AS "draft",
			       COALESCE(e.ev->>'oldValue', e.ev->>'newValue') AS "label"
			FROM rearm.releases r
			CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(r.update_events) = 'array'
			       THEN r.update_events ELSE CAST('[]' AS jsonb) END) WITH ORDINALITY AS e(ev, n)
			WHERE r.uuid = ANY(CAST(string_to_array(:releases, ',') AS uuid[]))
			  AND r.record_data->>'org' = :org
			  AND e.ev->>'rus' = :scope
			  AND e.ev->>'objectId' = ANY(string_to_array(:drafts, ','))
			ORDER BY r.uuid, e.ev->>'objectId', e.n
			""", nativeQuery = true)
	List<DraftEventLabel> findDraftEventLabels(@Param("org") String org, @Param("releases") String releases,
			@Param("drafts") String drafts, @Param("scope") String scope);

	/**
	 * What a release reference shows of a release (TPF-306, design 3.3): no entity, nothing of metrics or events.
	 * {@code lifecycle} is the stored name; {@code org} and {@code component} are uuid texts.
	 */
	interface ReleaseMark {
		UUID getUuid();
		String getOrg();
		String getComponent();
		String getVersion();
		String getLifecycle();
		Instant getCreatedDate();
	}

	/**
	 * A release mark with the branch the release is in and its line order (TPF-352, design 3.6): what "the newest
	 * release of a branch that has reached a lifecycle" is decided from. Both are null when the release has none.
	 */
	interface BranchReleaseMark extends ReleaseMark {
		String getBranch();
		String getLineOrder();
	}

	/**
	 * The marks of these releases in one statement, whatever their number. {@code uuids} is one comma-separated
	 * text of stored release uuids, never request text; an unknown uuid returns no row.
	 */
	@Query(value = VariableQueries.FIND_RELEASE_MARKS, nativeQuery = true)
	List<BranchReleaseMark> findReleaseMarks(@Param("uuids") String uuids);

	/**
	 * For each named branch, each component found on it and each named lifecycle, the newest release of {@code org}:
	 * at most one row per branch, component and lifecycle (TPF-352, design 3.5 and 3.6). {@code branches} is one comma-separated text of stored branch
	 * uuids and {@code lifecycles} one of lifecycle names, never request text.
	 */
	@Query(value = VariableQueries.FIND_NEWEST_RELEASE_MARKS_PER_BRANCH_AND_LIFECYCLE, nativeQuery = true)
	List<BranchReleaseMark> findNewestReleaseMarksPerBranchAndLifecycle(@Param("branches") String branches,
			@Param("lifecycles") String lifecycles, @Param("org") String org);

	/**
	 * The marks of one component's releases, any branch and lifecycle, newest first, at most {@code limit}: the
	 * releases the scope of a range link is tested over (TPF-306, design 3.7).
	 */
	@Query(value = VariableQueries.FIND_RELEASE_MARKS_OF_COMPONENT, nativeQuery = true)
	List<ReleaseMark> findReleaseMarksOfComponent(@Param("component") String component, @Param("limit") int limit);

	/** The BY_UPDATE metrics finder: the oldest {@code limit} eligible releases, as candidates (no entity). */
	@Query(
			value = VariableQueries.FIND_RELEASES_FOR_METRICS_COMPUTE_BY_UPDATE,
			nativeQuery = true)
	List<MetricsComputeCandidate> findReleasesForMetricsComputeByUpdate(int limit);

	/**
	 * The RECENT lane of the metrics tick (TPF-138): the eligible releases created in the last
	 * {@code recentWindowMinutes}, oldest-created first, at most {@code limit}, as candidates (no entity).
	 * Same eligibility as {@link #findReleasesForMetricsComputeByUpdate}; served by the V105 partial
	 * index on created_date.
	 */
	@Query(value = VariableQueries.FIND_RELEASES_FOR_METRICS_COMPUTE_RECENT, nativeQuery = true)
	List<MetricsComputeCandidate> findReleasesForMetricsComputeRecent(
			@Param("recentWindowMinutes") int recentWindowMinutes, @Param("limit") int limit);

	/**
	 * Backlog gauge for the hourly [METRICS-BACKLOG] log line: releases
	 * currently eligible for the BY_UPDATE metrics compute. The timestamp
	 * predicate is spelled identically to the finder's first condition so the
	 * V73 partial index serves it -- the count is pool-sized, not table-sized.
	 */
	@Query(value = VariableQueries.COUNT_RELEASES_ELIGIBLE_FOR_METRICS_COMPUTE_BY_UPDATE, nativeQuery = true)
	long countReleasesEligibleForMetricsCompute();

	/**
	 * Whether one release is eligible for the BY_UPDATE metrics compute: the finder's exact
	 * condition, for a single row. The finder itself returns only the oldest {@code limit}
	 * eligible releases, so "is X in findReleasesForMetricsComputeByUpdate(n)" stops answering
	 * "is X eligible" as soon as more than n other releases are -- which a shared test database
	 * reaches. Ask this instead.
	 */
	@Query(value = VariableQueries.IS_RELEASE_ELIGIBLE_FOR_METRICS_COMPUTE_BY_UPDATE, nativeQuery = true)
	boolean isEligibleForMetricsComputeByUpdate(UUID uuid);

	/**
	 * TPF-329: the releases in the metrics pool that the tick holds after an attempt that did not
	 * finish (a claim not yet passed), oldest-touched first, at most {@code limit}. Read once per tick
	 * by ReleaseService for its [METRICS-UNFINISHED] line, nothing else. Served by the V73 partial
	 * index; a held release outside the pool is not listed.
	 */
	@Query(value = VariableQueries.FIND_RELEASES_HELD_BY_METRICS_COMPUTE_CLAIM, nativeQuery = true)
	List<MetricsComputeHold> findReleasesHeldByMetricsComputeClaim(@Param("limit") int limit);

	/**
	 * TPF-68: of the given releases, those a stuck product may nudge: no firstScanned, not fenced,
	 * and SETTLED (outside the BY_UPDATE pool: last_updated_date at or before metrics.lastScanned).
	 * The pool and fence conditions are the negation of METRICS_COMPUTE_BY_UPDATE_ELIGIBLE's first
	 * conjunct and its second conjunct verbatim; keep them spelled as there. Its third conjunct (the
	 * held-empty park) is deliberately absent: a parked row is past its lastScanned, so it is never
	 * settled, and the nudge's touch would un-park it anyway.
	 */
	@Query(value = "SELECT uuid FROM rearm.releases "
			+ "WHERE uuid IN (:uuids) "
			+ "AND metrics->>'firstScanned' IS NULL "
			+ "AND metrics->>'lastScanned' IS NOT NULL "
			+ "AND last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0)) "
			+ "AND (flow_control->>'metricsComputeSkipUntil' IS NULL "
			+ "     OR (flow_control->>'metricsComputeSkipUntil')::timestamptz < now())",
			nativeQuery = true)
	List<UUID> findSettledUnscannedAmong(@Param("uuids") Collection<UUID> uuids);

	
	@Query(
		value = VariableQueries.FIND_RELEASE_UUIDS_SHARING_SCE_ARTIFACT,
		nativeQuery = true)
	List<UUID> findReleaseUuidsSharingSceArtifact(String artUuidAsString);

	@Query(
		value = VariableQueries.FIND_RELEASES_SHARING_DELIVRABLE_ARTIFACT,
		nativeQuery = true)
		List<Release> findReleasesSharingDeliverableArtifact(String artUuidAsString);

	/** Uuid-only {@link #findReleasesSharingDeliverableArtifact}, for the affected-release gather. */
	@Query(
		value = VariableQueries.FIND_RELEASE_UUIDS_SHARING_DELIVERABLE_ARTIFACT,
		nativeQuery = true)
	List<UUID> findReleaseUuidsSharingDeliverableArtifact(String artUuidAsString);

	@Query(
		value = VariableQueries.FIND_RELEASES_BY_ARTIFACTS_AND_ORG,
		nativeQuery = true)
	List<UUID> findReleasesByReleaseArtifacts(Collection<String> artifactUuidsAsStrings, String orgUuidAsString);

	/**
	 * Batched twin of {@link #findReleasesBySyntheticArtifact}: the uuids of the releases binding any of the
	 * artifacts as generated (TPF-131). This and the three other batched gather reads return uuids only.
	 */
	@Query(
		value = VariableQueries.FIND_RELEASES_BY_SYNTHETIC_ARTIFACTS_AND_ORG,
		nativeQuery = true)
	List<UUID> findReleasesBySyntheticArtifacts(Collection<String> artifactUuidsAsStrings, String orgUuidAsString);

	/**
	 * The releases of the source code entries carrying any of the artifacts, component-matched as
	 * {@link #findReleaseUuidsSharingSceArtifact}. The list is one text[] parameter: one GIN probe per
	 * artifact. This and {@link #findReleasesSharingDeliverableArtifacts} carry no org predicate.
	 */
	@Query(
		value = VariableQueries.FIND_RELEASES_SHARING_SCE_ARTIFACTS,
		nativeQuery = true)
	List<UUID> findReleasesSharingSceArtifacts(@Param("artifactUuidsAsStrings") String[] artifactUuidsAsStrings);

	@Query(
		value = VariableQueries.FIND_RELEASES_SHARING_DELIVERABLE_ARTIFACTS,
		nativeQuery = true)
	List<UUID> findReleasesSharingDeliverableArtifacts(@Param("artifactUuidsAsStrings") String[] artifactUuidsAsStrings);

	@Query(
		value = VariableQueries.FIND_RELEASES_BY_ORG_AND_IDENTIFIER,
		nativeQuery = true)
		List<Release> findReleasesByOrgAndIdentifier(String orgUuidAsString, String idType, String idValue);
	
	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VULNERABILITY,
			nativeQuery = true)
	List<UUID> findReleasesWithVulnerability(String orgUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VULNERABILITY_ANY_LOCATION,
			nativeQuery = true)
	List<UUID> findReleasesWithVulnerabilityAnyLocation(String orgUuidAsString, String findingId);

	/** Releases of the org carrying any of the ids as a primary id or an alias, one statement for the list (TPF-131, the KEV re-gate). */
	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_ANY_VULNERABILITY_ANY_LOCATION,
			nativeQuery = true)
	List<UUID> findReleasesWithAnyVulnerabilityAnyLocation(@Param("orgUuidAsString") String orgUuidAsString,
			@Param("findingIds") String[] findingIds);

	@Query(
			value = VariableQueries.EXISTS_RELEASE_WITH_VULNERABILITY_ANY_LOCATION,
			nativeQuery = true)
	boolean existsReleaseWithVulnerabilityAnyLocation(String orgUuidAsString, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VIOLATION,
			nativeQuery = true)
	List<UUID> findReleasesWithViolation(String orgUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_WEAKNESS,
			nativeQuery = true)
	List<UUID> findReleasesWithWeakness(String orgUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VULNERABILITY_IN_BRANCH,
			nativeQuery = true)
	List<UUID> findReleasesWithVulnerabilityInBranch(String orgUuidAsString, String branchUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VIOLATION_IN_BRANCH,
			nativeQuery = true)
	List<UUID> findReleasesWithViolationInBranch(String orgUuidAsString, String branchUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_WEAKNESS_IN_BRANCH,
			nativeQuery = true)
	List<UUID> findReleasesWithWeaknessInBranch(String orgUuidAsString, String branchUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VULNERABILITY_IN_COMPONENT,
			nativeQuery = true)
	List<UUID> findReleasesWithVulnerabilityInComponent(String orgUuidAsString, String componentUuidAsString, String location, String findingId);

	/** FDAW-226 3.2: the earliest stored attributedAt (epoch seconds) of the finding in a release of the component; null for none. */
	@Query(
			value = VariableQueries.EARLIEST_VULN_ATTRIBUTION_IN_COMPONENT,
			nativeQuery = true)
	BigDecimal findEarliestVulnAttributionInComponent(@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuidAsString") String componentUuidAsString, @Param("location") String location,
			@Param("findingId") String findingId);

	/** FDAW-226 3.2: the earliest stored attributedAt (epoch seconds) of the finding in a release of the org; null for none. */
	@Query(
			value = VariableQueries.EARLIEST_VULN_ATTRIBUTION_IN_ORG,
			nativeQuery = true)
	BigDecimal findEarliestVulnAttributionInOrg(@Param("orgUuidAsString") String orgUuidAsString,
			@Param("location") String location, @Param("findingId") String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_VIOLATION_IN_COMPONENT,
			nativeQuery = true)
	List<UUID> findReleasesWithViolationInComponent(String orgUuidAsString, String componentUuidAsString, String location, String findingId);

	@Query(
			value = VariableQueries.FIND_RELEASES_WITH_WEAKNESS_IN_COMPONENT,
			nativeQuery = true)
	List<UUID> findReleasesWithWeaknessInComponent(String orgUuidAsString, String componentUuidAsString, String location, String findingId);
	
	/**
	 * Earliest created_date among a component's releases (any lifecycle) --
	 * bound for the component-analytics lazy history backfill: no point
	 * walking chart days before the component's first release, and the
	 * guard keeps the leading-gap trigger from re-firing forever.
	 */
	@Query(value = """
			SELECT min(created_date) FROM rearm.releases
			WHERE record_data->>'component' = :componentUuidAsString
			""", nativeQuery = true)
	java.time.Instant findEarliestReleaseDateOfComponent(@Param("componentUuidAsString") String componentUuidAsString);

	/** Rows are (uuid, total_matches) -- capped uuid page + window count. */
	@Query(
			value = VariableQueries.FIND_RELEASES_BY_CVE_ID,
			nativeQuery = true)
	List<Object[]> findReleasesByCveId(String orgUuidAsString, String cveId, String branchScope, int limit);

	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET metrics = CAST(:metrics AS jsonb), metrics_revision = metrics_revision + 1 WHERE uuid = :uuid", nativeQuery = true)
	void updateMetrics(@Param("uuid") UUID uuid, @Param("metrics") String metrics);


	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET metrics_revision = metrics_revision + 1 WHERE uuid = :uuid", nativeQuery = true)
	void bumpMetricsRevision(@Param("uuid") UUID uuid);

	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET metrics = jsonb_set(coalesce(metrics, '{}'), '{lastScanned}', to_jsonb(extract(epoch from now()))), last_updated_date = now() WHERE uuid = :uuid", nativeQuery = true)
	void touchLastScanned(@Param("uuid") UUID uuid);

	/**
	 * TPF-208: {@link #touchLastScanned} for a release that is already settled, a no-op on a dirty
	 * one. The guard is the negation of the dirty term of the BY_UPDATE eligibility
	 * ({@code VariableQueries.METRICS_COMPUTE_BY_UPDATE_ELIGIBLE}) and deliberately ignores the
	 * fence: a dirty row behind a backoff fence still waits for its rescan. The non-rescan
	 * (triage) compute settles through this statement because it applies analyses only and has
	 * not consumed whatever made the row dirty -- a pushed product, or a release waiting for a
	 * rescan, must stay queued. The rescan settles keep {@link #touchLastScanned}.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET metrics = jsonb_set(coalesce(metrics, '{}'), '{lastScanned}', to_jsonb(extract(epoch from now()))), last_updated_date = now() "
			+ "WHERE uuid = :uuid "
			+ "AND last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0))", nativeQuery = true)
	void touchLastScannedIfSettled(@Param("uuid") UUID uuid);

	/**
	 * TPF-129: write the BOM tally (ReleaseMetricsDto.BomScanTally, as Utils.OM writes it) at
	 * metrics.bomScan in place: no metrics_revision bump, no audit row, last_updated_date untouched.
	 * The compute calls it when only the tally changed; the whole save carries the same key.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET metrics = jsonb_set(coalesce(metrics, '{}'), '{bomScan}', CAST(:tally AS jsonb)) WHERE uuid = :uuid", nativeQuery = true)
	void stampBomScanTally(@Param("uuid") UUID uuid, @Param("tally") String tally);

	/**
	 * What decides whether a release is scanned at all (task RD4-11), in one row: its component's
	 * kind as stored and whether it carries a board document. A primary-key read on each table, so
	 * the enqueue paths can ask without loading the release's JSONB columns. Empty for a missing
	 * release. Rows are [String kind (null when the component row or its kind is absent), Boolean
	 * document].
	 */
	@Query(value = "SELECT c.record_data->>'kind' AS kind, "
			+ "coalesce(jsonb_typeof(r.record_data->'document') = 'object', false) AS document "
			+ "FROM rearm.releases r "
			+ "LEFT JOIN rearm.components c ON c.uuid = CAST(r.record_data->>'component' AS uuid) "
			+ "WHERE r.uuid = :uuid", nativeQuery = true)
	List<Object[]> findScanFactsOf(@Param("uuid") UUID uuid);

	/**
	 * The ONLY writer of {@code approval_events}. The column is mapped
	 * {@code updatable = false} (see {@link Release}), so an
	 * ordinary release save cannot touch it and a stale caller cannot erase a
	 * committed vote. Callers MUST hold the row write lock.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases SET approval_events = CAST(:approvalEvents AS jsonb) WHERE uuid = :uuid", nativeQuery = true)
	void updateApprovalEvents(@Param("uuid") UUID uuid, @Param("approvalEvents") String approvalEvents);

	/**
	 * Append trigger and guard events to update_events in place: no revision, no last_updated_date
	 * (on releases that column is the BY_UPDATE metrics-queue signal), no who-updated keys and no
	 * audit row -- the event is the record, and the audit copy of record_data would be identical to
	 * the previous one (TPF-71 / TPF-106). The column is normalised to an array first (SQL NULL, JSON
	 * null or any non-array value becomes []), so the append cannot nest a non-array into a new
	 * array. Appends at the end: the write-order contract of ReleaseData.updateEvents holds.
	 *
	 * @param events a JSON array of one or more events in the shape saveRelease stores
	 *               (ReleaseData.updateEventsJson)
	 * @return the rows updated: 1, or 0 when no row has this uuid
	 */
	@Modifying(flushAutomatically = true)
	@Transactional
	@Query(value = "UPDATE rearm.releases SET update_events = "
			+ "(CASE WHEN jsonb_typeof(update_events) = 'array' THEN update_events ELSE cast('[]' as jsonb) END) "
			+ "|| cast(:events as jsonb) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	int appendUpdateEvents(@Param("uuid") UUID uuid, @Param("events") String events);

	@Query(
			value = VariableQueries.LIST_RELEASE_UUIDS_BY_COMPONENTS,
			nativeQuery = true)
	List<String> listReleaseUuidsByComponents(Collection<String> componentUuids);

	/**
	 * Mark the release as needing SBOM-component reconciliation. First-write
	 * wins on the timestamp so FIFO drain order is preserved when several
	 * triggers fire close together.
	 *
	 * <p>SAFE-3 REQ-302 (lost-request guard, decision d16): every request writes the row,
	 * in every state. When the marker is absent it sets the marker; otherwise it records
	 * {@code sbomReconcileRequestedAgain} (the marker's value is never rewritten, so FIFO
	 * order holds). The WHERE is {@code uuid = :uuid} and nothing else, never a predicate
	 * that can match no row: under READ COMMITTED an UPDATE that matches no row takes no
	 * row lock, so a drain statement on this release would not wait for the requester's
	 * commit and the pass could read the source the request was made for before it is
	 * committed. Written, the requester holds the release row lock until its transaction
	 * ends, and every drain UPDATE whose WHERE is true on the committed row (the stamp, the
	 * drop, the requeue, the failure record, and the clear while no re-request is committed)
	 * waits for it. The stamp removes a flag written while no pass runs; the clear refuses
	 * while one written during the pass is present.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = CASE "
			+ "    WHEN (flow_control->>'sbomReconcileRequestedAt') IS NULL "
			+ "        THEN jsonb_set(coalesce(flow_control, '{}'::jsonb), '{sbomReconcileRequestedAt}', to_jsonb(now()), true) "
			+ "    ELSE jsonb_set(flow_control, '{sbomReconcileRequestedAgain}', 'true'::jsonb, true) "
			+ "    END "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void markSbomReconcileRequested(@Param("uuid") UUID uuid);

	/**
	 * SAFE-3 REQ-302: stamp the start of a drain pass on a queued release, right before
	 * the pass reads the release. Sets {@code sbomReconcilePassStartedAt} and removes any
	 * {@code sbomReconcileRequestedAgain} left by an earlier pass, so only a request made
	 * from now on keeps the marker at the clear. A release with no marker is not stamped.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(flow_control - 'sbomReconcileRequestedAgain', "
			+ "    '{sbomReconcilePassStartedAt}', to_jsonb(now()), true) "
			+ "WHERE uuid = :uuid AND (flow_control->>'sbomReconcileRequestedAt') IS NOT NULL", nativeQuery = true)
	int stampSbomReconcilePassStarted(@Param("uuid") UUID uuid);

	/**
	 * Picked up by the every-minute dependency-track scheduler. Excludes rows
	 * still in failure-backoff. Oldest-first to drain backed-up work fairly.
	 *
	 * <p>Returns just UUIDs so the caller can iterate with a heap-pressure
	 * guard between {@code findById} calls -- at most one Release entity
	 * (and therefore at most one row's worth of JSONB snapshots) is
	 * resident in the persistence context at any moment. Loading full
	 * {@link Release} rows up front would trigger Hibernate dirty-checking
	 * snapshots that deep-copy every JSONB column via
	 * serialize->bytes->deserialize ({@code hypersistence-utils} {@code JsonType}),
	 * which was large enough to OOM the scheduler thread before the
	 * per-iteration heap guard fired.
	 */
	@Query(value = "SELECT uuid FROM rearm.releases r "
			+ "WHERE r.flow_control->>'sbomReconcileRequestedAt' IS NOT NULL "
			+ "AND (r.flow_control->>'sbomReconcileSkipUntil' IS NULL "
			+ "     OR (r.flow_control->>'sbomReconcileSkipUntil')::timestamptz < now()) "
			+ "ORDER BY (r.flow_control->>'sbomReconcileRequestedAt')::timestamptz ASC "
			+ "LIMIT :batchLimit", nativeQuery = true)
	List<UUID> findUuidsOfReleasesPendingSbomReconcile(@Param("batchLimit") int batchLimit);

	/**
	 * Clear the queue marker after a successful reconcile. Strips just the
	 * sbomReconcile* keys (preserves any future flow keys that may be
	 * sharing the column) and collapses an emptied object back to NULL.
	 *
	 * <p>SAFE-3 REQ-302: clears only when no request arrived during the pass
	 * ({@code sbomReconcileRequestedAgain} absent); returns 1 when it cleared, 0 when
	 * the re-request kept the marker (the caller then calls
	 * {@link #requeueSbomReconcile}) or the row is gone. Also strips
	 * {@code sbomReconcilePassStartedAt}.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    flow_control - 'sbomReconcileRequestedAt' - 'sbomReconcileSkipUntil' - 'sbomReconcileFailureCount' "
			+ "        - 'sbomReconcilePassStartedAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid AND (flow_control->>'sbomReconcileRequestedAgain') IS NULL", nativeQuery = true)
	int clearSbomReconcileRequested(@Param("uuid") UUID uuid);

	/**
	 * SAFE-36 REQ-3609: record how many BOM documents ReARM stored but could not analyse the
	 * last SBOM reconcile pass of the release read. Sets
	 * {@code flow_control.sbomNotAnalysableBomCount} when {@code count} is above 0 and
	 * removes the key when it is 0, collapsing an emptied object back to NULL. Changes no
	 * row when the stored key already says the count (the same value, or absent for 0).
	 * The clear, requeue, drop and failure statements name the keys they strip, so they
	 * keep this one.
	 *
	 * <p>Bookkeeping: writes no revision and no audit row; joins the caller's transaction.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = CASE WHEN :count > 0 "
			+ "    THEN jsonb_set(COALESCE(flow_control, '{}'::jsonb), '{sbomNotAnalysableBomCount}', "
			+ "        to_jsonb(CAST(:count AS integer)), true) "
			+ "    ELSE NULLIF(COALESCE(flow_control, '{}'::jsonb) - 'sbomNotAnalysableBomCount', '{}'::jsonb) END "
			+ "WHERE uuid = :uuid AND flow_control->'sbomNotAnalysableBomCount' IS DISTINCT FROM "
			+ "    CASE WHEN :count > 0 THEN to_jsonb(CAST(:count AS integer)) END", nativeQuery = true)
	int updateSbomNotAnalysableBomCount(@Param("uuid") UUID uuid, @Param("count") int count);

	/**
	 * SAFE-3 REQ-302: end a pass whose clear was refused by a re-request. Strips the two
	 * pass keys ({@code sbomReconcilePassStartedAt}, {@code sbomReconcileRequestedAgain})
	 * only, so the marker and its {@code sbomReconcileRequestedAt} stay: the release keeps
	 * its FIFO position and the next tick re-runs the pass.
	 *
	 * <p>Pinned (REQ-302, F-13): the WHERE is {@code uuid = :uuid} and nothing else, so this
	 * statement waits for every open requester of the release. When a re-request is already
	 * committed the clear refuses at once without waiting, and this requeue is the step that
	 * waits, so the next tick's stamp runs after that requester ended.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    flow_control - 'sbomReconcilePassStartedAt' - 'sbomReconcileRequestedAgain', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	int requeueSbomReconcile(@Param("uuid") UUID uuid);

	/**
	 * SAFE-3 REQ-302: drop the queue marker unconditionally (a release that is not
	 * scanned, {@code SbomComponentService.dropIfNotScannable}). Strips every
	 * sbomReconcile* key, the two pass keys included, so a marker left with
	 * {@code sbomReconcileRequestedAgain} by a pass the process died in still drops, and
	 * collapses an emptied object back to NULL. Returns 1 when it dropped a marker, 0
	 * when the release had none.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    flow_control - 'sbomReconcileRequestedAt' - 'sbomReconcileSkipUntil' - 'sbomReconcileFailureCount' "
			+ "        - 'sbomReconcilePassStartedAt' - 'sbomReconcileRequestedAgain', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid AND (flow_control->>'sbomReconcileRequestedAt') IS NOT NULL", nativeQuery = true)
	int dropSbomReconcileMarker(@Param("uuid") UUID uuid);

	/**
	 * Record a reconcile failure: bump the counter and push the next attempt
	 * out by {@code skipSeconds}. Leaves the requested-at timestamp in place
	 * so the row stays queued and retains FIFO position.
	 *
	 * <p>SAFE-3 REQ-302: also strips the two pass keys
	 * ({@code sbomReconcilePassStartedAt}, {@code sbomReconcileRequestedAgain}); the kept
	 * marker already re-runs the pass, which absorbs any request made during it. Pinned
	 * (REQ-302): the WHERE is {@code uuid = :uuid} and nothing else, so it waits for every
	 * open requester of the release.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no
	 * revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    jsonb_set(coalesce(flow_control, '{}'::jsonb) - 'sbomReconcilePassStartedAt' - 'sbomReconcileRequestedAgain', "
			+ "              '{sbomReconcileFailureCount}', "
			+ "              to_jsonb(coalesce((flow_control->>'sbomReconcileFailureCount')::int, 0) + 1), "
			+ "              true), "
			+ "    '{sbomReconcileSkipUntil}', "
			+ "    to_jsonb((now() + (:skipSeconds || ' seconds')::interval)::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void recordSbomReconcileFailure(@Param("uuid") UUID uuid, @Param("skipSeconds") int skipSeconds);

	/**
	 * Record an incomplete (or throwing) metrics compute: bump the counter and
	 * fence the release out of the metrics finders for {@code skipSeconds}.
	 * The release stays finder-eligible (an incomplete compute stamps no
	 * lastScanned) -- the fence only spaces retries, so a release waiting on an
	 * unscanned BOM / child doesn't occupy one of the per-tick finder slots
	 * every minute and starve younger rows behind it in the ORDER BY.
	 *
	 * <p>The attempt returned, so the tick's claim (TPF-329) is removed with it:
	 * {@code metricsComputeClaimedUntil} and {@code metricsComputeUnfinishedCount} are
	 * dropped in the same statement. So is the held-empty park ({@code metricsHeldEmptyAt},
	 * {@link #recordMetricsHeldEmpty}): a fenced row is not parked. A release save leaves the key,
	 * so a parked release that was saved and then fenced would otherwise carry a stale park value
	 * below its last_updated_date, which excludes nothing but misreports the row's state.
	 * In-place, no revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    jsonb_set(coalesce(flow_control, '{}'::jsonb) - 'metricsComputeClaimedUntil' - 'metricsComputeUnfinishedCount' "
			+ "              - 'metricsHeldEmptyAt', "
			+ "              '{metricsComputeFailureCount}', "
			+ "              to_jsonb(coalesce((flow_control->>'metricsComputeFailureCount')::int, 0) + 1), "
			+ "              true), "
			+ "    '{metricsComputeSkipUntil}', "
			+ "    to_jsonb((now() + (:skipSeconds || ' seconds')::interval)::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void recordMetricsComputeIncomplete(@Param("uuid") UUID uuid, @Param("skipSeconds") int skipSeconds);

	/**
	 * Park a release whose compute held its findings with NOTHING gathered (the RELEASE-LEVEL HOLD,
	 * gathered=0; ReleaseMetricsComputeService.computeReleaseMetricsOnRescan). Retrying it cannot change
	 * the outcome: only a change to the release can, and every such change re-queues it by itself (a
	 * release save moves last_updated_date; an SCE or deliverable attach and every scan push runs a
	 * touch, which strips this key). So instead of the escalating fence, record
	 * {@code metricsHeldEmptyAt} = the release's CURRENT last_updated_date -- the dirty marker the
	 * compute just read under the row lock -- and drop the fence and its failure count. The BY_UPDATE
	 * eligibility (VariableQueries.METRICS_COMPUTE_BY_UPDATE_ELIGIBLE) skips the row until
	 * last_updated_date is later than the recorded value.
	 *
	 * <p>The value is last_updated_date rendered as text and read back with {@code ::timestamptz},
	 * the spelling metricsComputeSkipUntil uses: timestamptz text carries the offset and microseconds,
	 * so the round trip is exact and an unchanged row compares equal, never later. Not modelled in
	 * {@link io.reliza.model.FlowControl} on purpose: a whole-record write of flow_control (none exists
	 * today; @DynamicUpdate writes the column only when the in-memory value changed) could then only
	 * DROP the key, which un-parks the release for one compute, never restore a stale one.
	 *
	 * <p>Bookkeeping: an in-place native update of {@code flow_control}; writes no revision and no
	 * audit row, and leaves last_updated_date alone.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    coalesce(flow_control, '{}'::jsonb) - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount', "
			+ "    '{metricsHeldEmptyAt}', "
			+ "    to_jsonb(last_updated_date::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void recordMetricsHeldEmpty(@Param("uuid") UUID uuid);

	/**
	 * Drop the metrics-compute backoff fence. Called when a compute finishes
	 * complete (fresh start for any future wait) and when a release is settled
	 * as not scannable. Containing products are not cleared here: a child's
	 * metrics change re-queues them with {@link #touchForMetricsRecompute}
	 * (ReleaseMetricsComputeService.markContainingProductsStale), which drops
	 * the fence too, and a product at the backoff cap re-queues its settled
	 * unscanned children the same way (TPF-68). The tick's claim (TPF-329,
	 * {@code metricsComputeClaimedUntil} and {@code metricsComputeUnfinishedCount})
	 * is dropped with it: the compute returned. Also drops the held-empty park
	 * ({@link #recordMetricsHeldEmpty}): a complete compute ends any wait. The
	 * WHERE guard makes the common case without a fence, a claim or a park a
	 * no-op. In-place, no revision and no audit row.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    flow_control - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount' "
			+ "                 - 'metricsComputeClaimedUntil' - 'metricsComputeUnfinishedCount' "
			+ "                 - 'metricsHeldEmptyAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid "
			+ "AND (flow_control->>'metricsComputeSkipUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsComputeClaimedUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsHeldEmptyAt' IS NOT NULL)", nativeQuery = true)
	void clearMetricsComputeBackoff(@Param("uuid") UUID uuid);

	/**
	 * TPF-329: claim a release for one metrics compute of the tick, before the compute starts. Adds one to
	 * {@code flow_control.metricsComputeUnfinishedCount} and sets {@code metricsComputeClaimedUntil} to
	 * {@code now() + holdSeconds}, only when no claim on the row is still running. Its own transaction, so
	 * the claim is committed on return, before the compute's transaction begins, and holds if the process
	 * ends during the compute. Two claims of one release wait for the row; the second re-evaluates the
	 * condition on the committed row and updates nothing. Called only by the release metrics tick
	 * (ReleaseService.computeMetricsForReleaseList). In-place, no revision and no audit row; the pushes
	 * leave both keys.
	 *
	 * @return 1 when claimed, 0 when an earlier claim still holds the release or the release is gone
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    jsonb_set(coalesce(flow_control, '{}'::jsonb), "
			+ "              '{metricsComputeUnfinishedCount}', "
			+ "              to_jsonb(coalesce((flow_control->>'metricsComputeUnfinishedCount')::int, 0) + 1), "
			+ "              true), "
			+ "    '{metricsComputeClaimedUntil}', "
			+ "    to_jsonb((now() + (:holdSeconds || ' seconds')::interval)::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid "
			+ "AND (flow_control->>'metricsComputeClaimedUntil' IS NULL "
			+ "     OR (flow_control->>'metricsComputeClaimedUntil')::timestamptz < now())", nativeQuery = true)
	int claimMetricsCompute(@Param("uuid") UUID uuid, @Param("holdSeconds") int holdSeconds);

	/**
	 * TPF-329: drop the tick's claim after its compute returned inside the process, whatever it did. In the
	 * usual case the compute has already removed it (through {@link #clearMetricsComputeBackoff} or
	 * {@link #recordMetricsComputeIncomplete}) and this matches no row; it covers the endings that write
	 * neither. Leaves the failure count and the delay alone. Called only by the release metrics tick.
	 * In-place, no revision and no audit row.
	 *
	 * @return 1 when a claim was dropped, 0 otherwise
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF(flow_control - 'metricsComputeClaimedUntil' - 'metricsComputeUnfinishedCount', '{}'::jsonb) "
			+ "WHERE uuid = :uuid "
			+ "AND flow_control->>'metricsComputeClaimedUntil' IS NOT NULL", nativeQuery = true)
	int dropMetricsComputeClaim(@Param("uuid") UUID uuid);

	/**
	 * Turn JIT off for the rest of the caller's transaction; SET LOCAL reverts at commit, so the
	 * pooled connection is unaffected. Called before the metrics pushes: their skip test
	 * (VariableQueries.METRICS_PUSH_ELIGIBLE) is two primary-key subqueries per candidate row,
	 * cheap in fact, but the planner prices them against the jsonb probes' inflated row estimates
	 * (about 100k rows for a product read that returns a few thousand), and the plan cost then
	 * crosses jit_above_cost: measured 140-230ms of LLVM compile per execution on a seeded
	 * database, for statements that run in well under a millisecond without it. The metrics
	 * finders do the same (ReleaseService.findForMetricsComputeJitOff). Joins the caller's
	 * transaction; every push runs in one.
	 */
	@Transactional
	@Modifying
	@Query(value = "SET LOCAL jit = off", nativeQuery = true)
	void disableJitForTransaction();

	/**
	 * Force a release back into the {@code BY_UPDATE} metrics finder pool:
	 * bump {@code last_updated_date} past {@code metrics.lastScanned} and drop
	 * any compute fence and held-empty park ({@link #recordMetricsHeldEmpty}) in
	 * the same statement. Used to propagate a CHILD
	 * release's metrics change to its containing PRODUCT releases -- a settled
	 * product (lastScanned stamped, row untouched since) is invisible to every
	 * finder, so without this touch its aggregate freezes at whatever its
	 * children looked like when it last computed (observed in prod: a product
	 * release aggregated once at creation and ignored three days of new child
	 * findings, including a new critical).
	 *
	 * <p>TPF-272: the bump is clock_timestamp(), the time the row is written, after the row lock is
	 * held, so it is later than the lastScanned of every compute that committed before it, whatever
	 * the order in which PostgreSQL grants a waited-for lock.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET last_updated_date = clock_timestamp(), "
			+ "    flow_control = NULLIF("
			+ "    coalesce(flow_control, '{}'::jsonb) - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount' - 'metricsHeldEmptyAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid "
			// No-op guard (all four touches): a row already past its lastScanned with no
			// fence is queued for BY_UPDATE regardless; rewriting it again per scan event
			// is pure write amplification (row churn + partial-index churn). A PARKED row
			// (metricsHeldEmptyAt, see recordMetricsHeldEmpty) is past its lastScanned and
			// unfenced too, but is NOT queued: the finder skips it until last_updated_date
			// moves. So the guard must let it through, or the wakeup this touch carries is
			// lost; the strip above then un-parks it whatever the timestamps say.
			+ "AND (last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0)) "
			+ "     OR flow_control->>'metricsComputeSkipUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsHeldEmptyAt' IS NOT NULL)", nativeQuery = true)
	void touchForMetricsRecompute(@Param("uuid") UUID uuid);

	/**
	 * TPF-272: lock a release row before a guarded touch that follows another release's commit. Waits
	 * for a metrics compute of this release that is in flight (it holds the row from its first
	 * statement, findByIdWriteLocked), so the touch that follows, a new statement, decides on what
	 * that compute committed. FOR NO KEY UPDATE is the lock the touch's own UPDATE takes, and it
	 * conflicts with the compute's PESSIMISTIC_WRITE whether Hibernate renders that as FOR UPDATE or
	 * FOR NO KEY UPDATE. Uuid only: no entity is loaded. Empty for a release that no longer exists.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	@Query(value = "SELECT uuid FROM rearm.releases WHERE uuid = :uuid FOR NO KEY UPDATE", nativeQuery = true)
	List<UUID> lockForMetricsPush(@Param("uuid") UUID uuid);

	/**
	 * TPF-272: lockForMetricsPush without the wait. Empty when the row is locked by another
	 * transaction (a metrics compute of this release in flight, another push, a record write) or no
	 * longer exists; the caller then hands the push to the push executor, whose lockForMetricsPush
	 * waits. A FOR KEY SHARE (a foreign-key check) does not conflict with FOR NO KEY UPDATE, so it
	 * does not make a row look locked.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	@Query(value = "SELECT uuid FROM rearm.releases WHERE uuid = :uuid FOR NO KEY UPDATE SKIP LOCKED", nativeQuery = true)
	List<UUID> tryLockForMetricsPush(@Param("uuid") UUID uuid);

	/**
	 * Drain-mode product deferral: push an ALREADY-ELIGIBLE release to the back
	 * of the oldest-first BY_UPDATE queue by bumping {@code last_updated_date},
	 * changing nothing else. The predicate is the OPPOSITE of
	 * {@link #touchForMetricsRecompute}'s no-op guard on purpose: that guard
	 * no-ops exactly the eligible rows this method must reorder, while this one
	 * refuses to bump a settled row (which would newly ENQUEUE it rather than
	 * reorder it). Fences are left alone -- a fenced row isn't being fetched in
	 * the first place.
	 *
	 * @return 1 if the row was reordered, 0 if it was not eligible (settled
	 *   concurrently -- caller should just move on)
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET last_updated_date = now() "
			+ "WHERE uuid = :uuid "
			+ "AND last_updated_date > to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0))",
			nativeQuery = true)
	int deferMetricsRecompute(@Param("uuid") UUID uuid);

	/**
	 * Event-driven replacement for the BY_OUTBOUND_DELIVERABLES poll: when an
	 * artifact's metrics land (scan result), push every release that carries
	 * it as an outbound-deliverable artifact back into the {@code BY_UPDATE}
	 * metrics finder pool -- same touch semantics as
	 * {@link #touchForMetricsRecompute} (bump past lastScanned + drop the
	 * fence, which exists precisely to wait for this scan event). Resolved
	 * via the V68 GIN indexes in two containment probes (~2.5ms at 300k
	 * deliverables, measured) -- the polling finder at that scale costs 1.7s
	 * per tick and times out on large instances. No-op (empty IN-set) for
	 * artifacts not attached to any deliverable. Like every scan push, it skips
	 * releases that never need a refresh (VariableQueries.METRICS_PUSH_ELIGIBLE).
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases r "
			+ "SET last_updated_date = now(), "
			+ "    flow_control = NULLIF("
			+ "    coalesce(flow_control, '{}'::jsonb) - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount' - 'metricsHeldEmptyAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid IN ("
			+ "    SELECT DISTINCT (var.record_data->>'release')::uuid "
			+ "    FROM rearm.deliverables del "
			+ "    JOIN rearm.variants var "
			+ "      ON var.record_data->'outboundDeliverables' @> to_jsonb(del.uuid::text) "
			+ "    WHERE del.record_data->'artifacts' @> to_jsonb(cast(:artifactUuidAsString as text))) "
			+ "AND (last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0)) "
			+ "     OR flow_control->>'metricsComputeSkipUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsHeldEmptyAt' IS NOT NULL) "
			+ "AND " + VariableQueries.METRICS_PUSH_ELIGIBLE,
			nativeQuery = true)
	void touchReleasesByScannedDeliverableArtifact(@Param("artifactUuidAsString") String artifactUuidAsString);

	/**
	 * SCE counterpart of {@link #touchReleasesByScannedDeliverableArtifact}: push
	 * every release whose SOURCE-CODE-ENTRY carries this artifact back into the
	 * {@code BY_UPDATE} metrics finder pool.
	 *
	 * <p>Component scoping is load-bearing. An SCE is canonical per
	 * {@code (vcs, commit)} and shared by every component built from that commit,
	 * with each per-component artifact tagged with the attaching component's
	 * uuid. Touching on artifact identity alone would wake every sibling
	 * component's release on a monorepo commit -- exactly the over-reach the
	 * artifact-table filter (#206) was added to prevent on the read side. The
	 * component match mirrors {@code FIND_RELEASE_UUIDS_SHARING_SCE_ARTIFACT}.
	 *
	 * <p>The containment predicate is index-friendly (V71 GIN on
	 * {@code record_data->'artifacts'}); the componentUuid is then extracted by
	 * expanding only the handful of SCE rows that matched. Releases that never
	 * need a refresh are skipped (VariableQueries.METRICS_PUSH_ELIGIBLE).
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases r "
			+ "SET last_updated_date = now(), "
			+ "    flow_control = NULLIF("
			+ "    coalesce(flow_control, '{}'::jsonb) - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount' - 'metricsHeldEmptyAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid IN ("
			+ "    SELECT sr.uuid "
			+ "    FROM rearm.source_code_entries sce "
			+ "    CROSS JOIN LATERAL jsonb_array_elements(sce.record_data->'artifacts') AS art "
			+ "    JOIN rearm.releases sr "
			+ "      ON sr.record_data->>'sourceCodeEntry' = sce.uuid::text "
			+ "     AND ((art->>'componentUuid') IS NULL "
			+ "          OR (sr.record_data->>'component')::uuid = (art->>'componentUuid')::uuid) "
			+ "    WHERE sce.record_data->'artifacts' @> jsonb_build_array("
			+ "              jsonb_build_object('artifactUuid', cast(:artifactUuidAsString as text))) "
			+ "      AND art->>'artifactUuid' = cast(:artifactUuidAsString as text)) "
			+ "AND (last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0)) "
			+ "     OR flow_control->>'metricsComputeSkipUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsHeldEmptyAt' IS NOT NULL) "
			+ "AND " + VariableQueries.METRICS_PUSH_ELIGIBLE,
			nativeQuery = true)
	void touchReleasesByScannedSceArtifact(@Param("artifactUuidAsString") String artifactUuidAsString);

	/**
	 * Direct-attachment counterpart, retiring the BY_ARTIFACT_DIRECT poll: when
	 * an artifact's metrics land, push every release that carries it DIRECTLY in
	 * {@code record_data->'artifacts'} back into the {@code BY_UPDATE} pool.
	 * The whole-column containment probe rides {@code idx_releases_record_data_gin}
	 * (V61, jsonb_path_ops). Unlike the deliverable/SCE cases there is no
	 * attach-time counterpart call: attaching an artifact directly to a release
	 * modifies the release row itself, so the ordinary save already bumps
	 * {@code last_updated_date} and BY_UPDATE sees it. Releases that never need a
	 * refresh are skipped (VariableQueries.METRICS_PUSH_ELIGIBLE).
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases r "
			+ "SET last_updated_date = now(), "
			+ "    flow_control = NULLIF("
			+ "    coalesce(flow_control, '{}'::jsonb) - 'metricsComputeSkipUntil' - 'metricsComputeFailureCount' - 'metricsHeldEmptyAt', "
			+ "    '{}'::jsonb) "
			+ "WHERE record_data @> jsonb_build_object("
			+ "          'artifacts', jsonb_build_array(cast(:artifactUuidAsString as text))) "
			+ "AND (last_updated_date <= to_timestamp(coalesce(cast (metrics->>'lastScanned' as float), 0)) "
			+ "     OR flow_control->>'metricsComputeSkipUntil' IS NOT NULL "
			+ "     OR flow_control->>'metricsHeldEmptyAt' IS NOT NULL) "
			+ "AND " + VariableQueries.METRICS_PUSH_ELIGIBLE,
			nativeQuery = true)
	void touchReleasesByScannedArtifactDirect(@Param("artifactUuidAsString") String artifactUuidAsString);

	// ---------------------------------------------------------------------
	// Auto-integrate queue -- same flow_control marker pattern as the SBOM
	// reconcile queue above. Lets release-create mark a release as needing
	// product feature-set auto-integration and have it run AFTER COMMIT on a
	// bounded executor (off the request connection), with durable retry so a
	// transient failure (e.g. DB pool pressure) self-heals instead of being
	// silently dropped. No migration: flow_control is JSONB.
	// ---------------------------------------------------------------------

	/**
	 * Always bumps {@code autoIntegrateRequestedAt}. This used to be first-write-wins, which
	 * combined with the unconditional clear below into a lost wake-up: a re-trigger arriving
	 * while a worker held the lease was a no-op here, the claim was lost to the lease, and the
	 * in-flight worker's clear then erased the queue entry -- the re-trigger was dropped
	 * entirely (no scheduler retry). Bumping the timestamp lets the clear detect that a request
	 * arrived after the claim and preserve it.
	 *
	 * <p>Does NOT yet clear the failure fence. Clearing it is the point of this work -- an operator
	 * who fixes a broken integration should not wait out the escalating cooldown -- but during a
	 * rolling deploy {@code autoIntegrateSkipUntil} is still an OLD pod's live lease, and dropping
	 * it would let that pod re-claim a release it is already integrating. Step 2 adds the clear,
	 * once no pod writes the lease there any more.
	 *
	 * <p>Safe now that the lease lives on {@code autoIntegrateClaimedAt}: this touches only the
	 * fence, so a worker running right now keeps its claim. While the two shared one key this same
	 * clear cancelled in-flight leases and allowed double-integration.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(coalesce(flow_control, '{}'::jsonb), '{autoIntegrateRequestedAt}', to_jsonb(clock_timestamp()), true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void markAutoIntegrateRequested(@Param("uuid") UUID uuid);

	/**
	 * {@link #markAutoIntegrateRequested} for several releases in one statement (a batch create).
	 *
	 * <p>Both stamp {@code clock_timestamp()}, not {@code now()}: {@code now()} is the START of the
	 * caller's transaction, so a request written late in a long transaction could be dated before a
	 * worker's claim that happened meanwhile, and that worker's clear (which keeps the queue entry
	 * only when requestedAt > claimedAt) would then wipe the new request.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(coalesce(flow_control, '{}'::jsonb), '{autoIntegrateRequestedAt}', to_jsonb(clock_timestamp()), true) "
			+ "WHERE uuid IN (:uuids)", nativeQuery = true)
	void markAutoIntegrateRequestedAll(@Param("uuids") Collection<UUID> uuids);

	/**
	 * Atomic claim of a queued auto-integrate. The immediate after-commit run
	 * and the per-minute scheduler drain can otherwise pick up the SAME queued
	 * release concurrently (the marker is only cleared at the end of a run) and
	 * double-integrate it -- observed as duplicate same-second product releases.
	 * Stamps {@code autoIntegrateClaimedAt} iff the release is queued, not fenced by a failure
	 * backoff, and not already leased; returns 0 when the claim is lost (or nothing is queued) so
	 * the caller skips. A successful run clears all markers; a failed run arms the retry fence; a
	 * crashed run leaves {@code claimedAt} to age past the lease, after which the scheduler retries.
	 *
	 * <p>The LEASE is moving to {@code claimedAt + leaseSeconds} and away from
	 * {@code autoIntegrateSkipUntil}. Those are two different things -- "a worker is running this
	 * right now" and "this failed, do not retry before X" -- and while they share one key, any
	 * write that clears the fence also silently cancels a running worker's lease and lets a second
	 * worker claim the same release: the double-integration this claim exists to prevent.
	 *
	 * <p>STEP 1 of a two-release migration. This version writes BOTH keys and honours EITHER as a
	 * lease, so it is compatible in both directions with a pod running the previous release --
	 * which reads only {@code skipUntil}. Deployments here are RollingUpdate with maxSurge, so old
	 * and new pods overlap for tens of seconds and a one-shot switch would leave the new pod's
	 * claim invisible to the old one. Once this release is everywhere, step 2 drops the
	 * {@code skipUntil} write from the claim and lets a fresh trigger clear the fence.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(jsonb_set(coalesce(flow_control, '{}'::jsonb), "
			+ "    '{autoIntegrateSkipUntil}', "
			+ "    to_jsonb((now() + (:leaseSeconds || ' seconds')::interval)::text), true), "
			+ "    '{autoIntegrateClaimedAt}', to_jsonb(now()), true) "
			+ "WHERE uuid = :uuid AND (flow_control->>'autoIntegrateRequestedAt') IS NOT NULL "
			+ "AND ((flow_control->>'autoIntegrateSkipUntil') IS NULL "
			+ "     OR (flow_control->>'autoIntegrateSkipUntil')::timestamptz < now()) "
			+ "AND ((flow_control->>'autoIntegrateClaimedAt') IS NULL "
			+ "     OR (flow_control->>'autoIntegrateClaimedAt')::timestamptz "
			+ "         + (:leaseSeconds || ' seconds')::interval < now())", nativeQuery = true)
	int claimAutoIntegrate(@Param("uuid") UUID uuid, @Param("leaseSeconds") int leaseSeconds);

	/**
	 * Pending releases that are neither in failure backoff nor currently leased by a worker,
	 * oldest-first. UUIDs only (heap guard). Mirrors {@link #claimAutoIntegrate}'s predicate so the
	 * drain does not hand out work the claim will immediately refuse.
	 */
	@Query(value = "SELECT uuid FROM rearm.releases r "
			+ "WHERE r.flow_control->>'autoIntegrateRequestedAt' IS NOT NULL "
			+ "AND (r.flow_control->>'autoIntegrateSkipUntil' IS NULL "
			+ "     OR (r.flow_control->>'autoIntegrateSkipUntil')::timestamptz < now()) "
			+ "AND (r.flow_control->>'autoIntegrateClaimedAt' IS NULL "
			+ "     OR (r.flow_control->>'autoIntegrateClaimedAt')::timestamptz "
			+ "         + (:leaseSeconds || ' seconds')::interval < now()) "
			+ "ORDER BY (r.flow_control->>'autoIntegrateRequestedAt')::timestamptz ASC "
			+ "LIMIT :batchLimit", nativeQuery = true)
	List<UUID> findUuidsOfReleasesPendingAutoIntegrate(@Param("batchLimit") int batchLimit,
			@Param("leaseSeconds") int leaseSeconds);

	/**
	 * Clear the markers after every feature set integrated (or no-op) -- UNLESS a new request
	 * arrived after this run's claim (requestedAt > claimedAt): then keep the queue entry and
	 * drop only the lease/bookkeeping, so the scheduler drain re-processes on its next tick
	 * instead of the re-trigger being silently lost. A NULL claimedAt (legacy in-flight rows)
	 * compares as unknown and falls through to the full clear (pre-fix behavior).
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    CASE WHEN (flow_control->>'autoIntegrateRequestedAt')::timestamptz > (flow_control->>'autoIntegrateClaimedAt')::timestamptz "
			+ "         THEN flow_control - 'autoIntegrateSkipUntil' - 'autoIntegrateFailureCount' - 'autoIntegrateClaimedAt' "
			+ "         ELSE flow_control - 'autoIntegrateRequestedAt' - 'autoIntegrateSkipUntil' - 'autoIntegrateFailureCount' - 'autoIntegrateClaimedAt' "
			+ "    END, "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void clearAutoIntegrateRequested(@Param("uuid") UUID uuid);

	/**
	 * Bump the failure count and push the next attempt out by {@code skipSeconds}; stays queued.
	 * The curve that produces {@code skipSeconds} lives in
	 * {@link io.reliza.util.BackoffPolicy#autoIntegrateSkipSeconds}.
	 *
	 * <p>Also RELEASES the lease ({@code autoIntegrateClaimedAt}): this run is over, so the next
	 * attempt should be gated by the failure fence alone. Leaving the lease behind would hold the
	 * release for the full lease window even after a 120s fence had expired.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    jsonb_set(coalesce(flow_control, '{}'::jsonb) - 'autoIntegrateClaimedAt', "
			+ "              '{autoIntegrateFailureCount}', "
			+ "              to_jsonb(coalesce((flow_control->>'autoIntegrateFailureCount')::int, 0) + 1), "
			+ "              true), "
			+ "    '{autoIntegrateSkipUntil}', "
			+ "    to_jsonb((now() + (:skipSeconds || ' seconds')::interval)::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void recordAutoIntegrateFailure(@Param("uuid") UUID uuid, @Param("skipSeconds") int skipSeconds);

	// ---------------------------------------------------------------------
	// TEA act queue (task TEA-7) -- the auto-integrate shape above, line for
	// line, for the TEA_PUBLISH and TEA_HIDE output events: the trigger engine
	// records a request inside its pass, and TeaOutputEventService runs it after
	// the pass commits on the bounded teaActExecutor, with the per-minute drain
	// picking up what the hop missed. One pending act per release. The finder
	// is served by the partial index releases_tea_act_requested (V97).
	// ---------------------------------------------------------------------

	/**
	 * Records (or supersedes) the release's pending TEA act; answers the rows written (1, or 0
	 * when declined). Always re-stamps {@code teaActRequestedAt}, so a request arriving while a
	 * worker holds the claim is newer than the claim and survives that worker's
	 * {@link #clearTeaActRequested} (lost-wakeup guard). Overwrites the kind, the trigger, its
	 * name and the comment of a pending request, claimed or not: the later request reflects the
	 * later state of the release -- except that a PUBLISH never overwrites a pending HIDE (it
	 * updates nothing and answers 0), and a HIDE that supersedes a pending request also drops the
	 * fence and the failure count a fenced publish left, so the hide runs at the next claim
	 * (task TEA-7, round 2, T-2: on the row, the resolution that does not expose wins). Publish at
	 * shipped's PUBLISH (a null trigger) never overwrites a pending wired PUBLISH (trigger set),
	 * claimed or not, and answers 0; a wired PUBLISH still overwrites a pending one of publish at
	 * shipped (FDAW-36, round 2, F-1: the wired request wins both ways). Never
	 * touches the claim. Runs inside the trigger pass's transaction, so a pass that rolls back
	 * takes its request with it; a second pass waits on the row lock and re-evaluates the
	 * predicate on the committed row. The stamp is clock_timestamp(), not now(): now() is the
	 * pass's transaction start, which can precede a claim taken while the pass was still running,
	 * and the clear would then take a request written after the claim for one the worker had
	 * already seen.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = (CASE WHEN CAST(:kind AS text) = 'HIDE' "
			+ "                         THEN coalesce(flow_control, '{}'::jsonb) - 'teaActSkipUntil' - 'teaActFailureCount' "
			+ "                         ELSE coalesce(flow_control, '{}'::jsonb) END) "
			+ "    || jsonb_build_object('teaActRequestedAt', clock_timestamp(), 'teaActKind', CAST(:kind AS text), "
			+ "                          'teaActTrigger', CAST(:trigger AS text), 'teaActTriggerName', CAST(:name AS text), "
			+ "                          'teaActComment', CAST(:comment AS text)) "
			+ "WHERE uuid = :uuid "
			+ "AND NOT (CAST(:kind AS text) = 'PUBLISH' "
			+ "         AND (flow_control->>'teaActRequestedAt') IS NOT NULL "
			+ "         AND coalesce(flow_control->>'teaActKind', '') = 'HIDE') "
			+ "AND NOT (CAST(:kind AS text) = 'PUBLISH' AND CAST(:trigger AS text) IS NULL "
			+ "         AND (flow_control->>'teaActRequestedAt') IS NOT NULL "
			+ "         AND coalesce(flow_control->>'teaActKind', '') = 'PUBLISH' "
			+ "         AND (flow_control->>'teaActTrigger') IS NOT NULL)", nativeQuery = true)
	int requestTeaAct(@Param("uuid") UUID uuid, @Param("kind") String kind, @Param("trigger") String trigger,
			@Param("name") String name, @Param("comment") String comment);

	/**
	 * Atomic claim of a queued TEA act: stamps {@code teaActClaimedAt} iff the release is queued,
	 * not fenced by a retry backoff, and not leased by a live worker; answers 1 when claimed, 0
	 * otherwise, so the after-commit hop and the drain (on any instance) never run one request
	 * twice. A worker that dies mid-act leaves a claim that expires after {@code leaseSeconds}.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(flow_control, '{teaActClaimedAt}', to_jsonb(now()), true) "
			+ "WHERE uuid = :uuid AND (flow_control->>'teaActRequestedAt') IS NOT NULL "
			+ "AND ((flow_control->>'teaActSkipUntil') IS NULL "
			+ "     OR (flow_control->>'teaActSkipUntil')::timestamptz < now()) "
			+ "AND ((flow_control->>'teaActClaimedAt') IS NULL "
			+ "     OR (flow_control->>'teaActClaimedAt')::timestamptz "
			+ "         + (:leaseSeconds || ' seconds')::interval < now())", nativeQuery = true)
	int claimTeaAct(@Param("uuid") UUID uuid, @Param("leaseSeconds") int leaseSeconds);

	/**
	 * Releases with a TEA act the claim would take now, oldest request first. UUIDs only (heap
	 * guard). The claim's predicate, so the drain never hands out work the claim refuses.
	 */
	@Query(value = "SELECT uuid FROM rearm.releases r "
			+ "WHERE r.flow_control->>'teaActRequestedAt' IS NOT NULL "
			+ "AND (r.flow_control->>'teaActSkipUntil' IS NULL "
			+ "     OR (r.flow_control->>'teaActSkipUntil')::timestamptz < now()) "
			+ "AND (r.flow_control->>'teaActClaimedAt' IS NULL "
			+ "     OR (r.flow_control->>'teaActClaimedAt')::timestamptz "
			+ "         + (:leaseSeconds || ' seconds')::interval < now()) "
			+ "ORDER BY (r.flow_control->>'teaActRequestedAt')::timestamptz ASC "
			+ "LIMIT :batchLimit", nativeQuery = true)
	List<UUID> findUuidsOfReleasesPendingTeaAct(@Param("batchLimit") int batchLimit,
			@Param("leaseSeconds") int leaseSeconds);

	/**
	 * Ends a TEA act: drops every teaAct key -- UNLESS a request arrived after this run's claim
	 * (requestedAt > claimedAt): then the request, its kind, trigger and comment stay queued and
	 * only the claim and the fence go, so the drain runs it again (lost-wakeup guard of
	 * {@link #clearAutoIntegrateRequested}). Answers no row change when nothing is queued.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF("
			+ "    CASE WHEN (flow_control->>'teaActRequestedAt')::timestamptz > (flow_control->>'teaActClaimedAt')::timestamptz "
			+ "         THEN flow_control - 'teaActSkipUntil' - 'teaActFailureCount' - 'teaActClaimedAt' "
			+ "         ELSE flow_control - 'teaActRequestedAt' - 'teaActKind' - 'teaActTrigger' - 'teaActTriggerName' "
			+ "                           - 'teaActComment' - 'teaActSkipUntil' - 'teaActFailureCount' - 'teaActClaimedAt' "
			+ "    END, "
			+ "    '{}'::jsonb) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void clearTeaActRequested(@Param("uuid") UUID uuid);

	/**
	 * A hide cancels publish at shipped's pending request (FDAW-36, 3.2 item 3): drops the eight
	 * teaAct keys, claimed or not, when the request is a PUBLISH with a null trigger; a HIDE or a
	 * wired PUBLISH request is left as it is. Runs in the hide's transaction, under its lease.
	 * Answers the rows changed (0 when no such request is pending).
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = NULLIF(flow_control - 'teaActRequestedAt' - 'teaActKind' - 'teaActTrigger' "
			+ "    - 'teaActTriggerName' - 'teaActComment' - 'teaActSkipUntil' - 'teaActFailureCount' "
			+ "    - 'teaActClaimedAt', '{}'::jsonb) "
			+ "WHERE uuid = :uuid AND flow_control->>'teaActKind' = 'PUBLISH' "
			+ "AND flow_control->>'teaActTrigger' IS NULL", nativeQuery = true)
	int cancelAutoPublishRequest(@Param("uuid") UUID uuid);

	/**
	 * A TEA act to be retried: the failure count plus one, the fence {@code skipSeconds} out, the
	 * claim released; the request stays queued. The curve lives in
	 * {@link io.reliza.util.BackoffPolicy#teaActRetrySeconds}.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set("
			+ "    jsonb_set(coalesce(flow_control, '{}'::jsonb) - 'teaActClaimedAt', "
			+ "              '{teaActFailureCount}', "
			+ "              to_jsonb(coalesce((flow_control->>'teaActFailureCount')::int, 0) + 1), "
			+ "              true), "
			+ "    '{teaActSkipUntil}', "
			+ "    to_jsonb((now() + (:skipSeconds || ' seconds')::interval)::text), "
			+ "    true) "
			+ "WHERE uuid = :uuid", nativeQuery = true)
	void recordTeaActRetry(@Param("uuid") UUID uuid, @Param("skipSeconds") int skipSeconds);

	/**
	 * Stamp {@code sbom_schema_version} after a successful reconcile so the
	 * catch-up scheduler can later identify releases still on an older
	 * aggregation layout via the partial index added in V37. Updated
	 * separately from the flow_control clear so future migrations of this
	 * area can simply bump the constant in code -- rows below it surface as
	 * eligible-for-reconcile without any Flyway re-enqueue UPDATE.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET sbom_schema_version = :version "
			+ "WHERE uuid = :uuid AND sbom_schema_version < :version", nativeQuery = true)
	void recordSbomReconciledAtVersion(@Param("uuid") UUID uuid, @Param("version") int version);

	/**
	 * Atomically claim the once-per-release BOM-diff notification. Stamps
	 * {@code flow_control.bomDiffNotifiedAt} only if it isn't set yet and
	 * returns the affected-row count: 1 means this caller won the claim and
	 * should evaluate + fire the alert, 0 means a prior reconcile already
	 * notified. The single-threaded scheduler drain makes a race unlikely,
	 * but the conditional UPDATE keeps the one-shot guarantee regardless.
	 */
	@Transactional
	@Modifying
	@Query(value = "UPDATE rearm.releases "
			+ "SET flow_control = jsonb_set(coalesce(flow_control, '{}'::jsonb), '{bomDiffNotifiedAt}', to_jsonb(now()), true) "
			+ "WHERE uuid = :uuid AND (flow_control->>'bomDiffNotifiedAt') IS NULL", nativeQuery = true)
	int claimBomDiffNotification(@Param("uuid") UUID uuid);

}
