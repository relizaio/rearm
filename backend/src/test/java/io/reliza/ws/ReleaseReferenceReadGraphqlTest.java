/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ReleaseReferenceService;

/**
 * Release references, what the three queries answer for a reader of both ends (TPF-306, design 3.7 and 3.8; tests
 * T-2050 to T-2054, T-2059 to T-2062, T-2066 and T-2074): the scope of a range evaluated on read, versions outside
 * the order, the standing mark, both halves of the release-side query, a scheme that changed, paging and its bounds,
 * a source that lost its identifier, an archived target, archived links and the scan limit.
 */
class ReleaseReferenceReadGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";
	private static final String DERIVED_FROM = "DERIVED_FROM";

	private UserData reader(UUID org, UUID... components) throws Exception {
		Map<UUID, PermissionType> grants = new HashMap<>();
		for (UUID c : components) grants.put(c, PermissionType.READ_ONLY);
		return user(org, grants);
	}

	private Map<String, Object> linkRow(UUID link) {
		return jdbc.queryForMap("SELECT revision, last_updated_date, record_data::text AS record"
				+ " FROM rearm.release_references WHERE uuid = ?", link);
	}

	@Test
	void t2050_theLinksOfASourceCarryTheirScope() throws Exception {
		World w = world();
		UUID q = product(w.org());
		release(w.org(), q, "0.9.0");
		UUID q100 = release(w.org(), q, "1.0.0");
		UUID q150 = release(w.org(), q, "1.5.0");
		release(w.org(), q, "2.0.0");
		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID range = rangeLink(w.org(), w.d1(), w.d(), q, "vers:semver/>=1.0.0|<2.0.0");
		signInAs(reader(w.org(), w.d(), w.p(), q));

		List<Map<String, Object>> links = ofSourceLinks(w.d1());
		assertEquals(Set.of(pin, range), Set.copyOf(uuids(links)));
		Map<String, Object> pinScope = scopeOf(linkOf(links, pin));
		assertEquals("RESOLVED", pinScope.get("state"));
		assertEquals(1, pinScope.get("tested"));
		assertEquals(1, pinScope.get("total"));
		assertEquals(0, pinScope.get("noOrder"));
		assertEquals(List.of(w.p100()), scopeReleases(linkOf(links, pin)));
		Map<String, Object> rangeScope = scopeOf(linkOf(links, range));
		assertEquals("RESOLVED", rangeScope.get("state"));
		assertEquals(4, rangeScope.get("tested"));
		assertEquals(2, rangeScope.get("total"));
		assertEquals(0, rangeScope.get("noOrder"));
		assertEquals(List.of(q150, q100), scopeReleases(linkOf(links, range)), "newest first");
		assertEquals("BOUNDED", linkOf(links, range).get("rangeExtent"));
		assertEquals("RANGE", linkOf(links, range).get("targetMode"));
		assertNull(linkOf(links, range).get("targetRelease"));
		assertEquals("PIN", linkOf(links, pin).get("targetMode"));

		assertEquals(Set.of(pin, range), Set.copyOf(uuids(links(dgsQueryExecutor.execute(OF_SOURCE_DEFAULT,
				Map.of("r", w.d1().toString())), "releaseReferencesOfSource"))), "ACTIVE when no status is sent");
	}

	@Test
	void t2051_aBoundedRangeGainsAReleaseCreatedLaterWithoutAWrite() throws Exception {
		World w = world();
		UUID q = product(w.org());
		release(w.org(), q, "0.9.0");
		UUID q100 = release(w.org(), q, "1.0.0");
		UUID q150 = release(w.org(), q, "1.5.0");
		release(w.org(), q, "2.0.0");
		UUID range = rangeLink(w.org(), w.d1(), w.d(), q, "vers:semver/>=1.0.0|<2.0.0");
		Map<String, Object> before = linkRow(range);
		signInAs(reader(w.org(), w.d(), q));

		UUID q170 = release(w.org(), q, "1.7.0");
		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), range);
		assertEquals(3, scopeOf(link).get("total"));
		assertEquals(5, scopeOf(link).get("tested"));
		assertEquals(List.of(q170, q150, q100), scopeReleases(link));
		assertEquals(List.of(range), uuids(toReleaseLinks(q170, DESCRIBES)));
		assertEquals(before, linkRow(range), "nothing is written to the link");
	}

	@Test
	void t2052_aVersionOutsideTheOrderNeverJoinsARangeAndNeedsAPin() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UUID q100 = release(w.org(), q, "1.0.0");
		UUID feature = release(w.org(), q, "feature-x.0");
		UUID star = rangeLink(w.org(), w.d1(), w.d(), q, "vers:semver/*");
		signInAs(reader(w.org(), w.d(), q));

		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), star);
		assertEquals(1, scopeOf(link).get("noOrder"));
		assertEquals(1, scopeOf(link).get("total"));
		assertEquals(2, scopeOf(link).get("tested"));
		assertEquals(List.of(q100), scopeReleases(link));
		assertEquals("STANDING", link.get("rangeExtent"));
		assertTrue(toReleaseLinks(feature, DESCRIBES).isEmpty());
		assertEquals(List.of(star), uuids(toReleaseLinks(q100, DESCRIBES)));

		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, q, feature);
		List<Map<String, Object>> after = toReleaseLinks(feature, DESCRIBES);
		assertEquals(List.of(pin), uuids(after));
		assertEquals("PIN", after.get(0).get("targetMode"));
		assertNull(after.get(0).get("scope"), "the release-side query answers without scope");
	}

	@Test
	void t2053_aStandingRangeGainsTheReleasesAboveItsStartAndABoundedOneDoesNot() throws Exception {
		World w = world();
		UUID p1 = product(w.org());
		UUID p2 = product(w.org());
		for (UUID p : List.of(p1, p2)) {
			release(w.org(), p, "1.0.0");
			release(w.org(), p, "1.5.0");
		}
		UUID standing = rangeLink(w.org(), w.d1(), w.d(), p1, "vers:semver/>=1.0.0");
		UUID bounded = rangeLink(w.org(), w.d1(), w.d(), p2, "vers:semver/>=1.0.0|<2.0.0");
		signInAs(reader(w.org(), w.d(), p1, p2));

		List<Map<String, Object>> links = ofSourceLinks(w.d1());
		assertEquals("STANDING", linkOf(links, standing).get("rangeExtent"));
		assertEquals("BOUNDED", linkOf(links, bounded).get("rangeExtent"));
		assertEquals(2, scopeOf(linkOf(links, standing)).get("total"));
		assertEquals(2, scopeOf(linkOf(links, bounded)).get("total"));

		UUID p1200 = release(w.org(), p1, "2.0.0");
		UUID p2200 = release(w.org(), p2, "2.0.0");
		links = ofSourceLinks(w.d1());
		assertEquals(3, scopeOf(linkOf(links, standing)).get("total"));
		assertEquals(p1200, scopeReleases(linkOf(links, standing)).get(0));
		assertEquals(2, scopeOf(linkOf(links, bounded)).get("total"));
		assertFalse(scopeReleases(linkOf(links, bounded)).contains(p2200));
		assertEquals(3, scopeOf(linkOf(links, bounded)).get("tested"));
	}

	@Test
	void t2054_theLinksThatReachAReleaseArePinsOnItAndRangesThatHoldItsVersion() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID pin150 = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		UUID pin100 = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID range1 = rangeLink(w.org(), w.d1(), w.d(), w.p(), "vers:semver/>=1.0.0|<2.0.0");
		UUID range2 = rangeLink(w.org(), d2, w.d(), w.p(), "vers:semver/>=2.0.0");
		UUID derived = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p150());
		signInAs(reader(w.org(), w.d(), w.p()));

		assertEquals(Set.of(pin150, range1), Set.copyOf(uuids(toReleaseLinks(w.p150(), DESCRIBES))));
		assertEquals(Set.of(pin100, range1), Set.copyOf(uuids(toReleaseLinks(w.p100(), DESCRIBES))));
		assertEquals(List.of(range2), uuids(toReleaseLinks(w.p200(), DESCRIBES)));
		assertEquals(List.of(derived), uuids(toReleaseLinks(w.p150(), DERIVED_FROM)));
		assertTrue(toReleaseLinks(w.p200(), DERIVED_FROM).isEmpty());
	}

	@Test
	void t2059_aRangeIsNeverReadUnderAnotherSchemeAndReachesNothingAfterTheSchemeChanges() throws Exception {
		World w = world();
		UUID range = rangeLink(w.org(), w.d1(), w.d(), w.p(), "vers:semver/>=1.0.0");
		signInAs(reader(w.org(), w.d(), w.p()));
		assertEquals(List.of(range), uuids(toReleaseLinks(w.p150(), DESCRIBES)));
		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), range);
		assertEquals("RESOLVED", scopeOf(link).get("state"));
		assertEquals("STANDING", link.get("rangeExtent"));

		jdbc.update("UPDATE rearm.components SET record_data = jsonb_set(record_data, '{versionSchema}',"
				+ " to_jsonb(CAST(? AS text))) WHERE uuid = ?", "YYYY.0M.Micro", w.p());
		link = linkOf(ofSourceLinks(w.d1()), range);
		assertEquals("SCHEME_CHANGED", scopeOf(link).get("state"));
		assertEquals(0, scopeOf(link).get("total"));
		assertEquals(0, scopeOf(link).get("tested"));
		assertNull(link.get("rangeExtent"));
		assertEquals("vers:semver/>=1.0.0", link.get("targetRange"));
		assertTrue(toReleaseLinks(w.p150(), DESCRIBES).isEmpty());
		assertEquals("ACTIVE", status(range));

		signInAs(w.w());
		assertEquals("ARCHIVED", data(archive(range), "archiveReleaseReference").get("status"));
	}

	@Test
	void t2060_aComponentsLinksArePagedNewestFirstWithinTheirBounds() throws Exception {
		World w = world();
		UUID oldest = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID middle = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		UUID newest = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200());
		signInAs(reader(w.org(), w.d(), w.p()));

		Page first = toComponentPage(w.p(), DESCRIBES, 2, null);
		assertEquals(List.of(newest, middle), first.uuids());
		assertTrue(first.hasMore());
		Page second = toComponentPage(w.p(), DESCRIBES, 2, 2);
		assertEquals(List.of(oldest), second.uuids());
		assertFalse(second.hasMore());
		Page exact = toComponentPage(w.p(), DESCRIBES, 3, null);
		assertEquals(List.of(newest, middle, oldest), exact.uuids());
		assertFalse(exact.hasMore(), "a page that holds the last link has no more");
		Page byDefault = page(dgsQueryExecutor.execute(TO_COMPONENT_DEFAULT,
				Map.of("c", w.p().toString(), "t", DESCRIBES)));
		assertEquals(List.of(newest, middle, oldest), byDefault.uuids());
		Map<String, Object> scope = scopeOf(first.references().get(0));
		assertEquals("RESOLVED", scope.get("state"));
		assertEquals(List.of(w.p200()), scopeReleases(first.references().get(0)));
		assertTrue(toComponentPage(w.p(), DERIVED_FROM, null, null).references().isEmpty());

		assertEquals(List.of(newest, middle, oldest), toComponentPage(w.p(), DESCRIBES,
				ReleaseReferenceService.PAGE_LIMIT_MAX, 0).uuids(), "the largest page is allowed");
		assertTrue(toComponentPage(w.p(), DESCRIBES, 1, ReleaseReferenceService.PAGE_OFFSET_MAX).references()
				.isEmpty(), "the largest offset is allowed");
		for (int[] bad : new int[][] { {0, 0}, {201, 0}, {1, -1}, {1, 10_001} }) {
			ExecutionResult r = toComponent(w.p(), DESCRIBES, bad[0], bad[1]);
			String message = onlyError(r);
			assertTrue(message.startsWith(bad[0] < 1 || bad[0] > 200 ? "limit must be from 1 to 200"
					: "offset must be from 0 to 10000"), message);
			assertNull(((Map<?, ?>) r.getData()).get("releaseReferencesToComponent"));
		}
	}

	@Test
	void t2061_aSourceThatLostItsIdentifierKeepsItsLinksAndMakesNoNewOne() throws Exception {
		World w = world();
		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		jdbc.update("UPDATE rearm.components SET record_data = jsonb_set(record_data, '{identifiers}',"
				+ " '[]'::jsonb) WHERE uuid = ?", w.d());
		signInAs(reader(w.org(), w.d(), w.p()));
		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), pin);
		assertEquals(List.of(), componentField(link, "sourceComponent", "documentIdentifiers"));

		signInAs(w.w());
		assertEquals("SOURCE_NOT_A_DOCUMENT", reason(create(pin(w.d1(), DESCRIBES, w.p(), w.p150()))));
	}

	@Test
	void t2062_aLinkToAnArchivedTargetIsServedAndCanBeArchived() throws Exception {
		World w = world();
		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		componentService.archiveComponent(w.p(), WU);
		signInAs(reader(w.org(), w.d(), w.p()));
		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), pin);
		assertEquals("ARCHIVED", componentField(link, "targetComponent", "status"));

		signInAs(w.w());
		assertEquals("ARCHIVED", data(archive(pin), "archiveReleaseReference").get("status"));
	}

	@Test
	void t2066_theArchivedLinksOfASourceAreReadByTheirStatus() throws Exception {
		World w = world();
		UUID live = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID gone = rangeLink(w.org(), w.d1(), w.d(), w.p(), "vers:semver/>=1.0.0");
		releaseReferenceService.archive(gone, w.d(), w.p(), WhoUpdated.getWhoUpdated(w.w()));
		signInAs(reader(w.org(), w.d(), w.p()));

		List<Map<String, Object>> archived = ofSourceLinks(w.d1(), "ARCHIVED");
		assertEquals(List.of(gone), uuids(archived));
		Map<String, Object> a = archived.get(0);
		assertEquals("ARCHIVED", a.get("status"));
		assertEquals(w.w().getUuid().toString(), a.get("archivedBy"));
		assertNotNull(a.get("archivedDate"));
		assertNull(a.get("scope"), "an archived link has no scope");
		assertEquals(List.of(live), uuids(ofSourceLinks(w.d1(), "ACTIVE")));
	}

	@Test
	void t2074_theScanTestsTheNewestUpToItsLimitAndSaysPartialBeyond() throws Exception {
		World w = world();
		UUID q = product(w.org());
		release(w.org(), q, "1.0.0");
		UUID q110 = release(w.org(), q, "1.1.0");
		UUID q120 = release(w.org(), q, "1.2.0");
		UUID star = rangeLink(w.org(), w.d1(), w.d(), q, "vers:semver/*");
		setScanLimit(3);
		signInAs(reader(w.org(), w.d(), q));

		Map<String, Object> scope = scopeOf(linkOf(ofSourceLinks(w.d1()), star));
		assertEquals("RESOLVED", scope.get("state"), "exactly the limit is every release");
		assertEquals(3, scope.get("tested"));
		assertEquals(3, scope.get("total"));

		UUID q130 = release(w.org(), q, "1.3.0");
		Map<String, Object> link = linkOf(ofSourceLinks(w.d1()), star);
		assertEquals("PARTIAL", scopeOf(link).get("state"));
		assertEquals(3, scopeOf(link).get("tested"));
		assertEquals(3, scopeOf(link).get("total"));
		assertEquals(List.of(q130, q120, q110), scopeReleases(link));
		assertEquals("PARTIAL", scopeOf(toComponentPage(q, DESCRIBES, null, null).references().get(0)).get("state"));
	}
}
