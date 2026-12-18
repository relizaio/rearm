/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentOverlayPatch;

/**
 * FDAW-280 4.1 S12: {@code existsDevClassifiedByOrg}, the organization-scoped existence query that lets a CSV or
 * EXCEL export skip reading the merged document when nothing can be classified out. Over the overlay base, as
 * {@code SbomComponentOverlayClassificationIntegrationTest}.
 */
class SbomComponentOverlayDevExistsIntegrationTest extends SbomComponentOverlayTestBase {

	private UUID freshOrg() {
		return testInitializer.obtainOrganization().getUuid();
	}

	private void row(UUID o, OverlayKind kind, OverlayProvenance provenance, String supplier,
			ComponentClassification classification) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(o);
		row.setCanonicalPurl("pkg:npm/exists-" + random() + "@1");
		row.setKind(kind);
		row.setProvenance(provenance);
		row.setRecordData(new SbomComponentOverlayData(supplier, null, null, null, null, null, null, null, null, null,
				null, classification));
		overlayRepository.save(row);
	}

	@Test
	void aRuleRowClassifiedDevAnswersTrue() {
		UUID o = freshOrg();
		row(o, OverlayKind.COMPONENT, OverlayProvenance.RULE, null, ComponentClassification.DEV);
		assertTrue(overlayRepository.existsDevClassifiedByOrg(o));
	}

	@Test
	void aManualRowClassifiedDevAnswersTrueThroughTheRealWriter() throws Exception {
		SbomComponent sc = components(org, null, List.of("pkg:npm/exists-manual-" + random() + "@1"), false).get(0);
		assertFalse(overlayRepository.existsDevClassifiedByOrg(org.getUuid()));
		overlayService.setComponentOverlay(sc.getUuid(), new SbomComponentOverlayPatch(null, null, null, null, "DEV"),
				null, random());
		assertTrue(overlayRepository.existsDevClassifiedByOrg(org.getUuid()));

		UUID o = freshOrg();
		row(o, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, null, ComponentClassification.DEV);
		assertTrue(overlayRepository.existsDevClassifiedByOrg(o));
	}

	@Test
	void runtimeSupplierOnlyAndVendoredRowsAnswerFalse() {
		UUID runtime = freshOrg();
		row(runtime, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, null, ComponentClassification.RUNTIME);
		row(runtime, OverlayKind.COMPONENT, OverlayProvenance.RULE, null, ComponentClassification.RUNTIME);
		assertFalse(overlayRepository.existsDevClassifiedByOrg(runtime));

		UUID supplierOnly = freshOrg();
		row(supplierOnly, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, "Acme", null);
		row(supplierOnly, OverlayKind.COMPONENT, OverlayProvenance.RULE, "RuleCo", null);
		assertFalse(overlayRepository.existsDevClassifiedByOrg(supplierOnly));

		UUID vendored = freshOrg();
		row(vendored, OverlayKind.VENDORED, OverlayProvenance.MANUAL, "In-house", null);
		assertFalse(overlayRepository.existsDevClassifiedByOrg(vendored));
	}

	// ---- FDAW-315 row 18: existsTableValueByOrg, a licence or a VENDORED row can change a CSV or EXCEL row

	private void licenceRow(UUID o, OverlayKind kind, OverlayProvenance provenance, String licence) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(o);
		row.setCanonicalPurl("pkg:npm/exists-" + random() + "@1");
		row.setKind(kind);
		row.setProvenance(provenance);
		row.setRecordData(new SbomComponentOverlayData(null, licence, null, null, null, null, null, null, null));
		overlayRepository.save(row);
	}

	@Test
	void aLicenceRowOrAVendoredRowAnswersTrueForTheTable() {
		UUID licence = freshOrg();
		licenceRow(licence, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, "MIT");
		assertTrue(overlayRepository.existsTableValueByOrg(licence));

		UUID vendored = freshOrg();
		row(vendored, OverlayKind.VENDORED, OverlayProvenance.MANUAL, "In-house", null);
		assertTrue(overlayRepository.existsTableValueByOrg(vendored));
	}

	@Test
	void supplierOnlyAndDevRowsAnswerFalseForTheTable() {
		UUID supplierOnly = freshOrg();
		row(supplierOnly, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, "Acme", null);
		row(supplierOnly, OverlayKind.COMPONENT, OverlayProvenance.RULE, "RuleCo", null);
		assertFalse(overlayRepository.existsTableValueByOrg(supplierOnly));

		UUID dev = freshOrg();
		row(dev, OverlayKind.COMPONENT, OverlayProvenance.RULE, null, ComponentClassification.DEV);
		assertFalse(overlayRepository.existsTableValueByOrg(dev));
	}

	@Test
	void anotherOrganizationsLicenceRowAnswersFalseForTheTable() {
		UUID a = freshOrg();
		UUID b = freshOrg();
		licenceRow(a, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, "MIT OR CC0-1.0");
		assertTrue(overlayRepository.existsTableValueByOrg(a));
		assertFalse(overlayRepository.existsTableValueByOrg(b));
		assertFalse(overlayRepository.existsTableValueByOrg(UUID.randomUUID()));
	}

	@Test
	void anotherOrganizationsDevRowAnswersFalseAndAnOrganizationWithoutRowsFalse() {
		UUID a = freshOrg();
		UUID b = freshOrg();
		row(a, OverlayKind.COMPONENT, OverlayProvenance.MANUAL, "Acme", ComponentClassification.RUNTIME);
		row(b, OverlayKind.COMPONENT, OverlayProvenance.RULE, null, ComponentClassification.DEV);
		assertFalse(overlayRepository.existsDevClassifiedByOrg(a));
		assertTrue(overlayRepository.existsDevClassifiedByOrg(b));
		assertFalse(overlayRepository.existsDevClassifiedByOrg(freshOrg()));
		assertFalse(overlayRepository.existsDevClassifiedByOrg(UUID.randomUUID()));
	}
}
