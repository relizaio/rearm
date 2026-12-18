/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A value ReARM applied to the SBOM, or its source, that differs from the baseline version's value snapshot (FDAW-21
 * 3.5). Text fields carry neither value; the field {@code component} means the key's values are new ({@code after}
 * {@code applied}) or gone ({@code before} {@code applied}). Values are cut at 512 characters.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffValueChange(String key, String field, String before, String after) implements Serializable {}
