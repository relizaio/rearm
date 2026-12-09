/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The one definition of a support level that contradicts its end-of-support reason (FDAW-161 3.3), pure. Today one
 * pair: {@link LevelOfSupport#ACTIVELY_MAINTAINED} with {@link JustifiedUnknownReason#COMMUNITY_PROJECT} ("community
 * project, no support commitment"): the reason says nobody commits to supporting the component, the level claims
 * somebody maintains it, and a regulator reads the two together as a contradiction. Every other pair, a free-text
 * {@code OTHER} included, is not a contradiction here. A later pair is a change to {@link #contradicts(LevelOfSupport,
 * JustifiedUnknownReason)} alone.
 *
 * <p>Bulk writes and SUPPORT rules refuse the pair (the texts below); a person's single write saves it and readiness
 * flags it (the rule {@code SUPPORT_CLAIM_CONFLICT}).
 */
public final class SupportClaimConflict {

	/** The refusal of a bulk call whose request carries both halves of the pair. */
	public static final String BULK_REQUEST_REFUSED = "A bulk entry cannot record the level actively maintained"
			+ " together with the end-of-support reason \"community project, no support commitment\": for each"
			+ " component one of them is likely untrue. Check each project and record the level one component at a"
			+ " time, or choose another reason.";

	/** One component's FAILED message in a bulk run whose write would leave the pair with what is stored. */
	public static final String BULK_ROW_REFUSED = "this bulk entry would leave the component saying actively"
			+ " maintained with the end-of-support reason \"community project, no support commitment\"; assess it on"
			+ " its own";

	/** The refusal of a SUPPORT rule whose value carries the pair. */
	public static final String RULE_REFUSED = "A SUPPORT rule cannot set the level actively maintained together"
			+ " with the end-of-support reason \"community project, no support commitment\": it would state both for"
			+ " every component it matches, and for each one of them is likely untrue. Choose another level or reason.";

	private SupportClaimConflict() {}

	/** True when the level and the end-of-support reason contradict each other; a null half never does. */
	public static boolean contradicts(LevelOfSupport level, JustifiedUnknownReason endOfSupportReason) {
		return LevelOfSupport.ACTIVELY_MAINTAINED == level
				&& JustifiedUnknownReason.COMMUNITY_PROJECT == endOfSupportReason;
	}

	/**
	 * The stored result: a live attestation (state {@link SupportState#ATTESTED}) whose level and end-of-support
	 * unknown's code contradict each other. A withdrawn row, or null, is false.
	 */
	public static boolean contradicts(SupportData data) {
		if (null == data || SupportState.ATTESTED != data.state()) return false;
		JustifiedUnknown u = data.endOfSupportUnknown();
		return contradicts(data.levelOfSupport(), null == u ? null : u.code());
	}
}
