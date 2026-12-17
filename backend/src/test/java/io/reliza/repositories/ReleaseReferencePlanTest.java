/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.ws.App;
import tools.jackson.databind.JsonNode;

/**
 * Release references, the plans of the list finders (TPF-306, design 3.3 and 3.7; test T-2067): on a few hundred
 * rows, ANALYZEd, under {@code enable_seqscan = off}, each finder's statement reads {@code rearm.release_references}
 * through an index that leads with the finder's own key and has an Index Cond on it. The assertion is the property,
 * not one index name where two fit. Without the literal {@code 'ACTIVE'} in a finder, the partial indexes of the
 * target side cannot serve it.
 */
@SpringBootTest(classes = {App.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReleaseReferencePlanTest {

	private static final Pattern NAMED_PARAMETER = Pattern.compile("(?<!:):([A-Za-z][A-Za-z0-9]*)");
	private static final String TABLE = "release_references";
	private static final String RELEASES = "releases";

	@Autowired private JdbcTemplate jdbc;

	private final Map<String, String> literals = new LinkedHashMap<>();
	private final UUID org = UUID.randomUUID();

	@AfterAll
	void removeSeed() {
		jdbc.update("DELETE FROM rearm.release_references WHERE record_data->>'org' = ?", org.toString());
		jdbc.update("DELETE FROM rearm.releases WHERE record_data->>'org' = ?", org.toString());
	}

	@BeforeAll
	void seed() {
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(),"
				+ " jsonb_strip_nulls(jsonb_build_object('org', ?::text,"
				+ " 'type', CASE WHEN g % 3 = 0 THEN 'DERIVED_FROM' ELSE 'DESCRIBES' END,"
				+ " 'status', CASE WHEN g % 4 = 0 THEN 'ARCHIVED' ELSE 'ACTIVE' END,"
				+ " 'sourceRelease', gen_random_uuid()::text, 'sourceComponent', gen_random_uuid()::text,"
				+ " 'targetComponent', gen_random_uuid()::text,"
				+ " 'targetRelease', CASE WHEN g % 2 = 0 THEN gen_random_uuid()::text END,"
				+ " 'targetRange', CASE WHEN g % 2 = 1 THEN 'vers:semver/>=' || g || '.0.0' END))"
				+ " FROM generate_series(1, 400) g", org.toString());
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(),"
				+ " jsonb_strip_nulls(jsonb_build_object('org', ?::text,"
				+ " 'type', 'DESCRIBES',"
				+ " 'status', CASE WHEN g % 4 = 0 THEN 'ARCHIVED' ELSE 'ACTIVE' END,"
				+ " 'sourceBranch', gen_random_uuid()::text, 'minLifecycle', 'ASSEMBLED',"
				+ " 'sourceComponent', gen_random_uuid()::text, 'targetComponent', gen_random_uuid()::text,"
				+ " 'targetRelease', gen_random_uuid()::text))"
				+ " FROM generate_series(1, 400) g", org.toString());
		jdbc.update("INSERT INTO rearm.releases (uuid, record_data) SELECT gen_random_uuid(),"
				+ " jsonb_build_object('org', ?::text, 'component', gen_random_uuid()::text, 'version', g::text,"
				+ " 'lifecycle', 'ASSEMBLED', 'branch', (g % 40)::text || '-' || ?::text)"
				+ " FROM generate_series(1, 2000) g", org.toString(), org.toString());
		jdbc.execute("ANALYZE rearm.release_references");
		jdbc.execute("ANALYZE rearm.releases");
		literals.put("sourceBranch", "'" + UUID.randomUUID() + "'");
		literals.put("branches", "'" + UUID.randomUUID() + "," + UUID.randomUUID() + "'");
		literals.put("lifecycles", "'DRAFT,ASSEMBLED'");
		literals.put("org", "'" + org + "'");
		literals.put("sourceRelease", "'" + UUID.randomUUID() + "'");
		literals.put("targetRelease", "'" + UUID.randomUUID() + "'");
		literals.put("targetComponent", "'" + UUID.randomUUID() + "'");
		literals.put("status", "'ACTIVE'");
		literals.put("type", "'DESCRIBES'");
		literals.put("limit", "50");
		literals.put("offset", "0");
		literals.put("targetComponents", "ARRAY['" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "']");
		literals.put("sourceComponents", "ARRAY['" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "']");
	}

	private String bound(String query) {
		Matcher m = NAMED_PARAMETER.matcher(query);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String literal = literals.get(m.group(1));
			if (null == literal) fail("unmapped parameter :" + m.group(1));
			m.appendReplacement(sb, Matcher.quoteReplacement(literal));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	private JsonNode plan(String query) {
		String sql = bound(query);
		String json = jdbc.execute((ConnectionCallback<String>) con -> {
			try (Statement st = con.createStatement()) {
				st.execute("SET enable_seqscan = off");
				try (ResultSet rs = st.executeQuery("EXPLAIN (FORMAT JSON) " + sql)) {
					rs.next();
					return rs.getString(1);
				} finally {
					st.execute("RESET enable_seqscan");
				}
			}
		});
		return Utils.OM.readTree(json);
	}

	/** Every node that reads an index of the table: its index name and its Index Cond. */
	private static void indexReads(JsonNode node, boolean underTable, List<JsonNode> into) {
		indexReads(TABLE, node, underTable, into);
	}

	private static void indexReads(String relation, JsonNode node, boolean underTable, List<JsonNode> into) {
		if (node.isArray()) {
			for (JsonNode child : node) indexReads(relation, child, underTable, into);
			return;
		}
		if (!node.isObject()) return;
		boolean table = underTable || relation.equals(node.path("Relation Name").asString());
		if (table && node.has("Index Name")) into.add(node);
		if (node.has("Plan")) indexReads(relation, node.get("Plan"), table, into);
		if (node.has("Plans")) indexReads(relation, node.get("Plans"), table, into);
	}

	/** The definition of an index of the table, as Postgres prints it. */
	private String definition(String index) {
		return definition(TABLE, index);
	}

	private String definition(String table, String index) {
		return jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = 'rearm' AND tablename = ?"
				+ " AND indexname = ?", String.class, table, index);
	}

	private void readsAnIndexLeadingWith(String name, String query, String key) {
		readsAnIndexLeadingWith(TABLE, name, query, key);
	}

	private void readsAnIndexLeadingWith(String table, String name, String query, String key) {
		JsonNode plan = plan(query);
		List<JsonNode> reads = new ArrayList<>();
		indexReads(table, plan, false, reads);
		assertFalse(reads.isEmpty(), name + " reads no index of the table: " + plan);
		boolean found = false;
		for (JsonNode r : reads) {
			String index = r.path("Index Name").asString();
			String def = definition(table, index);
			String columns = def.substring(def.indexOf('(') + 1);
			boolean leads = columns.startsWith("((record_data ->> '" + key + "'::text))");
			boolean cond = r.path("Index Cond").asString().contains("'" + key + "'::text");
			if (leads && cond) found = true;
		}
		assertTrue(found, name + " has no Index Cond on an index leading with " + key + ": " + plan);
		assertFalse(plan.toString().contains("\"Seq Scan\""), name + " scans sequentially: " + plan);
	}

	@Test
	void t4535_theBranchFindersAreServedByAnIndexThatLeadsWithTheSourceBranch() {
		readsAnIndexLeadingWith("findBySourceBranch", VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH,
				"sourceBranch");
		readsAnIndexLeadingWith("findBySourceBranchAmongTargets",
				VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_BRANCH_AMONG_TARGETS, "sourceBranch");
	}

	@Test
	void t4535_theBatchStatementReadsTheReleasesThroughAnIndexOnTheirBranch() {
		readsAnIndexLeadingWith(RELEASES, "findNewestReleaseMarksPerBranchAndLifecycle",
				VariableQueries.FIND_NEWEST_RELEASE_MARKS_PER_BRANCH_AND_LIFECYCLE, "branch");
	}

	@Test
	void t2067_eachListFinderIsServedByAnIndexThatLeadsWithItsKey() {
		readsAnIndexLeadingWith("findBySource", VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE, "sourceRelease");
		readsAnIndexLeadingWith("findBySourceAmongTargets", VariableQueries.FIND_RELEASE_REFERENCES_BY_SOURCE_AMONG_TARGETS,
				"sourceRelease");
		readsAnIndexLeadingWith("findLivePinsOfTarget", VariableQueries.FIND_LIVE_RELEASE_REFERENCE_PINS_OF_TARGET,
				"targetRelease");
		readsAnIndexLeadingWith("findLiveRangesOfTargetComponent",
				VariableQueries.FIND_LIVE_RELEASE_REFERENCE_RANGES_OF_TARGET_COMPONENT, "targetComponent");
		readsAnIndexLeadingWith("findLiveOfTargetComponent",
				VariableQueries.FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT, "targetComponent");
		readsAnIndexLeadingWith("findLiveOfTargetComponentAmongSources",
				VariableQueries.FIND_LIVE_RELEASE_REFERENCES_OF_TARGET_COMPONENT_AMONG_SOURCES, "targetComponent");
	}
}
