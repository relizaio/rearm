/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * Which rows of a release's SBOM component page a request wants by their findings (SAFE-70 d7): the
 * row's {@code findings} list, matched over the whole release, non-empty (ANY) or empty (NONE).
 */
public enum SbomFindingsFilter {
	/** Every row. */
	ALL,
	/** Rows with at least one finding. */
	ANY,
	/** Rows with no finding. */
	NONE
}
