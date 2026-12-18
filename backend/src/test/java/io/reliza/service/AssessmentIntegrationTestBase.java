/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Branch;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.IntegrationData.IntegrationType;
import io.reliza.model.KevAssertionData;
import io.reliza.model.KevSource;
import io.reliza.model.LocationType;
import io.reliza.model.Organization;
import io.reliza.model.PatchDisposition;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.IntegrationRepository;
import io.reliza.repositories.VulnAnalysisRepository;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-17 / FDAW-73 section 4 rigs, shared by the assessment integration classes: findings seeded straight
 * into a release's stored metrics (stored KEV flag null unless a cell names it), KEV listed through the
 * organisation's catalog, a usable catalog, and records made through {@code createVulnAnalysis}.
 */
abstract class AssessmentIntegrationTestBase extends TeaPublicationIntegrationTestBase {

	static final String CVE_A = "CVE-2025-31125";
	static final String CVE_B = "CVE-2024-0001";
	static final String CVE_C = "CVE-2024-0002";
	static final String CVE_Z = "CVE-2020-9999";
	static final String P1 = "pkg:npm/vite@5.4.8";
	static final String P2 = "pkg:npm/lodash@4.17.20";
	static final String REACHABLE = "Reachable only from the service port.";
	/** The residual risk rationale of an exploitable fixture (FDAW-162). */
	static final String RESIDUAL = "Reachable only on the service port, which the device closes; patch in the next"
			+ " release.";
	static final RiskControl SEGMENTATION = new RiskControl(RiskControlType.COMPENSATING, "Network segmentation");
	static final RiskControl INSTRUCTIONS = new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use");
	/** Before every finding's attribution, so a cut-off never drops a seeded finding. */
	static final ZonedDateTime ATTRIBUTED = ZonedDateTime.parse("2020-01-01T00:00:00Z");

	@Autowired VulnAnalysisService vulnAnalysisService;
	@Autowired VulnAnalysisRepository vulnAnalysisRepository;
	@Autowired KevAssertionService kevAssertionService;
	@Autowired IntegrationService integrationService;
	@Autowired IntegrationRepository integrationRepository;
	@Autowired FindingAssessmentResolver findingAssessmentResolver;

	static VulnerabilityDto finding(String purl, String cve, Boolean storedKev, FindingSourceDto... sources) {
		return new VulnerabilityDto(purl, cve, ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(),
				new LinkedHashSet<>(Arrays.asList(sources)), Set.of(), null, null, ATTRIBUTED, null, null, null, null,
				null, storedKev);
	}

	static VulnerabilityDto finding(String purl, String cve, FindingSourceDto... sources) {
		return finding(purl, cve, null, sources);
	}

	static FindingSourceDto source(UUID release, AnalysisState state) {
		return new FindingSourceDto(null, release, null, state, null, null);
	}

	/** The findings given, stored as the release's metrics. */
	void seedFindings(UUID release, VulnerabilityDto... findings) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(new LinkedList<>(List.of(findings)));
		m.setLastScanned(ZonedDateTime.now());
		Release r = sharedReleaseService.getRelease(release).orElseThrow();
		sharedReleaseService.saveReleaseMetrics(r, m);
	}

	/** The organisation's CISA list is exactly these ids: an id left out of a later call is revoked, not deleted. */
	void listInKev(UUID org, String... cves) {
		listIn(org, KevSource.CISA, cves);
	}

	void listIn(UUID org, KevSource source, String... cves) {
		List<KevAssertionData> entries = new ArrayList<>();
		for (String cve : cves) {
			KevAssertionData kad = new KevAssertionData();
			kad.setCveId(cve);
			kad.setVendorProject("vendor");
			kad.setProduct("product");
			kad.setVulnerabilityName(cve);
			kad.setDateAdded("2026-11-01");
			kad.setShortDescription("desc");
			kad.setRequiredAction("Apply updates per vendor instructions.");
			entries.add(kad);
		}
		kevAssertionService.applyCatalog(org, source, entries);
	}

	/** The organisation's CISA KEV integration enabled and stamped as synchronized. */
	void usableCatalog(UUID org) {
		UUID row = integrationService.upsertKevIntegration(org, IntegrationType.CISA_KEV, true, null, WU).getUuid();
		integrationRepository.stampKevCatalogState(row, "2026.11.04", "2026-11-04T00:00:00Z", "2026-11-05T06:00:00Z");
	}

	/** A record of this test's organisation, made the way the API makes it. */
	VulnAnalysisData record(AnalysisScope scope, UUID scopeUuid, String purl, String cve, AnalysisState state)
			throws RelizaException {
		return record(org, scope, scopeUuid, purl, cve, state, null, null, null, null, null, null);
	}

	VulnAnalysisData record(Organization o, AnalysisScope scope, UUID scopeUuid, String purl, String cve,
			AnalysisState state, AnalysisJustification justification, String details, List<AnalysisResponse> responses,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls) throws RelizaException {
		// FDAW-162: an exploitable record carries the residual risk conclusion, so the cases written before it keep
		// their expectations; a case about the conclusion itself calls the overload below
		boolean exploitable = AnalysisState.EXPLOITABLE == state;
		return record(o, scope, scopeUuid, purl, cve, state, justification, details, responses, discovery, risk,
				controls, exploitable ? ResidualRiskAcceptability.ACCEPTABLE : null, exploitable ? RESIDUAL : null, null);
	}

	/**
	 * A record with the residual risk conclusion given as it is (FDAW-162): null components are not sent. An
	 * ACCEPTABLE conclusion also sends the update plan REGULAR_CYCLE (FDAW-223), so the cases written before the
	 * UPDATE_PLAN gap keep their expectations; a case about the plan calls the overload below.
	 */
	VulnAnalysisData record(Organization o, AnalysisScope scope, UUID scopeUuid, String purl, String cve,
			AnalysisState state, AnalysisJustification justification, String details, List<AnalysisResponse> responses,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls, ResidualRiskAcceptability acceptability,
			String rationale, String reference) throws RelizaException {
		return record(o, scope, scopeUuid, purl, cve, state, justification, details, responses, discovery, risk,
				controls, acceptability, rationale, reference,
				ResidualRiskAcceptability.ACCEPTABLE == acceptability ? PatchDisposition.REGULAR_CYCLE : null);
	}

	/** A record with the residual risk conclusion and the update plan given as they are (FDAW-223). */
	VulnAnalysisData record(Organization o, AnalysisScope scope, UUID scopeUuid, String purl, String cve,
			AnalysisState state, AnalysisJustification justification, String details, List<AnalysisResponse> responses,
			DiscoveryMethod discovery, RiskLevel risk, List<RiskControl> controls, ResidualRiskAcceptability acceptability,
			String rationale, String reference, PatchDisposition plan) throws RelizaException {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(o.getUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(cve);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(scope);
		dto.setScopeUuid(AnalysisScope.ORG == scope ? o.getUuid() : scopeUuid);
		dto.setState(state);
		dto.setJustification(justification);
		dto.setDetails(details);
		dto.setResponses(responses);
		dto.setDiscoveryMethod(discovery);
		dto.setRiskLevel(risk);
		dto.setControls(controls);
		dto.setResidualRiskAcceptability(acceptability);
		dto.setResidualRiskRationale(rationale);
		dto.setRiskFileReference(reference);
		dto.setPatchDisposition(plan);
		// FDAW-222: an ORG or RESOURCE_GROUP conclusion is legacy data the service no longer accepts
		return LegacyOrgConclusion.create(vulnAnalysisService, vulnAnalysisRepository, dto, WU);
	}

	/** Complete EXPLOITABLE (section 4's literal), with the controls given. */
	VulnAnalysisData completeExploitable(AnalysisScope scope, UUID scopeUuid, String purl, String cve,
			RiskControl... controls) throws RelizaException {
		return record(org, scope, scopeUuid, purl, cve, AnalysisState.EXPLOITABLE, null, REACHABLE,
				List.of(AnalysisResponse.UPDATE), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, List.of(controls));
	}

	/** Another release of the component, on the branch given (created by name when it does not exist). */
	UUID releaseOn(UUID component, String branchName) throws Exception {
		Branch branch = branchService.findBranchByName(component, branchName, true, WU).orElseThrow();
		return ossReleaseService.createRelease(ReleaseDto.builder().component(component).branch(branch.getUuid())
				.org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.version("1.1." + Math.abs(UUID.randomUUID().hashCode() % 100000)).build(), WU).getUuid();
	}

	ReleaseData rd(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow();
	}

	/** The VDR of the release, suppressed findings included, as JSON. */
	JsonNode vdr(UUID release) throws Exception {
		return Utils.OM.readTree(releaseService.generateVdr(rd(release), true, null, null));
	}

	static JsonNode vulnerability(JsonNode document, String id) {
		for (JsonNode v : document.path("vulnerabilities")) {
			if (id.equals(v.path("id").asString())) return v;
		}
		throw new AssertionError(id + " is not in the document");
	}

	/** The vulnerability's properties as {@code name=value}, in document order. */
	static List<String> pairs(JsonNode vulnerability) {
		List<String> out = new ArrayList<>();
		for (JsonNode p : vulnerability.path("properties")) out.add(p.path("name").asString() + "=" + p.path("value").asString());
		return out;
	}
}
