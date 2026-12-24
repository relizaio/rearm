/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;

import graphql.ExecutionResult;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputObjectTypeExtensionDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Awareness;
import io.reliza.model.Organization;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-226 T-7: {@code updateVulnAnalysisAwareness} through the GraphQL API as a user: a writer changes the date and
 * reads the record's awareness and the entry's four keys back; a member without FINDING_ANALYSIS_WRITE and a user of
 * another organisation are refused with nothing written; no input type carries an awareness field and the programmatic
 * schema has no such mutation; a record never EXPLOITABLE reads null; a refusal answers with the constant's text.
 */
class VulnAnalysisAwarenessGraphqlIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String REASON = "Supplier email of 2026-08-01";
	private static final String FIELDS = "uuid awareness { at source reason derived firstSeenAt firstSeenSource "
			+ "laterThanFirstSeen } analysisHistory { state awarenessAt awarenessSource awarenessReason "
			+ "awarenessEdit { editedBy editedByName } }";
	private static final String EDIT = "mutation($u: ID!, $d: String!, $r: String!) { updateVulnAnalysisAwareness("
			+ "analysisUuid: $u, date: $d, reason: $r) { " + FIELDS + " } }";
	private static final String READ = "query($o: ID!, $l: String!, $f: String!) { getVulnAnalysisByLocationAndFinding("
			+ "org: $o, location: $l, findingId: $f, findingType: VULNERABILITY) { " + FIELDS + " } }";

	@BeforeEach
	void fixedClock() {
		target().setClock(Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC));
	}

	@AfterEach
	void systemClock() {
		target().setClock(Clock.systemUTC());
	}

	private VulnAnalysisService target() {
		return AopTestUtils.getUltimateTargetObject(vulnAnalysisService);
	}

	private VulnAnalysisData exploitable() throws Exception {
		return record(org, AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A,
				AnalysisState.EXPLOITABLE, null, REACHABLE, List.of(AnalysisResponse.UPDATE), null, null, null,
				ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null);
	}

	private ExecutionResult edit(UserData user, UUID record, String date, String reason) {
		return asUser(user, EDIT, vars("u", record.toString(), "d", date, "r", reason));
	}

	private static String refusal(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "not refused: " + r.getData());
		return r.getErrors().get(0).getMessage();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> lastEntry(Map<String, Object> record) {
		List<Map<String, Object>> h = (List<Map<String, Object>>) record.get("analysisHistory");
		return h.get(h.size() - 1);
	}

	private int size(UUID record) {
		return vulnAnalysisService.getVulnAnalysisData(record).orElseThrow().getAnalysisHistory().size();
	}

	private UserData userOf(Organization o, PermissionType type, List<PermissionFunction> functions) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Fdaw226 " + tag, "fdaw226-" + tag + "@awareness.io", true,
				List.of(o.getUuid()), "fdaw226-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), o.getUuid(), PermissionScope.ORGANIZATION, o.getUuid(), type,
				functions, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** The wire text of a stored instant: UTC, milliseconds, truncated (FDAW-356 3.3). */
	private static String wireMs(String stored) {
		return DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSX").withZone(ZoneOffset.UTC)
				.format(Instant.parse(stored));
	}

	@SuppressWarnings("unchecked")
	@Test
	void aWriterChangesTheDateAndReadsItBack() throws Exception {
		// (a)
		VulnAnalysisData v = exploitable();
		String computed = v.getAwarenessAt();
		UserData writer = userOf(org, PermissionType.READ_ONLY,
				List.of(PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE));
		Map<String, Object> r = data(edit(writer, v.getUuid(), "2026-08-01", " " + REASON + " "),
				"updateVulnAnalysisAwareness");
		Map<String, Object> a = (Map<String, Object>) r.get("awareness");
		assertEquals("2026-08-01T00:00:00.000Z", a.get("at"));
		assertEquals("MANUAL", a.get("source"));
		assertEquals(REASON, a.get("reason"));
		assertEquals(false, a.get("derived"));
		assertEquals(wireMs(computed), a.get("firstSeenAt"));
		assertEquals("FIRST_RECORDED", a.get("firstSeenSource"));
		assertEquals(false, a.get("laterThanFirstSeen"));
		Map<String, Object> e = lastEntry(r);
		assertEquals("2026-08-01T00:00:00.000Z", e.get("awarenessAt"));
		assertEquals("MANUAL", e.get("awarenessSource"));
		assertEquals(REASON, e.get("awarenessReason"));
		assertEquals(Map.of("editedBy", writer.getUuid().toString(), "editedByName", writer.getName()),
				e.get("awarenessEdit"));
		// read back through the query
		List<Map<String, Object>> found = data(asUser(writer, READ, vars("o", org.getUuid().toString(), "l", P1,
				"f", CVE_A)), "getVulnAnalysisByLocationAndFinding");
		assertEquals("2026-08-01T00:00:00.000Z", ((Map<String, Object>) found.get(0).get("awareness")).get("at"));
		List<Map<String, Object>> h = (List<Map<String, Object>>) found.get(0).get("analysisHistory");
		assertNull(h.get(0).get("awarenessEdit"));
		assertEquals(wireMs(computed), h.get(0).get("awarenessAt"));
	}

	@Test
	void onlyAWriterOfTheOrganisationChangesIt() throws Exception {
		// (b)
		VulnAnalysisData v = exploitable();
		UserData member = userOf(org, PermissionType.READ_WRITE, List.of());
		refusal(edit(member, v.getUuid(), "2026-08-01", REASON));
		UserData otherAdmin = userOf(testInitializer.obtainOrganization(), PermissionType.ADMIN, List.of());
		refusal(edit(otherAdmin, v.getUuid(), "2026-08-01", REASON));
		VulnAnalysisData after = vulnAnalysisService.getVulnAnalysisData(v.getUuid()).orElseThrow();
		assertEquals(1, after.getAnalysisHistory().size());
		assertEquals(v.getAwarenessAt(), after.getAwarenessAt());
	}

	@Test
	void noInputCarriesAnAwarenessFieldAndNoKeyCanCallTheMutation() throws Exception {
		// (c)
		TypeDefinitionRegistry registry = new TypeDefinitionRegistry();
		for (String name : new String[] {"schema.graphqls", "user.graphqls", "programmatic.graphqls"}) {
			registry.merge(new SchemaParser().parse(Files.readString(Path.of("src/main/resources/schema/" + name))));
		}
		List<String> inputFields = new ArrayList<>();
		registry.getTypes(InputObjectTypeDefinition.class).forEach(t -> t.getInputValueDefinitions()
				.forEach(f -> inputFields.add(t.getName() + "." + f.getName())));
		registry.inputObjectTypeExtensions().values().forEach(list -> list.forEach(
				(InputObjectTypeExtensionDefinition t) -> t.getInputValueDefinitions()
						.forEach((InputValueDefinition f) -> inputFields.add(t.getName() + "." + f.getName()))));
		assertTrue(inputFields.size() > 100, "inputs read: " + inputFields.size());
		for (String f : inputFields) {
			assertFalse(f.toLowerCase().contains(".awareness"), f);
		}
		String programmatic = Files.readString(Path.of("src/main/resources/schema/programmatic.graphqls"));
		assertFalse(programmatic.contains("updateVulnAnalysisAwareness"));
		String user = Files.readString(Path.of("src/main/resources/schema/user.graphqls"));
		assertTrue(user.contains("updateVulnAnalysisAwareness(analysisUuid: ID!, date: String!, reason: String!)"));
		// the API-key schema the programmatic endpoint serves has no such field either
		ObjectTypeDefinition mutation = new SchemaParser().parse(programmatic).getType("Mutation",
				ObjectTypeDefinition.class).orElse(null);
		if (null != mutation) {
			assertFalse(mutation.getFieldDefinitions().stream().anyMatch(d -> d.getName().contains("Awareness")));
		}
	}

	@Test
	void aRecordNeverExploitableReadsNull() throws Exception {
		// (d)
		record(AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A, AnalysisState.IN_TRIAGE);
		List<Map<String, Object>> found = data(asUser(admin(), READ, vars("o", org.getUuid().toString(), "l", P1,
				"f", CVE_A)), "getVulnAnalysisByLocationAndFinding");
		assertEquals(1, found.size());
		assertTrue(found.get(0).containsKey("awareness"));
		assertNull(found.get(0).get("awareness"));
	}

	@Test
	void aRefusalAnswersWithTheConstant() throws Exception {
		// (e)
		VulnAnalysisData v = exploitable();
		UserData admin = admin();
		assertEquals(Awareness.DATE_IN_FUTURE, refusal(edit(admin, v.getUuid(), "2026-12-04", REASON)));
		assertEquals(Awareness.DATE_FORMAT, refusal(edit(admin, v.getUuid(), "2026-02-30", REASON)));
		assertEquals(Awareness.REASON_REQUIRED, refusal(edit(admin, v.getUuid(), "2026-08-01", "  ")));
		VulnAnalysisData triage = record(AnalysisScope.RELEASE, componentRelease(null).release(), P2, CVE_B,
				AnalysisState.IN_TRIAGE);
		assertEquals(Awareness.NOTHING_TO_EDIT, refusal(edit(admin, triage.getUuid(), "2026-08-01", REASON)));
		assertEquals(1, size(v.getUuid()));
		assertEquals(1, size(triage.getUuid()));
	}
}
