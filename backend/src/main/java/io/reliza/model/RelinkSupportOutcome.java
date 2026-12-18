/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What a canonical re-link did with a person's support for one (old row, new row) pair (FDAW-266 3.1 item 3,
 * built as FDAW-275), stored on {@link SbomComponentRelink}. Written only by the server; the latest is kept.
 *
 * <p>{@link #QUALIFIER_CHANGE_NOT_COPIED} and {@link #CASE_SPLIT_NOT_COPIED} are held decisions (3.1a): the
 * re-check never moves them. {@link #ORG_MISMATCH_NOT_COPIED} (3.1 item 3a) is final for everything.
 */
public enum RelinkSupportOutcome {
	COPIED,
	TARGET_HAD_SUPPORT,
	RULE_OWNED_LEFT,
	QUALIFIER_CHANGE_NOT_COPIED,
	CASE_SPLIT_NOT_COPIED,
	ORG_MISMATCH_NOT_COPIED,
	NONE;

	/** A held or final outcome: the re-check carries no support for the pair. */
	public boolean held() {
		return QUALIFIER_CHANGE_NOT_COPIED == this || CASE_SPLIT_NOT_COPIED == this || ORG_MISMATCH_NOT_COPIED == this;
	}
}
