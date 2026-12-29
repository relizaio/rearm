/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.service.OverlayClassificationExclusion.Excluded;
import io.reliza.service.OverlayClassificationExclusion.Plan;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-20 row 17 (REQ-10), as FDAW-59 ARCHITECTURE r2 section 4 restates it: the classification drop at the export
 * seam, plan then remove, over a map of effective rows. No Spring, no database.
 */
class OverlayClassificationExclusionTest {

	private static final String PROPERTY = SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY;

	private final Map<String, SbomComponentOverlay> effective = new HashMap<>();
	private final Map<String, String> rowKeys = new HashMap<>();

	private static SbomComponentOverlay row(ComponentClassification c) {
		SbomComponentOverlay o = new SbomComponentOverlay();
		o.setKind(OverlayKind.COMPONENT);
		o.setRecordData(new SbomComponentOverlayData(null, null, null, null, null, null, null, null, null, null, null, c));
		return o;
	}

	private void classify(String key, ComponentClassification c) {
		effective.put(key, row(c));
	}

	private static ObjectNode bom() {
		ObjectNode bom = Utils.OM.createObjectNode().put("bomFormat", "CycloneDX");
		bom.putObject("metadata").putArray("properties").addObject().put("name", "reliza:export:devComponentsExcluded")
				.put("value", "0");
		bom.putArray("components");
		bom.putArray("dependencies");
		return bom;
	}

	private static ObjectNode add(ArrayNode into, String purl) {
		ObjectNode n = into.addObject().put("type", "library").put("name", purl.replaceAll(".*/|@.*", ""));
		if (null != purl) n.put("purl", purl).put("bom-ref", purl);
		return n;
	}

	private static ObjectNode add(ObjectNode bom, String purl) {
		return add((ArrayNode) bom.get("components"), purl);
	}

	private static ObjectNode nested(ObjectNode parent, String purl) {
		ArrayNode children = parent.has("components") ? (ArrayNode) parent.get("components")
				: parent.putArray("components");
		return add(children, purl);
	}

	private static void property(ObjectNode node, String name, String value) {
		ArrayNode props = node.has("properties") ? (ArrayNode) node.get("properties") : node.putArray("properties");
		props.addObject().put("name", name).put("value", value);
	}

	private static void depends(ObjectNode bom, String ref, List<String> dependsOn, List<String> provides) {
		ObjectNode d = ((ArrayNode) bom.get("dependencies")).addObject().put("ref", ref);
		ArrayNode on = d.putArray("dependsOn");
		dependsOn.forEach(on::add);
		if (null != provides) {
			ArrayNode p = d.putArray("provides");
			provides.forEach(p::add);
		}
	}

	private Function<String, String> rowKeyOf() {
		return k -> rowKeys.getOrDefault(k, k);
	}

	private Excluded drop(JsonNode bom) {
		return OverlayClassificationExclusion.remove(bom, OverlayClassificationExclusion.plan(bom, rowKeyOf(), effective));
	}

	private static List<String> purls(JsonNode bom) {
		List<ObjectNode> all = new ArrayList<>();
		SupportBomInjector.collectComponentNodes(bom.get("components"), all);
		return all.stream().map(n -> n.path("purl").asText(null)).toList();
	}

	private static String count(JsonNode bom) {
		for (JsonNode p : bom.path("metadata").path("properties")) {
			if (PROPERTY.equals(p.path("name").asText())) return p.path("value").asText();
		}
		return null;
	}

	@Test
	void aDevNodeIsRemovedWithItsNestedComponentsAndCountedOnce() {
		ObjectNode bom = bom();
		ObjectNode dev = add(bom, "pkg:npm/jest@29.0.0");
		nested(dev, "pkg:npm/jest-a@1.0.0");
		nested(dev, "pkg:npm/jest-b@1.0.0");
		add(bom, "pkg:npm/react@18.0.0");
		add(bom, "pkg:npm/lodash@4.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);
		classify("pkg:npm/react@18.0.0", ComponentClassification.RUNTIME);
		// a nested child classified DEV inside a removed subtree is not visited again, so not counted twice
		classify("pkg:npm/jest-a@1.0.0", ComponentClassification.DEV);

		Excluded e = drop(bom);

		assertEquals(new Excluded(List.of("pkg:npm/jest@29.0.0"), 3), e);
		assertEquals(List.of("pkg:npm/react@18.0.0", "pkg:npm/lodash@4.0.0"), purls(bom));
		assertEquals("3", count(bom));
	}

	// ---- FDAW-369 T-6: the names of the DEV-classified nodes the drop will remove ----

	@Test
	void namesOfListsEveryNodeOfThePlannedSubtreesSorted() {
		ObjectNode bom = bom();
		ObjectNode top = ((ArrayNode) bom.get("components")).addObject().put("type", "library").put("name", "top")
				.put("version", "2.0").put("purl", "pkg:npm/top@2.0").put("bom-ref", "pkg:npm/top@2.0");
		((ArrayNode) top.putArray("components")).addObject().put("type", "library").put("name", "x");
		((ArrayNode) top.get("components")).addObject().put("type", "library").put("group", "g").put("name", "n")
				.put("version", "1.0");
		add(bom, "pkg:npm/react@18.0.0");
		classify("pkg:npm/top@2.0", ComponentClassification.DEV);

		ExclusionNames.NameList names = OverlayClassificationExclusion.namesOf(
				OverlayClassificationExclusion.plan(bom, rowKeyOf(), effective));

		assertEquals(List.of("g/n 1.0", "top 2.0", "x (no version)"),
				names.components().stream().map(ExclusionNames.RemovedComponent::text).toList());
		assertEquals("pkg:npm/top@2.0", names.components().get(1).purl());
		assertFalse(names.truncated());
		assertEquals(4, purls(bom).size(), "read only: nothing was removed");
	}

	@Test
	void namesOfKeepsFiveHundredOfSixHundredAndIsTruncated() {
		ObjectNode bom = bom();
		ObjectNode top = add(bom, "pkg:npm/big@1.0.0");
		for (int i = 0; i < 599; i++) nested(top, "pkg:npm/n" + String.format("%03d", i) + "@1.0.0");
		classify("pkg:npm/big@1.0.0", ComponentClassification.DEV);

		ExclusionNames.NameList names = OverlayClassificationExclusion.namesOf(
				OverlayClassificationExclusion.plan(bom, rowKeyOf(), effective));

		assertEquals(ExclusionNames.NAMES_CAP, names.components().size());
		assertTrue(names.truncated());
		assertEquals(0, OverlayClassificationExclusion.namesOf(Plan.NONE).components().size());
	}

	@Test
	void theRemovedRefsLeaveTheDependencyGraphAndOtherRefsStay() {
		ObjectNode bom = bom();
		ObjectNode dev = add(bom, "pkg:npm/jest@29.0.0");
		nested(dev, "pkg:npm/jest-a@1.0.0");
		add(bom, "pkg:npm/react@18.0.0");
		add(bom, "pkg:npm/lodash@4.0.0");
		depends(bom, "pkg:npm/jest@29.0.0", List.of("pkg:npm/lodash@4.0.0"), null);
		depends(bom, "pkg:npm/jest-a@1.0.0", List.of(), null);
		depends(bom, "pkg:npm/react@18.0.0", List.of("pkg:npm/jest@29.0.0", "pkg:npm/lodash@4.0.0",
				"pkg:npm/jest-a@1.0.0"), List.of("pkg:npm/jest@29.0.0", "pkg:npm/lodash@4.0.0"));
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);

		drop(bom);

		ArrayNode deps = (ArrayNode) bom.get("dependencies");
		assertEquals(1, deps.size());
		assertEquals("pkg:npm/react@18.0.0", deps.get(0).get("ref").asText());
		assertEquals(List.of("pkg:npm/lodash@4.0.0"), texts(deps.get(0).get("dependsOn")));
		assertEquals(List.of("pkg:npm/lodash@4.0.0"), texts(deps.get(0).get("provides")));
	}

	private static List<String> texts(JsonNode array) {
		List<String> out = new ArrayList<>();
		array.forEach(n -> out.add(n.asText()));
		return out;
	}

	@Test
	void theRootAMissingSbomNodeAReleaseNodeAndAKeylessNodeAreNeverRemoved() {
		ObjectNode bom = bom();
		((ObjectNode) bom.get("metadata")).putObject("component").put("purl", "pkg:npm/root@1.0.0");
		ObjectNode missing = add(bom, "pkg:npm/missing@1.0.0");
		property(missing, "reliza:sbom:missing", "true");
		ObjectNode release = add(bom, "pkg:npm/release@1.0.0");
		property(release, "reliza:export:releaseNode", "true");
		ObjectNode keyless = ((ArrayNode) bom.get("components")).addObject().put("type", "library").put("name", "x");
		classify("pkg:npm/root@1.0.0", ComponentClassification.DEV);
		classify("pkg:npm/missing@1.0.0", ComponentClassification.DEV);
		classify("pkg:npm/release@1.0.0", ComponentClassification.DEV);
		ObjectNode before = bom.deepCopy();

		Excluded e = drop(bom);

		assertEquals(Excluded.NONE, e);
		assertEquals(before, bom);
		assertTrue(((ArrayNode) bom.get("components")).size() == 3 && keyless == bom.get("components").get(2));
		assertNull(count(bom));
	}

	@Test
	void aReleaseNodeStampOtherThanTrueDoesNotProtectTheNode() {
		ObjectNode bom = bom();
		ObjectNode stamped = add(bom, "pkg:npm/release@1.0.0");
		property(stamped, "reliza:export:releaseNode", "false");
		classify("pkg:npm/release@1.0.0", ComponentClassification.DEV);

		assertEquals(new Excluded(List.of("pkg:npm/release@1.0.0"), 1), drop(bom));
		assertEquals(List.of(), purls(bom));
	}

	@Test
	void theChildrenOfAProtectedNodeAreStillVisited() {
		ObjectNode bom = bom();
		ObjectNode release = add(bom, "pkg:npm/release@1.0.0");
		property(release, "reliza:export:releaseNode", "true");
		nested(release, "pkg:npm/jest@29.0.0");
		classify("pkg:npm/release@1.0.0", ComponentClassification.DEV);
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);

		assertEquals(new Excluded(List.of("pkg:npm/jest@29.0.0"), 1), drop(bom));
		assertEquals(List.of("pkg:npm/release@1.0.0"), purls(bom));
	}

	@Test
	void anEncodingVariantIsRemovedThroughItsRowAndRecordedByTheRowSpelling() {
		ObjectNode bom = bom();
		ObjectNode variant = add(bom, "pkg:deb/debian/libfoo@1.2+dfsg-1");
		String nodeKey = SupportBomInjector.componentKey(variant);
		String rowKey = "pkg:deb/debian/libfoo@1.2%2Bdfsg-1";
		rowKeys.put(nodeKey, rowKey);
		classify(rowKey, ComponentClassification.DEV);

		Excluded e = drop(bom);

		assertEquals(new Excluded(List.of(rowKey), 1), e);
		assertEquals(List.of(), purls(bom));
	}

	@Test
	void theCountIsAppendedToMetadataPropertiesAndCreatedWhenAbsent() {
		ObjectNode bom = bom();
		add(bom, "pkg:npm/jest@29.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);
		drop(bom);
		ArrayNode props = (ArrayNode) bom.get("metadata").get("properties");
		assertEquals(2, props.size());
		assertEquals(PROPERTY, props.get(1).get("name").asText());
		assertEquals("1", props.get(1).get("value").asText());

		ObjectNode bare = Utils.OM.createObjectNode().put("bomFormat", "CycloneDX");
		add(bare.putArray("components"), "pkg:npm/jest@29.0.0");
		drop(bare);
		assertEquals("1", count(bare));
		assertEquals(1, bare.get("metadata").get("properties").size());
	}

	@Test
	void withoutADevNodeOnlyTheForgedCopiesGo() {
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "pkg:npm/react@18.0.0");
		property(a, PROPERTY, "7");
		property(a, "keep", "me");
		property((ObjectNode) bom.get("metadata"), PROPERTY, "9");
		classify("pkg:npm/react@18.0.0", ComponentClassification.RUNTIME);
		ObjectNode expected = bom.deepCopy();
		SupportBomInjector.stripPropertiesNamedEverywhere(expected, Set.of(PROPERTY));

		Excluded e = drop(bom);

		assertEquals(Excluded.NONE, e);
		assertEquals(expected, bom);
		assertNull(count(bom));
		assertFalse(bom.toString().contains(PROPERTY));
		assertTrue(bom.toString().contains("devComponentsExcluded"));
	}

	@Test
	void aForgedCopyIsReplacedByTheSeamsOwnCount() {
		ObjectNode bom = bom();
		property((ObjectNode) bom.get("metadata"), PROPERTY, "9");
		add(bom, "pkg:npm/jest@29.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);
		drop(bom);
		assertEquals(1, bom.toString().split(PROPERTY, -1).length - 1);
		assertEquals("1", count(bom));
	}

	@Test
	void twoDevNodesOfOneKeyAreBothRemovedAndTheKeyRecordedOnce() {
		ObjectNode bom = bom();
		add(bom, "pkg:npm/jest@29.0.0");
		ObjectNode parent = add(bom, "pkg:npm/react@18.0.0");
		nested(parent, "pkg:npm/jest@29.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);

		assertEquals(new Excluded(List.of("pkg:npm/jest@29.0.0"), 2), drop(bom));
		assertEquals(List.of("pkg:npm/react@18.0.0"), purls(bom));
		assertEquals(0, parent.get("components").size());
	}

	// ---- FDAW-280 4.1 S2: the INCLUDE mode, and remove's strip of the included statement ----

	private static final String INCLUDED = SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY;

	private static String metadataValue(JsonNode bom, String name) {
		for (JsonNode p : bom.path("metadata").path("properties")) {
			if (name.equals(p.path("name").asText())) return p.path("value").asText();
		}
		return null;
	}

	private static ObjectNode withoutMetadata(ObjectNode bom) {
		ObjectNode copy = bom.deepCopy();
		copy.remove("metadata");
		return copy;
	}

	private int include(JsonNode bom) {
		return OverlayClassificationExclusion.include(bom, OverlayClassificationExclusion.plan(bom, rowKeyOf(), effective));
	}

	@Test
	void includeCountsADevNodeWithItsNestedComponentsAndEditsNoComponentOrEdge() {
		ObjectNode bom = bom();
		ObjectNode dev = add(bom, "pkg:npm/jest@29.0.0");
		nested(dev, "pkg:npm/jest-a@1.0.0");
		nested(dev, "pkg:npm/jest-b@1.0.0");
		add(bom, "pkg:npm/react@18.0.0");
		depends(bom, "pkg:npm/react@18.0.0", List.of("pkg:npm/jest@29.0.0"), List.of("pkg:npm/jest-a@1.0.0"));
		depends(bom, "pkg:npm/jest@29.0.0", List.of("pkg:npm/jest-b@1.0.0"), null);
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);
		classify("pkg:npm/jest-a@1.0.0", ComponentClassification.DEV);
		ObjectNode before = withoutMetadata(bom);

		assertEquals(3, include(bom));

		assertEquals("3", metadataValue(bom, INCLUDED));
		assertNull(metadataValue(bom, PROPERTY));
		assertEquals(before, withoutMetadata(bom));
		assertEquals(List.of("pkg:npm/jest@29.0.0", "pkg:npm/jest-a@1.0.0", "pkg:npm/jest-b@1.0.0",
				"pkg:npm/react@18.0.0"), purls(bom));
		assertTrue(bom.toString().contains("devComponentsExcluded"));
	}

	@Test
	void includeRemovesForgedCopiesOfBothNamesBeforeWritingItsOwn() {
		ObjectNode bom = bom();
		ObjectNode dev = add(bom, "pkg:npm/jest@29.0.0");
		property(dev, INCLUDED, "7");
		property(dev, PROPERTY, "8");
		property(dev, "keep", "me");
		property((ObjectNode) bom.get("metadata"), INCLUDED, "9");
		property((ObjectNode) bom.get("metadata"), PROPERTY, "9");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);

		assertEquals(1, include(bom));

		assertEquals(1, bom.toString().split(INCLUDED, -1).length - 1);
		assertEquals("1", metadataValue(bom, INCLUDED));
		assertFalse(bom.toString().contains(PROPERTY));
		assertTrue(bom.toString().contains("keep"));
	}

	@Test
	void includeOnAnEmptyPlanAnswersZeroWritesNothingAndStillRemovesForgedCopies() {
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "pkg:npm/react@18.0.0");
		property(a, INCLUDED, "7");
		property(a, PROPERTY, "7");
		property((ObjectNode) bom.get("metadata"), INCLUDED, "9");
		property((ObjectNode) bom.get("metadata"), PROPERTY, "9");
		classify("pkg:npm/react@18.0.0", ComponentClassification.RUNTIME);
		ObjectNode expected = bom.deepCopy();
		SupportBomInjector.stripPropertiesNamedEverywhere(expected, Set.of(PROPERTY, INCLUDED));

		assertEquals(0, include(bom));

		assertEquals(expected, bom);
		assertFalse(bom.toString().contains(INCLUDED));
		assertFalse(bom.toString().contains(PROPERTY));
	}

	@Test
	void removeAlsoRemovesAForgedIncludedStatementAndNeverWritesIt() {
		ObjectNode bom = bom();
		ObjectNode a = add(bom, "pkg:npm/react@18.0.0");
		property(a, INCLUDED, "7");
		property((ObjectNode) bom.get("metadata"), INCLUDED, "9");
		add(bom, "pkg:npm/jest@29.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);

		assertEquals(1, drop(bom).nodes());

		assertFalse(bom.toString().contains(INCLUDED));
		assertEquals("1", count(bom));

		ObjectNode noDev = bom();
		property(add(noDev, "pkg:npm/react@18.0.0"), INCLUDED, "7");
		property((ObjectNode) noDev.get("metadata"), INCLUDED, "9");
		assertEquals(Excluded.NONE, drop(noDev));
		assertFalse(noDev.toString().contains(INCLUDED));
	}

	@Test
	void thePlanReadsOnlyAndNamesTheTopNodes() {
		ObjectNode bom = bom();
		ObjectNode dev = add(bom, "pkg:npm/jest@29.0.0");
		nested(dev, "pkg:npm/jest-a@1.0.0");
		classify("pkg:npm/jest@29.0.0", ComponentClassification.DEV);
		ObjectNode before = bom.deepCopy();

		Plan plan = OverlayClassificationExclusion.plan(bom, rowKeyOf(), effective);

		assertEquals(before, bom);
		assertEquals(List.of("pkg:npm/jest@29.0.0"), plan.keys());
		assertEquals(1, plan.nodes().size());
		assertSame(dev, plan.nodes().get(0));
		assertSame(Plan.NONE, OverlayClassificationExclusion.plan(bom(), rowKeyOf(), effective));
	}
}
