/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.invocation.Invocation;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ReleaseData;
import io.reliza.model.UserData;

/**
 * SAFE-70 4.3 (design 3.6, REQ-7000, REQ-7008): per page request of a component release, the view, the
 * safety read, the release's component purls, the pending read and the findings pass (the static
 * {@link FindingPurlBridge#findingsByComponent}, counted through a {@code mockStatic} that calls the real
 * method) run a fixed number of times whatever the page size; a request that asks for nothing new reads
 * nothing new; a redacted caller reads no safety.
 */
class ReleaseSbomComponentSafetyQueryShapeTest extends ReleaseSbomComponentSafetyTestBase {

	static final String PLAIN_PAGE = "query($r: ID!, $l: Int) { getReleaseSbomComponentsPage(releaseUuid: $r, limit: $l) {"
			+ " items { sbomComponentUuid component { canonicalPurl } } totalCount hasMore endCursor } }";

	final String tag = UUID.randomUUID().toString().substring(0, 8);

	String purl(String name) {
		return "pkg:generic/acme/" + name + "-" + tag + "@1.0.0";
	}

	/** Fixture R of design 4.2 with 50 more undeclared components. */
	ReleaseData fixture() throws Exception {
		UUID comp = component("Shape", ComponentType.COMPONENT);
		ReleaseData r = release(comp, "1.0.0");
		List<String> purls = new ArrayList<>(List.of(purl("a"), purl("b"), purl("c"), purl("d"), purl("e")));
		for (int i = 0; i < 50; i++) purls.add(purl("extra" + i));
		sbom(r.getUuid(), purl("root"), purls.toArray(new String[0]));
		findings(r.getUuid(), purl("a"), purl("b"));
		r = reread(r.getUuid());
		record(AnalysisScope.COMPONENT, comp, r, purl("a"), "C", 2);
		record(AnalysisScope.RELEASE, r.getUuid(), r, purl("c"), "B", 1);
		stage(r, purl("d"));
		return r;
	}

	/**
	 * Calls per counted read during one request, by name. The findings pass is a static method, so the
	 * request runs inside a {@code mockStatic} of {@link FindingPurlBridge} whose answer counts
	 * {@code findingsByComponent} and calls the real method for every call; the static mock is
	 * thread-local, and the page request runs on this thread.
	 */
	Map<String, Long> calls(UUID release, Runnable request) {
		clearInvocations(releaseViewSpy, safetyContextSpy, sbomComponentSpy, proposalRepositorySpy);
		AtomicLong findingsPasses = new AtomicLong();
		try (MockedStatic<FindingPurlBridge> bridge = mockStatic(FindingPurlBridge.class, inv -> {
			if (inv.getMethod().getName().equals("findingsByComponent")) findingsPasses.incrementAndGet();
			return inv.callRealMethod();
		})) {
			request.run();
		}
		Map<String, Long> out = new LinkedHashMap<>();
		out.put("fullView", count(releaseViewSpy, "fullView", 3, null));
		out.put("appliedFor", count(safetyContextSpy, "appliedFor", -1, null));
		out.put("resolveReleaseComponentPurls", count(sbomComponentSpy, "resolveReleaseComponentPurls", -1, release));
		out.put("pendingRead", count(proposalRepositorySpy, "findPendingComponentPurlsByOrgAndReleaseIn", -1, null));
		out.put("findingsPass", findingsPasses.get());
		return out;
	}

	/** Invocations of {@code method} (of {@code arity} arguments unless -1, first argument {@code first} unless null). */
	static long count(Object spy, String method, int arity, Object first) {
		long n = 0;
		for (Invocation i : mockingDetails(spy).getInvocations()) {
			if (!i.getMethod().getName().equals(method)) continue;
			if (arity >= 0 && i.getArguments().length != arity) continue;
			if (first != null && !first.equals(i.getArguments()[0])) continue;
			n++;
		}
		return n;
	}

	static Map<String, Long> expected(long fullView, long appliedFor, long resolve, long pending,
			long findingsPass) {
		Map<String, Long> m = new LinkedHashMap<>();
		m.put("fullView", fullView);
		m.put("appliedFor", appliedFor);
		m.put("resolveReleaseComponentPurls", resolve);
		m.put("pendingRead", pending);
		m.put("findingsPass", findingsPass);
		return m;
	}

	@Test
	void aFilteredPageWithEveryFieldReadsOncePerRequestWhateverItsSize() throws Exception {
		ReleaseData r = fixture();
		UserData reader = orgReader();
		for (int limit : new int[] {1, 50}) {
			AtomicReference<Map<String, Object>> page = new AtomicReference<>();
			Map<String, Long> calls = calls(r.getUuid(),
					() -> page.set(page(reader, r.getUuid(), "ANY", "UNDECLARED", limit, null)));
			assertEquals(List.of(purl("b")), purls(page.get()), "precondition: B has findings and no level");
			assertEquals(expected(1, 1, 2, 1, 1), calls, "limit " + limit
					+ ": the whole-release purls once for the findings index and the predicate, once inside appliedFor;"
					+ " one findings pass shared by the predicate and the row fields");
		}
		Map<String, Long> unfiltered = calls(r.getUuid(), () -> page(reader, r.getUuid(), null, null, 50, null));
		assertEquals(expected(1, 1, 2, 1, 1), unfiltered, "every field selected, no filter: the same reads");
	}

	@Test
	void aPageThatAsksForNothingNewReadsNothingNew() throws Exception {
		ReleaseData r = fixture();
		UserData reader = orgReader();
		Map<String, Long> calls = calls(r.getUuid(),
				() -> data(asUser(reader, PLAIN_PAGE, vars("r", r.getUuid().toString(), "l", 50)),
						"getReleaseSbomComponentsPage"));
		assertEquals(expected(0, 0, 0, 0, 0), calls);
	}

	@Test
	void aRedactedCallerSelectingSafetyReadsNoSafety() throws Exception {
		ReleaseData r = fixture();
		UserData resourceOnly = releaseHolder(RESOURCE_ONLY, r);
		Map<String, Long> calls = calls(r.getUuid(), () -> page(resourceOnly, r.getUuid(), null, null, 50, null));
		assertEquals(0L, calls.get("fullView"), String.valueOf(calls));
		assertEquals(0L, calls.get("pendingRead"), String.valueOf(calls));
		assertEquals(0L, calls.get("appliedFor"), String.valueOf(calls));
	}
}
