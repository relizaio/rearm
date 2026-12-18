/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.Organization;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationRequest;
import io.reliza.model.UserData;
import io.reliza.model.OverlayRuleField;
import io.reliza.model.OverlayRuleValue;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * FDAW-22 row 10 (REQ-413, REQ-415; THREAT_MODEL threats 1 to 4): {@code releaseSupportGaps} and the page's
 * {@code gap} argument over GraphQL: the page's refusals, a foreign rule matching nothing, every 3.7 filter text,
 * the bulk act ref's fields and the asserter's display name.
 */
class SupportGapGraphqlIntegrationTest extends SupportRuleTestBase {

	static final String GAPS = "query($r: ID!) { releaseSupportGaps(releaseUuid: $r) { release facts { fact total"
			+ " filled missing missingDev withdrawn sources { kind count rule { uuid name version state }"
			+ " bulkAct { uuid kind form type namespace assertedByName assertedDate } } sourcesTruncated sourcesRest"
			+ " withdrawnGroups { kind count basis } missingByType { kind count namespaceForm type }"
			+ " missingByTypeTruncated missingByNamespace { kind count namespaceForm type namespace namespaceKey }"
			+ " missingByNamespaceTruncated missingByNamespaceRest missingByNamespaceRestGroups } } }";
	static final String PAGE = "query($r: ID!, $g: SupportGapFilterInput) { getReleaseSbomComponentsPage("
			+ "releaseUuid: $r, gap: $g) { totalCount items { sbomComponentUuid } } }";
	static final String ACT_FIELDS = "{ __type(name: \"SupportGapBulkActRef\") { fields { name } } }";

	private static Map<String, Object> gap(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private static String error(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "refused");
		return r.getErrors().get(0).getMessage();
	}

	@Test
	void theReadIsRefusedAsThePageIs() throws Exception {
		World w = componentRelease(null);
		components(org, w.release(), List.of("pkg:npm/a@1"), false);
		World elsewhere = componentRelease(null);
		UserData otherComponentReader = userOf(org, PermissionScope.COMPONENT, elsewhere.component(),
				PermissionType.READ_ONLY);
		Organization other = testInitializer.obtainOrganization();
		UserData foreignReader = userOf(other, PermissionScope.ORGANIZATION, other.getUuid(), PermissionType.READ_ONLY);
		UserData orgReader = userOf(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_ONLY);
		Map<String, Object> mine = vars("r", w.release().toString());
		Map<String, Object> unknown = vars("r", UUID.randomUUID().toString());

		for (UserData denied : List.of(otherComponentReader, foreignReader)) {
			assertEquals(error(asUser(denied, PAGE, mine)), error(asUser(denied, GAPS, mine)));
		}
		assertEquals(error(asUser(orgReader, PAGE, unknown)), error(asUser(orgReader, GAPS, unknown)));

		Map<String, Object> read = data(asUser(orgReader, GAPS, mine), "releaseSupportGaps");
		assertEquals(w.release().toString(), read.get("release"));
		List<Map<String, Object>> facts = cast(read.get("facts"));
		assertEquals(List.of("SUPPORT_DATA", "END_OF_SUPPORT", "SUPPLIER"),
				facts.stream().map(f -> f.get("fact")).toList());
		assertEquals(1, facts.get(0).get("missing"));

		// another organisation's rule in the filter matches nothing, and is no error
		SbomOverlayRule foreign = ruleService.create(other.getUuid(), "theirs", OverlayRuleField.SUPPORT, 0,
				typeMatcher("npm"), OverlayRuleValue.support(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null),
				random());
		Map<String, Object> page = data(asUser(orgReader, PAGE, vars("r", w.release().toString(), "g",
				gap("fact", "SUPPORT_DATA", "kind", "RULE", "rule", foreign.getUuid().toString(), "ruleVersion", 1))),
				"getReleaseSbomComponentsPage");
		assertEquals(0, page.get("totalCount"));
		page = data(asUser(orgReader, PAGE, vars("r", w.release().toString(), "g",
				gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"))),
				"getReleaseSbomComponentsPage");
		assertEquals(1, page.get("totalCount"));
	}

	@Test
	void everyFilterRefusalHasItsText() throws Exception {
		World w = componentRelease(null);
		UserData orgReader = userOf(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_ONLY);
		String u = UUID.randomUUID().toString();
		List<Object[]> cases = new ArrayList<>();
		// a member missing
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "RULE", "ruleVersion", 1),
				"gap filter: rule is required for RULE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING"),
				"gap filter: namespaceForm is required for MISSING"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NAMESPACE",
				"namespaceKey", "acme"), "gap filter: type is required for MISSING NAMESPACE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NO_NAMESPACE"),
				"gap filter: type is required for MISSING NO_NAMESPACE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NAMESPACE",
				"type", "npm"), "gap filter: namespaceKey is required for MISSING NAMESPACE"});
		cases.add(new Object[] {gap("fact", "END_OF_SUPPORT", "kind", "RULE", "rule", u, "ruleVersion", 1),
				"gap filter: basis is required for END_OF_SUPPORT RULE"});
		// a member not allowed
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm",
				"namespaceKey", "acme"), "gap filter: namespaceKey is not used with MISSING TYPE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NO_NAMESPACE",
				"type", "npm", "namespaceKey", "acme"), "gap filter: namespaceKey is not used with MISSING NO_NAMESPACE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "RULE", "rule", u, "ruleVersion", 1, "type", "npm"),
				"gap filter: type is not used with RULE"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING_DEV", "namespaceForm", "TYPE"),
				"gap filter: namespaceForm is not used with MISSING_DEV"});
		cases.add(new Object[] {gap("fact", "END_OF_SUPPORT", "kind", "WITHDRAWN", "basis", "UNKNOWN",
				"reason", "COMMUNITY_PROJECT"), "gap filter: reason is not used with WITHDRAWN"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MANUAL", "bulkAct", u),
				"gap filter: bulkAct is not used with MANUAL"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MANUAL", "basis", "DATE"),
				"gap filter: basis is used with END_OF_SUPPORT only"});
		cases.add(new Object[] {gap("fact", "END_OF_SUPPORT", "kind", "MANUAL", "basis", "DATE",
				"reason", "COMMUNITY_PROJECT"), "gap filter: reason needs basis UNKNOWN"});
		cases.add(new Object[] {gap("fact", "SUPPLIER", "kind", "WITHDRAWN"),
				"gap filter: WITHDRAWN is used with END_OF_SUPPORT only"});
		// the values
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "RULE", "rule", "g".repeat(8) + "-0000-0000-0000-"
				+ "0".repeat(12), "ruleVersion", 1), "gap filter: rule is not a uuid"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "NPM"),
				"gap filter: type must match [a-z0-9.+-]{1,64}"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NAMESPACE",
				"type", "npm", "namespaceKey", "n".repeat(256)), "gap filter: namespaceKey is longer than 255 characters"});
		cases.add(new Object[] {gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NAMESPACE",
				"type", "npm", "namespaceKey", "a\u0007b"), "gap filter: namespaceKey holds a control character"});
		for (Object[] c : cases) {
			ExecutionResult r = asUser(orgReader, PAGE, vars("r", w.release().toString(), "g", c[0]));
			assertEquals(c[1], error(r), c[0].toString());
		}
		assertEquals(36, ("g".repeat(8) + "-0000-0000-0000-" + "0".repeat(12)).length());

		// MISSING TYPE with the type absent is accepted: the non-purl group
		Map<String, Object> page = data(asUser(orgReader, PAGE, vars("r", w.release().toString(), "g",
				gap("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE"))), "getReleaseSbomComponentsPage");
		assertTrue(page.containsKey("totalCount"));
		// 255 characters is the bound, not over it
		assertTrue(asUser(orgReader, PAGE, vars("r", w.release().toString(), "g", gap("fact", "SUPPORT_DATA",
				"kind", "MISSING", "namespaceForm", "NAMESPACE", "type", "npm", "namespaceKey", "n".repeat(255))))
				.getErrors().isEmpty());
	}

	@Test
	void theBulkActRefNamesItsAsserterAndCarriesNoOrganisationWideField() throws Exception {
		World w = componentRelease(null);
		UUID c = components(org, w.release(), List.of("pkg:npm/b@1"), false).get(0).getUuid();
		UserData writer = userOf(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.READ_WRITE);
		sbomComponentService.bulkSetSbomComponentSupportRun(org.getUuid(), List.of(c), new SupportAttestationRequest(
				LevelOfSupport.ACTIVELY_MAINTAINED, null, null, "basis", null, null, null, null, null, null, null),
				writer.getUuid(), null);
		Map<String, Object> read = data(asUser(writer, GAPS, vars("r", w.release().toString())), "releaseSupportGaps");
		List<Map<String, Object>> facts = cast(read.get("facts"));
		List<Map<String, Object>> sources = cast(facts.get(0).get("sources"));
		Map<String, Object> act = cast(sources.get(0).get("bulkAct"));
		assertEquals(writer.getName(), act.get("assertedByName"));
		assertNotEquals(writer.getEmail(), act.get("assertedByName"));
		assertEquals("EXPLICIT", act.get("form"));
		assertTrue(((String) act.get("assertedDate")).endsWith("Z"));

		Map<String, Object> type = data(asUser(writer, ACT_FIELDS, Map.of()), "__type");
		List<Map<String, Object>> fields = cast(type.get("fields"));
		assertEquals(Set.of("uuid", "kind", "form", "type", "namespace", "assertedByName", "assertedDate"),
				Set.copyOf(fields.stream().map(f -> f.get("name")).toList()), "no release, counts or list hash");
	}

	@SuppressWarnings("unchecked")
	private static <T> T cast(Object o) {
		return (T) o;
	}
}
