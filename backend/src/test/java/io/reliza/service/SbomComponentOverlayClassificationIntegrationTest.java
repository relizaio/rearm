/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.VendoredIdentifier;
import io.reliza.model.ComponentClassification;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SupportAttestationRequest;

/**
 * FDAW-20 row 16 (REQ-9), as FDAW-59 ARCHITECTURE r2 section 4 restates it: the manual classification write, its patch
 * rule, its refusals (root, VENDORED row, any minted key) and its carry-over through every other overlay write. A class
 * of its own beside {@code SbomComponentOverlayServiceIntegrationTest}, over the same base, so neither passes 500
 * lines.
 */
class SbomComponentOverlayClassificationIntegrationTest extends SbomComponentOverlayTestBase {

	private static final String VENDORED_TEXT = "vendored code is shipped code and is never classified";

	private static SbomComponentOverlayPatch classification(String c) {
		return new SbomComponentOverlayPatch(null, null, null, null, c);
	}

	private SbomComponent row() {
		return components(org, null, List.of("pkg:npm/classified-" + random() + "@1"), false).get(0);
	}

	private String refusal(UUID uuid, SbomComponentOverlayPatch patch) {
		return assertThrows(IllegalArgumentException.class,
				() -> overlayService.setComponentOverlay(uuid, patch, null, random())).getMessage();
	}

	private ComponentClassification classificationOf(String key) {
		return overlayOf(key).getRecordData().classification();
	}

	private static SupportAttestationRequest maintained() {
		return new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				null, Set.of(), null);
	}

	@Test
	void devIsSetRuntimeReplacesItAnEmptyStringClearsItAndTheSameValueWritesNothing() throws Exception {
		SbomComponent sc = row();
		String key = sc.getCanonicalPurl();
		overlayService.setComponentOverlay(sc.getUuid(), classification("DEV"), "dev tool", random());
		assertEquals(ComponentClassification.DEV, classificationOf(key));
		assertEquals(OverlayKind.COMPONENT, overlayOf(key).getKind());
		assertEquals(1, overlayOf(key).getRevision());
		assertEquals(1, auditOf(key).size());
		assertEquals(ComponentClassification.DEV, auditOf(key).get(0).getRecordData().classification());

		overlayService.setComponentOverlay(sc.getUuid(), classification("DEV"), null, random());
		assertEquals(1, overlayOf(key).getRevision());
		assertEquals(1, auditOf(key).size());

		overlayService.setComponentOverlay(sc.getUuid(), classification("RUNTIME"), null, random());
		assertEquals(ComponentClassification.RUNTIME, classificationOf(key));
		assertEquals(2, overlayOf(key).getRevision());
		assertEquals(2, auditOf(key).size());

		overlayService.setComponentOverlay(sc.getUuid(), classification(""), null, random());
		assertNull(classificationOf(key));
		assertEquals(3, overlayOf(key).getRevision());
		assertEquals(3, auditOf(key).size());

		overlayService.setComponentOverlay(sc.getUuid(), classification(null), null, random());
		assertEquals(3, overlayOf(key).getRevision());
	}

	@Test
	void anyOtherValueIsRefusedAndWritesNothing() throws Exception {
		SbomComponent sc = row();
		for (String bad : List.of("dev", "Runtime", "BUILD", " DEV")) {
			assertEquals("classification must be DEV or RUNTIME", refusal(sc.getUuid(), classification(bad)), bad);
		}
		assertFalse(hasOverlay(sc.getCanonicalPurl()));
		assertEquals(0, auditOf(sc.getCanonicalPurl()).size());
	}

	@Test
	void aRootRowRefusesAClassificationWithItsOwnTextAndASupplierWithTheExistingOne() throws Exception {
		SbomComponent root = components(org, null, List.of("pkg:npm/root-" + random() + "@1"), true).get(0);
		assertEquals("a root component is the release itself and is never classified",
				refusal(root.getUuid(), classification("DEV")));
		assertEquals("a root component is the release itself and is never classified",
				refusal(root.getUuid(), new SbomComponentOverlayPatch("Acme", null, null, null, "")));
		assertEquals("a root component's supplier and licence are declared on the component, not overlaid",
				refusal(root.getUuid(), supplier("Acme")));
		assertFalse(hasOverlay(root.getCanonicalPurl()));
	}

	@Test
	void aClassificationAloneOnAKeyWithNoRowCreatesAComponentRow() throws Exception {
		SbomComponent sc = row();
		SbomComponentOverlay written = overlayService.setComponentOverlay(sc.getUuid(), classification("RUNTIME"), null,
				random());
		assertEquals(OverlayKind.COMPONENT, written.getKind());
		assertEquals(new SbomComponentOverlayData(null, null, null, null, null, null, written.getRecordData().assertedBy(),
				written.getRecordData().assertedAt(), null, null, null, ComponentClassification.RUNTIME),
				overlayOf(sc.getCanonicalPurl()).getRecordData());
	}

	/** A VENDORED row, then (F-2) the same minted key after its description is removed: never classified. */
	@Test
	void aVendoredRowAndAMintedKeyWithOnlyABornRowRefuseEveryClassification() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libvendored-" + random();
		String key = VendoredIdentifier.mint(org.getUuid(), name, "1");
		overlayService.describeVendored(rd, name, "1", description("in-house"), null, random());
		UUID born = overlayService.saveVendoredSupport(rd, name, "1", maintained(), random());
		int revision = overlayOf(key).getRevision();
		for (String c : List.of("DEV", "")) {
			assertEquals(VENDORED_TEXT, refusal(born, classification(c)), c);
		}
		assertEquals(revision, overlayOf(key).getRevision());
		assertNull(classificationOf(key));

		overlayService.removeVendoredDescription(rd, name, "1", "wrong code", random());
		int audits = auditOf(key).size();
		for (String c : List.of("DEV", "")) {
			assertEquals(VENDORED_TEXT, refusal(born, classification(c)), c);
		}
		assertFalse(hasOverlay(key));
		assertEquals(audits, auditOf(key).size());

		overlayService.setComponentOverlay(born, supplier("Acme"), null, random());
		assertEquals(OverlayKind.COMPONENT, overlayOf(key).getKind());
		assertEquals("Acme", overlayOf(key).getRecordData().supplier());
		assertNull(classificationOf(key));
	}

	@Test
	void describeRefusesAClassificationAndWritesNothing() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libdescribe-" + random();
		for (String c : List.of("DEV", "RUNTIME", "")) {
			assertEquals(VENDORED_TEXT, assertThrows(IllegalArgumentException.class,
					() -> overlayService.describeVendored(rd, name, "1",
							new SbomComponentOverlayPatch("Acme", null, null, null, c), null, random())).getMessage(), c);
		}
		String key = VendoredIdentifier.mint(org.getUuid(), name, "1");
		assertFalse(hasOverlay(key));
		assertEquals(0, auditOf(key).size());
	}

	@Test
	void aStoredClassificationSurvivesASupplierWriteAndASweepWrite() throws Exception {
		SbomComponent sc = row();
		String key = sc.getCanonicalPurl();
		overlayService.setComponentOverlay(sc.getUuid(), classification("DEV"), null, random());
		overlayService.setComponentOverlay(sc.getUuid(), new SbomComponentOverlayPatch("Acme", "MIT", null, null), null,
				random());
		assertEquals(ComponentClassification.DEV, classificationOf(key));
		assertEquals("Acme", overlayOf(key).getRecordData().supplier());

		SbomComponent swept = row();
		overlayService.setComponentOverlay(swept.getUuid(), classification("DEV"), null, random());
		overlayService.applySupplierIsolated(swept.getCanonicalPurl(), org.getUuid(), "Debian", random(), random(),
				"sweep");
		assertEquals("Debian", overlayOf(swept.getCanonicalPurl()).getRecordData().supplier());
		assertEquals(ComponentClassification.DEV, classificationOf(swept.getCanonicalPurl()));
		assertEquals(ComponentClassification.DEV, auditOf(swept.getCanonicalPurl()).get(1).getRecordData()
				.classification());
	}

	/** F-2: a COMPONENT row on a minted key that holds a classification (written before the refusal) loses it. */
	@Test
	void thePromotionToAVendoredRowClearsAClassification() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libpromoted-" + random();
		String key = VendoredIdentifier.mint(org.getUuid(), name, "1");
		SbomComponentOverlay seeded = new SbomComponentOverlay();
		seeded.setOrg(org.getUuid());
		seeded.setCanonicalPurl(key);
		seeded.setKind(OverlayKind.COMPONENT);
		seeded.setRevision(1);
		seeded.setRecordData(new SbomComponentOverlayData("S", null, null, null, null, null, null, null, null, null, null,
				ComponentClassification.DEV));
		overlayRepository.save(seeded);

		overlayService.describeVendored(rd, name, "1", description("described"), null, random());

		SbomComponentOverlay row = overlayOf(key);
		assertEquals(OverlayKind.VENDORED, row.getKind());
		assertEquals("S", row.getRecordData().supplier());
		assertEquals("described", row.getRecordData().description());
		assertNull(row.getRecordData().classification());
		auditOf(key).forEach(a -> assertNull(a.getRecordData().classification()));
	}
}
