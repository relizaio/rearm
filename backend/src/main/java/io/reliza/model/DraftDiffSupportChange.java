/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One support property of a component key that differs between the baseline and the pin (FDAW-30 3.6). The
 * values are cut at 512 characters; a justification change carries neither value (the pinned document holds
 * the text). A null side means the property is absent there.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffSupportChange(String key, String property, String before, String after)
		implements Serializable {}
