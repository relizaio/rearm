/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.reliza.model.ComponentData.DeclaredSafetyClass;
import io.reliza.model.SafetyContextData.LevelNote;

/**
 * The manufacturer's declared safety classes of a component (SAFE-58 3.1, 3.2): the bounds of one
 * declaration and the current and history views of the stored list. Pure: no Spring, no database.
 */
public final class DeclaredSafetyClasses {

	/** The record key of the list on a component row; the carry of {@code ComponentService} writes it back. */
	public static final String RECORD_KEY = "declaredSafetyClasses";
	/** Append-only: the 51st declaration on a component is refused (decision d5). */
	public static final int MAX_DECLARATIONS = 50;
	public static final int MAX_LEVEL_LENGTH = 64;
	public static final int MAX_REASON_LENGTH = SupportTextBounds.MAX_REASON_LENGTH;
	/** The bound of a finding's risk file reference ({@code AssessmentFields}). */
	public static final int MAX_RISK_FILE_REFERENCE_LENGTH = 512;

	static final String SCHEME_REQUIRED = "scheme is required";
	static final String LEVEL_REQUIRED = "level is required";
	static final String REASON_REQUIRED = "reason is required";
	static final String REASON_CREDENTIAL = "reason holds a URL credential";
	static final String REFERENCE_CREDENTIAL = "risk file reference holds a URL credential";

	/** One declaration's input after the bounds: the normalized level, the stripped texts, a blank reference null. */
	public record Validated(DeclaredSafetyScheme scheme, String level, String reason, String riskFileReference) {}

	private DeclaredSafetyClasses() {}

	/**
	 * The bounds of 3.1, in this order, the first failure wins: scheme, level (one line, at most 64,
	 * a level of the scheme), reason (multi-line, at most 2048, required, no URL credential), risk file
	 * reference (one line, at most 512, blank is null, no URL credential).
	 *
	 * @throws IllegalArgumentException with the client text of the refusal
	 */
	public static Validated validated(DeclaredSafetyScheme scheme, String level, String reason,
			String riskFileReference) {
		if (null == scheme) throw new IllegalArgumentException(SCHEME_REQUIRED);
		String l = SupportTextBounds.boundedLine(level, "level", MAX_LEVEL_LENGTH);
		if (null == l || l.isEmpty()) throw new IllegalArgumentException(LEVEL_REQUIRED);
		SafetyLevelScale.Level classified = SafetyLevelScale.classify(scheme.cdx(), l);
		if (LevelNote.OK != classified.note() || !scheme.levels().contains(classified.normalized())) {
			throw new IllegalArgumentException("level is not a level of " + scheme.key() + "; use one of: "
					+ String.join(", ", scheme.levels()));
		}
		String r = SupportTextBounds.boundedKeepingBlank(reason, "reason", MAX_REASON_LENGTH);
		if (null == r || r.isEmpty()) throw new IllegalArgumentException(REASON_REQUIRED);
		if (SupportTextBounds.holdsUrlCredential(r)) throw new IllegalArgumentException(REASON_CREDENTIAL);
		String ref = SupportTextBounds.boundedLine(riskFileReference, "risk file reference",
				MAX_RISK_FILE_REFERENCE_LENGTH);
		if (null != ref && ref.isEmpty()) ref = null;
		if (null != ref && SupportTextBounds.holdsUrlCredential(ref)) {
			throw new IllegalArgumentException(REFERENCE_CREDENTIAL);
		}
		return new Validated(scheme, classified.normalized(), r, ref);
	}

	/**
	 * The last entry of each scheme (list position decides, never {@code declaredAt}), ordered by
	 * {@link DeclaredSafetyScheme} order, then any other stored scheme string ascending.
	 */
	public static List<DeclaredSafetyClass> current(List<DeclaredSafetyClass> stored) {
		if (null == stored || stored.isEmpty()) return List.of();
		Map<String, DeclaredSafetyClass> last = new LinkedHashMap<>();
		for (DeclaredSafetyClass d : stored) {
			if (null != d) last.put(d.scheme(), d);
		}
		List<DeclaredSafetyClass> out = new ArrayList<>(last.values());
		out.sort(Comparator.comparingInt((DeclaredSafetyClass d) -> schemeOrder(d.scheme()))
				.thenComparing(d -> String.valueOf(d.scheme())));
		return List.copyOf(out);
	}

	/** Every entry, newest (last stored) first. */
	public static List<DeclaredSafetyClass> history(List<DeclaredSafetyClass> stored) {
		if (null == stored || stored.isEmpty()) return List.of();
		List<DeclaredSafetyClass> out = new ArrayList<>();
		for (DeclaredSafetyClass d : stored) {
			if (null != d) out.add(d);
		}
		Collections.reverse(out);
		return List.copyOf(out);
	}

	/** The enum position of a known scheme key; every other string after all of them. */
	private static int schemeOrder(String key) {
		DeclaredSafetyScheme s = DeclaredSafetyScheme.fromKey(key);
		return null == s ? DeclaredSafetyScheme.values().length : s.ordinal();
	}
}
