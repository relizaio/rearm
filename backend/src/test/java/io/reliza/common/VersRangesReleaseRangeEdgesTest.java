/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;

import io.reliza.common.VersRanges.ReleaseRange;
import io.reliza.common.VersRanges.ReleaseRange.Extent;
import io.reliza.common.VersRanges.ReleaseRange.Membership;
import io.reliza.common.VersRanges.ReleaseRange.Reading;
import io.reliza.common.VersRanges.ReleaseScheme;

/**
 * The containment test for a caller-written vers range, the edges (TPF-306, design 3.4; mutation round): every size
 * limit at, one below and one above it, written with the numbers 1024, 16 and 256 and not with the constants; the
 * characters at both ends of the printable range; the prefix, the slash and the scheme name; the comparators at their
 * boundaries; the generic bounds; a missing scheme; and what a failure may log. Plain JUnit.
 */
class VersRangesReleaseRangeEdgesTest {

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

	// ---------- the size limits ----------

	/** Four constraints of 256, 256, 256 and (n - 783) characters: a canonical semver range of exactly n characters. */
	private static String ofLength(int n) {
		String[] heads = {">=1.0.0-", "<2.0.0-", ">=3.0.0-", "<4.0.0-"};
		int[] lengths = {256, 256, 256, n - 12 - 3 - 768};
		List<String> parts = new ArrayList<>();
		for (int i = 0; i < 4; i++) parts.add(heads[i] + "a".repeat(lengths[i] - heads[i].length()));
		String text = "vers:semver/" + String.join("|", parts);
		assertEquals(n, text.length());
		return text;
	}

	@Test
	void theRangeTextIsReadAt1024CharactersAndNotAt1025() {
		reads(Reading.READABLE, semver(ofLength(1023)), "1023 characters");
		reads(Reading.READABLE, semver(ofLength(1024)), "1024 characters");
		reads(Reading.TOO_LONG, semver(ofLength(1025)), "1025 characters");
		reads(Reading.TOO_LONG, semver("v".repeat(1025)), "1025 characters that are not even a vers string");
		reads(Reading.TOO_LONG, semver(String.valueOf((char) 0xE9).repeat(1025)), "the length comes before the characters");
	}

	/** {@code n} alternating constraints over distinct versions, sorted: >=0.0.0|<0.0.1|>=0.0.2|... */
	private static String alternating(int n) {
		return IntStream.range(0, n).mapToObj(i -> (i % 2 == 0 ? ">=" : "<") + "0.0." + i)
				.collect(Collectors.joining("|"));
	}

	@Test
	void sixteenConstraintsAreReadAndSeventeenAreNot() {
		reads(Reading.READABLE, semver("vers:semver/" + alternating(15)), "15 constraints");
		reads(Reading.READABLE, semver("vers:semver/" + alternating(16)), "16 constraints");
		reads(Reading.TOO_LONG, semver("vers:semver/" + alternating(17)), "17 constraints");
		reads(Reading.TOO_LONG, semver("vers:semver/" + alternating(16) + "|"), "16 constraints and an empty seventeenth");
		reads(Reading.NOT_CANONICAL, semver("vers:semver/" + alternating(15) + "|"), "15 constraints and an empty sixteenth");
		reads(Reading.TOO_LONG, semver("vers:semver/" + "|".repeat(16)), "17 empty constraints");
		reads(Reading.OTHER_SCHEME, semver("vers:generic/" + alternating(17)), "the scheme comes before the count");
	}

	@Test
	void aConstraintIsReadAt256CharactersAndNotAt257() {
		String head = ">=1.0.0-";
		reads(Reading.READABLE, semver("vers:semver/" + head + "a".repeat(255 - head.length())), "255 characters");
		ReleaseRange at = semver("vers:semver/" + head + "a".repeat(256 - head.length()));
		reads(Reading.READABLE, at, "256 characters");
		assertEquals(Extent.STANDING, at.extent());
		reads(Reading.TOO_LONG, semver("vers:semver/" + head + "a".repeat(257 - head.length())), "257 characters");
		reads(Reading.TOO_LONG, semver("vers:semver/>=1.0.0|<2.0.0-" + "a".repeat(260)), "a second constraint of 267");
		String bare = "1.0.0-";
		reads(Reading.READABLE, semver("vers:semver/" + bare + "a".repeat(256 - bare.length())), "256 characters, no comparator");
		reads(Reading.TOO_LONG, semver("vers:semver/" + bare + "a".repeat(257 - bare.length())), "257 characters, no comparator");
		reads(Reading.READABLE, generic("vers:generic/>=1.0-" + "a".repeat(256 - 6)), "256 characters under generic");
		reads(Reading.TOO_LONG, generic("vers:generic/>=1.0-" + "a".repeat(257 - 6)), "257 characters under generic");
	}

	// ---------- characters ----------

	@Test
	void everyCharacterOutsideThePrintableAsciiRangeIsNotCanonical() {
		List<String> outside = List.of("\u0000", "\u0001", "\u0008", "\u000e", "\u001b", "\u001f", " ", "\u007f", "\u0080",
				String.valueOf((char) 0xE9), String.valueOf((char) 0xFF), String.valueOf((char) 0x100),
				String.valueOf((char) 0x20AC), new String(Character.toChars(0x1F600)));
		for (String c : outside) {
			for (String text : List.of("vers:semver/>=1.0.0" + c, "vers:semver/>=1.0.0-a" + c, "vers:semver/" + c + ">=1.0.0",
					"vers:semver/>=1.0.0|" + c + "<2.0.0", c + "vers:semver/>=1.0.0")) {
				reads(Reading.NOT_CANONICAL, semver(text), text.replace("\u0000", "NUL"));
			}
			reads(Reading.NOT_CANONICAL, generic("vers:generic/>=1.0" + c), "generic " + (int) c.charAt(0));
			reads(Reading.NOT_CANONICAL, generic("vers:generic/>=1.0.0|<2.0.0" + c), "generic " + (int) c.charAt(0));
		}
	}

	@Test
	void theFirstAndTheLastPrintableCharactersReachVersatile() {
		// 0x21 is a character of the text, which versatile refuses as text; 0x7e and 0x22 reach the version parse
		reads(Reading.NOT_CANONICAL, semver("vers:semver/>=1.0.0-!"), "!");
		reads(Reading.BOUND_NOT_A_VERSION, semver("vers:semver/>=1.0.0-~"), "~");
		reads(Reading.BOUND_NOT_A_VERSION, semver("vers:semver/>=1.0.0-\""), "\"");
		reads(Reading.BOUND_NOT_A_VERSION, semver("vers:semver/>=1.0.0-{"), "{");
		reads(Reading.BOUNDS_NOT_ORDERED, generic("vers:generic/>=1.0~"), "generic ~");
		reads(Reading.BOUNDS_NOT_ORDERED, generic("vers:generic/>=1.0.0|<2.0.0\""), "generic \"");
	}

	// ---------- prefix, slash, scheme ----------

	@Test
	void thePrefixTheSlashAndTheSchemeNameAreExact() {
		reads(Reading.NOT_VERS, semver("vers:"), "no slash");
		reads(Reading.NOT_VERS, semver("/vers:semver/>=1.0.0"), "a slash first");
		reads(Reading.NOT_VERS, semver("ver:semver/>=1.0.0"), "a short prefix");
		reads(Reading.NOT_VERS, semver("Vers:semver/>=1.0.0"), "a prefix in another case");
		reads(Reading.OTHER_SCHEME, semver("vers:/1.0.0"), "an empty scheme name (the slash right after the prefix)");
		reads(Reading.OTHER_SCHEME, semver("vers:SEMVER/>=1.0.0"), "the scheme in capitals");
		reads(Reading.OTHER_SCHEME, semver("vers:semverx/>=1.0.0"), "a longer scheme name");
		reads(Reading.OTHER_SCHEME, semver("vers:semve/>=1.0.0"), "a shorter scheme name");
		reads(Reading.OTHER_SCHEME, generic("vers:semver/>=1.0.0"), "semver text under generic");
		// the first slash ends the scheme name; a later one is part of the bound
		reads(Reading.BOUND_NOT_A_VERSION, semver("vers:semver/>=1.0.0/x"), "a second slash");
		reads(Reading.READABLE, semver("vers:semver/>=1.0.0"), "the plain range");
	}

	@Test
	void theBlankCheckComesFirstAndNeedsNoScheme() {
		reads(Reading.BLANK, VersRanges.releaseRange(null, "  "), "blank without a scheme");
		reads(Reading.BLANK, VersRanges.releaseRange(null, null), "null without a scheme");
		reads(Reading.TOO_LONG, VersRanges.releaseRange(null, "x".repeat(1025)), "long without a scheme");
		reads(Reading.NOT_CANONICAL, VersRanges.releaseRange(null, "\u0001"), "a control character without a scheme");
		reads(Reading.NOT_VERS, VersRanges.releaseRange(null, "1.0.0"), "not vers without a scheme");
	}

	// ---------- the extent and the generic bounds ----------

	@Test
	void theExtentFollowsTheLastConstraintThatIsNotAnEquals() {
		String[][] cases = {
				{">=1.0.0", "STANDING"}, {">1.0.0", "STANDING"}, {"<2.0.0", "BOUNDED"}, {"<=2.0.0", "BOUNDED"},
				{"1.0.0", "BOUNDED"}, {"1.0.0|2.0.0|3.0.0", "BOUNDED"}, {">=1.0.0|2.0.0|3.0.0", "STANDING"},
				{">1.0.0|<=2.0.0", "BOUNDED"}, {">=1.0.0|<2.0.0|>3.0.0", "STANDING"}, {">=1.0.0|<2.0.0|3.0.0", "BOUNDED"},
				{"*", "STANDING"}};
		for (String[] c : cases) {
			ReleaseRange r = semver("vers:semver/" + c[0]);
			reads(Reading.READABLE, r, c[0]);
			assertEquals(Extent.valueOf(c[1]), r.extent(), c[0]);
		}
		ReleaseRange wildcard = generic("vers:generic/*");
		reads(Reading.READABLE, wildcard, "the wildcard under generic");
		assertEquals(Extent.STANDING, wildcard.extent());
		assertEquals(Membership.INSIDE, wildcard.test("1.0.0"));
		assertEquals(Membership.NO_ORDER, wildcard.test("main"), "a version with no numbers has no order under generic");
		assertEquals(Extent.STANDING, generic("vers:generic/>=1.0.0").extent());
		assertEquals(Extent.BOUNDED, generic("vers:generic/>=1.0.0|<2.0.0").extent());
	}

	@Test
	void twoGenericBoundsThatTheirNumbersDoNotOrderAreRefused() {
		for (String text : List.of("vers:generic/>=1.0|<1.0.0-rc1", "vers:generic/>=1.0|<1.0-1", "vers:generic/>=1.0|<1.0.0.0",
				"vers:generic/>=1.0.0-rc1|<1.0-1", "vers:generic/>=1.5|<1.5-alpha.10", "vers:generic/>=1.0.1|<1.0-rc1")) {
			reads(Reading.BOUNDS_NOT_ORDERED, generic(text), text);
		}
		for (String text : List.of("vers:generic/>=1.0|<2.0", "vers:generic/>=1.0.0|<1.0.1",
				"vers:generic/>=0.9|<1.0|>=2.0|<3.0")) {
			reads(Reading.READABLE, generic(text), text);
		}
		for (String text : List.of("vers:generic/>=main", "vers:generic/>=1.0|<main", "vers:generic/>=1.0.RELEASE")) {
			reads(Reading.BOUNDS_NOT_ORDERED, generic(text), text);
		}
	}

	// ---------- where a version falls ----------

	private static void falls(ReleaseRange r, String versions, Membership... expected) {
		String[] vs = versions.split(" ");
		for (int i = 0; i < vs.length; i++) assertEquals(expected[i], r.test(vs[i]), vs[i]);
	}

	@Test
	void everyComparatorHasItsBoundaryUnderSemver() {
		String vs = "0.9.0 1.0.0 1.5.0 2.0.0 3.0.0";
		Membership in = Membership.INSIDE, out = Membership.OUTSIDE;
		falls(semver("vers:semver/>=1.0.0"), vs, out, in, in, in, in);
		falls(semver("vers:semver/>1.0.0"), vs, out, out, in, in, in);
		falls(semver("vers:semver/<2.0.0"), vs, in, in, in, out, out);
		falls(semver("vers:semver/<=2.0.0"), vs, in, in, in, in, out);
		falls(semver("vers:semver/1.0.0"), vs, out, in, out, out, out);
		falls(semver("vers:semver/1.0.0|3.0.0"), vs, out, in, out, out, in);
		falls(semver("vers:semver/>=1.0.0|<2.0.0|>=3.0.0"), vs, out, in, in, out, in);
		falls(semver("vers:semver/>1.0.0|<=2.0.0"), vs, out, out, in, in, out);
		falls(semver("vers:semver/*"), vs, in, in, in, in, in);
	}

	@Test
	void everyComparatorHasItsBoundaryUnderGeneric() {
		String vs = "0.9.0 1.0.0 1.5.0 2.0.0 3.0.0";
		Membership in = Membership.INSIDE, out = Membership.OUTSIDE;
		falls(generic("vers:generic/>=1.0.0"), vs, out, in, in, in, in);
		falls(generic("vers:generic/>1.0.0"), vs, out, out, in, in, in);
		falls(generic("vers:generic/<2.0.0"), vs, in, in, in, out, out);
		falls(generic("vers:generic/<=2.0.0"), vs, in, in, in, in, out);
		falls(generic("vers:generic/1.0.0"), vs, out, in, out, out, out);
		falls(generic("vers:generic/>=1.0.0|<2.0.0|>=3.0.0"), vs, out, in, in, out, in);
		falls(generic("vers:generic/>=1.0|<2.0"), "1.0 1.0.0 1.9 2.0 2.0.0 2.0.1", in, in, in, out, out, out);
		assertEquals(Membership.NO_ORDER, generic("vers:generic/>=1.0.0|<2.0.0").test("1.0.0-rc1"));
		assertEquals(Membership.NO_ORDER, generic("vers:generic/>=1.0.0|<2.0.0").test("main"));
		assertEquals(Membership.NO_ORDER, generic("vers:generic/>=1.0.0|<2.0.0").test("1.0.0rc1"));
		assertEquals(Membership.INSIDE, generic("vers:generic/>=1.0.0|<2.0.0").test("v1.5.0"), "a leading v is dropped");
		assertEquals(Membership.INSIDE, generic("vers:generic/>=1.0.0|<2.0.0").test("1.5.0-rc1"), "a rest after a deciding number");
	}

	@Test
	void aVersionWithNoOrderOrNoValueNeverFallsInsideAndNothingThrows() {
		ReleaseRange r = semver("vers:semver/>=1.0.0|<2.0.0");
		for (String v : new String[] {"", "x", "1.0", "1.0.0.0", "v1.5.0", "1.5.0+b".repeat(60)}) {
			assertEquals(Membership.NO_ORDER, assertDoesNotThrow(() -> r.test(v), v), v);
		}
		assertEquals(Membership.NO_ORDER, r.test(null));
		assertEquals(Membership.INSIDE, r.test("1.5.0+build"), "build metadata does not order");
		assertEquals(Membership.INSIDE, r.test("1.9.9"));
		ReleaseRange unreadable = semver("vers:semver/>=1.0");
		for (String v : new String[] {"1.5.0", "", "x"}) assertEquals(Membership.OUTSIDE, unreadable.test(v), v);
		assertEquals(Membership.OUTSIDE, unreadable.test(null), "an unreadable range contains nothing, even for null");
	}

	// ---------- a missing scheme and the log ----------

	@Test
	void aMissingSchemeIsAFailedReadingThatThrowsNothing() {
		ReleaseRange r = assertDoesNotThrow(() -> VersRanges.releaseRange(null, "vers:semver/>=1.0.0"));
		reads(Reading.FAILED, r, "no scheme");
		assertNull(assertDoesNotThrow(() -> r.expectedPrefix()));
		assertFalse(r.readable());
		assertEquals(Membership.OUTSIDE, r.test("1.5.0"));
		assertEquals("vers:semver/", semver("vers:semver/>=1.0.0").expectedPrefix());
		assertEquals("vers:generic/", generic("").expectedPrefix());
	}

	@Test
	void aFailureLogsOnceAtErrorThenAtDebugAndNeverTheRangeText() {
		String secret = "vers:semver/>=1.0.0-LEAKED-SECRET";
		try (LogCapture logs = LogCapture.of(VersRanges.class, Level.DEBUG)) {
			VersRanges.forgetLoggedFailures();
			assertEquals(Reading.FAILED, VersRanges.releaseRange(null, secret).reading());
			assertEquals(Reading.FAILED, VersRanges.releaseRange(null, secret).reading());
			assertEquals(1, logs.at(Level.ERROR).size(), logs.lines().toString());
			assertEquals(1, logs.at(Level.DEBUG).size(), logs.lines().toString());
			for (LogCapture.Line line : logs.lines()) {
				assertFalse(line.text().contains("LEAKED-SECRET"), line.text());
				assertFalse(line.text().contains("1.0.0"), line.text());
			}
			assertTrue(logs.lines().get(0).message().startsWith("Could not read a release range"),
					logs.lines().get(0).message());
			VersRanges.forgetLoggedFailures();
		}
	}

	@Test
	void anUnreadableTextThatIsNotAFailureLogsNothing() {
		try (LogCapture logs = LogCapture.of(VersRanges.class, Level.DEBUG)) {
			readThemAll();
			assertTrue(logs.lines().isEmpty(), logs.lines().toString());
		}
	}

	@Test
	void aVersionThatIsNotOneIsNoOrderAndLogsNothingForEveryScheme() {
		ReleaseRange s = semver("vers:semver/>=1.0.0|<2.0.0");
		ReleaseRange g = generic("vers:generic/>=1.0.0|<2.0.0");
		try (LogCapture logs = LogCapture.of(VersRanges.class, Level.DEBUG)) {
			VersRanges.forgetLoggedFailures();
			for (String v : new String[] {"", "x", "1.0", "1..0", "v", "1.0.0+", "1.0.0-", "1.0.0 ", "main", "1.0rc1",
					"99999999999.0.0", "1.2.3.4.5.6.7.8.9", "-1", "+", "1.0.0".repeat(100)}) {
				assertEquals(Membership.NO_ORDER, s.test(v), "semver " + v);
				assertTrue(Membership.NO_ORDER == g.test(v) || Membership.INSIDE == g.test(v)
						|| Membership.OUTSIDE == g.test(v), "generic " + v);
			}
			assertEquals(Membership.NO_ORDER, s.test(null));
			assertEquals(Membership.NO_ORDER, g.test(null));
			assertTrue(logs.lines().isEmpty(), "a version that is not one is not a failure: " + logs.lines());
			VersRanges.forgetLoggedFailures();
		}
	}

	private static void readThemAll() {
		for (String text : List.of("", "x", "vers:generic/>=1.0.0", "vers:semver/>=1.0", "vers:semver/<2.0.0|>=1.0.0",
				"vers:semver/!=1.0.0", "vers:semver/" + alternating(17))) {
			semver(text);
			generic(text);
		}
	}
}
