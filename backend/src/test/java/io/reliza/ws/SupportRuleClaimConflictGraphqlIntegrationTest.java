/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.Organization;
import io.reliza.model.SupportClaimConflict;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * FDAW-161 3.4 item 4, architecture test 6a over the real schema: creating or updating a SUPPORT rule with actively
 * maintained and the end-of-support reason community project answers the refusal as a GraphQL error, with nothing
 * created and the rule unchanged.
 */
class SupportRuleClaimConflictGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String FIELDS = "{ uuid field version supplier levelOfSupport justification"
			+ " endOfSupportUnknown { field code text } }";
	private static final String CREATE = "mutation($org: ID!, $r: SbomOverlayRuleInput!) {"
			+ " createSbomOverlayRule(orgUuid: $org, rule: $r) " + FIELDS + " }";
	private static final String UPDATE = "mutation($u: ID!, $v: Int!, $r: SbomOverlayRuleInput!) {"
			+ " updateSbomOverlayRule(ruleUuid: $u, version: $v, rule: $r) " + FIELDS + " }";
	private static final String LIST = "query($org: ID!) { sbomOverlayRules(orgUuid: $org) " + FIELDS + " }";

	private static Map<String, Object> vars(Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) vars.put((String) pairs[i], pairs[i + 1]);
		return vars;
	}

	private static Map<String, Object> supportRule(String level, String justification, Map<String, Object> unknown) {
		Map<String, Object> r = vars("name", "npm support", "field", "SUPPORT", "matcher", vars("form", "TYPE", "type",
				"npm"), "levelOfSupport", level);
		if (null != justification) r.put("justification", justification);
		if (null != unknown) r.put("endOfSupportUnknown", unknown);
		return r;
	}

	private UserData writer(Organization org) throws Exception {
		UserData u = user(org, PermissionScope.ORGANIZATION, org.getUuid(), List.of());
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private long rules(UUID org) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.sbom_overlay_rules WHERE org = ?", Long.class, org);
	}

	@Test
	void createAndUpdateAnswerTheRefusal() throws Exception {
		Fixture f = fixture();
		UUID org = f.org().getUuid();
		UserData w = writer(f.org());
		ExecutionResult created = as(w, CREATE, vars("org", org.toString(), "r", supportRule("ACTIVELY_MAINTAINED", null,
				vars("code", "COMMUNITY_PROJECT"))));
		assertFalse(created.getErrors().isEmpty());
		assertEquals(SupportClaimConflict.RULE_REFUSED, created.getErrors().get(0).getMessage());
		assertEquals(0, rules(org));

		ExecutionResult ok = as(w, CREATE, vars("org", org.toString(), "r", supportRule("ACTIVELY_MAINTAINED", null,
				vars("code", "NO_COMMITTED_END_OF_SUPPORT"))));
		assertTrue(ok.getErrors().isEmpty(), ok.getErrors().toString());
		Object uuid = ((Map<?, ?>) fieldOf(ok, "createSbomOverlayRule")).get("uuid");
		ExecutionResult updated = as(w, UPDATE, vars("u", uuid, "v", 1, "r", supportRule("ACTIVELY_MAINTAINED", null,
				vars("code", "COMMUNITY_PROJECT"))));
		assertFalse(updated.getErrors().isEmpty());
		assertEquals(SupportClaimConflict.RULE_REFUSED, updated.getErrors().get(0).getMessage());
		Map<?, ?> stored = (Map<?, ?>) ((List<?>) fieldOf(as(w, LIST, vars("org", org.toString())), "sbomOverlayRules"))
				.get(0);
		assertEquals(1, stored.get("version"));
		assertEquals("NO_COMMITTED_END_OF_SUPPORT", ((Map<?, ?>) stored.get("endOfSupportUnknown")).get("code"));
	}
}
