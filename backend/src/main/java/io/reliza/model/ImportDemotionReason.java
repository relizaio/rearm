/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * Why an import staged a statement it would otherwise have auto-accepted (SAFE-1 REQ-102,
 * REQ-106, REQ-107; FDAW-232). Stored on a VEX proposal as the enum names joined with {@code ;}.
 */
public enum ImportDemotionReason {
	/** The uploading credential lacks Finding Analysis write at the import's target scope. */
	NO_FINDING_ANALYSIS_WRITE,
	/** An existing analysis at the same scope and object is of the other suppression class. */
	SAME_SCOPE_CONFLICT,
	/** A strictly broader analysis is of the other suppression class. */
	BROADER_SCOPE_CONFLICT,
	/** No severity could be resolved for the statement. */
	SEVERITY_MISSING,
	/** The statement re-rates the finding and its issuer may not. */
	SEVERITY_CHANGE,
	/**
	 * The statement would change the state of the analysis at its own scope and object, which is recorded as an
	 * uncontrolled risk (exploitable, conclusion Not acceptable) (FDAW-227 3.8 6a).
	 */
	UNCONTROLLED_RISK_CONFLICT,
	/**
	 * The statement could change which analysis answers for a finding of some release, or that could not be checked
	 * within the import's bounds (FDAW-227 3.8 6b). Generic on purpose: the release can be outside the rights of
	 * whoever reads the reason, so neither the name nor the text says which release, product, source or analysis, nor
	 * whether the check found one or stopped at a bound.
	 */
	PERSON_DECISION_REQUIRED,
	/**
	 * The organization requires a justification for NOT_AFFECTED and the statement has none, at the target or stored
	 * there.
	 */
	JUSTIFICATION_REQUIRED;

	/** The separator between reasons in a stored {@code demotionReason}. */
	public static final String SEPARATOR = ";";

	/** The enum named by {@code raw}, or null for an unknown or blank value. */
	public static ImportDemotionReason parse(String raw) {
		if (raw == null || raw.isBlank()) return null;
		try {
			return valueOf(raw.trim());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
