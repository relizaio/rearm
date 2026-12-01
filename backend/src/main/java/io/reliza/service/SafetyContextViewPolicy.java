/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;

/**
 * The "most stringent" summary of a release view (SAFE-4 architecture 3.5.3, d4, d5, d18). Pure: no
 * Spring, no reads.
 */
public final class SafetyContextViewPolicy {

	private SafetyContextViewPolicy() {
	}

	/**
	 * One row of a release view: a level of the own view of {@code release} (the constituent it was
	 * resolved for). {@code release} is null on rows that were not resolved for a release (the
	 * component view).
	 */
	public record ViewRow(ReleaseData release, String componentName, AppliedLevel level) {

		/** True for a row whose record is ACTIVE: an exact winner or a carried row. */
		public boolean shown() {
			return level.record().getStatus() == RecordStatus.ACTIVE;
		}
	}

	/**
	 * The most stringent level of one scheme among the shown rows.
	 *
	 * @param level the label of the highest-ranked rows; null when no row of the scheme is ranked
	 * @param levelRank their rank; null when no row of the scheme is ranked
	 * @param releaseCount distinct constituent releases with a shown row at that rank
	 * @param recordCount distinct records among those rows (one record under several releases counts once)
	 * @param fromCarriedOnly every row at that rank is carried
	 * @param unrankedLevels the labels of the scheme's unranked rows, de-duplicated exactly, in
	 *        code-point order
	 */
	public record LevelSummary(String schemeKey, String level, Integer levelRank, int releaseCount, int recordCount,
			boolean fromCarriedOnly, List<String> unrankedLevels) {}

	/**
	 * Per scheme (sorted by {@code schemeKey} in code-point order): the highest rank among the shown
	 * rows with its label, release and record counts and whether it comes only from carried rows,
	 * and the unranked labels beside it. Rows that are not shown (superseded history) are ignored.
	 * Ranks are compared only within one scheme.
	 */
	public static List<LevelSummary> summarize(List<ViewRow> rows) {
		Map<String, List<ViewRow>> byScheme = new TreeMap<>();
		for (ViewRow row : rows) {
			if (!row.shown()) continue;
			String scheme = row.level().record().getSchemeKey();
			byScheme.computeIfAbsent(scheme == null ? "" : scheme, k -> new ArrayList<>()).add(row);
		}
		List<LevelSummary> out = new ArrayList<>();
		for (Map.Entry<String, List<ViewRow>> e : byScheme.entrySet()) {
			out.add(summarizeScheme(e.getKey(), e.getValue()));
		}
		return out;
	}

	private static LevelSummary summarizeScheme(String schemeKey, List<ViewRow> rows) {
		Integer top = null;
		Set<String> unranked = new TreeSet<>();
		for (ViewRow row : rows) {
			SafetyContextRecordData r = row.level().record();
			Integer rank = r.getLevelRank();
			if (rank == null) {
				String label = SafetyContextTrustPolicy.label(r.getLevelNormalized(), r.getLevelRaw());
				if (label != null) unranked.add(label);
			} else if (top == null || rank > top) {
				top = rank;
			}
		}
		if (top == null) {
			return new LevelSummary(schemeKey, null, null, 0, 0, false, List.copyOf(unranked));
		}
		String label = null;
		Set<UUID> releases = new HashSet<>();
		Set<UUID> records = new HashSet<>();
		boolean carriedOnly = true;
		for (ViewRow row : rows) {
			SafetyContextRecordData r = row.level().record();
			if (!top.equals(r.getLevelRank())) continue;
			if (label == null) label = SafetyContextTrustPolicy.label(r.getLevelNormalized(), r.getLevelRaw());
			if (row.release() != null) releases.add(row.release().getUuid());
			records.add(r.getUuid());
			if (!row.level().carried()) carriedOnly = false;
		}
		return new LevelSummary(schemeKey, label, top, releases.size(), records.size(), carriedOnly,
			List.copyOf(unranked));
	}
}
