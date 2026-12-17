/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * Where a release reference starts (TPF-352): at one release, or at a branch or feature set, in which case the link
 * stands for the newest release of that branch that has reached the link's {@link ReleaseReferenceMinLifecycle}.
 */
public enum ReleaseReferenceSourceKind {
	RELEASE,
	BRANCH
}
