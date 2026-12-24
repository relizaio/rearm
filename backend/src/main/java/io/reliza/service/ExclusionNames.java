/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names of the components an SBOM merge and the export seam left out, by the count property that counts them
 * (FDAW-369 3.2): rebom's record of rows 1, 3 and 4 ({@link SupportBomInjector#DEV_COMPONENTS_EXCLUDED_PROPERTY},
 * {@link SupportBomInjector#EXCLUDED_SCOPE_DROPPED_PROPERTY}, {@link SupportBomInjector#OPTIONAL_SCOPE_DROPPED_PROPERTY})
 * and the seam's row 2 ({@link SupportBomInjector#DEV_CLASSIFIED_EXCLUDED_PROPERTY}). Printed in section 2 of the SBOM
 * methods statement, never written into the SBOM. A property absent from {@code byProperty} means its names were not
 * recorded.
 *
 * <p>The seven static finals are lines of the record's {@code document-texts}; the class holds no other static field.
 */
public record ExclusionNames(Map<String, NameList> byProperty) {

	/** At most this many components per property. */
	public static final int NAMES_CAP = 500;
	/** Group, name and version: at most this many UTF-16 code units, cut on a code point boundary (F-11). */
	public static final int FIELD_CAP = 256;
	/** A purl longer than this many UTF-16 code units is left out. */
	public static final int PURL_CAP = 1024;
	/** Between a component's group and its name. */
	public static final String GROUP_SEPARATOR = "/";
	/** Between a component's name and its version. */
	public static final String VERSION_SEPARATOR = " ";
	/** Printed for a component without a name. */
	public static final String NO_NAME = "(no name)";
	/** Printed for a component without a version. */
	public static final String NO_VERSION = "(no version)";

	public ExclusionNames {
		byProperty = null == byProperty ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(byProperty));
	}

	/**
	 * One component left out. Every field is well-formed (a lone surrogate or U+0000 reads as U+FFFD); group, name and
	 * version are at most {@link #FIELD_CAP} code units, cut on a code point boundary; an empty field reads as null; the
	 * purl is null when absent or longer than {@link #PURL_CAP}. The same rule as rebom's {@code cutField} and
	 * {@code wellFormedField}, so a list rebom sent comes through unchanged and the cut is idempotent.
	 */
	public record RemovedComponent(String group, String name, String version, String purl) {

		public RemovedComponent {
			group = field(group);
			name = field(name);
			version = field(version);
			purl = purl == null || purl.isEmpty() ? null : wellFormed(purl);
			if (purl != null && purl.length() > PURL_CAP) purl = null;
		}

		private static String wellFormed(String s) {
			StringBuilder b = null;
			for (int i = 0; i < s.length(); i++) {
				char c = s.charAt(i);
				if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
					if (b != null) b.append(c).append(s.charAt(i + 1));
					i++;
					continue;
				}
				boolean bad = c == 0 || Character.isSurrogate(c);
				if (bad && b == null) b = new StringBuilder(s.length()).append(s, 0, i);
				if (b != null) b.append(bad ? '\uFFFD' : c);
			}
			return b == null ? s : b.toString();
		}

		private static String field(String s) {
			if (s == null || s.isEmpty()) return null;
			String w = wellFormed(s);
			if (w.length() <= FIELD_CAP) return w;
			return w.substring(0, Character.isHighSurrogate(w.charAt(FIELD_CAP - 1)) ? FIELD_CAP - 1 : FIELD_CAP);
		}

		/** {@code [group/]name version}, with {@link #NO_NAME} and {@link #NO_VERSION} for a missing name or version. */
		public String text() {
			return (group == null ? "" : group + GROUP_SEPARATOR) + (name == null ? NO_NAME : name) + VERSION_SEPARATOR
					+ (version == null ? NO_VERSION : version);
		}
	}

	/** The components of one property: distinct, sorted, at most {@link #NAMES_CAP}; truncated when more were left out. */
	public record NameList(List<RemovedComponent> components, boolean truncated) {

		public NameList {
			components = null == components ? List.of() : List.copyOf(components);
		}

		public static NameList of(Collection<RemovedComponent> all) {
			return of(all, false);
		}

		/**
		 * Distinct by ({@link RemovedComponent#text()}, purl), sorted by text then purl ({@link String#compareTo}, a null
		 * purl as ""), the first {@link #NAMES_CAP}; truncated is the argument or more remained. Never null.
		 */
		public static NameList of(Collection<RemovedComponent> all, boolean truncated) {
			Comparator<RemovedComponent> order = Comparator.comparing(RemovedComponent::text)
					.thenComparing(c -> c.purl() == null ? "" : c.purl());
			Set<List<String>> seen = new LinkedHashSet<>();
			List<RemovedComponent> distinct = new ArrayList<>();
			if (null != all) {
				for (RemovedComponent c : all) {
					if (null == c) continue;
					if (seen.add(List.of(c.text(), c.purl() == null ? "" : c.purl()))) distinct.add(c);
				}
			}
			distinct.sort(order);
			boolean more = distinct.size() > NAMES_CAP;
			return new NameList(more ? distinct.subList(0, NAMES_CAP) : distinct, truncated || more);
		}
	}

	/** What the names of one count say: recorded only when the list holds every component the count counts. */
	public record RemovedComponents(boolean recorded, List<RemovedComponent> components) {

		public RemovedComponents {
			components = null == components ? List.of() : List.copyOf(components);
		}
	}

	/**
	 * The names of {@code countProperty}: recorded when a list for it is held and not truncated (it then names every
	 * component the count counts, each once); otherwise not recorded, with whatever list there is (possibly empty).
	 * Never throws, never null.
	 */
	public RemovedComponents removedComponentsOf(String countProperty) {
		NameList list = null == countProperty ? null : byProperty.get(countProperty);
		if (null == list) return new RemovedComponents(false, List.of());
		return new RemovedComponents(!list.truncated(), list.components());
	}

	/** {@link #removedComponentsOf(String)}, reading a null {@code names} as not recorded with an empty list. */
	public static RemovedComponents removedComponentsOf(ExclusionNames names, String countProperty) {
		return null == names ? new RemovedComponents(false, List.of()) : names.removedComponentsOf(countProperty);
	}
}
