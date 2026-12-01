/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * How much of an assessment a generated CycloneDX document states (FDAW-17 / FDAW-73 3.5): FULL writes the
 * typed fields as properties and as items of the detail; MARKERS_ONLY writes only the KEV and suppressed markers, for a
 * document stored where TEA can publish it.
 */
public enum AssessmentDisclosure {
	FULL,
	MARKERS_ONLY
}
