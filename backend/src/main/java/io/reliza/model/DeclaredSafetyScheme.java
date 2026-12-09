/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.List;

import io.reliza.model.cdx.v20.Cdx20SafetyScheme;

/**
 * The schemes a manufacturer can declare a safety class in (SAFE-58 3.1): IEC 62304, IEC 61508 and
 * ISO 26262, each with the levels it assigns, in the spelling {@link SafetyLevelScale} normalises to.
 * SIL 0 is not offered: it is a non-SIL ranking aid for imports, not a level IEC 61508 assigns. The
 * stored form of a declaration is the {@link #key()} string, never this enum (an unknown stored scheme
 * must still read, decision d1).
 */
public enum DeclaredSafetyScheme {
	IEC_62304(Cdx20SafetyScheme.IEC_62304, List.of("Class A", "Class B", "Class C")),
	IEC_61508(Cdx20SafetyScheme.IEC_61508, List.of("SIL 1", "SIL 2", "SIL 3", "SIL 4")),
	ISO_26262(Cdx20SafetyScheme.ISO_26262, List.of("QM", "ASIL A", "ASIL B", "ASIL C", "ASIL D"));

	private final Cdx20SafetyScheme cdx;
	private final List<String> levels;

	DeclaredSafetyScheme(Cdx20SafetyScheme cdx, List<String> levels) {
		this.cdx = cdx;
		this.levels = levels;
	}

	/** The CycloneDX scheme the level text is ranked under. */
	public Cdx20SafetyScheme cdx() {
		return cdx;
	}

	/** The levels a manufacturer can declare in this scheme, lowest first. */
	public List<String> levels() {
		return levels;
	}

	/** The stored and displayed scheme key, the CycloneDX value (for example {@code IEC-62304}). */
	public String key() {
		return cdx.value();
	}

	/** The scheme whose {@link #key()} is {@code key}, or null when it is not one of these. */
	public static DeclaredSafetyScheme fromKey(String key) {
		if (null == key) return null;
		for (DeclaredSafetyScheme s : values()) {
			if (s.key().equals(key)) return s;
		}
		return null;
	}

	/**
	 * A GraphQL input value, already coerced to this enum or still its name; null when absent or not a
	 * name of this enum.
	 */
	public static DeclaredSafetyScheme parse(Object raw) {
		if (raw instanceof DeclaredSafetyScheme s) return s;
		if (!(raw instanceof String name)) return null;
		for (DeclaredSafetyScheme s : values()) {
			if (s.name().equals(name)) return s;
		}
		return null;
	}
}
