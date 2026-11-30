/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A component whose one version on each side differs (FDAW-30 3.6): its identity, name and both versions. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffVersionChange(String identity, String name, String fromVersion, String toVersion)
		implements Serializable {}
