/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** How a release reference names its target (TPF-306): one release, or a vers range over the target component. */
public enum ReleaseReferenceTargetMode {
	PIN,
	RANGE
}
