/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import graphql.ExecutionResult;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.repositories.ReleaseReferenceRepository;

/**
 * Release references, who sees which link (TPF-306, design 3.5 and 3.7; tests T-2055 to T-2058, T-2063, T-2065 and
 * T-2073): a link is served only to a reader of both of its components; the filter is in the statement where a limit
 * could cut before it; the entry refusals are one answer in every system state; a dangling row is not served; and
 * nothing crosses an organization.
 */
class ReleaseReferenceVisibilityGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";

	@Autowired private ReleaseReferenceRepository repository;

	private UserData reader(UUID org, UUID... components) throws Exception {
		UserData u = user(org, Map.of());
		for (UUID c : components) u = granted(u, org, PermissionScope.COMPONENT, c, PermissionType.READ_ONLY);
		return u;
	}

	@Test
	void t2055_hiddenSourcesTakeNoPlaceOnAPageNorInTheReleaseList() throws Exception {
		World w = world();
		List<UUID> docs = new ArrayList<>();
		List<UUID> links = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			UUID d = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
			UUID r = release(w.org(), d, "1.0.0");
			docs.add(d);
			links.add(pinLink(w.org(), r, d, ReleaseReferenceType.DESCRIBES, w.p(), w.p100()));
		}
		UUID l1 = links.get(0);
		UUID l4 = links.get(3);
		signInAs(reader(w.org(), w.p(), docs.get(0), docs.get(3)));

		Page one = toComponentPage(w.p(), DESCRIBES, 1, null);
		assertEquals(List.of(l4), one.uuids());
		assertTrue(one.hasMore());
		Page next = toComponentPage(w.p(), DESCRIBES, 1, 1);
		assertEquals(List.of(l1), next.uuids());
		assertFalse(next.hasMore());
		Page two = toComponentPage(w.p(), DESCRIBES, 2, null);
		assertEquals(List.of(l4, l1), two.uuids());
		assertFalse(two.hasMore());
		assertEquals(Set.of(l4, l1), Set.copyOf(uuids(toReleaseLinks(w.p100(), DESCRIBES))));
		assertEquals(2, toReleaseLinks(w.p100(), DESCRIBES).size());

		signInAs(admin(w.org()));
		Page all = toComponentPage(w.p(), DESCRIBES, 6, null);
		assertEquals(List.of(links.get(5), links.get(4), l4, links.get(2), links.get(1), l1), all.uuids());
		assertFalse(all.hasMore());
		assertEquals(Set.copyOf(links), Set.copyOf(uuids(toReleaseLinks(w.p100(), DESCRIBES))));
	}

	@Test
	void t2056_aHiddenTargetIsLeftOutOfTheSourceList() throws Exception {
		World w = world();
		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UserData r = reader(w.org(), w.d());
		signInAs(r);
		assertTrue(ofSourceLinks(w.d1()).isEmpty());

		signInAs(granted(r, w.org(), PermissionScope.COMPONENT, w.p(), PermissionType.READ_ONLY));
		assertEquals(List.of(pin), uuids(ofSourceLinks(w.d1())));
	}

	private List<Function<UUID[], ExecutionResult>> queries() {
		return List.of(
				o -> ofSource(o[0], null),
				o -> toRelease(o[0], DESCRIBES),
				o -> toComponent(o[1], DESCRIBES, null, null));
	}

	@Test
	void t2057_anEntryTheCallerCannotReadIsOneAnswerInEveryStateOfTheSystem() throws Exception {
		World w = world();
		pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		World other = world();
		UUID[] hidden = { w.d1(), w.d() };
		UUID[] unknown = { UUID.randomUUID(), UUID.randomUUID() };
		UUID[] foreign = { other.d1(), other.d() };
		UUID[] readable = { w.p100(), w.p() };
		signInAs(reader(w.org(), w.p()));

		for (Function<UUID[], ExecutionResult> q : queries()) {
			assertTrue(q.apply(readable).getErrors().isEmpty(), "the reader reads P");
			for (UUID[] o : List.of(hidden, unknown, foreign)) {
				ExecutionResult r = q.apply(o);
				assertEquals(NOT_AUTHORIZED, onlyError(r));
			}
		}

		try {
			licenseStatus.setSystemSealed(true);
			for (Function<UUID[], ExecutionResult> q : queries()) {
				String forReadable = onlyError(q.apply(readable));
				String forUnknown = onlyError(q.apply(unknown));
				assertTrue(forReadable.startsWith(SEALED), forReadable);
				assertFalse(forReadable.contains(NOT_AUTHORIZED), forReadable);
				assertEquals(forReadable, forUnknown);
			}
		} finally {
			licenseStatus.setSystemSealed(false);
		}
		try {
			licenseStatus.setLicenseValid(false);
			for (Function<UUID[], ExecutionResult> q : queries()) {
				String forReadable = onlyError(q.apply(readable));
				String forUnknown = onlyError(q.apply(unknown));
				assertTrue(forReadable.startsWith("License is invalid"), forReadable);
				assertEquals(forReadable, forUnknown);
			}
		} finally {
			licenseStatus.setLicenseValid(true);
		}
	}

	@Test
	void t2058_aReleaseScopedGrantOnTheSourceShowsNoLink() throws Exception {
		World w = world();
		UUID pin = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UserData u = granted(reader(w.org(), w.p()), w.org(), PermissionScope.RELEASE, w.d1(), PermissionType.READ_ONLY);
		signInAs(u);
		ExecutionResult own = ofSource(w.d1(), null);
		assertTrue(own.getErrors().isEmpty(), "the release grant passes the entry check: " + own.getErrors());
		assertTrue(links(own, "releaseReferencesOfSource").isEmpty());
		assertTrue(toReleaseLinks(w.p100(), DESCRIBES).isEmpty());
		assertTrue(toComponentPage(w.p(), DESCRIBES, null, null).references().isEmpty());

		signInAs(granted(u, w.org(), PermissionScope.COMPONENT, w.d(), PermissionType.READ_ONLY));
		assertEquals(List.of(pin), uuids(ofSourceLinks(w.d1())));
		assertEquals(List.of(pin), uuids(toReleaseLinks(w.p100(), DESCRIBES)));
		assertEquals(List.of(pin), toComponentPage(w.p(), DESCRIBES, null, null).uuids());
	}

	@Test
	void t2063_aDanglingRowIsNotServedAndDoesNotFailTheAnswer() throws Exception {
		World w = world();
		UUID noSource = insert(w.org(), DESCRIBES, "ACTIVE", UUID.randomUUID(), w.d(), w.p(), w.p100(), null);
		UUID noTarget = insert(w.org(), DESCRIBES, "ACTIVE", w.d1(), w.d(), w.p(), UUID.randomUUID(), null);
		UUID good = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		signInAs(reader(w.org(), w.d(), w.p()));

		assertEquals(List.of(good), uuids(toReleaseLinks(w.p100(), DESCRIBES)));
		assertEquals(List.of(good), toComponentPage(w.p(), DESCRIBES, null, null).uuids());
		assertEquals(List.of(good), uuids(ofSourceLinks(w.d1())));
		assertEquals(3, rowsOfOrg(w.org()), "the broken rows " + noSource + " and " + noTarget + " are kept");
	}

	@Test
	void t2065_nothingCrossesAnOrganization() throws Exception {
		World w = world();
		pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		World other = world();
		signInAs(orgUser(other.org(), PermissionType.READ_ONLY));
		assertTrue(ofSource(other.d1(), null).getErrors().isEmpty(), "the reader reads its own organization");
		for (Function<UUID[], ExecutionResult> q : queries()) {
			assertEquals(NOT_AUTHORIZED, onlyError(q.apply(new UUID[] { w.d1(), w.p() })));
		}

		World third = world();
		UUID foreignPin = insert(other.org(), DESCRIBES, "ACTIVE", third.d1(), third.d(), third.p(), third.p100(), null);
		UUID foreignRange = insert(other.org(), DESCRIBES, "ACTIVE", third.d1(), third.d(), third.p(), null,
				"vers:semver/>=1.0.0");
		String here = third.org().toString();
		String there = other.org().toString();
		String src = third.d1().toString();
		String[] targets = { third.p().toString() };
		String[] sources = { third.d().toString() };
		Function<List<ReleaseReference>, Set<UUID>> ids = rows -> Set.copyOf(rows.stream().map(ReleaseReference::getUuid)
				.toList());

		assertEquals(Set.of(), ids.apply(repository.findBySource(here, src, "ACTIVE", 400)));
		assertEquals(Set.of(foreignPin, foreignRange), ids.apply(repository.findBySource(there, src, "ACTIVE", 400)));
		assertEquals(Set.of(), ids.apply(repository.findBySourceAmongTargets(here, src, "ACTIVE", targets, 400)));
		assertEquals(Set.of(foreignPin, foreignRange),
				ids.apply(repository.findBySourceAmongTargets(there, src, "ACTIVE", targets, 400)));
		assertEquals(Set.of(), ids.apply(repository.findLivePinsOfTarget(here, third.p100().toString(), DESCRIBES, 10)));
		assertEquals(Set.of(foreignPin),
				ids.apply(repository.findLivePinsOfTarget(there, third.p100().toString(), DESCRIBES, 10)));
		assertEquals(Set.of(), ids.apply(repository.findLiveRangesOfTargetComponent(here, third.p().toString(),
				DESCRIBES, 10)));
		assertEquals(Set.of(foreignRange), ids.apply(repository.findLiveRangesOfTargetComponent(there,
				third.p().toString(), DESCRIBES, 10)));
		assertEquals(Set.of(), ids.apply(repository.findLiveOfTargetComponent(here, third.p().toString(), DESCRIBES,
				10, 0)));
		assertEquals(Set.of(foreignPin, foreignRange), ids.apply(repository.findLiveOfTargetComponent(there,
				third.p().toString(), DESCRIBES, 10, 0)));
		assertEquals(Set.of(), ids.apply(repository.findLiveOfTargetComponentAmongSources(here, third.p().toString(),
				DESCRIBES, sources, 10, 0)));
		assertEquals(Set.of(foreignPin, foreignRange), ids.apply(repository.findLiveOfTargetComponentAmongSources(there,
				third.p().toString(), DESCRIBES, sources, 10, 0)));

		signInAs(admin(third.org()));
		assertTrue(ofSourceLinks(third.d1()).isEmpty(), "a row of another organization is not served here");
		assertTrue(toReleaseLinks(third.p100(), DESCRIBES).isEmpty());
		assertTrue(toComponentPage(third.p(), DESCRIBES, null, null).references().isEmpty());
	}

	@Test
	void t2073_hiddenArchivedLinksTakeNoPlaceInTheSourceList() throws Exception {
		World w = world();
		UUID h = product(w.org());
		UUID toP = pinLink(w.org(), w.d1(), w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		releaseReferenceService.archive(toP, w.d(), w.p(), WU);
		jdbc.update("INSERT INTO rearm.release_references (uuid, created_date, record_data) SELECT gen_random_uuid(),"
				+ " now() + make_interval(secs => g), jsonb_build_object('org', ?::text, 'type', 'DESCRIBES',"
				+ " 'status', 'ARCHIVED', 'sourceRelease', ?::text, 'sourceComponent', ?::text,"
				+ " 'targetComponent', ?::text, 'targetRange', 'vers:semver/>=' || g || '.0.0')"
				+ " FROM generate_series(1, 400) g", w.org().toString(), w.d1().toString(), w.d().toString(),
				h.toString());
		signInAs(reader(w.org(), w.d(), w.p()));
		assertEquals(List.of(toP), uuids(ofSourceLinks(w.d1(), "ARCHIVED")));

		signInAs(admin(w.org()));
		List<Map<String, Object>> all = ofSourceLinks(w.d1(), "ARCHIVED");
		assertEquals(400, all.size(), "the newest 400");
		assertFalse(uuids(all).contains(toP));
	}

	// ---- TPF-376 (mutation round 2, mutant tester probe P-3): the same rules for a link that starts at a branch ----

	@Test
	void aReaderSeesOnlyTheBranchLinksOfTheBranchesItCanRead() throws Exception {
		World w = world();
		List<UUID> docs = new ArrayList<>();
		List<UUID> links = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			UUID d = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
			docs.add(d);
			links.add(insertBranchLink(w.org(), "ACTIVE", featureBranch(d), d, w.p(), w.p100(), null));
		}
		UUID l1 = links.get(0);
		UUID l4 = links.get(3);
		signInAs(reader(w.org(), w.p(), docs.get(0), docs.get(3)));

		Page one = toComponentPage(w.p(), DESCRIBES, 1, null);
		assertEquals(List.of(l4), one.uuids());
		assertTrue(one.hasMore());
		Page next = toComponentPage(w.p(), DESCRIBES, 1, 1);
		assertEquals(List.of(l1), next.uuids());
		assertFalse(next.hasMore());
		Page two = toComponentPage(w.p(), DESCRIBES, 2, null);
		assertEquals(List.of(l4, l1), two.uuids());
		assertFalse(two.hasMore());
		assertEquals(Set.of(l4, l1), Set.copyOf(uuids(toReleaseLinks(w.p100(), DESCRIBES))));
		assertEquals(2, toReleaseLinks(w.p100(), DESCRIBES).size());

		signInAs(admin(w.org()));
		Page all = toComponentPage(w.p(), DESCRIBES, 6, null);
		assertEquals(List.of(links.get(5), links.get(4), l4, links.get(2), links.get(1), l1), all.uuids());
		assertEquals(Set.copyOf(links), Set.copyOf(uuids(toReleaseLinks(w.p100(), DESCRIBES))));
	}

	@Test
	void aBranchLinkWhoseCopyNamesAReadableComponentButWhoseBranchIsOfAHiddenOneIsServedToNobody() throws Exception {
		World w = world();
		UUID readable = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID hidden = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID honest = insertBranchLink(w.org(), "ACTIVE", featureBranch(readable), readable, w.p(), w.p100(), null);
		// written by SQL: the copy of the source component is the readable one, the branch is a branch of the hidden one
		UUID planted = insertBranchLink(w.org(), "ACTIVE", featureBranch(hidden), readable, w.p(), w.p150(), null);
		signInAs(reader(w.org(), w.p(), readable));

		assertEquals(List.of(honest), toComponentPage(w.p(), DESCRIBES, 10, null).uuids());
		assertEquals(List.of(honest), uuids(toReleaseLinks(w.p100(), DESCRIBES)));
		assertTrue(toReleaseLinks(w.p150(), DESCRIBES).isEmpty(), "the planted link " + planted + " is not served");

		signInAs(admin(w.org()));
		assertEquals(List.of(honest), toComponentPage(w.p(), DESCRIBES, 10, null).uuids());
		assertTrue(toReleaseLinks(w.p150(), DESCRIBES).isEmpty());
	}
}
