/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import io.reliza.common.CommonVariables.ProgrammaticType;

/**
 * FDAW-220: who recorded a residual risk conclusion and when (the stamp), stored on each history entry since FDAW-220
 * and derived from the history for a record written before; and the re-confirm rule (panel 3 T1c): an exploitable
 * finding whose conclusion was recorded before the finding last became exploitable. Pure.
 */
public final class ConclusionStamps {

	/** Six fraction digits, UTC, truncated: RFC 3339, read back by {@link Instant#parse}. */
	private static final DateTimeFormatter AT = DateTimeFormatter
			.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

	private ConclusionStamps() {}

	/**
	 * The stamp of one entry: stored, or derived from the history for a record written before FDAW-220. {@code source}
	 * is the entry whose write set the stamp (stored), or the run's first entry (derived); null when no entry of the
	 * history matches a stored stamp.
	 */
	public record Stamp(ConcludedBy by, String at, boolean derived, VulnAnalysisData.AnalysisHistory source) {}

	/** {@code at} in UTC with exactly six fraction digits and {@code Z}, truncated to the microsecond; null stays null. */
	public static String format(ZonedDateTime at) {
		if (null == at) return null;
		return AT.format(at.toInstant().truncatedTo(ChronoUnit.MICROS));
	}

	/**
	 * The person of a write: the actor when set, else {@code lastUpdatedBy} of a MANUAL write; the name is not read
	 * here (null). Null when {@code wu} is null or the write has no person (an API key or automation without an actor).
	 */
	public static ConcludedBy personOf(WhoUpdated wu) {
		if (null == wu) return null;
		UUID p = null != wu.getActor() ? wu.getActor()
				: ProgrammaticType.MANUAL == wu.getCreatedType() ? wu.getLastUpdatedBy() : null;
		return null == p ? null : new ConcludedBy(p, null);
	}

	/**
	 * Who concluded, as a kind (F-2): {@code USER} when the stamp has a user; else {@code UNKNOWN} without a stamping
	 * entry; else the categories of the summary's analyst cell for the stamping entry's {@code whoUpdated}.
	 */
	public static ConcluderKind kindOf(Stamp stamp) {
		if (null != stamp.by() && null != stamp.by().user()) return ConcluderKind.USER;
		if (null == stamp.source()) return ConcluderKind.UNKNOWN;
		WhoUpdated wu = stamp.source().getWhoUpdated();
		if (null == wu) return ConcluderKind.AUTOMATED;
		if (null != wu.getActor()) return ConcluderKind.USER;
		if (ProgrammaticType.MANUAL == wu.getCreatedType()) {
			return null == wu.getLastUpdatedBy() ? ConcluderKind.UNKNOWN : ConcluderKind.USER;
		}
		if (ProgrammaticType.API == wu.getCreatedType()) return ConcluderKind.API_KEY;
		return ConcluderKind.AUTOMATED;
	}

	/**
	 * The stamp of {@code entry} as the history stood at it (entries after it are not read); empty when the entry holds
	 * no acceptability, or a derived stamp's first entry has no date. An entry that is not in {@code history} (by
	 * identity) is judged as a history of itself alone.
	 */
	public static Optional<Stamp> stampOf(List<VulnAnalysisData.AnalysisHistory> history,
			VulnAnalysisData.AnalysisHistory entry) {
		if (null == entry || null == entry.getResidualRiskAcceptability()) return Optional.empty();
		List<VulnAnalysisData.AnalysisHistory> h = viewOf(history, entry);
		int idx = indexOf(h, entry);
		if (null != entry.getConcludedAt()) {
			VulnAnalysisData.AnalysisHistory source = null;
			for (int j = idx; j >= 0; j--) {
				VulnAnalysisData.AnalysisHistory c = h.get(j);
				if (null != c && null != c.getCreatedDate() && entry.getConcludedAt().equals(format(c.getCreatedDate()))) {
					source = c;
					break;
				}
			}
			return Optional.of(new Stamp(entry.getConcludedBy(), entry.getConcludedAt(), false, source));
		}
		int k = idx;
		while (k > 0 && sameConclusion(h.get(k - 1), entry)) k--;
		VulnAnalysisData.AnalysisHistory first = h.get(k);
		if (null == first.getCreatedDate()) return Optional.empty();
		return Optional.of(new Stamp(personOf(first.getWhoUpdated()), format(first.getCreatedDate()), true, first));
	}

	/**
	 * T1c: the entry is exploitable, holds an acceptability, and its stamp was set before the latest transition into
	 * EXPLOITABLE (the start of the run of exploitable entries that ends at the entry). A stamp set by the transition
	 * entry itself counts as confirmed. Compares entry positions; only a stored stamp without a stamping entry is
	 * compared by time. Never true on a missing transition date.
	 */
	public static boolean notReconfirmed(List<VulnAnalysisData.AnalysisHistory> history,
			VulnAnalysisData.AnalysisHistory entry) {
		if (null == entry || AnalysisState.EXPLOITABLE != entry.getState()) return false;
		Optional<Stamp> stamp = stampOf(history, entry);
		if (stamp.isEmpty()) return false;
		List<VulnAnalysisData.AnalysisHistory> h = viewOf(history, entry);
		int idx = indexOf(h, entry);
		int t = idx;
		while (t > 0) {
			VulnAnalysisData.AnalysisHistory prev = h.get(t - 1);
			if (null == prev || (null != prev.getState() && AnalysisState.EXPLOITABLE != prev.getState())) break;
			t--;
		}
		ZonedDateTime transitionAt = h.get(t).getCreatedDate();
		if (null == transitionAt) return false;
		VulnAnalysisData.AnalysisHistory source = stamp.get().source();
		if (null != source) {
			int pos = -1;
			for (int j = idx; j >= 0; j--) {
				if (h.get(j) == source) {
					pos = j;
					break;
				}
			}
			return pos < t;
		}
		return Instant.parse(stamp.get().at()).isBefore(transitionAt.toInstant().truncatedTo(ChronoUnit.MICROS));
	}

	/** {@code history} when it holds {@code entry} by identity, else the entry alone. */
	private static List<VulnAnalysisData.AnalysisHistory> viewOf(List<VulnAnalysisData.AnalysisHistory> history,
			VulnAnalysisData.AnalysisHistory entry) {
		if (null != history && indexOf(history, entry) >= 0) return history;
		return List.of(entry);
	}

	/** The last position of {@code entry} in {@code history} by identity; -1 when absent. */
	private static int indexOf(List<VulnAnalysisData.AnalysisHistory> history, VulnAnalysisData.AnalysisHistory entry) {
		for (int i = history.size() - 1; i >= 0; i--) {
			if (history.get(i) == entry) return i;
		}
		return -1;
	}

	/**
	 * The same conclusion value (3.2 step 3): equal acceptability, equal rationale (null and blank equal, compared
	 * stripped) and equal effective update plan.
	 */
	static boolean sameConclusion(VulnAnalysisData.AnalysisHistory a, VulnAnalysisData.AnalysisHistory b) {
		if (null == a || null == b) return false;
		return a.getResidualRiskAcceptability() == b.getResidualRiskAcceptability()
				&& Objects.equals(strippedOrNull(a.getResidualRiskRationale()), strippedOrNull(b.getResidualRiskRationale()))
				&& PatchDisposition.effective(a.getResidualRiskAcceptability(), a.getPatchDisposition())
						== PatchDisposition.effective(b.getResidualRiskAcceptability(), b.getPatchDisposition());
	}

	private static String strippedOrNull(String s) {
		if (null == s) return null;
		String t = s.strip();
		return t.isEmpty() ? null : t;
	}
}
