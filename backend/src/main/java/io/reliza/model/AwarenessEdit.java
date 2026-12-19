/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.UUID;

/**
 * FDAW-226 3.1: who changed an awareness date: the user's uuid and a snapshot of the user's name at that time (null
 * when blank). Set only on the history entry a person's change wrote, null on every other entry; written only by
 * {@code VulnAnalysisService.editAwareness}, never from a GraphQL input object. Holds no IP address.
 */
public record AwarenessEdit(UUID editedBy, String editedByName) {}
