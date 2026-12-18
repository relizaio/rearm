/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceInput;

/**
 * Release references from a branch, the place of rule 4a (an archived source branch is refused) among the rules that
 * follow it (TPF-352, design 3.3; mutation round 1): for each later rule, the same input from a live branch is
 * refused for that rule and from an archived branch for BRANCH_ARCHIVED, so a refusal that came later (or a rule 4a
 * that was dropped or moved behind its neighbour) is told from the right order.
 */
class ReleaseReferenceBranchRuleOrderTest extends ReleaseReferenceTestBase {

	private static final ReleaseReferenceType DESCRIBES = ReleaseReferenceType.DESCRIBES;

	/** The reason of a create refused by a rule; the refusal writes nothing. */
	private Reason reasonOf(World w, ReleaseReferenceInput in) {
		int before = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), in, w.d(), WU), in.toString());
		assertEquals(before, rowsOfOrg(w.org()), "a refusal writes nothing");
		return e.getReason();
	}

	private UUID archivedBranch(UUID component) throws Exception {
		UUID branch = featureBranch(component);
		branchService.archiveBranch(branch, WU);
		return branch;
	}

	@Test
	void anArchivedBranchIsRefusedAfterTheRulesBeforeItAndAheadOfEveryLaterRule() throws Exception {
		World w = world();
		UUID live = featureBranch(w.d());
		UUID archived = archivedBranch(w.d());
		// 6 SAME_COMPONENT: a link to a release of the branch's own component
		assertEquals(Reason.SAME_COMPONENT, reasonOf(w, branchInput(live, null, DESCRIBES, w.d(), w.d1(), null, null, null)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archived, null, DESCRIBES, w.d(), w.d1(), null,
				null, null)));
		// 7 TARGET_RELEASE_NOT_OF_COMPONENT: the pinned release is of another component
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, reasonOf(w, branchInput(live, null, DESCRIBES, w.p(), w.d1(),
				null, null, null)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archived, null, DESCRIBES, w.p(), w.d1(), null,
				null, null)));
		// 9 RANGE_INVALID
		String unreadable = "vers:semver/>=1.0.0|!=1.5.0";
		assertEquals(Reason.RANGE_INVALID, reasonOf(w, branchInput(live, null, DESCRIBES, w.p(), null, unreadable, null,
				null)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archived, null, DESCRIBES, w.p(), null, unreadable,
				null, null)));
		// 10 REPLACES_MISMATCH: no such link to replace
		UUID nowhere = UUID.randomUUID();
		assertEquals(Reason.REPLACES_MISMATCH, reasonOf(w, branchInput(live, null, DESCRIBES, w.p(), w.p100(), null, null,
				nowhere)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archived, null, DESCRIBES, w.p(), w.p100(), null,
				null, nowhere)));
	}

	@Test
	void aBranchIsRefusedForBeingArchivedOnlyWhenItsStatusIsArchived() throws Exception {
		World w = world();
		UUID active = featureBranch(w.d());
		UUID noStatus = featureBranch(w.d());
		UUID ignored = featureBranch(w.d());
		jdbc.update("UPDATE rearm.branches SET record_data = record_data - 'status' WHERE uuid = ?", noStatus);
		jdbc.update("UPDATE rearm.branches SET record_data = jsonb_set(record_data, '{status}', '\"IGNORED\"')"
				+ " WHERE uuid = ?", ignored);
		for (UUID branch : new UUID[] { active, noStatus, ignored }) {
			assertEquals(branch, assertDoesNotThrow(() -> releaseReferenceService.create(w.org(), branchInput(branch, null,
					DESCRIBES, w.p(), w.p100(), null, null, null), w.d(), WU), branch.toString()).sourceBranch().uuid());
		}
		assertEquals(3, rowsOfOrg(w.org()));
	}

	@Test
	void aPinOfAReleaseThatHasTheUuidOfTheSourceBranchIsNotALinkToItsOwnSourceRelease() throws Exception {
		World w = world();
		UUID branch = baseBranch(w.d());
		// a release of P written by SQL under the uuid of the branch; the rule against a pin on the source release
		// is for a release source only (rule 8), and a branch is not a release
		jdbc.update("INSERT INTO rearm.releases (uuid, record_data) SELECT ?, jsonb_set(jsonb_set(record_data, '{uuid}',"
				+ " to_jsonb(CAST(? AS text))), '{version}', '\"9.9.9\"') FROM rearm.releases WHERE uuid = ?", branch,
				branch.toString(), w.p100());
		assertEquals(branch, assertDoesNotThrow(() -> releaseReferenceService.create(w.org(), branchInput(branch, null,
				DESCRIBES, w.p(), branch, null, null, null), w.d(), WU)).targetRelease().uuid());
	}

	@Test
	void anArchivedBranchIsRefusedAheadOfADuplicateAndOfTheLimitsOfItsLinks() throws Exception {
		World w = world();
		// 11 DUPLICATE: a live link of the same key (written by SQL: the archived branch's own live link)
		UUID liveWithLink = featureBranch(w.d());
		UUID archivedWithLink = archivedBranch(w.d());
		insertBranchLink(w.org(), "ACTIVE", liveWithLink, w.d(), w.p(), w.p100(), null);
		insertBranchLink(w.org(), "ACTIVE", archivedWithLink, w.d(), w.p(), w.p100(), null);
		assertEquals(Reason.DUPLICATE, reasonOf(w, branchInput(liveWithLink, null, DESCRIBES, w.p(), w.p100(), null, null,
				null)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archivedWithLink, null, DESCRIBES, w.p(), w.p100(),
				null, null, null)));
		// 12 LIMIT_REACHED: two hundred live links of the branch
		UUID liveFull = featureBranch(w.d());
		UUID archivedFull = archivedBranch(w.d());
		seedBranch(200, w.org(), liveFull, w.d(), null);
		seedBranch(200, w.org(), archivedFull, w.d(), null);
		assertEquals(Reason.LIMIT_REACHED, reasonOf(w, branchInput(liveFull, null, DESCRIBES, w.p(), w.p150(), null, null,
				null)));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(archivedFull, null, DESCRIBES, w.p(), w.p150(), null,
				null, null)));
	}
}
