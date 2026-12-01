/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import graphql.ExecutionResult;
import io.reliza.common.Utils;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.SafetyContextRedaction;

/**
 * SAFE-4 i4 (each caller row of architecture 3.11 on world W), i13 and i14 (F-6: the constituent
 * filter, FINDING_ANALYSIS_READ, split from the source rule, RESOURCE READ, in both directions):
 * REQ-403 to REQ-405, REQ-409. Fixture in {@link SafetyContextReleaseViewTestBase}.
 */
class SafetyContextReleaseViewCallersTest extends SafetyContextReleaseViewTestBase {

	/** Every row of W for a caller who sees every constituent: 0 hidden, Class C at c1 and c1h. */
	private void assertWholeWorld(World w, UserData caller) {
		Map<String, Object> view = view(caller, w.p1);
		List<Map<String, Object>> rows = rows(view);
		assertEquals(expected(w.order()), keys(rows));
		assertEquals(10, rows.size());
		assertTrue(rows.stream().filter(m -> w.a5.getUuid().toString().equals(m.get("appliesToRelease")))
			.allMatch(m -> Boolean.TRUE.equals(m.get("appliesToReleaseArchived"))));
		assertCounts(view, 0, 0, true, List.of());
		assertSummary(view, "Class C", 2, 2);
		assertEquals(keys(rows), keys(records(caller, w.p1)), "getSafetyContextRecordsByRelease returns the view's rows");
	}

	@Test
	void i4GlobalAdminAndOrgAdminSeeEverything() throws Exception {
		World w = world();
		User g = member();
		grant(g, PermissionScope.ORGANIZATION, org.getUuid(), RESOURCE_ONLY);
		UserData globalAdmin = reload(g);
		ReflectionTestUtils.setField(globalAdmin, "globalAdmin", true);
		assertWholeWorld(w, globalAdmin);
		User a = member();
		grant(a, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.ADMIN, FAR);
		assertWholeWorld(w, reload(a));
	}

	@Test
	void i4OrgWideReaderSeesEverything() throws Exception {
		assertWholeWorld(world(), orgReader());
	}

	@Test
	void i4ProductCascadeCoveringEveryConstituentSeesEverything() throws Exception {
		World w = world();
		assertWholeWorld(w, user(PermissionScope.COMPONENT, w.productP));
	}

	@Test
	void i4ProductCascadeWithoutC1HidesC1AndC1h() throws Exception {
		World w = world();
		// Ten newer releases of NP and of P, none reaching C1: the cascade walks the latest ten
		// releases of each component (SharedReleaseService.obtainComponentsOfProductOrComponent), so
		// it covers P, B3, A5, NP and A2 but not C1.
		UUID np2 = null;
		for (int i = 2; i <= 11; i++) {
			UUID np = release(w.compNp, "1.0." + i, w.b3.getUuid()).getUuid();
			if (np2 == null) np2 = np;
		}
		for (int i = 2; i <= 11; i++) {
			release(w.productP, "1.0." + i, w.b3.getUuid(), w.a5.getUuid(), w.a2.getUuid(), np2);
		}
		UserData caller = user(PermissionScope.COMPONENT, w.productP);
		ReleaseReadability far = authorizationService.releaseReadability(caller, org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		assertFalse(far.covers(w.c1), "precondition: C1 is outside the cascade");
		assertTrue(far.covers(w.np1), "precondition: NP is inside the cascade");

		Map<String, Object> view = view(caller, w.p1);
		List<Map<String, Object>> rows = rows(view);
		assertEquals(expected(List.of(w.p1, w.b3, w.a5, w.np1, w.a2)), keys(rows));
		assertEquals(6, rows.size());
		List<Map<String, Object>> orgRows = rows.stream()
			.filter(m -> w.orgB.getUuid().toString().equals(m.get("uuid"))).toList();
		assertEquals(3, orgRows.size(), "O under p1, np1 and a2");
		assertTrue(orgRows.stream().allMatch(m -> Boolean.TRUE.equals(m.get("sourceRedacted"))),
			"the ORG row's source c1 is not readable");
		assertCounts(view, 2, 2, false, List.of("HIDDEN_RELEASES"));
		assertSummary(view, "Class B", 4, 2);
	}

	@Test
	void i4ReleaseReaderOfP1SeesOnlyP1() throws Exception {
		World w = world();
		UserData caller = user(PermissionScope.RELEASE, w.p1.getUuid());
		Map<String, Object> view = view(caller, w.p1);
		List<Map<String, Object>> rows = rows(view);
		assertEquals(List.of(w.p1.getUuid() + "/" + w.orgB.getUuid()), keys(rows));
		assertEquals(Boolean.TRUE, rows.get(0).get("sourceRedacted"));
		assertCounts(view, 6, 5, false, List.of("HIDDEN_RELEASES"));
		assertSummary(view, "Class B", 1, 1);
		assertEquals(keys(rows), keys(records(caller, w.p1)));
	}

	@Test
	void i4ReleaseReaderOfP1AndComponentReaderOfA2() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.RELEASE, w.p1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, w.compA2, FAR);
		Map<String, Object> view = view(reload(u), w.p1);
		List<Map<String, Object>> rows = rows(view);
		assertEquals(expected(List.of(w.p1, w.a2)), keys(rows));
		assertEquals(3, rows.size());
		assertTrue(rows.stream().filter(m -> w.orgB.getUuid().toString().equals(m.get("uuid")))
			.allMatch(m -> Boolean.TRUE.equals(m.get("sourceRedacted"))));
		assertEquals(Boolean.FALSE, rows.stream().filter(m -> w.rA2.getUuid().toString().equals(m.get("uuid")))
			.findFirst().orElseThrow().get("sourceRedacted"), "rA2's source a2 is readable");
		assertCounts(view, 5, 4, false, List.of("HIDDEN_RELEASES"));
		assertSummary(view, "Class B", 2, 1);
	}

	@Test
	void i4FarOnC1OnlyIsRefusedAtTheGate() throws Exception {
		World w = world();
		assertRefused(user(PermissionScope.COMPONENT, w.compC1), w.p1);
	}

	@Test
	void i4ResourceReadOnPWithoutFarIsRefusedAtTheGate() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.COMPONENT, w.productP, RESOURCE_ONLY);
		assertRefused(reload(u), w.p1);
	}

	private void assertRefused(UserData caller, ReleaseData release) {
		for (String query : List.of(VIEW, RECORDS)) {
			ExecutionResult r = as(caller, query, release);
			ExecutionResult missing = as(caller, query, UUID.randomUUID());
			assertFalse(r.getErrors().isEmpty(), "refused");
			assertEquals(missing.getErrors().get(0).getMessage(), r.getErrors().get(0).getMessage(),
				"the gate's refusal, the same text as for a release that does not exist");
			Map<String, Object> data = r.getData();
			assertTrue(data == null || data.values().stream().allMatch(v -> v == null), "no data: " + data);
		}
	}

	@Test
	void i13ReadWithoutFindingAnalysisReadOnAConstituentHidesIt() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.RELEASE, w.p1.getUuid(), FAR);
		grant(u, PermissionScope.COMPONENT, w.compC1, RESOURCE_ONLY);
		UserData caller = reload(u);
		ReleaseReadability resource = authorizationService.releaseReadability(caller, org.getUuid(), PermissionFunction.RESOURCE);
		ReleaseReadability far = authorizationService.releaseReadability(caller, org.getUuid(),
			PermissionFunction.FINDING_ANALYSIS_READ);
		assertTrue(resource.covers(w.c1));
		assertTrue(resource.covers(w.c1h));
		assertFalse(far.covers(w.c1));
		assertFalse(far.covers(w.c1h));

		Map<String, Object> view = view(caller, w.p1);
		List<Map<String, Object>> rows = rows(view);
		assertEquals(List.of(w.p1.getUuid() + "/" + w.orgB.getUuid()), keys(rows));
		assertCounts(view, 6, 5, false, List.of("HIDDEN_RELEASES"));
		assertSummary(view, "Class B", 1, 1);
		String json = Utils.OM.writeValueAsString(view);
		for (String absent : List.of("Class C", w.c1h.getUuid().toString(), w.rC.getUuid().toString(),
				w.rH.getUuid().toString())) {
			assertFalse(json.contains(absent), absent);
		}
		assertI13Row(w, rows.get(0));

		List<Map<String, Object>> records = records(caller, w.p1);
		assertEquals(keys(rows), keys(records));
		assertI13Row(w, records.get(0));
	}

	private void assertI13Row(World w, Map<String, Object> o) {
		assertEquals(Boolean.FALSE, o.get("sourceRedacted"), "c1 is readable through the C1 RESOURCE grant");
		assertEquals(w.c1.getUuid().toString(), o.get("releaseUuid"));
		assertEquals("1.0.0", o.get("sourceReleaseVersion"));
		assertNotNull(o.get("acceptedByName"));
		assertEquals(acceptor.getUuid().toString(), o.get("acceptedBy"));
	}

	@Test
	void i14FindingAnalysisReadOnAConstituentWithoutReadOnTheSourceRedactsTheRow() throws Exception {
		World w = world();
		User u = member();
		grant(u, PermissionScope.RELEASE, w.p1.getUuid(), FAR);
		grant(u, PermissionScope.RELEASE, w.c1h.getUuid(), FAR);
		UserData caller = reload(u);
		assertTrue(authorizationService.releaseReadability(caller, org.getUuid(), PermissionFunction.FINDING_ANALYSIS_READ)
			.covers(w.c1h));
		assertFalse(authorizationService.releaseReadability(caller, org.getUuid(), PermissionFunction.RESOURCE)
			.covers(w.c1));

		Map<String, Object> view = view(caller, w.p1);
		List<String> expected = new ArrayList<>();
		expected.add(w.p1.getUuid() + "/" + w.orgB.getUuid());
		expected.addAll(expected(List.of(w.c1h)));
		assertEquals(3, expected.size());
		assertEquals(expected, keys(rows(view)));
		assertCounts(view, 5, 4, false, List.of("HIDDEN_RELEASES"));
		assertSummary(view, "Class C", 1, 1);
		assertI14Rows(w, rows(view));

		List<Map<String, Object>> records = records(caller, w.p1);
		assertEquals(expected, keys(records));
		assertI14Rows(w, records);
	}

	private void assertI14Rows(World w, List<Map<String, Object>> rows) {
		for (Map<String, Object> m : rows) {
			if (w.orgB.getUuid().toString().equals(m.get("uuid"))) {
				assertEquals(Boolean.TRUE, m.get("sourceRedacted"));
				for (String field : SafetyContextRedaction.SOURCE_FIELDS) {
					assertNull(m.get(field), field);
					assertTrue(m.containsKey(field), "queried: " + field);
				}
				assertEquals("Class B", m.get("levelRaw"));
				assertEquals(IEC, m.get("schemeKey"));
				assertEquals("ORG", m.get("scope"));
				assertNotNull(m.get("appliesToRelease"));
			} else {
				assertEquals(w.rH.getUuid().toString(), m.get("uuid"));
				assertEquals(Boolean.FALSE, m.get("sourceRedacted"));
				assertEquals(w.c1h.getUuid().toString(), m.get("releaseUuid"));
				assertEquals("1.0.1", m.get("sourceReleaseVersion"));
			}
		}
	}
}
