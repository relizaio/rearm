/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.reliza.common.SafeRegex;
import io.reliza.common.SafeRegex.MatchResult;
import io.reliza.model.OrganizationData.IgnoreViolation;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationType;

/**
 * An org's ignoreViolation patterns applied to the violations of one Dependency-Track fetch.
 *
 * <p>Matched under the step budget (see {@link SafeRegex}): the patterns are org-admin input, the
 * purl comes from an uploaded SBOM, and this runs per violation per pattern on every sync, so one
 * {@code (.*a){20}} would hold the sync thread for minutes per violation. A pattern that does not
 * compile or runs out of budget ignores nothing -- fail closed, the violation is reported rather
 * than hidden. A pattern that does not compile is retired at once; one that runs out of budget on
 * more than {@link SafeRegex#MAX_TRIPS_PER_SWEEP} distinct purls is retired too; a retired pattern
 * is not tried again for the rest of the fetch, so a broken pattern costs a few budgets per sync,
 * not one per violation. A purl over {@link SafeRegex#MAX_INPUT_LENGTH} is matched by no pattern
 * and counts against none.
 *
 * <p>The outcome does not depend on the order Dependency-Track returns the violations in. A
 * pattern that retires ignores nothing for the whole fetch: whatever it ignored before it retired
 * is held back rather than dropped, and {@link #releaseRetired} gives it back after the last page
 * -- re-checked against the patterns still live, which may ignore it in its place. Without that,
 * an alternation that matches one purl cheaply and runs away on others hid that purl's violation
 * or not depending on whether it came before the trips, and the visible violation counts, which
 * rules read, changed from sync to sync.
 *
 * <p>The budget is per match; a pattern that stays just under it on every purl is never retired,
 * so on its own nothing bounds the sum. A caller that sweeps on a thread others wait for builds
 * the sweep with a total: the character reads of all its matches together, counted in the unit
 * of {@link SafeRegex#MATCH_STEP_BUDGET} by a counting view of each purl. Before a pattern is run
 * against a purl the total is compared; once the reads reach it the sweep is spent, runs no
 * further match, {@link #ignore} answers false for every purl and {@link #releaseRetired} gives
 * back everything it holds, whichever pattern ignored it, without checking it again. A spent
 * sweep thus ignores nothing at all, which keeps the outcome independent of the order of the
 * purls: an ignore list that fails never hides a violation, it can only show more. One sweep
 * reads less than its total plus one match budget. The constructor without a total counts the
 * reads and never compares them: the Dependency-Track fetch, which keeps its behaviour.
 *
 * @param <T> the violation as the caller reports it
 */
public final class ViolationIgnoreSweep<T> {

	private static final Logger log = LoggerFactory.getLogger(ViolationIgnoreSweep.class);

	/** One ignore pattern of one violation type: what a fetch counts trips of and retires. */
	record PatternKey(ViolationType violationType, String pattern) {}

	/** Why a purl was not matched at all; a report key apart from the match results. */
	private enum UnmatchedPurl { TOO_LONG }

	/** The report key of a spent total, apart from the match results and the purl reasons. */
	private enum SweepTotal { SPENT }

	private record Held<V>(String purl, ViolationType violationType, V violation) {}

	/** One pattern against one purl; the result does not depend on the violation type. */
	private record Evaluation(String pattern, String purl) {}

	private final IgnoreViolation ignoreViolation;
	private final UUID orgUuid;
	/**
	 * Distinct purls each pattern ran out of budget on. A set, not a count: a purl that comes back
	 * when {@link #releaseRetired} re-checks it must not count twice, or retirement would again
	 * depend on the order.
	 */
	private final Map<PatternKey, Set<String>> trippedOn = new HashMap<>();
	private final Set<PatternKey> retired = new LinkedHashSet<>();
	private final Map<PatternKey, List<Held<T>>> ignoredBy = new LinkedHashMap<>();
	/**
	 * Every pattern-against-purl result of the sweep, so each pair is matched once: a purl with
	 * several violations, and the re-checks in {@link #releaseRetired}, reuse it. Bounded by the
	 * distinct purls of one fetch times the patterns they were tried against.
	 */
	private final Map<Evaluation, MatchResult> evaluated = new HashMap<>();
	/** How many times a pattern was actually run against a purl, for tests. */
	private int matchRuns;
	/** The total of character reads of all the matches of this sweep; {@link Long#MAX_VALUE} for none. */
	private final long totalReadBudget;
	/** The character reads of all the matches run so far, as the counting view saw them. */
	private long reads;
	/** Set once the reads reached the total: from then on nothing is matched and nothing is ignored. */
	private boolean spent;

	/** A sweep without a total: the reads are counted and never compared (the Dependency-Track fetch). */
	ViolationIgnoreSweep(IgnoreViolation ignoreViolation, UUID orgUuid) {
		this(ignoreViolation, orgUuid, Long.MAX_VALUE);
	}

	/**
	 * A sweep with a total of {@code totalReadBudget} character reads over all its matches; see the
	 * class comment for what a spent total does.
	 */
	public ViolationIgnoreSweep(IgnoreViolation ignoreViolation, UUID orgUuid, long totalReadBudget) {
		this.ignoreViolation = ignoreViolation;
		this.orgUuid = orgUuid;
		this.totalReadBudget = totalReadBudget;
	}

	/**
	 * Whether to leave this violation out for now. A violation left out is held, not dropped:
	 * should the pattern that ignored it retire later in the fetch, {@link #releaseRetired} gives
	 * it back. Always false once the total is spent.
	 */
	public boolean ignore(String purl, ViolationType violationType, T violation) {
		if (spent) return false;
		PatternKey by = matchingPattern(purl, violationType);
		if (by == null) return false;
		ignoredBy.computeIfAbsent(by, k -> new ArrayList<>()).add(new Held<>(purl, violationType, violation));
		return true;
	}

	/**
	 * After the last page: the violations held back by patterns that have since retired and that
	 * no live pattern ignores either. Re-checking can retire further patterns, so this runs until
	 * nothing it holds belongs to a retired one. Once the total is spent, every violation the sweep
	 * still holds, without a check; a second call then returns nothing.
	 */
	public List<T> releaseRetired() {
		List<T> released = new ArrayList<>();
		boolean changed = !spent;
		while (changed) {
			changed = false;
			for (PatternKey key : List.copyOf(retired)) {
				List<Held<T>> held = ignoredBy.remove(key);
				if (held == null) continue;
				changed = true;
				for (Held<T> h : held) {
					if (!ignore(h.purl(), h.violationType(), h.violation())) released.add(h.violation());
				}
			}
		}
		if (spent) {
			// Spent before or during the re-checks: whatever is still held goes back, live pattern or not.
			for (List<Held<T>> held : ignoredBy.values()) {
				for (Held<T> h : held) released.add(h.violation());
			}
			ignoredBy.clear();
		}
		return released;
	}

	/** Whether the reads reached the total, so that this sweep ignores nothing. */
	public boolean totalSpent() {
		return spent;
	}

	/** The character reads of all the matches this sweep ran. */
	public long reads() {
		return reads;
	}

	/** Whether the pattern has been given up on for this fetch, for tests. */
	boolean isRetired(ViolationType violationType, String pattern) {
		return retired.contains(new PatternKey(violationType, pattern));
	}

	/** Number of pattern-against-purl matches actually run, for tests. */
	int matchRuns() {
		return matchRuns;
	}

	private MatchResult run(String pattern, String purl) {
		matchRuns++;
		return SafeRegex.matches(pattern, new CountingView(purl));
	}

	/**
	 * Whether the total is spent, checked before a pattern is run against a purl. The first time it
	 * is, the sweep is marked spent and says so, once an hour per organisation and violation type,
	 * with counts only: no pattern and no purl.
	 */
	private boolean spendCheck(ViolationType violationType) {
		if (spent) return true;
		if (reads < totalReadBudget) return false;
		spent = true;
		if (SafeRegex.shouldReport(ViolationIgnoreSweep.class, SweepTotal.SPENT, orgUuid, violationType)) {
			log.error("ignoreViolation patterns for {} violations (org {}) spent the read budget of one sweep ({} reads)"
					+ " after {} matches -- nothing is ignored in this sweep, every violation is reported; simplify the"
					+ " patterns (logged once an hour)", violationType, orgUuid, totalReadBudget, matchRuns);
		}
		return true;
	}

	/**
	 * A purl as the matcher reads it, counting each character read into {@link #reads}.
	 * {@link SafeRegex} reads its input only through its own budgeted wrapper, which calls this
	 * view's {@code charAt} once for each read it allows, so the count is the reads it budgets.
	 */
	private final class CountingView implements CharSequence {
		private final CharSequence delegate;

		CountingView(CharSequence delegate) {
			this.delegate = delegate;
		}

		@Override public int length() { return delegate.length(); }

		@Override public char charAt(int index) {
			reads++;
			return delegate.charAt(index);
		}

		@Override public CharSequence subSequence(int start, int end) {
			return new CountingView(delegate.subSequence(start, end));
		}

		@Override public String toString() { return delegate.toString(); }
	}

	/** The first live pattern for this violation's type that matches its purl, or null. */
	private PatternKey matchingPattern(String purl, ViolationType violationType) {
		if (ignoreViolation == null || purl == null) return null;
		List<String> patterns = null;
		if (violationType == ViolationType.LICENSE) {
			patterns = ignoreViolation.getLicenseViolationRegexIgnore();
		} else if (violationType == ViolationType.SECURITY) {
			patterns = ignoreViolation.getSecurityViolationRegexIgnore();
		} else if (violationType == ViolationType.OPERATIONAL) {
			patterns = ignoreViolation.getOperationalViolationRegexIgnore();
		}
		if (patterns == null || patterns.isEmpty()) return null;

		if (purl.length() > SafeRegex.MAX_INPUT_LENGTH) {
			// The purl, not the patterns: no pattern is matched against input this long.
			if (SafeRegex.shouldReport(ViolationIgnoreSweep.class, UnmatchedPurl.TOO_LONG, orgUuid, violationType)) {
				log.error("Purl of {} is too long to match the ignoreViolation patterns for {} violations (org {})"
						+ " -- over {} characters, so the violation is reported, not ignored (logged once an hour)",
						SafeRegex.describeInput(purl), violationType, orgUuid, SafeRegex.MAX_INPUT_LENGTH);
			}
			return null;
		}

		for (String pattern : patterns) {
			if (pattern == null) continue;
			PatternKey key = new PatternKey(violationType, pattern);
			if (retired.contains(key)) continue;
			Evaluation evaluation = new Evaluation(pattern, purl);
			MatchResult result = evaluated.get(evaluation);
			if (null == result) {
				// A result from the cache runs nothing; only a match to be run is held to the total.
				if (spendCheck(violationType)) return null;
				result = run(pattern, purl);
				evaluated.put(evaluation, result);
			}
			switch (result) {
				case MATCH -> {
					return key;
				}
				case NO_MATCH -> { }
				case INVALID_PATTERN -> {
					retired.add(key);
					// ERROR: the org asked for these violations to be hidden and they are not.
					if (SafeRegex.shouldReport(ViolationIgnoreSweep.class, MatchResult.INVALID_PATTERN, orgUuid,
							violationType, pattern)) {
						log.error("ignoreViolation pattern {} for {} violations (org {}) does not compile -- it"
								+ " ignores nothing; fix the pattern (logged once an hour per pattern)",
								SafeRegex.describeInput(pattern), violationType, orgUuid);
					}
				}
				case BUDGET_EXCEEDED -> {
					Set<String> tripped = trippedOn.computeIfAbsent(key, k -> new HashSet<>());
					tripped.add(purl);
					if (tripped.size() > SafeRegex.MAX_TRIPS_PER_SWEEP) retired.add(key);
					if (SafeRegex.shouldReport(ViolationIgnoreSweep.class, MatchResult.BUDGET_EXCEEDED, orgUuid,
							violationType, pattern)) {
						log.error("ignoreViolation pattern {} for {} violations (org {}) exceeded the match budget on"
								+ " purl of {} -- not ignored, so the violation is reported, and after more than {}"
								+ " such purls the pattern ignores nothing this sync; simplify the pattern"
								+ " (logged once an hour per pattern)", SafeRegex.describeInput(pattern),
								violationType, orgUuid, SafeRegex.describeInput(purl), SafeRegex.MAX_TRIPS_PER_SWEEP);
					}
				}
			}
		}
		return null;
	}
}
