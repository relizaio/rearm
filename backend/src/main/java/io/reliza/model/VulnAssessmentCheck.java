/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.reliza.service.kev.KevCatalogStateService.KevCatalogState;

/**
 * The pure evaluator of the three readiness rows of FDAW-17 (FDAW-73 3.8): it sorts the lines of one assessment
 * reading into the unassessed, the KEV unassessed and the KEV lines assessed as exploitable, and says whether the
 * organization's KEV catalog can flag anything. The unit is the line (FDAW-73 3.3 rule 1): a finding split into
 * state groups counts once per group. Each list keeps the order of the list handed in.
 */
public final class VulnAssessmentCheck {

	private VulnAssessmentCheck() {}

	/** One line: its id and purl, the line's state group, its effective state, its live KEV answer and its gaps. */
	public record Item(String vulnId, String purl, AnalysisState groupState, AnalysisState state,
			boolean knownExploited, List<AssessmentGap> gaps) {}

	/**
	 * The lines counted ({@code findings}), the KEV lines among them, and the three lists: lines whose assessment
	 * has gaps; KEV lines whose assessment has gaps with the KEV requirement; KEV lines assessed as exploitable
	 * whose assessment is complete with that requirement.
	 */
	public record Result(int findings, int kevFindings, List<Item> unassessed, List<Item> kevUnassessed,
			List<Item> kevAffecting) {}

	/** Whether the organization's KEV catalog can flag anything (FDAW-73 3.8, F-2). */
	public enum KevCatalogUse {
		USABLE, NOT_ENABLED, NEVER_SYNCED
	}

	/** Throws on a null list: a reading without findings is not evaluated (the rule's row is then an ERROR). */
	public static Result evaluate(List<ResolvedFinding> resolved) {
		List<Item> unassessed = new ArrayList<>();
		List<Item> kevUnassessed = new ArrayList<>();
		List<Item> kevAffecting = new ArrayList<>();
		int kevFindings = 0;
		for (ResolvedFinding line : resolved) {
			boolean kev = line.knownExploited();
			List<AssessmentGap> gaps = AssessmentCompleteness.gapsOf(line, false);
			if (!gaps.isEmpty()) unassessed.add(itemOf(line, gaps));
			if (kev) {
				kevFindings++;
				List<AssessmentGap> kevGaps = AssessmentCompleteness.gapsOf(line, true);
				if (!kevGaps.isEmpty()) kevUnassessed.add(itemOf(line, kevGaps));
				else if (AnalysisState.EXPLOITABLE == line.effectiveState()) kevAffecting.add(itemOf(line, kevGaps));
			}
		}
		return new Result(resolved.size(), kevFindings, List.copyOf(unassessed), List.copyOf(kevUnassessed),
				List.copyOf(kevAffecting));
	}

	/** {@code NOT_ENABLED} for no state, {@code NEVER_SYNCED} for a state without a sync time, else USABLE. */
	public static KevCatalogUse catalogUse(Optional<KevCatalogState> state) {
		if (state.isEmpty()) return KevCatalogUse.NOT_ENABLED;
		if (null == state.get().syncedAt()) return KevCatalogUse.NEVER_SYNCED;
		return KevCatalogUse.USABLE;
	}

	private static Item itemOf(ResolvedFinding line, List<AssessmentGap> gaps) {
		return new Item(line.finding().vulnId(), line.finding().purl(), line.groupState(), line.effectiveState(),
				line.knownExploited(), gaps);
	}
}
