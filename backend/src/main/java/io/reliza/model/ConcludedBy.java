/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.UUID;

/**
 * FDAW-220: the person who recorded or confirmed a residual risk conclusion: the user's uuid and a snapshot of the
 * user's name at that time (null when blank). Written only by {@code VulnAnalysisData.addAnalysisHistoryEntry}, never
 * from a GraphQL input. Holds no IP address.
 */
public record ConcludedBy(UUID user, String name) {}
