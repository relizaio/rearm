/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import io.reliza.model.SafetyContextRecord;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextLevelDecisionRow;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRowRef;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextVersionDecisionRow;

/** Accepted safety-context records; queries in {@link VariableQueries} (org first, index expressions verbatim). */
public interface SafetyContextRecordRepository extends JpaRepository<SafetyContextRecord, UUID> {

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORD_ACTIVE_AT_IDENTITY, nativeQuery = true)
	Optional<SafetyContextRecord> findActiveAtIdentity(@Param("org") String org,
		@Param("scope") String scope, @Param("scopeUuid") String scopeUuid,
		@Param("componentPurl") String componentPurl, @Param("schemeKey") String schemeKey,
		@Param("blueprintRefId") String blueprintRefId, @Param("assetRefId") String assetRefId);

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_HOLD_KEY}: records of
	 * (org, purl) with acceptedVia {@code manual}, ACTIVE or SUPERSEDED, any scheme, asset and scope target.
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_HOLD_KEY, nativeQuery = true)
	List<SafetyContextLevelDecisionRow> findManualAcceptancesForHoldKey(@Param("org") String org,
		@Param("componentPurl") String componentPurl, @Param("manual") String manual);

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_PACKAGE_BASES}: records of
	 * {@code org} whose package base is in {@code bases} (a jsonb array of strings) accepted via {@code manual},
	 * ACTIVE or SUPERSEDED, any version, scheme and scope target.
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORD_MANUAL_ACCEPTANCES_FOR_PACKAGE_BASES, nativeQuery = true)
	List<SafetyContextVersionDecisionRow> findManualAcceptancesForPackageBases(@Param("org") String org,
		@Param("bases") String bases, @Param("manual") String manual);

	/** ACTIVE records for one component and scheme across all assets (coarse key). */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORDS_ACTIVE_AT_COARSE_KEY, nativeQuery = true)
	List<SafetyContextRecord> findActiveAtCoarseKey(@Param("org") String org, @Param("scope") String scope,
		@Param("scopeUuid") String scopeUuid, @Param("componentPurl") String componentPurl,
		@Param("schemeKey") String schemeKey);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORDS_AT_RELEASE_TARGETS, nativeQuery = true)
	List<SafetyContextRecord> findAtReleaseTargets(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component,
		@Param("purls") String purls, @Param("includeSuperseded") boolean includeSuperseded, @Param("cap") int cap);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORDS_BY_ORG_AND_SCOPE_TARGET, nativeQuery = true)
	List<SafetyContextRecord> findByOrgAndScopeTarget(@Param("org") String org, @Param("scope") String scope,
		@Param("scopeUuid") String scopeUuid, @Param("includeSuperseded") boolean includeSuperseded,
		@Param("limit") int limit, @Param("offset") int offset);

	/** EXACT head read (SAFE-2, REQ-214); {@code levelKeys} is a jsonb array of {purl, scheme, bp, asset}. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_EXACT_AT_RELEASE_TARGETS_BY_LEVEL_KEYS, nativeQuery = true)
	List<SafetyContextRecord> findExactHeads(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component, @Param("levelKeys") String levelKeys);

	/** FAMILY_HEAD head read; {@code lineKeys} is a jsonb array of {base, scheme, bp, asset}. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_FAMILY_HEADS_BY_LINE_KEYS, nativeQuery = true)
	List<SafetyContextRecord> findFamilyHeads(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component, @Param("orgWide") boolean orgWide,
		@Param("lineKeys") String lineKeys);

	/** CHAIN_HEADS head read. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_CHAIN_HEADS_BY_LINE_KEYS, nativeQuery = true)
	List<SafetyContextRecord> findChainHeads(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component, @Param("lineKeys") String lineKeys);

	/** CARRY_HEADS head read. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_CARRY_HEADS_BY_LINE_KEYS, nativeQuery = true)
	List<SafetyContextRecord> findCarryHeads(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component, @Param("lineKeys") String lineKeys);

	/** The release view's carry heads by package base, whole line keys only, at most {@code lineCap} of them. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_CARRY_HEADS_BY_PACKAGE_BASES, nativeQuery = true)
	List<SafetyContextRecord> findCarryHeadsByPackageBases(@Param("org") String org, @Param("release") String release,
		@Param("branch") String branch, @Param("component") String component, @Param("bases") String bases,
		@Param("lineCap") int lineCap);

	// SAFE-3 safety recheck (architecture 3.7)

	/** See {@link VariableQueries#FIND_SAFETY_CONTEXT_RECORD_REFS_BY_RELEASE}. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_RECORD_REFS_BY_RELEASE, nativeQuery = true)
	List<SafetyContextRowRef> findRefsByRelease(@Param("org") String org, @Param("release") String release,
		@Param("after") String after, @Param("limit") int limit);

	/**
	 * SAFE-3 REQ-318: stamps {@code uploadReleaseInventory} on an ACTIVE record in place; writes no
	 * revision and no audit row. Joins the caller's transaction (none: it fails), which holds the
	 * row's line lock and has re-read the row; called only when the value changes.
	 */
	@Modifying
	@Query(value = VariableQueries.STAMP_SAFETY_CONTEXT_RECORD_UPLOAD_RELEASE_INVENTORY, nativeQuery = true)
	int stampUploadReleaseInventory(@Param("uuid") UUID uuid, @Param("value") String value);
}
