/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.UUID;

/**
 * The rule of a RULE gap group (FDAW-22 3.3 item 5): its current name (null when the uuid does not resolve in
 * the organisation), the version the group's rows were written at, and the rule's state now. currentVersion is the
 * rule's version now (null when the uuid does not resolve), which the OLDER_VERSION text names (3.7).
 */
public record SupportGapRuleRef(UUID uuid, String name, int version, SupportGapRuleState state, Integer currentVersion) {}
