/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The five counts of a build's diff a Final version keeps (FDAW-31 3.4): components added, removed and
 * changed, support changes, and findings added plus removed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DiffSummary(int added, int removed, int changed, int supportChanged, int findingsChanged)
		implements Serializable {

	/** The counts of {@code diff}; null without one. */
	public static DiffSummary of(DraftDiff diff) {
		if (null == diff) return null;
		return new DiffSummary(diff.addedCount(), diff.removedCount(), diff.changedCount(), diff.supportChangedCount(),
				diff.findingsAddedCount() + diff.findingsRemovedCount());
	}
}
