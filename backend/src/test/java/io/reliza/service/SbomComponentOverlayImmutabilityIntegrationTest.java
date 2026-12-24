/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

import io.reliza.model.SbomComponent;
import io.reliza.repositories.SbomComponentOverlayAuditRepository;

/** FDAW-15 row 1 (REQ-1): the overlay audit repository is insert-only, and the overlay key is unique. */
class SbomComponentOverlayImmutabilityIntegrationTest extends SbomComponentOverlayTestBase {

	private static final String MIGRATION = "db/migration/V107__fda_workflow.sql";
	private static final String ROW = "SELECT *, record_data::text AS d FROM rearm.sbom_component_overlay_audit WHERE uuid = ?";

	private UUID auditRow() throws Exception {
		SbomComponent sc = components(org, null, List.of("pkg:npm/immutable-" + random() + "@1"), false).get(0);
		overlayService.setComponentOverlay(sc.getUuid(), supplier("Acme"), "first", admin().getUuid());
		return auditOf(sc.getCanonicalPurl()).get(0).getUuid();
	}

	@Test
	void theAuditRepositoryOffersNoUpdateAndNoDelete() throws Exception {
		assertTrue(Repository.class.isAssignableFrom(SbomComponentOverlayAuditRepository.class));
		assertFalse(CrudRepository.class.isAssignableFrom(SbomComponentOverlayAuditRepository.class));
		// FDAW-399: findByOrgAndCanonicalPurlInAndAssertedDateBetween, a read of the draft activity count
		assertEquals(List.of("countByOrgAndCanonicalPurlInAndAssertedDateAfter",
				"findByOrgAndCanonicalPurlInAndAssertedDateBetween", "findByOrgAndCanonicalPurlOrderByRevisionAsc", "maxRevision", "save"),
				Arrays.stream(SbomComponentOverlayAuditRepository.class.getMethods()).map(Method::getName).sorted().toList());
	}

	@Test
	void reRunningTheMigrationChangesNothing() throws Exception {
		UUID row = auditRow();
		Map<String, Object> before = jdbc.queryForMap(ROW, row);
		jdbc.execute(new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8));
		assertEquals(before, jdbc.queryForMap(ROW, row));
	}

	@Test
	void aSecondRowOfOneKeyAndProvenanceIsRefused() throws Exception {
		String insert = "INSERT INTO rearm.sbom_component_overlays (org, canonical_purl, kind) VALUES (?, ?, 'COMPONENT')";
		String key = "pkg:npm/unique-" + random() + "@1";
		jdbc.update(insert, org.getUuid(), key);
		assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(insert, org.getUuid(), key));
		assertEquals(1, count("sbom_component_overlays", "org = ? AND canonical_purl = ?", org.getUuid(), key));
	}
}
