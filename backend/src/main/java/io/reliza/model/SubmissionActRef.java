/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The last act on a submission head (FDAW-31 3.5a): its kind, when, and the actor's name; null on a head stored before. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SubmissionActRef(SubmissionActKind kind, ZonedDateTime actedAt, String actorName) implements Serializable {}
