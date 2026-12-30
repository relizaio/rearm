/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The six counts of a build's diff a Final version keeps (FDAW-31 3.4, FDAW-372): components added, removed and
 * changed, support changes, findings added plus removed, and value changes. valuesChanged (FDAW-372) is null for a
 * version whose draft was built before ReARM counted them, or whose values were not compared.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record DiffSummary(int added, int removed, int changed, int supportChanged, int findingsChanged,
		Integer valuesChanged) implements Serializable {

	/** The five counts, without value changes. */
	public DiffSummary(int added, int removed, int changed, int supportChanged, int findingsChanged) {
		this(added, removed, changed, supportChanged, findingsChanged, null);
	}

	/** The counts of {@code diff}; null without one. */
	public static DiffSummary of(DraftDiff diff) {
		if (null == diff) return null;
		return new DiffSummary(diff.addedCount(), diff.removedCount(), diff.changedCount(), diff.supportChangedCount(),
				diff.findingsAddedCount() + diff.findingsRemovedCount(),
				Boolean.TRUE.equals(diff.valuesCompared()) ? diff.summaryValuesChangedCount() : null);
	}
}
