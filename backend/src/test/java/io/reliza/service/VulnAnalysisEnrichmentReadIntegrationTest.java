/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.VulnAnalysisRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * The statement of the batched finding enrichment (FIND_VULN_ANALYSIS_FOR_ENRICHMENT) on PostgreSQL: it
 * binds the location list, keeps only the four scopes the pass walks, and a pass applies the right analysis.
 */
@SpringBootTest(classes = {App.class})
class VulnAnalysisEnrichmentReadIntegrationTest {

	private static final String PURL_A = "pkg:maven/io.reliza.test/read-a@1.0.0";
	private static final String PURL_B = "pkg:maven/io.reliza.test/read-b@1.0.0";
	private static final String PURL_OTHER = "pkg:maven/io.reliza.test/read-other@1.0.0";

	@Autowired private TestInitializer testInitializer;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private VulnAnalysisService vulnAnalysisService;
	@Autowired private VulnAnalysisRepository vulnAnalysisRepository;

	private VulnAnalysisData analysis(UUID org, String location, String findingId, AnalysisScope scope,
			UUID scopeUuid, AnalysisState state) throws Exception {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(org);
		d.setLocation(location);
		d.setLocationType(LocationType.PURL);
		d.setFindingId(findingId);
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setState(state);
		d.setDetails("enrichment read test");
		return vulnAnalysisService.createVulnAnalysis(d, WhoUpdated.getTestWhoUpdated());
	}

	private static String cve() {
		return "CVE-2026-" + (10000 + (int) (Math.random() * 89999));
	}

	@Test
	void theStatementReadsTheWalkedScopesAtTheGivenLocationsOnly() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID release = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		String cve = cve();
		UUID atRelease = analysis(org, PURL_A, cve, AnalysisScope.RELEASE, release, AnalysisState.IN_TRIAGE).getUuid();
		UUID atBranch = analysis(org, PURL_B, cve, AnalysisScope.BRANCH, branch, AnalysisState.IN_TRIAGE).getUuid();
		UUID atComponent = analysis(org, PURL_A, cve, AnalysisScope.COMPONENT, component, AnalysisState.IN_TRIAGE).getUuid();
		UUID atOrg = analysis(org, PURL_B, cve, AnalysisScope.ORG, org, AnalysisState.IN_TRIAGE).getUuid();
		analysis(org, PURL_A, cve, AnalysisScope.RELEASE, UUID.randomUUID(), AnalysisState.IN_TRIAGE);
		analysis(org, PURL_OTHER, cve, AnalysisScope.RELEASE, release, AnalysisState.IN_TRIAGE);
		UUID otherOrg = testInitializer.obtainOrganization().getUuid();
		analysis(otherOrg, PURL_A, cve, AnalysisScope.ORG, otherOrg, AnalysisState.IN_TRIAGE);

		Set<UUID> read = new TransactionTemplate(transactionManager).execute(s -> vulnAnalysisRepository
				.findForEnrichment(org.toString(), Utils.OM.writeValueAsString(List.of(PURL_A, PURL_B)), release.toString(), branch.toString(),
						component.toString(), org.toString())
				.stream().map(VulnAnalysis::getUuid).collect(Collectors.toSet()));
		assertEquals(Set.of(atRelease, atBranch, atComponent, atOrg), read);

		Set<UUID> orgOnly = new TransactionTemplate(transactionManager).execute(s -> vulnAnalysisRepository
				.findForEnrichment(org.toString(), Utils.OM.writeValueAsString(List.of(PURL_A, PURL_B)), "", "", "", org.toString())
				.stream().map(VulnAnalysis::getUuid).collect(Collectors.toSet()));
		assertEquals(Set.of(atOrg), orgOnly, "a scope bound as '' reads nothing");
	}

	@Test
	void aComponentPassAppliesTheComponentAnalysisOverTheOrgOne() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID component = UUID.randomUUID();
		String cve = cve();
		String aliased = cve();
		analysis(org, PURL_A, cve, AnalysisScope.ORG, org, AnalysisState.FALSE_POSITIVE);
		analysis(org, PURL_A, cve, AnalysisScope.COMPONENT, component, AnalysisState.NOT_AFFECTED);
		analysis(org, PURL_B, aliased, AnalysisScope.ORG, org, AnalysisState.EXPLOITABLE);
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setVulnerabilityDetails(List.of(finding(PURL_A, cve), finding(PURL_B, aliased), finding(PURL_OTHER, cve)));
		new TransactionTemplate(transactionManager).executeWithoutResult(s ->
				vulnAnalysisService.processReleaseMetricsDto(org, component, AnalysisScope.COMPONENT, metrics));
		List<AnalysisState> states = metrics.getVulnerabilityDetails().stream()
				.map(VulnerabilityDto::analysisState).toList();
		assertEquals(3, states.size());
		assertEquals(AnalysisState.NOT_AFFECTED, stateAt(metrics, PURL_A));
		assertEquals(AnalysisState.EXPLOITABLE, stateAt(metrics, PURL_B));
		assertEquals(null, stateAt(metrics, PURL_OTHER));
	}

	private static VulnerabilityDto finding(String purl, String cve) {
		return new VulnerabilityDto(purl, cve, ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(), Set.of(),
				Set.of(), null, null, ZonedDateTime.now(), null, null, null, null, null, null);
	}

	private static AnalysisState stateAt(ReleaseMetricsDto metrics, String purl) {
		return metrics.getVulnerabilityDetails().stream().filter(v -> purl.equals(v.purl())).findFirst()
				.orElseThrow().analysisState();
	}
}
