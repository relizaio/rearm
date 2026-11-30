/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;

import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponent;

/**
 * FDAW-20 row 1 (REQ-1): V119 adds the rule table and the audit's provenance; every existing audit row, and
 * every row a pre-V119 writer inserts, reads MANUAL; the audit stays insert-only; the file reruns as a no-op.
 */
class SbomOverlayRulesV119MigrationTest extends SbomComponentOverlayTestBase {

	private static final String MIGRATION = "db/migration/V119__sbom_overlay_rules.sql";
	private static final String ROW = "SELECT *, record_data::text AS d FROM rearm.sbom_component_overlay_audit WHERE uuid = ?";
	private static final String RULE = "INSERT INTO rearm.sbom_overlay_rules (org, name, field, status, matcher, value_spec)"
			+ " VALUES (?, ?, 'SUPPLIER', 'ACTIVE', CAST(? AS jsonb), '{\"supplier\":\"Acme\"}'::jsonb)";

	private void rerun() throws Exception {
		jdbc.execute(new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8));
	}

	/** An audit row as a pre-V119 writer inserts it: every NOT NULL column without a default, and nothing else. */
	private UUID preV119Row(String key) {
		jdbc.update("INSERT INTO rearm.sbom_component_overlay_audit (overlay, org, canonical_purl, kind, revision,"
				+ " record_data) VALUES (gen_random_uuid(), ?, ?, 'COMPONENT', 1, '{}'::jsonb)", org.getUuid(), key);
		return auditOf(key).get(0).getUuid();
	}

	private String provenanceOf(UUID row) {
		return jdbc.queryForObject("SELECT provenance FROM rearm.sbom_component_overlay_audit WHERE uuid = ?",
				String.class, row);
	}

	@Test
	void anAuditRowWrittenThroughTheServiceReadsManualAndIsUnchangedByASecondRun() throws Exception {
		SbomComponent sc = components(org, null, List.of("pkg:npm/v118-" + random() + "@1"), false).get(0);
		overlayService.setComponentOverlay(sc.getUuid(), supplier("Acme"), "first", random());
		UUID row = auditOf(sc.getCanonicalPurl()).get(0).getUuid();
		assertEquals("MANUAL", provenanceOf(row));
		Map<String, Object> before = jdbc.queryForMap(ROW, row);
		rerun();
		assertEquals(before, jdbc.queryForMap(ROW, row));
	}

	@Test
	void theDefaultOfTheNewColumnIsManualForARowAPreV119WriterInserts() throws Exception {
		String key = "pkg:npm/pre-v118-" + random() + "@1";
		UUID row = preV119Row(key);
		assertEquals("MANUAL", provenanceOf(row));
		assertEquals(OverlayProvenance.MANUAL, auditOf(key).get(0).getProvenance());
		rerun();
		String second = "pkg:npm/pre-v118-" + random() + "@1";
		UUID after = preV119Row(second);
		assertEquals("MANUAL", provenanceOf(after));
		assertEquals(OverlayProvenance.MANUAL, auditOf(second).get(0).getProvenance());
		assertEquals("MANUAL", provenanceOf(row));
	}

	@Test
	void theV117TriggerStillRefusesAnUpdateOfTheNewColumnAndADelete() throws Exception {
		UUID row = preV119Row("pkg:npm/trigger-" + random() + "@1");
		DataIntegrityViolationException update = assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("UPDATE rearm.sbom_component_overlay_audit SET provenance = 'RULE' WHERE uuid = ?", row));
		assertTrue(update.getMessage().contains("sbom_component_overlay_audit is immutable: update of " + row
				+ " refused"), update.getMessage());
		DataIntegrityViolationException delete = assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("DELETE FROM rearm.sbom_component_overlay_audit WHERE uuid = ?", row));
		assertTrue(delete.getMessage().contains("sbom_component_overlay_audit is immutable: delete of " + row
				+ " refused"), delete.getMessage());
		assertEquals("MANUAL", provenanceOf(row));
	}

	@Test
	void aSecondRunCreatesEachObjectOnce() throws Exception {
		rerun();
		assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'rearm'"
				+ " AND table_name = 'sbom_overlay_rules'", Long.class));
		for (String index : List.of("sbom_overlay_rules_org_status", "sbom_component_overlays_org_provenance")) {
			assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE schemaname = 'rearm'"
					+ " AND indexname = ?", Long.class, index), index);
		}
		assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema = 'rearm'"
				+ " AND table_name = 'sbom_component_overlay_audit' AND column_name = 'provenance'", Long.class));
	}

	@Test
	void aRuleNameIsUniquePerOrganization() throws Exception {
		String name = "rule-" + random();
		String matcher = "{\"form\":\"TYPE\",\"type\":\"npm\"}";
		jdbc.update(RULE, org.getUuid(), name, matcher);
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update(RULE, org.getUuid(), name, matcher));
		assertTrue(e.getMessage().contains("sbom_overlay_rules_name"), e.getMessage());
		jdbc.update(RULE, testInitializer.obtainOrganization().getUuid(), name, matcher);
		assertEquals(1, count("sbom_overlay_rules", "org = ? AND name = ?", org.getUuid(), name));
	}

	@Test
	void aMatcherThatIsNotAnObjectIsRefusedByTheCheck() throws Exception {
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update(RULE, org.getUuid(), "rule-" + random(), "[]"));
		assertTrue(e.getMessage().contains("sbom_overlay_rules_matcher_object"), e.getMessage());
	}
}
