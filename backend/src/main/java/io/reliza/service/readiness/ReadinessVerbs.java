/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

/** The verb keys a readiness row offers (FDAW-16 3.5, 3.8): the card maps each to a button. */
public final class ReadinessVerbs {

	public static final String ADD_SUPPLIERS = "ADD_SUPPLIERS";
	public static final String JUSTIFY_HASHES = "JUSTIFY_HASHES";
	public static final String DESCRIBE_VENDORED = "DESCRIBE_VENDORED";
	public static final String ASSESS_SUPPORT = "ASSESS_SUPPORT";
	public static final String EDIT_COVER_SUMMARY = "EDIT_COVER_SUMMARY";
	/** FDAW-17 3.3 A-8: opens the release's findings with suppressed findings shown. */
	public static final String ASSESS_FINDINGS = "ASSESS_FINDINGS";
	/** FDAW-165 3.2: opens Confirm for this release over the organization-wide assessments the release rests on. */
	public static final String CONFIRM_ORG_ASSESSMENTS = "CONFIRM_ORG_ASSESSMENTS";

	private ReadinessVerbs() {}
}
