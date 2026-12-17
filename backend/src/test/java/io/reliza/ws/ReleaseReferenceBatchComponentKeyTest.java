/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.BranchData.BranchType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * The component of the batch statement's key (TPF-352, design 3.6; mutation round 2 of TPF-377): a release row of the
 * same organization and ANOTHER component that carries the branch, a row no writer makes, takes no row of the branch's
 * own component, whether it is older, newer, of the same creation date or ahead by its line order, and the statement
 * answers the newest row of each component and lifecycle. Then through the queries, on a branch named with capitals and a slash
 * like the branch of the other component.
 */
class ReleaseReferenceBatchComponentKeyTest extends ReleaseReferenceReadTestBase {

	private static final String LIFECYCLES = "DRAFT,ASSEMBLED,READY_TO_SHIP,GENERAL_AVAILABILITY,END_OF_MARKETING,"
			+ "END_OF_DISTRIBUTION,END_OF_SUPPORT,END_OF_LIFE";

	private static final String NAME = "Release/Team-A_2026.1-RC";

	@Autowired private ReleaseRepository releaseRepository;

	private int versions = 0;

	private String version() {
		return "0." + (versions++) + ".0";
	}

	private void lineOrder(UUID release, String order) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{lineOrder}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", order, release);
	}

	/** Gives {@code release} {@code branch} as its branch and leaves its component: no writer makes such a row. */
	private UUID plant(UUID branch, UUID release) {
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{branch}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", branch.toString(), release);
		return release;
	}

	/** A release of {@code component}, created on a branch of its own and then planted on {@code branch}. */
	private UUID foreign(World w, UUID component, UUID branch, ReleaseLifecycle lifecycle, int minutes) throws Exception {
		return plant(branch, releaseAt(w.org(), component, featureBranch(component), version(), lifecycle, minutes));
	}

	private UUID own(World w, UUID branch, ReleaseLifecycle lifecycle, int minutes) throws Exception {
		return releaseAt(w.org(), w.d(), branch, version(), lifecycle, minutes);
	}

	private static UUID lowestText(List<UUID> uuids) {
		return uuids.stream().min((x, y) -> x.toString().compareTo(y.toString())).orElseThrow();
	}

	private Map<String, UUID> answer(World w, UUID... branches) {
		String csv = Arrays.stream(branches).map(UUID::toString).collect(Collectors.joining(","));
		List<BranchReleaseMark> rows = releaseRepository.findNewestReleaseMarksPerBranchAndLifecycle(csv, LIFECYCLES,
				w.org().toString());
		Map<String, UUID> out = new TreeMap<>();
		for (BranchReleaseMark m : rows) {
			assertColumns(m);
			assertNull(out.put(m.getBranch() + " " + m.getComponent() + " " + m.getLifecycle(), m.getUuid()),
					"one row at most per branch, component and lifecycle");
		}
		return out;
	}

	/** Every column of an answered row is the release's own, read again from the table. */
	private void assertColumns(BranchReleaseMark m) {
		Map<String, Object> row = jdbc.queryForMap("SELECT created_date, record_data->>'org' AS org, record_data->>'component' AS component,"
				+ " record_data->>'version' AS version, record_data->>'lifecycle' AS lifecycle, record_data->>'branch' AS branch,"
				+ " record_data->>'lineOrder' AS lineorder FROM rearm.releases WHERE uuid = ?", m.getUuid());
		String id = " of " + m.getUuid();
		assertEquals(row.get("org"), m.getOrg(), "org" + id);
		assertEquals(row.get("component"), m.getComponent(), "component" + id);
		assertEquals(row.get("version"), m.getVersion(), "version" + id);
		assertEquals(row.get("lifecycle"), m.getLifecycle(), "lifecycle" + id);
		assertEquals(row.get("branch"), m.getBranch(), "branch" + id);
		assertEquals(row.get("lineorder"), m.getLineOrder(), "line order" + id);
		assertEquals(((Timestamp) row.get("created_date")).toInstant(), m.getCreatedDate(), "creation date" + id);
	}

	private static String key(UUID branch, UUID component, ReleaseLifecycle lifecycle) {
		return branch + " " + component + " " + lifecycle.name();
	}

	@Test
	void theOtherComponentsRowIsOlderNewerOrOfTheSameDateAndTheOwnComponentKeepsItsNewestOfEveryLifecycle() throws Exception {
		World w = world();
		UUID x = plainComponent(w.org());
		UUID older = featureBranch(w.d());
		UUID newer = featureBranch(w.d());
		UUID same = featureBranch(w.d());
		UUID lined = featureBranch(w.d());
		Map<String, UUID> expected = new TreeMap<>();

		own(w, older, ReleaseLifecycle.ASSEMBLED, 10);
		expected.put(key(older, w.d(), ReleaseLifecycle.ASSEMBLED), own(w, older, ReleaseLifecycle.ASSEMBLED, 20));
		expected.put(key(older, w.d(), ReleaseLifecycle.GENERAL_AVAILABILITY), own(w, older, ReleaseLifecycle.GENERAL_AVAILABILITY, 5));
		expected.put(key(older, x, ReleaseLifecycle.ASSEMBLED), foreign(w, x, older, ReleaseLifecycle.ASSEMBLED, 1));
		expected.put(key(older, x, ReleaseLifecycle.GENERAL_AVAILABILITY), foreign(w, x, older, ReleaseLifecycle.GENERAL_AVAILABILITY, 1));
		expected.put(key(older, x, ReleaseLifecycle.END_OF_LIFE), foreign(w, x, older, ReleaseLifecycle.END_OF_LIFE, 1));

		own(w, newer, ReleaseLifecycle.ASSEMBLED, 10);
		expected.put(key(newer, w.d(), ReleaseLifecycle.ASSEMBLED), own(w, newer, ReleaseLifecycle.ASSEMBLED, 20));
		expected.put(key(newer, w.d(), ReleaseLifecycle.GENERAL_AVAILABILITY), own(w, newer, ReleaseLifecycle.GENERAL_AVAILABILITY, 5));
		foreign(w, x, newer, ReleaseLifecycle.ASSEMBLED, 90);
		expected.put(key(newer, x, ReleaseLifecycle.ASSEMBLED), foreign(w, x, newer, ReleaseLifecycle.ASSEMBLED, 95));
		expected.put(key(newer, x, ReleaseLifecycle.GENERAL_AVAILABILITY), foreign(w, x, newer, ReleaseLifecycle.GENERAL_AVAILABILITY, 90));
		expected.put(key(newer, x, ReleaseLifecycle.DRAFT), foreign(w, x, newer, ReleaseLifecycle.DRAFT, 91));

		List<UUID> ownSame = new ArrayList<>();
		List<UUID> otherSame = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			ownSame.add(own(w, same, ReleaseLifecycle.ASSEMBLED, 30));
			otherSame.add(foreign(w, x, same, ReleaseLifecycle.ASSEMBLED, 30));
		}
		expected.put(key(same, w.d(), ReleaseLifecycle.ASSEMBLED), lowestText(ownSame));
		expected.put(key(same, x, ReleaseLifecycle.ASSEMBLED), lowestText(otherSame));

		UUID ownLined = own(w, lined, ReleaseLifecycle.ASSEMBLED, 1);
		lineOrder(ownLined, "0002");
		lineOrder(own(w, lined, ReleaseLifecycle.ASSEMBLED, 40), "0001");
		own(w, lined, ReleaseLifecycle.ASSEMBLED, 50);
		UUID otherLined = foreign(w, x, lined, ReleaseLifecycle.ASSEMBLED, 1);
		lineOrder(otherLined, "0009");
		foreign(w, x, lined, ReleaseLifecycle.ASSEMBLED, 60);
		lineOrder(foreign(w, x, lined, ReleaseLifecycle.ASSEMBLED, 70), "0001");
		expected.put(key(lined, w.d(), ReleaseLifecycle.ASSEMBLED), ownLined);
		expected.put(key(lined, x, ReleaseLifecycle.ASSEMBLED), otherLined);

		assertEquals(expected, answer(w, older, newer, same, lined),
				"the newest row of each component and lifecycle of each branch, whatever the other component holds");
		assertEquals(14, expected.size());
		assertEquals(Map.of(key(same, w.d(), ReleaseLifecycle.ASSEMBLED), expected.get(key(same, w.d(), ReleaseLifecycle.ASSEMBLED)),
				key(same, x, ReleaseLifecycle.ASSEMBLED), expected.get(key(same, x, ReleaseLifecycle.ASSEMBLED))),
				answer(w, same), "one branch named alone answers the same two rows");
	}

	@Test
	void aBranchLinkAndAReleaseLinkAreJudgedByTheOwnComponentWhateverTheOtherOneHoldsOnABranchOfTheSameName()
			throws Exception {
		World w = world();
		UUID x = plainComponent(w.org());
		UUID b = branchService.createBranch(NAME, w.d(), BranchType.FEATURE, WU).getUuid();
		UUID xOwn = branchService.createBranch(NAME, x, BranchType.FEATURE, WU).getUuid();
		assertNotEquals(b, xOwn);
		UUID old = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 10);
		UUID newest = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 20);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		UUID olderOther = plant(b, releaseAt(w.org(), x, xOwn, "1.0.0", ReleaseLifecycle.GENERAL_AVAILABILITY, 1));
		UUID newerOther = plant(b, releaseAt(w.org(), x, xOwn, "1.1.0", ReleaseLifecycle.ASSEMBLED, 90));
		lineOrder(newerOther, "ffff");
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));

		for (Map<String, Object> shown : List.of(linkOf(toReleaseLinks(w.p100(), "DESCRIBES"), link),
				linkOf(ofSourceBranchLinks(b, null), link))) {
			assertEquals(newest, uuidField(shown, "source"));
			assertEquals("CURRENT", shown.get("supersession"));
		}
		Map<String, Object> onOld = linkOf(ofSourceLinks(old), link);
		assertEquals("SUPERSEDED", onOld.get("supersession"));
		assertEquals(newest, uuidField(onOld, "supersededBy"));
		assertEquals("CURRENT", linkOf(ofSourceLinks(newest), link).get("supersession"));

		setLifecycle(newest, ReleaseLifecycle.CANCELLED);
		Map<String, Object> afterCancel = linkOf(toReleaseLinks(w.p100(), "DESCRIBES"), link);
		assertEquals(old, uuidField(afterCancel, "source"), "the older release of its own component, not a row of the other");
		setLifecycle(old, ReleaseLifecycle.PENDING);
		Map<String, Object> none = linkOf(toReleaseLinks(w.p100(), "DESCRIBES"), link);
		assertNull(none.get("source"), "rows of another component resolve nothing");
		assertEquals("NOT_IN_EFFECT", none.get("supersession"));
		assertNotEquals(olderOther, uuidField(afterCancel, "source"));
		assertNotEquals(newerOther, uuidField(afterCancel, "source"));
	}
}
