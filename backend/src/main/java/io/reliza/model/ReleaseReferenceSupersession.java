/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * Whether a live DESCRIBES link has been superseded, for the release in question (TPF-352, design 3.4): in the read
 * of a release's own links the release asked for, elsewhere the release the link is served with. Display only: the
 * mark never changes a link's state and nothing acts on it. It is not the open-ended range of TPF-306
 * ({@link ReleaseReferenceRangeExtent#STANDING}).
 */
public enum ReleaseReferenceSupersession {
	CURRENT,
	SUPERSEDED,
	NOT_IN_EFFECT
}
