/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-277 (FDAW-266 3.2.1): what a release's merged document states per row, as the editors show it beside the
 * overlay: distinct values in document order, a licence as its id, name or expression, a supplier as its name, and
 * the nodes resolved to row keys as the overlay injector resolves them. No Spring, no database.
 */
class ComponentDocumentValuesTest {

	private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-000000000003");
	private static final String PLUS = "pkg:deb/debian/libfoo@1.2+dfsg-1";
	private static final String ENCODED = "pkg:deb/debian/libfoo@1.2%2Bdfsg-1";

	private static JsonNode doc(String components) throws Exception {
		return Utils.OM.readTree("{\"bomFormat\":\"CycloneDX\",\"metadata\":{\"component\":{\"name\":\"root\","
				+ "\"purl\":\"pkg:generic/root@1\",\"supplier\":{\"name\":\"Root Co\"}}},\"components\":[" + components
				+ "]}");
	}

	@Test
	void twoNodesOfOneRowGiveBothValuesInDocumentOrderDistinct() throws Exception {
		JsonNode bom = doc("""
			{"type":"library","name":"a","version":"1","purl":"pkg:deb/debian/libfoo@1.2%2Bdfsg-1","description":"first",
			 "supplier":{"name":"Uploaded A","url":["https://a.example"]},
			 "licenses":[{"license":{"id":"Apache-2.0"}},{"license":{"name":"Custom Licence"}}]},
			{"type":"library","name":"b","version":"1","purl":"pkg:npm/b@1","supplier":{"name":"Other"}},
			{"type":"library","name":"a","version":"1","purl":"pkg:deb/debian/libfoo@1.2+dfsg-1","description":"second",
			 "supplier":{"name":"Uploaded B"},
			 "licenses":[{"expression":"MIT OR GPL-2.0-only"},{"license":{"id":"Apache-2.0"}}]},
			{"type":"library","name":"a","version":"1","purl":"pkg:deb/debian/libfoo@1.2%2Bdfsg-1","description":"first",
			 "supplier":{"name":"Uploaded A"}}""");
		Map<String, String> rowKeys = Map.of(PLUS, ENCODED);

		Map<String, ComponentDocumentValues> byKey = ComponentDocumentValues.byRowKey(bom, ORG,
				k -> rowKeys.getOrDefault(k, k));

		assertEquals(List.of(ENCODED, "pkg:npm/b@1"), List.copyOf(byKey.keySet()));
		assertEquals(new ComponentDocumentValues(List.of("Apache-2.0", "Custom Licence", "MIT OR GPL-2.0-only"),
				List.of("Uploaded A", "Uploaded B"), List.of("first", "second")), byKey.get(ENCODED));
		assertEquals(new ComponentDocumentValues(List.of(), List.of("Other"), List.of()), byKey.get("pkg:npm/b@1"));
		assertNull(byKey.get("pkg:generic/root@1"), "the release's own node is no row's");
	}

	@Test
	void aNodeStatingNoneGivesEmptyListsAndBlankOrNonTextValuesAreLeftOut() throws Exception {
		JsonNode bom = doc("""
			{"type":"library","name":"c","version":"1","purl":"pkg:npm/c@1"},
			{"type":"library","name":"c","version":"1","purl":"pkg:npm/c@1","description":" ",
			 "supplier":{"name":" ","url":["https://c.example"]},
			 "licenses":[{"license":{"id":" "}},{"license":{}},{"expression":7}]}""");

		assertEquals(ComponentDocumentValues.NONE,
				ComponentDocumentValues.byRowKey(bom, ORG, k -> k).get("pkg:npm/c@1"));
	}

	@Test
	void aKeylessNodeIsUnderItsMintedVendoredKeyAndTheCollectorFoldsAnyNodes() throws Exception {
		JsonNode bom = doc("""
			{"type":"library","name":"libdosecalc","version":"2.3","description":"one"},
			{"type":"library","name":"libdosecalc","version":"2.3","description":"two","licenses":[{"license":{"id":"MIT"}}]}""");
		String key = VendoredIdentifier.mint(ORG, "libdosecalc", "2.3");

		assertEquals(new ComponentDocumentValues(List.of("MIT"), List.of(), List.of("one", "two")),
				ComponentDocumentValues.byRowKey(bom, ORG, k -> k).get(key));
		ComponentDocumentValues.Collector c = new ComponentDocumentValues.Collector();
		bom.get("components").forEach(c::add);
		assertEquals(Map.of("licences", List.of("MIT"), "suppliers", List.of(), "descriptions", List.of("one", "two")),
				c.values().toDto());
	}
}
