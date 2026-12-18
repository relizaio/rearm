/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.Organization;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.repositories.VulnAnalysisRepository;

/**
 * FDAW-17 / FDAW-73 row 3 (REQ-42): the typed assessment fields through the GraphQL API, with literal
 * documents sent as a user: create and read them back, keep them on a partial update, clear the controls,
 * refuse too many controls and a control description holding a line feed with nothing written, and refuse
 * a write without FINDING_ANALYSIS_WRITE or from another organisation. Row 3 (g) is the existing
 * {@code GraphQlSchemaEnumSyncTest}, which pairs the three new enums with their schema types by name.
 */
class VulnAnalysisAssessmentGraphqlIntegrationTest extends AssessmentIntegrationTestBase {

	@Autowired VulnAnalysisRepository vulnAnalysisRepository;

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

	/** FDAW-222 T-7: a conclusion field sent at ORG through the API is refused, with nothing written. */
	@Test
	void aConclusionSentAtOrgIsRefusedThroughTheApi() throws Exception {
		UserData admin = admin();
		// (a) create
		Map<String, Object> a = createInput(componentRelease(null).release(), REACHABLE, TWO_CONTROLS);
		a.put("scope", "ORG");
		a.put("scopeUuid", org.getUuid().toString());
		a.put("residualRiskAcceptability", "ACCEPTABLE");
		assertEquals(AssessmentFields.CONCLUSION_SCOPE_REFUSAL, refusal(asUser(admin, CREATE_RESIDUAL, vars("a", a))));
		assertTrue(vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).isEmpty());
		// (b) update of a legacy ORG record holding a conclusion
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(P1);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(CVE_A);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.ORG);
		dto.setScopeUuid(org.getUuid());
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setDetails(REACHABLE);
		dto.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		dto.setResidualRiskRationale(RATIONALE);
		String uuid = LegacyOrgConclusion.seed(vulnAnalysisService, vulnAnalysisRepository, dto, WU).getUuid()
				.toString();
		int revision = vulnAnalysisRepository.findById(UUID.fromString(uuid)).orElseThrow().getRevision();
		assertEquals(AssessmentFields.CONCLUSION_SCOPE_REFUSAL,
				refusal(updateResidual(admin, uuid, "residualRiskRationale", "Changed at ORG.")));
		VulnAnalysisData unchanged = storedRecord(UUID.fromString(uuid));
		assertEquals(1, unchanged.getAnalysisHistory().size());
		assertEquals(RATIONALE, unchanged.getResidualRiskRationale());
		assertEquals(revision, vulnAnalysisRepository.findById(UUID.fromString(uuid)).orElseThrow().getRevision());
		// (c) the state alone: applied, the conclusion kept
		Map<String, Object> kept = data(updateResidual(admin, uuid), "updateVulnAnalysis");
		assertEquals(2, history(kept).size());
		assertResidual("ACCEPTABLE", RATIONALE, null, kept);
		assertResidual("ACCEPTABLE", RATIONALE, null, lastEntry(kept));
	}

	private static final String PLAN = "residualRiskAcceptability patchDisposition";
	private static final String PLAN_FIELDS = "uuid " + PLAN + " analysisHistory { state " + PLAN + " }";
	private static final String CREATE_PLAN = "mutation($a: CreateVulnAnalysisInput!) { createVulnAnalysis("
			+ "analysis: $a) { " + PLAN_FIELDS + " } }";
	private static final String UPDATE_PLAN = "mutation($a: UpdateVulnAnalysisInput!) { updateVulnAnalysis("
			+ "analysis: $a) { " + PLAN_FIELDS + " } }";

	private Map<String, Object> createdWithPlan(UserData user, String acceptability, String plan) throws Exception {
		Map<String, Object> a = createInput(componentRelease(null).release(), REACHABLE, TWO_CONTROLS);
		a.put("residualRiskAcceptability", acceptability);
		if (null != plan) a.put("patchDisposition", plan);
		return data(asUser(user, CREATE_PLAN, vars("a", a)), "createVulnAnalysis");
	}

	private ExecutionResult updatePlan(UserData user, String uuid, Object... extra) {
		Map<String, Object> a = vars("analysisUuid", uuid, "state", "EXPLOITABLE");
		for (int i = 0; i < extra.length; i += 2) a.put((String) extra[i], extra[i + 1]);
		return asUser(user, UPDATE_PLAN, vars("a", a));
	}

	private static void assertPlan(String acceptability, String plan, Map<String, Object> record) {
		assertEquals(acceptability, record.get("residualRiskAcceptability"), record.toString());
		assertEquals(plan, record.get("patchDisposition"), record.toString());
		assertEquals(acceptability, lastEntry(record).get("residualRiskAcceptability"), record.toString());
		assertEquals(plan, lastEntry(record).get("patchDisposition"), record.toString());
	}

	/** FDAW-218 T-4: the update plan through the API: forced Out-of-cycle, refused, stored, kept. */
	@Test
	void theUpdatePlanIsForcedRefusedStoredAndKept() throws Exception {
		UserData admin = admin();
		// Not acceptable with no plan: the record and its entry read Out-of-cycle
		Map<String, Object> na = createdWithPlan(admin, "NOT_ACCEPTABLE", null);
		assertPlan("NOT_ACCEPTABLE", "OUT_OF_CYCLE", na);
		String naUuid = (String) na.get("uuid");
		// another plan on it: the exact text, nothing written
		assertEquals("An uncontrolled residual risk needs an out-of-cycle update.",
				refusal(updatePlan(admin, naUuid, "patchDisposition", "REGULAR_CYCLE")));
		assertEquals("An uncontrolled residual risk needs an out-of-cycle update.",
				refusal(updatePlan(admin, naUuid, "residualRiskAcceptability", "NOT_ACCEPTABLE", "patchDisposition",
						"NOT_NEEDED")));
		VulnAnalysisData stored = storedRecord(UUID.fromString(naUuid));
		assertEquals(1, stored.getAnalysisHistory().size());
		assertEquals(PatchDisposition.OUT_OF_CYCLE, stored.getPatchDisposition());
		assertEquals(ResidualRiskAcceptability.NOT_ACCEPTABLE, stored.getResidualRiskAcceptability());
		// a create of Not acceptable with another plan: refused, nothing created
		org = testInitializer.obtainOrganization();
		UserData admin2 = admin();
		Map<String, Object> refusedCreate = createInput(componentRelease(null).release(), REACHABLE, TWO_CONTROLS);
		refusedCreate.put("residualRiskAcceptability", "NOT_ACCEPTABLE");
		refusedCreate.put("patchDisposition", "NOT_NEEDED");
		assertEquals("An uncontrolled residual risk needs an out-of-cycle update.",
				refusal(asUser(admin2, CREATE_PLAN, vars("a", refusedCreate))));
		assertEquals(0, vulnAnalysisService.findByOrgAndFindingId(org.getUuid(), CVE_A).size());
		// Acceptable + No update needed: stored; then Not acceptable without a plan: Out-of-cycle
		Map<String, Object> ok = createdWithPlan(admin2, "ACCEPTABLE", "NOT_NEEDED");
		assertPlan("ACCEPTABLE", "NOT_NEEDED", ok);
		String okUuid = (String) ok.get("uuid");
		// a state-only update keeps the stored plan
		Map<String, Object> kept = data(updatePlan(admin2, okUuid), "updateVulnAnalysis");
		assertEquals(2, history(kept).size());
		assertPlan("ACCEPTABLE", "NOT_NEEDED", kept);
		Map<String, Object> forced = data(updatePlan(admin2, okUuid, "residualRiskAcceptability", "NOT_ACCEPTABLE"),
				"updateVulnAnalysis");
		assertEquals(3, history(forced).size());
		assertPlan("NOT_ACCEPTABLE", "OUT_OF_CYCLE", forced);
		// the schema refuses a value outside the enum, nothing written
		refusal(updatePlan(admin2, okUuid, "patchDisposition", "SOMETIME"));
		assertEquals(3, storedRecord(UUID.fromString(okUuid)).getAnalysisHistory().size());
	}

	/**
	 * FDAW-218 T-4 (round 2, F-2, server half): a Not acceptable record written before the update plan (no key) moved
	 * to Acceptable with the Out-of-cycle plan the dialog showed stores that plan on the record and the new entry.
	 */
	@Test
	void aLegacyNotAcceptableRecordMovedToAcceptableKeepsTheShownPlan() throws Exception {
		UserData admin = admin();
		String uuid = (String) createdWithPlan(admin, "NOT_ACCEPTABLE", null).get("uuid");
		VulnAnalysis va = vulnAnalysisRepository.findById(UUID.fromString(uuid)).orElseThrow();
		Map<String, Object> legacy = new LinkedHashMap<>(va.getRecordData());
		legacy.remove("patchDisposition");
		List<Map<String, Object>> entries = new ArrayList<>();
		for (Object e : (List<?>) legacy.get("analysisHistory")) {
			@SuppressWarnings("unchecked")
			Map<String, Object> entry = new LinkedHashMap<>((Map<String, Object>) e);
			entry.remove("patchDisposition");
			entries.add(entry);
		}
		legacy.put("analysisHistory", entries);
		va.setRecordData(legacy);
		vulnAnalysisRepository.save(va);
		VulnAnalysisData before = storedRecord(UUID.fromString(uuid));
		assertEquals(null, before.getPatchDisposition());
		assertEquals(null, before.getAnalysisHistory().get(0).getPatchDisposition());
		assertFalse(vulnAnalysisRepository.findById(UUID.fromString(uuid)).orElseThrow().getRecordData()
				.containsKey("patchDisposition"));
		// a state-only update leaves the plan null (no force without a sent conclusion)
		assertPlan("NOT_ACCEPTABLE", null, data(updatePlan(admin, uuid), "updateVulnAnalysis"));
		Map<String, Object> moved = data(updatePlan(admin, uuid, "residualRiskAcceptability", "ACCEPTABLE",
				"patchDisposition", "OUT_OF_CYCLE"), "updateVulnAnalysis");
		assertPlan("ACCEPTABLE", "OUT_OF_CYCLE", moved);
		VulnAnalysisData after = storedRecord(UUID.fromString(uuid));
		assertEquals(PatchDisposition.OUT_OF_CYCLE, after.getPatchDisposition());
		assertEquals(3, after.getAnalysisHistory().size());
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
		// FDAW-218 T-4: nor the update plan
		refusal(update(member, uuid, "patchDisposition", "REGULAR_CYCLE"));
		assertEquals(null, storedRecord(record).getPatchDisposition());
		UserData otherAdmin = userOf(testInitializer.obtainOrganization(), PermissionType.ADMIN, List.of());
		refusal(update(otherAdmin, uuid, "riskLevel", "HIGH"));
		assertEquals(RiskLevel.MEDIUM, storedRecord(record).getRiskLevel());
		refusal(update(otherAdmin, uuid, "patchDisposition", "REGULAR_CYCLE"));
		assertEquals(null, storedRecord(record).getPatchDisposition());
		// the positive control
		UserData writer = userOf(org, PermissionType.READ_ONLY,
				List.of(PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE));
		Map<String, Object> written = data(update(writer, uuid, "riskLevel", "HIGH"), "updateVulnAnalysis");
		assertEquals("HIGH", written.get("riskLevel"));
		data(update(writer, uuid, "patchDisposition", "REGULAR_CYCLE"), "updateVulnAnalysis");
		assertEquals(PatchDisposition.REGULAR_CYCLE, storedRecord(record).getPatchDisposition());
		VulnAnalysisData after = storedRecord(record);
		assertEquals(RiskLevel.HIGH, after.getRiskLevel());
		assertEquals(AnalysisState.EXPLOITABLE, after.getAnalysisState());
		assertTrue(after.getAnalysisHistory().size() > 1);
	}

	private VulnAnalysisData storedRecord(UUID record) {
		return vulnAnalysisService.getVulnAnalysisData(record).orElseThrow();
	}
}
