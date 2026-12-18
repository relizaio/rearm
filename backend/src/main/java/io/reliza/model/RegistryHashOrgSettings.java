/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * An organization's package registry hash setting (FDAW-168 3.7), stored in {@code OrganizationData.Settings}
 * as {@code registryHashes}: whether its hashless components are looked up, and the skip patterns (case-insensitive
 * substrings of a purl, the semantics of BEAR's skip pattern) whose purls are never sent to a registry. Both boxed:
 * absent reads as off with no patterns. Written only by {@code setRegistryHashSettings} (organization ADMIN).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RegistryHashOrgSettings(Boolean enabled, List<String> skipPatterns) implements Serializable {

	public RegistryHashOrgSettings {
		skipPatterns = null == skipPatterns ? null : List.copyOf(skipPatterns);
	}

	/** Unset and off are the same answer. */
	@JsonIgnore
	public boolean isOn() {
		return Boolean.TRUE.equals(enabled);
	}

	/** The patterns, never null. */
	@JsonIgnore
	public List<String> patternsOrEmpty() {
		return null == skipPatterns ? List.of() : skipPatterns;
	}
}
