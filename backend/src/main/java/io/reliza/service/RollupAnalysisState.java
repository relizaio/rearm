/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;

/**
 * TPF-209: the state of a finding row merged from several nested releases when no analysis applies to
 * the release being computed (the product rollup rule).
 *
 * <p>Voters decide the row: each casts one state, and untriaged (null) is a state like the others. One
 * total order, the highest wins:
 *
 * <pre>
 *   EXPLOITABLE &gt; IN_TRIAGE &gt; untriaged &gt; RESOLVED &gt; NOT_AFFECTED &gt; FALSE_POSITIVE
 * </pre>
 *
 * The first three contribute the finding (it is open and counted), the last three do not
 * ({@link AnalysisState#isSuppressing()}). A row is therefore open as soon as one voter contributes,
 * and stays, suppressed, when every voter suppresses.
 *
 * <p>Who votes, for one row and a set of voter releases (the direct children of the release, or the
 * releases a day list stamped and merged): a source whose {@code release} is in the set votes its
 * stamped state; a source with {@code release == null} (an artifact of the release being computed)
 * votes untriaged, whatever its own state field says; any other source does not vote. The rule applies
 * only when at least one source names a release of the set; otherwise {@link #ofVoters} is empty and
 * the caller keeps its own path.
 *
 * <p>Nothing here depends on the order in which the sources are iterated: the sources of a stored row
 * read back from JSONB are a HashSet.
 */
public final class RollupAnalysisState {

	private RollupAnalysisState() {}

	/** The state and date a row takes under the rule. A null state is untriaged. */
	public record Outcome(AnalysisState state, ZonedDateTime date) {}

	/**
	 * The single ranking of the analysis states, untriaged (null) included. Higher wins. Callers compare
	 * states through {@link #higher}; the numbers have no meaning outside this method.
	 */
	public static int rank(AnalysisState state) {
		return switch (state) {
			case EXPLOITABLE -> 5;
			case IN_TRIAGE -> 4;
			case null -> 3;
			case RESOLVED -> 2;
			case NOT_AFFECTED -> 1;
			case FALSE_POSITIVE -> 0;
		};
	}

	/** The higher of two states by {@link #rank}; null is a value (untriaged), not an absence. On a tie, {@code a}. */
	public static AnalysisState higher(AnalysisState a, AnalysisState b) {
		return rank(b) > rank(a) ? b : a;
	}

	/**
	 * The rule over the sources of one row. Empty when no source names a release of
	 * {@code voterReleases} (also for null or empty inputs). Otherwise the highest state among the
	 * voters, and as date the latest {@code analysisDate} (by {@link ZonedDateTime#compareTo}) among the
	 * voters whose state equals that result, voters without a date ignored; the date is null when the
	 * result is untriaged or no such voter has a date.
	 */
	public static Optional<Outcome> ofVoters(Set<FindingSourceDto> sources, Set<UUID> voterReleases) {
		if (null == sources || sources.isEmpty() || null == voterReleases || voterReleases.isEmpty()) {
			return Optional.empty();
		}
		boolean anyStamped = false;
		boolean anyVote = false;
		AnalysisState result = null;
		for (FindingSourceDto source : sources) {
			if (null == source) continue;
			boolean stamped = isStampedVoter(source, voterReleases);
			if (!stamped && null != source.release()) continue;
			anyStamped |= stamped;
			AnalysisState vote = stamped ? source.analysisState() : null;
			result = anyVote ? higher(result, vote) : vote;
			anyVote = true;
		}
		if (!anyStamped) {
			return Optional.empty();
		}
		return Optional.of(new Outcome(result, dateOf(sources, voterReleases, result)));
	}

	private static boolean isStampedVoter(FindingSourceDto source, Set<UUID> voterReleases) {
		return null != source.release() && voterReleases.contains(source.release());
	}

	/** The latest date among the stamped voters carrying {@code state}; an own artifact source votes untriaged and has no date here. */
	private static ZonedDateTime dateOf(Set<FindingSourceDto> sources, Set<UUID> voterReleases, AnalysisState state) {
		if (null == state) {
			return null;
		}
		ZonedDateTime latest = null;
		for (FindingSourceDto source : sources) {
			if (null == source || !isStampedVoter(source, voterReleases)) continue;
			if (state != source.analysisState() || null == source.analysisDate()) continue;
			if (null == latest || source.analysisDate().compareTo(latest) > 0) {
				latest = source.analysisDate();
			}
		}
		return latest;
	}
}
