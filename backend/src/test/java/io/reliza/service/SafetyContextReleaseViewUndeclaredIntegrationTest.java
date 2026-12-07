/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import graphql.ExecutionResult;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.SafetyContextService.ReleaseLevels;

/**
 * SAFE-56 b1 to b9, b12 to b14: the release view's package counts ({@code inventoryComponentCount},
 * {@code undeclaredComponentCount}) and creation instant ({@code releaseCreatedAt}), architecture
 * round 4 sections 3.1, 3.2 and 3.6 (REQ-5600 to REQ-5604). Fixture D of 3.6 is {@link #device()};
 * b14 uses world W of {@link SafetyContextReleaseViewTestBase}.
 */
class SafetyContextReleaseViewUndeclaredIntegrationTest extends SafetyContextReleaseViewTestBase {

	static final String X = "pkg:generic/acme/x@1.0.0";
	static final String Y = "pkg:generic/acme/y@1.0.0";
	static final String Z = "pkg:generic/acme/z@1.0.0";
	static final String W = "pkg:generic/acme/w@1.0.0";
	/** X's package at 2.0.0 (fixture A2 of o8). */
	static final String X2 = "pkg:generic/acme/x@2.0.0";
	static final String ISO = "ISO-26262";
	static final String VIEW_WITH_SUPERSEDED = VIEW.replace("limit: $l)", "limit: $l, includeSuperseded: true)");

	@MockitoSpyBean SafetyContextService spiedSafetyContextService;

	/** Fixture D of 3.6: product P over component releases A and B. */
	final class Device {
		UUID product, alpha, beta;
		ReleaseData p, a, b;
		SafetyContextRecordData rX, rY, rW;
	}

	Device device() throws Exception {
		Device d = new Device();
		d.product = component("Device", ComponentType.PRODUCT);
		d.alpha = component("Alpha", ComponentType.COMPONENT);
		d.beta = component("Beta", ComponentType.COMPONENT);
		d.a = release(d.alpha, "1.0.0");
		d.b = release(d.beta, "1.0.0");
		d.p = release(d.product, "1.0.0", d.a.getUuid(), d.b.getUuid());
		inventory(d.a, X, Y, Z);
		inventory(d.b, Y, W);
		inventory(d.p, X, Y, Z, W);
		d.rX = record(AnalysisScope.COMPONENT, d.alpha, d.a, X, "x", "Class B", 1);
		d.rY = record(AnalysisScope.COMPONENT, d.alpha, d.a, Y, "y", "Class A", 0);
		d.rW = record(AnalysisScope.COMPONENT, d.beta, d.b, W, "w", "Class C", 2);
		return d;
	}

	/** The o4 reader: Finding Analysis read on P (RELEASE) and on Beta (COMPONENT) only. */
	UserData betaReader(Device d) throws Exception {
		User u = member();
		grant(u, PermissionScope.RELEASE, d.p.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, d.beta, FAR);
		return reload(u);
	}

	static void assertPackages(Map<String, Object> view, Integer inventory, Integer undeclared, String what) {
		assertEquals(inventory, view.get("inventoryComponentCount"), what + ": inventoryComponentCount");
		assertEquals(undeclared, view.get("undeclaredComponentCount"), what + ": undeclaredComponentCount");
	}

	@SuppressWarnings("unchecked")
	static List<String> reasons(Map<String, Object> view) {
		return (List<String>) view.get("incompleteReasons");
	}

	@Test
	void b1CountsOverTheComponentReleasesOfTheDevice() throws Exception {
		Device d = device();
		UserData reader = orgReader();
		Map<String, Object> p = view(reader, d.p);
		assertPackages(p, 4, 2, "P: Z has no row in A, Y none in B");
		assertEquals(3, p.get("totalRows"));
		assertSummary(p, "Class C", 1, 1);
		Map<String, Object> a = view(reader, d.a);
		assertPackages(a, 3, 1, "A: Z");
		assertEquals(2, a.get("totalRows"));
		assertSummary(a, "Class B", 1, 1);
		Map<String, Object> b = view(reader, d.b);
		assertPackages(b, 2, 1, "B: Y");
		assertEquals(1, b.get("totalRows"));
		assertSummary(b, "Class C", 1, 1);
	}

	@Test
	void b2HiddenComponentReleaseAddsNothingToTheCount() throws Exception {
		Device d = device();
		UserData caller = betaReader(d);
		Map<String, Object> before = view(caller, d.p);
		assertPackages(before, 2, 1, "only B counts");
		assertCounts(before, 1, 2, false, List.of("HIDDEN_RELEASES"));
		SafetyContextRecordData rZ = record(AnalysisScope.COMPONENT, d.alpha, d.a, Z, "z", "Class C", 2);
		Map<String, Object> after = view(caller, d.p);
		assertPackages(after, 2, 1, "a record on hidden A changes nothing");
		String json = Utils.OM.writeValueAsString(after);
		assertFalse(json.contains("Alpha-"), json);
		assertFalse(json.contains(d.alpha.toString()), json);
		assertFalse(json.contains(d.a.getUuid().toString()), json);
		assertFalse(json.contains(Z), json);
		assertFalse(json.contains(rZ.getUuid().toString()), json);
	}

	@Test
	void b3OrgReaderCountsTheNewRecord() throws Exception {
		Device d = device();
		record(AnalysisScope.COMPONENT, d.alpha, d.a, Z, "z", "Class C", 2);
		assertPackages(view(orgReader(), d.p), 4, 1, "Y in B only");
	}

	@Test
	void b4SupersededRecordNeverCovers() throws Exception {
		Device d = device();
		SafetyContextRecordData sZ = record(AnalysisScope.COMPONENT, d.alpha, d.a, Z, "z", "Class C", 2,
			r -> r.setStatus(RecordStatus.SUPERSEDED));
		UserData reader = orgReader();
		Map<String, Object> shown = view(reader, d.a);
		assertPackages(shown, 3, 1, "includeSuperseded false");
		assertFalse(rows(shown).stream().anyMatch(m -> sZ.getUuid().toString().equals(m.get("uuid"))));
		Map<String, Object> all = data(as(reader, VIEW_WITH_SUPERSEDED, d.a), "getSafetyContextReleaseView");
		assertPackages(all, 3, 1, "includeSuperseded true");
		Map<String, Object> row = rows(all).stream().filter(m -> sZ.getUuid().toString().equals(m.get("uuid")))
			.findFirst().orElseThrow(() -> new AssertionError("the superseded row is listed: " + rows(all)));
		assertEquals("SUPERSEDED", row.get("recordStatus"));
	}

	@Test
	void b5CarriedRowDoesNotCoverButAnOwnRowOnAnotherLineDoes() throws Exception {
		Device d = device();
		ReleaseData a2 = release(d.alpha, "2.0.0");
		inventory(a2, X2);
		UserData reader = orgReader();

		Map<String, Object> carried = view(reader, a2);
		List<Map<String, Object>> rows = rows(carried);
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(d.rX.getUuid().toString(), rows.get(0).get("uuid"));
		assertEquals(Boolean.TRUE, rows.get(0).get("carried"));
		assertEquals(X2, rows.get(0).get("shownForPurl"));
		assertPackages(carried, 1, 1, "a carried row does not cover (F-1)");

		SafetyContextRecordData iso = record(AnalysisScope.COMPONENT, d.alpha, a2, X2, "x", "ASIL B", 2,
			r -> r.setSchemeKey(ISO));
		Map<String, Object> mixed = view(reader, a2);
		rows = rows(mixed);
		assertEquals(2, rows.size(), rows.toString());
		Map<String, Object> own = rows.stream().filter(m -> iso.getUuid().toString().equals(m.get("uuid"))).findFirst()
			.orElseThrow();
		assertEquals(Boolean.FALSE, own.get("carried"));
		assertEquals(ISO, own.get("schemeKey"));
		Map<String, Object> rx = rows.stream().filter(m -> d.rX.getUuid().toString().equals(m.get("uuid"))).findFirst()
			.orElseThrow();
		assertEquals(Boolean.TRUE, rx.get("carried"));
		assertEquals(X2, rx.get("shownForPurl"));
		assertPackages(mixed, 1, 0, "an own row covers the package, other lines carried (F-4)");

		record(AnalysisScope.COMPONENT, d.alpha, a2, X2, "x", "Class B", 1);
		Map<String, Object> exact = view(reader, a2);
		assertTrue(rows(exact).stream().noneMatch(m -> Boolean.TRUE.equals(m.get("carried"))), rows(exact).toString());
		assertPackages(exact, 1, 0, "both lines exact");
	}

	@Test
	void b6ReadCapNullsBothCounts() throws Exception {
		Device d = device();
		doAnswer(inv -> {
			ReleaseLevels real = (ReleaseLevels) inv.callRealMethod();
			return new ReleaseLevels(real.levels(), true, real.inventoryPending(), 0, real.inventorySbomPurls());
		}).when(spiedSafetyContextService).appliedFor(eq(org.getUuid()),
			argThat(n -> n != null && d.a.getUuid().equals(n.getUuid())), anyBoolean());
		UserData reader = orgReader();
		for (ReleaseData r : List.of(d.p, d.a)) {
			Map<String, Object> v = view(reader, r);
			assertPackages(v, null, null, "READ_CAP on A, view of " + r.getVersion());
			assertTrue(reasons(v).contains("READ_CAP"), reasons(v).toString());
		}
		reset(spiedSafetyContextService);
		assertPackages(view(reader, d.p), 4, 2, "P without the cap");
		assertPackages(view(reader, d.a), 3, 1, "A without the cap");
	}

	@Test
	void b7EitherPurlFormCoversOnePackage() throws Exception {
		String p = "pkg:maven/org.example/lib@1.0+build.5";
		String canonical = Utils.canonicalizePurl(p);
		assertNotNull(canonical);
		assertNotEquals(p, canonical, "precondition: the two forms differ");
		UserData reader = orgReader();

		UUID storedCanonical = component("Canonical", ComponentType.COMPONENT);
		ReleaseData r1 = release(storedCanonical, "1.0.0");
		inventory(r1, p);
		record(AnalysisScope.COMPONENT, storedCanonical, r1, canonical, "lib", "Class B", 1);
		assertPackages(view(reader, r1), 1, 0, "record stored canonical");

		UUID storedAsIs = component("AsIs", ComponentType.COMPONENT);
		ReleaseData r2 = release(storedAsIs, "1.0.0");
		inventory(r2, p);
		record(AnalysisScope.COMPONENT, storedAsIs, r2, p, "lib", "Class B", 1);
		assertPackages(view(reader, r2), 1, 0, "record stored in the SBOM form");
	}

	@Test
	void b8EmptyInventoryCountsZero() throws Exception {
		UUID comp = component("Empty", ComponentType.COMPONENT);
		ReleaseData rd = release(comp, "1.0.0");
		inventory(rd);
		assertPackages(view(orgReader(), rd), 0, 0, "no purls");
	}

	@Test
	void b8bBlankInventoryPurlIsNotCountedAsAPackage() throws Exception {
		UUID comp = component("Blank", ComponentType.COMPONENT);
		ReleaseData rd = release(comp, "1.0.0");
		inventory(rd, false, "", LIB);
		assertPackages(view(orgReader(), rd), 1, 1, "blank purl ignored");
	}

	@Test
	void b9ReleaseCreatedAtIsTheCreationInstant() throws Exception {
		Device d = device();
		UserData reader = orgReader();
		for (ReleaseData r : List.of(d.p, d.a)) {
			ReleaseData stored = sharedReleaseService.getReleaseData(r.getUuid(), org.getUuid()).orElseThrow();
			String expected = stored.getCreatedDate().toInstant().toString();
			Object actual = view(reader, r).get("releaseCreatedAt");
			assertEquals(expected, actual);
			assertTrue(((String) actual).endsWith("Z"), String.valueOf(actual));
		}
	}

	@Test
	void b12PendingCountingReleaseNullsTheCounts() throws Exception {
		Device d = device();
		inventory(d.b, true, Y, W);
		inventory(d.p, true, X, Y, Z, W);
		UserData reader = orgReader();
		for (ReleaseData r : List.of(d.p, d.b)) {
			Map<String, Object> v = view(reader, r);
			assertPackages(v, null, null, "B pending, view of " + r.getVersion());
			assertTrue(reasons(v).contains("INVENTORY_PENDING"), reasons(v).toString());
		}
		assertPackages(view(reader, d.a), 3, 1, "A is not pending");

		inventory(d.a, true, X, Y, Z);
		inventory(d.b, false, Y, W);
		Map<String, Object> hidden = view(betaReader(d), d.p);
		assertPackages(hidden, 2, 1, "only a hidden release and the product are pending");
		assertTrue(reasons(hidden).contains("INVENTORY_PENDING"), reasons(hidden).toString());

		inventory(d.a, false, X, Y, Z);
		inventory(d.p, false, X, Y, Z, W);
		assertPackages(view(reader, d.p), 4, 2, "nothing pending");
	}

	@Test
	void b13NotAnalysableKeepsTheNumbers() throws Exception {
		Device d = device();
		inventory(d.a, false, 1, X, Y, Z);
		inventory(d.p, false, 1, X, Y, Z, W);
		UserData reader = orgReader();
		Map<String, Object> a = view(reader, d.a);
		assertPackages(a, 3, 1, "A");
		assertTrue(reasons(a).contains("INVENTORY_NOT_ANALYSABLE"), reasons(a).toString());
		Map<String, Object> p = view(reader, d.p);
		assertPackages(p, 4, 2, "P");
		assertTrue(reasons(p).contains("INVENTORY_NOT_ANALYSABLE"), reasons(p).toString());
	}

	@Test
	void b14NestedProductAddsNothingToTheCount() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.RELEASE, w.p1.getUuid(), FAR);
		grant(u, PermissionScope.RELEASE, w.np1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, w.compB3, FAR);
		UserData caller = reload(u);
		ReleaseReadability far = authorizationService.releaseReadability(caller, org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		assertTrue(far.covers(w.np1), "precondition: np1 is readable");
		assertTrue(far.covers(w.b3), "precondition: b3 is readable");
		for (ReleaseData hidden : List.of(w.c1, w.c1h, w.a2, w.a5)) {
			assertFalse(far.covers(hidden), "precondition: " + hidden.getVersion() + " is hidden");
		}

		ExecutionResult result = as(caller, VIEW, w.p1);
		Map<String, Object> view = data(result, "getSafetyContextReleaseView");
		List<Map<String, Object>> rows = rows(view);
		assertEquals(expected(List.of(w.p1, w.b3, w.np1)), keys(rows));
		assertEquals(3, rows.size(), "p1/orgB, b3/rB3, np1/orgB");
		assertCounts(view, 4, 4, false, List.of("HIDDEN_RELEASES"));
		assertPackages(view, 1, 0, "only b3 counts; counting np1 would give 3 / 2, counting p1 5 keys");

		String json = Utils.OM.writeValueAsString(view);
		for (String hiddenPurl : List.of(FW, SHELL, VIEWER)) assertFalse(json.contains(hiddenPurl), json);
		for (ReleaseData hidden : List.of(w.c1, w.c1h, w.a2, w.a5)) {
			assertFalse(json.contains(hidden.getUuid().toString()), json);
		}
		int libFields = 0;
		for (Map<String, Object> m : rows) {
			boolean holdsLib = LIB.equals(m.get("componentPurl")) || LIB.equals(m.get("shownForPurl"));
			if (holdsLib) assertEquals(w.orgB.getUuid().toString(), m.get("uuid"), "LIB only on orgB rows");
			if (LIB.equals(m.get("componentPurl"))) libFields++;
			if (LIB.equals(m.get("shownForPurl"))) libFields++;
		}
		assertEquals(2, rows.stream().filter(m -> w.orgB.getUuid().toString().equals(m.get("uuid"))).count(),
			"the two orgB rows, under p1 and np1");
		assertEquals(libFields, occurrences(json, LIB), "LIB occurs only in the orgB rows' purl fields");
	}

	private static int occurrences(String text, String part) {
		int n = 0;
		for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) n++;
		return n;
	}

	@Test
	void worldWOrgReaderCountsEachPackageOfTheComponentReleasesOnce() throws Exception {
		// The org reader of world W: every non-product constituent counts (b3, a5, c1, c1h, a2), never
		// p1 or np1, whose inventories are their unwinds.
		World w = world();
		Map<String, Object> view = view(orgReader(), w.p1);
		// Keys FW, LIB, SHELL, ALARM, VIEWER; LIB is covered by orgB everywhere, FW by rC on c1 and rH on
		// c1h, SHELL by rA2, ALARM by rB3, VIEWER by rA5.
		assertPackages(view, 5, 0, "org reader, view of p1");
	}
}
