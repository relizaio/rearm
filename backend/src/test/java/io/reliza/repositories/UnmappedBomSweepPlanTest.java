/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.ResultSet;
import java.sql.Statement;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.service.DocumentKindFixtures;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;
import tools.jackson.databind.JsonNode;

/**
 * T-2142 (TPF-307): the unmapped-BOM sweep statement probes releases through the whole-row GIN
 * {@code idx_releases_record_data_gin}, never by a sequential scan, under {@code enable_seqscan = off}
 * (the rig of {@link ReleaseAnalyticsDocumentExclusionPlanTest}); and the kinds it leaves out come from
 * the enum, never from a literal in the statement. Each named parameter is bound from a map of typed
 * literals, and a name not in the map fails the test.
 */
@SpringBootTest(classes = {App.class})
class UnmappedBomSweepPlanTest {

	private static final Pattern NAMED_PARAMETER = Pattern.compile("(?<!:):([A-Za-z][A-Za-z0-9]*)");

	private static final Map<String, String> LITERALS = Map.of(
			"fromTs", "CAST(now() - interval '400 days' AS timestamptz)",
			"toTs", "CAST(now() AS timestamptz)",
			"lim", "25",
			"notScannedKinds", "'{DOCUMENT,BOARD_DOCUMENT}'");

	@Autowired private JdbcTemplate jdbc;
	@Autowired private TestInitializer testInitializer;
	@Autowired private DocumentKindFixtures fx;

	private static String bound(String query) {
		Matcher m = NAMED_PARAMETER.matcher(query);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String literal = LITERALS.get(m.group(1));
			if (null == literal) {
				fail("unmapped parameter :" + m.group(1));
			}
			m.appendReplacement(sb, Matcher.quoteReplacement(literal));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	private String plan(String query) {
		String sql = bound(query);
		assertFalse(NAMED_PARAMETER.matcher(sql.replace("::", "")).find(), sql);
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

	@Test
	void theProbeOfReleasesIsServedByTheGinIndex() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		List<UUID> components = new ArrayList<>();
		components.add(fx.documentComponent(org));
		for (int i = 0; i < 4; i++) components.add(fx.softwareComponent(org, ComponentType.COMPONENT));
		List<UUID> unmapped = new ArrayList<>();
		for (int i = 0; i < 5; i++) unmapped.add(fx.bomArtifact(org, ZonedDateTime.now().minusDays(100 + i)));
		for (int i = 0; i < 250; i++) {
			UUID release = fx.release(org, components.get(i % components.size()), ReleaseLifecycle.DRAFT);
			fx.attach(release, i < unmapped.size() ? unmapped.get(i) : UUID.randomUUID());
		}
		jdbc.execute("ANALYZE rearm.releases, rearm.artifacts, rearm.components");

		String constant = VariableQueries.FIND_UNMAPPED_BOM_ARTIFACT_UUIDS_IN_WINDOW;
		assertFalse(constant.contains("'DOCUMENT'") || constant.contains("'BOARD_DOCUMENT'"),
				"the kinds are a parameter, not a literal: " + constant);
		try {
			String plan = plan(constant);
			List<JsonNode> releases = new ArrayList<>();
			collect(Utils.OM.readTree(plan), "Relation Name", "releases", releases);
			assertFalse(releases.isEmpty(), "the statement reads releases: " + plan);
			for (JsonNode r : releases) {
				assertFalse("Seq Scan".equals(r.path("Node Type").asString()), "releases scanned sequentially: " + plan);
			}
			List<JsonNode> gin = new ArrayList<>();
			collect(Utils.OM.readTree(plan), "Index Name", "idx_releases_record_data_gin", gin);
			assertTrue(!gin.isEmpty(), "the probe names idx_releases_record_data_gin: " + plan);
		} finally {
			for (UUID artifact : unmapped) fx.map(org, artifact);
		}
	}

	/** Every plan node whose {@code key} is {@code value}. */
	private static void collect(JsonNode node, String key, String value, List<JsonNode> into) {
		if (node.isArray()) {
			for (JsonNode child : node) {
				collect(child, key, value, into);
			}
			return;
		}
		if (!node.isObject()) {
			return;
		}
		JsonNode v = node.get(key);
		if (null != v && value.equals(v.asString())) {
			into.add(node);
		}
		for (String k : List.of("Plan", "Plans")) {
			JsonNode child = node.get(k);
			if (null != child) {
				collect(child, key, value, into);
			}
		}
	}
}
