/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceInput;

/**
 * Release references, the read of the source and of the pinned target release from the committed row (TPF-311
 * round 2; design 3.6 rows W1 and rule 7): a request that names no source at all is SOURCE_REQUIRED (TPF-352
 * rule 0), not a null pointer, and the check of the source release or source branch comes before every other rule
 * of 3.6 (TPF-352 T-4511).
 */
class ReleaseReferenceServiceCommittedReadTest extends ReleaseReferenceTestBase {

	private static final String GONE = "release reference: the source release is gone, of another organization or moved";
	private static final String BRANCH_GONE =
			"release reference: the source branch is gone, of another organization or component";

	@Test
	void anInputWithoutASourceIsSourceRequiredAndNotANullPointer() throws Exception {
		World w = world();
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceInput none = new ReleaseReferenceInput(null, null, null, ReleaseReferenceType.DESCRIBES, w.p(),
				w.p100(), null, null, null);
		ReleaseReferenceRefusedException refused = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), none, w.d(), WU));
		assertEquals(Reason.SOURCE_REQUIRED, refused.getReason());
		assertEquals("Give exactly one of a source release and a source branch or feature set.", refused.getMessage());
		ReleaseReferenceInput noneForARange = new ReleaseReferenceInput(null, null, ReleaseReferenceMinLifecycle.DRAFT,
				ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:semver/>=1.0.0", null, null);
		assertEquals(Reason.SOURCE_REQUIRED, assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), noneForARange, w.d(), WU)).getReason());
		assertEquals(rows, rowsOfOrg(w.org()));
		// with a source release the same call is made
		assertEquals(w.d1(), releaseReferenceService.create(w.org(), new ReleaseReferenceInput(w.d1(), null, null,
				ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null), w.d(), WU).source().uuid());
	}

	@Test
	void aSourceReleaseThatIsGoneIsRefusedWithTheSameSentence() throws Exception {
		World w = world();
		ReleaseReferenceInput gone = new ReleaseReferenceInput(UUID.randomUUID(), null, null, ReleaseReferenceType.DESCRIBES, w.p(),
				w.p100(), null, null, null);
		assertEquals(GONE, assertThrows(AccessDeniedException.class,
				() -> releaseReferenceService.create(w.org(), gone, w.d(), WU)).getMessage());
	}

	@Test
	void aMovedSourceReleaseIsRefusedAsNotAuthorizedAheadOfEveryRuleThatReadsOnlyTheInput() throws Exception {
		World w = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID archived = plainComponent(w.org());
		UUID archived1 = release(w.org(), archived, "1.0.0");
		componentService.archiveComponent(archived, WU);
		// a fold committed since the fetcher authorized D: the release now lives in X
		jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{component}', to_jsonb(CAST(? AS text)))"
				+ " WHERE uuid = ?", x.toString(), w.d1());
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceInput[] each = {
			// rule 1 TARGET_REQUIRED
			new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, w.p(), null, null, null, null),
			// rule 2 RANGE_NOT_ALLOWED
			new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DERIVED_FROM, w.p(), null, "vers:semver/>=1.0.0", null, null),
			// rule 3 NOTE_TOO_LONG
			new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, "n".repeat(1001), null),
			// rule 4 COMPONENT_ARCHIVED
			new ReleaseReferenceInput(w.d1(), null, null, ReleaseReferenceType.DESCRIBES, archived, archived1, null, null, null)};
		for (ReleaseReferenceInput in : each) {
			assertEquals(GONE, assertThrows(AccessDeniedException.class,
					() -> releaseReferenceService.create(w.org(), in, w.d(), WU), in.toString()).getMessage());
		}
		assertEquals(rows, rowsOfOrg(w.org()));
	}

	@Test
	void aSourceBranchThatIsGoneOfAnotherOrganizationOrOfAnotherComponentIsRefusedAheadOfTheInputRules() throws Exception {
		World w = world();
		World other = world();
		UUID x = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID base = baseBranch(w.d());
		UUID[][] cases = {
				// a branch that is gone
				{ UUID.randomUUID(), w.d() },
				// a branch of another organization, with that organization's own component authorized
				{ baseBranch(other.d()), other.d() },
				{ baseBranch(other.d()), w.d() },
				// a branch of another component than the authorized one
				{ base, x },
				{ baseBranch(x), w.d() } };
		int rows = rowsOfOrg(w.org());
		int otherRows = rowsOfOrg(other.org());
		for (UUID[] c : cases) {
			ReleaseReferenceInput[] each = {
				// rule 1 TARGET_REQUIRED
				branchInput(c[0], null, ReleaseReferenceType.DESCRIBES, w.p(), null, null, null, null),
				// rule 2a BRANCH_SOURCE_NOT_ALLOWED
				branchInput(c[0], null, ReleaseReferenceType.DERIVED_FROM, w.p(), w.p100(), null, null, null),
				// rule 3 NOTE_TOO_LONG
				branchInput(c[0], null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, "n".repeat(1001), null),
				// a create that would pass every rule
				branchInput(c[0], null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null)};
			for (ReleaseReferenceInput in : each) {
				assertEquals(BRANCH_GONE, assertThrows(AccessDeniedException.class,
						() -> releaseReferenceService.create(w.org(), in, c[1], WU), in.toString()).getMessage());
			}
		}
		assertEquals(rows, rowsOfOrg(w.org()));
		assertEquals(otherRows, rowsOfOrg(other.org()));
		// the branch of the authorized component, of the organization, is taken
		assertEquals(base, releaseReferenceService.create(w.org(), branchInput(base, null, ReleaseReferenceType.DESCRIBES,
				w.p(), w.p100(), null, null, null), w.d(), WU).sourceBranch().uuid());
	}
}
