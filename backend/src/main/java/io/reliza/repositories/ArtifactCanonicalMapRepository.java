/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.ArtifactCanonicalMap;

public interface ArtifactCanonicalMapRepository extends CrudRepository<ArtifactCanonicalMap, UUID> {

	Optional<ArtifactCanonicalMap> findByArtifactUuid(UUID artifactUuid);

	/** Projection for the canonical-form sweep pickup -- org is needed to scope the component lookup. */
	interface PendingCanonicalForm {
		UUID getOrg();
		UUID getCanonicalArtifactUuid();
	}

	/**
	 * Canonical artifacts whose component mappings have not yet been verified
	 * against canonical-purl form {@code version}. Absent flow_control (every row
	 * predating V72) coalesces to 0, so the whole estate is picked up once and
	 * then drops out permanently -- the range scan over
	 * {@code artifact_canonical_map_canonical_form_version_idx} returns nothing
	 * once every row sits at the current version, which is what keeps the tick
	 * free when there is no work.
	 *
	 * <p>DISTINCT because several artifacts dedupe onto one canonical; the repair
	 * unit is the canonical, not the artifact.
	 *
	 * <p>A row whose last verification failed is left out until its
	 * canonicalFormSkipUntil has passed ({@link #recordCanonicalFormFailure}).
	 */
	@Query(value = """
			SELECT DISTINCT acm.org AS org, acm.canonical_artifact_uuid AS canonicalArtifactUuid
			FROM rearm.artifact_canonical_map acm
			WHERE coalesce((acm.flow_control->>'canonicalFormVersion')::int, 0) < :version
			  AND (acm.flow_control->>'canonicalFormSkipUntil' IS NULL
			       OR (acm.flow_control->>'canonicalFormSkipUntil')::timestamptz < now())
			LIMIT :batchLimit
			""", nativeQuery = true)
	List<PendingCanonicalForm> findPendingCanonicalForm(
			@Param("version") int version, @Param("batchLimit") int batchLimit);

	/**
	 * Stamp every map row of a canonical as verified against {@code version}.
	 * Merges into flow_control rather than replacing it so unrelated per-artifact
	 * keys added later survive the sweep; the retry keys of an earlier failure go.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET flow_control = (coalesce(flow_control, '{}'::jsonb)
			                    - 'canonicalFormSkipUntil' - 'canonicalFormFailureCount')
			                   || jsonb_build_object('canonicalFormVersion', cast(:version as int))
			WHERE canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	void markCanonicalFormVerified(
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid, @Param("version") int version);

	/** Failed verifications in a row of a canonical; 0 when the last one was clean or there was none. */
	@Query(value = """
			SELECT coalesce(max((acm.flow_control->>'canonicalFormFailureCount')::int), 0)
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND acm.canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	int findCanonicalFormFailureCount(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid);

	/**
	 * Record a failed verification on every map row of a canonical: one more failure, and no retry before
	 * {@code skipSeconds} from now (database clock, ISO-8601 UTC). canonicalFormVersion is not touched, so the
	 * canonical stays to be verified. Bookkeeping write: no revision, no audit row.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET flow_control = coalesce(flow_control, '{}'::jsonb)
			                   || jsonb_build_object(
			                        'canonicalFormFailureCount',
			                        coalesce((flow_control->>'canonicalFormFailureCount')::int, 0) + 1,
			                        'canonicalFormSkipUntil',
			                        to_char((clock_timestamp() + cast(:skipSeconds as int) * interval '1 second')
			                                AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
			WHERE org = :org AND canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	int recordCanonicalFormFailure(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid, @Param("skipSeconds") int skipSeconds);

	/**
	 * Fan-out candidates that no pass has stamped yet (TPF-114): map rows of the org without
	 * flow_control.fanOutAt, newest row first, so a fresh upload and the catch-up after deploy
	 * come before everything else. Several rows may name one canonical; the caller deduplicates
	 * in this order. Served by the partial index artifact_canonical_map_fanout_pending_idx
	 * (V102), whose predicate this WHERE repeats verbatim; the index is empty once every row is
	 * stamped, so the steady-state cost is an empty index scan. A requeue (requeueFanOutFor*)
	 * removes the key, so a requeued row is in this set again, at its created_date position.
	 */
	@Query(value = """
			SELECT acm.canonical_artifact_uuid
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org
			  AND (acm.flow_control->>'fanOutAt') IS NULL
			ORDER BY acm.created_date DESC
			LIMIT :lim
			""", nativeQuery = true)
	List<UUID> findNeverFannedOutCanonicals(@Param("org") UUID org, @Param("lim") int lim);

	/**
	 * Record a fan-out pass over a canonical (TPF-114): every map row of the canonical, in the org,
	 * gets flow_control.fanOutAt = the pass cutoff (the newest INGESTED-bucket update the pass saw,
	 * ISO-8601 UTC instant). Merge-write so canonicalFormVersion and later keys survive; org in the
	 * WHERE so a stamp can never land on another org's rows. Rows requeued (requeueFanOutFor*,
	 * fanOutRequeuedAt) at or after passStartedAt are left alone: the pass evaluated the gate
	 * against inputs that changed since, and the row must stay pending for the next pass. One
	 * statement per canonical per pass, run after that canonical's artifact writes, in its own
	 * transaction. Writes no revision and no audit row (the table has neither; it is scheduler
	 * bookkeeping, coding principle "bookkeeping writes are in-place updates").
	 *
	 * @return rows updated; 0 means the canonical has no map rows left, or every row was requeued
	 *         during this pass (logged by the caller at INFO; both leave nothing stale)
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET flow_control = coalesce(flow_control, '{}'::jsonb)
			                   || jsonb_build_object('fanOutAt', cast(:fanOutAt as text))
			WHERE org = :org AND canonical_artifact_uuid = :canonicalArtifactUuid
			  AND coalesce((flow_control->>'fanOutRequeuedAt')::timestamptz,
			               '-infinity'::timestamptz) < :passStartedAt
			""", nativeQuery = true)
	int stampFanOutPass(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid,
			@Param("fanOutAt") String fanOutAt,
			@Param("passStartedAt") ZonedDateTime passStartedAt);

	/**
	 * Requeue for fan-out the canonicals holding any of the given components (TPF-114 F-1): a
	 * writer that changes a canonical's coverage gate or findings without moving any bucket date
	 * (markEnrichmentTerminal on an unbucketed component) has no change signal of its own, so it
	 * removes flow_control.fanOutAt from the map rows and query (A) takes the canonical on the next
	 * tick. Records the database instant as fanOutRequeuedAt so a pass already running cannot
	 * stamp over it (stampFanOutPass's precondition). Org on the map rows and inside the component
	 * subquery; the subquery runs on artifact_sbom_components_component_idx (sbom_component_uuid),
	 * the rows it names on artifact_canonical_map_canonical_idx. Every map row reached is written,
	 * pending rows included (TPF-114 F-4): a canonical a running pass has already taken from the
	 * never-stamped query, or from the bucket query before its stamp, has no fanOutAt yet, and only
	 * the fanOutRequeuedAt written here makes that pass's stamp fail its precondition; a requeue
	 * that skipped pending rows was stamped over. A repeat rewrites one key, which is harmless.
	 * flow_control is coalesced because resolveCanonicalArtifact inserts map rows with it NULL and
	 * NULL - 'fanOutAt' || ... is NULL. Bookkeeping write: no revision, no audit row. Called after
	 * the gate-changing write committed, in its own transaction. Bounded by the caller: at most
	 * ENRICHMENT_CANDIDATE_WINDOW component uuids. The caller skips the call on an empty
	 * collection.
	 *
	 * @return map rows requeued
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map acm
			SET flow_control = (coalesce(acm.flow_control, '{}'::jsonb) - 'fanOutAt')
			                   || jsonb_build_object('fanOutRequeuedAt',
			                        to_char(clock_timestamp() AT TIME ZONE 'UTC',
			                                'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
			WHERE acm.org = :org
			  AND acm.canonical_artifact_uuid IN (
			        SELECT ascx.canonical_artifact_uuid
			        FROM rearm.artifact_sbom_components ascx
			        WHERE ascx.org = :org AND ascx.sbom_component_uuid IN (:componentUuids))
			""", nativeQuery = true)
	int requeueFanOutForComponents(@Param("org") UUID org,
			@Param("componentUuids") Collection<UUID> componentUuids);

	/** Same for one canonical (the repoint and the parse writers); same javadoc contract: every
	 *  map row of the canonical is written, pending rows included, flow_control coalesced. */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET flow_control = (coalesce(flow_control, '{}'::jsonb) - 'fanOutAt')
			                   || jsonb_build_object('fanOutRequeuedAt',
			                        to_char(clock_timestamp() AT TIME ZONE 'UTC',
			                                'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
			WHERE org = :org AND canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	int requeueFanOutForCanonical(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid);

	/**
	 * The database clock (TPF-114), read once per fan-out pass as the precondition instant of its
	 * stamps. Declared as Instant because a native scalar timestamptz comes back as one and Spring
	 * Data does not convert it to ZonedDateTime (TPF-114 functional review F-6: a ZonedDateTime
	 * return type throws ClassCastException at runtime).
	 */
	@Query(value = "SELECT clock_timestamp()", nativeQuery = true)
	Instant dbClockInstant();

	/** {@link #dbClockInstant()} as a UTC ZonedDateTime, the type stampFanOutPass binds. */
	default ZonedDateTime dbClockTimestamp() {
		return dbClockInstant().atZone(ZoneOffset.UTC);
	}

	/** Map rows older than cutoff that no fan-out pass has stamped (TPF-114); served by the V102 partial index. */
	@Query(value = """
			SELECT count(*) FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND (acm.flow_control->>'fanOutAt') IS NULL
			  AND acm.created_date < :cutoff
			""", nativeQuery = true)
	long countFanOutPendingOlderThan(@Param("org") UUID org, @Param("cutoff") ZonedDateTime cutoff);

	/**
	 * Map rows of the org that a fan-out pass has stamped (flow_control.fanOutAt present), TPF-136:
	 * zero means every row is in the never-stamped set of findNeverFannedOutCanonicals, which is
	 * when fanOutOrg may skip the bucket walk on a cold start. Served by
	 * artifact_canonical_map_org_idx (V37) with a heap filter on the key: bounded by the org's map
	 * rows (one per mapped artifact), never by the containment table. A requeue clears the key, so
	 * a requeued row does not count.
	 */
	@Query(value = """
			SELECT count(*) FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND (acm.flow_control->>'fanOutAt') IS NOT NULL
			""", nativeQuery = true)
	long countFanOutStamped(@Param("org") UUID org);

	/**
	 * Of the given canonicals, those with a map row of the org that no pass has stamped or whose
	 * fanOutAt is before changedBefore (TPF-137): the per-row stamp test of the retired bucket
	 * statement, run on a walk batch after its LIMIT instead of inside the enumeration. Served by
	 * artifact_canonical_map_canonical_idx (one probe per uuid of the list) with the jsonb test on
	 * the rows found; bounded by the batch (at most FANOUT_BATCH_LIMIT uuids), never by the
	 * containment table. The result is a filter, not an order. The caller skips the call on an
	 * empty list.
	 */
	@Query(value = """
			SELECT DISTINCT acm.canonical_artifact_uuid
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org
			  AND acm.canonical_artifact_uuid IN (:canonicals)
			  AND ((acm.flow_control->>'fanOutAt') IS NULL
			       OR (acm.flow_control->>'fanOutAt')::timestamptz < :changedBefore)
			""", nativeQuery = true)
	List<UUID> findCanonicalsStampedBefore(@Param("org") UUID org,
			@Param("canonicals") Collection<UUID> canonicals, @Param("changedBefore") ZonedDateTime changedBefore);

	/**
	 * Reverse lookup: every artifact uuid in the org that points to the given
	 * canonical. Useful for surfacing "which uploads share this content"
	 * cross-release analytics.
	 */
	/**
	 * Sample for stall diagnostics: canonicals of the oldest never-scanned mapped artifacts.
	 * Scoped to BOM-typed artifacts (TPF-114), the spelling of V67's partial index.
	 *
	 * <p>Same universe as the counter ({@link #countNeverScannedMappedArtifactsOlderThan}): the
	 * counter's matchable-component EXISTS verbatim (TPF-125), so an artifact the coverage gate has
	 * nothing to scan for (marked not scannable) is never sampled, while a stale not-scannable marker
	 * on a canonical that has since gained a matchable component still is.
	 */
	@Query(value = """
			SELECT acm.canonical_artifact_uuid
			FROM rearm.artifact_canonical_map acm
			JOIN rearm.artifacts a ON a.uuid = acm.artifact_uuid
			WHERE acm.org = :org
			  AND a.record_data->>'org' = cast(:org as text)
			  AND a.record_data->>'type' = 'BOM'
			  AND a.created_date < :cutoff
			  AND cast(a.metrics->>'lastScanned' as float) IS NULL
			  AND EXISTS (
			        SELECT 1 FROM rearm.artifact_sbom_components ascx
			        JOIN rearm.sbom_components sc ON sc.uuid = ascx.sbom_component_uuid
			        WHERE ascx.canonical_artifact_uuid = acm.canonical_artifact_uuid
			          AND ascx.org = acm.org
			          AND (sc.canonical_purl LIKE 'pkg:%' OR sc.canonical_purl LIKE 'cpe:%')
			          AND (sc.record_data->>'isRoot') IS DISTINCT FROM 'true'
			          AND sc.flow_control->>'enrichmentTerminalAt' IS NULL)
			ORDER BY a.created_date ASC
			LIMIT :lim
			""", nativeQuery = true)
	List<UUID> findNeverScannedMappedArtifactCanonicalsOlderThan(
			@Param("org") UUID org, @Param("cutoff") ZonedDateTime cutoff, @Param("lim") int lim);

	/**
	 * Stall diagnostic for {@code reportFanOutStallIfAny}: mapped artifacts in
	 * the SCANNING UNIVERSE whose {@code metrics.lastScanned} was never stamped,
	 * older than {@code cutoff}. In a healthy org this is zero shortly after
	 * upload; a persistent nonzero with unbucketed=0 and all buckets INGESTED is
	 * the candidate-starvation signature (2026-07-25).
	 *
	 * <p>Scoped to BOM-typed artifacts (TPF-114, the spelling of V67's partial index): the map
	 * already holds only internalBom-bearing artifacts, so this is the explicit scope, not a
	 * change of population on a healthy instance.
	 *
	 * <p>The matchable-component EXISTS keeps the universe of the coverage gate in
	 * {@code SyntheticSbomService.fanOutOrg} (the per-canonical loop): an artifact with no matchable
	 * (non-root pkg:/cpe:) components -- a metadata-only or empty-parse BOM -- is
	 * deliberately never a fan-out candidate and never stamped, so counting it
	 * here reports a permanent false stall. Seen immediately on the first
	 * deployment: four 2025-04-era artifacts with ZERO component rows re-logged
	 * as starved every interval. The two queries must keep the same universe or
	 * the detector diverges from what fan-out can actually do.
	 */
	@Query(value = """
			SELECT count(*)
			FROM rearm.artifact_canonical_map acm
			JOIN rearm.artifacts a ON a.uuid = acm.artifact_uuid
			WHERE acm.org = :org
			  AND a.record_data->>'org' = cast(:org as text)
			  AND a.record_data->>'type' = 'BOM'
			  AND a.created_date < :cutoff
			  AND cast(a.metrics->>'lastScanned' as float) IS NULL
			  AND EXISTS (
			        SELECT 1 FROM rearm.artifact_sbom_components ascx
			        JOIN rearm.sbom_components sc ON sc.uuid = ascx.sbom_component_uuid
			        WHERE ascx.canonical_artifact_uuid = acm.canonical_artifact_uuid
			          AND ascx.org = acm.org
			          AND (sc.canonical_purl LIKE 'pkg:%' OR sc.canonical_purl LIKE 'cpe:%')
			          AND (sc.record_data->>'isRoot') IS DISTINCT FROM 'true'
			          AND sc.flow_control->>'enrichmentTerminalAt' IS NULL)
			""", nativeQuery = true)
	long countNeverScannedMappedArtifactsOlderThan(
			@Param("org") UUID org, @Param("cutoff") ZonedDateTime cutoff);

	List<ArtifactCanonicalMap> findByOrgAndCanonicalArtifactUuid(UUID org, UUID canonicalArtifactUuid);

	// ===================================================================
	// SAFE-12: content-digest identity (V109). Every statement below binds the org of the artifact
	// being resolved, except the repair scan findLegacyRowsAfter, which returns each row's org. No
	// statement locks more than one map row. The UPDATEs write one row in place: no revision, no
	// audit row (the table has neither; coding principle "Bookkeeping writes are in-place updates").
	// ===================================================================

	/** One map row's canonical and recorded content digest (null for a row written before V109). */
	interface CanonicalRow {
		UUID getCanonicalArtifactUuid();
		String getContentDigest();
	}

	/**
	 * The artifact's row, a plain read with no lock (the resolution's unlocked step). Served by the
	 * unique index on artifact_uuid.
	 */
	@Query(value = """
			SELECT acm.canonical_artifact_uuid AS canonicalArtifactUuid, acm.content_digest AS contentDigest
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND acm.artifact_uuid = :artifactUuid
			""", nativeQuery = true)
	Optional<CanonicalRow> findRowByArtifact(@Param("org") UUID org, @Param("artifactUuid") UUID artifactUuid);

	/**
	 * The artifact's row under FOR UPDATE: the one map row lock a SAFE-12 move transaction takes,
	 * after its content keys and before any other row lock. Unique index on artifact_uuid.
	 */
	@Query(value = """
			SELECT acm.canonical_artifact_uuid AS canonicalArtifactUuid, acm.content_digest AS contentDigest
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND acm.artifact_uuid = :artifactUuid
			FOR UPDATE
			""", nativeQuery = true)
	Optional<CanonicalRow> findRowByArtifactForUpdate(@Param("org") UUID org, @Param("artifactUuid") UUID artifactUuid);

	/**
	 * The canonical of the oldest map row of the org, other than the given artifact's, that records
	 * {@code digest} (a pick, not a cap). Served by artifact_canonical_map_content_digest_idx (V109).
	 */
	@Query(value = """
			SELECT acm.canonical_artifact_uuid
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND acm.content_digest = :digest
			  AND acm.artifact_uuid <> :excludingArtifact
			ORDER BY acm.created_date, acm.uuid
			LIMIT 1
			""", nativeQuery = true)
	Optional<UUID> findCanonicalByContentDigest(@Param("org") UUID org, @Param("digest") String digest,
			@Param("excludingArtifact") UUID excludingArtifact);

	/** Whether any map row of the org names the canonical. artifact_canonical_map_canonical_idx. */
	@Query(value = """
			SELECT EXISTS (SELECT 1 FROM rearm.artifact_canonical_map acm
			               WHERE acm.org = :org AND acm.canonical_artifact_uuid = :canonicalArtifactUuid)
			""", nativeQuery = true)
	boolean existsByOrgAndCanonicalArtifactUuid(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid);

	/**
	 * Move one artifact's row to another canonical with the content digest it now holds (REQ-1208):
	 * fanOutAt and canonicalFormVersion are dropped and fanOutRequeuedAt is set to the database
	 * clock (the TPF-114 requeue shape), so a fan-out pass over the target cannot stamp the row it
	 * has not applied to, and the qualifier sweep verifies the new canonical once, without waiting
	 * for a retry time of the old one. One row by
	 * artifact_uuid; no revision, no audit row.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET canonical_artifact_uuid = :target,
			    content_digest = :digest,
			    flow_control = (coalesce(flow_control, '{}'::jsonb) - 'fanOutAt' - 'canonicalFormVersion'
			                    - 'canonicalFormSkipUntil' - 'canonicalFormFailureCount')
			                   || jsonb_build_object('fanOutRequeuedAt',
			                        to_char(clock_timestamp() AT TIME ZONE 'UTC',
			                                'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
			WHERE org = :org AND artifact_uuid = :artifactUuid
			""", nativeQuery = true)
	int moveToCanonical(@Param("org") UUID org, @Param("artifactUuid") UUID artifactUuid,
			@Param("target") UUID target, @Param("digest") String digest);

	/**
	 * Insert the row of an artifact seen for the first time with a content digest (REQ-1203);
	 * flow_control stays null as for every first map. A concurrent insert of the same artifact fails
	 * on artifact_canonical_map_artifact_unique (23505) and the move is retried.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			INSERT INTO rearm.artifact_canonical_map
			    (uuid, org, artifact_uuid, canonical_artifact_uuid, created_date, content_digest)
			VALUES (:uuid, :org, :artifactUuid, :canonical, now(), :digest)
			""", nativeQuery = true)
	int insertRow(@Param("uuid") UUID uuid, @Param("org") UUID org, @Param("artifactUuid") UUID artifactUuid,
			@Param("canonical") UUID canonical, @Param("digest") String digest);

	/**
	 * Stamp the one legacy row being resolved with the digest derived for its canonical (REQ-1212,
	 * O6). The canonical's other null rows are stamped by their own resolutions. One row; no
	 * revision, no audit row.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.artifact_canonical_map
			SET content_digest = :digest
			WHERE org = :org AND artifact_uuid = :artifactUuid
			  AND canonical_artifact_uuid = :canonicalArtifactUuid AND content_digest IS NULL
			""", nativeQuery = true)
	int stampOwnLegacyDigest(@Param("org") UUID org, @Param("artifactUuid") UUID artifactUuid,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid, @Param("digest") String digest);

	/** A legacy row (content_digest null) as the repair job reads it, with its own org. */
	interface LegacyRow {
		UUID getOrg();
		UUID getCanonicalArtifactUuid();
		UUID getArtifactUuid();
	}

	/**
	 * The repair job's scan (REQ-1213): rows of every org without a content digest, after the
	 * (canonical, artifact) cursor, in that order. Served by
	 * artifact_canonical_map_content_digest_pending_idx (V109), whose predicate this repeats.
	 */
	@Query(value = """
			SELECT acm.org AS org, acm.canonical_artifact_uuid AS canonicalArtifactUuid,
			       acm.artifact_uuid AS artifactUuid
			FROM rearm.artifact_canonical_map acm
			WHERE acm.content_digest IS NULL
			  AND (acm.canonical_artifact_uuid, acm.artifact_uuid) > (:cursorCanonical, :cursorArtifact)
			ORDER BY acm.canonical_artifact_uuid, acm.artifact_uuid
			LIMIT :lim
			""", nativeQuery = true)
	List<LegacyRow> findLegacyRowsAfter(@Param("cursorCanonical") UUID cursorCanonical,
			@Param("cursorArtifact") UUID cursorArtifact, @Param("lim") int lim);

	/** One map row of a canonical, for the enrichment BOM pick (REQ-1215). */
	interface CanonicalMember {
		UUID getUuid();
		UUID getArtifactUuid();
		String getContentDigest();
		Instant getCreatedDate();
	}

	/**
	 * A page of the canonical's map rows in the org, ordered by (created_date, uuid), after the
	 * given keyset position. artifact_canonical_map_canonical_idx.
	 */
	@Query(value = """
			SELECT acm.uuid AS uuid, acm.artifact_uuid AS artifactUuid, acm.content_digest AS contentDigest,
			       acm.created_date AS createdDate
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org AND acm.canonical_artifact_uuid = :canonicalArtifactUuid
			  AND (acm.created_date, acm.uuid) > (:afterCreated, :afterUuid)
			ORDER BY acm.created_date, acm.uuid
			LIMIT :lim
			""", nativeQuery = true)
	List<CanonicalMember> findArtifactsOfCanonical(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid,
			@Param("afterCreated") ZonedDateTime afterCreated, @Param("afterUuid") UUID afterUuid,
			@Param("lim") int lim);

	/** An artifact's row as the index rebuild re-reads it. */
	interface ArtifactRow {
		UUID getArtifactUuid();
		UUID getCanonicalArtifactUuid();
		String getContentDigest();
	}

	/**
	 * The rows of the given artifacts in the org, a plain read (the rebuild's drift check, REQ-1210).
	 * The uuids travel as one comma-joined parameter (SbomComponentService.joinUuids).
	 */
	@Query(value = """
			SELECT acm.artifact_uuid AS artifactUuid, acm.canonical_artifact_uuid AS canonicalArtifactUuid,
			       acm.content_digest AS contentDigest
			FROM rearm.artifact_canonical_map acm
			WHERE acm.org = :org
			  AND acm.artifact_uuid = ANY(CAST(string_to_array(:artifactUuids, ',') AS uuid[]))
			""", nativeQuery = true)
	List<ArtifactRow> findRowsForArtifacts(@Param("org") UUID org, @Param("artifactUuids") String artifactUuids);

	/**
	 * The distinct advisory lock values of the given content keys, ascending (REQ-1216, REQ-1223):
	 * the org's band (its hashtext with the low four bits cleared) plus one of 16 slots (the low four
	 * bits of the key's hashtext). The literal 15 / -16 is CanonicalContentLocks.SLOTS_PER_ORG.
	 */
	@Query(value = """
			SELECT DISTINCT ((hashtext(CAST(:org AS text)) & -16) | (hashtext(k) & 15)) AS h
			FROM unnest(CAST(:keys AS text[])) AS k
			ORDER BY h
			""", nativeQuery = true)
	List<Integer> contentLockValues(@Param("org") String org, @Param("keys") String[] keys);

	/** Transaction-scoped advisory lock on one content value, two-key form (the lockTeaIdMint shape). */
	@Query(value = """
			SELECT 1 FROM (SELECT pg_advisory_xact_lock(:ns, :value)) AS locked
			""", nativeQuery = true)
	Integer lockContentValue(@Param("ns") int ns, @Param("value") int value);
}
