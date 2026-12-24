/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyPackageState;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.SafetyContextReleaseViewService.FullView;

/**
 * SAFE-70 I11 (d15, REQ-7012 to REQ-7014): {@code fullView(...).packageStates()} covers exactly the keys the
 * view's package counts cover, its UNDECLARED entries are the undeclared count, and a hidden release's
 * levels and packages move no entry.
 */
class SafetyContextReleaseViewPackageStatesIntegrationTest extends SafetyContextReleaseViewTestBase {

	static final String X = "pkg:generic/acme/x@1.0.0";
	static final String Y = "pkg:generic/acme/y@1.0.0";
	static final String Z = "pkg:generic/acme/z@1.0.0";
	static final String W = "pkg:generic/acme/w@1.0.0";
	static final String Q = "pkg:generic/acme/q@1.0.0";

	/** Product P over component releases A (X, Y, Z) and B (Y, W); A declares X and Y, B declares W. */
	final class Device {
		UUID product, alpha, beta;
		ReleaseData p, a, b;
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
		record(AnalysisScope.COMPONENT, d.alpha, d.a, X, "x", "Class B", 1);
		record(AnalysisScope.COMPONENT, d.alpha, d.a, Y, "y", "Class A", 0);
		record(AnalysisScope.COMPONENT, d.beta, d.b, W, "w", "Class C", 2);
		return d;
	}

	/** Finding Analysis read on P (RELEASE) and on Beta (COMPONENT) only: A is hidden. */
	UserData betaReader(Device d) throws Exception {
		User u = member();
		grant(u, PermissionScope.RELEASE, d.p.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, d.beta, FAR);
		return reload(u);
	}

	FullView full(UserData user, ReleaseData r) {
		return releaseViewService.fullView(org.getUuid(), r,
			authorizationService.releaseReadability(user, org.getUuid(), PermissionFunction.FINDING_ANALYSIS_READ));
	}

	static void assertMatchesTheCounts(FullView v, String what) {
		assertTrue(v.view().incompleteReasons().stream().noneMatch(r -> r.name().equals("READ_CAP")), what);
		assertEquals(v.view().inventoryComponentCount(), v.packageStates().size(), what + ": keys = inventory count");
		assertEquals(v.view().undeclaredComponentCount(), (int) v.packageStates().values().stream()
			.filter(s -> s == SafetyPackageState.UNDECLARED).count(), what + ": UNDECLARED = undeclared count");
	}

	@Test
	void theStatesAreTheCountsForTheOrgReaderAndForAHolderWithAHiddenRelease() throws Exception {
		Device d = device();
		FullView org = full(orgReader(), d.p);
		assertMatchesTheCounts(org, "org reader");
		assertEquals(Map.of(X, SafetyPackageState.DECLARED, Y, SafetyPackageState.UNDECLARED,
			Z, SafetyPackageState.UNDECLARED, W, SafetyPackageState.DECLARED), org.packageStates());

		FullView holder = full(betaReader(d), d.p);
		assertMatchesTheCounts(holder, "beta reader");
		assertEquals(Map.of(Y, SafetyPackageState.UNDECLARED, W, SafetyPackageState.DECLARED), holder.packageStates(),
			"X and Z sit only in the hidden release");
	}

	@Test
	void aHiddenReleasesLevelsAndPackagesMoveNoEntry() throws Exception {
		Device d = device();
		UserData holder = betaReader(d);
		Map<String, SafetyPackageState> before = full(holder, d.p).packageStates();
		record(AnalysisScope.RELEASE, d.a.getUuid(), d.a, Z, "z", "Class C", 2);
		record(AnalysisScope.RELEASE, d.a.getUuid(), d.a, W, "w2", "Class A", 0);
		assertEquals(before, full(holder, d.p).packageStates(), "a level on the hidden release");
		inventory(d.a, X, Y, Z, W, Q);
		assertEquals(before, full(holder, d.p).packageStates(), "a package added to the hidden release");
		assertEquals(SafetyPackageState.UNDECLARED, full(orgReader(), d.p).packageStates().get(Q),
			"precondition: the org reader sees the added package");
	}

	@Test
	void aNestedProductsOwnLevelCoversNothing() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.RELEASE, w.p1.getUuid(), FAR);
		grant(u, PermissionScope.RELEASE, w.np1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, w.compB3, FAR);
		FullView v = full(reload(u), w.p1);
		assertMatchesTheCounts(v, "b14 caller");
		assertEquals(Map.of(ALARM, SafetyPackageState.DECLARED), v.packageStates(),
			"only b3 counts; np1's org-scope LIB row covers nothing");
	}

	@Test
	void theViewIgnoresTheStates() throws Exception {
		Device d = device();
		UserData reader = orgReader();
		ReleaseReadability far = authorizationService.releaseReadability(reader, org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		assertEquals(full(reader, d.p).view().undeclaredComponentCount(),
			releaseViewService.view(org.getUuid(), d.p, far, false, 500, 0).undeclaredComponentCount());
	}
}
