/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * What a draft build changes against its baseline (FDAW-9 3.5 step 8, FDAW-30 3.6): components added, removed
 * and version-changed by version-less identity, support property deltas per component key, and VDR findings
 * added and removed. A finding is a vulnerability id and the component it affects (FDAW-105): the component's
 * purl, else its name with group and version, else the reference itself (of a BOM-Link, the part after its
 * serial and version), or null when the vulnerability names no component. Each list is capped (500 rows) with
 * its full count beside it. {@code findingsCompared} is false when either side has no VDR part; both finding
 * lists are then empty.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiff(DraftDiffBaseline baseline, List<DraftDiffComponent> added, int addedCount,
		List<DraftDiffComponent> removed, int removedCount, List<DraftDiffVersionChange> changed, int changedCount,
		List<DraftDiffSupportChange> supportChanged, int supportChangedCount, boolean findingsCompared,
		List<DraftDiffFinding> findingsAdded, int findingsAddedCount, List<DraftDiffFinding> findingsRemoved,
		int findingsRemovedCount) implements Serializable {}
