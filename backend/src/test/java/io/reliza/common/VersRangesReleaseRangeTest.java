/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.reliza.common.VersRanges.ReleaseRange;
import io.reliza.common.VersRanges.ReleaseRange.Extent;
import io.reliza.common.VersRanges.ReleaseRange.Membership;
import io.reliza.common.VersRanges.ReleaseRange.Reading;
import io.reliza.common.VersRanges.ReleaseScheme;

/**
 * The containment test for a caller-written vers range over a product's own release versions (TPF-306, design 3.4;
 * tests T-2000 to T-2011): what a range text reads as, its extent, and where a release version falls in it. Plain
 * JUnit, no Spring and no database.
 */
class VersRangesReleaseRangeTest {

	private static ReleaseRange semver(String range) {
		return VersRanges.releaseRange(ReleaseScheme.SEMVER, range);
	}

	private static ReleaseRange generic(String range) {
		return VersRanges.releaseRange(ReleaseScheme.GENERIC, range);
	}

	private static void reads(Reading expected, ReleaseRange r, String what) {
		assertEquals(expected, r.reading(), what);
		assertEquals(Reading.READABLE == expected, r.readable(), what);
		if (!r.readable()) assertNull(r.extent(), what);
	}

	@Test
	void t2000_aBoundedSemverRangeContainsItsVersionsAndOrdersPreReleases() {
		ReleaseRange r = semver("vers:semver/>=1.0.0|<2.0.0");
		reads(Reading.READABLE, r, "a canonical semver range");
		assertEquals(Extent.BOUNDED, r.extent());
		for (String in : List.of("1.0.0", "1.9.9", "2.0.0-rc.1")) {
			assertEquals(Membership.INSIDE, r.test(in), in);
		}
		for (String out : List.of("0.9.0", "1.0.0-rc.1", "2.0.0")) {
			assertEquals(Membership.OUTSIDE, r.test(out), out);
		}
	}

	@Test
	void t2001_aRangeWithoutAnUpperBoundIsStanding() {
		for (String standing : List.of(">=1.0.0", ">1.0.0", "*", ">=1.0.0|<2.0.0|>=3.0.0", ">=1.0.0|2.0.0")) {
			ReleaseRange r = semver("vers:semver/" + standing);
			reads(Reading.READABLE, r, standing);
			assertEquals(Extent.STANDING, r.extent(), standing);
		}
		assertEquals(Membership.INSIDE, semver("vers:semver/>=1.0.0|2.0.0").test("3.0.0"),
				"a trailing = does not close a range");
		for (String bounded : List.of("<2.0.0", "1.0.0", "1.0.0|2.0.0", ">=1.0.0|<=2.0.0")) {
			ReleaseRange r = semver("vers:semver/" + bounded);
			reads(Reading.READABLE, r, bounded);
			assertEquals(Extent.BOUNDED, r.extent(), bounded);
		}
	}

	@Test
	void t2002_aVersionOutsideTheSemverOrderIsNeverInsideEvenTheWildcard() {
		String tooLong = "1.0.0-" + "a".repeat(VersRanges.MAX_VERSION_LENGTH - 5);
		assertEquals(VersRanges.MAX_VERSION_LENGTH + 1, tooLong.length());
		List<String> noOrder = Arrays.asList("feature-x.0", "v1.2.3", "1.2", "1.2.3.4", tooLong, null);
		for (ReleaseRange r : List.of(semver("vers:semver/*"), semver("vers:semver/>=1.0.0|<2.0.0"))) {
			reads(Reading.READABLE, r, "the range");
			for (String v : noOrder) {
				assertEquals(Membership.NO_ORDER, r.test(v), String.valueOf(v));
			}
		}
	}

	@Test
	void t2003_aRangeOfAnotherSchemeIsRefusedBeforeVersatileSeesIt() {
		List<ReleaseRange> others = List.of(
				semver("vers:generic/>=1.0"),
				generic("vers:semver/>=1.0.0"),
				semver("vers:pypi/>=1.0"),
				generic("vers:nosuchscheme/>=1.0|<2.0"));
		for (ReleaseRange r : others) {
			reads(Reading.OTHER_SCHEME, r, "another scheme");
			assertEquals(Membership.OUTSIDE, r.test("1.5.0"));
			assertEquals(Membership.OUTSIDE, r.test("1.5"));
		}
	}

	@Test
	void t2004_blankNotVersAndNotCanonicalTexts() {
		for (String blank : Arrays.asList(null, "", "   ")) {
			reads(Reading.BLANK, semver(blank), String.valueOf(blank));
		}
		for (String notVers : List.of(">=1.0.0", "vers:semver", "semver/>=1.0.0")) {
			reads(Reading.NOT_VERS, semver(notVers), notVers);
		}
		List<String> notCanonical = List.of(
				"vers:semver/>=1.0.0| <2.0.0",
				"vers:semver/>=1.0.0|\t<2.0.0",
				"vers:semver/>=1.0.0|\n<2.0.0",
				"vers:semver/>=1.0.0|<2.0.0\u00e9",
				"vers:semver/<2.0.0|>=1.0.0",
				"vers:semver/=1.0.0",
				"vers:semver/>=1.0.0|<2.0.0|",
				"vers:semver/>=1.0.0||<2.0.0",
				"vers:semver/>=1.0.0|>=2.0.0",
				"vers:semver/>=1.0.0|<=1.0.0");
		for (String text : notCanonical) {
			reads(Reading.NOT_CANONICAL, semver(text), text);
		}
	}

	@Test
	void t2005_aBoundThatIsNotASemanticVersion() {
		for (String text : List.of("vers:semver/>=1.0|<2.0.0", "vers:semver/>=v1.0.0")) {
			reads(Reading.BOUND_NOT_A_VERSION, semver(text), text);
		}
	}

	@Test
	void t2006_aNotEqualConstraintIsRefused() {
		for (String text : List.of("vers:semver/!=1.5.0", "vers:semver/>=1.0.0|!=1.5.0|<2.0.0")) {
			reads(Reading.NOT_EQUAL_CONSTRAINT, semver(text), text);
		}
	}

	/** {@code n} alternating constraints over distinct versions, sorted: >=0.0.0|<0.0.1|>=0.0.2|... */
	private static String alternating(int n) {
		return IntStream.range(0, n).mapToObj(i -> (i % 2 == 0 ? ">=" : "<") + "0.0." + i)
				.collect(Collectors.joining("|"));
	}

	@Test
	void t2007_theThreeSizeLimits() {
		String head = "vers:semver/>=1.0.0|<2.0.0-";
		String tooLongText = head + "a".repeat(VersRanges.MAX_RANGE_LENGTH - head.length() + 1);
		assertEquals(VersRanges.MAX_RANGE_LENGTH + 1, tooLongText.length());
		reads(Reading.TOO_LONG, semver(tooLongText), "1025 characters");
		reads(Reading.TOO_LONG, semver("vers:semver/" + alternating(VersRanges.MAX_RANGE_CONSTRAINTS + 1)),
				"17 constraints");
		String longBound = "<1.0.0-" + "a".repeat(VersRanges.MAX_VERSION_LENGTH - 6);
		assertEquals(VersRanges.MAX_VERSION_LENGTH + 1, longBound.length());
		reads(Reading.TOO_LONG, semver("vers:semver/" + longBound), "a constraint of 257 characters");
		ReleaseRange sixteen = semver("vers:semver/" + alternating(VersRanges.MAX_RANGE_CONSTRAINTS));
		reads(Reading.READABLE, sixteen, "16 constraints");
		assertEquals(Membership.INSIDE, sixteen.test("0.0.0"));
		assertEquals(Membership.OUTSIDE, sixteen.test("0.0.1"));
	}

	@Test
	void t2008_genericRangesTestTheLeadingNumbers() {
		ReleaseRange calendar = generic("vers:generic/>=2026.1.0|<2027.1.0");
		reads(Reading.READABLE, calendar, "a calendar range");
		assertEquals(Membership.INSIDE, calendar.test("2026.12.5"));
		assertEquals(Membership.INSIDE, calendar.test("v2026.12.5"), "a leading v is dropped under generic");
		assertEquals(Membership.OUTSIDE, calendar.test("2027.1.0"));
		assertEquals(Membership.NO_ORDER, calendar.test("main.5"));
		ReleaseRange r = generic("vers:generic/>=1.0.0|<2.0.0");
		assertEquals(Membership.INSIDE, r.test("1.5.0-rc1"));
		assertEquals(Membership.NO_ORDER, r.test("1.0.0-rc1"), "the numbers of a bound, with a rest");
	}

	@Test
	void t2009_genericBoundsThatVersatileAcceptsAndMisorders() {
		for (String text : List.of("vers:generic/>=v1.0|<v2.0", "vers:generic/>=1.0rc1",
				"vers:generic/>=99999999999|<999999999999")) {
			reads(Reading.BOUNDS_NOT_ORDERED, generic(text), text);
		}
	}

	@Test
	void t2010_noHostileTextMakesACallThrow() {
		List<String> hostile = new ArrayList<>(List.of(
				"vers:semver/>=1.0.0%2B1", "vers:semver/>=1.0.0%2", "vers:semver/>=1.0.0%ZZ", "vers:semver/%3E%3D1.0.0",
				"vers:generic/>=1.0%2B1", "vers:generic/>=1%", "vers:semver/", "vers:generic/", "|", "vers:semver/|",
				"vers:semver/>=99999999999.0.0", "vers:generic/>=99999999999.0.0",
				"vers:semver/" + String.join("|", Collections.nCopies(16, "1".repeat(256))),
				"vers:semver/>=1.0.0\u0001", "vers:semver/>=1.0.0\u001f", "vers:semver/\u007f",
				"vers:semver/>=1.0.0-" + "a.".repeat(120) + "a", "vers:semver/<", "vers:semver/>=", "vers:semver/**",
				"vers:semver/*|>=1.0.0", "vers:generic/>=1.0.0|<1.0", "vers:generic/1:2.0", "vers:generic/>=-1"));
		for (ReleaseScheme scheme : ReleaseScheme.values()) {
			for (String text : hostile) {
				ReleaseRange r = assertDoesNotThrow(() -> VersRanges.releaseRange(scheme, text), text);
				assertNotNull(r, text);
				assertNotNull(r.reading(), text);
				for (String v : Arrays.asList("1.0.0", "v1.0.0", "main", "99999999999.0.0", "", null)) {
					assertDoesNotThrow(() -> r.test(v), text + " / " + v);
				}
				if (!r.readable()) assertEquals(Membership.OUTSIDE, r.test("1.0.0"), text);
			}
		}
	}

	@Test
	void t2011_theExpectedPrefixOfEachScheme() {
		assertEquals("vers:semver/", semver("anything").expectedPrefix());
		assertEquals("vers:generic/", generic(null).expectedPrefix());
		assertFalse(semver("vers:generic/>=1.0").readable());
		assertTrue(generic("vers:generic/>=1.0").readable());
	}
}
