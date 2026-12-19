/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** The state of a release's FDA check (FDAW-197 3.3): CHECKED, or why there is nothing to check. */
public enum ReleaseFdaCheckState {
	CHECKED,
	NO_RELEASE_SBOM,
	UNREADABLE
}
