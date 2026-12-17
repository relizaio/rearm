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

	@Test
	void theGenericPlanProbesPerLocationAndNeverReadsAllOrgWideAnalyses() {
		String plan = new TransactionTemplate(transactionManager).execute(s -> {
			jdbc.execute("SET LOCAL plan_cache_mode = force_generic_plan");
			jdbc.execute("PREPARE enrichment_plan_shape(text, text, text, text, text, text) AS "
					+ positional(VariableQueries.FIND_VULN_ANALYSIS_FOR_ENRICHMENT));
			try {
				List<String> lines = jdbc.queryForList("EXPLAIN (COSTS OFF) EXECUTE enrichment_plan_shape("
						+ "'00000000-0000-0000-0000-000000000001', '[\"pkg:maven/a/b@1\"]', 'r', '', '', "
						+ "'00000000-0000-0000-0000-000000000001')", String.class);
				return String.join("\n", lines);
			} finally {
				jdbc.execute("DEALLOCATE enrichment_plan_shape");
			}
		});
		assertTrue(plan.contains("Function Scan on jsonb_array_elements_text"), plan);
		assertTrue(plan.contains("Subquery Scan on va"), "the LATERAL subquery runs per location:\n" + plan);
		assertFalse(plan.contains("vuln_analysis_org_scope_scopeuuid_idx"), plan);
	}
}
