/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.AnalysisState;
import io.reliza.model.Organization;
import io.reliza.model.RiskLevel;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-17 / FDAW-73 row 3 (REQ-42): the typed assessment fields through the GraphQL API, with literal
 * documents sent as a user: create and read them back, keep them on a partial update, clear the controls,
 * refuse too many controls and a control description holding a line feed with nothing written, and refuse
 * a write without FINDING_ANALYSIS_WRITE or from another organisation. Row 3 (g) is the existing
 * {@code GraphQlSchemaEnumSyncTest}, which pairs the three new enums with their schema types by name.
 */
class VulnAnalysisAssessmentGraphqlIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String FIELDS = "uuid discoveryMethod riskLevel controls { type description } "
			+ "analysisHistory { state details discoveryMethod riskLevel controls { type description } }";
	private static final String CREATE = "mutation($a: CreateVulnAnalysisInput!) { createVulnAnalysis(analysis: $a) { "
			+ FIELDS + " } }";
	private static final String UPDATE = "mutation($a: UpdateVulnAnalysisInput!) { updateVulnAnalysis(analysis: $a) { "
			+ FIELDS + " } }";
	private static final String READ = "query($o: ID!, $l: String!, $f: String!) { getVulnAnalysisByLocationAndFinding("
			+ "org: $o, location: $l, findingId: $f, findingType: VULNERABILITY) { " + FIELDS + " } }";

	private static final List<Map<String, Object>> TWO_CONTROLS = List.of(
			control("COMPENSATING", "Network segmentation"),
			control("LABELING", "Stated in the instructions for use"));

	private static Map<String, Object> control(String type, String description) {
		return vars("type", type, "description", description);
	}

	private Map<String, Object> createInput(UUID release, String details, List<Map<String, Object>> controls) {
		Map<String, Object> a = vars("org", org.getUuid().toString(), "location", P1, "locationType", "PURL",
				"findingId", CVE_A, "findingType", "VULNERABILITY", "scope", "RELEASE", "scopeUuid", release.toString(),
				"state", "EXPLOITABLE", "details", details, "responses", List.of("UPDATE"),
				"discoveryMethod", "SBOM_ANALYSIS", "riskLevel", "MEDIUM");
		a.put("controls", controls);
		return a;
	}

	private Map<String, Object> created(UserData user, UUID release) {
		return data(asUser(user, CREATE, vars("a", createInput(release, REACHABLE, TWO_CONTROLS))), "createVulnAnalysis");
	}

	/** The one record of the key, read back through the API. */
	private Map<String, Object> read(UserData user) {
		List<Map<String, Object>> found = data(asUser(user, READ, vars("o", org.getUuid().toString(), "l", P1,
				"f", CVE_A)), "getVulnAnalysisByLocationAndFinding");
		assertEquals(1, found.size(), found.toString());
		return found.get(0);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> history(Map<String, Object> record) {
		return (List<Map<String, Object>>) record.get("analysisHistory");
	}

	private static Map<String, Object> lastEntry(Map<String, Object> record) {
		List<Map<String, Object>> h = history(record);
		return h.get(h.size() - 1);
	}

	private static void assertTyped(String discovery, String risk, List<Map<String, Object>> controls,
			Map<String, Object> holder) {
		assertEquals(discovery, holder.get("discoveryMethod"), holder.toString());
		assertEquals(risk, holder.get("riskLevel"), holder.toString());
		assertEquals(controls, holder.get("controls"), holder.toString());
	}

	private ExecutionResult update(UserData user, String uuid, Object... extra) {
		Map<String, Object> a = vars("analysisUuid", uuid, "state", "EXPLOITABLE");
		for (int i = 0; i < extra.length; i += 2) a.put((String) extra[i], extra[i + 1]);
		return asUser(user, UPDATE, vars("a", a));
	}

	private static String refusal(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "not refused: " + r.getData());
		return r.getErrors().get(0).getMessage();
	}

	/** A user of the organisation given with the permission and functions given at organisation scope. */
	private UserData userOf(Organization o, PermissionType type, List<PermissionFunction> functions) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Fdaw17 " + tag, "fdaw17-" + tag + "@assessment.io", true, List.of(o.getUuid()),
				"fdaw17-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), o.getUuid(), PermissionScope.ORGANIZATION, o.getUuid(), type,
				functions, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	@Test
	void aCreateStoresTheTypedFieldsOnTheRecordAndItsEntry() throws Exception {
		// (a)
		UserData admin = admin();
		created(admin, componentRelease(null).release());
		Map<String, Object> r = read(admin);
		assertTyped("SBOM_ANALYSIS", "MEDIUM", TWO_CONTROLS, r);
		assertEquals(1, history(r).size());
		assertTyped("SBOM_ANALYSIS", "MEDIUM", TWO_CONTROLS, history(r).get(0));
	}

	@Test
	void anUpdateKeepsClearsAndRefusesTheTypedFields() throws Exception {
		UserData admin = admin();
		String uuid = (String) created(admin, componentRelease(null).release()).get("uuid");
		// (b) state and details only: the three unchanged on the record and on the new entry
		data(update(admin, uuid, "details", "Still reachable."), "updateVulnAnalysis");
		Map<String, Object> r = read(admin);
		assertEquals(2, history(r).size());
		assertEquals("Still reachable.", lastEntry(r).get("details"));
		assertTyped("SBOM_ANALYSIS", "MEDIUM", TWO_CONTROLS, r);
		assertTyped("SBOM_ANALYSIS", "MEDIUM", TWO_CONTROLS, lastEntry(r));
		// (c) an empty list clears the controls only
		data(update(admin, uuid, "controls", List.of()), "updateVulnAnalysis");
		r = read(admin);
		assertEquals(3, history(r).size());
		assertTyped("SBOM_ANALYSIS", "MEDIUM", List.of(), r);
		assertTyped("SBOM_ANALYSIS", "MEDIUM", List.of(), lastEntry(r));
		// (d) eleven controls: the count text, nothing written
		List<Map<String, Object>> eleven = new ArrayList<>();
		for (int i = 0; i < 11; i++) eleven.add(control("DESIGN", "Control " + i));
		assertEquals("controls: at most 10 controls per assessment",
				refusal(update(admin, uuid, "controls", eleven)));
		r = read(admin);
		assertEquals(3, history(r).size());
		assertTyped("SBOM_ANALYSIS", "MEDIUM", List.of(), r);
	}

	@Test
	void aControlDescriptionWithALineFeedCreatesNothing() throws Exception {
		// (e)
		UserData admin = admin();
		UUID release = componentRelease(null).release();
		created(admin, release);
		int before = vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).size();
		Map<String, Object> a = createInput(release, REACHABLE, List.of(control("DESIGN", "Port\nclosed")));
		a.put("scope", "ORG");
		a.put("scopeUuid", org.getUuid().toString());
		assertEquals("control description holds a control character", refusal(asUser(admin, CREATE, vars("a", a))));
		assertEquals(before, vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).size());
		// the control: the same create with a one-line description is written
		a.put("controls", List.of(control("DESIGN", "Port closed")));
		data(asUser(admin, CREATE, vars("a", a)), "createVulnAnalysis");
		assertEquals(before + 1, vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).size());
	}

	private static final String RESIDUAL = "residualRiskAcceptability residualRiskRationale riskFileReference";
	private static final String RESIDUAL_FIELDS = "uuid " + RESIDUAL + " analysisHistory { state " + RESIDUAL + " }";
	private static final String CREATE_RESIDUAL = "mutation($a: CreateVulnAnalysisInput!) { createVulnAnalysis("
			+ "analysis: $a) { " + RESIDUAL_FIELDS + " } }";
	private static final String UPDATE_RESIDUAL = "mutation($a: UpdateVulnAnalysisInput!) { updateVulnAnalysis("
			+ "analysis: $a) { " + RESIDUAL_FIELDS + " } }";
	private static final String RATIONALE = "Reachable only on the service port, which the device closes.";

	private static void assertResidual(String acceptability, String rationale, String reference,
			Map<String, Object> holder) {
		assertEquals(acceptability, holder.get("residualRiskAcceptability"), holder.toString());
		assertEquals(rationale, holder.get("residualRiskRationale"), holder.toString());
		assertEquals(reference, holder.get("riskFileReference"), holder.toString());
	}

	private ExecutionResult updateResidual(UserData user, String uuid, Object... extra) {
		Map<String, Object> a = vars("analysisUuid", uuid, "state", "EXPLOITABLE");
		for (int i = 0; i < extra.length; i += 2) a.put((String) extra[i], extra[i + 1]);
		return asUser(user, UPDATE_RESIDUAL, vars("a", a));
	}

	/** FDAW-162 T-6: the residual risk conclusion through the API: stored, kept, cleared, refused with nothing written. */
	@Test
	void theResidualRiskConclusionIsStoredKeptClearedAndBounded() throws Exception {
		UserData admin = admin();
		Map<String, Object> a = createInput(componentRelease(null).release(), REACHABLE, TWO_CONTROLS);
		a.put("residualRiskAcceptability", "ACCEPTABLE");
		a.put("residualRiskRationale", RATIONALE);
		a.put("riskFileReference", "SRMR-014 section 4.2");
		Map<String, Object> created = data(asUser(admin, CREATE_RESIDUAL, vars("a", a)), "createVulnAnalysis");
		assertResidual("ACCEPTABLE", RATIONALE, "SRMR-014 section 4.2", created);
		assertResidual("ACCEPTABLE", RATIONALE, "SRMR-014 section 4.2", history(created).get(0));
		String uuid = (String) created.get("uuid");
		// only the state: all three kept
		Map<String, Object> kept = data(updateResidual(admin, uuid), "updateVulnAnalysis");
		assertEquals(2, history(kept).size());
		assertResidual("ACCEPTABLE", RATIONALE, "SRMR-014 section 4.2", kept);
		assertResidual("ACCEPTABLE", RATIONALE, "SRMR-014 section 4.2", lastEntry(kept));
		// an empty rationale clears it and keeps the acceptability
		Map<String, Object> cleared = data(updateResidual(admin, uuid, "residualRiskRationale", ""),
				"updateVulnAnalysis");
		assertEquals(3, history(cleared).size());
		assertResidual("ACCEPTABLE", null, "SRMR-014 section 4.2", cleared);
		assertResidual("ACCEPTABLE", null, "SRMR-014 section 4.2", lastEntry(cleared));
		// a reference with a line feed inside, a rationale with a URL credential: refused, nothing written
		assertEquals("risk file reference holds a control character",
				refusal(updateResidual(admin, uuid, "riskFileReference", "SRMR-014\nsection 4.2")));
		assertEquals("residual risk rationale holds a URL credential",
				refusal(updateResidual(admin, uuid, "residualRiskRationale", "see https://u:p@host/x")));
		VulnAnalysisData stored = storedRecord(UUID.fromString(uuid));
		assertEquals(3, stored.getAnalysisHistory().size());
		assertEquals("SRMR-014 section 4.2", stored.getRiskFileReference());
		assertEquals(null, stored.getResidualRiskRationale());
		// the schema refuses a value outside the enum
		refusal(updateResidual(admin, uuid, "residualRiskAcceptability", "MAYBE"));
		assertEquals(3, storedRecord(UUID.fromString(uuid)).getAnalysisHistory().size());
	}

	@Test
	void onlyAWriterOfTheOrganisationChangesTheTypedFields() throws Exception {
		// (f)
		UserData admin = admin();
		String uuid = (String) created(admin, componentRelease(null).release()).get("uuid");
		UUID record = UUID.fromString(uuid);
		UserData member = userOf(org, PermissionType.READ_WRITE, List.of());
		refusal(update(member, uuid, "riskLevel", "HIGH"));
		assertEquals(RiskLevel.MEDIUM, storedRecord(record).getRiskLevel());
		UserData otherAdmin = userOf(testInitializer.obtainOrganization(), PermissionType.ADMIN, List.of());
		refusal(update(otherAdmin, uuid, "riskLevel", "HIGH"));
		assertEquals(RiskLevel.MEDIUM, storedRecord(record).getRiskLevel());
		// the positive control
		UserData writer = userOf(org, PermissionType.READ_ONLY,
				List.of(PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE));
		Map<String, Object> written = data(update(writer, uuid, "riskLevel", "HIGH"), "updateVulnAnalysis");
		assertEquals("HIGH", written.get("riskLevel"));
		VulnAnalysisData after = storedRecord(record);
		assertEquals(RiskLevel.HIGH, after.getRiskLevel());
		assertEquals(AnalysisState.EXPLOITABLE, after.getAnalysisState());
		assertTrue(after.getAnalysisHistory().size() > 1);
	}

	private VulnAnalysisData storedRecord(UUID record) {
		return vulnAnalysisService.getVulnAnalysisData(record).orElseThrow();
	}
}
