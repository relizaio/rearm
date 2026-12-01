/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.ReleaseArtifactIndex;

public interface ReleaseArtifactIndexRepository extends CrudRepository<ReleaseArtifactIndex, UUID> {

	List<ReleaseArtifactIndex> findByOrgAndReleaseUuid(UUID org, UUID releaseUuid);

	List<ReleaseArtifactIndex> findByOrgAndReleaseUuidIn(UUID org, Collection<UUID> releaseUuids);

	boolean existsByOrgAndReleaseUuid(UUID org, UUID releaseUuid);

	@Modifying
	@Transactional
	@Query("DELETE FROM ReleaseArtifactIndex i WHERE i.org = :org AND i.releaseUuid = :releaseUuid")
	int deleteAllByOrgAndReleaseUuid(UUID org, UUID releaseUuid);

	/**
	 * A page of the releases with an index row on the canonical (SAFE-12 REQ-1206), uuids only, a
	 * plain read. release_artifact_index_canonical_idx.
	 */
	@Query(value = """
			SELECT DISTINCT i.release_uuid
			FROM rearm.release_artifact_index i
			WHERE i.org = :org AND i.canonical_artifact_uuid = :canonicalArtifactUuid
			  AND i.release_uuid > :after
			ORDER BY i.release_uuid
			LIMIT :lim
			""", nativeQuery = true)
	List<UUID> findReleaseUuidsByCanonical(@Param("org") UUID org,
			@Param("canonicalArtifactUuid") UUID canonicalArtifactUuid, @Param("after") UUID after,
			@Param("lim") int lim);

	/** First half of {@link #rekeyCanonical}: index rows on the old canonical of releases that already have one on the target. */
	@Modifying
	@Transactional
	@Query(value = """
			DELETE FROM rearm.release_artifact_index i
			WHERE i.org = :org AND i.canonical_artifact_uuid = :oldCanonical
			  AND EXISTS (SELECT 1 FROM rearm.release_artifact_index t
			              WHERE t.org = :org AND t.release_uuid = i.release_uuid
			                AND t.canonical_artifact_uuid = :target)
			""", nativeQuery = true)
	int deleteRekeyConflicts(@Param("org") UUID org, @Param("oldCanonical") UUID oldCanonical,
			@Param("target") UUID target);

	/** Second half of {@link #rekeyCanonical}. */
	@Modifying
	@Transactional
	@Query(value = """
			UPDATE rearm.release_artifact_index
			SET canonical_artifact_uuid = :target
			WHERE org = :org AND canonical_artifact_uuid = :oldCanonical
			""", nativeQuery = true)
	int updateCanonical(@Param("org") UUID org, @Param("oldCanonical") UUID oldCanonical,
			@Param("target") UUID target);

	/**
	 * Re-key every index row of the org from the old canonical to the target (SAFE-12 REQ-1207, a
	 * last departure): conflicting rows first, so the unique (release, canonical) constraint holds.
	 *
	 * @return index rows re-keyed
	 */
	default int rekeyCanonical(UUID org, UUID oldCanonical, UUID target) {
		deleteRekeyConflicts(org, oldCanonical, target);
		return updateCanonical(org, oldCanonical, target);
	}
}
