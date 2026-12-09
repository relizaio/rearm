/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;
import com.github.packageurl.PackageURLBuilder;

/**
 * Which component keys an overlay rule applies to (FDAW-20 3.3): every version of a purl type, of a type and
 * namespace, or of one name. Matched by EXACT EQUALITY on the parts of the stored key's versionless
 * spelling, in SQL ({@code SbomComponentRepository.findRuleMatchPage}) and here ({@link #matchesKey}), never
 * by a pattern built from the input.
 *
 * <p>Built through {@link #validated}: TYPE and NAMESPACE as {@link SupportBulkSelector#validated} builds a
 * selector (charset, bound, the canonical percent-encoded namespace), its texts prefixed {@code rule matcher: };
 * NAME requires a name, takes an optional namespace validated as NAMESPACE's, and stores {@code versionless},
 * the canonical {@code pkg:<type>[/<namespace>]/<name>} the purl encoder spells.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OverlayRuleMatcher(OverlayRuleMatcherForm form, String type, String namespace, String name,
		String versionless) implements Serializable {

	static final String PREFIX = "rule matcher: ";
	static final String NAME_REQUIRED = PREFIX + "name is required for the NAME form";
	private static final String SELECTOR_PREFIX = "bulk selector: ";

	/** The matcher with its parts checked and canonicalised; refused with the 3.12 texts. */
	public static OverlayRuleMatcher validated(OverlayRuleMatcherForm form, String type, String namespace,
			String name) {
		if (null == form) throw new IllegalArgumentException(PREFIX + "form is required");
		switch (form) {
			case TYPE:
				return new OverlayRuleMatcher(form, selector(SupportBulkSelectorForm.TYPE, type, null).type(), null,
						null, null);
			case NAMESPACE: {
				SupportBulkSelector s = selector(SupportBulkSelectorForm.NAMESPACE, type, namespace);
				return new OverlayRuleMatcher(form, s.type(), s.namespace(), null, null);
			}
			default: {
				String validType = selector(SupportBulkSelectorForm.TYPE, type, null).type();
				String ns = null == namespace || namespace.isBlank() ? null
						: selector(SupportBulkSelectorForm.NAMESPACE, type, namespace).namespace();
				if (null == name || name.isBlank()) throw new IllegalArgumentException(NAME_REQUIRED);
				String boundedName;
				try {
					boundedName = SupportTextBounds.boundedRequiredName(name);
				} catch (IllegalArgumentException e) {
					throw new IllegalArgumentException(PREFIX + e.getMessage());
				}
				return new OverlayRuleMatcher(form, validType, ns, boundedName,
						versionless(validType, null == ns ? null : namespace.strip(), boundedName));
			}
		}
	}

	private static SupportBulkSelector selector(SupportBulkSelectorForm form, String type, String namespace) {
		try {
			return SupportBulkSelector.validated(form, type, namespace);
		} catch (IllegalArgumentException e) {
			String m = e.getMessage();
			throw new IllegalArgumentException(null != m && m.startsWith(SELECTOR_PREFIX)
					? PREFIX + m.substring(SELECTOR_PREFIX.length()) : PREFIX + m);
		}
	}

	/** {@code pkg:<type>[/<namespace>]/<name>} in canonical form, as {@code SupportBulkSelector.canonicalNamespace} encodes. */
	private static String versionless(String type, String namespace, String name) {
		try {
			return PackageURLBuilder.aPackageURL().withType(type).withNamespace(namespace).withName(name).build()
					.canonicalize();
		} catch (MalformedPackageURLException e) {
			throw new IllegalArgumentException(PREFIX + "name is not a purl name of type " + type);
		}
	}

	/** NAME 3, NAMESPACE 2, TYPE 1: the second tie-break of the winner order (3.5 item 2). */
	public int specificity() {
		return switch (form) {
			case NAME -> 3;
			case NAMESPACE -> 2;
			case TYPE -> 1;
		};
	}

	/**
	 * Whether a stored canonical key is matched, the Java twin of the SQL: the versionless spelling strips
	 * {@code #...}, then {@code ?...}, then everything from the first {@code @}; the type is between {@code pkg:}
	 * and the first {@code /}, the namespace between that {@code /} and the last one, the name after the last.
	 */
	public boolean matchesKey(String canonicalPurl) {
		if (null == canonicalPurl || !canonicalPurl.startsWith("pkg:")) return false;
		String v = versionlessOf(canonicalPurl);
		if (OverlayRuleMatcherForm.NAME == form) return v.equals(versionless);
		int first = v.indexOf('/');
		String keyType = v.substring("pkg:".length(), -1 == first ? v.length() : first);
		if (!type.equals(keyType)) return false;
		if (OverlayRuleMatcherForm.TYPE == form) return true;
		return namespace.equals(namespaceOf(v, first));
	}

	/** The SQL's {@code SELECTOR_VERSIONLESS}. */
	static String versionlessOf(String key) {
		String v = key;
		int i = v.indexOf('#');
		if (-1 != i) v = v.substring(0, i);
		i = v.indexOf('?');
		if (-1 != i) v = v.substring(0, i);
		i = v.indexOf('@');
		if (-1 != i) v = v.substring(0, i);
		return v;
	}

	/** The SQL's {@code substring(v from '^pkg:[^/]+/(.+)/[^/]+$')}: null unless a non-empty namespace and name exist. */
	private static String namespaceOf(String v, int first) {
		int last = v.lastIndexOf('/');
		if (-1 == first || last <= first + 1 || last == v.length() - 1 || first == "pkg:".length()) return null;
		return v.substring(first + 1, last);
	}

	/**
	 * The namespace as a person typed it (decoded), which is what the wire serves: sent back in an update it
	 * validates to this matcher's own canonical namespace, where the stored encoded spelling would be encoded
	 * a second time ({@code %40acme} to {@code %2540acme}) and match nothing.
	 */
	public String decodedNamespace() {
		if (null == namespace) return null;
		try {
			return new PackageURL("pkg:" + type + "/" + namespace + "/x").getNamespace();
		} catch (MalformedPackageURLException e) {
			return namespace;
		}
	}

	/** {@code <form> <type>[/<namespace>][/<name>]}. */
	public String describe() {
		return form.name() + " " + type + (null == namespace ? "" : "/" + namespace) + (null == name ? "" : "/" + name);
	}
}
