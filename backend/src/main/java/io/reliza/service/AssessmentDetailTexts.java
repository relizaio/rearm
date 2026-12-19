/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

/**
 * The fixed texts of the typed items of a VDR or VEX {@code analysis.detail} (FDAW-221). RO-1 {@code document-texts}
 * names them.
 */
public final class AssessmentDetailTexts {

	private AssessmentDetailTexts() {}

	/** The discovery method item; the argument is its reader-facing label. */
	static final String DISCOVERY_METHOD_ITEM = "Discovery method: %s";

	/** The risk level item; the argument is its reader-facing label. */
	static final String RISK_LEVEL_ITEM = "Risk level: %s";

	/** A risk control in place; the arguments are the control type's label and the control's description. */
	static final String CONTROL_ITEM = "Control (%s): %s";

	/**
	 * A planned update, which is no control in place; the argument is the control's description. The label repeats
	 * {@code AssessmentLabels.of(RiskControlType.PLANNED_UPDATE)} (FDAW-218), held equal by a test.
	 */
	static final String PLANNED_UPDATE_ITEM = "Planned update (not yet in place): %s";
}
