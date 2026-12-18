/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * Branch links on real rows, the edges of the reads (TPF-352, design 3.6; mutation round 1): the order of the
 * merged list of a release's page by creation and then by uuid text, as the statements give it; the cut of every
 * list at 400 newest first, for the caller who reads everything and for the one who reads two components; the
 * archived link and the link of a release without a branch, which carry no or the plain mark; and the refusals of
 * the branch query for a branch whose component is gone, whose organization is gone or is not its component's.
 */
class ReleaseReferenceBranchEdgeGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";
	private static final String PREFIX = "ee377000-0000-0000-0000-";
	private static final String TARGETS = "ff377000-0000-0000-0000-";
	private static final String HIDDEN_TARGETS = "fe377000-0000-0000-0000-";

	@AfterEach
	void dropSeededRows() {
		jdbc.update("DELETE FROM rearm.release_references WHERE uuid::text LIKE ?", PREFIX + "%");
		jdbc.update("DELETE FROM rearm.releases WHERE uuid::text LIKE ? OR uuid::text LIKE ?", TARGETS + "%",
				HIDDEN_TARGETS + "%");
	}

	private static UUID seeded(int n) {
		return UUID.fromString(PREFIX + String.format("%012d", n));
	}

	private void at(UUID link, int minutes) {
		jdbc.update("UPDATE rearm.release_references SET created_date = TIMESTAMPTZ '2026-02-01 00:00:00+00'"
				+ " + ? * INTERVAL '1 minute' WHERE uuid = ?", minutes, link);
	}

	/**
	 * {@code n} live pins over P from a branch ({@code key} sourceBranch) or a release ({@code sourceRelease}), made g
	 * minutes after a fixed instant. A pin must name a release that exists, so the {@code n} releases it names are
	 * copies of a release of P (version 2.0.g, uuid TARGETS + g); a copy that is there already is kept.
	 */
	private void seed(int first, int uuidStep, int n, int minuteStep, int minuteShift, String key, UUID source, UUID org,
			UUID d, UUID p) {
		seedTo(first, uuidStep, n, minuteStep, minuteShift, key, source, org, d, p, TARGETS);
	}

	/** As {@link #seed}, the {@code n} releases copied from a release of {@code p} being named {@code targets} + g. */
	private void seedTo(int first, int uuidStep, int n, int minuteStep, int minuteShift, String key, UUID source, UUID org,
			UUID d, UUID p, String targets) {
		jdbc.update("INSERT INTO rearm.releases (uuid, created_date, record_data) SELECT"
				+ " CAST(? || lpad(g::text, 12, '0') AS uuid), t.created_date,"
				+ " jsonb_set(jsonb_set(t.record_data - 'marketingVersion', '{uuid}', to_jsonb(? || lpad(g::text, 12, '0'))),"
				+ " '{version}', to_jsonb('2.0.' || g))"
				+ " FROM generate_series(1, ?) g, (SELECT created_date, record_data FROM rearm.releases"
				+ " WHERE record_data->>'component' = ? ORDER BY created_date, uuid LIMIT 1) t ON CONFLICT (uuid) DO NOTHING",
				targets, targets, n, p.toString());
		jdbc.update("INSERT INTO rearm.release_references (uuid, created_date, record_data) SELECT"
				+ " CAST(? || lpad((? + ? * g)::text, 12, '0') AS uuid),"
				+ " TIMESTAMPTZ '2026-02-01 00:00:00+00' + (? * g + ?) * INTERVAL '1 minute',"
				+ " jsonb_build_object('org', ?::text, 'type', 'DESCRIBES', 'status', 'ACTIVE', '" + key + "', ?::text,"
				+ ("sourceBranch".equals(key) ? " 'minLifecycle', 'ASSEMBLED'," : "")
				+ " 'sourceComponent', ?::text, 'targetComponent', ?::text,"
				+ " 'targetRelease', CAST(? || lpad(g::text, 12, '0') AS text)) FROM generate_series(1, ?) g",
				PREFIX, first, uuidStep, minuteStep, minuteShift, org.toString(), source.toString(), d.toString(), p.toString(),
				targets, n);
	}

	@Test
	void theMergedListOfAReleaseIsNewestFirstThenByUuidTextWhicheverListALinkCameFrom() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID l1 = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID l2 = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		UUID lb1 = branchLink(w.org(), b, w.d(), null, w.p(), w.p200(), null);
		UUID lb2 = branchLink(w.org(), b, w.d(), null, w.p(), null, "vers:semver/>=1.0.0");
		at(l1, 1);
		at(lb1, 2);
		at(l2, 3);
		at(lb2, 4);
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));
		assertEquals(List.of(lb2, l2, lb1, l1), uuids(ofSourceLinks(r1)), "by creation, whichever list a link came from");
		assertEquals(List.of(lb2, lb1), uuids(ofSourceBranchLinks(b, null)));

		for (UUID l : List.of(l1, l2, lb1, lb2)) at(l, 7);
		List<UUID> byText = new ArrayList<>(List.of(l1, l2, lb1, lb2));
		byText.sort(Comparator.comparing(UUID::toString));
		assertEquals(byText, uuids(ofSourceLinks(r1)), "equal creation dates: the uuid text, ascending, in both lists");
		assertEquals(byText.stream().filter(u -> u.equals(lb1) || u.equals(lb2)).toList(),
				uuids(ofSourceBranchLinks(b, null)));
	}

	@Test
	void everyListIsCutAtFourHundredNewestFirstForACallerWhoReadsAllAndForOneWhoReadsTwoComponents() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID b2 = featureBranch(w.d());
		UUID r2 = releaseAt(w.org(), w.d(), b2, "0.2.0", ReleaseLifecycle.ASSEMBLED, 1);
		seed(1000, 1, 401, 1, 0, "sourceBranch", b, w.org(), w.d(), w.p());
		seed(3000, 1, 150, 2, 0, "sourceRelease", r2, w.org(), w.d(), w.p());
		seed(4000, 1, 251, 2, -1, "sourceBranch", b2, w.org(), w.d(), w.p());
		List<UUID> branchNewestFirst = new ArrayList<>();
		for (int g = 401; g >= 2; g--) branchNewestFirst.add(seeded(1000 + g));
		record Row(int minutes, UUID uuid) {}
		List<Row> merged = new ArrayList<>();
		for (int g = 1; g <= 150; g++) merged.add(new Row(2 * g, seeded(3000 + g)));
		for (int g = 1; g <= 251; g++) merged.add(new Row(2 * g - 1, seeded(4000 + g)));
		merged.sort(Comparator.comparingInt(Row::minutes).reversed());
		List<UUID> mergedNewestFirst = merged.stream().limit(400).map(Row::uuid).toList();
		Map<String, UserData> callers = new HashMap<>();
		callers.put("all", orgUser(w.org(), PermissionType.READ_ONLY));
		callers.put("two", user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_ONLY)));
		for (Map.Entry<String, UserData> c : callers.entrySet()) {
			signInAs(c.getValue());
			assertEquals(branchNewestFirst, uuids(ofSourceBranchLinks(b, null)), "the branch query, caller " + c.getKey());
			assertEquals(mergedNewestFirst, uuids(ofSourceLinks(r2)), "the page of a release, caller " + c.getKey());
		}
		jdbc.update("DELETE FROM rearm.release_references WHERE uuid = ?", seeded(1401));
		signInAs(callers.get("all"));
		assertEquals(400, ofSourceBranchLinks(b, null).size(), "400 links left: all of them");
		jdbc.update("DELETE FROM rearm.release_references WHERE uuid = ?", seeded(1400));
		assertEquals(399, ofSourceBranchLinks(b, null).size());
	}

	@Test
	void anArchivedReleaseLinkAndALinkOfAReleaseWithoutABranchAreMarkedAsTheyShouldBe() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID r2 = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 2);
		UUID archived = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		releaseReferenceService.archive(archived, w.d(), w.p(), WU);
		UUID older = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		UUID newest = pinLink(w.org(), r2, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200());
		UUID lone = releaseOn(w.org(), w.d(), featureBranch(w.d()), "0.9.0");
		UUID noBranchLive = pinLink(w.org(), lone, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID noBranchDerived = pinLink(w.org(), lone, w.d(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p150());
		UUID noBranchArchived = pinLink(w.org(), lone, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200());
		releaseReferenceService.archive(noBranchArchived, w.d(), w.p(), WU);
		jdbc.update("UPDATE rearm.releases SET record_data = record_data - 'branch' WHERE uuid = ?", lone);
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		Map<String, Object> gone = linkOf(ofSourceLinks(r1, "ARCHIVED"), archived);
		assertEquals("ARCHIVED", gone.get("status"));
		assertNull(gone.get("supersession"), "an archived link carries no mark");
		assertNull(gone.get("supersededBy"));
		Map<String, Object> live = linkOf(ofSourceLinks(r1), older);
		assertEquals("SUPERSEDED", live.get("supersession"));
		assertEquals(r2, uuidField(live, "supersededBy"));
		Map<String, Object> current = linkOf(ofSourceLinks(r2), newest);
		assertEquals("CURRENT", current.get("supersession"));
		assertNull(current.get("supersededBy"), "supersededBy is set exactly when the link is SUPERSEDED");

		Map<String, Object> plain = linkOf(toReleaseLinks(w.p100(), DESCRIBES), noBranchLive);
		assertEquals("CURRENT", plain.get("supersession"), "a release without a branch is the latest of nothing");
		assertNull(plain.get("supersededBy"));
		assertNull(linkOf(toReleaseLinks(w.p150(), "DERIVED_FROM"), noBranchDerived).get("supersession"));
		Map<String, Object> noneArchived = linkOf(ofSourceLinks(lone, "ARCHIVED"), noBranchArchived);
		assertNull(noneArchived.get("supersession"));
		assertNull(noneArchived.get("supersededBy"));
	}

	@Test
	void theBranchQueryRefusesABranchWhoseComponentOrOrganizationIsGoneOrNotItsComponents() throws Exception {
		World w = world();
		World other = world();
		UUID goneComponent = featureBranch(w.d());
		UUID goneOrg = featureBranch(w.d());
		UUID crossOrg = featureBranch(w.d());
		UUID fine = featureBranch(w.d());
		jdbc.update("UPDATE rearm.branches SET record_data = jsonb_set(record_data, '{component}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", UUID.randomUUID().toString(), goneComponent);
		jdbc.update("UPDATE rearm.branches SET record_data = record_data - 'org' WHERE uuid = ?", goneOrg);
		jdbc.update("UPDATE rearm.branches SET record_data = jsonb_set(record_data, '{org}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", other.org().toString(), crossOrg);
		String tag = suffix();
		User both = userService.createUser("TPF352 both " + tag, "tpf352-both-" + tag + "@release-references.io", true,
				List.of(w.org(), other.org()), "tpf352-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		for (UUID org : List.of(w.org(), other.org())) {
			userService.setUserPermission(both.getUuid(), org, PermissionScope.ORGANIZATION, org, PermissionType.ADMIN,
					List.of(PermissionFunction.RESOURCE), null, WU);
		}
		signInAs(userService.getUserData(both.getUuid()).orElseThrow());
		assertTrue(ofSourceBranch(fine, null).getErrors().isEmpty(), "a caller of both organizations reads a good branch");
		for (UUID branch : List.of(goneComponent, goneOrg, crossOrg)) {
			assertEquals(NOT_AUTHORIZED, onlyError(ofSourceBranch(branch, null)), "branch " + branch);
		}
	}

	@Test
	void equalCreationDatesInTheBranchQueryFallToTheUuidTextWhateverTheStoredOrder() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		seed(9000, -1, 8, 0, 0, "sourceBranch", b, w.org(), w.d(), w.p());
		List<UUID> ascending = new ArrayList<>();
		for (int g = 8; g >= 1; g--) ascending.add(seeded(9000 - g)); // stored g = 1 first: uuid 8999 first, the reverse
		for (UserData caller : List.of(orgUser(w.org(), PermissionType.READ_ONLY),
				user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_ONLY)))) {
			signInAs(caller);
			assertEquals(ascending, uuids(ofSourceBranchLinks(b, null)), "equal creation dates: the lower uuid text first");
		}
	}

	@Test
	void theCutOfAListCountsOnlyTheLinksTheCallerMayReadSoOlderReadableOnesAreNotPushedOut() throws Exception {
		World w = world();
		UUID hidden = product(w.org());
		release(w.org(), hidden, "1.0.0");
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID bl1 = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		UUID bl2 = branchLink(w.org(), b, w.d(), null, w.p(), w.p150(), null);
		UUID rl1 = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID rl2 = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		at(bl1, 1);
		at(bl2, 2);
		at(rl1, 3);
		at(rl2, 4);
		seedTo(5000, 1, 401, 1, 1000, "sourceBranch", b, w.org(), w.d(), hidden, HIDDEN_TARGETS);
		seedTo(6000, 1, 401, 1, 1000, "sourceRelease", r1, w.org(), w.d(), hidden, HIDDEN_TARGETS);
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_ONLY, w.p(), PermissionType.READ_ONLY)));
		assertEquals(List.of(bl2, bl1), uuids(ofSourceBranchLinks(b, null)),
				"401 newer links to a component the caller does not read: the two older readable ones are all there is");
		assertEquals(List.of(rl2, rl1, bl2, bl1), uuids(ofSourceLinks(r1)),
				"the page of a release: the same, from both lists, newest first");
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));
		assertEquals(400, ofSourceBranchLinks(b, null).size(), "a caller who reads everything gets the 400 newest");
		assertEquals(400, ofSourceLinks(r1).size());
	}
}
