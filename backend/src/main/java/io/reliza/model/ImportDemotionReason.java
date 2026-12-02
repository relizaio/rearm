/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * Why an import staged a statement it would otherwise have auto-accepted (SAFE-1 REQ-102,
 * REQ-106, REQ-107). Stored on a VEX proposal as the enum names joined with {@code ;}.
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
	SEVERITY_CHANGE;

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
