/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Method;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomComponentPage;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.repositories.SupportGapRepository;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-22 row 19 (3.3 item 7, 3.3a, REQ-426; tester run 1 T-1): every gap statement reads
 * {@code rearm.sbom_components} once per execution, under a custom and under a generic plan, on the ReARM Pro and
 * GlucoView shapes of row 9 after ANALYZE. Run 1 found the gap page and count re-running the whole gap body per
 * component under a generic plan (loops 2,116, about 39 s a statement). The statement is the repository's own
 * {@code @Query} text with its named parameters rewritten to {@code $1..$n} (the five collection parameters inlined
 * as literal lists), PREPAREd once and EXPLAINed under {@code plan_cache_mode} {@code force_custom_plan} and
 * {@code force_generic_plan}, so the result does not depend on when the plan cache would switch.
 */
class SupportGapPlanShapeIntegrationTest extends SupportGapTestBase {

	private static final Pattern NAMED_PARAMETER = Pattern.compile("(?<!:):([A-Za-z][A-Za-z0-9]*)");
	private static final List<String> PLAN_MODES = List.of("force_custom_plan", "force_generic_plan");
	/** CI headroom over the design's 100 ms (3.3 item 7); run 1's failure was 39,000 ms. */
	private static final double BOUND_MS = 2000;

	private static String sqlList(Enum<?>[] values) {
		return Arrays.stream(values).map(v -> "'" + v.name() + "'").collect(Collectors.joining(", "));
	}

	private static String literal(Object v) {
		if (null == v) return "NULL";
		if (v instanceof Integer) return v.toString();
		return "'" + v.toString().replace("'", "''") + "'";
	}

	/** The {@code @Query} text of a repository method, as Spring Data sends it. */
	static String queryOf(String method) {
		for (Method m : SupportGapRepository.class.getMethods()) {
			if (m.getName().equals(method)) return m.getAnnotation(Query.class).value();
		}
		throw new IllegalStateException("no repository method " + method);
	}

	/** The arguments of one statement, by parameter name; the collections are inlined, not bound. */
	private Map<String, Object> arguments(SupportGapFilter gap) {
		SupportGapService.PageArgs g = SupportGapService.PageArgs.of(gap);
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("orgUuidAsString", org.getUuid().toString());
		a.put("componentUuids", ids.stream().map(UUID::toString).collect(Collectors.joining(",")));
		a.put("fact", g.fact());
		a.put("searchLike", null);
		a.put("attestation", SupportAttestationFilter.CODE_ALL);
		a.put("gapFact", g.fact());
		a.put("gapKind", g.kind());
		a.put("gapRule", g.rule());
		a.put("gapRuleVersion", g.ruleVersion());
		a.put("gapBulkAct", g.bulkAct());
		a.put("gapBasis", g.basis());
		a.put("gapReason", g.reason());
		a.put("gapForm", g.form());
		a.put("gapType", g.type());
		a.put("gapNamespaceKey", g.namespaceKey());
		a.put("afterPurl", null);
		a.put("afterUuid", null);
		a.put("lim", 51);
		return a;
	}

	private static final Map<String, String> COLLECTIONS = Map.of(
			"validLevels", sqlList(LevelOfSupport.values()),
			"validParties", sqlList(SupportParty.values()),
			"validStates", sqlList(SupportState.values()),
			"validSources", sqlList(SupportSource.values()),
			"validMilestoneTypes", sqlList(SupportMilestoneType.values()));

	/** One plan of a statement: the summed loops over {@code sbom_components} and the execution time. */
	record Measured(String statement, String mode, long loops, double ms) { }

	private static long loopsOn(JsonNode node, String relation) {
		long sum = 0;
		if (node.isArray()) {
			for (JsonNode child : node) sum += loopsOn(child, relation);
			return sum;
		}
		if (!node.isObject()) return 0;
		if (relation.equals(node.path("Relation Name").asString())) sum += node.path("Actual Loops").asLong();
		if (node.has("Plan")) sum += loopsOn(node.get("Plan"), relation);
		if (node.has("Plans")) sum += loopsOn(node.get("Plans"), relation);
		return sum;
	}

	/** PREPAREs the method's statement once and EXPLAIN ANALYZEs one EXECUTE under each plan mode. */
	private List<Measured> measure(String method, Map<String, Object> args) {
		String query = queryOf(method);
		Map<String, Integer> numbers = new LinkedHashMap<>();
		Matcher m = NAMED_PARAMETER.matcher(query);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String name = m.group(1);
			String replacement;
			if (COLLECTIONS.containsKey(name)) {
				replacement = COLLECTIONS.get(name);
			} else {
				if (!args.containsKey(name)) fail("unmapped parameter :" + name + " in " + method);
				replacement = "$" + numbers.computeIfAbsent(name, k -> numbers.size() + 1);
			}
			m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
		}
		m.appendTail(sb);
		String values = numbers.keySet().stream().map(k -> literal(args.get(k))).collect(Collectors.joining(", "));
		return jdbc.execute((ConnectionCallback<List<Measured>>) con -> {
			List<Measured> out = new ArrayList<>();
			try (Statement st = con.createStatement()) {
				st.execute("PREPARE gap_plan_shape AS " + sb);
				try {
					for (String mode : PLAN_MODES) {
						st.execute("SET plan_cache_mode = " + mode);
						try (ResultSet rs = st.executeQuery(
								"EXPLAIN (ANALYZE, FORMAT JSON) EXECUTE gap_plan_shape(" + values + ")")) {
							rs.next();
							JsonNode root = Utils.OM.readTree(rs.getString(1)).get(0);
							out.add(new Measured(method, mode, loopsOn(root.get("Plan"), "sbom_components"),
									root.path("Execution Time").asDouble()));
						}
					}
				} finally {
					st.execute("RESET plan_cache_mode");
					st.execute("DEALLOCATE gap_plan_shape");
				}
			}
			return out;
		});
	}

	private void analyze() {
		jdbc.execute("ANALYZE rearm.sbom_components");
		jdbc.execute("ANALYZE rearm.sbom_component_support");
		jdbc.execute("ANALYZE rearm.sbom_component_overlays");
	}

	/** Every statement under each plan mode, for one gap filter (groupsOf: once per fact). */
	private List<Measured> plans(SupportGapFilter gap, List<String> methods) {
		List<Measured> all = new ArrayList<>();
		for (String method : methods) {
			if ("groupsOf".equals(method)) {
				for (SupportGapFact f : SupportGapFact.values()) {
					Map<String, Object> args = arguments(gap);
					args.put("fact", f.name());
					all.addAll(measure(method, args));
				}
			} else {
				all.addAll(measure(method, arguments(gap)));
			}
		}
		return all;
	}

	/** (a) one read of the release per execution and (b) the time bound, for every plan measured. */
	private static void assertOneScanWithinBound(List<Measured> all) {
		System.out.println("FDAW-22 row 19 plans: " + all);
		for (Measured r : all) {
			assertEquals(1, r.loops(), "sbom_components read more than once: " + r);
			assertTrue(r.ms() <= BOUND_MS, "over " + BOUND_MS + " ms: " + r);
		}
	}

	/** The release's component ids, as the service resolves them; what {@code :componentUuids} joins. */
	private List<UUID> ids = List.of();

	private UUID releaseOfShape(List<SupportGapShapeFixtureIntegrationTest.TypeShape> shape) throws Exception {
		UUID release = newRelease();
		ids = List.copyOf(releaseOf(release, SupportGapShapeFixtureIntegrationTest.keysOf(shape)
				.toArray(String[]::new)).values());
		return release;
	}

	@Test
	void theReArmProShapeReadsTheReleaseOnceUnderEitherPlan() throws Exception {
		UUID release = releaseOfShape(SupportGapShapeFixtureIntegrationTest.rearmPro());
		// Run 1's state: one npm TYPE support rule drained, one bulk support act over 320 maven components.
		SbomOverlayRule rule = supportRule("npm community", typeMatcher("npm"),
				level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(rule);
		UUID act = act(SupportBulkActKind.LEVEL_OF_SUPPORT, Map.of("form", "TYPE", "type", "maven"), random());
		List<Map<String, Object>> maven = jdbc.queryForList("SELECT sc.uuid, sc.canonical_purl"
				+ " FROM rearm.sbom_components sc WHERE sc.org = ? AND sc.canonical_purl LIKE 'pkg:maven/%'"
				+ " ORDER BY sc.canonical_purl LIMIT 320", org.getUuid());
		for (Map<String, Object> r : maven) row((UUID) r.get("uuid"), (String) r.get("canonical_purl"),
				manualLevel(act));
		analyze();
		SupportGapFilter gap = filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE",
				"type", "maven");
		List<Measured> all = plans(gap,
				List.of("groupsOf", "countReleaseComponentGapPage", "findReleaseComponentGapPage"));
		// Run 1's measured filter: MISSING TYPE npm, which the drained rule has emptied. An empty group is the
		// worst case for a per-row re-run: no member ends the inner search early (run 1: 39 s under a generic plan).
		all.addAll(plans(filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"),
				List.of("countReleaseComponentGapPage", "findReleaseComponentGapPage")));
		// The largest group of the shape: END_OF_SUPPORT MISSING TYPE npm, 768 members.
		all.addAll(plans(filter("fact", "END_OF_SUPPORT", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"),
				List.of("countReleaseComponentGapPage", "findReleaseComponentGapPage")));

		// The service path, one connection, pgjdbc's default prepareThreshold: twelve calls, each bounded, each
		// the same answer, whenever the cache settles on a generic plan.
		List<Long> times = new ArrayList<>();
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			SbomComponentPage first = null;
			for (int i = 0; i < 12; i++) {
				long t0 = System.nanoTime();
				SbomComponentPage p;
				try {
					p = sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
							SupportAttestationFilter.ALL, null, 50, null, gap);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
				long ms = (System.nanoTime() - t0) / 1_000_000;
				times.add(ms);
				assertTrue(ms <= BOUND_MS, "service call " + (i + 1) + " took " + ms + " ms: " + times);
				assertEquals(427, p.totalCount(), "747 maven less the 320 the act filled");
				if (null == first) first = p;
				assertEquals(first.componentUuids(), p.componentUuids());
			}
		});
		System.out.println("FDAW-22 row 19 service calls (ms): " + times);
		assertOneScanWithinBound(all);
	}

	@Test
	void theGlucoViewShapeReadsTheReleaseOnceUnderEitherPlan() throws Exception {
		UUID release = releaseOfShape(SupportGapShapeFixtureIntegrationTest.glucoView());
		analyze();
		SupportGapFilter gap = filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE",
				"type", "npm");
		assertOneScanWithinBound(plans(gap, List.of("countReleaseComponentGapPage", "findReleaseComponentGapPage")));
	}
}
