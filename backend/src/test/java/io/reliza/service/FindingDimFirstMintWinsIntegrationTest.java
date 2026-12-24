/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.dto.ChangelogRecords.FindingChangeKind;
import io.reliza.model.FindingChangeEvent;
import io.reliza.model.FindingChangeEvent.FindingKind;
import io.reliza.model.FindingDim;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.repositories.FindingDimRepository;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * FDAW-374: a second mint of one finding leaves the first finding_dim row as it was (first mint wins), while the
 * second fact still lands against that same dimension.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class FindingDimFirstMintWinsIntegrationTest {

	@Autowired private FindingDimBackfillService findingDimBackfillService;
	@Autowired private FindingDimRepository findingDimRepository;
	@Autowired private TestInitializer testInitializer;
	@Autowired private JdbcTemplate jdbc;

	private static FindingChangeEvent event(UUID org, UUID release, UUID branch, UUID component, String purl,
			String vulnId, FindingChangeKind kind, int revision, ZonedDateTime changeDate,
			Set<VulnerabilityAliasDto> aliases) {
		FindingChangeEvent ev = new FindingChangeEvent();
		ev.setOrg(org);
		ev.setReleaseUuid(release);
		ev.setBranchUuid(branch);
		ev.setComponentUuid(component);
		ev.setComponentName("fdaw374-component");
		ev.setVersion("1.0.0");
		ev.setChangeDate(changeDate);
		ev.setToMetricsRevision(revision);
		ev.setChangeKind(kind);
		ev.setFindingKind(FindingKind.VULNERABILITY);
		ev.setFindingKey(vulnId + "|" + purl);
		ev.setVulnId(vulnId);
		ev.setPurl(purl);
		ev.setSeverity("HIGH");
		ev.setKnownExploited(false);
		ev.setAliases(aliases);
		return ev;
	}

	@Test
	void aSecondMintOfOneFindingLeavesTheFirstRowAsItWas() {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String purl = "pkg:npm/fdaw374-" + UUID.randomUUID() + "@1.0.0";
		String vulnId = "CVE-2026-37400";
		String findingKey = vulnId + "|" + purl;
		UUID release = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		UUID component = UUID.randomUUID();
		ZonedDateTime now = ZonedDateTime.now();

		Set<VulnerabilityAliasDto> aliasesA = Set.of(new VulnerabilityAliasDto(VulnerabilityAliasType.CVE, vulnId));
		FindingChangeEvent a = event(org, release, branch, component, purl, vulnId, FindingChangeKind.APPEARED, 1,
				now, aliasesA);
		assertEquals(1, findingDimBackfillService.writeEventsToV3(org, List.of(a)));

		String select = "SELECT uuid, key_version, CAST(aliases AS text) AS aliases, created_date "
				+ "FROM rearm.finding_dim WHERE org = ? AND finding_key = ?";
		List<Map<String, Object>> before = jdbc.queryForList(select, org, findingKey);
		assertEquals(1, before.size());

		Set<VulnerabilityAliasDto> aliasesB = Set.of(
				new VulnerabilityAliasDto(VulnerabilityAliasType.GHSA, "GHSA-fdaw-0374-0001"));
		FindingChangeEvent b = event(org, release, branch, component, purl, vulnId, FindingChangeKind.RESOLVED, 2,
				now.plusMinutes(1), aliasesB);
		assertEquals(1, findingDimBackfillService.writeEventsToV3(org, List.of(b)),
				"the fact lands; the dimension does not");

		assertEquals(before, jdbc.queryForList(select, org, findingKey));
		Integer distinctDims = jdbc.queryForObject("SELECT count(DISTINCT finding_dim) "
				+ "FROM rearm.finding_change_events_v3 WHERE first_release_uuid = ?", Integer.class, release);
		assertEquals(1, distinctDims);
		UUID dimUuid = (UUID) before.get(0).get("uuid");
		assertEquals(dimUuid, jdbc.queryForObject("SELECT DISTINCT finding_dim "
				+ "FROM rearm.finding_change_events_v3 WHERE first_release_uuid = ?", UUID.class, release));
		FindingDim loaded = findingDimRepository.findById(dimUuid).orElseThrow();
		assertTrue(loaded.getAliases().equals(aliasesA), String.valueOf(loaded.getAliases()));
	}
}
