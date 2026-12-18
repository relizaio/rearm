/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
 * The metrics enrichment's analysis lookup reads the database as flushed and never flushes the transaction
 * first. The release metrics compute runs up to four of these lookups per finding in one transaction that
 * holds the locked release and every artifact it read; an auto-flush before each lookup deep-compared all
 * their json, which is what kept a scheduling thread near a full core on a large release.
 */
@SpringBootTest(classes = {App.class})
class VulnAnalysisEnrichmentLookupNoFlushTest {

	private static final String PURL = "pkg:maven/io.reliza.test/noflush@1.0.0";

	@Autowired private TestInitializer testInitializer;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private VulnAnalysisService vulnAnalysisService;
	@Autowired private VulnAnalysisRepository vulnAnalysisRepository;

	private VulnAnalysisData orgAnalysis(UUID org, String findingId) throws Exception {
		CreateVulnAnalysisDto d = new CreateVulnAnalysisDto();
		d.setOrg(org);
		d.setLocation(PURL);
		d.setLocationType(LocationType.PURL);
		d.setFindingId(findingId);
		d.setFindingType(FindingType.VULNERABILITY);
		d.setScope(AnalysisScope.ORG);
		d.setScopeUuid(org);
		d.setState(AnalysisState.IN_TRIAGE);
		d.setDetails("enrichment lookup no-flush test");
		return vulnAnalysisService.createVulnAnalysis(d, WhoUpdated.getTestWhoUpdated());
	}

	@Test
	void theEnrichmentLookupDoesNotFlushThePendingChangesOfTheTransaction() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String findingId = "CVE-2026-" + (10000 + (int) (Math.random() * 89999));
		VulnAnalysisData created = orgAnalysis(org, findingId);
		new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
			VulnAnalysis row = vulnAnalysisRepository.findById(created.getUuid()).orElseThrow();
			Map<String, Object> rd = new HashMap<>(row.getRecordData());
			rd.put("location", PURL + "-moved");
			row.setRecordData(rd);
			assertEquals(1, vulnAnalysisRepository.findForEnrichment(org.toString(), Utils.OM.writeValueAsString(List.of(PURL)), "", "", "",
					org.toString()).size(), "the pending change is not flushed, so not read");
			assertTrue(vulnAnalysisRepository.findByOrgAndLocationAndFindingIdAndScopeAndType(
					org.toString(), PURL, findingId, AnalysisScope.ORG.name(), org.toString(),
					FindingType.VULNERABILITY.name()).isEmpty(), "the ordinary lookup flushes first, so it reads it");
			s.setRollbackOnly();
		});
	}

	@Test
	void theEnrichmentStillAppliesTheAnalysisOfTheFinding() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String findingId = "CVE-2026-" + (10000 + (int) (Math.random() * 89999));
		orgAnalysis(org, findingId);
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setVulnerabilityDetails(List.of(new VulnerabilityDto(PURL, findingId,
				ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(), Set.of(), Set.of(), null, null,
				ZonedDateTime.now(), null, null, null, null, null, null)));
		new TransactionTemplate(transactionManager).executeWithoutResult(s ->
				vulnAnalysisService.processReleaseMetricsDto(org, org, AnalysisScope.ORG, metrics));
		assertEquals(AnalysisState.IN_TRIAGE, metrics.getVulnerabilityDetails().get(0).analysisState(),
				"the org-scope analysis is found and applied");
	}
}
