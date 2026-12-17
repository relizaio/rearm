/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.repositories;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import io.reliza.model.ReleaseReference;
import jakarta.persistence.LockModeType;

/**
 * Release references (TPF-306, design 3.3). Every argument is a {@code UUID.toString()} text or an enum name; the
 * SQL is in {@link VariableQueries}. The finders that serve a list carry {@code org}; the key lookups and counts
 * serve the write path, after the caller was authorized on the organization of the source release.
 */
public interface ReleaseReferenceRepository extends JpaRepository<ReleaseReference, UUID> {

	/**
	 * The row by primary key, locked for update until the end of the transaction. A row the transaction already
	 * manages comes back as that instance: refresh it before deciding from it.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query(value = "SELECT rr FROM ReleaseReference rr WHERE rr.uuid = :uuid")
	Optional<ReleaseReference> findByIdWriteLocked(@Param("uuid") UUID uuid);

	@Query(value = VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE, nativeQuery = true)
	List<ReleaseReference> findBySource(@Param("org") String org, @Param("sourceRelease") String sourceRelease,
			@Param("status") String status, @Param("limit") int limit);

	/** The links of a source release whose target component is one of {@code targetComponents} (uuid texts). */
	@Query(value = VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_AMONG_TARGETS, nativeQuery = true)
	List<ReleaseReference> findBySourceAmongTargets(@Param("org") String org,
			@Param("sourceRelease") String sourceRelease, @Param("status") String status,
			@Param("targetComponents") String[] targetComponents, @Param("limit") int limit);

	/** The links of a source branch with a status, newest first (TPF-352). */
	@Query(value = VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH, nativeQuery = true)
	List<ReleaseReference> findBySourceBranch(@Param("org") String org, @Param("sourceBranch") String sourceBranch,
			@Param("status") String status, @Param("limit") int limit);

	/** The links of a source branch whose target component is one of {@code targetComponents} (uuid texts). */
	@Query(value = VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH_AMONG_TARGETS, nativeQuery = true)
	List<ReleaseReference> findBySourceBranchAmongTargets(@Param("org") String org,
			@Param("sourceBranch") String sourceBranch, @Param("status") String status,
			@Param("targetComponents") String[] targetComponents, @Param("limit") int limit);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_PINS_OF_TARGET, nativeQuery = true)
	List<ReleaseReference> findLivePinsOfTarget(@Param("org") String org, @Param("targetRelease") String targetRelease,
			@Param("type") String type, @Param("limit") int limit);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_RANGES_OF_TARGET_COMPONENT, nativeQuery = true)
	List<ReleaseReference> findLiveRangesOfTargetComponent(@Param("org") String org,
			@Param("targetComponent") String targetComponent, @Param("type") String type, @Param("limit") int limit);

	/** One page of the live links of a target component with one type, newest first. */
	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT, nativeQuery = true)
	List<ReleaseReference> findLiveOfTargetComponent(@Param("org") String org,
			@Param("targetComponent") String targetComponent, @Param("type") String type, @Param("limit") int limit,
			@Param("offset") int offset);

	/** The same page among the links whose source component is one of {@code sourceComponents} (uuid texts). */
	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT_AMONG_SOURCES, nativeQuery = true)
	List<ReleaseReference> findLiveOfTargetComponentAmongSources(@Param("org") String org,
			@Param("targetComponent") String targetComponent, @Param("type") String type,
			@Param("sourceComponents") String[] sourceComponents, @Param("limit") int limit,
			@Param("offset") int offset);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_PIN, nativeQuery = true)
	Optional<ReleaseReference> findLivePin(@Param("sourceRelease") String sourceRelease, @Param("type") String type,
			@Param("targetRelease") String targetRelease);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_RANGE, nativeQuery = true)
	Optional<ReleaseReference> findLiveRange(@Param("sourceRelease") String sourceRelease, @Param("type") String type,
			@Param("targetComponent") String targetComponent);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_BRANCH_PIN, nativeQuery = true)
	Optional<ReleaseReference> findLiveBranchPin(@Param("sourceBranch") String sourceBranch, @Param("type") String type,
			@Param("targetRelease") String targetRelease);

	@Query(value = VariableQueries.FIND_LIVE_RELEASE_REFERENCE_BRANCH_RANGE, nativeQuery = true)
	Optional<ReleaseReference> findLiveBranchRange(@Param("sourceBranch") String sourceBranch,
			@Param("type") String type, @Param("targetComponent") String targetComponent);

	/** The live links of a source release or of a source branch, and how many of them are ranges. */
	interface LiveCounts {
		long getTotal();
		long getRanges();
	}

	@Query(value = VariableQueries.COUNT_LIVE_RELEASE_REFERENCES_OF_SOURCE, nativeQuery = true)
	LiveCounts countLiveOfSource(@Param("sourceRelease") String sourceRelease);

	/** The live links of a source branch (TPF-352), apart from the links of its releases. */
	@Query(value = VariableQueries.COUNT_LIVE_RELEASE_REFERENCES_OF_SOURCE_BRANCH, nativeQuery = true)
	LiveCounts countLiveOfSourceBranch(@Param("sourceBranch") String sourceBranch);

	@Query(value = VariableQueries.COUNT_LIVE_RELEASE_REFERENCE_PINS_OF_TARGET, nativeQuery = true)
	long countLivePinsOfTarget(@Param("targetRelease") String targetRelease);

	@Query(value = VariableQueries.COUNT_LIVE_RELEASE_REFERENCE_RANGES_OF_TARGET_COMPONENT, nativeQuery = true)
	long countLiveRangesOfTargetComponent(@Param("targetComponent") String targetComponent, @Param("type") String type);

	/**
	 * Re-points {@code sourceComponent} from {@code from} to {@code to} on every release link of {@code org}, any
	 * status; a branch link is never touched (TPF-352, D13). Writes in place: no revision, no
	 * {@code last_updated_date}, no audit row. Returns the number of rows.
	 */
	@Modifying
	@Query(value = VariableQueries.REPOINT_RELEASE_REFERENCE_SOURCE_COMPONENT, nativeQuery = true)
	int repointSourceComponent(@Param("org") String org, @Param("from") String from, @Param("to") String to);

	/** The branch links of {@code org}, any status, whose {@code sourceComponent} is {@code component}. */
	@Query(value = VariableQueries.COUNT_RELEASE_REFERENCE_BRANCH_LINKS_OF_SOURCE_COMPONENT, nativeQuery = true)
	long countBranchLinksOfSourceComponent(@Param("org") String org, @Param("component") String component);

	/**
	 * Re-points {@code targetComponent} from {@code from} to {@code to} on every pin of {@code org}, any status; a
	 * range is never touched. Writes in place: no revision, no {@code last_updated_date}, no audit row.
	 */
	@Modifying
	@Query(value = VariableQueries.REPOINT_RELEASE_REFERENCE_PINNED_TARGET_COMPONENT, nativeQuery = true)
	int repointPinnedTargetComponent(@Param("org") String org, @Param("from") String from, @Param("to") String to);
}
