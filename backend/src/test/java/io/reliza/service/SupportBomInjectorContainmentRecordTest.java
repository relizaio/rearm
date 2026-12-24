/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-416 architecture-2 3.10, T-19: {@code reliza:export:containmentDependsOn} is reserved inbound (an uploaded copy
 * goes in every egress sweep, on every node) and is a document record (the internal-metadata strip keeps it), like the
 * signing records.
 */
class SupportBomInjectorContainmentRecordTest {

	private static final String MARK = SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY;

	/** An upload carrying forged marks on the root, a top-level component, a nested component and a service. */
	private static final String FORGED = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app","name":"app",
			   "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"r\\"]"}]}},
			 "components":[
			  {"bom-ref":"D","name":"D","properties":[{"name":"cdx:other","value":"kept"},
			     {"name":"reliza:export:containmentDependsOn","value":"[\\"n9\\"]"}],
			   "components":[{"bom-ref":"n1","name":"n1",
			     "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"x\\"]"}]}]}],
			 "services":[{"bom-ref":"s","name":"s",
			   "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"y\\"]"}]}]}""";

	@Test
	void theNameIsReservedAndARecord() {
		assertEquals("reliza:export:containmentDependsOn", MARK);
		assertTrue(SupportBomInjector.DOCUMENT_RECORD_PROPERTIES.contains(MARK));
	}

	/** Every sweep entry (support included, excluded, org disabled or failed), with internal metadata kept or not. */
	@Test
	void everyUploadedCopyGoesInEveryEgressSweep() {
		List<UnaryOperator<JsonNode>> sweeps = List.of(
				d -> SupportBomInjector.inject(d, Map.of(), LocalDate.of(2026, 12, 22)),
				SupportBomInjector::stripOnly,
				SupportBomInjector::stripSilently);
		for (UnaryOperator<JsonNode> sweep : sweeps) {
			for (boolean internalStrip : new boolean[] {false, true}) {
				JsonNode doc = sweep.apply(Utils.OM.readTree(FORGED));
				if (internalStrip) doc = SupportBomInjector.stripInternalMarkers(doc);
				String text = doc.toString();
				assertFalse(text.contains(MARK), text);
				assertTrue(text.contains("cdx:other"), text);
			}
		}
	}

	/** The internal strip alone keeps the record wherever it is: it describes the document the reader holds. */
	@Test
	void theInternalStripAloneKeepsTheRecord() {
		JsonNode doc = SupportBomInjector.stripInternalMarkers(Utils.OM.readTree(FORGED));
		String text = doc.toString();
		assertEquals(4, text.split(MARK, -1).length - 1, text);
	}
}
