/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.UUID;

/**
 * FDAW-219: the withdrawal of a residual risk conclusion that one analysis history entry records: the reason given, the
 * uuid of the user who withdrew it and a snapshot of that user's name at the time (null when blank). Set only on the
 * history entry a withdrawal wrote; null on every other entry; written only by
 * {@code VulnAnalysisService.clearConclusion}, never from a GraphQL input object. It holds no IP address: the entry's
 * {@code whoUpdated} does, and is never exposed.
 */
public record ConclusionWithdrawal(String reason, UUID withdrawnBy, String withdrawnByName) {

	/** The residual risk rationale's bound ({@link AssessmentFields#MAX_RESIDUAL_RISK_RATIONALE_LENGTH}). */
	public static final int MAX_REASON_LENGTH = AssessmentFields.MAX_RESIDUAL_RISK_RATIONALE_LENGTH;

	public static final String REASON_REQUIRED = "A reason is required to withdraw a residual risk conclusion.";
	public static final String REASON_URL_CREDENTIAL = "withdrawal reason holds a URL credential";
	public static final String NOTHING_TO_WITHDRAW = "This analysis has no residual risk conclusion to withdraw.";
	private static final String REASON_FIELD = "withdrawal reason";

	/**
	 * The reason of a withdrawal (FDAW-219 3.5), multi-line like the residual risk rationale: stripped; refused when
	 * null or blank, over {@link #MAX_REASON_LENGTH} characters, holding a control character (TAB, LF and CR allowed)
	 * or a FORMAT character, or holding a URL credential. Pure; a refusal is an {@link IllegalArgumentException}
	 * whose message names the field, never the value.
	 */
	public static String validatedReason(String reason) {
		String s = SupportTextBounds.boundedKeepingBlank(reason, REASON_FIELD, MAX_REASON_LENGTH);
		if (null == s || s.isEmpty()) {
			throw new IllegalArgumentException(REASON_REQUIRED);
		}
		if (SupportTextBounds.holdsUrlCredential(s)) {
			throw new IllegalArgumentException(REASON_URL_CREDENTIAL);
		}
		return s;
	}
}
