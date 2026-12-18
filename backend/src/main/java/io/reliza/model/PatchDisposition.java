/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * How the fix of an exploitable finding reaches devices in the field: the update plan (FDAW-218, FD&C Act
 * 524B(b)(2)). A Not acceptable residual risk conclusion always has an out-of-cycle update.
 */
public enum PatchDisposition {
	NOT_NEEDED,
	REGULAR_CYCLE,
	OUT_OF_CYCLE;

	/**
	 * The update plan a record reads as: {@link #OUT_OF_CYCLE} when the conclusion is Not acceptable, else the
	 * stored value, which may be null. A legacy Not acceptable record without a stored plan reads Out-of-cycle.
	 */
	public static PatchDisposition effective(ResidualRiskAcceptability acceptability, PatchDisposition stored) {
		return ResidualRiskAcceptability.NOT_ACCEPTABLE == acceptability ? OUT_OF_CYCLE : stored;
	}
}
