/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * FDAW-227 3.1: which finding lines are uncontrolled risks. A line is one when the record that answers for it and
 * that record's entry at the cut-off are not null, the line's effective state is EXPLOITABLE and the entry's residual
 * risk conclusion is NOT_ACCEPTABLE. Shared by readiness row 21 and the import guard (3.8). Pure: no Spring, no
 * database, no clock.
 */
public final class UncontrolledRisks {

	private UncontrolledRisks() {}

	/** One uncontrolled risk: the line, and its awareness at the line's entry (empty when none can be read). */
	public record Line(ResolvedFinding finding, Optional<Awareness.Value> awareness, boolean awarenessDerived) {}

	/** 3.1: the predicate; false for a null line. */
	public static boolean isUncontrolled(ResolvedFinding f) {
		return null != f && null != f.record() && null != f.entry()
				&& AnalysisState.EXPLOITABLE == f.effectiveState()
				&& ResidualRiskAcceptability.NOT_ACCEPTABLE == f.entry().getResidualRiskAcceptability();
	}

	/**
	 * 3.8: the record form of 3.1 at now, read on the record's mirror (which its latest entry carries): EXPLOITABLE
	 * with the residual risk conclusion NOT_ACCEPTABLE; false for null.
	 */
	public static boolean isUncontrolledRecord(VulnAnalysisData r) {
		return null != r && AnalysisState.EXPLOITABLE == r.getAnalysisState()
				&& ResidualRiskAcceptability.NOT_ACCEPTABLE == r.getResidualRiskAcceptability();
	}

	/**
	 * 3.8 (FDAW-250 round 1, T-2): the residual risk conclusion that the record an import writes at ({@code scope},
	 * {@code scopeUuid}) would carry: the conclusion of the first row of {@code keyRows} of {@code org} at that slot
	 * (an import keeps a stored conclusion and creates a new record without one). Null when there is no such row, and
	 * when {@code org}, {@code scope}, {@code scopeUuid} or {@code keyRows} is null.
	 */
	public static ResidualRiskAcceptability conclusionAt(UUID org, AnalysisScope scope, UUID scopeUuid,
			List<VulnAnalysisData> keyRows) {
		if (null == org || null == scope || null == scopeUuid || null == keyRows) return null;
		for (VulnAnalysisData r : keyRows) {
			if (null != r && org.equals(r.getOrg()) && scope == r.getScope() && scopeUuid.equals(r.getScopeUuid())) {
				return r.getResidualRiskAcceptability();
			}
		}
		return null;
	}

	/**
	 * 3.8 step 6b's gate (round 5; FDAW-250 round 1, T-2): true exactly when {@code scope} is RELEASE, BRANCH or
	 * COMPONENT, {@code scopeUuid} and {@code org} are not null, the written record would not itself be an
	 * uncontrolled risk (not: {@code state} EXPLOITABLE and {@link #conclusionAt} NOT_ACCEPTABLE; a null state counts
	 * as not EXPLOITABLE), and {@code keyRows} (null reads as empty) holds a row of {@code org} that
	 * {@link #isUncontrolledRecord} holds for and that is not at ({@code scope}, {@code scopeUuid}).
	 */
	public static boolean uncontrolledElsewhere(UUID org, AnalysisScope scope, UUID scopeUuid, AnalysisState state,
			List<VulnAnalysisData> keyRows) {
		if (AnalysisScope.RELEASE != scope && AnalysisScope.BRANCH != scope && AnalysisScope.COMPONENT != scope) {
			return false;
		}
		if (null == scopeUuid || null == org || null == keyRows) return false;
		if (AnalysisState.EXPLOITABLE == state
				&& ResidualRiskAcceptability.NOT_ACCEPTABLE == conclusionAt(org, scope, scopeUuid, keyRows)) {
			return false;
		}
		for (VulnAnalysisData r : keyRows) {
			if (null == r || !org.equals(r.getOrg()) || !isUncontrolledRecord(r)) continue;
			if (scope == r.getScope() && scopeUuid.equals(r.getScopeUuid())) continue;
			return true;
		}
		return false;
	}

	/** The uncontrolled lines of {@code findings}, in their order; throws NullPointerException on a null list. */
	public static List<Line> of(List<ResolvedFinding> findings) {
		Objects.requireNonNull(findings, "findings");
		List<Line> lines = new ArrayList<>();
		for (ResolvedFinding f : findings) {
			if (!isUncontrolled(f)) continue;
			Optional<Awareness.View> view = Awareness.asOf(f.record().getAnalysisHistory(), f.entry());
			lines.add(new Line(f, view.map(Awareness.View::current), view.map(Awareness.View::derived).orElse(false)));
		}
		return List.copyOf(lines);
	}
}
