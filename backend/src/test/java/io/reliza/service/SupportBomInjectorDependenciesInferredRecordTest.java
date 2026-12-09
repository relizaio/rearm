/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-160 3.3 (architecture test 14): rebom's record of the dependency links a merge inferred under a node,
 * {@code reliza:export:dependenciesInferred}, survives the internal-metadata strip by its exact name on
 * {@code metadata.component} and on a component (that node's copy in a product above it), so the export and the
 * {@code fda/} SBOM keep it, while the internal markers beside it go.
 */
class SupportBomInjectorDependenciesInferredRecordTest {

	private static final String DOC = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\","
			+ "\"metadata\":{\"component\":{\"type\":\"device\",\"name\":\"device\",\"properties\":["
			+ "{\"name\":\"reliza:containerSafeVersion\",\"value\":\"1.0.0\"},"
			+ "{\"name\":\"reliza:export:dependenciesInferred\",\"value\":\"2\"}]}},"
			+ "\"components\":[{\"type\":\"firmware\",\"name\":\"fw\",\"properties\":["
			+ "{\"name\":\"reliza:devops:integrationType\",\"value\":\"x\"},"
			+ "{\"name\":\"reliza:export:dependenciesInferred\",\"value\":\"5\"}]}],"
			+ "\"compositions\":[{\"aggregate\":\"unknown\",\"dependencies\":[\"fw\"]}]}";

	private static List<String> names(JsonNode properties) {
		List<String> out = new ArrayList<>();
		if (properties == null) return out;
		for (JsonNode p : properties) out.add(p.get("name").asString() + "=" + p.get("value").asString());
		return out;
	}

	@Test
	void theRecordSurvivesTheInternalStripOnTheRootAndOnAComponent() throws Exception {
		JsonNode stripped = SupportBomInjector.stripInternalMarkers(Utils.OM.readTree(DOC));

		assertEquals(List.of("reliza:export:dependenciesInferred=2"),
				names(stripped.get("metadata").get("component").get("properties")));
		assertEquals(List.of("reliza:export:dependenciesInferred=5"),
				names(stripped.get("components").get(0).get("properties")));
		assertEquals("unknown", stripped.get("compositions").get(0).get("aggregate").asString());
	}

	@Test
	void theRecordIsADocumentRecordNamedWhereRebomWritesIt() {
		assertEquals("reliza:export:dependenciesInferred", SupportBomInjector.DEPENDENCIES_INFERRED_PROPERTY);
		assertTrue(SupportBomInjector.DOCUMENT_RECORD_PROPERTIES.contains(SupportBomInjector.DEPENDENCIES_INFERRED_PROPERTY));
	}
}
