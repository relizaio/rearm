/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.SupportBulkActKind;
import io.reliza.repositories.ReleaseSbomJustificationAuditRepository;
import io.reliza.repositories.SupportBulkActRepository;
import io.reliza.service.ReleaseSbomJustificationService.Overwrite;

/** FDAW-14 row 1 (REQ-1): the justification audit and the bulk act receipts are insert-only. */
class ReleaseSbomJustificationImmutabilityIntegrationTest extends ReleaseSbomJustificationTestBase {

	private Map<String, Object> auditRow(UUID uuid) {
		return jdbc.queryForMap("SELECT *, record_data::text AS record FROM rearm.release_sbom_justification_audit "
				+ "WHERE uuid = ?", uuid);
	}

	private Map<String, Object> actRow(UUID uuid) {
		return jdbc.queryForMap("SELECT *, record_data::text AS record, selector::text AS sel FROM "
				+ "rearm.support_bulk_acts WHERE uuid = ?", uuid);
	}

	@Test
	void theRepositoriesAreInsertOnlyAndTheMigrationReruns() throws Exception {
		World w = componentRelease(null);
		String key = keyOf("pkg:deb/debian/curl@7.88");
		UUID serial = headOf(w.release(), PROFILE, List.of(hashless("pkg:deb/debian/curl@7.88")));
		UUID caller = admin().getUuid();
		justificationService.set(head(serial), List.of(key), JustifiedUnknownReason.DISTRIBUTION_PUBLISHES_NO_HASH, null,
				"r", caller, null, Overwrite.REPLACE);
		UUID audit = jdbc.queryForObject("SELECT uuid FROM rearm.release_sbom_justification_audit WHERE release_sbom = ?",
				UUID.class, serial);
		UUID act = UUID.randomUUID();
		supportBulkActService.record(new SupportBulkActService.Receipt(act, org.getUuid(),
				SupportBulkActKind.HASH_JUSTIFICATION, w.release(), serial, Map.of("form", "TYPE", "type", "deb"),
				List.of(key), 1, caller, Map.of("code", "DISTRIBUTION_PUBLISHES_NO_HASH")));

		Map<String, Object> auditBefore = auditRow(audit);
		Map<String, Object> actBefore = actRow(act);
		assertEquals(1, actBefore.get("matched_count"));
		assertEquals(SupportBulkActService.listHash(List.of(key)), actBefore.get("list_hash"));

		for (Class<?> repo : List.of(ReleaseSbomJustificationAuditRepository.class, SupportBulkActRepository.class)) {
			assertFalse(CrudRepository.class.isAssignableFrom(repo), repo.getName());
			assertTrue(Repository.class.isAssignableFrom(repo), repo.getName());
			for (Method m : repo.getMethods()) {
				String n = m.getName().toLowerCase();
				assertFalse(n.contains("delete") || n.contains("update") || n.contains("remove"), m.getName());
			}
		}

		String sql = new String(new ClassPathResource("db/migration/V107__fda_workflow.sql")
				.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		jdbc.execute(sql);
		assertEquals(auditBefore, auditRow(audit), "rerunnable");
		assertEquals(actBefore, actRow(act));
	}
}
