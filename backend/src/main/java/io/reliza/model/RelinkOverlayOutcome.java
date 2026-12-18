/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What a canonical re-link did with the MANUAL COMPONENT overlay for one (old row, new row) pair (FDAW-266 3.1
 * item 3, built as FDAW-275), stored on {@link SbomComponentRelink}. Written only by the server.
 */
public enum RelinkOverlayOutcome {
	COPIED,
	TARGET_HAD_MANUAL,
	NONE
}
