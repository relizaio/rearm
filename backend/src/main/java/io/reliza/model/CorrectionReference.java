/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * FDAW-227 3.6: the correction/CAPA reference of one analysis: one free-text line naming where the organization tracks
 * the correction of an uncontrolled risk. Pure; no Spring. Refusals are {@link IllegalArgumentException}s whose message
 * is a constant or names the field, never the value.
 */
public final class CorrectionReference {

	/** The risk file reference's bound ({@link AssessmentFields#MAX_RISK_FILE_REFERENCE_LENGTH}). */
	public static final int MAX_LENGTH = AssessmentFields.MAX_RISK_FILE_REFERENCE_LENGTH;

	public static final String URL_CREDENTIAL = "correction reference holds a URL credential";
	public static final String ONLY_UNCONTROLLED = "A correction/CAPA reference can be set only on an analysis assessed "
			+ "as exploitable with the residual risk conclusion Not acceptable (uncontrolled risk).";
	public static final String UNCHANGED = "The correction/CAPA reference is unchanged.";
	static final String FIELD = "correction reference";

	private CorrectionReference() {}

	/**
	 * The value a write stores: null or blank answers null (the write clears); otherwise the value stripped and
	 * checked as the risk file reference is ({@link SupportTextBounds#boundedLine}: one line, at most
	 * {@link #MAX_LENGTH} characters, no control or FORMAT character) and refused with {@link #URL_CREDENTIAL} when it
	 * holds a URL with a user name or password.
	 *
	 * @throws IllegalArgumentException when refused; the message never holds the value
	 */
	public static String validated(String reference) {
		if (null == reference || reference.isBlank()) return null;
		String s = SupportTextBounds.boundedLine(reference, FIELD, MAX_LENGTH);
		if (SupportTextBounds.holdsUrlCredential(s)) {
			throw new IllegalArgumentException(URL_CREDENTIAL);
		}
		return s;
	}
}
