/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A release reference was refused, for the reason {@link #getReason()} names (TPF-306, design 3.6). Nothing was
 * written.
 *
 * <p>The caller decides on the reason, never on the message: {@code GraphQLExceptionHandlers} surfaces it as
 * {@code extensions.code = RELEASE_REFERENCE_REFUSED} with {@code extensions.reason}, and for
 * {@link Reason#RANGE_INVALID} {@code extensions.detail} with the reading of the range. The message is a fixed
 * sentence and repeats nothing the caller sent except the range prefix the target component needs.
 *
 * <p>Unchecked, so that the transaction of the refused request rolls back: a {@code @Transactional} method commits
 * on the checked {@code RelizaException}.
 */
public class ReleaseReferenceRefusedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String ERROR_CODE = "RELEASE_REFERENCE_REFUSED";

	public enum Reason {
		/** Neither or both of a source release and a source branch (TPF-352). */
		SOURCE_REQUIRED,
		/** Neither or both of a target release and a target range. */
		TARGET_REQUIRED,
		/** DERIVED_FROM names one release; a range is for DESCRIBES only. */
		RANGE_NOT_ALLOWED,
		/** DERIVED_FROM starts at one release; a source branch is for DESCRIBES only (TPF-352). */
		BRANCH_SOURCE_NOT_ALLOWED,
		/** A lifecycle with a release source; it is chosen for a branch source only (TPF-352). */
		LIFECYCLE_NOT_ALLOWED,
		/** The note is longer than the limit. */
		NOTE_TOO_LONG,
		/** The source or the target component is archived. */
		COMPONENT_ARCHIVED,
		/** The source branch or feature set is archived (TPF-352). */
		BRANCH_ARCHIVED,
		/** DESCRIBES from a component that carries no SPECIFICATION or COMPLIANCE_DOCUMENT identifier. */
		SOURCE_NOT_A_DOCUMENT,
		/** DESCRIBES to the source's own component. */
		SAME_COMPONENT,
		/** The pinned release is missing, of another organization, or not a release of the target component. */
		TARGET_RELEASE_NOT_OF_COMPONENT,
		/** A pin on the source release itself. */
		SAME_RELEASE,
		/** The range cannot be read under the target component's version scheme; the detail names the reading. */
		RANGE_INVALID,
		/** The link to replace is not a live link of this source, type and target component. */
		REPLACES_MISMATCH,
		/** A live link of the same key exists. */
		DUPLICATE,
		/** A limit of live links is reached. */
		LIMIT_REACHED
	}

	private final Reason reason;
	private final String detail;

	public ReleaseReferenceRefusedException(Reason reason, String message) {
		this(reason, message, null);
	}

	public ReleaseReferenceRefusedException(Reason reason, String message, String detail) {
		super(message);
		this.reason = reason;
		this.detail = detail;
	}

	public Reason getReason() {
		return reason;
	}

	/** The reading of a refused range, for {@link Reason#RANGE_INVALID}; null otherwise. */
	public String getDetail() {
		return detail;
	}
}
