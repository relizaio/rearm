/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-74 row 2 (3.3, REQ-88, REQ-89): {@code stampDisplayedVersion} removes every copy of
 * {@code reliza:displayedVersion} at every depth and appends the release's own value as the last entry of
 * {@code metadata.component.properties}; nothing the identity reads moves.
 */
class SupportBomInjectorDisplayedVersionTest {

	static final String P = "reliza:displayedVersion";
	static final String V1 = "GV-2.4.1 (Build 118)";
	static final String V2 = "GV-2.4.2";
	static final String SP = "R&D <b>\"5\"</b> =1+1, 'x'; \u00fc";
	static final String MAX = "9".repeat(128);

	static final String DOC = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\","
			+ "\"serialNumber\":\"urn:uuid:00000000-0000-4000-8000-000000000001\",\"version\":1,"
			+ "\"metadata\":{\"timestamp\":\"2026-11-12T00:00:00Z\",\"component\":{\"type\":\"application\","
			+ "\"name\":\"app\",\"version\":\"1.0.0\",\"bom-ref\":\"pkg:generic/app@1.0.0\",\"purl\":\"pkg:generic/app@1.0.0\","
			+ "\"properties\":[{\"name\":\"reliza:export:foldedRoot\",\"value\":\"r1\"},"
			+ "{\"name\":\"reliza:displayedVersion\",\"value\":\"forged-root\"}]},"
			+ "\"properties\":[{\"name\":\"reliza:export:devComponentsExcluded\",\"value\":\"0\"}]},"
			+ "\"components\":[{\"type\":\"library\",\"name\":\"lib\",\"properties\":["
			+ "{\"name\":\"reliza:displayedVersion\",\"value\":\"forged-lib\"},{\"name\":\"cdx:other\",\"value\":\"kept\"}]},"
			+ "{\"type\":\"library\",\"name\":\"lib2\",\"properties\":["
			+ "{\"name\":\"reliza:displayedVersion\",\"value\":\"forged-lib2\"}]}]}";

	static JsonNode doc() {
		return Utils.OM.readTree(DOC);
	}

	/** DOC without the root's properties member. */
	static JsonNode bare() {
		JsonNode d = doc();
		((ObjectNode) d.get("metadata").get("component")).remove("properties");
		return d;
	}

	static List<String> list(JsonNode node) {
		List<String> out = new ArrayList<>();
		JsonNode props = null == node ? null : node.get("properties");
		if (null == props) return out;
		props.forEach(p -> out.add(p.get("name").asText() + "=" + p.get("value").asText()));
		return out;
	}

	static List<String> rootList(JsonNode d) {
		return list(d.get("metadata").get("component"));
	}

	static int count(String text, String needle) {
		int n = 0;
		for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) n++;
		return n;
	}

	static String text(JsonNode d) {
		return Utils.OM.writeValueAsString(d);
	}

	@Test
	void theControlDocumentHoldsThreeCopies() {
		assertEquals(3, count(DOC, P));
	}

	@Test
	void a_aValueReplacesEveryCopyAndLandsLastOnTheRoot() {
		JsonNode d = SupportBomInjector.stampDisplayedVersion(doc(), V1);
		assertEquals(List.of("reliza:export:foldedRoot=r1", "reliza:displayedVersion=GV-2.4.1 (Build 118)"), rootList(d));
		assertEquals(List.of("cdx:other=kept"), list(d.get("components").get(0)));
		assertFalse(d.get("components").get(1).has("properties"));
		assertEquals(List.of("reliza:export:devComponentsExcluded=0"), list(d.get("metadata")));
		JsonNode root = d.get("metadata").get("component");
		assertEquals("app", root.get("name").asText());
		assertEquals("1.0.0", root.get("version").asText());
		assertEquals("pkg:generic/app@1.0.0", root.get("bom-ref").asText());
		assertEquals("pkg:generic/app@1.0.0", root.get("purl").asText());
		assertEquals(doc().get("serialNumber"), d.get("serialNumber"));
		assertEquals(doc().get("version"), d.get("version"));
		assertEquals(1, count(text(d), P));
	}

	@Test
	void b_noValueRemovesEveryCopyAndWritesNone() {
		JsonNode d = SupportBomInjector.stampDisplayedVersion(doc(), null);
		assertEquals(List.of("reliza:export:foldedRoot=r1"), rootList(d));
		assertFalse(text(d).contains(P));
	}

	@Test
	void c_aRootWithoutPropertiesGetsTheArray() {
		JsonNode d = SupportBomInjector.stampDisplayedVersion(bare(), V1);
		assertEquals(List.of("reliza:displayedVersion=GV-2.4.1 (Build 118)"), rootList(d));
	}

	@Test
	void d_noValueOnABareRootLeavesNoArray() {
		JsonNode d = SupportBomInjector.stampDisplayedVersion(bare(), null);
		assertFalse(d.get("metadata").get("component").has("properties"));
		assertFalse(text(d).contains(P));
	}

	@Test
	void e_theValueRoundTripsAsStored() {
		for (String v : List.of(SP, MAX)) {
			JsonNode d = Utils.OM.readTree(text(SupportBomInjector.stampDisplayedVersion(doc(), v)));
			ArrayNode props = (ArrayNode) d.get("metadata").get("component").get("properties");
			assertEquals(v, props.get(props.size() - 1).get("value").asText());
		}
	}

	@Test
	void f_theInternalStripKeepsTheValue() {
		JsonNode d = SupportBomInjector.stampDisplayedVersion(doc(), V1);
		SupportBomInjector.appendProperty((ObjectNode) d.get("metadata").get("component"),
				"reliza:containerSafeVersion", "1.0.0");
		SupportBomInjector.stripInternalMarkers(d);
		assertEquals(List.of("reliza:export:foldedRoot=r1", "reliza:displayedVersion=GV-2.4.1 (Build 118)"), rootList(d));
	}

	@Test
	void g_aDocumentWithoutARootIsReturnedAsItIs() {
		JsonNode d = Utils.OM.readTree("{\"bomFormat\":\"CycloneDX\",\"metadata\":{\"timestamp\":\"t\"},\"components\":[]}");
		JsonNode copy = d.deepCopy();
		assertSame(d, SupportBomInjector.stampDisplayedVersion(d, V1));
		assertEquals(copy, d);
	}

	@Test
	void h_theStampMovesContentNotIdentity() {
		JsonNode a = SupportBomInjector.stampDisplayedVersion(doc(), V1);
		ObjectNode other = (ObjectNode) doc();
		other.put("serialNumber", "urn:uuid:00000000-0000-4000-8000-000000000002");
		other.put("version", 7);
		((ObjectNode) other.get("metadata")).put("timestamp", "2026-12-01T00:00:00Z");
		JsonNode a2 = SupportBomInjector.stampDisplayedVersion(other, V1);
		assertEquals(TeaCollectionAssembler.contentDigest(a), TeaCollectionAssembler.contentDigest(a2));
		String da = TeaCollectionAssembler.contentDigest(a);
		String db = TeaCollectionAssembler.contentDigest(SupportBomInjector.stampDisplayedVersion(doc(), null));
		String dc = TeaCollectionAssembler.contentDigest(SupportBomInjector.stampDisplayedVersion(doc(), V2));
		assertNotEquals(da, db);
		assertNotEquals(da, dc);
		assertNotEquals(db, dc);
	}

	@Test
	void i_removingTheEntryGivesTheUnstampedTree() {
		JsonNode a = SupportBomInjector.stampDisplayedVersion(doc(), V1);
		ArrayNode props = (ArrayNode) a.get("metadata").get("component").get("properties");
		props.remove(props.size() - 1);
		assertEquals(SupportBomInjector.stampDisplayedVersion(doc(), null), a);
		assertTrue(a.get("metadata").get("component").has("properties"));
	}
}
