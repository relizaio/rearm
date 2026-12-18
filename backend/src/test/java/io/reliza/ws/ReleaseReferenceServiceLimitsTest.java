/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceInput;

/**
 * Release references, the four limits of live links (TPF-306, design 3.6 rule 12; mutation round): each at one below,
 * at and one above, written with the numbers 200, 10, 500 and 500 and not with the constants, and what a replace
 * frees at each: the replaced link only when it is of the kind the limit counts. TPF-352 (T-4510): a source branch
 * holds the same 200 and 10 apart from the links of its releases, and the two limits per target count both kinds.
 */
class ReleaseReferenceServiceLimitsTest extends ReleaseReferenceTestBase {

	private static final String RANGE = "vers:semver/>=1.0.0";

	private UUID pin(World w, UUID source, ReleaseReferenceType type, UUID targetComponent, UUID target, UUID replaces) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, type, targetComponent, target,
				null, null, replaces), w.d(), WU).uuid();
	}

	private UUID range(World w, UUID source, UUID targetComponent, String text, UUID replaces) {
		return releaseReferenceService.create(w.org(), new ReleaseReferenceInput(source, null, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, null, text, null, replaces), w.d(), WU).uuid();
	}

	private UUID branchPin(World w, UUID branch, UUID targetComponent, UUID target) {
		return releaseReferenceService.create(w.org(), branchInput(branch, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, target, null, null, null), w.d(), WU).uuid();
	}

	private UUID branchRange(World w, UUID branch, UUID targetComponent, String text) {
		return releaseReferenceService.create(w.org(), branchInput(branch, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, null, text, null, null), w.d(), WU).uuid();
	}

	private int liveOfBranch(UUID branch) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.release_references"
				+ " WHERE record_data->>'sourceBranch' = ? AND record_data->>'status' = 'ACTIVE'", Integer.class,
				branch.toString());
	}

	/** A create that must fit under the limit: a refusal is a failed assertion, not an error of the test. */
	private UUID fits(Supplier<UUID> create) {
		return assertDoesNotThrow(create::get, "the link fits under the limit");
	}

	private void limitReached(Runnable create) {
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class, create::run);
		assertEquals(Reason.LIMIT_REACHED, e.getReason());
	}

	@Test
	void aSourceReleaseHoldsTwoHundredLiveLinks() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		seed(198, w.org(), "DESCRIBES", w.d1(), w.d(), null, null, null);
		fits(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null));
		assertEquals(199, liveOf(w.d1()));
		UUID last = fits(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150(), null));
		assertEquals(200, liveOf(w.d1()));
		limitReached(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		limitReached(() -> range(w, w.d1(), w.p(), RANGE, null));
		limitReached(() -> pin(w, w.d1(), ReleaseReferenceType.DERIVED_FROM, w.d(), d2, null));
		assertEquals(200, liveOf(w.d1()));
		// an archived link frees its place; a replace takes the place of the one it archives
		UUID replaced = fits(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), last));
		assertEquals(200, liveOf(w.d1()));
		assertEquals("ARCHIVED", status(last));
		assertEquals("ACTIVE", status(replaced));
		releaseReferenceService.archive(replaced, w.d(), w.p(), WU);
		assertEquals(199, liveOf(w.d1()));
		fits(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		assertEquals(200, liveOf(w.d1()));
	}

	private int liveOf(UUID source) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.release_references"
				+ " WHERE record_data->>'sourceRelease' = ? AND record_data->>'status' = 'ACTIVE'", Integer.class,
				source.toString());
	}

	@Test
	void aSourceReleaseHoldsTenLiveRangesAndANewPinStillFits() throws Exception {
		World w = world();
		UUID q = product(w.org());
		release(w.org(), q, "1.0.0");
		UUID q2 = product(w.org());
		UUID q2r = release(w.org(), q2, "1.0.0");
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		seed(8, w.org(), "DESCRIBES", d2, w.d(), null, null, RANGE);
		UUID ninth = fits(() -> range(w, d2, w.p(), RANGE, null));
		UUID tenth = fits(() -> range(w, d2, q, RANGE, null));
		assertEquals(10, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE"
				+ " record_data->>'sourceRelease' = ? AND record_data->>'targetRange' IS NOT NULL", Integer.class, d2.toString()));
		limitReached(() -> range(w, d2, q2, RANGE, null));
		// a pin is not a range: it is counted in the 200, not in the 10
		UUID aPin = fits(() -> pin(w, d2, ReleaseReferenceType.DESCRIBES, q2, q2r, null));
		// a replace of a range by a range frees the place it takes
		UUID again = fits(() -> range(w, d2, q, "vers:semver/>=2.0.0", tenth));
		assertEquals("ARCHIVED", status(tenth));
		assertEquals("ACTIVE", status(again));
		// a replace of a pin by a range frees nothing of the ten
		limitReached(() -> range(w, d2, q2, RANGE, aPin));
		assertEquals("ACTIVE", status(aPin));
		assertEquals("ACTIVE", status(ninth));
	}

	@Test
	void aSourceBranchHoldsTwoHundredLiveLinksOfWhichTenRangesApartFromItsReleases() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID q = product(w.org());
		// the links of a release of the branch are not the branch's
		seed(200, w.org(), "DESCRIBES", w.d1(), w.d(), null, null, null);
		UUID first = fits(() -> branchPin(w, base, w.p(), w.p100()));
		seedBranch(198, w.org(), base, w.d(), null);
		UUID last = fits(() -> branchPin(w, base, w.p(), w.p150()));
		assertEquals(200, liveOfBranch(base));
		limitReached(() -> branchPin(w, base, w.p(), w.p200()));
		limitReached(() -> branchRange(w, base, q, RANGE));
		// and the release of the branch still holds its own 200
		limitReached(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		releaseReferenceService.archive(last, w.d(), w.p(), WU);
		fits(() -> branchRange(w, base, q, RANGE));
		assertEquals(200, liveOfBranch(base));
		assertEquals("ACTIVE", status(first));

		// ten ranges, and a pin still fits
		UUID feature = featureBranch(w.d());
		seedBranch(9, w.org(), feature, w.d(), RANGE);
		fits(() -> branchRange(w, feature, w.p(), RANGE));
		limitReached(() -> branchRange(w, feature, q, RANGE));
		fits(() -> branchPin(w, feature, w.p(), w.p100()));
		assertEquals(11, liveOfBranch(feature));
	}

	private UUID replacingBranchPin(World w, UUID branch, UUID targetComponent, UUID target, UUID replaces) {
		return releaseReferenceService.create(w.org(), branchInput(branch, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, target, null, null, replaces), w.d(), WU).uuid();
	}

	private UUID replacingBranchRange(World w, UUID branch, UUID targetComponent, String text, UUID replaces) {
		return releaseReferenceService.create(w.org(), branchInput(branch, null, ReleaseReferenceType.DESCRIBES,
				targetComponent, null, text, null, replaces), w.d(), WU).uuid();
	}

	@Test
	void aReplaceOfABranchLinkTakesTheDeadPlaceOfTheLinkItArchivesAtTheTotalAndAtTheRangeLimit() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		UUID base = baseBranch(w.d());
		// two hundred live links: a pin replaces a pin, a range replaces a pin and a range replaces a range, each
		// in the place of the link it archives, and a link that replaces nothing still finds the branch full
		UUID aPin = fits(() -> branchPin(w, base, w.p(), w.p100()));
		seedBranch(199, w.org(), base, w.d(), null);
		assertEquals(200, liveOfBranch(base));
		limitReached(() -> branchPin(w, base, w.p(), w.p150()));
		UUID second = fits(() -> replacingBranchPin(w, base, w.p(), w.p150(), aPin));
		assertEquals(200, liveOfBranch(base));
		assertEquals("ARCHIVED", status(aPin));
		UUID aRange = fits(() -> replacingBranchRange(w, base, w.p(), RANGE, second));
		assertEquals(200, liveOfBranch(base));
		assertEquals("ARCHIVED", status(second));
		limitReached(() -> branchPin(w, base, w.p(), w.p200()));
		UUID again = fits(() -> replacingBranchRange(w, base, w.p(), "vers:semver/>=2.0.0", aRange));
		assertEquals(200, liveOfBranch(base));
		assertEquals("ARCHIVED", status(aRange));
		assertEquals("ACTIVE", status(again));

		// ten live ranges: a range replaces a range and a pin replaces a range, but a range replacing a pin frees
		// none of the ten
		UUID feature = featureBranch(w.d());
		seedBranch(9, w.org(), feature, w.d(), RANGE);
		UUID tenth = fits(() -> branchRange(w, feature, w.p(), RANGE));
		UUID aPinOfIt = fits(() -> branchPin(w, feature, q, q1));
		limitReached(() -> branchRange(w, feature, q, RANGE));
		limitReached(() -> replacingBranchRange(w, feature, q, RANGE, aPinOfIt));
		assertEquals("ACTIVE", status(aPinOfIt));
		UUID replacedRange = fits(() -> replacingBranchRange(w, feature, w.p(), "vers:semver/>=3.0.0", tenth));
		assertEquals("ARCHIVED", status(tenth));
		limitReached(() -> branchRange(w, feature, q, RANGE));
		fits(() -> replacingBranchPin(w, feature, w.p(), w.p100(), replacedRange));
		assertEquals("ARCHIVED", status(replacedRange));
		fits(() -> branchRange(w, feature, q, RANGE));
		assertEquals(12, liveOfBranch(feature));
	}

	@Test
	void theLimitsOfATargetCountTheLinksOfBothKinds() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID feature = featureBranch(w.d());
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		// ranges of a target component: 499 release-sourced, the 500th from a branch, then neither kind fits
		seed(499, w.org(), "DESCRIBES", null, w.d(), w.p(), null, RANGE);
		fits(() -> branchRange(w, base, w.p(), RANGE));
		limitReached(() -> range(w, d2, w.p(), RANGE, null));
		limitReached(() -> branchRange(w, feature, w.p(), RANGE));
		// pins of a target release: the same
		seed(499, w.org(), "DESCRIBES", null, w.d(), w.p(), w.p200(), null);
		fits(() -> branchPin(w, base, w.p(), w.p200()));
		limitReached(() -> pin(w, d2, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		limitReached(() -> branchPin(w, feature, w.p(), w.p200()));
	}

	@Test
	void aTargetComponentHoldsFiveHundredLiveRangesOfOneType() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID d3 = release(w.org(), w.d(), "3.0.0");
		UUID d4 = release(w.org(), w.d(), "4.0.0");
		// 499 live ranges of the other type do not count against DESCRIBES
		seed(499, w.org(), "DERIVED_FROM", null, w.d(), w.p(), null, RANGE);
		seed(498, w.org(), "DESCRIBES", null, w.d(), w.p(), null, RANGE);
		// ... and archived ones do not count either
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(), jsonb_build_object("
				+ "'org', ?::text, 'type', 'DESCRIBES', 'status', 'ARCHIVED', 'sourceRelease', gen_random_uuid()::text,"
				+ " 'sourceComponent', ?::text, 'targetComponent', ?::text, 'targetRange', ?::text) FROM generate_series(1, 5)",
				w.org().toString(), w.d().toString(), w.p().toString(), RANGE);
		UUID r499 = fits(() -> range(w, w.d1(), w.p(), RANGE, null));
		UUID r500 = fits(() -> range(w, d2, w.p(), RANGE, null));
		limitReached(() -> range(w, d3, w.p(), RANGE, null));
		// a pin on the same component is not a range
		fits(() -> pin(w, d3, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null));
		// a replace of one of the 500 frees its place; a replace of a link of another kind does not
		UUID swapped = fits(() -> range(w, d2, w.p(), "vers:semver/>=2.0.0", r500));
		assertEquals("ARCHIVED", status(r500));
		assertEquals("ACTIVE", status(swapped));
		UUID otherPin = fits(() -> pin(w, d4, ReleaseReferenceType.DESCRIBES, w.p(), w.p150(), null));
		limitReached(() -> range(w, d4, w.p(), RANGE, otherPin));
		assertEquals("ACTIVE", status(otherPin));
		assertEquals("ACTIVE", status(r499));
	}

	@Test
	void aTargetReleaseHoldsFiveHundredLivePinsOfAnyType() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID d3 = release(w.org(), w.d(), "3.0.0");
		UUID d4 = release(w.org(), w.d(), "4.0.0");
		seed(300, w.org(), "DESCRIBES", null, w.d(), w.p(), w.p200(), null);
		seed(198, w.org(), "DERIVED_FROM", null, w.d(), w.p(), w.p200(), null);
		// an archived pin and a range of the same component do not count
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(), jsonb_build_object("
				+ "'org', ?::text, 'type', 'DESCRIBES', 'status', 'ARCHIVED', 'sourceRelease', gen_random_uuid()::text,"
				+ " 'sourceComponent', ?::text, 'targetComponent', ?::text, 'targetRelease', ?::text) FROM generate_series(1, 5)",
				w.org().toString(), w.d().toString(), w.p().toString(), w.p200().toString());
		UUID onTarget = fits(() -> pin(w, w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		assertEquals(499, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE"
				+ " record_data->>'targetRelease' = ? AND record_data->>'status' = 'ACTIVE'", Integer.class,
				w.p200().toString()));
		UUID last = fits(() -> pin(w, d2, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		limitReached(() -> pin(w, d3, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null));
		limitReached(() -> pin(w, d3, ReleaseReferenceType.DERIVED_FROM, w.p(), w.p200(), null));
		// a pin on the next release is not affected
		UUID elsewhere = fits(() -> pin(w, d3, ReleaseReferenceType.DESCRIBES, w.p(), w.p150(), null));
		// a replace of a pin on the full target frees its place; a replace of a pin on another release does not
		UUID swapped = fits(() -> pin(w, d2, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), last));
		assertEquals("ARCHIVED", status(last));
		assertEquals("ACTIVE", status(swapped));
		limitReached(() -> pin(w, d3, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), elsewhere));
		assertEquals("ACTIVE", status(elsewhere));
		UUID aRange = fits(() -> range(w, d4, w.p(), RANGE, null));
		limitReached(() -> pin(w, d4, ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), aRange));
		assertEquals("ACTIVE", status(onTarget));
	}
}
