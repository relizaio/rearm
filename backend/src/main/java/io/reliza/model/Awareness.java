/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * FDAW-226: the awareness date of a finding analysis, the day the organization became aware of the vulnerability
 * (the start of FDA's 30 and 60 days). Computed once by the server in the write that first makes the record
 * EXPLOITABLE, from the earliest evidence ReARM holds; changed by a person only with a reason (a new history entry);
 * derived on read for a record that was EXPLOITABLE before this task. Pure: no Spring, no database.
 */
public final class Awareness {

	/** The risk file reference's bound ({@link AssessmentFields#MAX_RISK_FILE_REFERENCE_LENGTH}). */
	public static final int MAX_REASON_LENGTH = AssessmentFields.MAX_RISK_FILE_REFERENCE_LENGTH;

	public static final String REASON_REQUIRED = "A reason is required to change the awareness date.";
	public static final String REASON_URL_CREDENTIAL = "awareness reason holds a URL credential";
	public static final String DATE_FORMAT = "The awareness date must be a calendar date (YYYY-MM-DD).";
	public static final String DATE_IN_FUTURE = "The awareness date cannot be later than today (UTC).";
	public static final String NOTHING_TO_EDIT = "This analysis has no awareness date: the finding has not been recorded as exploitable.";
	private static final String REASON_FIELD = "awareness reason";

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT)
			.withResolverStyle(ResolverStyle.STRICT);

	private Awareness() {}

	/** One awareness value: the instant as stored ({@link ConclusionStamps#format}), its source, the reason (null for a computed one). */
	public record Value(String at, AwarenessSource source, String reason) {}

	/** A candidate of the computed default (3.2). */
	public record Candidate(Instant at, AwarenessSource source) {}

	/**
	 * What the API and the dialog read (3.5): the current value, whether it was derived from the history, the value
	 * ReARM first set (null only when unknown) and whether the current value's UTC date is after it.
	 */
	public record View(Value current, boolean derived, Value firstSeen, boolean laterThanFirstSeen) {}

	/**
	 * 3.2: the earliest candidate; on equal instants the earlier enum value wins; empty for no candidate. The result's
	 * {@code at} is {@link ConclusionStamps#format} of the instant (UTC, six fraction digits), its reason null.
	 */
	public static Optional<Value> earliest(List<Candidate> candidates) {
		if (null == candidates) return Optional.empty();
		return candidates.stream().filter(c -> null != c && null != c.at() && null != c.source())
				.min(Comparator.comparing(Candidate::at).thenComparing(c -> c.source().ordinal()))
				.map(c -> new Value(ConclusionStamps.format(c.at().atZone(ZoneOffset.UTC)), c.source(), null));
	}

	/**
	 * 3.2 and 3.6, the confirm act: {@link #earliest(List)} with the organization-wide record's awareness as one more
	 * candidate, which keeps its own value, source and reason and wins only when strictly earlier.
	 */
	public static Optional<Value> earliest(List<Candidate> candidates, Value orgValue) {
		Optional<Value> device = earliest(candidates);
		Instant org = instantOf(orgValue);
		if (null == org) return device;
		if (device.isEmpty() || org.isBefore(Instant.parse(device.get().at()))) return Optional.of(orgValue);
		return device;
	}

	/**
	 * 3.2: true when this write must compute the default: the newest entry's state is EXPLOITABLE, the record holds no
	 * awareness value and no earlier entry's state is EXPLOITABLE (a record EXPLOITABLE before FDAW-226 keeps its
	 * derived value; one that leaves EXPLOITABLE and comes back keeps its stored value).
	 */
	public static boolean computesDefault(VulnAnalysisData vad) {
		if (null == vad || null != vad.getAwarenessAt()) return false;
		List<VulnAnalysisData.AnalysisHistory> history = vad.getAnalysisHistory();
		if (history.isEmpty()) return false;
		int newest = history.size() - 1;
		if (AnalysisState.EXPLOITABLE != history.get(newest).getState()) return false;
		for (int i = 0; i < newest; i++) {
			if (AnalysisState.EXPLOITABLE == history.get(i).getState()) return false;
		}
		return true;
	}

	/**
	 * 3.4: the reason of a person's change, one line: stripped; refused when null or blank, over
	 * {@link #MAX_REASON_LENGTH} characters, holding a control character (TAB, LF and CR included) or a FORMAT
	 * character, or holding a URL credential. A refusal is an {@link IllegalArgumentException} whose message names the
	 * field or is one of the constants, never the value.
	 */
	public static String validatedReason(String reason) {
		String s = SupportTextBounds.boundedLine(reason, REASON_FIELD, MAX_REASON_LENGTH);
		if (null == s || s.isEmpty()) {
			throw new IllegalArgumentException(REASON_REQUIRED);
		}
		if (SupportTextBounds.holdsUrlCredential(s)) {
			throw new IllegalArgumentException(REASON_URL_CREDENTIAL);
		}
		return s;
	}

	/**
	 * 3.4: the date of a person's change, parsed strictly ({@code uuuu-MM-dd}, {@link ResolverStyle#STRICT});
	 * refused with {@link #DATE_FORMAT} when it is not such a date and with {@link #DATE_IN_FUTURE} when it is after
	 * {@code todayUtc}.
	 */
	public static LocalDate validatedDate(String date, LocalDate todayUtc) {
		if (null == date || date.length() != 10) throw new IllegalArgumentException(DATE_FORMAT);
		LocalDate d;
		try {
			d = LocalDate.parse(date, DATE);
		} catch (DateTimeParseException e) {
			throw new IllegalArgumentException(DATE_FORMAT);
		}
		if (d.isAfter(todayUtc)) throw new IllegalArgumentException(DATE_IN_FUTURE);
		return d;
	}

	/** The stored value of a person's date: the start of that UTC day, as {@link ConclusionStamps#format} writes it. */
	public static String startOfDay(LocalDate date) {
		return ConclusionStamps.format(date.atStartOfDay(ZoneOffset.UTC));
	}

	/**
	 * 3.5: the awareness of a history as read: the newest entry's stored value, else derived from the first EXPLOITABLE
	 * entry (LEGACY_ESTIMATED), else empty (never EXPLOITABLE). {@code firstSeen} is the oldest value the server set
	 * (the oldest stored value, when its entry has no {@code awarenessEdit}); when the oldest stored value is a
	 * person's change (only on a legacy record) or nothing is stored, the derived value of the entries before it.
	 */
	public static Optional<View> of(List<VulnAnalysisData.AnalysisHistory> history) {
		if (null == history || history.isEmpty()) return Optional.empty();
		VulnAnalysisData.AnalysisHistory newest = history.get(history.size() - 1);
		Value current;
		boolean derived;
		if (null != newest.getAwarenessAt()) {
			current = valueOf(newest);
			derived = false;
		} else {
			current = legacyOf(history, history.size());
			derived = true;
		}
		if (null == current) return Optional.empty();
		Value firstSeen = firstSeenOf(history);
		boolean later = null != firstSeen && utcDateOf(current).isAfter(utcDateOf(firstSeen));
		return Optional.of(new View(current, derived, firstSeen, later));
	}

	/**
	 * FDAW-227 3.1: the awareness as read at {@code entry}: {@link #of(List)} over the history up to and including
	 * {@code entry} (found by identity), so a cut-off before a later change reads the value then in force. An entry
	 * that is not in {@code history} answers {@link #of(List)} of the whole history.
	 */
	public static Optional<View> asOf(List<VulnAnalysisData.AnalysisHistory> history,
			VulnAnalysisData.AnalysisHistory entry) {
		if (null == history || history.isEmpty()) return Optional.empty();
		int i = null == entry ? -1 : indexOf(history, entry);
		return of(i < 0 ? history : history.subList(0, i + 1));
	}

	/**
	 * 3.8: the entry whose author and provenance a document prints for {@code entry}: walks back over entries that only
	 * changed the awareness date or the correction reference ({@code awarenessEdit} or, FDAW-227 3.6,
	 * {@code correctionReferenceEdit} not null) to the first one that did not. An entry that is not in {@code history}
	 * (by identity) answers for itself.
	 */
	public static VulnAnalysisData.AnalysisHistory assessingEntryOf(List<VulnAnalysisData.AnalysisHistory> history,
			VulnAnalysisData.AnalysisHistory entry) {
		if (null == history || null == entry) return entry;
		int i = indexOf(history, entry);
		if (i < 0) return entry;
		while (i > 0 && (null != history.get(i).getAwarenessEdit()
				|| null != history.get(i).getCorrectionReferenceEdit())) i--;
		return history.get(i);
	}

	private static int indexOf(List<VulnAnalysisData.AnalysisHistory> history, VulnAnalysisData.AnalysisHistory entry) {
		for (int i = 0; i < history.size(); i++) {
			if (history.get(i) == entry) return i;
		}
		return -1;
	}

	private static Value firstSeenOf(List<VulnAnalysisData.AnalysisHistory> history) {
		for (int i = 0; i < history.size(); i++) {
			VulnAnalysisData.AnalysisHistory e = history.get(i);
			if (null == e.getAwarenessAt()) continue;
			if (null == e.getAwarenessEdit()) return valueOf(e);
			return legacyOf(history, i);
		}
		return legacyOf(history, history.size());
	}

	/** The LEGACY_ESTIMATED value of the entries before {@code end}: the first EXPLOITABLE entry's date; null for none. */
	private static Value legacyOf(List<VulnAnalysisData.AnalysisHistory> history, int end) {
		for (int i = 0; i < end; i++) {
			VulnAnalysisData.AnalysisHistory e = history.get(i);
			if (AnalysisState.EXPLOITABLE == e.getState() && null != e.getCreatedDate()) {
				return new Value(ConclusionStamps.format(e.getCreatedDate()), AwarenessSource.LEGACY_ESTIMATED, null);
			}
		}
		return null;
	}

	private static Value valueOf(VulnAnalysisData.AnalysisHistory e) {
		return new Value(e.getAwarenessAt(), e.getAwarenessSource(), e.getAwarenessReason());
	}

	private static Instant instantOf(Value v) {
		if (null == v || null == v.at()) return null;
		return Instant.parse(v.at());
	}

	private static LocalDate utcDateOf(Value v) {
		return instantOf(v).atZone(ZoneOffset.UTC).toLocalDate();
	}
}
