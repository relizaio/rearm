/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * Where an overlay row came from (FDAW-15 3.2, FDAW-20 3.3). Stored by name, so every value is forward-only:
 * a build without {@code RULE} cannot load a row a rule pass wrote.
 */
public enum OverlayProvenance {
	/** A person's write through the overlay verbs. */
	MANUAL,
	/** The rule pass's write (SbomOverlayRuleService.applyToKeys); a manual value outranks it field by field. */
	RULE
}
