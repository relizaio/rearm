/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;

/**
 * TPF-403 T-6032 and T-6036: the auto-integrate inclusion setting through the GraphQL executor, where the
 * non-null check of the two output fields is made. {@code updateBranch} stores an explicit value and keeps
 * it on a write without the field, and {@code dependencies} and {@code effectiveDependencies} answer
 * ENABLED for an entry stored without it; every row of {@code previewPattern} answers ENABLED.
 * The rig (who is asking is mocked) is {@link InputConversionGraphQlTestBase}'s.
 */
public class BranchDependencyInclusionGraphQlTest extends InputConversionGraphQlTestBase {

	private static final String UPDATE = "mutation($b: BranchInput!) { updateBranch(branch: $b) { uuid "
			+ "dependencies { uuid autoIntegrateInclusion } "
			+ "effectiveDependencies { component { uuid } status source autoIntegrateInclusion } } }";

	private static final String PREVIEW = "query($org: ID!, $p: String!) { previewPattern(orgUuid: $org, pattern: $p) "
			+ "{ component { uuid } status source autoIntegrateInclusion } }";

	private record Comp(UUID uuid, UUID branch) {}

	private Comp component(UUID org, String name) throws RelizaException {
		Component c = componentService.createComponent(name, org, ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch base = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
		return new Comp(c.getUuid(), base.getUuid());
	}

	private static Map<String, Object> entry(Comp c, String inclusion) {
		Map<String, Object> e = map("uuid", c.uuid().toString(), "branch", c.branch().toString(), "status", "TRANSIENT");
		if (null != inclusion) e.put("autoIntegrateInclusion", inclusion);
		return e;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, String> byUuid(List<Map<String, Object>> rows, boolean nestedComponent) {
		return rows.stream().collect(Collectors.toMap(
				r -> nestedComponent ? (String) ((Map<String, Object>) r.get("component")).get("uuid") : (String) r.get("uuid"),
				r -> String.valueOf(r.get("autoIntegrateInclusion"))));
	}

	@SuppressWarnings("unchecked")
	private static void assertAnswer(ExecutionResult r, Comp never, Comp excluded) {
		assertTrue(r.getErrors().isEmpty(), "no errors: " + r.getErrors());
		Map<String, Object> branch = (Map<String, Object>) ((Map<String, Object>) r.getData()).get("updateBranch");
		Map<String, String> deps = byUuid((List<Map<String, Object>>) branch.get("dependencies"), false);
		Map<String, String> effective = byUuid((List<Map<String, Object>>) branch.get("effectiveDependencies"), true);
		Map<String, String> expected = Map.of(never.uuid().toString(), "ENABLED", excluded.uuid().toString(), "DISABLED");
		assertEquals(expected, deps);
		assertEquals(expected, effective);
	}

	// T-6032
	@Test
	void updateBranchStoresAndKeepsTheSettingAndBothListsAnswerIt() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		Comp never = component(org, "inclGqlNever_" + UUID.randomUUID());
		Comp excluded = component(org, "inclGqlExcl_" + UUID.randomUUID());
		Component product = componentService.createComponent("inclGqlProduct_" + UUID.randomUUID(), org,
				ComponentType.PRODUCT, "semver", "Branch.Micro", null, WU);
		UUID fs = branchService.createBranch("fs", product.getUuid(), BranchType.FEATURE, WU).getUuid();

		ExecutionResult first = dgsQueryExecutor.execute(UPDATE, map("b", map("uuid", fs.toString(),
				"dependencies", List.of(entry(never, null), entry(excluded, "DISABLED")))));
		assertAnswer(first, never, excluded);

		ExecutionResult second = dgsQueryExecutor.execute(UPDATE, map("b", map("uuid", fs.toString(),
				"dependencies", List.of(entry(never, null), entry(excluded, null)))));
		assertAnswer(second, never, excluded);
		assertEquals(null, branchService.getBranchData(fs).orElseThrow().getDependencies().stream()
				.filter(d -> d.getUuid().equals(never.uuid())).findFirst().orElseThrow().getAutoIntegrateInclusion(),
				"the entry never set is still stored without the value");
	}

	// T-6036
	@Test
	@SuppressWarnings("unchecked")
	void everyPreviewPatternRowAnswersEnabled() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String prefix = "inclPrev" + UUID.randomUUID().toString().replace("-", "");
		component(org, prefix + "A");
		component(org, prefix + "B");

		ExecutionResult r = dgsQueryExecutor.execute(PREVIEW, map("org", org.toString(), "p", "^" + prefix + ".*"));

		assertTrue(r.getErrors().isEmpty(), "no errors: " + r.getErrors());
		List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) r.getData()).get("previewPattern");
		assertNotNull(rows);
		assertFalse(rows.isEmpty());
		assertEquals(2, rows.size());
		for (Map<String, Object> row : rows) {
			assertNotNull(row, "no null row");
			assertEquals("ENABLED", row.get("autoIntegrateInclusion"));
			assertEquals("PATTERN", row.get("source"));
		}
	}
}
