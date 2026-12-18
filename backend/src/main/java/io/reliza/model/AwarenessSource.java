/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * FDAW-226 3.1: where an awareness date came from. The order matters: {@link Awareness#earliest} breaks a tie between
 * candidates at the same instant in favour of the lower ordinal.
 */
public enum AwarenessSource {
	/** The earliest {@code attributedAt} of the finding in a release of the device (or of the org for an org-wide record). */
	FIRST_ATTRIBUTED,
	/** The time ReARM received a supplier (VENDOR or unclassed) VEX statement about the finding. */
	SUPPLIER_VEX_RECEIVED,
	/** The time ReARM received the organization's own (SELF) VEX statement about the finding, accepted or not. */
	OWN_VEX_RECEIVED,
	/** The record's first history entry, when ReARM holds no earlier evidence. */
	FIRST_RECORDED,
	/** A person set the date to the advisory's published date. */
	ADVISORY_PUBLISHED,
	/** A person set another date. */
	MANUAL,
	/** Derived on read for a record that was EXPLOITABLE before FDAW-226; stored only when a confirm copies it. */
	LEGACY_ESTIMATED
}
