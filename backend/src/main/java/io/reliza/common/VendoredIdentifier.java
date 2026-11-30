/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURLBuilder;

import io.reliza.model.SupportTextBounds;
import io.reliza.service.SupportBomInjector;
import tools.jackson.databind.JsonNode;

/**
 * The key of a vendored component (FDAW-15 3.2, FDAW-151): the canonical purl
 * {@code pkg:generic/vendored/<name>@<version>} minted by the server from a keyless node's name and version, no
 * qualifier. The namespace is the fixed literal {@link #NAMESPACE}: the org scopes the rows that hold the key,
 * never the key's text (FDAW-151). {@code ?vendored=true} is written
 * only into the exported node's {@code purl}. The one normalisation lives here and every minting site uses it,
 * so the verbs, the injector and the panel's listing reach one key for one node. {@link #ofNode} is the one
 * reader of a node, {@link #keyless} the one definition of keyless, and {@link #candidate} the one definition
 * of what may be described as vendored (FDAW-98 3.2): the list, the export's keying and a draft's recorded keys
 * all follow it.
 */
public final class VendoredIdentifier {

	private static final String VENDORED_QUALIFIER = "?vendored=true";

	/** The fixed namespace of every minted key (FDAW-151 3.1): readable, stable, and no organization identifier. */
	public static final String NAMESPACE = "vendored";

	static final String KEY_PREFIX = "pkg:generic/" + NAMESPACE + "/";

	/**
	 * The non-software types never offered as vendored code (FDAW-98 3.2, D-2): the set the CLI's FDA support
	 * checks skip ({@code skippedSupportTypes}, rearm-cli {@code internal/bomscore/fields.go}), compared as the
	 * exact text, no case folding or stripping.
	 */
	static final Set<String> NOT_OFFERED_TYPES = Set.of("file", "cryptographic-asset", "data",
			"machine-learning-model", "device");

	/**
	 * One keyless node as a vendored component: name and version normalised; {@code key} null and
	 * {@code refusal} the {@code SupportTextBounds} text when the values cannot pass the bounds.
	 */
	public record Vendored(String key, String name, String version, String refusal) {}

	private VendoredIdentifier() {}

	/**
	 * The key; {@code name} and {@code version} are stripped, and a blank {@code version} reads as null. The org
	 * scopes the rows that hold the key, never the key's text (FDAW-151): it is not part of the result.
	 */
	public static String mint(UUID org, String name, String version) {
		String n = null == name ? "" : name.strip();
		if (n.isEmpty()) throw new IllegalArgumentException("name is required");
		String v = null == version || version.isBlank() ? null : version.strip();
		try {
			PackageURLBuilder builder = PackageURLBuilder.aPackageURL().withType("generic")
					.withNamespace(NAMESPACE).withName(n);
			if (null != v) builder.withVersion(v);
			return builder.build().canonicalize();
		} catch (MalformedPackageURLException e) {
			throw new IllegalArgumentException("name or version cannot form an identifier", e);
		}
	}

	/** The {@code purl} an exported node of this key carries. */
	public static String exportPurl(String key) {
		return key + VENDORED_QUALIFIER;
	}

	/**
	 * Whether the text has the minted form {@code pkg:generic/vendored/...}: a cheap pre-filter only. Whether a key
	 * is the organization's own vendored key is {@code SbomComponentOverlayService.mintedKeysOf} (FDAW-151 3.2a).
	 */
	public static boolean hasMintedForm(String key) {
		return null != key && key.startsWith(KEY_PREFIX);
	}

	/**
	 * The organization-uuid form a key had before FDAW-151 ({@code pkg:generic/<org uuid>/} plus the encoded
	 * tail): for tests and the V122 migration test only, no production reader falls back to it.
	 */
	public static String legacyKey(UUID org, String key) {
		if (!hasMintedForm(key)) throw new IllegalArgumentException("not a minted key");
		return "pkg:generic/" + org + "/" + key.substring(KEY_PREFIX.length());
	}

	/**
	 * A null component key and no non-blank {@code purl}: a non-pkg or unparseable {@code purl} falls through
	 * {@code componentKey}, but it is an uploaded value, so such a node is never keyed (F-5).
	 */
	public static boolean keyless(JsonNode node) {
		if (null != SupportBomInjector.componentKey(node)) return false;
		JsonNode purl = node.get("purl");
		return null == purl || !purl.isTextual() || purl.asText().isBlank();
	}

	/**
	 * A vendored candidate (FDAW-98 REQ-137): an object node that is {@link #keyless} and whose {@code type} is
	 * not one of {@link #NOT_OFFERED_TYPES}; no {@code type}, a non-text {@code type} or any other text is a
	 * candidate.
	 */
	public static boolean candidate(JsonNode node) {
		if (null == node || !node.isObject() || !keyless(node)) return false;
		JsonNode type = node.get("type");
		return null == type || !type.isTextual() || !NOT_OFFERED_TYPES.contains(type.asText());
	}

	/**
	 * Empty for a node that is not a {@link #candidate} or has a blank name; else the key or the refusal. The org
	 * scopes the rows that hold the key, never the key's text (FDAW-151).
	 */
	public static Optional<Vendored> ofNode(UUID org, JsonNode node) {
		if (!candidate(node)) return Optional.empty();
		String rawName = text(node, "name");
		if (null == rawName || rawName.isBlank()) return Optional.empty();
		String rawVersion = text(node, "version");
		String name = rawName.strip();
		String version = null == rawVersion || rawVersion.isBlank() ? null : rawVersion.strip();
		try {
			SupportTextBounds.boundedRequiredName(name);
			SupportTextBounds.boundedNodeVersion(version);
		} catch (IllegalArgumentException e) {
			return Optional.of(new Vendored(null, name, version, e.getMessage()));
		}
		return Optional.of(new Vendored(mint(org, name, version), name, version, null));
	}

	private static String text(JsonNode node, String field) {
		JsonNode v = node.get(field);
		return null == v || !v.isTextual() ? null : v.asText();
	}
}
