/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.UUID;

/**
 * FDAW-227 3.6: who set or cleared a correction/CAPA reference: the user's uuid and a snapshot of the user's name at
 * that time (null when blank). Set only on the history entry a person's change of the reference wrote, null on every
 * other entry; written only by {@code VulnAnalysisService.editCorrectionReference}, never from a GraphQL input object.
 * Holds no IP address.
 */
public record CorrectionReferenceEdit(UUID editedBy, String editedByName) {}
