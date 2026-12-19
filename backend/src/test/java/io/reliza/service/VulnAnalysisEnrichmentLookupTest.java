/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.IncorrectResultSizeDataAccessException;

import tools.jackson.core.type.TypeReference;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.BranchData;
import io.reliza.model.ComponentData;
import io.reliza.model.FindingType;
import io.reliza.model.ReleaseData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.repositories.VulnAnalysisRepository;

/**
 * The batched finding enrichment ({@link VulnAnalysisService#enrichmentLookup}): the scope priority, the
 * match rules and the walk of the scopes are the ones the per-finding statements had, and a pass reads the
 * analyses once, not per finding.
 */
@ExtendWith(MockitoExtension.class)
class VulnAnalysisEnrichmentLookupTest {

	private static final String PURL = "pkg:maven/io.reliza.test/lib@1.0.0";
	private static final String CVE = "CVE-2026-0001";

	@Mock private VulnAnalysisRepository vulnAnalysisRepository;
	@Mock private SharedReleaseService sharedReleaseService;
	@Mock private BranchService branchService;
	@Mock private GetComponentService getComponentService;
	@InjectMocks private VulnAnalysisService service;

	private final UUID org = UUID.randomUUID();
	private final UUID release = UUID.randomUUID();
	private final UUID branch = UUID.randomUUID();
	private final UUID component = UUID.randomUUID();

	private static VulnAnalysis row(UUID org, AnalysisScope scope, UUID scopeUuid, String location, String findingId,
			FindingType type, AnalysisState state, List<String> aliases) {
		Map<String, Object> rd = new HashMap<>();
		rd.put("org", org.toString());
		rd.put("scope", scope.name());
		rd.put("scopeUuid", scopeUuid.toString());
		rd.put("location", location);
		rd.put("findingId", findingId);
		rd.put("findingType", type.name());
		rd.put("analysisState", state.name());
		rd.put("findingAliases", new ArrayList<>(aliases));
		VulnAnalysis va = new VulnAnalysis();
		va.setRecordData(rd);
		return va;
	}

	private VulnAnalysis at(AnalysisScope scope, UUID scopeUuid, AnalysisState state) {
		return row(org, scope, scopeUuid, PURL, CVE, FindingType.VULNERABILITY, state, List.of());
	}

	private VulnAnalysisService.EnrichmentLookup lookup(List<VulnAnalysis> rows) {
		return new VulnAnalysisService.EnrichmentLookup(org, release, branch, component, org, rows);
	}

	private static String json(List<String> locations) {
		return Utils.OM.writeValueAsString(locations);
	}

	private static AnalysisState stateOf(Optional<io.reliza.model.VulnAnalysisData> found) {
		return found.orElseThrow().getAnalysisState();
	}

	@Test
	void theScopesKeepTheirPriority() {
		List<VulnAnalysis> rows = new ArrayList<>(List.of(
				at(AnalysisScope.ORG, org, AnalysisState.FALSE_POSITIVE),
				at(AnalysisScope.COMPONENT, component, AnalysisState.NOT_AFFECTED),
				at(AnalysisScope.BRANCH, branch, AnalysisState.EXPLOITABLE),
				at(AnalysisScope.RELEASE, release, AnalysisState.IN_TRIAGE)));
		assertEquals(AnalysisState.IN_TRIAGE, stateOf(lookup(rows).find(PURL, CVE, FindingType.VULNERABILITY)));
		rows.remove(3);
		assertEquals(AnalysisState.EXPLOITABLE, stateOf(lookup(rows).find(PURL, CVE, FindingType.VULNERABILITY)));
		rows.remove(2);
		assertEquals(AnalysisState.NOT_AFFECTED, stateOf(lookup(rows).find(PURL, CVE, FindingType.VULNERABILITY)));
		rows.remove(1);
		assertEquals(AnalysisState.FALSE_POSITIVE, stateOf(lookup(rows).find(PURL, CVE, FindingType.VULNERABILITY)));
	}

	@Test
	void aRowMatchesOnLocationTypeAndIdOrAlias() {
		VulnAnalysis byAlias = row(org, AnalysisScope.RELEASE, release, PURL, "GHSA-xxxx", FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, List.of("CVE-2026-0002", CVE));
		VulnAnalysis otherType = row(org, AnalysisScope.RELEASE, release, PURL, "CVE-2026-0003", FindingType.VIOLATION,
				AnalysisState.IN_TRIAGE, List.of());
		VulnAnalysis otherLocation = row(org, AnalysisScope.RELEASE, release, PURL + "x", "CVE-2026-0004",
				FindingType.VULNERABILITY, AnalysisState.IN_TRIAGE, List.of());
		VulnAnalysisService.EnrichmentLookup l = lookup(List.of(byAlias, otherType, otherLocation));
		assertEquals(AnalysisState.NOT_AFFECTED, stateOf(l.find(PURL, CVE, FindingType.VULNERABILITY)), "alias");
		assertTrue(l.find(PURL, "CVE-2026-0003", FindingType.VULNERABILITY).isEmpty(), "finding type");
		assertTrue(l.find(PURL, "CVE-2026-0004", FindingType.VULNERABILITY).isEmpty(), "location");
		assertTrue(l.find(PURL, "CVE-2026-0005", FindingType.VULNERABILITY).isEmpty(), "no row");
		assertTrue(l.find(null, CVE, FindingType.VULNERABILITY).isEmpty(), "no location");
		assertTrue(l.find(PURL, null, FindingType.VULNERABILITY).isEmpty(), "no finding id");
	}

	@Test
	void anotherScopeUuidOrOrgIsNotUsed() {
		VulnAnalysisService.EnrichmentLookup l = lookup(List.of(
				at(AnalysisScope.RELEASE, UUID.randomUUID(), AnalysisState.IN_TRIAGE),
				row(UUID.randomUUID(), AnalysisScope.ORG, org, PURL, CVE, FindingType.VULNERABILITY,
						AnalysisState.IN_TRIAGE, List.of())));
		assertTrue(l.find(PURL, CVE, FindingType.VULNERABILITY).isEmpty());
	}

	@Test
	void theOrgScopeIsTheOrgOfTheComponent() {
		UUID componentOrg = UUID.randomUUID();
		VulnAnalysis inComponentOrg = row(componentOrg, AnalysisScope.ORG, componentOrg, PURL, CVE,
				FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED, List.of());
		VulnAnalysis inPassOrg = at(AnalysisScope.ORG, org, AnalysisState.IN_TRIAGE);
		VulnAnalysisService.EnrichmentLookup l = new VulnAnalysisService.EnrichmentLookup(org, release, branch,
				component, componentOrg, List.of(inPassOrg, inComponentOrg));
		assertEquals(AnalysisState.NOT_AFFECTED, stateOf(l.find(PURL, CVE, FindingType.VULNERABILITY)));
	}

	@Test
	void twoRowsInOneScopeAreAnErrorAsTheSingleResultStatementWas() {
		VulnAnalysis byId = at(AnalysisScope.RELEASE, release, AnalysisState.IN_TRIAGE);
		VulnAnalysis byAlias = row(org, AnalysisScope.RELEASE, release, PURL, "GHSA-xxxx", FindingType.VULNERABILITY,
				AnalysisState.NOT_AFFECTED, List.of(CVE));
		VulnAnalysisService.EnrichmentLookup l = lookup(List.of(byId, byAlias));
		assertThrows(IncorrectResultSizeDataAccessException.class, () -> l.find(PURL, CVE, FindingType.VULNERABILITY));
	}

	private void hierarchy(UUID componentOrg) {
		ReleaseData rd = mock(ReleaseData.class);
		when(rd.getBranch()).thenReturn(branch);
		when(sharedReleaseService.getReleaseData(release)).thenReturn(Optional.of(rd));
		BranchData bd = mock(BranchData.class);
		when(bd.getComponent()).thenReturn(component);
		when(branchService.getBranchData(branch)).thenReturn(Optional.of(bd));
		ComponentData cd = mock(ComponentData.class);
		when(cd.getOrg()).thenReturn(componentOrg);
		when(getComponentService.getComponentData(component)).thenReturn(Optional.of(cd));
	}

	@Test
	void aReleasePassWalksItsBranchComponentAndOrgInOneStatement() {
		hierarchy(org);
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of());
		service.enrichmentLookup(org, release, AnalysisScope.RELEASE, new LinkedHashSet<>(List.of(PURL)));
		verify(vulnAnalysisRepository).findForEnrichment(org.toString(), json(List.of(PURL)), release.toString(),
				branch.toString(), component.toString(), org.toString());
	}

	@Test
	void anOrgScopeInAnotherOrgIsReadOnItsOwn() {
		UUID componentOrg = UUID.randomUUID();
		hierarchy(componentOrg);
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of());
		service.enrichmentLookup(org, release, AnalysisScope.RELEASE, new LinkedHashSet<>(List.of(PURL)));
		verify(vulnAnalysisRepository).findForEnrichment(org.toString(), json(List.of(PURL)), release.toString(),
				branch.toString(), component.toString(), "");
		verify(vulnAnalysisRepository).findForEnrichment(componentOrg.toString(), json(List.of(PURL)), "", "", "",
				componentOrg.toString());
	}

	@Test
	void anOrgPassReadsTheOrgScopeOnly() {
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of());
		service.enrichmentLookup(org, org, AnalysisScope.ORG, new LinkedHashSet<>(List.of(PURL)));
		verify(vulnAnalysisRepository).findForEnrichment(org.toString(), json(List.of(PURL)), "", "", "", org.toString());
	}

	@Test
	void aPassReadsOnceForAllItsFindings() {
		hierarchy(org);
		int findings = 2500;
		List<VulnerabilityDto> vulns = new ArrayList<>();
		for (int i = 0; i < findings; i++) {
			vulns.add(new VulnerabilityDto("pkg:maven/io.reliza.test/lib" + i + "@1.0.0", "CVE-2026-" + (1000 + i),
					ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(), Set.of(), Set.of(), null, null,
					ZonedDateTime.now(), null, null, null, null, null, null));
		}
		VulnAnalysis hit = row(org, AnalysisScope.BRANCH, branch, "pkg:maven/io.reliza.test/lib7@1.0.0",
				"CVE-2026-1007", FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED, List.of());
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of(hit));
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setVulnerabilityDetails(vulns);
		service.processReleaseMetricsDto(org, release, AnalysisScope.RELEASE, metrics);
		ArgumentCaptor<String> locations = ArgumentCaptor.forClass(String.class);
		verify(vulnAnalysisRepository, times(1)).findForEnrichment(eq(org.toString()), locations.capture(), any(),
				any(), any(), any());
		List<String> sent = Utils.OM.readValue(locations.getValue(), new TypeReference<List<String>>() {});
		assertEquals(findings, sent.size());
		verify(vulnAnalysisRepository, never()).findByOrgAndLocationAndFindingIdAndScopeAndType(any(), any(), any(),
				any(), any(), any());
		long applied = metrics.getVulnerabilityDetails().stream()
				.filter(v -> AnalysisState.NOT_AFFECTED == v.analysisState()).count();
		assertEquals(1, applied);
	}

	@Test
	void aLocationWithQuotesCommasAndBackslashesTravelsIntact() {
		String odd = "pkg:generic/odd%2Cname@1.0?checksums=sha1:a,sha256:b&note=\"q\"\\x";
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of());
		service.enrichmentLookup(org, org, AnalysisScope.ORG, new LinkedHashSet<>(List.of(odd)));
		ArgumentCaptor<String> locations = ArgumentCaptor.forClass(String.class);
		verify(vulnAnalysisRepository).findForEnrichment(eq(org.toString()), locations.capture(), any(), any(), any(),
				any());
		assertEquals(List.of(odd), Utils.OM.readValue(locations.getValue(), new TypeReference<List<String>>() {}));
	}

	@Test
	void aPassMinimizesEachPurlOnce() {
		String purl = "pkg:maven/io.reliza.test/v@1.0.0?type=jar";
		VulnAnalysisService.EnrichmentPass pass = service.new EnrichmentPass(org, release, AnalysisScope.RELEASE,
				new ReleaseMetricsDto(), Set.of());
		try (MockedStatic<Utils> utils = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
			assertEquals("pkg:maven/io.reliza.test/v@1.0.0", pass.minimize(purl));
			assertEquals("pkg:maven/io.reliza.test/v@1.0.0", pass.minimize(purl));
			assertEquals(null, pass.minimize("pkg:not a purl"));
			assertEquals(null, pass.minimize("pkg:not a purl"));
			utils.verify(() -> Utils.minimizePurl(purl), times(1));
			utils.verify(() -> Utils.minimizePurl("pkg:not a purl"), times(1));
		}
	}

	@Test
	void theReadCoversOnlyTheFindingsThatLookUp() {
		hierarchy(org);
		when(vulnAnalysisRepository.findForEnrichment(anyString(), anyString(), anyString(), anyString(), anyString(),
				anyString())).thenReturn(List.of());
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setVulnerabilityDetails(List.of(new VulnerabilityDto("pkg:maven/io.reliza.test/v@1.0.0?type=jar", CVE,
				ReleaseMetricsDto.VulnerabilitySeverity.HIGH, Set.of(), Set.of(), Set.of(), null, null,
				ZonedDateTime.now(), null, null, null, null, null, null)));
		metrics.setViolationDetails(List.of(
				new ReleaseMetricsDto.ViolationDto("pkg:maven/io.reliza.test/enriched@1.0.0",
						ReleaseMetricsDto.ViolationType.LICENSE, null, null, Set.of(), AnalysisState.IN_TRIAGE,
						ZonedDateTime.now(), ZonedDateTime.now()),
				new ReleaseMetricsDto.ViolationDto("pkg:maven/io.reliza.test/open@1.0.0",
						ReleaseMetricsDto.ViolationType.SECURITY, null, null, Set.of(), null, null, ZonedDateTime.now())));
		service.processReleaseMetricsDto(org, release, AnalysisScope.RELEASE, metrics);
		ArgumentCaptor<String> locations = ArgumentCaptor.forClass(String.class);
		verify(vulnAnalysisRepository).findForEnrichment(eq(org.toString()), locations.capture(), any(), any(), any(),
				any());
		assertEquals(Set.of("pkg:maven/io.reliza.test/v@1.0.0", "pkg:maven/io.reliza.test/open@1.0.0"),
				Set.copyOf(Utils.OM.readValue(locations.getValue(), new TypeReference<List<String>>() {})),
				"the already enriched violation is not looked up, so not read");
	}

	@Test
	void aMalformedAliasListFailsOnlyWhenItsRowIsTheOneApplied() {
		VulnAnalysis row = at(AnalysisScope.RELEASE, release, AnalysisState.NOT_AFFECTED);
		row.getRecordData().put("findingAliases", "not-an-array");
		VulnAnalysisService.EnrichmentLookup l = lookup(List.of(row));
		// The statement failed for every finding at the location (jsonb_array_elements_text on a non-array).
		assertTrue(l.find(PURL, "CVE-2026-0002", FindingType.VULNERABILITY).isEmpty(), "another finding is enriched");
		// The matching row itself still cannot be read into VulnAnalysisData, as before.
		assertThrows(RuntimeException.class, () -> l.find(PURL, CVE, FindingType.VULNERABILITY));
	}

	@Test
	void aPassWhoseViolationsAreAllEnrichedReadsNothing() {
		// Violations and weaknesses that carry a state already skip the lookup (vulnerabilities always look up).
		ReleaseMetricsDto metrics = new ReleaseMetricsDto();
		metrics.setViolationDetails(List.of(new ReleaseMetricsDto.ViolationDto(PURL,
				ReleaseMetricsDto.ViolationType.LICENSE, null, null, Set.of(), AnalysisState.IN_TRIAGE,
				ZonedDateTime.now(), ZonedDateTime.now())));
		service.processReleaseMetricsDto(org, release, AnalysisScope.RELEASE, metrics);
		verify(vulnAnalysisRepository, never()).findForEnrichment(any(), any(), any(), any(), any(), any());
	}
}
