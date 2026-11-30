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
	RESPONSE,
	/** FDAW-162: an exploitable finding's residual risk conclusion. */
	RESIDUAL_RISK_ACCEPTABILITY,
	RESIDUAL_RISK_RATIONALE
}
