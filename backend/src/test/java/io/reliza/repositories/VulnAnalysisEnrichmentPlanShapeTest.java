/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.ws.App;

/**
 * The batched enrichment statement keeps its shape under PostgreSQL's generic plan, the one a prepared
 * statement switches to after five executions: one probe per location through the LATERAL subquery, never
 * vuln_analysis_org_scope_scopeuuid_idx, which with the scope pairs as an OR read every org-wide analysis
 * of the org on every execution (4.7 s per 1000 locations against 180k of them).
 *
 * <p>The plan is taken against a temporary copy of rearm.vuln_analysis (same columns and indexes) holding a
 * known, analyzed content, not against the shared table: the shared table's statistics are whatever the classes
 * before this one in the same fork left (FDAW-388 T-1). Statistics analyzed while the table held two locations,
 * followed by many rows with long distinct locations, make the generic plan scan by org only through
 * vuln_analysis_org_scope_scopeuuid_idx, and the test then failed in the full suite while passing alone.
 */
@SpringBootTest(classes = {App.class})
class VulnAnalysisEnrichmentPlanShapeTest {

	@Autowired private JdbcTemplate jdbc;
	@Autowired private PlatformTransactionManager transactionManager;

	private static String positional(String sql) {
		return sql.replace(":orgScopeUuidAsString", "$6")
				.replace(":componentUuidAsString", "$5")
				.replace(":branchUuidAsString", "$4")
				.replace(":releaseUuidAsString", "$3")
				.replace(":locationsJson", "$2")
				.replace(":orgUuidAsString", "$1");
	}

	/** One analysis per row over 20 orgs, 4000 locations and the four scopes, like a production table. */
	private static final String SEED = """
			INSERT INTO va_plan_shape (record_data)
				SELECT jsonb_build_object(
					'org', '00000000-0000-0000-0000-' || lpad((i % 20)::text, 12, '0'),
					'location', 'pkg:maven/g/a' || (i % 4000) || '@1',
					'findingId', 'CVE-2026-' || i,
					'scope', (ARRAY['RELEASE', 'BRANCH', 'COMPONENT', 'ORG'])[1 + i % 4],
					'scopeUuid', 's' || (i % 50))
				FROM generate_series(1, 20000) AS i
			""";

	@Test
	void theGenericPlanProbesPerLocationAndNeverReadsAllOrgWideAnalyses() {
		String[] scopeIndexAndPlan = new TransactionTemplate(transactionManager).execute(s -> {
			jdbc.execute("CREATE TEMP TABLE va_plan_shape (LIKE rearm.vuln_analysis INCLUDING ALL) ON COMMIT DROP");
			jdbc.execute(SEED);
			jdbc.execute("ANALYZE va_plan_shape");
			String scopeIndex = jdbc.queryForObject("SELECT indexname FROM pg_indexes WHERE tablename = 'va_plan_shape'"
					+ " AND indexdef LIKE '%scopeUuid%' AND indexdef NOT LIKE '%location%'", String.class);
			jdbc.execute("SET LOCAL plan_cache_mode = force_generic_plan");
			jdbc.execute("PREPARE enrichment_plan_shape(text, text, text, text, text, text) AS "
					+ positional(VariableQueries.FIND_VULN_ANALYSIS_FOR_ENRICHMENT)
							.replace("rearm.vuln_analysis", "pg_temp.va_plan_shape"));
			try {
				List<String> lines = jdbc.queryForList("EXPLAIN (COSTS OFF) EXECUTE enrichment_plan_shape("
						+ "'00000000-0000-0000-0000-000000000001', '[\"pkg:maven/a/b@1\"]', 'r', '', '', "
						+ "'00000000-0000-0000-0000-000000000001')", String.class);
				return new String[] { scopeIndex, String.join("\n", lines) };
			} finally {
				jdbc.execute("DEALLOCATE enrichment_plan_shape");
			}
		});
		String scopeIndex = scopeIndexAndPlan[0];
		String plan = scopeIndexAndPlan[1];
		assertTrue(plan.contains("va_plan_shape"), "the plan reads the temporary copy:\n" + plan);
		assertTrue(plan.contains("Function Scan on jsonb_array_elements_text"), plan);
		assertTrue(plan.contains("Subquery Scan on va"), "the LATERAL subquery runs per location:\n" + plan);
		assertTrue(plan.lines().anyMatch(l -> l.contains("Index Cond:") && l.contains("= l.location")),
				"each location is probed through an index on org and location:\n" + plan);
		assertFalse(plan.contains(scopeIndex), "the copy of vuln_analysis_org_scope_scopeuuid_idx (" + scopeIndex
				+ ") is not used:\n" + plan);
	}
}
