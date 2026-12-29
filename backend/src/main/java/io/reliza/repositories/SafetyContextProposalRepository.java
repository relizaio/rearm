/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import io.reliza.model.SafetyContextProposal;

/** Safety-context proposals; queries in {@link VariableQueries} (org first, index expressions verbatim). */
public interface SafetyContextProposalRepository extends JpaRepository<SafetyContextProposal, UUID> {

	/**
	 * Transaction-scoped advisory lock on one coarse key (org, scope target, purl, scheme).
	 * Two-key form, {@code lockNamespace} = {@code AdvisoryLockKey.SAFETY_CONTEXT}; callers take
	 * the keys of one transaction in sorted order.
	 */
	@Query(value = VariableQueries.SAFETY_CONTEXT_LOCK_COARSE_KEY, nativeQuery = true)
	Integer lockCoarseKey(@Param("lockNamespace") int lockNamespace, @Param("key") String key);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_PENDING_AT_IDENTITY, nativeQuery = true)
	Optional<SafetyContextProposal> findPendingAtIdentity(@Param("org") String org,
		@Param("scope") String scope, @Param("scopeUuid") String scopeUuid,
		@Param("componentPurl") String componentPurl, @Param("schemeKey") String schemeKey,
		@Param("blueprintRefId") String blueprintRefId, @Param("assetRefId") String assetRefId,
		@Param("lineageKey") String lineageKey);

	/** PENDING proposals at the identity from any lineage, for the cross-lineage conflict flag. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_PENDING_AT_IDENTITY, nativeQuery = true)
	List<SafetyContextProposal> findAllPendingAtIdentity(@Param("org") String org,
		@Param("scope") String scope, @Param("scopeUuid") String scopeUuid,
		@Param("componentPurl") String componentPurl, @Param("schemeKey") String schemeKey,
		@Param("blueprintRefId") String blueprintRefId, @Param("assetRefId") String assetRefId);

	/**
	 * A PENDING proposal, or a REJECTED one whose rejectKind is not {@code undoneKind} (absent counts
	 * as a reviewer's rejection), of the same lineage with the same assertion hash.
	 */
	@Query(value = VariableQueries.EXISTS_SAFETY_CONTEXT_PROPOSAL_UNDECIDED_OR_REJECTED_WITH_HASH, nativeQuery = true)
	boolean existsUndecidedOrRejectedWithHash(@Param("org") String org,
		@Param("scope") String scope, @Param("scopeUuid") String scopeUuid,
		@Param("componentPurl") String componentPurl, @Param("schemeKey") String schemeKey,
		@Param("blueprintRefId") String blueprintRefId, @Param("assetRefId") String assetRefId,
		@Param("lineageKey") String lineageKey, @Param("sourceAssertionHash") String sourceAssertionHash,
		@Param("undoneKind") String undoneKind);

	/**
	 * One decided level of a hold key as the rejected-level hold reads it (SAFE-68), all as stored
	 * text: {@code decidedAt} is a proposal's {@code actedAt} or a record's {@code acceptedAt}.
	 */
	interface SafetyContextLevelDecisionRow {
		String getSchemeKey();
		String getLevelRaw();
		String getLevelNormalized();
		String getLevelRank();
		String getDecidedAt();
		String getScope();
		String getScopeUuid();
	}

	/** A REJECTED proposal of a hold key: its level and place, upload release, reject kind and whether it has an actor. */
	interface SafetyContextRejectionRow extends SafetyContextLevelDecisionRow {
		String getReleaseUuid();
		String getRejectKind();
		boolean getHasActor();
	}

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_HOLD_KEY}: REJECTED proposals of
	 * (org, purl) whose rejectKind is not {@code undoneKind}, any scheme, asset, scope target and lineage.
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_HOLD_KEY, nativeQuery = true)
	List<SafetyContextRejectionRow> findRejectionsForHoldKey(@Param("org") String org,
		@Param("componentPurl") String componentPurl, @Param("undoneKind") String undoneKind);

	/** A REJECTED proposal of a package base (SAFE-72): a {@link SafetyContextRejectionRow} with its purl. */
	interface SafetyContextVersionRejectionRow extends SafetyContextRejectionRow {
		String getComponentPurl();
	}

	/** A MANUAL record of a package base (SAFE-72): a {@link SafetyContextLevelDecisionRow} with its purl. */
	interface SafetyContextVersionDecisionRow extends SafetyContextLevelDecisionRow {
		String getComponentPurl();
	}

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_PACKAGE_BASES}: REJECTED proposals of
	 * {@code org} whose package base is in {@code bases} (a jsonb array of strings) and whose rejectKind is not
	 * {@code undoneKind}, any version, scheme, asset, scope target and lineage.
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_REJECTIONS_FOR_PACKAGE_BASES, nativeQuery = true)
	List<SafetyContextVersionRejectionRow> findRejectionsForPackageBases(@Param("org") String org,
		@Param("bases") String bases, @Param("undoneKind") String undoneKind);

	@Query(value = VariableQueries.COUNT_SAFETY_CONTEXT_PROPOSALS_PENDING_BY_ORG_AND_RELEASE, nativeQuery = true)
	long countPendingByOrgAndRelease(@Param("org") String org, @Param("release") String release);

	/** See {@link VariableQueries#FIND_SAFETY_CONTEXT_PROPOSAL_PENDING_PURLS_BY_ORG_AND_RELEASES}. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_PENDING_PURLS_BY_ORG_AND_RELEASES, nativeQuery = true)
	List<String> findPendingComponentPurlsByOrgAndReleaseIn(@Param("org") String org, @Param("releases") String releases,
			@Param("pending") String pending);

	/** The four pending counts of a release's summary. */
	interface PendingSummary {
		long getPending();
		long getPendingDowngrade();
		long getPendingUncomparable();
		long getPendingAwaitingSbom();
	}

	@Query(value = VariableQueries.COUNT_SAFETY_CONTEXT_PROPOSALS_PENDING_SUMMARY_BY_ORG_AND_RELEASE, nativeQuery = true)
	PendingSummary countPendingSummary(@Param("org") String org, @Param("release") String release,
		@Param("downgrade") String downgrade, @Param("uncomparable") String uncomparable,
		@Param("sbomPending") String sbomPending);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_PENDING_BY_DOCUMENT, nativeQuery = true)
	List<SafetyContextProposal> findPendingByDocument(@Param("org") String org, @Param("artifact") String artifact,
		@Param("hash") String hash, @Param("limit") int limit);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_SUPERSEDED_BY, nativeQuery = true)
	List<SafetyContextProposal> findSupersededBy(@Param("org") String org, @Param("release") String release,
		@Param("uuids") String uuids);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_STATUS, nativeQuery = true)
	List<SafetyContextProposal> findByOrgAndStatus(@Param("org") String org, @Param("status") String status,
		@Param("limit") int limit, @Param("offset") int offset);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_RELEASE, nativeQuery = true)
	List<SafetyContextProposal> findByOrgAndRelease(@Param("org") String org, @Param("release") String release,
		@Param("limit") int limit, @Param("offset") int offset);

	/** The newest PENDING proposals uploaded on {@code release}, at most {@code limit} (SAFE-78 3.3). */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PENDING_PROPOSALS_BY_ORG_AND_RELEASE, nativeQuery = true)
	List<SafetyContextProposal> findPendingByOrgAndRelease(@Param("org") String org, @Param("release") String release,
		@Param("limit") int limit);

	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSALS_BY_ORG_AND_ARTIFACT, nativeQuery = true)
	List<SafetyContextProposal> findByOrgAndSourceArtifact(@Param("org") String org, @Param("artifact") String artifact,
		@Param("limit") int limit, @Param("offset") int offset);

	// SAFE-3 safety recheck (architecture 3.7)

	/**
	 * A row's lock ref: its uuid and the fields of its line lock key, all fixed at import. A
	 * projection, so no entity is in the persistence context before the lock and the re-read.
	 */
	interface SafetyContextRowRef {
		UUID getUuid();
		String getComponentPurl();
		String getSchemeKey();
	}

	/** A rematch unit: the source artifact and the document hash, '' for a missing one. */
	interface SbomPendingUnitRow {
		String getArtifact();
		String getDocumentHash();
	}

	/** An (org, release) pair the sweep found, as text. */
	interface OrgReleaseRow {
		String getOrg();
		String getReleaseUuid();
	}

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS}: SBOM_PENDING rows, and UNMATCHED rows
	 * carrying INVENTORY_NOT_ANALYSABLE without NOT_IN_RELEASE_INVENTORY (SAFE-36).
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS, nativeQuery = true)
	List<SbomPendingUnitRow> findSbomPendingUnits(@Param("org") String org, @Param("release") String release);

	/**
	 * See {@link VariableQueries#FIND_SAFETY_CONTEXT_PROPOSAL_REFS_BY_ARTIFACT_SBOM_PENDING}: the rows of one
	 * unit of {@link #findSbomPendingUnits} (SAFE-36).
	 */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_REFS_BY_ARTIFACT_SBOM_PENDING, nativeQuery = true)
	List<SafetyContextRowRef> findSbomPendingRefsOfUnit(@Param("org") String org, @Param("release") String release,
		@Param("artifact") String artifact, @Param("documentHash") String documentHash);

	/** See {@link VariableQueries#FIND_SAFETY_CONTEXT_PROPOSAL_REFS_FOR_FLAGS}. */
	@Query(value = VariableQueries.FIND_SAFETY_CONTEXT_PROPOSAL_REFS_FOR_FLAGS, nativeQuery = true)
	List<SafetyContextRowRef> findRefsForFlags(@Param("org") String org, @Param("release") String release,
		@Param("after") String after, @Param("limit") int limit);

	/** See {@link VariableQueries#FIND_RELEASES_WITH_SBOM_PENDING}. */
	@Query(value = VariableQueries.FIND_RELEASES_WITH_SBOM_PENDING, nativeQuery = true)
	List<OrgReleaseRow> findReleasesWithSbomPending(@Param("cursor") String cursor, @Param("limit") int limit);

	/** Whether the org has any safety proposal or record. */
	@Query(value = VariableQueries.EXISTS_SAFETY_CONTEXT_ROWS_FOR_ORG, nativeQuery = true)
	boolean existsSafetyContextRowsForOrg(@Param("org") String org);

	/** Whether the release has a PENDING proposal or an ACTIVE record uploaded on it. */
	@Query(value = VariableQueries.EXISTS_SAFETY_CONTEXT_ROWS_FOR_RELEASE, nativeQuery = true)
	boolean existsSafetyContextRowsForRelease(@Param("org") String org, @Param("release") String release);
}
