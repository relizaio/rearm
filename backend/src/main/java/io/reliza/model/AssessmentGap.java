/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** What is missing from a finding's assessment (FDAW-73 3.4), in the order the gaps are listed. */
public enum AssessmentGap {
	NO_PACKAGE_IDENTIFIER,
	NO_ASSESSMENT,
	IN_TRIAGE,
	DISCOVERY_METHOD,
	JUSTIFICATION_OR_EXPLANATION,
	EXPLANATION,
	RISK_LEVEL,
	CONTROLS,
	/** FDAW-223 (panel 3 T1a): an Acceptable conclusion whose listed controls are all planned updates. */
	CONTROLS_NOT_IN_PLACE,
	RESPONSE,
	/** FDAW-162: an exploitable finding's residual risk conclusion. */
	RESIDUAL_RISK_ACCEPTABILITY,
	RESIDUAL_RISK_RATIONALE,
	/** FDAW-223 (panel 3 Update plan): an Acceptable conclusion without an update plan. */
	UPDATE_PLAN,
	/**
	 * FDAW-220 (panel 3 T1c): an exploitable finding's residual risk conclusion was recorded before the finding last
	 * became exploitable; decided over the history, not a dialog requirement.
	 */
	CONCLUSION_NOT_RECONFIRMED
}
