/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A component added or removed between a draft build's baseline and its pin (FDAW-30 3.6): its version-less
 * identity, the name of the first node carrying it, and the version that came or went.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffComponent(String identity, String name, String version) implements Serializable {}
