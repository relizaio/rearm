/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.VersRanges;
import io.reliza.common.VersRanges.ReleaseRange;
import io.reliza.common.VersRanges.ReleaseRange.Reading;
import io.reliza.common.VersRanges.ReleaseScheme;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceScopeState;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;

/**
 * The scope of a release reference (TPF-306, design 3.7; tests T-2012 and T-2013): a pure function over a range and
 * a component's releases newest first, with the two limits passed small.
 */
class ReleaseReferenceScopesTest {

	/** A release mark made by hand. */
	private record Mark(UUID uuid, String version) implements ReleaseMark {
		static Mark of(String version) {
			return new Mark(UUID.randomUUID(), version);
		}
		@Override public UUID getUuid() { return uuid; }
		@Override public String getOrg() { return null; }
		@Override public String getComponent() { return null; }
		@Override public String getVersion() { return version; }
		@Override public String getLifecycle() { return ReleaseLifecycle.ASSEMBLED.name(); }
		@Override public Instant getCreatedDate() { return Instant.EPOCH; }
	}

	private static final ReleaseRange BOUNDED = VersRanges.releaseRange(ReleaseScheme.SEMVER,
			"vers:semver/>=1.0.0|<2.0.0");

	private static List<UUID> uuids(ReleaseReferenceView.Scope s) {
		return s.releases().stream().map(ReleaseReferenceView.Release::uuid).toList();
	}

	@Test
	void t2012_theScopeTestsTheNewestUpToTheScanLimitAndListsTheNewestInsideUpToTheListLimit() {
		Mark n1 = Mark.of("1.9.0");
		Mark n2 = Mark.of("2.1.0");
		Mark n3 = Mark.of("1.5.0");
		Mark n4 = Mark.of("feature-x.0");
		Mark n5 = Mark.of("1.0.0");
		List<Mark> newestFirst = List.of(n1, n2, n3, n4, n5);

		ReleaseReferenceView.Scope all = ReleaseReferenceScopes.evaluate(BOUNDED, newestFirst, 10, 2);
		assertEquals(ReleaseReferenceScopeState.RESOLVED, all.state());
		assertEquals(5, all.tested());
		assertEquals(3, all.total());
		assertEquals(1, all.noOrder());
		assertEquals(List.of(n1.uuid(), n3.uuid()), uuids(all), "the two newest inside, newest first");

		ReleaseReferenceView.Scope cut = ReleaseReferenceScopes.evaluate(BOUNDED, newestFirst, 4, 2);
		assertEquals(ReleaseReferenceScopeState.PARTIAL, cut.state(), "a fifth release beyond the scan limit");
		assertEquals(4, cut.tested());
		assertEquals(2, cut.total(), "the fifth, inside, is not tested");
		assertEquals(1, cut.noOrder());
		assertEquals(List.of(n1.uuid(), n3.uuid()), uuids(cut));

		ReleaseReferenceView.Scope exact = ReleaseReferenceScopes.evaluate(BOUNDED, newestFirst, 5, 10);
		assertEquals(ReleaseReferenceScopeState.RESOLVED, exact.state(), "exactly the scan limit is not PARTIAL");
		assertEquals(5, exact.tested());
		assertEquals(List.of(n1.uuid(), n3.uuid(), n5.uuid()), uuids(exact));

		ReleaseReferenceView.Scope none = ReleaseReferenceScopes.evaluate(BOUNDED, List.of(), 10, 2);
		assertEquals(ReleaseReferenceScopeState.RESOLVED, none.state());
		assertEquals(0, none.tested());
		assertEquals(0, none.total());
		assertTrue(none.releases().isEmpty());
	}

	@Test
	void t2013_anUnreadableRangeTestsNothingAndSaysWhy() {
		List<Mark> marks = List.of(Mark.of("1.5.0"), Mark.of("1.0.0"));
		ReleaseRange otherScheme = VersRanges.releaseRange(ReleaseScheme.SEMVER, "vers:generic/>=1.0");
		assertEquals(Reading.OTHER_SCHEME, otherScheme.reading());
		ReleaseReferenceView.Scope changed = ReleaseReferenceScopes.evaluate(otherScheme, marks, 10, 10);
		assertEquals(ReleaseReferenceScopeState.SCHEME_CHANGED, changed.state());
		assertEquals(0, changed.tested());
		assertEquals(0, changed.total());
		assertEquals(0, changed.noOrder());
		assertTrue(changed.releases().isEmpty());

		for (String text : List.of("", "semver/>=1.0.0", "vers:semver/>=1.0.0|>=2.0.0", "vers:semver/!=1.5.0",
				"vers:semver/>=1.0")) {
			ReleaseRange r = VersRanges.releaseRange(ReleaseScheme.SEMVER, text);
			assertFalse(r.readable(), text);
			ReleaseReferenceView.Scope s = ReleaseReferenceScopes.evaluate(r, marks, 10, 10);
			assertEquals(ReleaseReferenceScopeState.UNREADABLE, s.state(), text);
			assertEquals(0, s.tested(), text);
			assertEquals(0, s.total(), text);
			assertEquals(0, s.noOrder(), text);
			assertTrue(s.releases().isEmpty(), text);
		}
	}

	@Test
	void aPinReachesItsOneRelease() {
		ReleaseReferenceView.Release r = ReleaseReferenceScopes.release(Mark.of("1.0.0"));
		ReleaseReferenceView.Scope s = ReleaseReferenceScopes.pin(r);
		assertEquals(ReleaseReferenceScopeState.RESOLVED, s.state());
		assertEquals(1, s.tested());
		assertEquals(1, s.total());
		assertEquals(0, s.noOrder());
		assertEquals(List.of(r), s.releases());
	}

	@Test
	void theListOfAScopeCannotBeChanged() {
		ReleaseRange r = VersRanges.releaseRange(ReleaseScheme.SEMVER, "vers:semver/>=1.0.0");
		ReleaseReferenceView.Scope s = ReleaseReferenceScopes.evaluate(r, List.of(Mark.of("1.5.0")), 10, 10);
		assertEquals(1, s.releases().size());
		assertThrows(UnsupportedOperationException.class, () -> s.releases().add(s.releases().get(0)));
		assertThrows(UnsupportedOperationException.class, () -> s.releases().clear());
	}

	@Test
	void aScanLimitAboveTheListTestsTheListAndNoMore() {
		ReleaseRange r = VersRanges.releaseRange(ReleaseScheme.SEMVER, "vers:semver/>=1.0.0");
		List<Mark> marks = List.of(Mark.of("1.9.0"), Mark.of("1.5.0"), Mark.of("0.5.0"));
		for (int scanLimit : new int[] { 3, 4, 5, 10_000 }) {
			ReleaseReferenceView.Scope s = assertDoesNotThrow(() -> ReleaseReferenceScopes.evaluate(r, marks, scanLimit, 10));
			assertEquals(ReleaseReferenceScopeState.RESOLVED, s.state(), "scan limit " + scanLimit);
			assertEquals(3, s.tested(), "scan limit " + scanLimit);
			assertEquals(2, s.total(), "scan limit " + scanLimit);
			assertEquals(0, s.noOrder(), "scan limit " + scanLimit);
			assertEquals(2, s.releases().size(), "scan limit " + scanLimit);
		}
	}
}
