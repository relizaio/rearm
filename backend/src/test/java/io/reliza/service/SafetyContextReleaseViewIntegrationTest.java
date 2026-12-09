/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.SafetyContextReleaseViewService.ReleaseView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * SAFE-4 i1, i2, i3, i5, i6, i7 (inventory pending), i10: the device view of a product release
 * (architecture 3.5, 3.11; REQ-401 to REQ-406). Fixture in {@link SafetyContextReleaseViewTestBase}.
 */
class SafetyContextReleaseViewIntegrationTest extends SafetyContextReleaseViewTestBase {

	@Test
	void i1ProductViewListsEachComponentReleaseLevelNamingItsRelease() throws Exception {
		Pump p = pump();
		Map<String, Object> view = view(orgReader(), p.p1);
		assertEquals(Boolean.TRUE, view.get("productView"));
		assertEquals(p.p1.getUuid().toString(), view.get("release"));
		List<Map<String, Object>> rows = rows(view);
		assertEquals(List.of(p.c1.getUuid() + "/" + p.rC.getUuid(), p.a2.getUuid() + "/" + p.rA.getUuid()), keys(rows),
			"p1 has no row of its own; then Firmware before Shell");
		Map<String, Object> c = rows.get(0);
		assertEquals("Class C", c.get("levelRaw"));
		assertEquals("1.0.0", c.get("appliesToReleaseVersion"));
		assertEquals(p.firmware.toString(), c.get("appliesToComponent"));
		assertTrue(((String) c.get("appliesToComponentName")).startsWith("Firmware-"));
		assertEquals(Boolean.FALSE, c.get("appliesToReleaseArchived"));
		Map<String, Object> a = rows.get(1);
		assertEquals("2.0.0", a.get("appliesToReleaseVersion"));
		assertTrue(((String) a.get("appliesToComponentName")).startsWith("Shell-"));
		assertSummary(view, "Class C", 1, 1);
		assertEquals(2, summary(view, IEC).get("levelRank"));
		assertEquals(Boolean.TRUE, view.get("complete"));
		assertEquals(List.of(), view.get("incompleteReasons"));
		assertEquals(2, view.get("totalRows"));
		assertEquals(3, view.get("constituentReleaseCount"));
		assertEquals(3, view.get("evaluatedReleaseCount"));
	}

	@Test
	void i2WorldWConstituentOrderAndSections() throws Exception {
		World w = world();
		Map<String, Object> view = view(orgReader(), w.p1);
		assertEquals(7, view.get("constituentReleaseCount"), "x4 is dropped, c1 is listed once");
		assertEquals(7, view.get("evaluatedReleaseCount"));
		List<Map<String, Object>> rows = rows(view);
		assertEquals(10, rows.size());
		assertEquals(10, view.get("totalRows"));
		assertEquals(expected(w.order()), keys(rows));
		List<String> sections = new ArrayList<>();
		for (Map<String, Object> m : rows) {
			String r = (String) m.get("appliesToRelease");
			if (sections.isEmpty() || !sections.get(sections.size() - 1).equals(r)) sections.add(r);
		}
		assertEquals(w.order().stream().map(rd -> rd.getUuid().toString()).toList(), sections,
			"one section per constituent, in the order of 3.11");
		int[] perConstituent = {1, 1, 1, 2, 2, 1, 2};
		for (int i = 0; i < perConstituent.length; i++) {
			assertEquals(perConstituent[i], count(rows, w.order().get(i)), "rows of constituent " + i);
		}
		assertFalse(rows.stream().anyMatch(m -> w.x4.toString().equals(m.get("appliesToRelease"))));
		for (Map<String, Object> m : rows) {
			boolean archived = w.a5.getUuid().toString().equals(m.get("appliesToRelease"));
			assertEquals(archived, m.get("appliesToReleaseArchived"), "only a5 is archived");
		}
		Map<String, Object> rH = rows.stream().filter(m -> w.rH.getUuid().toString().equals(m.get("uuid"))).findFirst()
			.orElseThrow();
		assertEquals(w.rC.getUuid().toString(), rH.get("overridesRecordUuid"), "on c1h the BRANCH row names rC");
		assertSummary(view, "Class C", 2, 2);
		assertEquals(Boolean.TRUE, view.get("complete"));
	}

	@Test
	void i3EachConstituentSectionEqualsThatReleasesOwnRecords() throws Exception {
		World w = world();
		UserData reader = orgReader();
		List<Map<String, Object>> rows = rows(view(reader, w.p1));
		for (ReleaseData n : w.order()) {
			// For a product N (p1, np1) getSafetyContextRecordsByRelease is N's own device view; N's own
			// section is the rows that apply to N.
			List<String> own = records(reader, n).stream()
				.filter(m -> n.getUuid().toString().equals(m.get("appliesToRelease"))).map(this::shape).toList();
			List<String> section = rows.stream()
				.filter(m -> n.getUuid().toString().equals(m.get("appliesToRelease"))).map(this::shape).toList();
			assertFalse(own.isEmpty(), "every constituent of W has a row");
			assertEquals(own, section, "section of " + n.getVersion());
		}
	}

	private String shape(Map<String, Object> m) {
		return m.get("uuid") + "|" + m.get("carried") + "|" + m.get("shownForPurl") + "|" + m.get("overridesRecordUuid");
	}

	@Test
	void i5HiddenClassCLeavesNoTraceInTheSafetyReads() throws Exception {
		Pump p = pump();
		User u = member();
		grant(u, PermissionScope.RELEASE, p.p1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, p.shell, FAR);
		UserData caller = reload(u);
		Map<String, Object> view = view(caller, p.p1);
		assertEquals(List.of(p.a2.getUuid() + "/" + p.rA.getUuid()), keys(rows(view)));
		assertSummary(view, "Class A", 1, 1);
		assertCounts(view, 1, 1, false, List.of("HIDDEN_RELEASES"));
		String viewJson = Utils.OM.writeValueAsString(view);
		String recordsJson = Utils.OM.writeValueAsString(records(caller, p.p1));
		for (String json : List.of(viewJson, recordsJson)) {
			assertFalse(json.contains("Class C"), json);
			assertFalse(json.contains(p.c1.getUuid().toString()), json);
			assertFalse(json.contains("Firmware"), json);
			assertFalse(json.contains(p.rC.getUuid().toString()), json);
		}
	}

	@Test
	void i6ConstituentsBeyondTheCapAreNotEvaluated() throws Exception {
		UUID product = component("Capped", ComponentType.PRODUCT);
		List<ReleaseData> deps = new ArrayList<>();
		List<UUID> parents = new ArrayList<>();
		for (String name : List.of("e-five", "a-one", "d-four", "b-two", "c-three")) {
			UUID comp = component(name, ComponentType.COMPONENT);
			ReleaseData rd = release(comp, "1.0.0");
			String purl = "pkg:generic/acme/" + name + "@1.0.0";
			inventory(rd, purl);
			record(AnalysisScope.COMPONENT, comp, rd, purl, name, "Class B", 1);
			deps.add(rd);
			parents.add(rd.getUuid());
		}
		ReleaseData p = release(product, "1.0.0", parents.toArray(new UUID[0]));
		inventory(p);
		ReleaseReadability all = authorizationService.releaseReadability(orgReader(), org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		ReleaseView v = releaseViewService.view(org.getUuid(), p, all, false, 0, 0, 3);
		assertEquals(6, v.constituentReleaseCount());
		assertEquals(3, v.evaluatedReleaseCount());
		assertEquals(List.of(SafetyViewIncompleteReason.CONSTITUENT_CAP), v.incompleteReasons());
		assertFalse(v.complete());
		// p (no inventory, no row), then a-one and b-two: the first three of the order.
		assertEquals(List.of(deps.get(1).getUuid(), deps.get(3).getUuid()),
			v.rows().stream().map(r -> r.release().getUuid()).toList());

		ReleaseView full = releaseViewService.view(org.getUuid(), p, all, false, 0, 0);
		assertEquals(6, full.evaluatedReleaseCount());
		assertTrue(full.complete());
		assertEquals(5, full.totalRows());
	}

	@Test
	void i7InventoryPendingCountsOnlyVisibleReleases() throws Exception {
		Pump p = pump();
		inventory(p.a2, true, SHELL);
		Map<String, Object> visible = view(orgReader(), p.p1);
		assertCounts(visible, 0, 0, false, List.of("INVENTORY_PENDING"));
		assertEquals(1, visible.get("pendingInventoryReleaseCount"));

		inventory(p.a2, false, SHELL);
		inventory(p.c1, true, FW);
		User u = member();
		grant(u, PermissionScope.RELEASE, p.p1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, p.shell, FAR);
		Map<String, Object> hidden = view(reload(u), p.p1);
		assertCounts(hidden, 1, 1, false, List.of("HIDDEN_RELEASES"));
		assertEquals(0, hidden.get("pendingInventoryReleaseCount"), "a hidden release's state is not reported");
	}

	@Test
	void i10ConstituentOrderIsLocaleFree() throws Exception {
		UUID product = component("Ordered", ComponentType.PRODUCT);
		List<UUID> parents = new ArrayList<>();
		// "Juno" separates Locale.ROOT from Turkish: "Iota" lower-cases to a dotless i under "tr",
		// which sorts after "juno"; under Locale.ROOT "iota" sorts before it.
		for (String name : List.of("beta", "Alpha", "Juno", "alpha2", "Iota")) {
			UUID comp = component(name, ComponentType.COMPONENT);
			ReleaseData rd = release(comp, "1.0.0");
			String purl = "pkg:generic/acme/" + name.toLowerCase(Locale.ROOT) + "@1.0.0";
			inventory(rd, purl);
			record(AnalysisScope.COMPONENT, comp, rd, purl, name, "Class A", 0);
			parents.add(rd.getUuid());
		}
		ReleaseData p = release(product, "1.0.0", parents.toArray(new UUID[0]));
		inventory(p);
		ReleaseReadability all = authorizationService.releaseReadability(orgReader(), org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		Locale saved = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr"));
			List<String> names = releaseViewService.view(org.getUuid(), p, all, false, 0, 0).rows().stream()
				.map(ViewRow::componentName).map(n -> n.substring(0, n.indexOf('-'))).toList();
			assertEquals(List.of("Alpha", "alpha2", "beta", "Iota", "Juno"), names);
		} finally {
			Locale.setDefault(saved);
		}
	}
}
