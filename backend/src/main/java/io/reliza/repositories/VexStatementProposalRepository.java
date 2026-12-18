/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.repositories;

import java.math.BigDecimal;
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

	/** FDAW-226 3.2: the earliest receipt (epoch seconds) of a supplier (VENDOR or unclassed) proposal; null for none. */
	@Query(value = VariableQueries.EARLIEST_SUPPLIER_VEX_PROPOSAL, nativeQuery = true)
	BigDecimal findEarliestSupplierProposal(@Param("orgUuidAsString") String orgUuidAsString,
		@Param("findingId") String findingId, @Param("location") String location);

	/** FDAW-226 3.2: the earliest receipt (epoch seconds) of an own (SELF) proposal; null for none. */
	@Query(value = VariableQueries.EARLIEST_OWN_VEX_PROPOSAL, nativeQuery = true)
	BigDecimal findEarliestOwnProposal(@Param("orgUuidAsString") String orgUuidAsString,
		@Param("findingId") String findingId, @Param("location") String location);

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
	 * order: the identity a new proposal supersedes. A null location matches the rows
	 * whose location is null; the finding id likewise (FDAW-211 / FDAW-175 3.5: seven parts). Several rows are
	 * normal (earlier imports of the same artifact).
	 */
	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_DEDUPE_AT_LOCATION, nativeQuery = true)
	List<VexStatementProposal> findForDedupeAtLocation(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactAsString") String sourceArtifactAsString,
		@Param("sourceStatementHash") String sourceStatementHash,
		@Param("scope") String scope,
		@Param("scopeUuidAsString") String scopeUuidAsString,
		@Param("location") String location,
		@Param("findingId") String findingId);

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

	/**
	 * One accepted proposal as the import authority report reads it (SAFE-1 REQ-111): its uuid and the
	 * record keys the report classifies on, as text; {@code actedAtJson} is the stored {@code actedAt}
	 * as JSON text, parsed with the mapper that wrote it. Nothing else of the row is loaded.
	 */
	interface VexAuthorityReportRow {
		UUID getUuid();
		String getSourceArtifact();
		String getScope();
		String getScopeUuid();
		String getLocation();
		String getFindingId();
		String getAnalysisState();
		String getTargetVulnAnalysis();
		String getMitigationAttestation();
		String getActedBy();
		String getAcceptedVia();
		String getAcceptedByKind();
		String getAcceptedByCredential();
		String getCreatedType();
		String getLastUpdatedBy();
		String getActedAtJson();
	}

	/** See {@link VariableQueries#FIND_VEX_PROPOSALS_FOR_AUTHORITY_REPORT}. */
	@Query(value = VariableQueries.FIND_VEX_PROPOSALS_FOR_AUTHORITY_REPORT, nativeQuery = true)
	List<VexAuthorityReportRow> findAuthorityReportRows(@Param("orgUuidAsString") String orgUuidAsString,
		@Param("limit") int limit);

	/** A finding analysis's uuid and current state, for the import authority report. */
	interface AnalysisStateRow {
		UUID getUuid();
		String getAnalysisState();
	}

	/**
	 * The current state of each of {@code analysisUuids} that exists in {@code orgUuidAsString}: uuid
	 * and state only, never the analysis rows (SAFE-1 REQ-111).
	 */
	@Query(value = """
			SELECT uuid AS uuid, record_data->>'analysisState' AS analysisState
			FROM rearm.vuln_analysis
				WHERE record_data->>'org' = :orgUuidAsString
				AND uuid IN (:analysisUuids)
			""", nativeQuery = true)
	List<AnalysisStateRow> findAnalysisStates(@Param("orgUuidAsString") String orgUuidAsString,
		@Param("analysisUuids") Collection<UUID> analysisUuids);

	@Query(value = VariableQueries.FIND_VEX_PROPOSAL_BY_SOURCE_ARTIFACT_IN, nativeQuery = true)
	List<VexStatementProposal> findByOrgAndSourceArtifactIn(
		@Param("orgUuidAsString") String orgUuidAsString,
		@Param("sourceArtifactsAsStrings") Collection<String> sourceArtifactsAsStrings);
}
