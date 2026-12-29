/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.UserData;

/**
 * SAFE-70 I1 to I6, I8 and I9 (REQ-7000 to REQ-7009) on component release R of design 4.2: five non-root
 * components A to E and a root; findings on A and B; ACTIVE levels on A (COMPONENT scope) and C (RELEASE
 * scope); E's package declared only on an older version (a carried row); a staged upload for D.
 */
class ReleaseSbomComponentSafetyIntegrationTest extends ReleaseSbomComponentSafetyTestBase {

	final String tag = UUID.randomUUID().toString().substring(0, 8);
	final String rootPurl = "pkg:generic/acme/r-" + tag + "@1.0.0";
	final String a = "pkg:generic/acme/a-" + tag + "@1.0.0";
	final String b = "pkg:generic/acme/b-" + tag + "@1.0.0";
	final String c = "pkg:generic/acme/c-" + tag + "@1.0.0";
	final String d = "pkg:generic/acme/d-" + tag + "@1.0.0";
	final String e = "pkg:generic/acme/e-" + tag + "@2.0.0";
	final String eOld = "pkg:generic/acme/e-" + tag + "@1.0.0";

	UUID compR;
	ReleaseData older;
	ReleaseData r;

	/** Fixture R of design 4.2. */
	ReleaseData fixture() throws Exception {
		compR = component("Release R", ComponentType.COMPONENT);
		older = release(compR, "0.9.0");
		sbom(older.getUuid(), null, eOld);
		r = release(compR, "1.0.0");
		sbom(r.getUuid(), rootPurl, a, b, c, d, e);
		findings(r.getUuid(), a, b);
		r = reread(r.getUuid());
		record(AnalysisScope.COMPONENT, compR, r, a, "C", 2);
		record(AnalysisScope.RELEASE, r.getUuid(), r, c, "B", 1);
		record(AnalysisScope.COMPONENT, compR, older, eOld, "A", 0);
		stage(r, d);
		return r;
	}

	@Test
	void i1TheFieldForAFindingAnalysisReader() throws Exception {
		fixture();
		Map<String, Object> p = page(orgReader(), r.getUuid(), null, null);
		Map<String, Map<String, Object>> rows = rows(items(p));
		assertEquals(List.of(a, b, c, d, e), List.copyOf(rows.keySet()), "five non-root rows in canonical-purl order");
		assertSafety(rows.get(a), "DECLARED", 1, false, "A");
		assertEquals(Map.of("schemeKey", IEC, "level", "C", "levelRank", 2, "issuerClass", "SELF"), levels(rows.get(a)).get(0));
		assertSafety(rows.get(c), "DECLARED", 1, false, "C");
		assertSafety(rows.get(d), "UNDECLARED", 0, true, "D: staged, pending, not declared");
		assertSafety(rows.get(e), "UNDECLARED", 0, false, "E: a carried level does not count");
		assertSafety(rows.get(b), "UNDECLARED", 0, false, "B");
		assertEquals(List.of(), reasons(p));
		List<SafetyContextProposalData> pending = safetyContextSpy.listProposals(org.getUuid(),
				ProposalStatus.PENDING, 100, 0);
		assertEquals(1, pending.size(), "precondition: one PENDING proposal");
		assertEquals(r.getUuid(), pending.get(0).getReleaseUuid(), "uploaded on R");
	}

	@Test
	void i2TotalsUnderEachFilter() throws Exception {
		fixture();
		UserData reader = orgReader();
		UUID rr = r.getUuid();
		assertEquals(5, total(page(reader, rr, "ALL", "ALL")));
		assertEquals(List.of(a, b), purls(page(reader, rr, "ANY", null)));
		assertEquals(2, total(page(reader, rr, "ANY", null)));
		assertEquals(3, total(page(reader, rr, "NONE", null)));
		assertEquals(List.of(a, c), purls(page(reader, rr, null, "DECLARED")));
		assertEquals(List.of(b, d, e), purls(page(reader, rr, null, "UNDECLARED")));
		assertEquals(3, total(page(reader, rr, null, "UNDECLARED")));
		assertEquals(List.of(a), purls(page(reader, rr, "ANY", "DECLARED")));
		assertEquals(List.of(d, e), purls(page(reader, rr, "NONE", "UNDECLARED")));
		assertEquals(2, total(page(reader, rr, "NONE", "UNDECLARED")));

		attest(id(c));
		Map<String, Object> attested = data(pageResult(reader, rr, null, "DECLARED", 500, null, "ATTESTED", null),
				"getReleaseSbomComponentsPage");
		assertEquals(List.of(c), purls(attested));
		assertEquals(1, total(attested));
		Map<String, Object> searched = data(pageResult(reader, rr, null, "DECLARED", 500, null, null, "/a-" + tag),
				"getReleaseSbomComponentsPage");
		assertEquals(List.of(a), purls(searched));
		assertEquals(1, total(searched));

		Map<String, Object> v = view(reader, r);
		assertEquals(4, v.get("undeclaredComponentCount"), "B, D, E and the root");
		assertEquals((Integer) v.get("undeclaredComponentCount") - 1, total(page(reader, rr, null, "UNDECLARED")),
				"d16: the tab's count minus the root, which has no page row");
	}

	@Test
	void i3PagingUnderAFilterVisitsEachRowOnce() throws Exception {
		fixture();
		UserData reader = orgReader();
		UUID rr = r.getUuid();
		assertEquals(List.of(b, d, e), walk(reader, rr, null, "UNDECLARED", 1));
		assertEquals(List.of(a, b), walk(reader, rr, "ANY", null, 1));
		assertEquals(List.of(a, c), walk(reader, rr, null, "DECLARED", 1));

		// d13: a cursor from an ALL walk that names a row outside the filter continues the filtered walk
		Map<String, Object> first = page(reader, rr, null, null, 1, null);
		assertEquals(List.of(a), purls(first));
		Map<String, Object> next = page(reader, rr, null, "UNDECLARED", 500, UUID.fromString((String) first.get("endCursor")));
		assertEquals(List.of(b, d, e), purls(next));
		assertEquals(3, total(next));
	}

	@Test
	void i4TheRowAndTheFilterAgree() throws Exception {
		fixture();
		UserData reader = orgReader();
		UUID rr = r.getUuid();
		for (Map<String, Object> row : items(page(reader, rr, "ANY", null))) {
			assertFalse(((List<?>) row.get("findings")).isEmpty(), "ANY row has findings");
			assertNotNull(row.get("riskSummary"), "ANY row has a risk summary");
		}
		for (Map<String, Object> row : items(page(reader, rr, "NONE", null))) {
			assertTrue(((List<?>) row.get("findings")).isEmpty(), "NONE row has no findings");
		}
		for (Map<String, Object> row : items(page(reader, rr, null, "DECLARED"))) {
			assertEquals("DECLARED", safety(row).get("state"));
			assertFalse(levels(row).isEmpty(), "a DECLARED row lists its levels");
		}
		for (Map<String, Object> row : items(page(reader, rr, null, "UNDECLARED"))) {
			assertEquals("UNDECLARED", safety(row).get("state"));
		}
	}

	@Test
	void i5TheFindingsIndexCoversTheWholeRelease() throws Exception {
		String plain = "pkg:deb/debian/x-" + tag + "@1.0";
		String qualified = plain + "?distro=d12";
		UUID comp = component("Debian", ComponentType.COMPONENT);
		ReleaseData deb = release(comp, "1.0.0");
		sbom(deb.getUuid(), null, plain, qualified);
		findings(deb.getUuid(), qualified);
		UserData reader = orgReader();

		Map<String, Object> first = page(reader, deb.getUuid(), null, null, 1, null);
		assertEquals(List.of(plain), purls(first));
		assertEquals(List.of(), items(first).get(0).get("findings"), "not on the qualifier-less row of page one");
		Map<String, Object> second = page(reader, deb.getUuid(), null, null, 1, UUID.fromString((String) first.get("endCursor")));
		assertEquals(List.of(qualified), purls(second));
		assertEquals(1, ((List<?>) items(second).get(0).get("findings")).size(), "on the qualified row of page two");
		Map<String, Object> any = page(reader, deb.getUuid(), "ANY", null);
		assertEquals(1, total(any));
		assertEquals(List.of(qualified), purls(any));
	}

	@Test
	void i6ARedactedReaderSeesTheSameRowsAndNoSafety() throws Exception {
		fixture();
		UserData reader = orgReader();
		UserData resourceOnly = releaseHolder(RESOURCE_ONLY, r);
		UUID rr = r.getUuid();

		Map<String, Object> full = page(reader, rr, null, null);
		Map<String, Object> redacted = page(resourceOnly, rr, null, null);
		assertEquals(items(full).stream().map(i -> i.get("sbomComponentUuid")).toList(),
				items(redacted).stream().map(i -> i.get("sbomComponentUuid")).toList(), "same item uuids");
		assertEquals(total(full), total(redacted), "same totalCount");
		for (Map<String, Object> row : items(redacted)) assertNull(row.get("safety"), "safety null on every row");
		assertNull(redacted.get("safetyIncompleteReasons"));

		for (String filter : List.of("DECLARED", "UNDECLARED")) {
			assertRefused(pageResult(resourceOnly, rr, null, filter, 500, null, null, null), filter);
		}
		for (String filter : List.of("ANY", "NONE")) {
			assertEquals(total(page(reader, rr, filter, null)), total(page(resourceOnly, rr, filter, null)), filter);
		}

		UserData noGrant = reload(member());
		assertRefused(pageResult(noGrant, rr, null, null, 500, null, null, null), "no grant");
	}

	/** The foreign user reads findings in its own organization, so only the release's organization refuses it. */
	@Test
	void i6bAUserOfAnotherOrganizationIsRefused() throws Exception {
		fixture();
		UserData foreign = foreignFarUser(testInitializer.obtainOrganization());
		UUID rr = r.getUuid();
		assertRefused(pageResult(foreign, rr, null, "DECLARED", 500, null, null, null), "foreign, DECLARED");
		assertRefused(pageResult(foreign, rr, null, null, 500, null, null, null), "foreign, no safety filter");
		assertEquals(List.of(a, c), purls(page(orgReader(), rr, null, "DECLARED")), "control: the org's own reader");
	}

	@Test
	void i8AnotherOrganizationsProposalDoesNotMarkARowPending() throws Exception {
		fixture();
		Organization other = testInitializer.obtainOrganization();
		jdbc.update("INSERT INTO rearm.safety_context_proposals (uuid, record_data) VALUES (?, ?::jsonb)", UUID.randomUUID(),
				"{\"org\":\"" + other.getUuid() + "\",\"releaseUuid\":\"" + r.getUuid() + "\",\"componentPurl\":\"" + e
						+ "\",\"status\":\"PENDING\",\"lineageKey\":\"other-org\"}");
		Map<String, Map<String, Object>> rows = rows(items(page(orgReader(), r.getUuid(), null, null)));
		assertSafety(rows.get(e), "UNDECLARED", 0, false, "E");
		assertEquals(true, safety(rows.get(d)).get("pending"), "precondition: R's own staged upload is pending");
	}

	@Test
	void i9TheUnpagedAndGraphQueriesServeTheSameSafety() throws Exception {
		fixture();
		record(AnalysisScope.RELEASE, r.getUuid(), r, rootPurl, "A", 0);
		UserData reader = orgReader();
		Map<String, Map<String, Object>> paged = rows(items(page(reader, r.getUuid(), null, null)));
		List<Map<String, Object>> unpagedItems = data(asUser(reader, UNPAGED, vars("r", r.getUuid().toString())),
				"getReleaseSbomComponents");
		Map<String, Map<String, Object>> unpaged = rows(unpagedItems);
		for (String p : List.of(a, d)) {
			assertEquals(paged.get(p).get("safety"), unpaged.get(p).get("safety"), p + " unpaged");
			Map<String, Object> g = data(asUser(reader, GRAPH, vars("r", r.getUuid().toString(), "c", id(p).toString())),
					"getReleaseSbomComponentGraph");
			assertEquals(paged.get(p).get("safety"), g.get("safety"), p + " graph");
		}
		assertSafety(unpaged.get(rootPurl), "DECLARED", 1, false, "the root, with its own level");
		Map<String, Object> rootGraph = data(asUser(reader, GRAPH, vars("r", r.getUuid().toString(), "c",
				id(rootPurl).toString())), "getReleaseSbomComponentGraph");
		assertEquals(unpaged.get(rootPurl).get("safety"), rootGraph.get("safety"));

		UserData resourceOnly = releaseHolder(RESOURCE_ONLY, r);
		List<Map<String, Object>> redacted = data(asUser(resourceOnly, UNPAGED, vars("r", r.getUuid().toString())),
				"getReleaseSbomComponents");
		for (Map<String, Object> row : redacted) assertNull(row.get("safety"), "unpaged: null for RESOURCE only");
		Map<String, Object> g = data(asUser(resourceOnly, GRAPH, vars("r", r.getUuid().toString(), "c", id(a).toString())),
				"getReleaseSbomComponentGraph");
		assertNull(g.get("safety"), "graph: null for RESOURCE only");
	}
}
