/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Per-canonical-artifact flow control, persisted in
 * {@code artifact_canonical_map.flow_control}. The artifact-level counterpart
 * to {@link FlowControl} on releases, and deliberately the same shape: a jsonb
 * object so later per-artifact queue state can be added as fields without a
 * migration.
 *
 * <p>{@code canonicalFormVersion} records the canonical-purl form this
 * artifact's component mappings have been verified against. Absent (null) means
 * never verified and is treated as 0, so every pre-existing row is picked up by
 * the sweep exactly once. See
 * {@code SbomComponentService.sweepStaleCanonicalQualifiers}.
 *
 * <p>{@code canonicalFormSkipUntil} (ISO-8601 UTC instant) and {@code canonicalFormFailureCount}
 * space the retries of a canonical whose verification failed: it is retried with backoff, like
 * {@code sbomReconcileSkipUntil} / {@code sbomReconcileFailureCount} on releases. Written by
 * {@code ArtifactCanonicalMapRepository.recordCanonicalFormFailure}, removed once the canonical is
 * verified or the artifact moves to another canonical.
 *
 * <p>{@code fanOutAt} (TPF-114): absent means the canonical has never been fanned
 * out, so the never-stamped candidate query takes it. The value is the bucket-state
 * instant the canonical was last processed against (the newest INGESTED-bucket
 * update the pass saw, an ISO-8601 UTC instant), not a wall-clock pass time; the
 * change-driven query compares it with bucket dates. Written in place by
 * {@code ArtifactCanonicalMapRepository.stampFanOutPass}, removed by the two
 * {@code requeueFanOutFor*} methods.
 *
 * <p>{@code fanOutRequeuedAt} (TPF-114): the database instant of the last requeue
 * (ISO-8601 UTC), read only by the stamp's precondition, so a pass that started
 * before a requeue cannot stamp over it.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CanonicalMapFlowControl(
		Integer canonicalFormVersion,
		String fanOutAt,
		String fanOutRequeuedAt,
		String canonicalFormSkipUntil,
		Integer canonicalFormFailureCount) implements Serializable {
}
