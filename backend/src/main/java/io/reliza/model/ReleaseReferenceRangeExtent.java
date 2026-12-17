/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The extent of a readable range link (TPF-306): STANDING has no upper bound (or is the wildcard), so every later
 * release above its start joins it by itself.
 */
public enum ReleaseReferenceRangeExtent {
	BOUNDED,
	STANDING
}
