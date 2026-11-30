/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-6 T17 (design 3.3), FDAW-19 row 26: rebom's seven records of what the default merge left out, removed or linked
 * survive the internal-metadata strip on {@code metadata.properties} by their exact names, while
 * {@code reliza:export:bomRefsDeduplicated} still goes; a copy of one of them anywhere else in the
 * document arrived in an upload and is removed by the egress sweep. The seventh,
 * {@code reliza:export:optionalScopeDropped}, is FDAW-19's.
 */
class SupportBomInjectorMergeCountsRecordTest {

	private static final List<String> SEVEN = List.of("reliza:export:devComponentsExcluded",
			"reliza:export:excludedScopeDropped", "reliza:export:personalDataStripped",
			"reliza:export:localPathsStripped", "reliza:export:credentialsStripped",
			"reliza:export:orphanComponentsLinked", "reliza:export:optionalScopeDropped");

	private static String records() {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < SEVEN.size(); i++) {
			b.append("{\"name\":\"").append(SEVEN.get(i)).append("\",\"value\":\"").append(i).append("\"},");
		}
		return b.toString();
	}

	private static String doc() {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\","
				+ "\"metadata\":{\"component\":{\"type\":\"application\",\"name\":\"app\",\"properties\":["
				+ "{\"name\":\"reliza:export:orphanComponentsLinked\",\"value\":\"0\"}]},"
				+ "\"tools\":{\"components\":[{\"type\":\"application\",\"name\":\"gen\",\"properties\":["
				+ "{\"name\":\"reliza:export:devComponentsExcluded\",\"value\":\"0\"}]}]},"
				+ "\"properties\":[" + records()
				+ "{\"name\":\"reliza:export:bomRefsDeduplicated\",\"value\":\"3\"}]},"
				+ "\"components\":[{\"type\":\"library\",\"name\":\"lib\",\"properties\":["
				+ "{\"name\":\"reliza:export:personalDataStripped\",\"value\":\"0\"},"
				+ "{\"name\":\"reliza:export:credentialsStripped\",\"value\":\"0\"},"
				+ "{\"name\":\"reliza:export:optionalScopeDropped\",\"value\":\"0\"},"
				+ "{\"name\":\"cdx:other\",\"value\":\"kept\"}]}],"
				+ "\"services\":[{\"name\":\"svc\",\"properties\":["
				+ "{\"name\":\"reliza:export:localPathsStripped\",\"value\":\"0\"}]}]}";
	}

	private static List<String> names(JsonNode properties) {
		List<String> out = new ArrayList<>();
		if (null != properties) for (JsonNode p : properties) out.add(p.get("name").asString());
		return out;
	}

	@Test
	void theSevenRecordsSurviveTheInternalStripAndTheDedupRecordStillGoes() throws Exception {
		JsonNode stripped = SupportBomInjector.stripInternalMarkers(Utils.OM.readTree(doc()));

		assertEquals(SEVEN, names(stripped.get("metadata").get("properties")));
		for (int i = 0; i < SEVEN.size(); i++) {
			assertEquals(String.valueOf(i), stripped.get("metadata").get("properties").get(i).get("value").asString());
		}
	}

	@Test
	void aCopyAnywhereButTheDocumentRecordsIsSweptOnEgressAndTheRecordsStay() throws Exception {
		JsonNode swept = SupportBomInjector.stripSilently(Utils.OM.readTree(doc()));

		assertEquals(concat(SEVEN, "reliza:export:bomRefsDeduplicated"), names(swept.get("metadata").get("properties")));
		assertEquals(List.of("cdx:other"), names(swept.get("components").get(0).get("properties")));
		assertNull(swept.get("services").get(0).get("properties"), "the service's forged copy went, its array with it");
		assertNull(swept.get("metadata").get("component").get("properties"));
		assertNull(swept.get("metadata").get("tools").get("components").get(0).get("properties"));
	}

	@Test
	void aCopyAnywhereButTheDocumentRecordsIsSweptOnTheInjectPathToo() throws Exception {
		JsonNode injected = SupportBomInjector.inject(Utils.OM.readTree(doc()), Map.of(), LocalDate.of(2026, 1, 1));

		// inject() still writes its own disclosure/count markers after the sweep: the seven records plus
		// the dedup record that survived the strip lead metadata.properties, in order, before anything inject adds.
		List<String> metaNames = names(injected.get("metadata").get("properties"));
		assertEquals(concat(SEVEN, "reliza:export:bomRefsDeduplicated"), metaNames.subList(0, 8));
		assertEquals(List.of("cdx:other"), names(injected.get("components").get(0).get("properties")));
		assertNull(injected.get("services").get(0).get("properties"), "the service's forged copy went");
		assertNull(injected.get("metadata").get("component").get("properties"));
		assertNull(injected.get("metadata").get("tools").get("components").get(0).get("properties"));
	}

	@Test
	void theRecordsAreNamedWhereRebomWritesThem() {
		assertEquals(SEVEN, SupportBomInjector.MERGE_COUNT_PROPERTIES);
		assertEquals(SEVEN, List.of(SupportBomInjector.DEV_COMPONENTS_EXCLUDED_PROPERTY,
				SupportBomInjector.EXCLUDED_SCOPE_DROPPED_PROPERTY, SupportBomInjector.PERSONAL_DATA_STRIPPED_PROPERTY,
				SupportBomInjector.LOCAL_PATHS_STRIPPED_PROPERTY, SupportBomInjector.CREDENTIALS_STRIPPED_PROPERTY,
				SupportBomInjector.ORPHAN_COMPONENTS_LINKED_PROPERTY, SupportBomInjector.OPTIONAL_SCOPE_DROPPED_PROPERTY));
		assertTrue(SupportBomInjector.DOCUMENT_RECORD_PROPERTIES.containsAll(SupportBomInjector.MERGE_COUNT_PROPERTIES),
				"every count name is a document record, so a forged copy elsewhere is swept");
	}

	private static List<String> concat(List<String> head, String last) {
		List<String> out = new ArrayList<>(head);
		out.add(last);
		return out;
	}
}
