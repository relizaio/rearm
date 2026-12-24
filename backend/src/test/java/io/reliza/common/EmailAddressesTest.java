/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.stream.Stream;

import org.apache.commons.validator.routines.EmailValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * FDAW-360 architecture-3.md 4.1: the hidden-code-point rule of EmailAddresses, plain JUnit. The rule is a fixed
 * Unicode 17.0 range table; the UI carries a verbatim copy (ui/src/utils/emailAddresses.ts) and pins the same
 * count and SHA-256.
 */
public class EmailAddressesTest {

	private static final String TAIL = "; type the address again without it";
	private static final String PAD_255 = "o\u202E" + "o".repeat(62) + "@" + "d".repeat(63) + "." + "d".repeat(63) + "." + "d".repeat(58) + ".com";
	private static final String PAD_318 = "o\u202E" + "o".repeat(62) + "@" + "d".repeat(63) + "." + "d".repeat(63) + "." + "d".repeat(63) + "." + "d".repeat(57) + ".com";

	/** copy of InviteEmailFormatTest.longAddress (private there): 64 x a + @ + b x 63 + . + c x 63 + . + d x n + .com */
	private static String longAddress(int lastLabel) {
		return "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(lastLabel) + ".com";
	}

	private static String address(int cp) {
		return "a" + new String(Character.toChars(cp)) + "b@example.com";
	}

	private static String expected(int cp) {
		return EmailAddresses.HIDDEN_CHARACTER + String.format(" (U+%04X at code point 2)" + TAIL, cp);
	}

	private static void assertHidden(int cp) {
		assertTrue(EmailAddresses.isHidden(cp), String.format("U+%04X hidden", cp));
		assertEquals(expected(cp), EmailAddresses.hiddenCharacterTextAnyLength(address(cp)));
	}

	private static Stream<Integer> cps(int... cps) {
		return Arrays.stream(cps).boxed();
	}

	static Stream<Integer> bidi() {
		return cps(0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069, 0x200E, 0x200F, 0x061C);
	}

	static Stream<Integer> zeroWidth() {
		return cps(0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF);
	}

	static Stream<Integer> otherFormat() {
		return cps(0x00AD, 0x180E, 0x2061, 0x2064, 0x206A, 0x206F, 0xFFF9, 0xFFFB, 0xE0001, 0xE0020, 0xE0041, 0xE007F, 0x1D173);
	}

	static Stream<Integer> control() {
		return cps(0x0000, 0x0009, 0x000A, 0x000D, 0x001F, 0x007F, 0x0085, 0x009F);
	}

	static Stream<Integer> separators() {
		return cps(0x2028, 0x2029, 0x00A0, 0x1680, 0x2000, 0x200A, 0x202F, 0x205F, 0x3000);
	}

	static Stream<Integer> defaultIgnorable() {
		return cps(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180F, 0x3164, 0xFE00, 0xFE0F, 0xFFA0, 0xFFF0, 0x1BCA0,
				0xE0100, 0xE01EF, 0xE0FFF, 0x2065, 0xFFF8, 0xE0002, 0xE0080);
	}

	static Stream<Integer> privateUse() {
		return cps(0xE000, 0xF8FF, 0xF0000, 0x10FFFD);
	}

	// 4.1 case 1
	@ParameterizedTest @MethodSource("bidi")
	void bidiControlsAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 2
	@ParameterizedTest @MethodSource("zeroWidth")
	void zeroWidthCharactersAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 3
	@ParameterizedTest @MethodSource("otherFormat")
	void otherFormatCharactersAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 4
	@ParameterizedTest @MethodSource("control")
	void controlCharactersAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 5
	@ParameterizedTest @MethodSource("separators")
	void lineParagraphAndSpaceSeparatorsAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 6
	@ParameterizedTest @MethodSource("defaultIgnorable")
	void defaultIgnorableCodePointsAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 7
	@ParameterizedTest @MethodSource("privateUse")
	void privateUseCodePointsAreHidden(int cp) { assertHidden(cp); }

	// 4.1 case 8
	@Test
	void visibleCodePointsAreNotHidden() {
		for (int cp : new int[] {0x0020, 'a', 0x00E9, 0x0430, 0x4E2D, 0xFFFC, 0xFFFD, 0x1F600, 0x20000, 0x0378}) {
			assertFalse(EmailAddresses.isHidden(cp), String.format("U+%04X", cp));
			assertNull(EmailAddresses.hiddenCharacterTextAnyLength(address(cp)), String.format("U+%04X", cp));
		}
	}

	// 4.1 case 9
	@Test
	void loneSurrogatesAreHiddenAndNamed() {
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+D800 at code point 2)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("a\uD800b@example.com"));
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+DC00 at code point 2)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("a\uDC00b@example.com"));
	}

	// 4.1 case 10
	@Test
	void positionCountsCodePointsAndTheFirstHiddenOneIsNamed() {
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+200B at code point 2)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("\uD83D\uDE00\u200B@example.com"));
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+200B at code point 2)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("x\u200By\u202E@example.com"));
	}

	// 4.1 case 11
	@Test
	void positionsInTheDomainAndAfterTheTld() {
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+200B at code point 7)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("ab@exa\u200Bmple.com"));
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+200B at code point 15)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("ab@example.com\u200B"));
	}

	// 4.1 case 12
	@Test
	void nullEmptyAndPlainAddressesGiveNullAndTheCapIsNotAnExit() {
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength(null));
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength(""));
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength("name@example.com"));
		String at254 = longAddress(57);
		assertEquals(254, at254.length());
		String hidden254 = at254.substring(0, 253) + "\u202E";
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+202E at code point 254)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength(hidden254));
		String at255 = longAddress(58);
		assertEquals(255, at255.length());
		String hidden255 = at255.substring(0, 254) + "\u202E";
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+202E at code point 255)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength(hidden255));
	}

	// 4.1 case 13
	@Test
	void theRefusalTextIsTheLiteralBothSuitesPin() {
		assertEquals("The email address contains an invisible, space or text-direction character (U+202E at code point 2); type the address again without it",
				EmailAddresses.hiddenCharacterTextAnyLength("a\u202Eb@example.com"));
		assertTrue(EmailAddresses.hiddenCharacterTextAnyLength("a\uDB40\uDC41b@example.com")
				.endsWith("(U+E0041 at code point 2); type the address again without it"));
	}

	// 4.1 case 14
	@Test
	void theStoredPathStaysTolerant() {
		assertTrue(EmailAddresses.isAcceptable("a\u202Eb@example.com"));
		assertTrue(EmailAddresses.isAcceptable("a\u200Bb@example.com"));
	}

	private static String runText() {
		StringBuilder sb = new StringBuilder();
		int first = -1, last = -1;
		for (int cp = 0; cp <= 0x10FFFF; cp++) {
			if (EmailAddresses.isHidden(cp)) {
				if (first < 0) first = cp;
				last = cp;
			} else if (first >= 0) {
				sb.append(String.format("%04X-%04X\n", first, last));
				first = -1;
			}
		}
		if (first >= 0) sb.append(String.format("%04X-%04X\n", first, last));
		return sb.toString();
	}

	// 4.1 case 32
	@Test
	void parityPinCountAndSha256() throws Exception {
		long count = 0;
		for (int cp = 0; cp <= 0x10FFFF; cp++) if (EmailAddresses.isHidden(cp)) count++;
		assertEquals(143805L, count);
		byte[] digest = MessageDigest.getInstance("SHA-256").digest(runText().getBytes(StandardCharsets.US_ASCII));
		assertEquals("856402ad9ed37922b78dc4d101183324f4160055de84ec0b7987107b28217d0e", HexFormat.of().formatHex(digest));
		assertEquals(32, EmailAddresses.HIDDEN_RANGES.length);
		for (int i = 0; i < EmailAddresses.HIDDEN_RANGES.length; i++) {
			int[] r = EmailAddresses.HIDDEN_RANGES[i];
			assertTrue(r[0] <= r[1], "range " + i);
			if (i > 0) assertTrue(EmailAddresses.HIDDEN_RANGES[i - 1][1] < r[0], "sorted and disjoint at " + i);
		}
	}

	// 4.1 case 33
	@Test
	void driftTripwireJdkClassesAreAllHidden() {
		for (int cp = 0; cp <= 0x10FFFF; cp++) {
			switch (Character.getType(cp)) {
				case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
						Character.PRIVATE_USE, Character.SURROGATE -> assertTrue(EmailAddresses.isHidden(cp), String.format("U+%04X", cp));
				case Character.SPACE_SEPARATOR -> assertTrue(cp == 0x20 || EmailAddresses.isHidden(cp), String.format("U+%04X", cp));
				default -> { }
			}
		}
	}

	// 4.1 case 34
	@Test
	void anyLengthScanNamesAHiddenCodePointAt300() {
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength(null));
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength(""));
		assertNull(EmailAddresses.hiddenCharacterTextAnyLength("name@example.com"));
		assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+202E at code point 300)" + TAIL,
				EmailAddresses.hiddenCharacterTextAnyLength("a".repeat(299) + "\u202E"));
	}

	// 4.1 case 45
	@Test
	void paddedLibraryValidAddressesAreScannedPastTheCap() {
		assertEquals(255, PAD_255.length());
		assertEquals(318, PAD_318.length());
		for (String pad : new String[] {PAD_255, PAD_318}) {
			assertTrue(EmailValidator.getInstance().isValid(pad), "the library accepts it: " + pad.length());
			assertFalse(EmailAddresses.isAcceptable(pad), "the cap refuses it");
			assertEquals(EmailAddresses.HIDDEN_CHARACTER + " (U+202E at code point 2)" + TAIL,
					EmailAddresses.hiddenCharacterTextAnyLength(pad));
		}
	}

	// 4.1 case 51
	@Test
	void thereIsNoCappedVariant() {
		for (Method m : EmailAddresses.class.getDeclaredMethods()) {
			assertFalse("hiddenCharacterText".equals(m.getName()), "capped variant re-added");
		}
	}
}
