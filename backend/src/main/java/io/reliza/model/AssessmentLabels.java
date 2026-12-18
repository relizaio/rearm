/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The reader-facing labels of the assessment vocabularies (FDAW-17 / FDAW-73 3.2, 3.4): no raw enum name is
 * shown to a user or printed in a human-read line. The UI keeps the same table in its vulnAnalysis constants.
 */
public final class AssessmentLabels {

	private AssessmentLabels() {}

	public static String of(DiscoveryMethod m) {
		return switch (m) {
			case SBOM_ANALYSIS -> "SBOM analysis";
			case SECURITY_TESTING -> "Security testing";
			case SUPPLIER_NOTIFICATION -> "Supplier notification";
			case EXTERNAL_REPORT -> "External report";
			case INTERNAL_REVIEW -> "Internal review";
		};
	}

	public static String of(RiskLevel r) {
		return switch (r) {
			case HIGH -> "High";
			case MEDIUM -> "Medium";
			case LOW -> "Low";
			case NEGLIGIBLE -> "Negligible";
		};
	}

	public static String of(RiskControlType t) {
		return switch (t) {
			case DESIGN -> "Design";
			case COMPENSATING -> "Compensating";
			case LABELING -> "Labeling";
			case PLANNED_UPDATE -> "Planned update (not yet in place)";
		};
	}

	public static String of(ResidualRiskAcceptability a) {
		return switch (a) {
			case ACCEPTABLE -> "Acceptable (controlled risk)";
			case NOT_ACCEPTABLE -> "Not acceptable (uncontrolled risk)";
		};
	}

	public static String of(PatchDisposition p) {
		return switch (p) {
			case NOT_NEEDED -> "No update needed";
			case REGULAR_CYCLE -> "Regular update cycle";
			case OUT_OF_CYCLE -> "Out-of-cycle update, as soon as possible";
		};
	}

	public static String of(AssessmentGap g) {
		return switch (g) {
			case NO_PACKAGE_IDENTIFIER -> "package identifier";
			case NO_ASSESSMENT -> "no assessment";
			case IN_TRIAGE -> "in triage";
			case DISCOVERY_METHOD -> "discovery method";
			case JUSTIFICATION_OR_EXPLANATION -> "justification or explanation";
			case EXPLANATION -> "explanation";
			case RISK_LEVEL -> "risk level";
			case CONTROLS -> "controls";
			case CONTROLS_NOT_IN_PLACE -> "control in place (a planned update is not one)";
			case RESPONSE -> "response";
			case RESIDUAL_RISK_ACCEPTABILITY -> "residual risk conclusion";
			case RESIDUAL_RISK_RATIONALE -> "residual risk rationale";
			case UPDATE_PLAN -> "update plan";
			case CONCLUSION_NOT_RECONFIRMED -> "residual risk conclusion confirmed since the finding became exploitable again";
		};
	}
}
