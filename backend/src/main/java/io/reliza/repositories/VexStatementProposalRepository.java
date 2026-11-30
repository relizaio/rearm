/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.VexStatementProposal;
import jakarta.persistence.LockModeType;

public interface VexStatementProposalRepository extends JpaRepository<VexStatementProposal, UUID> {

	@Transactional
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query(value = "SELECT p FROM VexStatementProposal p WHERE p.uuid = :uuid")
	Optional<VexStatementProposal> findByIdWriteLocked(@Param("uuid") UUID uuid);

	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_BY_ORG_AND_STATUS, nativeQuery = true)
	List<VexStatementProposal> findByOrgAndStatus(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("status") String status);

	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_BY_ORG, nativeQuery = true)
	List<VexStatementProposal> findByOrg(@Param("orgUuidAsString") String orgUuidAsString);

	/** The rows an artifact holds for one statement at one target, read by the import's plan. */
	interface StatementTargetCount {
		String getSourceStatementHash();

		String getScope();

		String getScopeUuid();

		long getN();
	}

	/**
	 * Every proposal of one statement at one target, whatever its location and status, in uuid
	 * order: (org, artifact, statementHash, scope, scopeUuid). Several rows are normal, since a
	 * statement keeps one proposal per location at a target. See
	 * {@link VariableQueries#FIND_VEX_PROPOSAL_DEDUPE} for why scope + scopeUuid are part of the key.
	 */
	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_DEDUPE, nativeQuery = true)
	List<VexStatementProposal> findForDedupe(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactAsString") String sourceArtifactAsString,
		@Param("sourceStatementHash") String sourceStatementHash,
		@Param("scope") String scope,
		@Param("scopeUuidAsString") String scopeUuidAsString);

	/**
	 * The proposals of one statement at one target and one location, whatever their status, in uuid
	 * order: the six-part identity a new proposal supersedes. A null location matches the rows
	 * whose location is null. Several rows are normal (earlier imports of the same artifact).
	 */
	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_DEDUPE_AT_LOCATION, nativeQuery = true)
	List<VexStatementProposal> findForDedupeAtLocation(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactAsString") String sourceArtifactAsString,
		@Param("sourceStatementHash") String sourceStatementHash,
		@Param("scope") String scope,
		@Param("scopeUuidAsString") String scopeUuidAsString,
		@Param("location") String location);

	/**
	 * How many rows the artifact holds per (statementHash, scope, scopeUuid) for the given hashes,
	 * whatever their status and location. Callers pass at most 1,000 hashes a call.
	 */
	@Query(value = VariableQueries.COUNT_VEX_PROPOSALS_BY_STATEMENT_AND_TARGET, nativeQuery = true)
	List<StatementTargetCount> countByStatementAndTarget(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactAsString") String sourceArtifactAsString,
		@Param("hashes") String[] hashes);

	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_BY_ARTIFACT, nativeQuery = true)
	List<VexStatementProposal> findBySourceArtifact(@Param("sourceArtifactAsString") String sourceArtifactAsString);

	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_BY_SOURCE_ARTIFACT_IN, nativeQuery = true)
	List<VexStatementProposal> findByOrgAndSourceArtifactIn(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactsAsStrings") Collection<String> sourceArtifactsAsStrings);
}
