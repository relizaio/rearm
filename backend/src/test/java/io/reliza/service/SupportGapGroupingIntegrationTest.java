/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.model.SbomComponentPage;
import io.reliza.model.SupportAttestationFilter;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;

/**
 * FDAW-22 rows 7 and 8 (REQ-412, REQ-414): the groups by type and namespace (stored spelling for the filter,
 * decoded for display), each filter round trip, the order, and the caps of 50 types, 100 namespaces and 200
 * sources with what they cut.
 */
class SupportGapGroupingIntegrationTest extends SupportGapTestBase {

	@Test
	void eachFormRoundTripsItsKeysAndTheOrderIsCountTypeKey() throws Exception {
		UUID release = newRelease();
		String babel = "pkg:npm/%40babel/core@7.29.7";
		String golang = "pkg:golang/github.com/acme/x@v1";
		String leftPad = "pkg:npm/left-pad@1.3.0";
		String vendored = "vendored:not-a-purl";
		Map<String, UUID> c = releaseOf(release, babel, golang, leftPad, vendored);
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);

		assertEquals(Arrays.asList("npm", "golang", null), s.missingByType().stream().map(SupportGapGroup::type)
				.toList(), "count descending, then type, the non-purl group last");
		assertTrue(s.missingByType().stream().allMatch(g -> SupportGapNamespaceForm.TYPE == g.namespaceForm()));
		assertEquals(Arrays.asList("github.com/acme", null, "%40babel"), s.missingByNamespace().stream()
				.map(SupportGapGroup::namespaceKey).toList(), "type, then key with no namespace first");
		assertEquals(Arrays.asList("github.com/acme", null, "@babel"), s.missingByNamespace().stream()
				.map(SupportGapGroup::namespace).toList(), "decoded for display");

		assertEquals(Set.of(c.get(babel), c.get(leftPad)), Set.copyOf(walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByType().get(0)))));
		assertEquals(List.of(c.get(golang)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByType().get(1))));
		assertEquals(List.of(c.get(vendored)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByType().get(2))));
		assertEquals(List.of(c.get(golang)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByNamespace().get(0))));
		assertEquals(List.of(c.get(leftPad)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByNamespace().get(1))));
		assertEquals(List.of(c.get(babel)), walk(release, filterOf(SupportGapFact.SUPPORT_DATA,
				s.missingByNamespace().get(2))));
	}

	/** The pages of one walk under a gap, at {@code limit}, with the search; each page as the service gives it. */
	private List<SbomComponentPage> pages(UUID release, String search, int limit, SupportGapFilter gap)
			throws Exception {
		List<SbomComponentPage> out = new ArrayList<>();
		UUID after = null;
		for (int i = 0; i < 100; i++) {
			SbomComponentPage p = sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
					SupportAttestationFilter.ALL, search, limit, after, gap);
			out.add(p);
			if (!p.hasMore()) break;
			after = p.endCursor();
		}
		return out;
	}

	/**
	 * {@link #pages} on one connection with index scans off and a custom plan per execution, so a statement without
	 * ORDER BY answers in heap order rather than in the order of the (org, canonical_purl) index.
	 */
	private List<SbomComponentPage> pagesInHeapOrder(UUID release, String search, int limit, SupportGapFilter gap) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			jdbc.execute("SET LOCAL enable_indexscan = off");
			jdbc.execute("SET LOCAL enable_indexonlyscan = off");
			// Replanned at each execution, so a plan cached before these settings cannot answer.
			jdbc.execute("SET LOCAL plan_cache_mode = force_custom_plan");
			try {
				return pages(release, search, limit, gap);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private static List<UUID> idsOf(List<SbomComponentPage> pages) {
		List<UUID> out = new ArrayList<>();
		for (SbomComponentPage p : pages) out.addAll(p.componentUuids());
		return out;
	}

	/** Row 20 (round 3, T-4): a group larger than the page walks in (canonical_purl, uuid) order with its total. */
	@Test
	void aGapGroupWalksAcrossPagesInOrderWithItsTotal() throws Exception {
		UUID release = newRelease();
		List<String> group = List.of("pkg:npm/walkx-a@1.0.0", "pkg:npm/walkx-b@1.0.0", "pkg:npm/walkx-c@1.0.0",
				"pkg:npm/walkx-d@1.0.0", "pkg:npm/walkx-e@1.0.0", "pkg:npm/walky-f@1.0.0", "pkg:npm/walky-g@1.0.0",
				"pkg:npm/walky-h@1.0.0");
		List<String> descending = new ArrayList<>(group);
		descending.sort(Comparator.reverseOrder());
		descending.add("pkg:npm/%40walk/walkx-z@1.0.0");
		descending.add("pkg:maven/org.walk/walkx-m@1.0.0");
		Map<String, UUID> c = releaseOf(release, descending.toArray(String[]::new));
		// The expected order, computed here: by key, then uuid (the keys are distinct, so the key decides).
		List<UUID> expected = group.stream().sorted().map(c::get).toList();
		SupportGapFilter gap = filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NO_NAMESPACE",
				"type", "npm");
		SupportGapGroup summary = fact(gaps(release), SupportGapFact.SUPPORT_DATA).missingByNamespace().stream()
				.filter(g -> SupportGapNamespaceForm.NO_NAMESPACE == g.namespaceForm() && "npm".equals(g.type()))
				.findFirst().orElseThrow();
		assertEquals(8, summary.count());

		List<SbomComponentPage> pages = pages(release, null, 3, gap);
		assertEquals(List.of(3, 3, 2), pages.stream().map(p -> p.componentUuids().size()).toList());
		assertEquals(List.of(true, true, false), pages.stream().map(SbomComponentPage::hasMore).toList());
		for (SbomComponentPage p : pages) assertEquals(8L, p.totalCount(), "every page's total is the group's");
		assertEquals(summary.count(), pages.get(0).totalCount());
		assertEquals(expected, idsOf(pages), "(canonical_purl, uuid) order, no repeat, none missing");
		// The same walk under a plan that reads the rows in heap order (inserted descending): only the statement's
		// ORDER BY can make the order, not the (org, canonical_purl) index the planner may pick otherwise.
		assertEquals(expected, idsOf(pagesInHeapOrder(release, null, 3, gap)), "order under a heap-order plan");

		List<SbomComponentPage> searched = pages(release, "walkx", 3, gap);
		assertEquals(expected.subList(0, 5), idsOf(searched), "search keeps the order");
		assertEquals(List.of(true, false), searched.stream().map(SbomComponentPage::hasMore).toList());
		for (SbomComponentPage p : searched) assertEquals(5L, p.totalCount());
	}

	/**
	 * SAFE-89 b1 (REQ-8901): the page method with both narrowings. {@code keep} removes ids before the ids join, then
	 * the gap reads its group's rows over the kept ids, so the walk and the total see only the kept members.
	 */
	@Test
	void aGapPageListsAndCountsOnlyTheMembersTheRowPredicateKeeps() throws Exception {
		UUID release = newRelease();
		List<String> group = List.of("pkg:npm/keepx-a@1.0.0", "pkg:npm/keepx-b@1.0.0", "pkg:npm/keepx-c@1.0.0",
				"pkg:npm/keepx-d@1.0.0");
		String outside = "pkg:maven/org.keep/keepx-m@1.0.0";
		List<String> all = new ArrayList<>(group);
		all.add(outside);
		Map<String, UUID> c = releaseOf(release, all.toArray(String[]::new));
		SupportGapFilter gap = filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "NO_NAMESPACE",
				"type", "npm");
		UUID rejected = c.get(group.get(1));
		List<UUID> kept = group.stream().map(c::get).filter(id -> !rejected.equals(id)).sorted().toList();

		List<SbomComponentPage> pages = new ArrayList<>();
		UUID after = null;
		for (int i = 0; i < 100; i++) {
			SbomComponentPage p = sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
					SupportAttestationFilter.ALL, null, 2, after, gap, id -> !rejected.equals(id));
			pages.add(p);
			if (!p.hasMore()) break;
			after = p.endCursor();
		}
		List<UUID> walked = idsOf(pages);
		assertEquals(kept.size(), walked.size(), "each kept member once");
		assertEquals(Set.copyOf(kept), Set.copyOf(walked), "exactly the kept group members");
		assertFalse(walked.contains(c.get(outside)), "the row outside the group never appears");
		for (SbomComponentPage p : pages) {
			assertEquals((long) kept.size(), p.totalCount(), "the total counts the kept members");
		}

		SbomComponentPage none = sbomComponentService.listReleaseSbomComponentPage(org.getUuid(), release,
				SupportAttestationFilter.ALL, null, 2, null, gap, id -> false);
		assertTrue(none.componentUuids().isEmpty());
		assertEquals(0L, none.totalCount());
		assertFalse(none.hasMore());
	}

	/** Row 20, the GlucoView shape: the npm group (462) at limit 50 walks 10 pages in the database's order. */
	@Test
	void theGlucoViewNpmGroupWalksTenPagesInOrder() throws Exception {
		UUID release = newRelease();
		Map<String, UUID> c = releaseOf(release, SupportGapShapeFixtureIntegrationTest.keysOf(
				SupportGapShapeFixtureIntegrationTest.glucoView()).toArray(String[]::new));
		String joined = c.values().stream().map(UUID::toString).collect(Collectors.joining(","));
		List<UUID> expected = jdbc.queryForList("SELECT uuid FROM rearm.sbom_components"
				+ " WHERE uuid = ANY(CAST(string_to_array(?, ',') AS uuid[])) AND canonical_purl LIKE 'pkg:npm/%'"
				+ " ORDER BY canonical_purl ASC, uuid ASC", UUID.class, joined);
		assertEquals(462, expected.size());
		List<SbomComponentPage> pages = pages(release, null, 50,
				filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"));
		assertEquals(10, pages.size());
		assertEquals(462L, pages.get(0).totalCount());
		List<UUID> walked = idsOf(pages);
		assertEquals(462, Set.copyOf(walked).size(), "no repeat");
		assertEquals(expected, walked);
		assertEquals(expected, idsOf(pagesInHeapOrder(release, null, 50,
				filter("fact", "SUPPORT_DATA", "kind", "MISSING", "namespaceForm", "TYPE", "type", "npm"))));
	}

	@Test
	void namespacesAreCappedAtOneHundredWithTheRestCounted() throws Exception {
		UUID release = newRelease();
		List<String> keys = new ArrayList<>();
		for (int i = 0; i <= 100; i++) keys.add("pkg:maven/ns%03d/c@1".formatted(i));
		for (int j = 0; j < 5; j++) keys.add("pkg:maven/big/c" + j + "@1");
		releaseOf(release, keys.toArray(String[]::new));
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		assertEquals(100, s.missingByNamespace().size());
		assertEquals("big", s.missingByNamespace().get(0).namespaceKey());
		assertEquals(5, s.missingByNamespace().get(0).count());
		assertTrue(s.missingByNamespaceTruncated());
		assertEquals(2, s.missingByNamespaceRest());
		assertEquals(2, s.missingByNamespaceRestGroups());
		assertEquals(s.missing(), s.missingByNamespace().stream().mapToInt(SupportGapGroup::count).sum()
				+ s.missingByNamespaceRest());
		assertFalse(s.missingByTypeTruncated());
	}

	@Test
	void typesAreCappedAtFifty() throws Exception {
		UUID release = newRelease();
		List<String> keys = new ArrayList<>();
		for (int i = 0; i <= 50; i++) keys.add("pkg:t%02d/c@1".formatted(i));
		releaseOf(release, keys.toArray(String[]::new));
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		assertEquals(50, s.missingByType().size());
		assertTrue(s.missingByTypeTruncated());
		assertEquals(51, s.missing());
		assertEquals(51, s.missingByNamespace().size() + s.missingByNamespaceRestGroups());
	}

	@Test
	void sourcesAreCappedAtTwoHundredWithTheRestCounted() throws Exception {
		UUID release = newRelease();
		List<String> keys = new ArrayList<>();
		for (int i = 0; i <= 200; i++) keys.add("pkg:npm/s" + i + "@1");
		Map<String, UUID> c = releaseOf(release, keys.toArray(String[]::new));
		UUID by = random();
		for (String k : keys) {
			UUID act = act(SupportBulkActKind.LEVEL_OF_SUPPORT, Map.of("form", "TYPE", "type", "npm"), by);
			row(c.get(k), k, manualLevel(act));
		}
		SupportGapFactSummary s = fact(gaps(release), SupportGapFact.SUPPORT_DATA);
		assertEquals(201, s.filled());
		assertEquals(200, s.sources().size());
		assertTrue(s.sources().stream().allMatch(g -> SupportGapGroupKind.BULK == g.kind()));
		assertTrue(s.sourcesTruncated());
		assertEquals(1, s.sourcesRest());
		assertEquals(s.filled(), s.sources().stream().mapToInt(SupportGapGroup::count).sum() + s.sourcesRest());
	}
}
