/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.reliza.model.AnalysisJustification;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentFields;
import io.reliza.model.AssessmentGap;
import io.reliza.model.ConclusionStamps;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskLevel;
import io.reliza.model.UserData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.repositories.VulnAnalysisRepository;

/**
 * FDAW-220 T-6: the conclusion record through GraphQL and the service: a conclusion sent by a signed-in user is stamped
 * with that user and read back as {@code conclusionRecord}; a round trip that carries it needs reconfirmation until the
 * conclusion is sent again; no input type can carry a stamp; an API-key conclusion reads API_KEY (F-2); and (F-3) a
 * stamp stored through the real record_data path reads back equal to its entry's date, so a just-recorded conclusion
 * is never flagged.
 */
class VulnAnalysisConclusionRecordGraphqlIntegrationTest extends AssessmentIntegrationTestBase {

	@Autowired VulnAnalysisRepository vulnAnalysisRepository;
	@Autowired TransactionTemplate transactionTemplate;

	private static final String RECORD = "conclusionRecord { concludedBy { user name } concludedByKind concludedAt "
			+ "derived reconfirmationNeeded }";
	private static final String FIELDS = "uuid " + RECORD + " analysisHistory { state concludedBy { user name } "
			+ "concludedAt }";
	private static final String CREATE = "mutation($a: CreateVulnAnalysisInput!) { createVulnAnalysis(analysis: $a) { "
			+ FIELDS + " } }";
	private static final String UPDATE = "mutation($a: UpdateVulnAnalysisInput!) { updateVulnAnalysis(analysis: $a) { "
			+ FIELDS + " } }";
	private static final String READ = "query($o: ID!, $l: String!, $f: String!) { getVulnAnalysisByLocationAndFinding("
			+ "org: $o, location: $l, findingId: $f, findingType: VULNERABILITY) { " + FIELDS + " } }";

	private Map<String, Object> createInput(UUID release, String purl, String state, boolean conclusion) {
		Map<String, Object> a = vars("org", org.getUuid().toString(), "location", purl, "locationType", "PURL",
				"findingId", CVE_A, "findingType", "VULNERABILITY", "scope", "RELEASE", "scopeUuid", release.toString(),
				"state", state, "details", REACHABLE, "responses", List.of("UPDATE"), "discoveryMethod", "SBOM_ANALYSIS",
				"riskLevel", "MEDIUM");
		a.put("controls", List.of(vars("type", "COMPENSATING", "description", "Network segmentation")));
		if (conclusion) {
			a.put("residualRiskAcceptability", "ACCEPTABLE");
			a.put("residualRiskRationale", RESIDUAL);
		}
		return a;
	}

	private Map<String, Object> update(UserData user, String uuid, String state, Object... extra) {
		Map<String, Object> a = vars("analysisUuid", uuid, "state", state);
		for (int i = 0; i < extra.length; i += 2) a.put((String) extra[i], extra[i + 1]);
		if ("NOT_AFFECTED".equals(state)) a.put("justification", "CODE_NOT_REACHABLE");
		return data(asUser(user, UPDATE, vars("a", a)), "updateVulnAnalysis");
	}

	private Map<String, Object> read(UserData user, String purl) {
		List<Map<String, Object>> found = data(asUser(user, READ, vars("o", org.getUuid().toString(), "l", purl,
				"f", CVE_A)), "getVulnAnalysisByLocationAndFinding");
		assertEquals(1, found.size(), found.toString());
		return found.get(0);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> rec(Map<String, Object> record) {
		return (Map<String, Object>) record.get("conclusionRecord");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> lastEntry(Map<String, Object> record) {
		List<Map<String, Object>> h = (List<Map<String, Object>>) record.get("analysisHistory");
		return h.get(h.size() - 1);
	}

	/** The wire text of a stored instant: UTC, milliseconds, truncated (FDAW-356 3.3). */
	private static String wireMs(String stored) {
		return DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSX").withZone(ZoneOffset.UTC)
				.format(Instant.parse(stored));
	}

	/** (a) a conclusion sent by the signed-in user: stamped with the user's uuid and name, stored on the entry. */
	@Test
	void aConclusionSentByAUserIsStampedWithThatUser() throws Exception {
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		String uuid = (String) TeaPublicationIntegrationTestBase.<Map<String, Object>>data(asUser(admin, CREATE, vars("a", createInput(release, P1, "EXPLOITABLE", false))),
				"createVulnAnalysis").get("uuid");
		Map<String, Object> r = update(admin, uuid, "EXPLOITABLE", "residualRiskAcceptability", "ACCEPTABLE",
				"residualRiskRationale", RESIDUAL);
		Map<String, Object> c = rec(r);
		assertEquals(Map.of("user", admin.getUuid().toString(), "name", admin.getName()), c.get("concludedBy"), c.toString());
		assertEquals("USER", c.get("concludedByKind"));
		String at = (String) c.get("concludedAt");
		assertNotNull(Instant.parse(at));
		assertTrue(at.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z"), at);
		List<VulnAnalysisData.AnalysisHistory> hs = vulnAnalysisService.getVulnAnalysisData(UUID.fromString(uuid))
				.orElseThrow().getAnalysisHistory();
		assertEquals(wireMs(hs.get(hs.size() - 1).getConcludedAt()), at);
		assertEquals(false, c.get("derived"));
		assertEquals(false, c.get("reconfirmationNeeded"));
		Map<String, Object> last = lastEntry(read(admin, P1));
		assertEquals(c.get("concludedBy"), last.get("concludedBy"));
		assertEquals(at, last.get("concludedAt"));
	}

	/** (b) the round trip carries the conclusion and needs reconfirmation; sending it again clears that. */
	@Test
	void aCarriedConclusionNeedsReconfirmationUntilItIsSentAgain() throws Exception {
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		String uuid = (String) TeaPublicationIntegrationTestBase.<Map<String, Object>>data(asUser(admin, CREATE, vars("a", createInput(release, P1, "EXPLOITABLE", true))),
				"createVulnAnalysis").get("uuid");
		update(admin, uuid, "NOT_AFFECTED");
		Map<String, Object> carried = update(admin, uuid, "EXPLOITABLE");
		assertEquals(true, rec(carried).get("reconfirmationNeeded"), rec(carried).toString());
		Map<String, Object> confirmed = update(admin, uuid, "EXPLOITABLE", "residualRiskAcceptability", "ACCEPTABLE");
		assertEquals(false, rec(confirmed).get("reconfirmationNeeded"), rec(confirmed).toString());
		assertEquals(false, rec(read(admin, P1)).get("reconfirmationNeeded"));
	}

	/** (c) no input type has a stamp field; ConcludedBy has exactly user and name. */
	@Test
	@SuppressWarnings("unchecked")
	void noInputCarriesAStampAndConcludedByHoldsUserAndNameOnly() throws Exception {
		UserData admin = admin();
		ExecutionResult r = asUser(admin, "{ __schema { types { name kind inputFields { name } fields { name } } } }",
				Map.of());
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> schema = (Map<String, Object>) ((Map<String, Object>) r.getData()).get("__schema");
		List<Map<String, Object>> types = (List<Map<String, Object>>) schema.get("types");
		List<String> inputsWithStamp = new ArrayList<>();
		Map<String, Object> concludedBy = null;
		for (Map<String, Object> t : types) {
			if ("INPUT_OBJECT".equals(t.get("kind"))) {
				for (Map<String, Object> f : (List<Map<String, Object>>) t.get("inputFields")) {
					if ("concludedBy".equals(f.get("name")) || "concludedAt".equals(f.get("name"))) {
						inputsWithStamp.add(t.get("name") + "." + f.get("name"));
					}
				}
			}
			if ("ConcludedBy".equals(t.get("name"))) concludedBy = t;
		}
		assertEquals(List.of(), inputsWithStamp);
		assertNotNull(concludedBy);
		assertEquals(List.of("user", "name"), ((List<Map<String, Object>>) concludedBy.get("fields")).stream()
				.map(f -> (String) f.get("name")).toList());
	}

	/** (d) a record without an acceptability has no conclusion record. */
	@Test
	void aRecordWithoutAConclusionHasNoRecord() throws Exception {
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		Map<String, Object> created = data(asUser(admin, CREATE, vars("a", createInput(release, P1, "EXPLOITABLE",
				false))), "createVulnAnalysis");
		assertNull(created.get("conclusionRecord"), created.toString());
	}

	/** (e) F-2: a conclusion sent with an API key and no actor reads concludedBy null and API_KEY. */
	@Test
	void anApiKeyConclusionReadsApiKey() throws Exception {
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		String uuid = (String) TeaPublicationIntegrationTestBase.<Map<String, Object>>data(asUser(admin, CREATE, vars("a", createInput(release, P1, "EXPLOITABLE", false))),
				"createVulnAnalysis").get("uuid");
		VulnAnalysisData v = vulnAnalysisService.updateAnalysisState(UUID.fromString(uuid), AnalysisState.EXPLOITABLE,
				null, null, null, null, null, null, null, new AssessmentFields(null, null, null,
						ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null),
				WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), "10.0.0.1"));
		VulnAnalysisData.AnalysisHistory last = v.getAnalysisHistory().get(v.getAnalysisHistory().size() - 1);
		assertNull(last.getConcludedBy());
		assertNotNull(last.getConcludedAt());
		Map<String, Object> c = rec(read(admin, P1));
		assertNull(c.get("concludedBy"), c.toString());
		assertEquals("API_KEY", c.get("concludedByKind"));
	}

	private CreateVulnAnalysisDto dto(UUID release, String purl) {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(CVE_A);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.RELEASE);
		dto.setScopeUuid(release);
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setDetails(REACHABLE);
		dto.setResponses(List.of(AnalysisResponse.UPDATE));
		dto.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		dto.setRiskLevel(RiskLevel.MEDIUM);
		dto.setControls(List.of(SEGMENTATION));
		dto.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		dto.setResidualRiskRationale(RESIDUAL);
		return dto;
	}

	/** The record as stored: a fresh read after the writing transaction, then dataFromRecord. */
	private VulnAnalysisData storedRecord(UUID uuid) {
		return transactionTemplate.execute(s -> VulnAnalysisData.dataFromRecord(
				vulnAnalysisRepository.findById(uuid).orElseThrow()));
	}

	private static ResolvedFinding lineOf(VulnAnalysisData v) {
		List<VulnAnalysisData.AnalysisHistory> h = v.getAnalysisHistory();
		VulnAnalysisData.AnalysisHistory last = h.get(h.size() - 1);
		return new ResolvedFinding(finding(v.getLocation(), CVE_A), last.getState(), List.of(), v, last,
				last.getState());
	}

	/** (f) F-3: 50 stored creates, half by a user and half by an API key: never flagged, the source always found. */
	@Test
	void aStoredStampReadsBackEqualToItsEntryDate() throws Exception {
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		List<UUID> apiRecords = new ArrayList<>();
		UUID one = null;
		for (int i = 0; i < 50; i++) {
			String purl = "pkg:npm/fdaw220-" + i + "@1.0." + i;
			boolean api = i % 2 == 1;
			WhoUpdated wu = api ? WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), "10.0.0.1")
					: WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, admin.getUuid(), "10.0.0.1");
			UUID uuid = vulnAnalysisService.createVulnAnalysis(dto(release, purl), wu).getUuid();
			if (api) apiRecords.add(uuid);
			if (null == one) one = uuid;
			VulnAnalysisData v = storedRecord(uuid);
			VulnAnalysisData.AnalysisHistory e = v.getAnalysisHistory().get(0);
			assertEquals(0, e.getCreatedDate().getNano() % 1000, e.getCreatedDate().toString());
			assertEquals(ConclusionStamps.format(e.getCreatedDate()), e.getConcludedAt());
			List<VulnAnalysisData.AnalysisHistory> h = v.getAnalysisHistory();
			assertSame(h.get(0), ConclusionStamps.stampOf(h, h.get(0)).orElseThrow().source());
			assertFalse(ConclusionStamps.notReconfirmed(h, h.get(0)));
			assertFalse(AssessmentCompleteness.gapsOf(lineOf(v), false).contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED));
		}
		for (UUID api : apiRecords) {
			VulnAnalysisData v = storedRecord(api);
			Map<String, Object> c = rec(read(admin, v.getLocation()));
			assertEquals("API_KEY", c.get("concludedByKind"), c.toString());
		}
		// the confirm box: NOT_AFFECTED, then EXPLOITABLE sending the same acceptability
		WhoUpdated wu = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, admin.getUuid(), "10.0.0.1");
		vulnAnalysisService.updateAnalysisState(one, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE, null, null, null, null, null, null,
				AssessmentFields.NONE, wu);
		vulnAnalysisService.updateAnalysisState(one, AnalysisState.EXPLOITABLE, null, null, null, null, null, null,
				null, new AssessmentFields(null, null, null, ResidualRiskAcceptability.ACCEPTABLE, null, null), wu);
		VulnAnalysisData v = storedRecord(one);
		List<VulnAnalysisData.AnalysisHistory> h = v.getAnalysisHistory();
		VulnAnalysisData.AnalysisHistory last = h.get(h.size() - 1);
		assertFalse(ConclusionStamps.notReconfirmed(h, last));
		assertSame(last, ConclusionStamps.stampOf(h, last).orElseThrow().source());
	}
}
