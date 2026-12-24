/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.common;

import org.apache.commons.validator.routines.EmailValidator;

/**
 * The one check an e-mail address on the invite path passes (FDAW-259): a length cap ahead of the library
 * validator, whose outer pattern is quadratic in the length of the string it is given.
 * FDAW-360: isHidden and hiddenCharacterTextAnyLength judge NEW addresses only; isAcceptable is also used on
 * stored ones and does not refuse hidden code points.
 */
public final class EmailAddresses {

	/** RFC 5321 4.5.3.1.3: a path is at most 256 octets with its angle brackets, so an address at most 254 (FDAW-259). */
	public static final int MAX_LENGTH = 254;

	private EmailAddresses() {}

	/**
	 * FDAW-259: true only for a non-null address of at most MAX_LENGTH characters that
	 * EmailValidator.getInstance() accepts. The length is checked first, so the library's
	 * pattern never sees more than MAX_LENGTH characters.
	 */
	public static boolean isAcceptable(String address) {
		return address != null && address.length() <= MAX_LENGTH
				&& EmailValidator.getInstance().isValid(address);
	}

	/** FDAW-360: the start of the refusal for an address with a hidden code point (see isHidden). */
	public static final String HIDDEN_CHARACTER = "The email address contains an invisible, space or text-direction character";

	/**
	 * FDAW-360: every code point no new address may carry, as sorted, disjoint, inclusive ranges (architecture-2.md 3.3):
	 * Unicode 17.0 Cc, Cf, Zl, Zp, Zs except U+0020, Co, Cs and Default_Ignorable_Code_Point (assigned or not). Not read
	 * from the JDK's tables. rearm ui/src/utils/emailAddresses.ts HIDDEN_RANGES is a verbatim copy; both suites pin the
	 * count and SHA-256 (EmailAddressesTest). Change both together.
	 */
	static final int[][] HIDDEN_RANGES = {
			{0x0000, 0x001F}, {0x007F, 0x00A0}, {0x00AD, 0x00AD}, {0x034F, 0x034F}, {0x0600, 0x0605}, {0x061C, 0x061C},
			{0x06DD, 0x06DD}, {0x070F, 0x070F}, {0x0890, 0x0891}, {0x08E2, 0x08E2}, {0x115F, 0x1160}, {0x1680, 0x1680},
			{0x17B4, 0x17B5}, {0x180B, 0x180F}, {0x2000, 0x200F}, {0x2028, 0x202F}, {0x205F, 0x206F}, {0x3000, 0x3000},
			{0x3164, 0x3164}, {0xD800, 0xF8FF}, {0xFE00, 0xFE0F}, {0xFEFF, 0xFEFF}, {0xFFA0, 0xFFA0}, {0xFFF0, 0xFFFB},
			{0x110BD, 0x110BD}, {0x110CD, 0x110CD}, {0x13430, 0x1343F}, {0x1BCA0, 0x1BCA3}, {0x1D173, 0x1D17A},
			{0xE0000, 0xE0FFF}, {0xF0000, 0xFFFFD}, {0x100000, 0x10FFFD}};

	/** FDAW-360: true for a code point no new address may carry (HIDDEN_RANGES). */
	public static boolean isHidden(int cp) {
		for (int[] r : HIDDEN_RANGES) {
			if (cp < r[0]) return false;
			if (cp <= r[1]) return true;
		}
		return false;
	}

	/**
	 * FDAW-360: the refusal for the first hidden code point of address, or null when there is none or address is null.
	 * Scans at ANY length, never capped at MAX_LENGTH: the library accepts addresses up to 64 + 1 + 253 = 318 characters,
	 * and channel recipients and contact e-mails have no cap. Linear (one range lookup per code point); the GraphQL
	 * request size bounds it. The position counts code points from 1; the address itself is never echoed. The only
	 * hidden-character text method (architecture-3.md 3.3.1).
	 */
	public static String hiddenCharacterTextAnyLength(String address) {
		if (address == null) return null;
		int[] cps = address.codePoints().toArray();
		for (int i = 0; i < cps.length; i++) {
			if (isHidden(cps[i])) {
				return HIDDEN_CHARACTER + String.format(" (U+%04X at code point %d); type the address again without it", cps[i], i + 1);
			}
		}
		return null;
	}
}
