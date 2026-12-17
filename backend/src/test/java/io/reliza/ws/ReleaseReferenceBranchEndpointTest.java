/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;

/**
 * Release references from a branch, the endpoint hands the service the component of the branch (TPF-352, design 3.6;
 * mutation round 1): a branch link made through createReleaseReference is written for the component of its branch,
 * never for its target's or the one the request names as target, so the call is answered and the stored copy of the
 * source component is the branch's.
 */
class ReleaseReferenceBranchEndpointTest extends ReleaseReferenceTestBase {

	private UUID linkOf(ExecutionResult r) {
		assertEquals(0, r.getErrors().size(), r.getErrors().toString());
		return uuidOf(data(r, "createReleaseReference"));
	}

	private String storedSourceComponent(UUID link) {
		return jdbc.queryForObject("SELECT record_data->>'sourceComponent' FROM rearm.release_references WHERE uuid = ?",
				String.class, link);
	}

	@Test
	void aBranchPinAndABranchRangeMadeThroughTheEndpointAreWrittenForTheComponentOfTheBranch() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		signInAs(w.w());
		UUID range = linkOf(create(branchRange(base, w.p(), "vers:semver/>=1.0.0")));
		UUID pin = linkOf(create(branchPin(base, w.p(), w.p100())));
		assertEquals(w.d().toString(), storedSourceComponent(range));
		assertEquals(w.d().toString(), storedSourceComponent(pin));
		assertEquals("ACTIVE", status(range));
		assertEquals("ACTIVE", status(pin));
		// a replace through the endpoint is checked against the component of the branch as well
		UUID replacing = linkOf(create(with(branchPin(base, w.p(), w.p150()),
				"replaces", pin.toString())));
		assertEquals("ARCHIVED", status(pin));
		assertEquals("ACTIVE", status(replacing));
		assertEquals(w.d().toString(), storedSourceComponent(replacing));
	}

	@Test
	void aReleaseLinkMadeThroughTheEndpointIsStillWrittenForTheComponentOfItsSourceRelease() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID link = linkOf(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())));
		assertEquals(w.d().toString(), storedSourceComponent(link));
	}
}
