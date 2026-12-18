/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.InferredDependencies.Node;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-160 3.3 (architecture test 7, threat model T-3): the nodes a merged SBOM records ReARM inferred dependency
 * links under, and the number of those links.
 */
class InferredDependenciesTest {

	static final String RECORD = "reliza:export:dependenciesInferred";
	static final String COUNT = "reliza:export:orphanComponentsLinked";

	static String prop(String name, String value) {
		return "{\"name\":\"" + name + "\",\"value\":\"" + value + "\"}";
	}

	static JsonNode sbom(String json) {
		return Utils.OM.readTree(json);
	}

	/** A product: its root without a record, firmware 5 at the top, a nested Bootloader 2 at depth 2. */
	static final String PRODUCT = "{\"metadata\":{\"component\":{\"name\":\"device\",\"version\":\"1.0\"},"
			+ "\"properties\":[" + prop(COUNT, "10") + "]},\"components\":["
			+ "{\"group\":\"acme\",\"name\":\"firmware\",\"version\":\"2.1.0\",\"properties\":[" + prop(RECORD, "5") + "],"
			+ "\"components\":[{\"name\":\"inner\",\"components\":[{\"name\":\"Bootloader\",\"properties\":["
			+ prop("acme:keep", "x") + "," + prop(RECORD, "2") + "]}]}]},"
			+ "{\"name\":\"plain\",\"version\":\"1\"}]}";

	@Test
	void nodesOfAProductInLabelOrder() {
		assertEquals(List.of(new Node("acme:firmware 2.1.0", 5), new Node("Bootloader", 2)),
				InferredDependencies.nodesOf(sbom(PRODUCT)));
	}

	@Test
	void theRootComesFirstThenComponentsBeforeTheSort() {
		JsonNode s = sbom("{\"metadata\":{\"component\":{\"name\":\"zeta\",\"properties\":[" + prop(RECORD, "3")
				+ "]}},\"components\":[{\"name\":\"Alpha\",\"properties\":[" + prop(RECORD, "1") + "]},"
				+ "{\"name\":\"alpha\",\"properties\":[" + prop(RECORD, "4") + "]}]}");
		// sorted by label lower-cased, stably: Alpha before alpha (document order), zeta last
		assertEquals(List.of(new Node("Alpha", 1), new Node("alpha", 4), new Node("zeta", 3)),
				InferredDependencies.nodesOf(s));
	}

	@Test
	void labelsAreGroupNameOrNameOrGroupThenVersion() {
		JsonNode s = sbom("{\"components\":[{\"group\":\"g\",\"properties\":[" + prop(RECORD, "1") + "]},"
				+ "{\"name\":\"n\",\"version\":\" \",\"properties\":[" + prop(RECORD, "1") + "]},"
				+ "{\"group\":\"g\",\"name\":\"m\",\"version\":\"9\",\"properties\":[" + prop(RECORD, "1") + "]}]}");
		assertEquals(List.of("g", "g:m 9", "n"), InferredDependencies.nodesOf(s).stream().map(Node::label).toList());
	}

	@Test
	void aNodeListedTwiceCountsTwice() {
		JsonNode s = sbom("{\"components\":[{\"name\":\"fw\",\"properties\":[" + prop(RECORD, "5") + "]},"
				+ "{\"name\":\"fw\",\"properties\":[" + prop(RECORD, "5") + "]}]}");
		assertEquals(2, InferredDependencies.nodesOf(s).size());
		assertEquals(10, InferredDependencies.linksOf(s));
	}

	@Test
	void invalidValuesAreIgnored() {
		StringBuilder components = new StringBuilder();
		for (String v : List.of("0", "-1", "x", "1e3", "", " 3", "01", "1234567890")) {
			components.append("{\"name\":\"n\",\"properties\":[").append(prop(RECORD, v)).append("]},");
		}
		components.append("{\"name\":\"num\",\"properties\":[{\"name\":\"" + RECORD + "\",\"value\":3}]}");
		JsonNode s = sbom("{\"components\":[" + components + "]}");
		assertEquals(List.of(), InferredDependencies.nodesOf(s));
		assertNull(InferredDependencies.linksOf(s));
		assertEquals(List.of(new Node("big", 999999999)), InferredDependencies.nodesOf(sbom(
				"{\"components\":[{\"name\":\"big\",\"properties\":[" + prop(RECORD, "999999999") + "]}]}")));
	}

	@Test
	void linksOfIsTheRecordsSumEvenWhenTheMetadataCountDiffers() {
		// a diamond: the product inherited 10 from two inputs holding one release; the de-duplicated node says 5
		JsonNode s = sbom("{\"metadata\":{\"properties\":[" + prop(COUNT, "10") + "]},\"components\":[{\"name\":\"fw\","
				+ "\"properties\":[" + prop(RECORD, "5") + "]}]}");
		assertEquals(5, InferredDependencies.linksOf(s));
		assertEquals(7, InferredDependencies.linksOf(sbom(PRODUCT)));
	}

	@Test
	void theSumIsCapped() {
		StringBuilder components = new StringBuilder();
		for (int i = 0; i < 3; i++) {
			if (i > 0) components.append(',');
			components.append("{\"name\":\"n").append(i).append("\",\"properties\":[").append(prop(RECORD, "999999999"))
					.append("]}");
		}
		assertEquals(Integer.MAX_VALUE,
				InferredDependencies.linksOf(sbom("{\"components\":[" + components + "]}")));
	}

	@Test
	void linksOfFallsBackToTheMetadataCount() {
		assertEquals(4, InferredDependencies.linksOf(sbom("{\"metadata\":{\"properties\":[" + prop(COUNT, "4")
				+ "]},\"components\":[]}")));
		assertEquals(0, InferredDependencies.linksOf(sbom("{\"metadata\":{\"properties\":[" + prop(COUNT, "0")
				+ "]},\"components\":[]}")));
	}

	@Test
	void linksOfIsNullWithNeither() {
		assertNull(InferredDependencies.linksOf(sbom("{\"components\":[{\"name\":\"a\"}]}")));
		assertNull(InferredDependencies.linksOf(null));
		assertEquals(List.of(), InferredDependencies.nodesOf(null));
	}

	@Test
	void aNonIntegerMetadataCountIsNull() {
		for (String v : List.of("x", "-1", "1.5", "")) {
			assertNull(InferredDependencies.linksOf(sbom("{\"metadata\":{\"properties\":[" + prop(COUNT, v) + "]}}")), v);
		}
	}
}
