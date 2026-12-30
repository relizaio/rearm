/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.List;

/**
 * FDAW-400: a typed assessment field (discovery method, risk level, controls) is printed only for a state in which
 * the finding analysis dialog shows it. A hidden field reads exactly as if the entry held no value; the stored value
 * is kept and the API returns it. Mirror of the UI rule {@code assessmentFields.ts visibleAssessmentFields}: change
 * both together. Every renderer reads these three fields through this class (ShownAssessmentFieldsWiringTest).
 */
public final class ShownAssessmentFields {

	private ShownAssessmentFields() {
	}

	/** Whether a discovery method is shown for the state: any state but in triage or none. */
	public static boolean discoveryMethodShown(AnalysisState state) {
		return null != state && AnalysisState.IN_TRIAGE != state;
	}

	/** Whether a risk level and controls are shown for the state: exploitable or resolved. */
	public static boolean riskShown(AnalysisState state) {
		return AnalysisState.EXPLOITABLE == state || AnalysisState.RESOLVED == state;
	}

	/** The entry's discovery method, or null when the entry is null or the state hides it. */
	public static DiscoveryMethod discoveryMethodOf(AnalysisState state, VulnAnalysisData.AnalysisHistory e) {
		return null == e || !discoveryMethodShown(state) ? null : e.getDiscoveryMethod();
	}

	/** The entry's risk level, or null when the entry is null or the state hides it. */
	public static RiskLevel riskLevelOf(AnalysisState state, VulnAnalysisData.AnalysisHistory e) {
		return null == e || !riskShown(state) ? null : e.getRiskLevel();
	}

	/** The entry's controls in stored order, or an empty list when the entry is null or the state hides them. */
	public static List<RiskControl> controlsOf(AnalysisState state, VulnAnalysisData.AnalysisHistory e) {
		return null == e || !riskShown(state) ? List.of() : e.getControls();
	}
}
