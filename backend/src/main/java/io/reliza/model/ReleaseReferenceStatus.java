/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * Whether a release reference still counts (TPF-306). An archived link stays as a row with its history; it is
 * outside the two unique indexes of live links. Bound by name to the schema enum of the same name.
 */
public enum ReleaseReferenceStatus {
	ACTIVE,
	ARCHIVED
}
