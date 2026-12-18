/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlayPatch;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.dto.ExportMetadataOptions;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-277 (FDAW-266 D-2, O-1 answered C: "a person's MANUAL overlay value wins over the SBOM for licence, supplier
 * and description; a RULE supplier stays a gap filler"), through the export seam the merged JSON export serves
 * ({@code applyExportMetadata}) on a real database: a person's licence and supplier, a sweep's supplier and a
 * vendored description replace the document's values; a RULE supplier fills only an empty supplier, also beside a
 * person's licence of the same component.
 */
class OverlayFactPrecedenceExportIntegrationTest extends SbomOverlayRuleTestBase {

	private JsonNode exported(String components) throws Exception {
		JsonNode bom = Utils.OM.readTree("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":["
				+ components + "]}");
		return releaseService.applyExportMetadata(bom, org.getUuid(), UUID.randomUUID(),
				ExportMetadataOptions.callerSilent(), null);
	}

	private SbomComponent component(String key) {
		return components(org, null, List.of(key), false).get(0);
	}

	private static JsonNode node(JsonNode served, int i) {
		return served.get("components").get(i);
	}

	@Test
	void aPersonsLicenceAndSupplierReplaceTheUploadedOnesAndTheSupplierKeepsTheNameOnly() throws Exception {
		String key = key("npm");
		overlayService.setComponentOverlay(component(key).getUuid(),
				new SbomComponentOverlayPatch("Person Co", "MIT", null, null), null, random());

		JsonNode served = exported("""
			{"type":"library","name":"a","version":"1","purl":"%1$s",
			 "supplier":{"name":"Uploaded","url":["https://uploaded.example"],"contact":[{"email":"a@uploaded.example"}]},
			 "licenses":[{"license":{"id":"Apache-2.0"}},{"expression":"GPL-2.0-only"}]},
			{"type":"library","name":"a","version":"1","purl":"%1$s"}""".formatted(key));

		for (int i = 0; i < 2; i++) {
			assertEquals("{\"name\":\"Person Co\"}", node(served, i).get("supplier").toString(), served.toString());
			assertEquals("[{\"license\":{\"id\":\"MIT\"}}]", node(served, i).get("licenses").toString(),
					served.toString());
		}
		assertFalse(served.toString().contains("uploaded.example"), served.toString());
	}

	@Test
	void aSweepsSupplierIsAPersonsAndReplacesTheUploadedOne() throws Exception {
		String key = key("npm/%40fpsweep");
		component(key);
		overlayService.bulkSetSupplierBySelector(org.getUuid(),
				SupportBulkSelector.validated(SupportBulkSelectorForm.NAMESPACE, "npm", "@fpsweep"), null, null,
				"Sweep Co", "sweep", random());
		assertNotNull(overlayOf(key).getRecordData().supplierBulkAct(), "the sweep wrote the MANUAL row");

		JsonNode served = exported("""
			{"type":"library","name":"s","version":"1","purl":"%s","supplier":{"name":"Uploaded"}}""".formatted(key));

		assertEquals("{\"name\":\"Sweep Co\"}", node(served, 0).get("supplier").toString(), served.toString());
	}

	@Test
	void aRuleSupplierFillsOnlyAnEmptySupplierAlsoBesideAPersonsLicence() throws Exception {
		String uploaded = key("npm/%40fprule");
		String empty = key("npm/%40fprule");
		String licenceOnly = key("npm/%40fprule");
		String manual = key("npm/%40fprule");
		component(uploaded);
		component(empty);
		overlayService.setComponentOverlay(component(licenceOnly).getUuid(),
				new SbomComponentOverlayPatch(null, "MIT", null, null), null, random());
		overlayService.setComponentOverlay(component(manual).getUuid(), supplier("Person Co"), null, random());
		supplierRule("fprule", 0, namespaceMatcher("npm", "@fprule"), "RuleCo");
		pass(uploaded, empty, licenceOnly, manual);
		assertNotNull(ruleRowOf(licenceOnly), "the rule wrote the RULE row beside the MANUAL licence");

		JsonNode served = exported("""
			{"type":"library","name":"u","version":"1","purl":"%s","supplier":{"name":"Uploaded"}},
			{"type":"library","name":"e","version":"1","purl":"%s"},
			{"type":"library","name":"l","version":"1","purl":"%s","supplier":{"url":["https://uploaded.example"]},
			 "licenses":[{"license":{"id":"Apache-2.0"}}]},
			{"type":"library","name":"m","version":"1","purl":"%s","supplier":{"name":"Uploaded"}}"""
				.formatted(uploaded, empty, licenceOnly, manual));

		assertEquals("{\"name\":\"Uploaded\"}", node(served, 0).get("supplier").toString(), served.toString());
		assertEquals("{\"name\":\"RuleCo\"}", node(served, 1).get("supplier").toString(), served.toString());
		assertEquals("{\"url\":[\"https://uploaded.example\"]}", node(served, 2).get("supplier").toString(),
				served.toString());
		assertEquals("[{\"license\":{\"id\":\"MIT\"}}]", node(served, 2).get("licenses").toString(), served.toString());
		assertEquals("{\"name\":\"Person Co\"}", node(served, 3).get("supplier").toString(),
				"a person's supplier outranks the rule's and the document's");
	}

	@Test
	void aVendoredDescriptionReplacesTheDocumentsDescriptionSupplierAndLicence() throws Exception {
		ReleaseData rd = releaseOfOrg();
		String name = "libfp-" + random().toString().substring(0, 8);
		overlayService.describeVendored(rd, name, "1.0", new SbomComponentOverlayPatch("Acme", "MIT", "dose calculation",
				null), null, random());

		JsonNode served = exported("""
			{"type":"library","name":"%s","version":"1.0","description":"uploaded description",
			 "supplier":{"name":"Uploaded"},"licenses":[{"license":{"id":"GPL-3.0-only"}}]}""".formatted(name));

		JsonNode n = node(served, 0);
		assertEquals(VendoredIdentifier.exportPurl(VendoredIdentifier.mint(org.getUuid(), name, "1.0")),
				n.get("purl").asString());
		assertEquals("dose calculation", n.get("description").asString());
		assertEquals("{\"name\":\"Acme\"}", n.get("supplier").toString());
		assertEquals("[{\"license\":{\"id\":\"MIT\"}}]", n.get("licenses").toString());
		assertNull(n.get("origin"));
	}
}
