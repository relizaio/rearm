/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The submission version a draft build was diffed against (FDAW-30 3.6): its head and version number. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffBaseline(UUID submission, int version) implements Serializable {}
