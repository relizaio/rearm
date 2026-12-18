/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.Organization;
import io.reliza.model.OrganizationData;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-219 T-6: {@code clearVulnAnalysisConclusion} through the GraphQL API as a user: a writer withdraws and reads the
 * withdrawal back on the last history entry; a member without FINDING_ANALYSIS_WRITE, a user of another organisation
 * and an unknown uuid are refused with nothing written; the reason is required by the schema and by the server;
 * {@code updateVulnAnalysis} with no acceptability still keeps it; and the output type has no IP or whoUpdated.
 */
class VulnAnalysisConclusionWithdrawalGraphqlIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String REASON = "Recorded at the wrong scope.";
	private static final String RESIDUAL_FIELDS = "residualRiskAcceptability residualRiskRationale riskFileReference "
			+ "patchDisposition";
	private static final String FIELDS = "uuid " + RESIDUAL_FIELDS + " analysisHistory { state details " + RESIDUAL_FIELDS
			+ " conclusionWithdrawal { reason withdrawnBy withdrawnByName } }";
	private static final String CLEAR = "mutation($u: ID!, $r: String!) { clearVulnAnalysisConclusion(analysisUuid: $u,"
			+ " reason: $r) { " + FIELDS + " } }";
	private static final String CLEAR_WITHOUT_REASON = "mutation($u: ID!) { clearVulnAnalysisConclusion(analysisUuid: $u)"
			+ " { uuid } }";
	private static final String UPDATE = "mutation($a: UpdateVulnAnalysisInput!) { updateVulnAnalysis(analysis: $a) { "
			+ FIELDS + " } }";
	private static final String TYPE_FIELDS = "{ __type(name: \"ConclusionWithdrawal\") { fields { name } } }";

	/** A complete Exploitable RELEASE record with acceptability, rationale and risk file reference. */
	private VulnAnalysisData concluded() throws Exception {
		return record(org, AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A, AnalysisState.EXPLOITABLE,
				null, REACHABLE, List.of(AnalysisResponse.UPDATE), DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM,
				List.of(SEGMENTATION), ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, "SRMR-014 section 4.2");
	}

	private ExecutionResult clear(UserData user, UUID record, String reason) {
		return asUser(user, CLEAR, vars("u", record.toString(), "r", reason));
	}

	private VulnAnalysisData analysis(UUID record) {
		return vulnAnalysisService.getVulnAnalysisData(record).orElseThrow();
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

	/** A user of the organisation given with the permission and functions given at organisation scope. */
	private UserData userOf(Organization o, PermissionType type, List<PermissionFunction> functions) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Fdaw219 " + tag, "fdaw219-" + tag + "@withdrawal.io", true,
				List.of(o.getUuid()), "fdaw219-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), o.getUuid(), PermissionScope.ORGANIZATION, o.getUuid(), type,
				functions, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	@Test
	void aWriterWithdrawsAndReadsTheWithdrawalBack() throws Exception {
		// (a)
		VulnAnalysisData v = concluded();
		UserData writer = userOf(org, PermissionType.READ_ONLY,
				List.of(PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE));
		Map<String, Object> r = data(clear(writer, v.getUuid(), "  " + REASON + " "), "clearVulnAnalysisConclusion");
		for (String f : List.of("residualRiskAcceptability", "residualRiskRationale", "riskFileReference",
				"patchDisposition")) {
			assertNull(r.get(f), f + " in " + r);
			assertNull(lastEntry(r).get(f), f + " in " + r);
		}
		assertEquals(Map.of("reason", REASON, "withdrawnBy", writer.getUuid().toString(), "withdrawnByName",
				writer.getName()), lastEntry(r).get("conclusionWithdrawal"));
		assertEquals(REACHABLE, lastEntry(r).get("details"));
		assertEquals(2, analysis(v.getUuid()).getAnalysisHistory().size());
	}

	@Test
	void onlyAWriterOfTheOrganisationWithdraws() throws Exception {
		// (b)
		VulnAnalysisData v = concluded();
		UserData member = userOf(org, PermissionType.READ_WRITE, List.of());
		refusal(clear(member, v.getUuid(), REASON));
		UserData otherAdmin = userOf(testInitializer.obtainOrganization(), PermissionType.ADMIN, List.of());
		refusal(clear(otherAdmin, v.getUuid(), REASON));
		VulnAnalysisData after = analysis(v.getUuid());
		assertEquals(1, after.getAnalysisHistory().size());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, after.getResidualRiskAcceptability());
		// an unknown uuid: refused as updateVulnAnalysis refuses it (the fetcher's AccessDeniedException "VulnAnalysis
		// not found", which the API answers as not authorized, so an unknown uuid and a foreign one read the same)
		UUID unknown = UUID.randomUUID();
		String text = refusal(clear(admin(), unknown, REASON));
		String updateText = refusal(asUser(admin(), UPDATE, vars("a", vars("analysisUuid", unknown.toString(),
				"state", "EXPLOITABLE"))));
		assertEquals(updateText, text);
		assertEquals(refusal(clear(otherAdmin, v.getUuid(), REASON)), text);
	}

	@Test
	void theReasonIsRequired() throws Exception {
		// (c)
		VulnAnalysisData v = concluded();
		UserData admin = admin();
		refusal(asUser(admin, CLEAR_WITHOUT_REASON, vars("u", v.getUuid().toString())));
		assertEquals("A reason is required to withdraw a residual risk conclusion.", refusal(clear(admin, v.getUuid(),
				"  ")));
		assertEquals(1, analysis(v.getUuid()).getAnalysisHistory().size());
		assertEquals(ResidualRiskAcceptability.ACCEPTABLE, analysis(v.getUuid()).getResidualRiskAcceptability());
	}

	@Test
	void anUpdateWithoutAnAcceptabilityStillKeepsIt() throws Exception {
		// (d) regression: null still means keep
		VulnAnalysisData v = concluded();
		Map<String, Object> r = data(asUser(admin(), UPDATE, vars("a", vars("analysisUuid", v.getUuid().toString(),
				"state", "EXPLOITABLE", "residualRiskAcceptability", null))), "updateVulnAnalysis");
		assertEquals("ACCEPTABLE", r.get("residualRiskAcceptability"));
		assertEquals("ACCEPTABLE", lastEntry(r).get("residualRiskAcceptability"));
		assertNull(lastEntry(r).get("conclusionWithdrawal"));
	}

	@Test
	void justificationMandatoryDoesNotBlockAWithdrawal() throws Exception {
		// T-3 (f) through the API: the setting is checked in the update's fetcher, not in the withdrawal's
		VulnAnalysisData v = record(org, AnalysisScope.RELEASE, componentRelease(null).release(), P1, CVE_A,
				AnalysisState.NOT_AFFECTED, null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null,
				ResidualRiskAcceptability.ACCEPTABLE, RESIDUAL, null);
		OrganizationData.Settings patch = new OrganizationData.Settings();
		patch.setJustificationMandatory(true);
		organizationService.updateSettings(org.getUuid(), patch, WU);
		UserData admin = admin();
		assertEquals("Justification is required by organization settings for NOT_AFFECTED findings",
				refusal(asUser(admin, UPDATE, vars("a", vars("analysisUuid", v.getUuid().toString(), "state",
						"NOT_AFFECTED", "details", "x")))));
		Map<String, Object> r = data(clear(admin, v.getUuid(), REASON), "clearVulnAnalysisConclusion");
		assertNull(r.get("residualRiskAcceptability"));
	}

	@SuppressWarnings("unchecked")
	@Test
	void theOutputTypeHasExactlyTheThreeFields() throws Exception {
		// (e)
		Map<String, Object> type = data(asUser(admin(), TYPE_FIELDS, Map.of()), "__type");
		List<String> names = ((List<Map<String, Object>>) type.get("fields")).stream()
				.map(f -> (String) f.get("name")).sorted().toList();
		assertEquals(List.of("reason", "withdrawnBy", "withdrawnByName"), names);
	}
}
