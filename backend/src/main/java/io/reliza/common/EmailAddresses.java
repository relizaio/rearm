/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.common;

import org.apache.commons.validator.routines.EmailValidator;

/**
 * The one check an e-mail address on the invite path passes (FDAW-259): a length cap ahead of the library
 * validator, whose outer pattern is quadratic in the length of the string it is given.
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
}
