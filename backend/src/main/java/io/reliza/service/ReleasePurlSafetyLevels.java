/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.reliza.model.IssuerClass;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyPackageState;
import io.reliza.service.SafetyContextReleaseViewService.FullView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextReleaseViewService.ShownRow;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;

/**
 * The shared purl-to-levels index of one release view (SAFE-70 d4, 3.3): immutable and pure, built from a
 * {@link FullView} and the pending purls of its visible, evaluated constituents. {@link #forPurl} answers a
 * package's state (from {@link FullView#packageStates}), its ACTIVE levels that are not carried, and whether
 * a level for it waits for review. A purl is looked up as given and through
 * {@link SafetyContextService#canonicalOrSelf}, so a record stored in either form is found.
 */
public final class ReleasePurlSafetyLevels {

	/** One level of a package: the record's scheme, level (normalized, else raw), rank and effective issuer class. */
	public record Level(String schemeKey, String level, Integer levelRank, IssuerClass issuerClass) {}

	/** What a row shows: the package's state, its levels in display order, and the pending marker. */
	public record RowSafety(SafetyPackageState state, List<Level> levels, boolean pending) {}

	/** schemeKey (null first), levelRank descending (null last), level (null last), issuer class name (null last). */
	static final Comparator<Level> ORDER = Comparator
		.comparing(Level::schemeKey, Comparator.nullsFirst(ReleasePurlSafetyLevels::byCodePoint))
		.thenComparing(Level::levelRank, Comparator.nullsLast(Comparator.<Integer>reverseOrder()))
		.thenComparing(Level::level, Comparator.nullsLast(ReleasePurlSafetyLevels::byCodePoint))
		.thenComparing(l -> l.issuerClass() == null ? null : l.issuerClass().name(),
			Comparator.nullsLast(ReleasePurlSafetyLevels::byCodePoint));

	private static final RowSafety NONE = new RowSafety(SafetyPackageState.NOT_COUNTED, List.of(), false);

	private final Map<String, Set<Level>> levelsByPurl;
	private final Set<String> pendingPurls;
	private final Map<String, SafetyPackageState> packageStates;
	private final List<SafetyViewIncompleteReason> incompleteReasons;

	private ReleasePurlSafetyLevels(Map<String, Set<Level>> levelsByPurl, Set<String> pendingPurls,
			Map<String, SafetyPackageState> packageStates, List<SafetyViewIncompleteReason> incompleteReasons) {
		this.levelsByPurl = levelsByPurl;
		this.pendingPurls = pendingPurls;
		this.packageStates = packageStates;
		this.incompleteReasons = incompleteReasons;
	}

	/**
	 * The index of {@code view}: every shown row whose level is not carried (its record is ACTIVE, since the
	 * full view keeps shown rows only), keyed by the record's purl as stored and its canonical form; the
	 * pending purls in both forms.
	 */
	public static ReleasePurlSafetyLevels of(FullView view, Set<String> pendingPurls) {
		Map<String, Set<Level>> byPurl = new HashMap<>();
		for (ShownRow shown : view.rows()) {
			AppliedLevel applied = shown.row().level();
			if (applied.carried()) continue;
			SafetyContextRecordData r = applied.record();
			String purl = r.getComponentPurl();
			if (purl == null) continue;
			Level level = new Level(r.getSchemeKey(),
				r.getLevelNormalized() != null ? r.getLevelNormalized() : r.getLevelRaw(), r.getLevelRank(),
				r.getIssuerClassEffective());
			for (String key : forms(purl)) byPurl.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(level);
		}
		Set<String> pending = new HashSet<>();
		for (String p : pendingPurls) {
			if (p != null) pending.addAll(forms(p));
		}
		return new ReleasePurlSafetyLevels(byPurl, pending, view.packageStates(), view.view().incompleteReasons());
	}

	/**
	 * The row safety of the SBOM component whose canonical purl is {@code sbomCanonicalPurl}: the state under
	 * its canonical form, NOT_COUNTED when the view does not count it; the de-duplicated levels under either
	 * form; pending when either form is pending. A null or blank purl gives NOT_COUNTED, no levels, not pending.
	 */
	public RowSafety forPurl(String sbomCanonicalPurl) {
		if (sbomCanonicalPurl == null || sbomCanonicalPurl.isBlank()) return NONE;
		Set<String> keys = forms(sbomCanonicalPurl);
		SafetyPackageState state = packageStates.getOrDefault(SafetyContextService.canonicalOrSelf(sbomCanonicalPurl),
			SafetyPackageState.NOT_COUNTED);
		Set<Level> levels = new HashSet<>();
		boolean pending = false;
		for (String key : keys) {
			levels.addAll(levelsByPurl.getOrDefault(key, Set.of()));
			pending |= pendingPurls.contains(key);
		}
		List<Level> sorted = new ArrayList<>(levels);
		sorted.sort(ORDER);
		return new RowSafety(state, List.copyOf(sorted), pending);
	}

	/** The view's incomplete reasons, as {@code getSafetyContextReleaseView} lists them. */
	public List<SafetyViewIncompleteReason> incompleteReasons() {
		return incompleteReasons;
	}

	private static Set<String> forms(String purl) {
		Set<String> out = new LinkedHashSet<>();
		out.add(purl);
		out.add(SafetyContextService.canonicalOrSelf(purl));
		return out;
	}

	private static int byCodePoint(String a, String b) {
		int i = 0;
		int j = 0;
		while (i < a.length() && j < b.length()) {
			int ca = a.codePointAt(i);
			int cb = b.codePointAt(j);
			if (ca != cb) return Integer.compare(ca, cb);
			i += Character.charCount(ca);
			j += Character.charCount(cb);
		}
		return Integer.compare(a.length() - i, b.length() - j);
	}
}
