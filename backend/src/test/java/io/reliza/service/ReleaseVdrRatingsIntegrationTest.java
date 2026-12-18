/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.cyclonedx.Version;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.parsers.JsonParser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.Organization;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.VulnerabilityRecordData.Fetcher;
import io.reliza.model.VulnerabilityRecordData.UpstreamSource;
import io.reliza.model.VulnerabilityRecordData.VulnScore;
import io.reliza.model.VulnerabilityRecordData.VulnScoreType;
import io.reliza.model.VulnerabilityRecordData.VulnSourceSnapshot;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-166 T-7: the VDR and the CycloneDX VEX of a release carry, for each finding, the finding's own rating (whose
 * justification says whether an assessment set it) and the CVSS ratings of this organization's vulnerability record;
 * another organization's record never shows (threat model row 1); a record found through an alias counts; and the VEX
 * imported again keeps the severity it was exported with (3.8).
 */
class ReleaseVdrRatingsIntegrationTest extends AssessmentIntegrationTestBase {

	static final String CVE_1 = "CVE-2099-16601";
	static final String CVE_2 = "CVE-2099-16602";
	static final String GHSA_1 = "GHSA-xxxx-xxxx-xxxx";
	static final String PA = "pkg:npm/a@1";
	static final String V31 = "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H";
	static final String V31_CRITICAL = "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H";
	static final String REPORTED = "Severity as reported by the scan or import that found the finding; not a CVSS rating.";
	static final String ASSESSED = "Severity set in this organization's assessment of the finding; not a CVSS rating.";
	static final String NO_CVSS = " No CVSS score is available in ReARM for this vulnerability.";

	@Autowired VulnerabilityRecordService vulnerabilityRecordService;
	@Autowired CdxVexParser cdxVexParser;

	/** One NVD snapshot of {@code id} holding a CVSS v3 score and vector. */
	static VulnSourceSnapshot nvd(String id, double score, String vector) {
		VulnSourceSnapshot s = new VulnSourceSnapshot();
		s.setUpstreamSource(UpstreamSource.NVD);
		s.setFetcher(Fetcher.DEPENDENCY_TRACK);
		s.setUpstreamVulnId(id);
		s.setSeverity(VulnerabilitySeverity.HIGH);
		s.setScores(List.of(VulnScore.of(VulnScoreType.CVSS_V3, score, vector)));
		return s;
	}

	/** {@code org}'s record of {@code id} (with {@code aliases}), written the way the fetchers write it. */
	static void seedRecord(VulnerabilityRecordService service, UUID org, String id, Set<String> aliases, double score,
			String vector) {
		Set<String> all = new LinkedHashSet<>(aliases);
		all.add(id);
		service.upsertFromSnapshots(org, all, List.of(nvd(id, score, vector)), WhoUpdated.getAutoWhoUpdated());
	}

	static VulnerabilityDto findingOf(String purl, String id, VulnerabilitySeverity severity,
			Set<VulnerabilityAliasDto> aliases) {
		return new VulnerabilityDto(purl, id, severity, aliases, Set.of(), Set.of(), null, null, ATTRIBUTED, null, null,
				null, null, null, false);
	}

	/** The release of the seed: two findings, this org's NVD record of the first, another org's 9.8 for the same id. */
	UUID seeded() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), findingOf(PA, CVE_1, VulnerabilitySeverity.HIGH, Set.of()),
				findingOf(PA, CVE_2, VulnerabilitySeverity.LOW, Set.of()));
		seedRecord(vulnerabilityRecordService, org.getUuid(), CVE_1, Set.of(), 7.5, V31);
		Organization other = testInitializer.obtainOrganization();
		seedRecord(vulnerabilityRecordService, other.getUuid(), CVE_1, Set.of(), 9.8, V31_CRITICAL);
		return w.release();
	}

	/** An assessment of {@code id} on {@code release} that sets the severity, made the way the API makes it. */
	void assessWithSeverity(UUID release, String id, VulnerabilitySeverity severity) throws Exception {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(PA);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(id);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.RELEASE);
		dto.setScopeUuid(release);
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		dto.setResidualRiskRationale(RESIDUAL);
		dto.setSeverity(severity);
		vulnAnalysisService.createVulnAnalysis(dto, WU);
	}

	/** The VDR and the CycloneDX VEX of the release. */
	List<JsonNode> documents(UUID release) throws Exception {
		return List.of(vdr(release), Utils.OM.readTree(releaseService.generateCdxVex(rd(release), true, true, null,
				null)));
	}

	static JsonNode nvdRating(double score, String severity, String vector, String id) {
		return Utils.OM.readTree("{\"source\":{\"name\":\"NVD\",\"url\":\"https://nvd.nist.gov/vuln/detail/" + id
				+ "\"},\"score\":" + score + ",\"severity\":\"" + severity + "\",\"method\":\"CVSSv31\",\"vector\":\""
				+ vector + "\"}");
	}

	static JsonNode findingRating(String severity, String justification) {
		return Utils.OM.readTree("{\"severity\":\"" + severity + "\",\"method\":\"other\",\"justification\":"
				+ Utils.OM.writeValueAsString(justification) + "}");
	}

	/** (a), (b): the finding's rating and this org's NVD rating; no CVSS: the finding's rating says so. */
	@Test
	void eachFindingCarriesItsRatingAndThisOrgsCvss() throws Exception {
		UUID release = seeded();
		for (JsonNode doc : documents(release)) {
			assertEquals(Utils.OM.readTree("[" + findingRating("high", REPORTED) + ","
					+ nvdRating(7.5, "high", V31, CVE_1) + "]"), vulnerability(doc, CVE_1).path("ratings"),
					doc.toString());
			assertEquals(Utils.OM.readTree("[" + findingRating("low", REPORTED + NO_CVSS) + "]"),
					vulnerability(doc, CVE_2).path("ratings"));
			assertFalse(doc.toString().contains("9.8"), "another organization's record");
			assertFalse(doc.toString().contains(V31_CRITICAL), "another organization's record");
		}
	}

	/** (c), (e): an assessed severity is the first rating, the NVD rating stays, and the VEX round trip keeps it. */
	@Test
	void anAssessedSeverityIsFirstAndTheCvssStaysAndTheVexRoundTripKeepsIt() throws Exception {
		UUID release = seeded();
		assessWithSeverity(release, CVE_1, VulnerabilitySeverity.MEDIUM);
		for (JsonNode doc : documents(release)) {
			assertEquals(Utils.OM.readTree("[" + findingRating("medium", ASSESSED) + ","
					+ nvdRating(7.5, "high", V31, CVE_1) + "]"), vulnerability(doc, CVE_1).path("ratings"),
					doc.toString());
		}
		String vex = releaseService.generateCdxVex(rd(release), true, true, null, null);
		CdxVexParseResult parsed = cdxVexParser.parseRaw(vex);
		assertEquals(VulnerabilitySeverity.MEDIUM, parsed.statements().stream()
				.filter(s -> CVE_1.equals(s.vulnerabilityId())).findFirst().orElseThrow().severity(),
				"not the HIGH of the NVD band");
		assertEquals(VulnerabilitySeverity.LOW, parsed.statements().stream()
				.filter(s -> CVE_2.equals(s.vulnerabilityId())).findFirst().orElseThrow().severity());
	}

	/** (d): a finding reported under an alias resolves the record keyed by the CVE. */
	@Test
	void aFindingUnderAnAliasResolvesTheRecord() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), findingOf(PA, GHSA_1, VulnerabilitySeverity.HIGH, Set.of()));
		seedRecord(vulnerabilityRecordService, org.getUuid(), CVE_1, Set.of(GHSA_1), 7.5, V31);
		assertTrue(vulnerabilityRecordService.getByAlias(org.getUuid(), GHSA_1).isPresent(), "sanity: the alias");
		for (JsonNode doc : documents(w.release())) {
			assertEquals(Utils.OM.readTree("[" + findingRating("high", REPORTED) + ","
					+ nvdRating(7.5, "high", V31, CVE_1) + "]"), vulnerability(doc, GHSA_1).path("ratings"),
					doc.toString());
		}
		// and through the finding's own alias list, the record keyed by the CVE
		World w2 = componentRelease(null);
		seedFindings(w2.release(), findingOf(PA, GHSA_1, VulnerabilitySeverity.HIGH,
				Set.of(new VulnerabilityAliasDto(VulnerabilityAliasType.CVE, CVE_1))));
		assertEquals(2, vulnerability(vdr(w2.release()), GHSA_1).path("ratings").size());
	}

	/** The VDR with CVSS ratings stays valid CycloneDX 1.6. */
	@Test
	void theDocumentsStaySchemaValid() throws Exception {
		UUID release = seeded();
		assessWithSeverity(release, CVE_1, VulnerabilitySeverity.MEDIUM);
		for (String doc : List.of(releaseService.generateVdr(rd(release), true, null, null),
				releaseService.generateCdxVex(rd(release), true, true, null, null))) {
			List<ParseException> errors = new JsonParser().validate(doc.getBytes(StandardCharsets.UTF_8),
					Version.VERSION_16);
			assertTrue(errors.isEmpty(), errors + "\n" + doc);
		}
	}
}
