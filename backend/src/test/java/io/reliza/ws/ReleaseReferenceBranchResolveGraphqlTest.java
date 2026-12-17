/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.UserPermission.PermissionType;

/**
 * A branch link resolved on read (TPF-352, design 3.5 and 3.6; tests T-4525 to T-4529, T-4537, T-4539, T-4541, T-5901 and T-5902):
 * the release a link stands for follows the branch with no write to the link, the thresholds are applied on real
 * rows, the mark of a release and of a branch link is judged for the release viewed, both kinds of link reach one
 * product release, an archived branch keeps resolving, "newest" is creation order, and the scope of a branch link
 * is the scope of its range.
 */
class ReleaseReferenceBranchResolveGraphqlTest extends ReleaseReferenceReadTestBase {

	private static final String DESCRIBES = "DESCRIBES";

	private void readerOfEverything(World w) throws Exception {
		signInAs(orgUser(w.org(), PermissionType.READ_ONLY));
	}

	@Test
	void t4525_aBranchLinkFollowsTheNewestAssembledReleaseWithNoWriteToTheLink() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		int revision = revision(link);
		readerOfEverything(w);

		Map<String, Object> shown = linkOf(toReleaseLinks(w.p100(), DESCRIBES), link);
		assertEquals(r1, uuidField(shown, "source"));
		assertEquals("BRANCH", shown.get("sourceKind"));
		assertEquals(b, uuidField(shown, "sourceBranch"));
		assertEquals("ASSEMBLED", shown.get("minLifecycle"));
		assertEquals("CURRENT", shown.get("supersession"));
		assertNull(shown.get("supersededBy"));

		UUID r2 = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.DRAFT, 2);
		assertEquals(r1, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link), "source"), "a draft does not count");
		setLifecycle(r2, ReleaseLifecycle.ASSEMBLED);
		assertEquals(r2, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link), "source"));
		assertEquals(revision, revision(link), "no write to the link");
		setLifecycle(r2, ReleaseLifecycle.CANCELLED);
		assertEquals(r1, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link), "source"));
		setLifecycle(r1, ReleaseLifecycle.CANCELLED);
		Map<String, Object> nothing = linkOf(toReleaseLinks(w.p100(), DESCRIBES), link);
		assertNull(nothing.get("source"));
		assertEquals("NOT_IN_EFFECT", nothing.get("supersession"));
		assertEquals(revision, revision(link));
		assertEquals(0, auditRows(link));
	}

	@Test
	void t4526_eachThresholdPicksItsReleaseAndAReleaseAfterGeneralAvailabilityCountsForAll() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID ga = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.GENERAL_AVAILABILITY, 1);
		UUID rts = releaseAt(w.org(), w.d(), b, "0.1.1", ReleaseLifecycle.READY_TO_SHIP, 2);
		UUID asm = releaseAt(w.org(), w.d(), b, "0.1.2", ReleaseLifecycle.ASSEMBLED, 3);
		UUID drf = releaseAt(w.org(), w.d(), b, "0.1.3", ReleaseLifecycle.DRAFT, 4);
		UUID q = release(w.org(), w.p(), "3.0.0");
		UUID forDraft = branchLink(w.org(), b, w.d(), ReleaseReferenceMinLifecycle.DRAFT, w.p(), w.p100(), null);
		UUID forAssembled = branchLink(w.org(), b, w.d(), ReleaseReferenceMinLifecycle.ASSEMBLED, w.p(), w.p150(), null);
		UUID forReady = branchLink(w.org(), b, w.d(), ReleaseReferenceMinLifecycle.READY_TO_SHIP, w.p(), w.p200(), null);
		UUID forGa = branchLink(w.org(), b, w.d(), ReleaseReferenceMinLifecycle.GENERAL_AVAILABILITY, w.p(), q, null);
		readerOfEverything(w);
		assertEquals(drf, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), forDraft), "source"));
		assertEquals(asm, uuidField(linkOf(toReleaseLinks(w.p150(), DESCRIBES), forAssembled), "source"));
		assertEquals(rts, uuidField(linkOf(toReleaseLinks(w.p200(), DESCRIBES), forReady), "source"));
		assertEquals(ga, uuidField(linkOf(toReleaseLinks(q, DESCRIBES), forGa), "source"));

		UUID eol = releaseAt(w.org(), w.d(), b, "0.1.4", ReleaseLifecycle.END_OF_LIFE, 5);
		assertEquals(eol, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), forDraft), "source"));
		assertEquals(eol, uuidField(linkOf(toReleaseLinks(w.p150(), DESCRIBES), forAssembled), "source"));
		assertEquals(eol, uuidField(linkOf(toReleaseLinks(w.p200(), DESCRIBES), forReady), "source"));
		assertEquals(eol, uuidField(linkOf(toReleaseLinks(q, DESCRIBES), forGa), "source"));
	}

	@Test
	void t4527_theBranchLinkIsMarkedForTheReleaseOfTheDocumentThatIsViewed() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID r2 = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 2);
		UUID r3 = releaseAt(w.org(), w.d(), b, "0.3.0", ReleaseLifecycle.DRAFT, 3);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		readerOfEverything(w);

		Map<String, Object> older = linkOf(ofSourceLinks(r1), link);
		assertEquals("SUPERSEDED", older.get("supersession"));
		assertEquals(r2, uuidField(older, "supersededBy"));
		assertEquals(r2, uuidField(older, "source"));
		Map<String, Object> resolved = linkOf(ofSourceLinks(r2), link);
		assertEquals("CURRENT", resolved.get("supersession"));
		assertNull(resolved.get("supersededBy"));
		Map<String, Object> draft = linkOf(ofSourceLinks(r3), link);
		assertEquals("NOT_IN_EFFECT", draft.get("supersession"));
		assertEquals(r2, uuidField(draft, "source"));
		assertNull(draft.get("supersededBy"));

		UUID lone = featureBranch(w.d());
		UUID onlyDraft = releaseAt(w.org(), w.d(), lone, "0.9.0", ReleaseLifecycle.DRAFT, 4);
		UUID loneLink = branchLink(w.org(), lone, w.d(), null, w.p(), w.p150(), null);
		Map<String, Object> none = linkOf(ofSourceLinks(onlyDraft), loneLink);
		assertEquals("NOT_IN_EFFECT", none.get("supersession"));
		assertNull(none.get("source"));
	}

	@Test
	void t4527_aBranchLinkAtGeneralAvailabilityIsJudgedByItsOwnLifecycleAndAReleaseLinkByAssembled() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.GENERAL_AVAILABILITY, 1);
		UUID r2 = releaseAt(w.org(), w.d(), b, "0.1.1", ReleaseLifecycle.ASSEMBLED, 2);
		UUID branchLink = branchLink(w.org(), b, w.d(), ReleaseReferenceMinLifecycle.GENERAL_AVAILABILITY, w.p(),
				w.p100(), null);
		UUID releaseLink = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		readerOfEverything(w);

		List<Map<String, Object>> fromR1 = ofSourceLinks(r1);
		Map<String, Object> branchOnR1 = linkOf(fromR1, branchLink);
		assertEquals("CURRENT", branchOnR1.get("supersession"));
		assertEquals(r1, uuidField(branchOnR1, "source"));
		assertNull(branchOnR1.get("supersededBy"));
		Map<String, Object> releaseOnR1 = linkOf(fromR1, releaseLink);
		assertEquals("SUPERSEDED", releaseOnR1.get("supersession"));
		assertEquals(r2, uuidField(releaseOnR1, "supersededBy"));

		Map<String, Object> branchOnR2 = linkOf(ofSourceLinks(r2), branchLink);
		assertEquals("NOT_IN_EFFECT", branchOnR2.get("supersession"));
		assertEquals(r1, uuidField(branchOnR2, "source"));
	}

	@Test
	void t4528_theMarkOfAReleaseLinkIsComputedOnReadInEveryQueryAndNothingIsWritten() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID link = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID derived = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p150());
		int revision = revision(link);
		readerOfEverything(w);
		assertEquals("CURRENT", linkOf(toReleaseLinks(w.p100(), DESCRIBES), link).get("supersession"));

		UUID r2 = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 2);
		for (Map<String, Object> shown : List.of(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link),
				linkOf(toComponentPage(w.p(), DESCRIBES, null, null).references(), link),
				linkOf(ofSourceLinks(r1), link))) {
			assertEquals("SUPERSEDED", shown.get("supersession"));
			assertEquals(r2, uuidField(shown, "supersededBy"));
			assertEquals("ACTIVE", shown.get("status"));
		}
		assertEquals(revision, revision(link));
		assertNull(linkOf(ofSourceLinks(r1), derived).get("supersession"), "a DERIVED_FROM link has no mark");
		assertNull(linkOf(ofSourceLinks(r1), derived).get("supersededBy"));

		setLifecycle(r2, ReleaseLifecycle.CANCELLED);
		assertEquals("CURRENT", linkOf(toReleaseLinks(w.p100(), DESCRIBES), link).get("supersession"));

		UUID draft = releaseAt(w.org(), w.d(), b, "0.3.0", ReleaseLifecycle.DRAFT, 3);
		UUID draftLink = pinLink(w.org(), draft, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200());
		setLifecycle(r2, ReleaseLifecycle.ASSEMBLED);
		assertEquals("CURRENT", linkOf(toReleaseLinks(w.p200(), DESCRIBES), draftLink).get("supersession"),
				"a draft above the assembled release is not superseded");
	}

	@Test
	void t4529_aReleaseLinkAndABranchLinkOfOneBranchReachOneReleaseEachWithItsKind() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID releasePin = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, q, q1);
		UUID branchPin = branchLink(w.org(), b, w.d(), null, q, q1, null);
		UUID releaseRange = rangeLink(w.org(), r1, w.d(), w.p(), "vers:semver/>=1.0.0|<2.0.0");
		UUID branchRange = branchLink(w.org(), b, w.d(), null, w.p(), null, "vers:semver/>=1.0.0|<2.0.0");
		readerOfEverything(w);

		List<Map<String, Object>> byPin = toReleaseLinks(q1, DESCRIBES);
		assertEquals(Set.of(releasePin, branchPin), Set.copyOf(uuids(byPin)));
		assertEquals("RELEASE", linkOf(byPin, releasePin).get("sourceKind"));
		assertNull(linkOf(byPin, releasePin).get("sourceBranch"));
		assertEquals("BRANCH", linkOf(byPin, branchPin).get("sourceKind"));
		assertEquals(r1, uuidField(linkOf(byPin, branchPin), "source"));
		assertEquals(b, uuidField(linkOf(byPin, branchPin), "sourceBranch"));

		List<Map<String, Object>> byRange = toReleaseLinks(w.p100(), DESCRIBES);
		assertEquals(Set.of(releaseRange, branchRange), Set.copyOf(uuids(byRange)));
		assertEquals("RELEASE", linkOf(byRange, releaseRange).get("sourceKind"));
		assertEquals("BRANCH", linkOf(byRange, branchRange).get("sourceKind"));
		assertEquals(r1, uuidField(linkOf(byRange, branchRange), "source"));
	}

	@Test
	void t4537_anArchivedBranchKeepsItsLinkLiveAndResolvingAndRefusesANewOne() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		assertTrue(branchService.archiveBranch(b, WU));
		readerOfEverything(w);
		Map<String, Object> shown = linkOf(toReleaseLinks(w.p100(), DESCRIBES), link);
		assertEquals(r1, uuidField(shown, "source"));
		assertEquals("ARCHIVED", ((Map<?, ?>) shown.get("sourceBranch")).get("status"));
		assertEquals("ACTIVE", shown.get("status"));

		ReleaseReferenceRefusedException refused = assertThrows(ReleaseReferenceRefusedException.class,
				() -> branchLink(w.org(), b, w.d(), null, w.p(), w.p150(), null));
		assertEquals(ReleaseReferenceRefusedException.Reason.BRANCH_ARCHIVED, refused.getReason());
		assertTrue(branchService.unarchiveBranch(b, WU));
		assertNotNull(branchLink(w.org(), b, w.d(), null, w.p(), w.p150(), null));
	}

	@Test
	void t4539_newestIsCreationOrderNotTheHighestVersionAndASchemaEditChangesNothing() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID created2nd = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 2);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		readerOfEverything(w);
		assertEquals(created2nd, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link), "source"));
		jdbc.update("UPDATE rearm.components SET record_data = jsonb_set(record_data, '{versionSchema}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", "calver", w.d());
		assertEquals(created2nd, uuidField(linkOf(toReleaseLinks(w.p100(), DESCRIBES), link), "source"));
	}

	@Test
	void t4541_theScopeOfABranchLinkIsTheScopeOfItsRangeWhetherOrNotItResolves() throws Exception {
		World w = world();
		UUID q = product(w.org());
		release(w.org(), q, "0.9.0");
		UUID q100 = release(w.org(), q, "1.0.0");
		UUID q150 = release(w.org(), q, "1.5.0");
		String range = "vers:semver/>=1.0.0|<2.0.0";
		UUID viaRelease = rangeLink(w.org(), w.d1(), w.d(), q, range);
		UUID b = featureBranch(w.d());
		UUID viaBranch = branchLink(w.org(), b, w.d(), null, q, null, range);
		readerOfEverything(w);

		for (int round = 0; round < 2; round++) {
			List<Map<String, Object>> page = toComponentPage(q, DESCRIBES, null, null).references();
			assertEquals(scopeOf(linkOf(page, viaRelease)), scopeOf(linkOf(page, viaBranch)),
					round == 0 ? "a branch with no release at all" : "a branch that resolves");
			assertEquals(List.of(q150, q100), scopeReleases(linkOf(page, viaBranch)));
			assertEquals("RESOLVED", scopeOf(linkOf(page, viaBranch)).get("state"));
			if (0 == round) releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		}
	}

	/** A release of another component of the organization, given {@code branch} as its branch: a row no writer makes. */
	private UUID damagedRowOn(World w, UUID branch, ReleaseLifecycle lifecycle, int minutes) throws Exception {
		UUID other = plainComponent(w.org());
		UUID row = releaseAt(w.org(), other, featureBranch(other), "0.1." + minutes, lifecycle, minutes);
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{branch}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", branch.toString(), row);
		return row;
	}

	@Test
	void t5901_aRowOfAnotherComponentOnTheBranchDoesNotShadowTheNewestReleaseOfTheBranchsOwnComponent() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID old = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.GENERAL_AVAILABILITY, 1);
		UUID newest = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 2);
		UUID link = branchLink(w.org(), b, w.d(), null, w.p(), w.p100(), null);
		UUID damaged = damagedRowOn(w, b, ReleaseLifecycle.ASSEMBLED, 9);
		readerOfEverything(w);

		Map<String, Object> viaRelease = linkOf(toReleaseLinks(w.p100(), DESCRIBES), link);
		assertEquals(newest, uuidField(viaRelease, "source"));
		assertEquals("CURRENT", viaRelease.get("supersession"));
		Map<String, Object> viaBranch = linkOf(ofSourceBranchLinks(b, null), link);
		assertEquals(newest, uuidField(viaBranch, "source"));
		assertEquals("CURRENT", viaBranch.get("supersession"));
		Map<String, Object> onNewest = linkOf(ofSourceLinks(newest), link);
		assertEquals("CURRENT", onNewest.get("supersession"));
		assertNull(onNewest.get("supersededBy"));
		Map<String, Object> onOld = linkOf(ofSourceLinks(old), link);
		assertEquals("SUPERSEDED", onOld.get("supersession"));
		assertEquals(newest, uuidField(onOld, "supersededBy"));
		for (Map<String, Object> shown : List.of(viaRelease, viaBranch, onNewest, onOld)) {
			assertNotEquals(damaged, uuidField(shown, "source"));
			assertNotEquals(damaged, uuidField(shown, "supersededBy"));
		}

		UUID lone = featureBranch(w.d());
		releaseAt(w.org(), w.d(), lone, "0.9.0", ReleaseLifecycle.DRAFT, 4);
		UUID loneLink = branchLink(w.org(), lone, w.d(), null, w.p(), w.p150(), null);
		damagedRowOn(w, lone, ReleaseLifecycle.ASSEMBLED, 10);
		Map<String, Object> none = linkOf(toReleaseLinks(w.p150(), DESCRIBES), loneLink);
		assertNull(none.get("source"), "a row of another component resolves no link");
		assertEquals("NOT_IN_EFFECT", none.get("supersession"));
	}

	@Test
	void t5902_aRowOfAnotherComponentOnTheBranchDoesNotHideTheSupersessionOfAReleaseLink() throws Exception {
		World w = world();
		UUID b = featureBranch(w.d());
		UUID r1 = releaseAt(w.org(), w.d(), b, "0.1.0", ReleaseLifecycle.ASSEMBLED, 1);
		UUID r2 = releaseAt(w.org(), w.d(), b, "0.2.0", ReleaseLifecycle.ASSEMBLED, 2);
		UUID olderLink = pinLink(w.org(), r1, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100());
		UUID newerLink = pinLink(w.org(), r2, w.d(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150());
		UUID damaged = damagedRowOn(w, b, ReleaseLifecycle.ASSEMBLED, 9);
		readerOfEverything(w);

		for (Map<String, Object> shown : List.of(linkOf(toReleaseLinks(w.p100(), DESCRIBES), olderLink),
				linkOf(ofSourceLinks(r1), olderLink))) {
			assertEquals("SUPERSEDED", shown.get("supersession"));
			assertEquals(r2, uuidField(shown, "supersededBy"));
		}
		for (Map<String, Object> shown : List.of(linkOf(toReleaseLinks(w.p150(), DESCRIBES), newerLink),
				linkOf(ofSourceLinks(r2), newerLink))) {
			assertEquals("CURRENT", shown.get("supersession"));
			assertNull(shown.get("supersededBy"));
		}
		setLifecycle(r2, ReleaseLifecycle.CANCELLED);
		Map<String, Object> after = linkOf(toReleaseLinks(w.p100(), DESCRIBES), olderLink);
		assertEquals("CURRENT", after.get("supersession"), "the row of another component supersedes nothing");
		assertNotEquals(damaged, uuidField(after, "supersededBy"));
	}
}
