/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The head whose send superseded a version of another head (FDAW-10 3.1): the replacing head, its release, that
 * release's version string as snapshotted at the act, and the version sent. Stored whole on the superseded head and
 * its SUPERSEDED act; the wire type {@code SubmissionReplacedBy} serves only {@code releaseVersion} and {@code version},
 * so the two uuids reach no reader (security F-16). A later reader that serves them gates them on READ of the
 * replacing release.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReplacedBy(UUID submission, UUID release, String releaseVersion, int version) implements Serializable {}
