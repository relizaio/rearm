/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/** How the scope of a live release reference was evaluated on read (TPF-306). */
public enum ReleaseReferenceScopeState {
	/** Every release of the target component was tested. */
	RESOLVED,
	/** The target component has more releases than are tested; only its newest ones were. */
	PARTIAL,
	/** The range is written for another version scheme than the target component has now; it reaches nothing. */
	SCHEME_CHANGED,
	/** The stored range can no longer be read; it reaches nothing. */
	UNREADABLE
}
