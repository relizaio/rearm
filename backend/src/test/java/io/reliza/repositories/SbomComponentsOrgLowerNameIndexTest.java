/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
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
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.model.SbomComponent;
import io.reliza.ws.App;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-348 (architecture round 4, tests (e) to (g) and (j); FDAW-350 built in the same V116 file): the partial index
 * sbom_components_org_lower_name_idx exists as designed, the canonical re-link's folded-name probe
 * ({@link SbomComponentRepository#findMappedCandidatesByOrgFoldedNameVersion}) takes it under
 * {@code enable_seqscan = off}, the repository query keeps the expression and the length condition the index spells,
 * and a name over the 512-byte bound is stored with the index in place and not offered (threat model round 3). The plan
 * check EXPLAINs the reflected query itself with quoted values (the {@code OrgTotalsIndexTest} idiom), so the test
 * follows the query text.
 */
@SpringBootTest(classes = {App.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SbomComponentsOrgLowerNameIndexTest {

	private static final String INDEX = "sbom_components_org_lower_name_idx";
	private static final Pattern NAMED_PARAMETER = Pattern.compile(":([A-Za-z][A-Za-z0-9]*)");
	private static final SecureRandom RANDOM = new SecureRandom();

	@Autowired private JdbcTemplate jdbc;
	@Autowired private SbomComponentRepository sbomComponentRepository;

	private final UUID org = UUID.randomUUID();
	private final UUID longNamesOrg = UUID.randomUUID();
	private final List<UUID> otherOrgs = new ArrayList<>();

	@BeforeAll
	void seed() {
		for (int i = 0; i < 20; i++) {
			UUID other = UUID.randomUUID();
			otherOrgs.add(other);
			seedComponents(other, 20);
		}
		seedComponents(org, 100);
		jdbc.execute("ANALYZE rearm.sbom_components");
		jdbc.execute("ANALYZE rearm.artifact_sbom_components");
	}

	/**
	 * {@code names} names of five versions each, every row mapped by one artifact_sbom_components row; the first half
	 * of the names start with an upper-case letter.
	 */
	private void seedComponents(UUID ofOrg, int names) {
		jdbc.update("INSERT INTO rearm.sbom_components (org, canonical_purl, record_data)"
				+ " SELECT ?::uuid, 'pkg:npm/fdaw350-' || n || '@' || v || '.0.0',"
				+ " jsonb_build_object('name', CASE WHEN n < ? / 2 THEN 'Fdaw350-' ELSE 'fdaw350-' END || n,"
				+ " 'version', v || '.0.0')"
				+ " FROM generate_series(0, ? - 1) n, generate_series(1, 5) v", ofOrg.toString(), names, names);
		map(ofOrg);
	}

	private void map(UUID ofOrg) {
		jdbc.update("INSERT INTO rearm.artifact_sbom_components (org, canonical_artifact_uuid, sbom_component_uuid,"
				+ " exact_purl) SELECT sc.org, gen_random_uuid(), sc.uuid, sc.canonical_purl FROM rearm.sbom_components sc"
				+ " WHERE sc.org = ?::uuid AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components a"
				+ " WHERE a.sbom_component_uuid = sc.uuid)", ofOrg.toString());
	}

	@AfterAll
	void removeSeed() {
		List<UUID> all = new ArrayList<>(otherOrgs);
		all.add(org);
		all.add(longNamesOrg);
		for (UUID o : all) {
			jdbc.update("DELETE FROM rearm.artifact_sbom_components WHERE org = ?::uuid", o.toString());
			jdbc.update("DELETE FROM rearm.sbom_components WHERE org = ?::uuid", o.toString());
		}
	}

	private static String repositoryQuery() throws Exception {
		return SbomComponentRepository.class.getMethod("findMappedCandidatesByOrgFoldedNameVersion", UUID.class,
				String.class, String.class).getAnnotation(Query.class).value();
	}

	/** (e) */
	@Test
	void theIndexIsAValidBoundedBtreeOnOrgThenFoldedName() {
		List<String> defs = jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = 'rearm'"
				+ " AND tablename = 'sbom_components' AND indexname = ?", String.class, INDEX);
		assertEquals(1, defs.size(), defs.toString());
		String def = defs.get(0);
		int key = def.indexOf("USING btree (org, lower((record_data ->> 'name'::text)))");
		assertTrue(key >= 0, def);
		assertTrue(def.indexOf("WHERE (octet_length((record_data ->> 'name'::text)) <= 512)") > key, def);
		assertFalse(def.contains("UNIQUE"), def);
		assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT i.indisvalid FROM pg_index i"
				+ " WHERE i.indexrelid = 'rearm.sbom_components_org_lower_name_idx'::regclass", Boolean.class));
	}

	/** (f) */
	@Test
	void theFoldedNameProbeTakesTheIndex() throws Exception {
		String sql = bound(repositoryQuery(), Map.of("org", org.toString(), "name", "FDAW350-42", "version", "3.0.0"));
		String plan = plan(sql);
		List<JsonNode> all = nodes(plan);
		boolean folded = all.stream().anyMatch(n -> INDEX.equals(text(n, "Index Name"))
				&& ("Index Scan".equals(text(n, "Node Type")) || "Bitmap Index Scan".equals(text(n, "Node Type")))
				&& text(n, "Index Cond").contains("org") && text(n, "Index Cond").contains("lower"));
		assertTrue(folded, INDEX + " with an Index Cond on org and lower missing from " + plan);
		assertFalse(all.stream().anyMatch(n -> "Seq Scan".equals(text(n, "Node Type"))
				&& "sbom_components".equals(text(n, "Relation Name"))), plan);
		List<String> purls = jdbc.queryForList(sql).stream().map(r -> (String) r.get("canonical_purl")).toList();
		assertEquals(List.of("pkg:npm/fdaw350-42@3.0.0"), purls);
	}

	/** (g) */
	@Test
	void theRepositoryQueryKeepsTheIndexedExpression() throws Exception {
		String query = repositoryQuery().strip().replaceAll("\\s+", " ");
		assertTrue(query.contains("lower(sc.record_data->>'name') = lower(:name)"), query);
		assertTrue(query.contains("octet_length(sc.record_data->>'name') <= 512"), query);
		assertTrue(query.contains("sc.org = :org"), query);
	}

	/** (j) */
	@Test
	void aNameOverTheBoundIsStoredAndNotOffered() {
		Map<Integer, String> names = new java.util.LinkedHashMap<>();
		for (int length : List.of(512, 513, 2685)) {
			String name = randomId(length);
			assertEquals(length, name.length());
			names.put(length, name);
			assertEquals(1, jdbc.update("INSERT INTO rearm.sbom_components (org, canonical_purl, record_data)"
					+ " VALUES (?::uuid, ?, jsonb_build_object('name', ?::text, 'version', '1'))",
					longNamesOrg.toString(), "pkg:npm/fdaw348-long-" + length + "@1", name));
		}
		map(longNamesOrg);
		List<SbomComponent> fits = sbomComponentRepository.findMappedCandidatesByOrgFoldedNameVersion(longNamesOrg,
				names.get(512).toUpperCase(Locale.ROOT), "1");
		assertEquals(List.of("pkg:npm/fdaw348-long-512@1"), fits.stream().map(SbomComponent::getCanonicalPurl).toList());
		for (int length : List.of(513, 2685)) {
			assertEquals(List.of(), sbomComponentRepository.findMappedCandidatesByOrgFoldedNameVersion(longNamesOrg,
					names.get(length).toUpperCase(Locale.ROOT), "1"), length + " bytes");
		}
	}

	/** Random mixed-case ASCII of exactly {@code length} characters (the MetricsVulnerabilityTestBase idiom). */
	private static String randomId(int length) {
		byte[] bytes = new byte[length];
		RANDOM.nextBytes(bytes);
		return Base64.getEncoder().withoutPadding().encodeToString(bytes).substring(0, length);
	}

	/** {@code query} with each named parameter replaced by its quoted value. */
	private static String bound(String query, Map<String, String> values) {
		Matcher m = NAMED_PARAMETER.matcher(query);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String value = values.get(m.group(1));
			assertNotNull(value, m.group(1) + " has no value");
			m.appendReplacement(sb, Matcher.quoteReplacement("'" + value.replace("'", "''") + "'"));
		}
		m.appendTail(sb);
		String sql = sb.toString();
		assertFalse(NAMED_PARAMETER.matcher(sql.replace("::", "")).find(), sql);
		return sql;
	}

	private String plan(String sql) {
		return jdbc.execute((ConnectionCallback<String>) con -> {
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
	}

	/** Every node of the plan, children included. */
	private static void collectNodes(JsonNode node, List<JsonNode> into) {
		if (node.isArray()) {
			for (JsonNode child : node) {
				collectNodes(child, into);
			}
			return;
		}
		if (!node.isObject()) {
			return;
		}
		if (null != node.get("Node Type")) {
			into.add(node);
		}
		for (String key : List.of("Plan", "Plans")) {
			JsonNode child = node.get(key);
			if (null != child) {
				collectNodes(child, into);
			}
		}
	}

	private static List<JsonNode> nodes(String plan) {
		List<JsonNode> all = new ArrayList<>();
		collectNodes(Utils.OM.readTree(plan), all);
		return all;
	}

	private static String text(JsonNode node, String field) {
		JsonNode v = node.get(field);
		return null == v ? "" : v.asString();
	}
}
