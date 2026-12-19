/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceInput;

/**
 * Release references from a branch, what a replace may archive (TPF-352, design 3.3 rule 10; mutation round 1): a
 * link of the same source branch, type, target component and authorized source component, and of no other, each
 * of these told apart by an input that differs from a replaceable one in that one thing only.
 */
class ReleaseReferenceBranchReplaceTest extends ReleaseReferenceTestBase {

	private static final String BRANCH_MISMATCH =
			"The link to replace is not a live link of this source branch or feature set, type and target component.";
	private static final String RANGE = "vers:semver/>=1.0.0";
	private static final ReleaseReferenceType DESCRIBES = ReleaseReferenceType.DESCRIBES;

	/** The input is refused as a mismatch with the sentence of a branch input; the link it names is untouched. */
	private void mismatch(World w, ReleaseReferenceInput in, UUID authorizedSourceComponent, UUID replaced) {
		int rows = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), in, authorizedSourceComponent, WU), in.toString());
		assertEquals(Reason.REPLACES_MISMATCH, e.getReason(), in.toString());
		assertEquals(BRANCH_MISMATCH, e.getMessage(), in.toString());
		assertEquals(rows, rowsOfOrg(w.org()), "a refusal writes nothing");
		assertEquals("ACTIVE", status(replaced));
		assertEquals(0, revision(replaced));
	}

	@Test
	void aLinkOfAnotherBranchOfTheSameComponentWithTheSameTypeAndTargetIsNotReplaced() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID feature = featureBranch(w.d());
		UUID ofFeaturePin = releaseReferenceService.create(w.org(), branchInput(feature, null, DESCRIBES, w.p(), w.p100(),
				null, null, null), w.d(), WU).uuid();
		UUID ofFeatureRange = releaseReferenceService.create(w.org(), branchInput(feature, null, DESCRIBES, w.p(), null,
				RANGE, null, null), w.d(), WU).uuid();
		mismatch(w, branchInput(base, null, DESCRIBES, w.p(), w.p150(), null, null, ofFeaturePin), w.d(), ofFeaturePin);
		mismatch(w, branchInput(base, null, DESCRIBES, w.p(), w.p100(), null, null, ofFeaturePin), w.d(), ofFeaturePin);
		mismatch(w, branchInput(base, null, DESCRIBES, w.p(), null, RANGE, null, ofFeatureRange), w.d(), ofFeatureRange);
		mismatch(w, branchInput(base, null, DESCRIBES, w.p(), w.p150(), null, null, ofFeatureRange), w.d(), ofFeatureRange);
		// the branch's own link of the same shape is replaced
		UUID replacing = releaseReferenceService.create(w.org(), branchInput(feature, null, DESCRIBES, w.p(), w.p150(), null,
				null, ofFeaturePin), w.d(), WU).uuid();
		assertEquals("ARCHIVED", status(ofFeaturePin));
		assertEquals("ACTIVE", status(replacing));
	}

	@Test
	void aLinkOfTheBranchThatNamesAnotherSourceComponentThanTheAuthorizedOneIsNotReplaced() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID elsewhere = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		// a row the service never writes: a link of this branch whose copy of the source component is another one
		UUID strayed = insertBranchLink(w.org(), "ACTIVE", base, elsewhere, w.p(), w.p100(), null);
		mismatch(w, branchInput(base, null, DESCRIBES, w.p(), w.p150(), null, null, strayed), w.d(), strayed);
		UUID own = insertBranchLink(w.org(), "ACTIVE", base, w.d(), w.p(), w.p200(), null);
		UUID replacing = releaseReferenceService.create(w.org(), branchInput(base, null, DESCRIBES, w.p(), w.p150(), null,
				null, own), w.d(), WU).uuid();
		assertEquals("ARCHIVED", status(own));
		assertEquals("ACTIVE", status(replacing));
		assertEquals("ACTIVE", status(strayed));
	}
}
