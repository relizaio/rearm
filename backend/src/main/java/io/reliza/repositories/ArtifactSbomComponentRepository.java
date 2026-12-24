/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.ArtifactSbomComponent;

public interface ArtifactSbomComponentRepository extends CrudRepository<ArtifactSbomComponent, UUID> {

	List<ArtifactSbomComponent> findByOrgAndCanonicalArtifactUuid(UUID org, UUID canonicalArtifactUuid);

	List<ArtifactSbomComponent> findByOrgAndCanonicalArtifactUuidIn(UUID org, Collection<UUID> canonicalArtifactUuids);

	boolean existsByCanonicalArtifactUuid(UUID canonicalArtifactUuid);

	/** A root candidate of a canonical artifact: only what the caller reads (SAFE-69 d2). */
	interface RootCandidateRow {
		UUID getCanonicalArtifactUuid();
		String getCanonicalPurl();
	}

	/**
	 * Per canonical artifact of the org, the rows whose component is flagged root
	 * ({@code record_data.isRoot}) and that have no in-edge from another component of that artifact:
	 * a {@code parents} entry with a source other than the row's own component (a null entry, an entry
	 * without a source or a self-loop is no in-edge), as {@code SbomComponentService.hasInEdgeFromOther}
	 * decides. The artifact ids arrive as ONE comma-joined string cast to a {@code uuid[]}.
	 */
	@Query(value = """
			SELECT a.canonical_artifact_uuid AS canonicalArtifactUuid, sc.canonical_purl AS canonicalPurl
			FROM rearm.artifact_sbom_components a
			JOIN rearm.sbom_components sc ON sc.uuid = a.sbom_component_uuid AND sc.org = a.org
			WHERE a.org = CAST(:orgUuidAsString AS uuid)
			AND a.canonical_artifact_uuid = ANY(CAST(string_to_array(:canonicalArtifactUuids, ',') AS uuid[]))
			AND (sc.record_data->>'isRoot') = 'true'
			AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(a.parents) p
			    WHERE jsonb_typeof(p) = 'object'
			    AND p->>'sourceSbomComponentUuid' IS NOT NULL
			    AND p->>'sourceSbomComponentUuid' <> CAST(a.sbom_component_uuid AS text))
			""", nativeQuery = true)
	List<RootCandidateRow> findRootCandidatesByOrgAndCanonicalArtifactUuidIn(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("canonicalArtifactUuids") String canonicalArtifactUuids);

	/**
	 * A representative artifact row for a canonical sbom_component — used by the
	 * enrichment puller to resolve a component back to one of the BOMs that
	 * declares it, so it can probe/pull that BOM's enrichment.
	 */
	Optional<ArtifactSbomComponent> findFirstByOrgAndSbomComponentUuid(UUID org, UUID sbomComponentUuid);

	/**
	 * Impact analysis: distinct release UUIDs that reference any canonical
	 * artifact containing any of the given sbom_components, via
	 * {@code release_artifact_index}.
	 */
	@Query("SELECT DISTINCT i.releaseUuid "
			+ "FROM ReleaseArtifactIndex i "
			+ "WHERE i.org = :org "
			+ "  AND i.canonicalArtifactUuid IN ("
			+ "    SELECT DISTINCT a.canonicalArtifactUuid "
			+ "    FROM ArtifactSbomComponent a "
			+ "    WHERE a.org = :org AND a.sbomComponentUuid IN :sbomComponentUuids)")
	List<UUID> findDistinctReleaseUuidsByOrgAndSbomComponentUuidIn(
			UUID org, Collection<UUID> sbomComponentUuids);

	/**
	 * Fan-out: distinct canonical artifacts that contain any of the given
	 * sbom_components. Maps back to the actual artifacts (via
	 * artifact_canonical_map) whose metrics get refreshed with the synthetic
	 * findings.
	 */
	@Query("SELECT DISTINCT a.canonicalArtifactUuid "
			+ "FROM ArtifactSbomComponent a "
			+ "WHERE a.org = :org AND a.sbomComponentUuid IN :sbomComponentUuids")
	List<UUID> findDistinctCanonicalArtifactUuidsByOrgAndSbomComponentUuidIn(
			UUID org, Collection<UUID> sbomComponentUuids);

	/**
	 * Delete a canonical's component rows in the org (SAFE-12 REQ-1207: the last map row left it).
	 * artifact_sbom_components_canonical_idx.
	 */
	@Modifying
	@Transactional
	@Query(value = """
			DELETE FROM rearm.artifact_sbom_components
			WHERE org = :org AND canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	int deleteByOrgAndCanonicalArtifactUuid(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid);

	/** The earliest parse time of a canonical's component rows, null when it has none (REQ-1211). */
	@Query(value = """
			SELECT min(parsed_at) FROM rearm.artifact_sbom_components
			WHERE org = :org AND canonical_artifact_uuid = :canonicalArtifactUuid
			""", nativeQuery = true)
	Instant findFirstParsedAt(@Param("org") UUID org, @Param("canonicalArtifactUuid") UUID canonicalArtifactUuid);
}
