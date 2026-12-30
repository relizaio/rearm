/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * Which rows of a release's SBOM component page a request wants by their safety state (SAFE-70 d7).
 * DECLARED and UNDECLARED select rows by {@link SafetyPackageState}; a NOT_COUNTED row is kept only by
 * ALL. A value other than ALL needs Finding Analysis read on the release.
 */
public enum SbomSafetyFilter {
	/** Every row. */
	ALL,
	/** Rows whose package state is DECLARED. */
	DECLARED,
	/** Rows whose package state is UNDECLARED, pending or not. */
	UNDECLARED
}
