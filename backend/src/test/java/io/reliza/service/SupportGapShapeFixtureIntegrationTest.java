/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.LevelOfSupport;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;

/**
 * FDAW-22 row 9 (3.8, REQ-417): the validation shapes of the GlucoView 2.4.0 FDA package SBOM and the ReARM Pro
 * 26.11.31 release SBOM, reproduced with synthetic names ({@code pkg:<type>/<ns-i>/<c-j>@1.0.0}) from the
 * design's table: the all-missing numbers "before rules are built", then one TYPE support rule on npm, drained.
 * No name or version of either SBOM is in this file.
 */
class SupportGapShapeFixtureIntegrationTest extends SupportGapTestBase {

	/** One purl type of a shape: its components without a namespace and the sizes of its namespaces. */
	record TypeShape(String type, int noNamespace, int[] namespaceSizes) {
		int total() {
			int t = noNamespace;
			for (int s : namespaceSizes) t += s;
			return t;
		}
	}

	/** {@code n} copies of {@code size}. */
	static int[] times(int n, int size) {
		int[] out = new int[n];
		java.util.Arrays.fill(out, size);
		return out;
	}

	static int[] concat(int[]... parts) {
		return java.util.Arrays.stream(parts).flatMapToInt(java.util.Arrays::stream).toArray();
	}

	static List<String> keysOf(List<TypeShape> shape) {
		List<String> keys = new ArrayList<>();
		for (TypeShape t : shape) {
			for (int j = 0; j < t.noNamespace(); j++) keys.add("pkg:" + t.type() + "/c-" + j + "@1.0.0");
			for (int i = 0; i < t.namespaceSizes().length; i++) {
				for (int j = 0; j < t.namespaceSizes()[i]; j++) {
					keys.add("pkg:" + t.type() + "/ns-" + i + "/c-" + j + "@1.0.0");
				}
			}
		}
		return keys;
	}

	/** GlucoView 2.4.0 (3.8): npm 462, pypi 10, generic 2; 474 components. */
	static List<TypeShape> glucoView() {
		return List.of(
				new TypeShape("npm", 328, concat(new int[] {34, 26, 23, 14, 13, 5}, times(2, 3), times(4, 2),
						times(5, 1))),
				new TypeShape("pypi", 10, new int[0]),
				new TypeShape("generic", 0, new int[] {2}));
	}

	/** ReARM Pro 26.11.31 (3.8): ten purl types, 303 namespaces; 2,116 components. */
	static List<TypeShape> rearmPro() {
		return List.of(
				new TypeShape("npm", 531, concat(new int[] {29, 27, 25, 21, 16, 15, 13}, times(2, 10), new int[] {9},
						times(3, 5), times(2, 4), times(3, 3), times(7, 2), times(16, 1))),
				new TypeShape("maven", 0, concat(new int[] {125, 64, 56, 37, 29, 17}, times(3, 14), times(3, 12),
						new int[] {9}, times(3, 8), times(3, 7), times(4, 6), times(5, 5), times(4, 4), times(19, 3),
						times(31, 2), times(103, 1))),
				new TypeShape("deb", 0, new int[] {281}),
				new TypeShape("golang", 1, concat(new int[] {12, 6, 5}, times(3, 4), times(3, 3), times(13, 2),
						times(50, 1))),
				new TypeShape("apk", 0, new int[] {110}),
				new TypeShape("rpm", 0, new int[] {56}),
				new TypeShape("generic", 0, new int[] {13, 9}),
				new TypeShape("oci", 7, new int[0]),
				new TypeShape("helm", 3, new int[0]),
				new TypeShape("pypi", 1, new int[0]));
	}

	private UUID releaseOfShape(List<TypeShape> shape) throws Exception {
		UUID release = newRelease();
		releaseOf(release, keysOf(shape).toArray(String[]::new));
		return release;
	}

	private static Map<String, Integer> byType(SupportGapFactSummary s) {
		Map<String, Integer> m = new LinkedHashMap<>();
		for (SupportGapGroup g : s.missingByType()) m.put(g.type(), g.count());
		return m;
	}

	private SupportGapFactSummary afterAnNpmRule(UUID release, int npm, SupportGapFactSummary before) {
		SbomOverlayRule rule = supportRule("npm community", typeMatcher("npm"),
				level(LevelOfSupport.ACTIVELY_MAINTAINED, null));
		drainUntilApplied(rule);
		SupportGapFactSummary after = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		SupportGapGroup g = only(after.sources(), SupportGapGroupKind.RULE);
		assertEquals(rule.getUuid(), g.rule().uuid());
		assertEquals(npm, g.count());
		assertEquals(before.missing() - npm, after.missing());
		assertEquals(before.total(), after.total());
		assertFalse(byType(after).containsKey("npm"));
		return after;
	}

	@Test
	void theGlucoViewShape() throws Exception {
		List<TypeShape> shape = glucoView();
		assertEquals(474, shape.stream().mapToInt(TypeShape::total).sum());
		UUID release = releaseOfShape(shape);
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		assertEquals(474, s.total());
		assertEquals(474, s.missing());
		assertEquals(Map.of("npm", 462, "pypi", 10, "generic", 2), byType(s));
		assertEquals(20, s.missingByNamespace().size());
		assertFalse(s.missingByNamespaceTruncated());
		SupportGapGroup npmNoNs = s.missingByNamespace().get(0);
		assertEquals(List.of(SupportGapNamespaceForm.NO_NAMESPACE, "npm", 328),
				List.of(npmNoNs.namespaceForm(), npmNoNs.type(), npmNoNs.count()));
		afterAnNpmRule(release, 462, s);
	}

	@Test
	void theReArmProShape() throws Exception {
		List<TypeShape> shape = rearmPro();
		assertEquals(2116, shape.stream().mapToInt(TypeShape::total).sum());
		assertEquals(303, shape.stream().mapToInt(t -> t.namespaceSizes().length).sum());
		UUID release = releaseOfShape(shape);
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		assertEquals(2116, s.total());
		assertEquals(2116, s.missing());
		assertEquals(10, s.missingByType().size());
		assertFalse(s.missingByTypeTruncated());
		assertEquals(768, byType(s).get("npm"));
		assertEquals(747, byType(s).get("maven"));
		assertEquals(100, s.missingByNamespace().size());
		assertTrue(s.missingByNamespaceTruncated());
		assertEquals(531, s.missingByNamespace().get(0).count(), "npm without a namespace first");
		assertEquals(1871, s.missingByNamespace().stream().mapToInt(SupportGapGroup::count).sum());
		assertEquals(245, s.missingByNamespaceRest());
		assertEquals(208, s.missingByNamespaceRestGroups());
		afterAnNpmRule(release, 768, s);
	}
}
