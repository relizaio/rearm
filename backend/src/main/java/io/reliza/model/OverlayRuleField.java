/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What an overlay rule sets (FDAW-20 3.3); fixed at create. Stored by name, so the order is free. SUPPLIER and
 * CLASSIFICATION (3.8) write the overlay RULE row; SUPPORT (3.9) writes the component's support row only, never
 * the overlay row.
 */
public enum OverlayRuleField {
	SUPPLIER, CLASSIFICATION, SUPPORT
}
