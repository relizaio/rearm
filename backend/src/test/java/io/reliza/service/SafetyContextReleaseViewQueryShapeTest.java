/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;
import io.reliza.repositories.SafetyContextRecordRepository;

/**
 * SAFE-4 i9 (REQ-406, architecture 3.13: the reads per view do not grow with the rows) and i7's
 * READ_CAP case (REQ-405); SAFE-69 i10 (REQ-6915). Spies on the record repository, the permission read and
 * {@link SafetyContextService}; the rest of the fixture is in {@link SafetyContextReleaseViewTestBase}.
 */
class SafetyContextReleaseViewQueryShapeTest extends SafetyContextReleaseViewTestBase {

	@MockitoSpyBean SafetyContextRecordRepository recordRepository;
	@MockitoSpyBean OrganizationService organizationService;
	@MockitoSpyBean SafetyContextService spiedSafetyContextService;

	@Test
	void i9ReadsPerViewDoNotGrowWithTheRows() throws Exception {
		UUID product = component("Shape", ComponentType.PRODUCT);
		List<UUID> parents = new ArrayList<>();
		List<ReleaseData> deps = new ArrayList<>();
		List<UUID> comps = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			UUID comp = component("shape-" + i, ComponentType.COMPONENT);
			ReleaseData rd = release(comp, "1.0.0");
			inventory(rd, purl(i, 0), purl(i, 1), purl(i, 2));
			record(AnalysisScope.COMPONENT, comp, rd, purl(i, 0), "a" + i, "Class B", 1);
			deps.add(rd);
			comps.add(comp);
			parents.add(rd.getUuid());
		}
		ReleaseData p = release(product, "1.0.0", parents.toArray(new UUID[0]));
		inventory(p, purl(0, 0));
		UserData reader = orgReader();

		int[] first = reads(reader, p);
		assertEquals(5, first[0], "one exact read per evaluated release");
		assertEquals(4, first[2], "four rows");

		for (int i = 0; i < 4; i++) {
			record(AnalysisScope.COMPONENT, comps.get(i), deps.get(i), purl(i, 1), "b" + i, "Class A", 0);
			record(AnalysisScope.COMPONENT, comps.get(i), deps.get(i), purl(i, 2), "c" + i, "Class C", 2);
		}
		int[] second = reads(reader, p);
		assertEquals(12, second[2], "three times the rows");
		assertEquals(first[0], second[0], "exact reads unchanged");
		assertEquals(first[1], second[1], "permission reads unchanged");
	}

	@Test
	void i10EachReleaseIsResolvedOnceAndOnlyCountingReleasesReadTheirRoots() throws Exception {
		// SAFE-69 i10 (F-4, REQ-6915): the i9 world, roots read from the artifacts appliedFor resolved.
		UUID product = component("Shape", ComponentType.PRODUCT);
		List<UUID> parents = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			UUID comp = component("shape-" + i, ComponentType.COMPONENT);
			ReleaseData rd = release(comp, "1.0.0");
			inventoryWithRoot(rd, purl(i, 0), purl(i, 0), purl(i, 1), purl(i, 2));
			record(AnalysisScope.COMPONENT, comp, rd, purl(i, 0), "a" + i, "Class B", 1);
			parents.add(rd.getUuid());
		}
		ReleaseData p = release(product, "1.0.0", parents.toArray(new UUID[0]));
		inventoryWithRoot(p, purl(0, 0), purl(0, 0));
		UserData reader = orgReader();

		clearInvocations(sbomComponentService);
		Map<String, Object> view = view(reader, p);
		Map<String, Long> calls = mockingDetails(sbomComponentService).getInvocations().stream()
			.collect(Collectors.groupingBy(inv -> inv.getMethod().getName(), Collectors.counting()));
		assertEquals(5L, calls.getOrDefault("resolveReleaseComponentPurls", 0L), "one per evaluated release: " + calls);
		assertEquals(4L, calls.getOrDefault("ownRootCanonicalPurls", 0L),
			"one per visible counting release, none for the product: " + calls);
		assertEquals(List.of("resolveReleaseComponentPurls"), calls.keySet().stream()
			.filter(name -> name.startsWith("resolve")).toList(), "no second artifact resolution: " + calls);
		assertEquals(4, view.get("selfComponentCount"));
		assertEquals(0, view.get("selfUndeclaredComponentCount"), "each root has its Class B");
	}

	private static String purl(int component, int pkg) {
		return "pkg:generic/acme/shape-" + component + "-" + pkg + "@1.0.0";
	}

	/** {findAtReleaseTargets calls, obtainCombinedUserOrgPermissions calls, rows} for one view. */
	private int[] reads(UserData reader, ReleaseData p) {
		clearInvocations(recordRepository, organizationService);
		Map<String, Object> view = view(reader, p);
		int exact = (int) mockingDetails(recordRepository).getInvocations().stream()
			.filter(i -> i.getMethod().getName().equals("findAtReleaseTargets")).count();
		int perms = (int) mockingDetails(organizationService).getInvocations().stream()
			.filter(i -> i.getMethod().getName().equals("obtainCombinedUserOrgPermissions")).count();
		// The release gate, the FINDING_ANALYSIS_READ predicate and the RESOURCE predicate: one each.
		assertEquals(3, perms, "one permission read per check or predicate built");
		return new int[] {exact, perms, rows(view).size()};
	}

	@Test
	void i7ReadCapOnAVisibleReleaseIsReported() throws Exception {
		Pump p = pump();
		ReadCapStub.readCapAt(spiedSafetyContextService, org.getUuid(), p.a2.getUuid());
		Map<String, Object> view = view(orgReader(), p.p1);
		assertCounts(view, 0, 0, false, List.of("READ_CAP"));
		assertSummary(view, "Class C", 1, 1);
		verify(spiedSafetyContextService, times(3)).appliedFor(eq(org.getUuid()), any(ReleaseData.class), anyBoolean());
	}
}
