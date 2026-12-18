/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.repositories;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.VulnAnalysis;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

public interface VulnAnalysisRepository extends JpaRepository<VulnAnalysis, UUID> {
	
	@Transactional
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query(value = "SELECT va FROM VulnAnalysis va where va.uuid = :uuid")
	Optional<VulnAnalysis> findByIdWriteLocked(@Param("uuid") UUID uuid);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_SCOPE,
			nativeQuery = true)
	Optional<VulnAnalysis> findByOrgAndLocationAndFindingIdAndScope(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("location") String location,
			@Param("findingId") String findingId,
			@Param("scope") String scope);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_SCOPE_TYPE,
			nativeQuery = true)
	Optional<VulnAnalysis> findByOrgAndLocationAndFindingIdAndScopeAndType(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("location") String location,
			@Param("findingId") String findingId,
			@Param("scope") String scope,
			@Param("scopeId") String scopeId,
			@Param("findingType") String findingType);
	
	/**
	 * The analyses one finding enrichment pass can use ({@code VulnAnalysisService.EnrichmentLookup}, under
	 * {@code processReleaseMetricsDto}, which every metrics path calls): the org's rows at the locations of
	 * {@code locationsJson} (a json array of strings) whose scope is RELEASE, BRANCH, COMPONENT or ORG with the
	 * given uuid. One statement per pass instead of up to four per finding, one index probe per location
	 * whatever the plan (see FIND_VULN_ANALYSIS_FOR_ENRICHMENT); the priority, the finding id and alias match and the
	 * finding type are resolved in memory, by the rules of FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_SCOPE_TYPE.
	 * Pass '' for a scope the pass does not walk.
	 *
	 * COMMIT flush mode: the read does not flush the caller's transaction first (an auto-flush dirty-checks
	 * every managed entity, in the release metrics compute the locked release with its whole metrics json and
	 * every artifact read). Safe because of a rule of the analysis writes, not of any one caller: the only
	 * writer ({@code VulnAnalysisService.saveVulnAnalysis}) hands the recompute to
	 * {@code VulnAnalysisRecomputeDispatcher}, which runs it after the write commits, so a write is enriched by
	 * a later transaction, never by its own. A future caller that writes an analysis and enriches in the same
	 * transaction would silently not see that write here: flush first, or keep to the rule.
	 */
	@QueryHints(@QueryHint(name = "org.hibernate.flushMode", value = "COMMIT"))
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_FOR_ENRICHMENT,
			nativeQuery = true)
	List<VulnAnalysis> findForEnrichment(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("locationsJson") String locationsJson,
			@Param("releaseUuidAsString") String releaseUuidAsString,
			@Param("branchUuidAsString") String branchUuidAsString,
			@Param("componentUuidAsString") String componentUuidAsString,
			@Param("orgScopeUuidAsString") String orgScopeUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_SCOPE_SCOPEUUID,
			nativeQuery = true)
	List<VulnAnalysis> findByOrgAndScopeAndScopeUuid(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("scope") String scope,
			@Param("scopeUuidAsString") String scopeUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_LOCATION,
			nativeQuery = true)
	List<VulnAnalysis> findByOrgAndLocation(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("location") String location);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_FINDING_ID,
			nativeQuery = true)
	List<VulnAnalysis> findByOrgAndFindingId(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("findingId") String findingId);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG_LOCATION_FINDING_TYPE,
			nativeQuery = true)
	List<VulnAnalysis> findByOrgAndLocationAndFindingIdAndType(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("location") String location,
			@Param("findingId") String findingId,
			@Param("findingType") String findingType);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_BY_ORG,
			nativeQuery = true)
	List<VulnAnalysis> findByOrg(@Param("orgUuidAsString") String orgUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_AFFECTING_COMPONENT,
			nativeQuery = true)
	List<VulnAnalysis> findAffectingComponent(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuidAsString") String componentUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_AFFECTING_BRANCH,
			nativeQuery = true)
	List<VulnAnalysis> findAffectingBranch(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("branchUuidAsString") String branchUuidAsString,
			@Param("componentUuidAsString") String componentUuidAsString);
	
	@Query(
			value = VariableQueries.FIND_VULN_ANALYSIS_AFFECTING_RELEASE,
			nativeQuery = true)
	List<VulnAnalysis> findAffectingRelease(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("releaseUuidAsString") String releaseUuidAsString,
			@Param("branchUuidAsString") String branchUuidAsString,
			@Param("componentUuidAsString") String componentUuidAsString);
}
