/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.EnumSet;
import java.util.List;

/**
 * What "assessed" means (FDAW-17 / FDAW-73 3.4): one pure predicate the documents and the readiness rows both
 * call. A finding is completely assessed when its list of gaps is empty.
 * <p>
 * The requirements are the rows of AssessmentRequirements; the rearm UI imports them as
 * ui/src/constants/assessmentRequirements.json, a byte copy of the file AssessmentRequirementsTest pins. Add a gap as a
 * row there, regenerate the pin, copy it to the UI.
 */
public final class AssessmentCompleteness {

	private AssessmentCompleteness() {}

	/**
	 * The gaps of one state and entry, in enum order; empty = complete. {@code kev} adds the KEV requirement:
	 * a written explanation whatever the state.
	 */
	public static List<AssessmentGap> gapsOf(AnalysisState effectiveState, VulnAnalysisData.AnalysisHistory entry,
			boolean kev) {
		return AssessmentRequirements.gapsOf(AssessmentRequirements.ROWS, effectiveState, entry, kev);
	}

	/**
	 * The gaps of one state and entry judged over the record's history: {@link #gapsOf(AnalysisState,
	 * VulnAnalysisData.AnalysisHistory, boolean)}, plus {@link AssessmentGap#CONCLUSION_NOT_RECONFIRMED} when
	 * {@code history} is not null, the effective state is exploitable and the entry's conclusion was recorded before
	 * the finding last became exploitable ({@link ConclusionStamps#notReconfirmed}, FDAW-220). Use this overload, not
	 * the three-argument one, wherever a record's history is at hand: the re-confirm gap is decided over the history.
	 * {@code entry} is the entry the line reads, an element of {@code history} (found by identity).
	 */
	public static List<AssessmentGap> gapsOf(AnalysisState effectiveState,
			List<VulnAnalysisData.AnalysisHistory> history, VulnAnalysisData.AnalysisHistory entry, boolean kev) {
		List<AssessmentGap> base = gapsOf(effectiveState, entry, kev);
		if (null == history || AnalysisState.EXPLOITABLE != effectiveState
				|| !ConclusionStamps.notReconfirmed(history, entry)) {
			return base;
		}
		EnumSet<AssessmentGap> gaps = EnumSet.noneOf(AssessmentGap.class);
		gaps.addAll(base);
		gaps.add(AssessmentGap.CONCLUSION_NOT_RECONFIRMED);
		return List.copyOf(gaps);
	}

	/**
	 * The gaps of one resolved line: [NO_PACKAGE_IDENTIFIER] alone when the line is not
	 * {@link ResolvedFinding#identified()}, else {@link #gapsOf(AnalysisState, List,
	 * VulnAnalysisData.AnalysisHistory, boolean)} of its effective state, its record's history (null without a
	 * record) and its entry. The three-argument overload (state and entry only, which the dialogs mirror) never has
	 * the re-confirm gap.
	 */
	public static List<AssessmentGap> gapsOf(ResolvedFinding line, boolean kev) {
		if (!line.identified()) return List.of(AssessmentGap.NO_PACKAGE_IDENTIFIER);
		return gapsOf(line.effectiveState(), null == line.record() ? null : line.record().getAnalysisHistory(),
				line.entry(), kev);
	}
}
