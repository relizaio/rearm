/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import io.reliza.model.ReleaseData.ReleaseLifecycle;

/**
 * The lifecycle of a branch link (TPF-352, design 3.3): the link stands for the newest release of its branch that has
 * reached it. A subset of {@link ReleaseLifecycle}, so that a threshold that can never count (CANCELLED, REJECTED,
 * PENDING) or that is not offered (the values past general availability) is refused by the schema and cannot be
 * stored.
 */
public enum ReleaseReferenceMinLifecycle {
	DRAFT,
	ASSEMBLED,
	READY_TO_SHIP,
	GENERAL_AVAILABILITY;

	/** The threshold of a branch link created without one. */
	public static final ReleaseReferenceMinLifecycle DEFAULT = ASSEMBLED;

	/** The release lifecycle of the same name. */
	public ReleaseLifecycle lifecycle() {
		return ReleaseLifecycle.valueOf(name());
	}
}
