/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * What a release reference says (TPF-306): the source release DESCRIBES the target, or was DERIVED_FROM it.
 * Bound by name to the schema enum of the same name.
 */
public enum ReleaseReferenceType {
	/** The source release is a document that describes the target (a pinned release or a range of releases). */
	DESCRIBES,
	/** The source release was derived from the target release (a pin only). */
	DERIVED_FROM
}
