/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import io.reliza.common.ProseCredentials;
import io.reliza.exceptions.RelizaException;

/**
 * A release's displayed version (FDAW-74 3.2, REQ-87, REQ-109): the version the device shows its user, one
 * optional line of at most {@link #MAX_LENGTH} characters, stored stripped, null when not set and never empty.
 * The one rule for every writer: the update and create paths call {@link #normalize}, and
 * {@code ReleaseData.validateReleaseData} asks {@link #problemOf} on every save.
 */
public final class DisplayedVersion {

	private DisplayedVersion() {}

	public static final int MAX_LENGTH = 128;
	public static final String PROPERTY = "reliza:displayedVersion";
	public static final String DOCUMENT_LABEL = "Displayed version";
	public static final String STATEMENT_PREFIX = "Shown on the device as ";
	public static final String TOO_LONG = "The displayed version is longer than 128 characters";
	public static final String BAD_CHARACTER = "The displayed version contains a character that is not allowed: "
			+ "line breaks, tabs, control and formatting characters are not accepted";
	public static final String NOT_NORMALIZED = "The displayed version is stored empty or with surrounding spaces";
	public static final String CREDENTIAL = "The displayed version holds a URL with a user name and password, or a "
			+ "token or signature in its query: enter the version without it";

	/** null for an acceptable stored value (null included), else NOT_NORMALIZED, TOO_LONG, BAD_CHARACTER or CREDENTIAL. */
	public static String problemOf(String stored) {
		if (null == stored) return null;
		if (stored.isEmpty() || !stored.equals(stored.strip())) return NOT_NORMALIZED;
		return problemOfStripped(stored);
	}

	/** null in, null out; strip(); empty after strip is null; else the stripped value or RelizaException(problem). */
	public static String normalize(String input) throws RelizaException {
		if (null == input) return null;
		// 1. an oversized input is refused before any copy is made
		if (input.length() > 4 * MAX_LENGTH) throw new RelizaException(TOO_LONG);
		// 2. strip; empty is a clear
		String v = input.strip();
		if (v.isEmpty()) return null;
		// 3. to 5.: the rules a stored value is held to
		String problem = problemOfStripped(v);
		if (null != problem) throw new RelizaException(problem);
		return v;
	}

	/** Rules 3 (length), 4 (characters) and 5 (credential), in that order, on a stripped non-empty value. */
	private static String problemOfStripped(String v) {
		if (v.length() > MAX_LENGTH) return TOO_LONG;
		if (v.codePoints().anyMatch(DisplayedVersion::isRefusedCodePoint)) return BAD_CHARACTER;
		if (ProseCredentials.carriesCredential(v)) return CREDENTIAL;
		return null;
	}

	private static boolean isRefusedCodePoint(int cp) {
		switch (Character.getType(cp)) {
		case Character.CONTROL:
		case Character.FORMAT:
		case Character.SURROGATE:
		case Character.PRIVATE_USE:
		case Character.UNASSIGNED:
		case Character.LINE_SEPARATOR:
		case Character.PARAGRAPH_SEPARATOR:
			return true;
		case Character.SPACE_SEPARATOR:
			return cp != ' ';
		default:
			return false;
		}
	}
}
