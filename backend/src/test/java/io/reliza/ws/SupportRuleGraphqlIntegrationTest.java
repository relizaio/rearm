/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.Organization;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * FDAW-20 3.10, the C2c part: a SUPPORT rule's level, justification and end-of-support unknown go in and come back
 * over the real schema, and the value refusals of 3.12 answer as GraphQL errors with nothing created.
 */
class SupportRuleGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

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
	void aSupportRuleRoundTripsItsValueOverTheWire() throws Exception {
		Fixture f = fixture();
		UUID org = f.org().getUuid();
		UserData w = writer(f.org());
		ExecutionResult r = as(w, CREATE, vars("org", org.toString(), "r", supportRule("NO_LONGER_MAINTAINED",
				"upstream stopped", vars("code", "OTHER", "text", "vendor gave no date"))));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<?, ?> rule = (Map<?, ?>) fieldOf(r, "createSbomOverlayRule");
		assertEquals("SUPPORT", rule.get("field"));
		assertNull(rule.get("supplier"));
		assertEquals("NO_LONGER_MAINTAINED", rule.get("levelOfSupport"));
		assertEquals("upstream stopped", rule.get("justification"));
		assertEquals(vars("field", "END_OF_SUPPORT", "code", "OTHER", "text", "vendor gave no date"),
				rule.get("endOfSupportUnknown"));

		ExecutionResult u = as(w, UPDATE, vars("u", rule.get("uuid"), "v", 1, "r", supportRule("ACTIVELY_MAINTAINED",
				null, null)));
		assertTrue(u.getErrors().isEmpty(), u.getErrors().toString());
		Map<?, ?> updated = (Map<?, ?>) fieldOf(u, "updateSbomOverlayRule");
		assertEquals("ACTIVELY_MAINTAINED", updated.get("levelOfSupport"));
		assertNull(updated.get("justification"));
		assertNull(updated.get("endOfSupportUnknown"));

		ExecutionResult l = as(w, LIST, vars("org", org.toString()));
		assertTrue(l.getErrors().isEmpty(), l.getErrors().toString());
		assertEquals("ACTIVELY_MAINTAINED", ((Map<?, ?>) ((List<?>) fieldOf(l, "sbomOverlayRules")).get(0))
				.get("levelOfSupport"));
	}

	@Test
	void aSupportRuleWithoutItsBasisOrWithASupplierIsRefusedAndNothingIsCreated() throws Exception {
		Fixture f = fixture();
		UUID org = f.org().getUuid();
		UserData w = writer(f.org());
		ExecutionResult noBasis = as(w, CREATE, vars("org", org.toString(), "r", supportRule("ABANDONED", null, null)));
		assertFalse(noBasis.getErrors().isEmpty());
		assertEquals("a SUPPORT rule with levelOfSupport ABANDONED needs a justification",
				noBasis.getErrors().get(0).getMessage());
		Map<String, Object> withSupplier = supportRule("ACTIVELY_MAINTAINED", null, null);
		withSupplier.put("supplier", "Acme");
		ExecutionResult mixed = as(w, CREATE, vars("org", org.toString(), "r", withSupplier));
		assertFalse(mixed.getErrors().isEmpty());
		assertEquals("a SUPPORT rule sets levelOfSupport, a justification and an optional end-of-support unknown"
				+ " and nothing else", mixed.getErrors().get(0).getMessage());
		assertEquals(0, rules(org));
	}
}
