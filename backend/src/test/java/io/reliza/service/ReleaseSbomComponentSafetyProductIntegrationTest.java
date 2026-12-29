/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;

/**
 * SAFE-70 I7 (d2, d15, d16; REQ-7012 to REQ-7014) on a product whose component releases hold a package
 * declared by one and not by another, a package declared only at the product's own scope, and a package
 * only in a release the caller may not read; and I10 (c), a component release whose own read reached its cap.
 */
class ReleaseSbomComponentSafetyProductIntegrationTest extends ReleaseSbomComponentSafetyTestBase {

	final String tag = UUID.randomUUID().toString().substring(0, 8);
	final String x = "pkg:generic/acme/x-" + tag + "@1.0.0";
	final String y = "pkg:generic/acme/y-" + tag + "@1.0.0";
	final String w = "pkg:generic/acme/w-" + tag + "@1.0.0";
	final String z = "pkg:generic/acme/z-" + tag + "@1.0.0";
	final String v = "pkg:generic/acme/v-" + tag + "@1.0.0";

	UUID comp1, comp3;
	ReleaseData p, c1, c2, c3;

	/**
	 * Product P over C1 (X, Y), C2 (X, W, V) and C3 (Z, V), each with its own root. X is declared at C1's
	 * COMPONENT scope, Y at C1's RELEASE scope, W at P's RELEASE scope, Z at C3's COMPONENT scope with a
	 * staged upload for Z on C3; V has no level.
	 */
	void product() throws Exception {
		UUID product = component("Product P", ComponentType.PRODUCT);
		comp1 = component("C1", ComponentType.COMPONENT);
		UUID comp2 = component("C2", ComponentType.COMPONENT);
		comp3 = component("C3", ComponentType.COMPONENT);
		c1 = release(comp1, "1.0.0");
		c2 = release(comp2, "1.0.0");
		c3 = release(comp3, "1.0.0");
		sbom(c1.getUuid(), "pkg:generic/acme/root1-" + tag + "@1.0.0", x, y);
		sbom(c2.getUuid(), "pkg:generic/acme/root2-" + tag + "@1.0.0", x, w, v);
		sbom(c3.getUuid(), "pkg:generic/acme/root3-" + tag + "@1.0.0", z, v);
		p = release(product, "1.0.0", c1.getUuid(), c2.getUuid(), c3.getUuid());
		record(AnalysisScope.COMPONENT, comp1, c1, x, "B", 1);
		record(AnalysisScope.RELEASE, c1.getUuid(), c1, y, "A", 0);
		record(AnalysisScope.RELEASE, p.getUuid(), p, w, "C", 2);
		record(AnalysisScope.COMPONENT, comp3, c3, z, "C", 2);
		stage(c3, z);
	}

	static int undeclared(Map<String, Object> view) {
		return (Integer) view.get("undeclaredComponentCount");
	}

	static void assertLevel(Map<String, Object> row, String level, String what) {
		assertEquals(List.of(level), levels(row).stream().map(l -> l.get("level")).toList(), what);
	}

	@Test
	void aHolderWithAHiddenComponentReleaseGetsTheTabsVerdicts() throws Exception {
		product();
		UserData h = releaseHolder(FAR, p, c1, c2);
		Map<String, Object> all = page(h, p.getUuid(), null, null);
		Map<String, Map<String, Object>> rows = rows(items(all));
		assertEquals(5, total(all), "X, Y, W, Z, V; the roots have no row");
		assertSafety(rows.get(x), "UNDECLARED", 1, false, "X: C2 holds it undeclared");
		assertLevel(rows.get(x), "B", "X lists C1's level");
		assertSafety(rows.get(y), "DECLARED", 1, false, "Y");
		assertSafety(rows.get(w), "UNDECLARED", 1, false, "W: the product's own level covers nothing");
		assertLevel(rows.get(w), "C", "W lists P's level");
		assertSafety(rows.get(z), "NOT_COUNTED", 0, false, "Z: only in hidden C3, its level and upload left out");
		assertSafety(rows.get(v), "UNDECLARED", 0, false, "V: C2 holds it undeclared, C3 is not consulted");
		assertTrue(reasons(all).contains("HIDDEN_RELEASES"), String.valueOf(reasons(all)));

		assertEquals(List.of(y), purls(page(h, p.getUuid(), null, "DECLARED")));
		Map<String, Object> undeclaredPage = page(h, p.getUuid(), null, "UNDECLARED");
		assertEquals(List.of(v, w, x), purls(undeclaredPage));
		int notCounted = 1;
		assertEquals(total(all), total(page(h, p.getUuid(), null, "DECLARED")) + total(undeclaredPage) + notCounted,
				"DECLARED + UNDECLARED + NOT_COUNTED = ALL");
		assertEquals(undeclared(view(h, p)) - 2, total(undeclaredPage), "d16: minus the roots of C1 and C2");
	}

	@Test
	void anOrganizationReaderSeesEveryComponentRelease() throws Exception {
		product();
		UserData reader = orgReader();
		Map<String, Object> all = page(reader, p.getUuid(), null, null);
		Map<String, Map<String, Object>> rows = rows(items(all));
		assertSafety(rows.get(z), "DECLARED", 1, true, "Z: C3's level, and its staged upload pending");
		assertSafety(rows.get(v), "UNDECLARED", 0, false, "V");
		assertFalse(reasons(all).contains("HIDDEN_RELEASES"));
		assertEquals(List.of(y, z), purls(page(reader, p.getUuid(), null, "DECLARED")));
		Map<String, Object> undeclaredPage = page(reader, p.getUuid(), null, "UNDECLARED");
		assertEquals(3, total(undeclaredPage));
		assertEquals(undeclared(view(reader, p)) - 3, total(undeclaredPage), "d16: minus the three roots");
	}

	@Test
	void aHolderOfOnlyTheThirdReleaseCountsOnlyIt() throws Exception {
		product();
		UserData h2 = releaseHolder(FAR, p, c3);
		Map<String, Map<String, Object>> rows = rows(items(page(h2, p.getUuid(), null, null)));
		assertSafety(rows.get(x), "NOT_COUNTED", 0, false, "X: C1's level left out");
		assertSafety(rows.get(y), "NOT_COUNTED", 0, false, "Y: C1's level left out");
		assertSafety(rows.get(w), "NOT_COUNTED", 1, false, "W: P's own level listed");
		assertLevel(rows.get(w), "C", "W");
		assertSafety(rows.get(v), "UNDECLARED", 0, false, "V: C3 holds it undeclared");
		assertSafety(rows.get(z), "DECLARED", 1, true, "Z");
	}

	@Test
	void aComponentReleaseWhoseReadReachedItsCapJudgesOnlyWhatItCovers() throws Exception {
		UUID comp = component("Capped", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		sbom(r.getUuid(), null, x, y, v);
		record(AnalysisScope.COMPONENT, comp, r, x, "B", 1);
		ReadCapStub.readCapAt(safetyContextSpy, org.getUuid(), r.getUuid());
		UserData reader = orgReader();
		Map<String, Object> all = page(reader, r.getUuid(), null, null);
		Map<String, Map<String, Object>> rows = rows(items(all));
		assertSafety(rows.get(x), "DECLARED", 1, false, "covered");
		assertSafety(rows.get(y), "NOT_COUNTED", 0, false, "uncovered under a cut read");
		assertTrue(reasons(all).contains("READ_CAP"));
		assertEquals(0, total(page(reader, r.getUuid(), null, "UNDECLARED")));
		assertEquals(List.of(x), purls(page(reader, r.getUuid(), null, "DECLARED")));
	}
}
