/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

/**
 * What "assessed" means (FDAW-17 / FDAW-73 3.4): one pure predicate the documents and the readiness rows both
 * call. A finding is completely assessed when its list of gaps is empty.
 */
public final class AssessmentCompleteness {

	private AssessmentCompleteness() {}

	/**
	 * The gaps of one state and entry, in enum order; empty = complete. {@code kev} adds the KEV requirement:
	 * a written explanation whatever the state.
	 */
	public static List<AssessmentGap> gapsOf(AnalysisState effectiveState, VulnAnalysisData.AnalysisHistory entry,
			boolean kev) {
		if (null == effectiveState || null == entry) return List.of(AssessmentGap.NO_ASSESSMENT);
		if (AnalysisState.IN_TRIAGE == effectiveState) return List.of(AssessmentGap.IN_TRIAGE);
		Set<AssessmentGap> gaps = EnumSet.noneOf(AssessmentGap.class);
		if (null == entry.getDiscoveryMethod()) gaps.add(AssessmentGap.DISCOVERY_METHOD);
		boolean noDetails = StringUtils.isBlank(entry.getDetails());
		switch (effectiveState) {
			case EXPLOITABLE -> {
				if (null == entry.getRiskLevel()) gaps.add(AssessmentGap.RISK_LEVEL);
				if (entry.getControls().isEmpty()) gaps.add(AssessmentGap.CONTROLS);
				if (entry.getResponses().isEmpty() && StringUtils.isBlank(entry.getRecommendation())
						&& StringUtils.isBlank(entry.getWorkaround())) {
					gaps.add(AssessmentGap.RESPONSE);
				}
				if (null == entry.getResidualRiskAcceptability()) gaps.add(AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY);
				if (StringUtils.isBlank(entry.getResidualRiskRationale())) gaps.add(AssessmentGap.RESIDUAL_RISK_RATIONALE);
			}
			case NOT_AFFECTED, FALSE_POSITIVE -> {
				if (null == entry.getJustification() && noDetails) gaps.add(AssessmentGap.JUSTIFICATION_OR_EXPLANATION);
			}
			case RESOLVED -> {
				if (noDetails) gaps.add(AssessmentGap.EXPLANATION);
			}
			case IN_TRIAGE -> {
				// returned above
			}
		}
		if (kev && noDetails) gaps.add(AssessmentGap.EXPLANATION);
		return List.copyOf(gaps);
	}

	/**
	 * The gaps of one resolved line: [NO_PACKAGE_IDENTIFIER] alone when the line is not
	 * {@link ResolvedFinding#identified()}, else {@link #gapsOf(AnalysisState, VulnAnalysisData.AnalysisHistory,
	 * boolean)} of its effective state and entry.
	 */
	public static List<AssessmentGap> gapsOf(ResolvedFinding line, boolean kev) {
		if (!line.identified()) return List.of(AssessmentGap.NO_PACKAGE_IDENTIFIER);
		return gapsOf(line.effectiveState(), line.entry(), kev);
	}
}
