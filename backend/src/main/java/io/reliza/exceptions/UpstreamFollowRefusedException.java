/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A request to follow an upstream item, or about a follow, or about a one-off release by TEI (TPF-183, design 3.6), or
 * for a list of what a source offers (TPF-242, design 3.2), was refused, for the reason {@link #getReason()} names
 * (TPF-182, design 3.13).
 *
 * <p>The caller decides on the reason, never on the message: {@code GraphQLExceptionHandlers} surfaces it as
 * {@code extensions.code = UPSTREAM_FOLLOW_REFUSED} with {@code extensions.reason}. The message is a fixed
 * sentence and never repeats a value the caller or a server sent.
 *
 * <p>Unchecked, so that the transaction of the refused request rolls back: a {@code @Transactional} method
 * commits on the checked {@code RelizaException}.
 */
public class UpstreamFollowRefusedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String ERROR_CODE = "UPSTREAM_FOLLOW_REFUSED";

	public enum Reason {
		/** The upstream source is archived. */
		SOURCE_ARCHIVED,
		/** The upstream uuid is not a uuid, or is the nil uuid. */
		INVALID_UPSTREAM_UUID,
		/** The preparation is not ready, expired, consumed, or not the caller's. */
		PREPARATION_NOT_USABLE,
		/** The source was changed after the preparation read it. */
		PREPARATION_STALE,
		/** A preparation limit of the organization is reached. */
		PREPARATION_LIMIT,
		/** The depth is not 0 to 4, or differs from the existing item's. */
		INVALID_DEPTH,
		/** The backfill point is incomplete, out of its bounds, or names a release that cannot be chosen. */
		INVALID_BACKFILL,
		/** The backfill point takes in more releases than one follow may. */
		BACKFILL_TOO_LARGE,
		/** The name given for the root item is not usable. */
		INVALID_NAME,
		/** A component choice names no sampled component, or a depth that differs from an existing item's. */
		INVALID_COMPONENT_CHOICE,
		/** The component named for adoption cannot be adopted. */
		ADOPTION_REFUSED,
		/** The item is already followed. */
		ALREADY_FOLLOWED,
		/** A follow limit is reached. */
		FOLLOW_LIMIT,
		/** The follow is not active. */
		NOT_ACTIVE,
		/** The follow has a run that has not ended. */
		RUN_IN_PROGRESS,
		/** The limit of runs started by hand is reached. */
		RUN_LIMIT,
		/** A reconfiguration names an item that is neither the follow's root item nor a component item it references. */
		INVALID_ITEM,
		/** A TEI that breaks rebom's rule: 1 to 2048 bytes of 0x21 to 0x7E starting with tei:// (TPF-183, design 3.6). */
		INVALID_TEI,
		/** A limit of TEI resolves of the organization is reached (TPF-183, design 3.6). */
		RESOLVE_LIMIT,
		/**
		 * The one-off is not AMBIGUOUS any more, or no stored candidate of it is equal to the release and the source named
		 * (a candidate is named by both, TPF-201).
		 */
		INVALID_CANDIDATE,
		/** The one-off has no matched release to refresh. */
		NOT_MATCHED,
		/**
		 * The one-off's release is not frozen: no row of it (its product release row and the component release rows its
		 * references name) carries a marker, so a follow owns the rows and a sync of the follow keeps them up to date
		 * (TPF-201).
		 */
		ADOPTED,
		/** A page size of a list of what a source offers that is not 1 to 100 (TPF-242, design 3.2). */
		INVALID_PAGE_SIZE,
		/** An identifier value of a list lookup that is not 1 to 2048 printable ASCII characters (TPF-242, design 3.2). */
		INVALID_FILTER,
		/** A page token of a list that is not 1 to 4096 printable ASCII characters (TPF-242, design 3.2). */
		INVALID_PAGE_TOKEN,
		/** A limit of list requests of the organization is reached (TPF-242, design 3.6). */
		LIST_LIMIT
	}

	private final Reason reason;

	public UpstreamFollowRefusedException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
