/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The typed assessment fields of one write (FDAW-17 / FDAW-73 3.2, FDAW-162 3.1). A null component means "not
 * sent, keep what is stored"; an empty controls list clears the controls, and a blank residual risk rationale or
 * risk file reference clears that text. The residual risk acceptability and the update plan (FDAW-218) cannot be
 * cleared here; {@code VulnAnalysisService.clearConclusion} withdraws them (FDAW-219). {@link #NONE} keeps all seven.
 */
public record AssessmentFields(DiscoveryMethod discoveryMethod, RiskLevel riskLevel, List<RiskControl> controls,
		ResidualRiskAcceptability residualRiskAcceptability, String residualRiskRationale, String riskFileReference,
		PatchDisposition patchDisposition) {

	public static final AssessmentFields NONE = new AssessmentFields(null, null, null, null, null, null, null);
	public static final int MAX_CONTROLS = 10;
	public static final int MAX_CONTROL_DESCRIPTION_LENGTH = 2048;
	public static final int MAX_RESIDUAL_RISK_RATIONALE_LENGTH = 2048;
	public static final int MAX_RISK_FILE_REFERENCE_LENGTH = 512;

	static final String TOO_MANY_CONTROLS = "controls: at most " + MAX_CONTROLS + " controls per assessment";
	static final String CONTROL_TYPE_REQUIRED = "control type is required";
	static final String CONTROL_DESCRIPTION_REQUIRED = "control description is required";
	static final String RATIONALE_URL_CREDENTIAL = "residual risk rationale holds a URL credential";
	static final String REFERENCE_URL_CREDENTIAL = "risk file reference holds a URL credential";
	/** The refusal of an update plan other than out-of-cycle with a Not acceptable conclusion (FDAW-218 3.3). */
	public static final String UPDATE_PLAN_OUT_OF_CYCLE = "An uncontrolled residual risk needs an out-of-cycle update.";
	/** FDAW-222: the refusal of a residual risk conclusion field sent at ORG or RESOURCE_GROUP scope. */
	public static final String CONCLUSION_SCOPE_REFUSAL = "A residual risk conclusion or update plan cannot be recorded "
			+ "on an organization-wide or resource group assessment; record it on the release, branch or component, "
			+ "or withdraw it.";
	private static final String CONTROL_DESCRIPTION_FIELD = "control description";
	private static final String RATIONALE_FIELD = "residual risk rationale";
	private static final String REFERENCE_FIELD = "risk file reference";

	public AssessmentFields {
		controls = null == controls ? null : Collections.unmodifiableList(new ArrayList<>(controls));
	}

	/**
	 * The three FDAW-17 fields alone: the residual risk conclusion and the update plan are not sent, so what is
	 * stored is kept. The VEX import writes through this constructor.
	 */
	public AssessmentFields(DiscoveryMethod discoveryMethod, RiskLevel riskLevel, List<RiskControl> controls) {
		this(discoveryMethod, riskLevel, controls, null, null, null, null);
	}

	/** The six fields before FDAW-218: the update plan is not sent, so what is stored is kept. */
	public AssessmentFields(DiscoveryMethod discoveryMethod, RiskLevel riskLevel, List<RiskControl> controls,
			ResidualRiskAcceptability residualRiskAcceptability, String residualRiskRationale,
			String riskFileReference) {
		this(discoveryMethod, riskLevel, controls, residualRiskAcceptability, residualRiskRationale,
				riskFileReference, null);
	}

	/**
	 * Whether this write sends a residual risk conclusion field (FDAW-220 3.1): an acceptability, a rationale (a blank
	 * one counts: it clears the rationale, which changes the conclusion) or an update plan. A risk file reference alone
	 * does not count. Such a write stamps who concluded and when.
	 */
	public boolean sendsConclusion() {
		return null != residualRiskAcceptability || null != residualRiskRationale || null != patchDisposition;
	}

	/**
	 * The Out-of-cycle rule of the update plan (FDAW-218 3.3), given the acceptability stored before this write.
	 * With {@code eff} the sent acceptability, else the stored one: a Not acceptable {@code eff} with a sent plan
	 * other than {@link PatchDisposition#OUT_OF_CYCLE} is refused; a sent Not acceptable without a sent plan
	 * returns a copy with OUT_OF_CYCLE; anything else returns this. A write that sends no acceptability never
	 * sets the plan.
	 *
	 * @throws IllegalArgumentException with {@link #UPDATE_PLAN_OUT_OF_CYCLE}
	 */
	public AssessmentFields withUpdatePlanRule(ResidualRiskAcceptability stored) {
		ResidualRiskAcceptability eff = null != residualRiskAcceptability ? residualRiskAcceptability : stored;
		if (ResidualRiskAcceptability.NOT_ACCEPTABLE == eff && null != patchDisposition
				&& PatchDisposition.OUT_OF_CYCLE != patchDisposition) {
			throw new IllegalArgumentException(UPDATE_PLAN_OUT_OF_CYCLE);
		}
		if (ResidualRiskAcceptability.NOT_ACCEPTABLE == residualRiskAcceptability && null == patchDisposition) {
			return new AssessmentFields(discoveryMethod, riskLevel, controls, residualRiskAcceptability,
					residualRiskRationale, riskFileReference, PatchDisposition.OUT_OF_CYCLE);
		}
		return this;
	}

	/**
	 * The same fields, validated and normalised: null controls stay null; more than {@link #MAX_CONTROLS}
	 * entries, an entry without a type, or a description that is blank, over
	 * {@link #MAX_CONTROL_DESCRIPTION_LENGTH} or holding a control character is refused; each description is
	 * stripped; entries keep the order sent and equal entries are kept. The residual risk rationale
	 * (multi-line, at most {@link #MAX_RESIDUAL_RISK_RATIONALE_LENGTH}) and the risk file reference (one line, at
	 * most {@link #MAX_RISK_FILE_REFERENCE_LENGTH}) are stripped, null stays null and a blank stays {@code ""};
	 * either is refused when over its bound, holding a control character, or holding a URL credential. The
	 * update plan passes through unchanged.
	 *
	 * @throws IllegalArgumentException with the text the caller shows
	 */
	public AssessmentFields validated() {
		List<RiskControl> out = null;
		if (null != controls) {
			if (controls.size() > MAX_CONTROLS) throw new IllegalArgumentException(TOO_MANY_CONTROLS);
			out = new ArrayList<>(controls.size());
			for (RiskControl c : controls) {
				if (null == c || null == c.type()) throw new IllegalArgumentException(CONTROL_TYPE_REQUIRED);
				String d = SupportTextBounds.boundedLine(c.description(), CONTROL_DESCRIPTION_FIELD,
						MAX_CONTROL_DESCRIPTION_LENGTH);
				if (null == d || d.isEmpty()) throw new IllegalArgumentException(CONTROL_DESCRIPTION_REQUIRED);
				out.add(new RiskControl(c.type(), d));
			}
		}
		String rationale = SupportTextBounds.boundedKeepingBlank(residualRiskRationale, RATIONALE_FIELD,
				MAX_RESIDUAL_RISK_RATIONALE_LENGTH);
		if (null != rationale && SupportTextBounds.holdsUrlCredential(rationale)) {
			throw new IllegalArgumentException(RATIONALE_URL_CREDENTIAL);
		}
		String reference = SupportTextBounds.boundedLine(riskFileReference, REFERENCE_FIELD,
				MAX_RISK_FILE_REFERENCE_LENGTH);
		if (null != reference && SupportTextBounds.holdsUrlCredential(reference)) {
			throw new IllegalArgumentException(REFERENCE_URL_CREDENTIAL);
		}
		return new AssessmentFields(discoveryMethod, riskLevel, out, residualRiskAcceptability, rationale, reference,
				patchDisposition);
	}
}
