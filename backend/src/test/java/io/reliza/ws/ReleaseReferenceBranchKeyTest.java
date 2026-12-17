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
 * Release references from a branch, the key of a live link (TPF-352, design 3.3 rule 11; mutation round 1): one live
 * pin per source branch and target release, one live range per source branch and target component, and a link
 * that is archived, of another branch, of the other target mode or of a release of the branch holds no key of
 * another link.
 */
class ReleaseReferenceBranchKeyTest extends ReleaseReferenceTestBase {

	private static final String RANGE = "vers:semver/>=1.0.0";
	private static final ReleaseReferenceType DESCRIBES = ReleaseReferenceType.DESCRIBES;
	private static final String BRANCH_DUPLICATE =
			"A live link of this source branch or feature set, type and target already exists.";

	private UUID created(World w, ReleaseReferenceInput in) {
		return assertDoesNotThrow(() -> releaseReferenceService.create(w.org(), in, w.d(), WU), in.toString()).uuid();
	}

	private void duplicate(World w, ReleaseReferenceInput in) {
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), in, w.d(), WU), in.toString());
		assertEquals(Reason.DUPLICATE, e.getReason(), in.toString());
		assertEquals(BRANCH_DUPLICATE, e.getMessage(), in.toString());
	}

	@Test
	void anArchivedLinkOfABranchKeyIsNotADuplicateAndALiveOneIs() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		ReleaseReferenceInput aPin = branchInput(base, null, DESCRIBES, w.p(), w.p100(), null, null, null);
		ReleaseReferenceInput aRange = branchInput(base, null, DESCRIBES, w.p(), null, RANGE, null, null);
		UUID pin = created(w, aPin);
		UUID range = created(w, aRange);
		duplicate(w, aPin);
		duplicate(w, aRange);
		releaseReferenceService.archive(pin, w.d(), w.p(), WU);
		releaseReferenceService.archive(range, w.d(), w.p(), WU);
		// the keys are free again, once each
		UUID pinAgain = created(w, aPin);
		UUID rangeAgain = created(w, aRange);
		duplicate(w, aPin);
		duplicate(w, aRange);
		assertEquals("ARCHIVED", status(pin));
		assertEquals("ARCHIVED", status(range));
		assertEquals("ACTIVE", status(pinAgain));
		assertEquals("ACTIVE", status(rangeAgain));
	}

	@Test
	void aPinAndARangeOfOneBranchToOneComponentHoldTheirOwnKeysAndAnotherBranchHoldsNone() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID feature = featureBranch(w.d());
		// a pin to a release of P, then a range to P, then a pin to another release of P: three keys
		created(w, branchInput(base, null, DESCRIBES, w.p(), w.p100(), null, null, null));
		created(w, branchInput(base, null, DESCRIBES, w.p(), null, RANGE, null, null));
		created(w, branchInput(base, null, DESCRIBES, w.p(), w.p150(), null, null, null));
		// the other way round on another branch: the range first, the pins after it
		created(w, branchInput(feature, null, DESCRIBES, w.p(), null, RANGE, null, null));
		created(w, branchInput(feature, null, DESCRIBES, w.p(), w.p100(), null, null, null));
		// a live link of the branch's release holds nothing of the branch's keys, and the branch's holds nothing of it
		created(w, new ReleaseReferenceInput(w.d1(), null, null, DESCRIBES, w.p(), w.p200(), null, null, null));
		created(w, branchInput(base, null, DESCRIBES, w.p(), w.p200(), null, null, null));
		duplicate(w, branchInput(base, null, DESCRIBES, w.p(), w.p200(), null, null, null));
		assertEquals(7, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'org' = ?"
				+ " AND record_data->>'status' = 'ACTIVE'", Integer.class, w.org().toString()));
	}
}
