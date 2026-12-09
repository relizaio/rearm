/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The answer of a submission act (task TEA-35): the head as the act left it, the version it wrote (Finalize only;
 * null for every other act), the act row it wrote and the draft as committed (FDAW-1 A3). A draft act's
 * head is null while no version exists.
 */
public record SubmissionActResult(SubmissionData head, SubmissionVersionData version, SubmissionActData act,
		SubmissionDraftData draft) {

	/** The wire name of {@link #head()}: {@code SubmissionActResult.submission}. */
	public SubmissionData submission() {
		return head;
	}
}
