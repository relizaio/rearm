/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.util.UUID;

/**
 * The rule and version a RULE value came from (FDAW-20 3.3). On an overlay RULE row its field is an overlay
 * field (SUPPLIER today); the rule's name is the one it had when the pass wrote the row.
 */
public record OverlayRuleRef(OverlayRuleField field, UUID rule, int version, String name) implements Serializable {}
