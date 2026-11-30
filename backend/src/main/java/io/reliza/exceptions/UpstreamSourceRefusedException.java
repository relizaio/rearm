/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A request about an upstream source was refused, for the reason {@link #getReason()} names.
 *
 * <p>The caller decides on the reason, never on the message: {@code GraphQLExceptionHandlers}
 * surfaces it as {@code extensions.code = UPSTREAM_SOURCE_REFUSED} with {@code extensions.reason}.
 * The message is a fixed sentence and never repeats a value the caller sent.
 *
 * <p>Unchecked, so that the transaction of the refused request rolls back: a {@code @Transactional}
 * method commits on the checked {@code RelizaException}.
 */
public class UpstreamSourceRefusedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String ERROR_CODE = "UPSTREAM_SOURCE_REFUSED";

	public enum Reason {
		/** A rule of the root's normalisation failed; the sentence names the rule. */
		INVALID_ROOT,
		/** The name is empty, too long, or holds a control or format character. */
		INVALID_NAME,
		/** A credential of a kind with a missing or a foreign field, or a value outside the rules. */
		INVALID_CREDENTIAL,
		/** No document class; kind TEA without its settings; settings of another kind; a sync interval out of bounds. */
		INVALID_SETTINGS,
		/** Another source of the organization that is not archived has this root. */
		DUPLICATE_ROOT,
		/** Another source of the organization that is not archived has this name. */
		DUPLICATE_NAME,
		/** The organization already has as many sources as it may have. */
		SOURCE_LIMIT,
		/** The source is archived: it can be read, not changed or probed. */
		ARCHIVED,
		/** The root changes while a credential is stored: the credential must be entered again or removed. */
		CREDENTIAL_REQUIRED_ON_ROOT_CHANGE,
		/** A probe limit of the organization is reached. */
		PROBE_LIMIT_REACHED,
		/** The source has a probe that has not finished. */
		PROBE_IN_PROGRESS,
		/** "Sync now" on a source that has no ACTIVE follow (TPF-183, design 3.4). */
		NO_FOLLOWS,
		/** The limit of "sync now" per organization and hour is reached (TPF-183, design 3.4). */
		SYNC_LIMIT
	}

	private final Reason reason;

	public UpstreamSourceRefusedException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
