/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One VDR finding of a draft diff, a vulnerability id and the component it affects (FDAW-30 3.6, FDAW-105 3.5).
 * {@code affectedRef} is the component as the documents name it: its purl, else its name with group and
 * version, else the reference itself (of a BOM-Link, the part after its serial and version); null when the
 * vulnerability names no component.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiffFinding(String vulnerabilityId, String affectedRef) implements Serializable {}
