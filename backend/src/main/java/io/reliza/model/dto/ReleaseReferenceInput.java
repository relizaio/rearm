/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;

/**
 * The schema input {@code ReleaseReferenceInput} of {@code createReleaseReference} (TPF-306, design 3.8), read with
 * {@code InputConversion}. Exactly one of {@code sourceRelease} and {@code sourceBranch} (TPF-352, design 3.3);
 * {@code minLifecycle} only with {@code sourceBranch}. Exactly one of {@code targetRelease} and {@code targetRange};
 * {@code replaces} names a live link of the same source, type and target component to archive in the same
 * transaction.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReleaseReferenceInput(UUID sourceRelease, UUID sourceBranch, ReleaseReferenceMinLifecycle minLifecycle,
		ReleaseReferenceType type, UUID targetComponent, UUID targetRelease, String targetRange, String note,
		UUID replaces) {
}
