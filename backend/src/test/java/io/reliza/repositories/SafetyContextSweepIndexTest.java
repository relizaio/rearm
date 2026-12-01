/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.ws.App;

/**
 * SAFE-3 REQ-315: the partial index of the safety recheck sweep (migration "safety context sbom
 * pending idx", asserted by description and index name, never by number) indexes the release uuid
 * of PENDING SBOM_PENDING proposals only, and the sweep's query ({@link
 * VariableQueries#FIND_RELEASES_WITH_SBOM_PENDING}, EXPLAINed from the constant itself) is planned on
 * it: a partial index is usable only when the query's WHERE implies the index predicate.
 */
@SpringBootTest(classes = {App.class})
class SafetyContextSweepIndexTest {

	private static final String INDEX = "safety_context_proposals_sbom_pending_idx";

	@Autowired private JdbcTemplate jdbc;

	@Test
	void theMigrationAppliedOnceAndTheIndexIsPartialOnPendingSbomPending() {
		List<Map<String, Object>> applied = jdbc.queryForList("SELECT version, success FROM public.flyway_schema_history"
				+ " WHERE description = 'safety context sbom pending idx'");
		assertEquals(1, applied.size(), applied.toString());
		assertEquals(Boolean.TRUE, applied.get(0).get("success"), applied.toString());

		List<String> defs = jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = 'rearm'"
				+ " AND tablename = 'safety_context_proposals' AND indexname = ?", String.class, INDEX);
		assertEquals(1, defs.size(), defs.toString());
		String def = defs.get(0);
		assertTrue(def.contains("((record_data ->> 'releaseUuid'::text))"), def);

		String predicate = jdbc.queryForObject("SELECT pg_get_expr(i.indpred, i.indrelid) FROM pg_index i"
				+ " WHERE i.indexrelid = cast(? as regclass)", String.class, "rearm." + INDEX);
		assertEquals("(((record_data ->> 'status'::text) = 'PENDING'::text)"
				+ " AND ((record_data ->> 'matchStatus'::text) = 'SBOM_PENDING'::text))", predicate);
	}

	@Test
	void theSweepQueryIsPlannedOnThePartialIndex() {
		String query = VariableQueries.FIND_RELEASES_WITH_SBOM_PENDING;
		assertTrue(query.contains(":cursor") && query.contains(":limit"), query);
		String sql = query.replace(":cursor", "''").replace(":limit", "20");
		assertFalse(sql.replace("::", "").matches("(?s).*:[A-Za-z].*"), sql);
		String plan = jdbc.execute((ConnectionCallback<String>) con -> {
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
		assertTrue(plan.contains(INDEX), plan);
	}
}
