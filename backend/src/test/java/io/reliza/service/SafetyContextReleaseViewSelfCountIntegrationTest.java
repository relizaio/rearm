/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;

/**
 * SAFE-69 v1 to v12 (architecture 4.3, REQ-6900, REQ-6911, REQ-6912): the release view's own-entry counts
 * ({@code selfComponentCount}, {@code selfUndeclaredComponentCount}) and the summary entry's
 * {@code fromOwnEntryOnly}. Each release's inventory and own roots are mocked per release
 * ({@link #inventoryWithRoot}); records are real. In its own class rather than at the end of
 * SafetyContextReleaseViewUndeclaredIntegrationTest, which this list would take past 500 lines.
 */
class SafetyContextReleaseViewSelfCountIntegrationTest extends SafetyContextReleaseViewTestBase {

	static final String FW = "pkg:generic/acme/fw@3.3.0";
	static final String LIBP = "pkg:generic/acme/lib@1.0.0";
	static final String A_ROOT = "pkg:generic/acme/alpha@1.0.0";
	static final String B_ROOT = "pkg:generic/acme/beta@1.0.0";
	static final String C_ROOT = "pkg:generic/acme/gamma@1.0.0";

	@MockitoSpyBean SafetyContextService spiedSafetyContextService;

	static void assertSelf(Map<String, Object> view, Integer inventory, Integer undeclared, Integer self,
			Integer selfUndeclared, String what) {
		assertEquals(inventory, view.get("inventoryComponentCount"), what + ": inventoryComponentCount");
		assertEquals(undeclared, view.get("undeclaredComponentCount"), what + ": undeclaredComponentCount");
		assertEquals(self, view.get("selfComponentCount"), what + ": selfComponentCount");
		assertEquals(selfUndeclared, view.get("selfUndeclaredComponentCount"), what + ": selfUndeclaredComponentCount");
	}

	/** Component release 3.3.0 of a firmware, inventory {FW, LIBP}, own root FW. */
	final class Firmware {
		UUID comp;
		ReleaseData r;
	}

	Firmware firmware() throws Exception {
		Firmware f = new Firmware();
		f.comp = component("Firmware", ComponentType.COMPONENT);
		f.r = release(f.comp, "3.3.0");
		inventoryWithRoot(f.r, FW, FW, LIBP);
		return f;
	}

	/** Product P over component releases A (root A_ROOT), B (root B_ROOT) and C (root C_ROOT). */
	final class Device {
		UUID product, alpha, beta, gamma;
		ReleaseData p, a, b, c;
		Set<UUID> aArtifacts, bArtifacts, cArtifacts, pArtifacts;
	}

	Device device() throws Exception {
		Device d = new Device();
		d.product = component("Device", ComponentType.PRODUCT);
		d.alpha = component("Alpha", ComponentType.COMPONENT);
		d.beta = component("Beta", ComponentType.COMPONENT);
		d.gamma = component("Gamma", ComponentType.COMPONENT);
		d.a = release(d.alpha, "1.0.0");
		d.b = release(d.beta, "1.0.0");
		d.c = release(d.gamma, "1.0.0");
		d.p = release(d.product, "1.0.0", d.a.getUuid(), d.b.getUuid(), d.c.getUuid());
		d.aArtifacts = inventoryWithRoot(d.a, A_ROOT, A_ROOT, LIBP);
		d.bArtifacts = inventoryWithRoot(d.b, B_ROOT, B_ROOT, LIBP);
		d.cArtifacts = inventoryWithRoot(d.c, C_ROOT, C_ROOT, LIBP);
		d.pArtifacts = inventoryWithRoot(d.p, null, A_ROOT, B_ROOT, C_ROOT, LIBP);
		return d;
	}

	/** Finding Analysis read on P and on A and B only (no org-scope grant): C is hidden. */
	UserData abReader(Device d) throws Exception {
		User u = member();
		grant(u, PermissionScope.RELEASE, d.p.getUuid(), FAR);
		grant(u, PermissionScope.RELEASE, d.a.getUuid(), FAR);
		grant(u, PermissionScope.RELEASE, d.b.getUuid(), FAR);
		UserData caller = reload(u);
		ReleaseReadability far = authorizationService.releaseReadability(caller, org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		assertTrue(far.covers(d.a) && far.covers(d.b), "precondition: A and B are readable");
		assertFalse(far.covers(d.c), "precondition: C is hidden");
		return caller;
	}

	@Test
	void v1OwnRootWithoutALevelIsCountedAndUndeclared() throws Exception {
		Firmware f = firmware();
		assertSelf(view(orgReader(), f.r), 2, 2, 1, 1, "v1");
	}

	@Test
	void v1bOwnRootWithItsClassCIsCountedNotUndeclared() throws Exception {
		Firmware f = firmware();
		record(AnalysisScope.RELEASE, f.r.getUuid(), f.r, FW, "fw", "Class C", 2);
		assertSelf(view(orgReader(), f.r), 2, 1, 1, 0, "v1b, the worked example's state");
	}

	@Test
	void v2RootInANonCanonicalSpellingMatchesTheInventoryKey() throws Exception {
		String p = "pkg:maven/org.example/fw@1.0+build.5";
		String canonical = Utils.canonicalizePurl(p);
		assertNotNull(canonical);
		assertNotEquals(p, canonical, "precondition: the two forms differ");
		UUID comp = component("Spelled", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventoryWithRoot(r, p, canonical, LIBP);
		assertSelf(view(orgReader(), r), 2, 2, 1, 1, "v2");
	}

	@Test
	void v3RootNotInTheInventoryCountsNothing() throws Exception {
		UUID comp = component("Elsewhere", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventoryWithRoot(r, "pkg:generic/acme/other@9.9.9", FW, LIBP);
		assertSelf(view(orgReader(), r), 2, 2, 0, 0, "v3");
	}

	@Test
	void v4HiddenComponentReleaseIsNeverReadForItsRoot() throws Exception {
		Device d = device();
		UserData caller = abReader(d);
		Map<String, Object> view = view(caller, d.p);
		assertSelf(view, 3, 3, 2, 2, "v4: A and B count, C is hidden");
		assertTrue(((List<?>) view.get("incompleteReasons")).contains("HIDDEN_RELEASES"));
		verify(sbomComponentService, never()).ownRootCanonicalPurls(any(), eq(d.cArtifacts));
		verify(sbomComponentService, never()).ownRootCanonicalPurls(any(), eq(d.pArtifacts));
		String json = Utils.OM.writeValueAsString(view);
		assertFalse(json.contains(C_ROOT), json);
	}

	@Test
	void v5ARootThatIsAlsoADependencyElsewhereIsOneKey() throws Exception {
		UUID product = component("Device", ComponentType.PRODUCT);
		UUID alpha = component("Alpha", ComponentType.COMPONENT);
		UUID beta = component("Beta", ComponentType.COMPONENT);
		ReleaseData a = release(alpha, "1.0.0");
		ReleaseData b = release(beta, "1.0.0");
		ReleaseData p = release(product, "1.0.0", a.getUuid(), b.getUuid());
		inventoryWithRoot(a, A_ROOT, A_ROOT, LIBP);
		inventoryWithRoot(b, null, A_ROOT, B_ROOT);
		inventoryWithRoot(p, null, A_ROOT, B_ROOT, LIBP);
		assertSelf(view(orgReader(), p), 3, 3, 1, 1, "v5");
	}

	@Test
	void v6ReadCapNullsTheSelfCounts() throws Exception {
		Firmware f = firmware();
		ReadCapStub.readCapAt(spiedSafetyContextService, org.getUuid(), f.r.getUuid());
		assertSelf(view(orgReader(), f.r), null, null, null, null, "v6 READ_CAP");
	}

	@Test
	void v7PendingCountingReleaseNullsTheSelfCounts() throws Exception {
		UUID comp = component("Pending", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventoryWithRoot(r, true, FW, FW, LIBP);
		Map<String, Object> view = view(orgReader(), r);
		assertSelf(view, null, null, null, null, "v7 pending");
		assertTrue(((List<?>) view.get("incompleteReasons")).contains("INVENTORY_PENDING"));
	}

	@Test
	void v8NestedProductReadsNoRoot() throws Exception {
		World w = world();
		Set<UUID> np1Artifacts = inventoryWithRoot(w.np1, FW, ALARM, FW, LIB);
		Set<UUID> p1Artifacts = inventoryWithRoot(w.p1, VIEWER, FW, LIB, SHELL, ALARM, VIEWER);
		inventoryWithRoot(w.b3, ALARM, ALARM);
		Map<String, Object> view = view(orgReader(), w.p1);
		assertSelf(view, 5, 0, 1, 0, "v8: only b3's root ALARM; np1's and p1's roots are never read");
		verify(sbomComponentService, never()).ownRootCanonicalPurls(any(), eq(np1Artifacts));
		verify(sbomComponentService, never()).ownRootCanonicalPurls(any(), eq(p1Artifacts));
	}

	@Test
	void v9EmptyInventoryWithARootCountsZero() throws Exception {
		UUID comp = component("Empty", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		inventoryWithRoot(r, FW);
		assertSelf(view(orgReader(), r), 0, 0, 0, 0, "v9");
	}

	@Test
	void v10ProductWithOneRootDeclaredAndOneNot() throws Exception {
		UUID product = component("Device", ComponentType.PRODUCT);
		UUID alpha = component("Alpha", ComponentType.COMPONENT);
		UUID beta = component("Beta", ComponentType.COMPONENT);
		ReleaseData a = release(alpha, "1.0.0");
		ReleaseData b = release(beta, "1.0.0");
		ReleaseData p = release(product, "1.0.0", a.getUuid(), b.getUuid());
		inventoryWithRoot(a, A_ROOT, A_ROOT, LIBP);
		inventoryWithRoot(b, B_ROOT, B_ROOT, LIBP);
		inventoryWithRoot(p, null, A_ROOT, B_ROOT, LIBP);
		record(AnalysisScope.COMPONENT, alpha, a, A_ROOT, "alpha", "Class B", 1);
		assertSelf(view(orgReader(), p), 3, 2, 2, 1, "v10");
	}

	@Test
	void v11OwnClassCIsMarkedUntilAPartDeclaresItToo() throws Exception {
		Firmware f = firmware();
		record(AnalysisScope.RELEASE, f.r.getUuid(), f.r, FW, "fw", "Class C", 2);
		UserData reader = orgReader();
		Map<String, Object> own = summary(view(reader, f.r), IEC);
		assertEquals("Class C", own.get("level"));
		assertEquals(Boolean.TRUE, own.get("fromOwnEntryOnly"));

		record(AnalysisScope.RELEASE, f.r.getUuid(), f.r, LIBP, "lib", "Class C", 2);
		Map<String, Object> both = summary(view(reader, f.r), IEC);
		assertEquals("Class C", both.get("level"));
		assertEquals(Boolean.FALSE, both.get("fromOwnEntryOnly"), "a part declares the top level too");
	}

	@Test
	void v12ProductSummaryIsNeverFromOwnEntryOnly() throws Exception {
		Device d = device();
		record(AnalysisScope.COMPONENT, d.alpha, d.a, A_ROOT, "alpha", "Class C", 2);
		UserData caller = abReader(d);
		Map<String, Object> product = summary(view(caller, d.p), IEC);
		assertEquals("Class C", product.get("level"));
		assertEquals(Boolean.FALSE, product.get("fromOwnEntryOnly"), "a component release's own level is a part");
		Map<String, Object> component = summary(view(caller, d.a), IEC);
		assertEquals(Boolean.TRUE, component.get("fromOwnEntryOnly"), "on A itself it is its own entry");
	}
}
