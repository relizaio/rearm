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
 * lists are then empty. {@code valuesChanged} (FDAW-21 3.5) lists the values ReARM applied to the SBOM that differ
 * from the baseline version's value snapshot; {@code valuesCompared} is false when either side has no snapshot, when
 * this version of ReARM does not read the baseline's, or when the build is marked {@code classificationUnavailable}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftDiff(DraftDiffBaseline baseline, List<DraftDiffComponent> added, int addedCount,
		List<DraftDiffComponent> removed, int removedCount, List<DraftDiffVersionChange> changed, int changedCount,
		List<DraftDiffSupportChange> supportChanged, int supportChangedCount, boolean findingsCompared,
		List<DraftDiffFinding> findingsAdded, int findingsAddedCount, List<DraftDiffFinding> findingsRemoved,
		int findingsRemovedCount, Boolean valuesCompared, List<DraftDiffValueChange> valuesChanged,
		Integer valuesChangedCount, Integer summaryValuesChangedCount) implements Serializable {

	/**
	 * A record stored before FDAW-21 reads as values not compared: false, an empty list (never null) and 0. The three
	 * are boxed so a stored record without them reads at all (the record mapper refuses a missing primitive).
	 * {@code summaryValuesChangedCount} (FDAW-372) is the value changes a Final version keeps (see
	 * OverlaySnapshotDiff#SUMMARY_FIELDS); null when values were not compared or the build was made before ReARM counted
	 * them.
	 */
	public DraftDiff {
		valuesCompared = Boolean.TRUE.equals(valuesCompared);
		valuesChanged = null == valuesChanged ? List.of() : valuesChanged;
		valuesChangedCount = null == valuesChangedCount ? 0 : valuesChangedCount;
		summaryValuesChangedCount = Boolean.TRUE.equals(valuesCompared) ? summaryValuesChangedCount : null;
	}

	/** The form before FDAW-21: values not compared. */
	public DraftDiff(DraftDiffBaseline baseline, List<DraftDiffComponent> added, int addedCount,
			List<DraftDiffComponent> removed, int removedCount, List<DraftDiffVersionChange> changed, int changedCount,
			List<DraftDiffSupportChange> supportChanged, int supportChangedCount, boolean findingsCompared,
			List<DraftDiffFinding> findingsAdded, int findingsAddedCount, List<DraftDiffFinding> findingsRemoved,
			int findingsRemovedCount) {
		this(baseline, added, addedCount, removed, removedCount, changed, changedCount, supportChanged,
				supportChangedCount, findingsCompared, findingsAdded, findingsAddedCount, findingsRemoved,
				findingsRemovedCount, false, List.of(), 0, null);
	}

	/** This diff with the value comparison of FDAW-21 3.5. */
	public DraftDiff withValues(boolean compared, List<DraftDiffValueChange> changes, int count, Integer summaryCount) {
		return new DraftDiff(baseline, added, addedCount, removed, removedCount, changed, changedCount, supportChanged,
				supportChangedCount, findingsCompared, findingsAdded, findingsAddedCount, findingsRemoved,
				findingsRemovedCount, compared, changes, count, summaryCount);
	}
}
