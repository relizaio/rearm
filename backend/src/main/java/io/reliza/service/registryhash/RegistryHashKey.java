/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import io.reliza.service.SupportBomInjector;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Which component nodes are looked up in a package registry, and under which key (FDAW-168 3.2). Pure: no database,
 * no network. A key exists only when every rule holds: the node has no hash and is not the organization's own entry;
 * its purl parses and is npm, pypi or maven; no organization skip pattern matches; no {@code repository_url},
 * {@code download_url} or {@code vcs_url} qualifier says the package came from somewhere else; and every part
 * matches its ecosystem's grammar (never escaped into a URL). {@link #lookupKey} is built from the validated parts
 * only and is the one key used to enqueue, to serve and to fingerprint.
 *
 * @param namespace the npm scope with its {@code @}, or the maven groupId; null for an unscoped npm name and pypi
 * @param selector  the pypi {@code file_name}, or the maven {@code [classifier].extension}; null when not set
 */
public record RegistryHashKey(Ecosystem ecosystem, String namespace, String name, String version, String selector) {

	static final Pattern NPM_SCOPED = Pattern.compile("@[a-z0-9\\-~][a-z0-9\\-._~]*/[a-z0-9\\-~][a-z0-9\\-._~]*");
	static final Pattern NPM_UNSCOPED = Pattern.compile("[A-Za-z0-9\\-~][A-Za-z0-9\\-._~]*");
	static final int NPM_MAX_NAME = 214;
	static final Pattern NPM_VERSION = Pattern.compile("[0-9A-Za-z.+\\-]{1,128}");
	/**
	 * An exact npm version (FDAW-207 r2, T-1): {@code MAJOR.MINOR.PATCH[-prerelease][+build]} as SemVer 2.0.0 writes
	 * it, the npm-package-arg type {@code version}. A partial version ({@code 1}, {@code 1.3}) is an X-range, a
	 * dist-tag ({@code latest}) names whatever the tag points at today, and {@code v1.3.0} is only a loose form: none
	 * of them names one published file, so none is keyed (architecture 3.2 rule 5, "and not a range").
	 */
	static final Pattern NPM_EXACT_VERSION = Pattern.compile("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)"
			+ "(?:-(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)(?:\\.(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*))*)?"
			+ "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");
	static final Pattern PYPI_NAME = Pattern.compile("[a-z0-9]([a-z0-9\\-]{0,98}[a-z0-9])?");
	static final Pattern PYPI_VERSION = Pattern.compile("[0-9A-Za-z.!+_\\-]{1,128}");
	/** The pypi {@code file_name} qualifier, and every stored file name (3.5). */
	public static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9._+!\\-]{1,255}");
	/**
	 * The longest stored file name (3.5, {@link #FILE_NAME}). FDAW-207 r3, T-4: a maven key whose built file name, or an
	 * npm key whose tarball name, would be longer can never be stored, so it is no key (3.2 rule 5, NOT_APPLICABLE)
	 * rather than a row that ends FAILED.
	 */
	static final int MAX_FILE_NAME = 255;
	static final Pattern MAVEN_PART = Pattern.compile("[A-Za-z0-9._\\-]{1,200}");
	static final Pattern MAVEN_VERSION = Pattern.compile("[A-Za-z0-9._+\\-]{1,128}");
	static final Pattern MAVEN_CLASSIFIER = Pattern.compile("[A-Za-z0-9._\\-]{1,64}");
	static final Set<String> MAVEN_EXTENSIONS = Set.of("jar", "war", "aar", "pom");
	static final String MAVEN_DEFAULT_EXTENSION = "jar";

	/** The lookup key: {@code <ecosystem>:[<namespace>/]<name>@<version>[#<selector>]}. */
	public String lookupKey() {
		return ecosystem.purlType() + ":" + (null == namespace ? "" : namespace + "/") + name + "@" + version
				+ (null == selector ? "" : "#" + selector);
	}

	/** The maven classifier of the selector, or null. */
	public String mavenClassifier() {
		if (Ecosystem.MAVEN != ecosystem || null == selector) return null;
		String c = selector.substring(0, selector.lastIndexOf('.'));
		return c.isEmpty() ? null : c;
	}

	/** The maven extension of the selector, {@code jar} when none. */
	public String mavenExtension() {
		if (Ecosystem.MAVEN != ecosystem || null == selector) return MAVEN_DEFAULT_EXTENSION;
		return selector.substring(selector.lastIndexOf('.') + 1);
	}

	/**
	 * The maven file name {@code artifactId-version[-classifier].ext} (3.5), unencoded: the name the file is stored
	 * under, and the last segment {@link RegistryUrls#mavenFile} encodes.
	 */
	public String mavenFileName() {
		return mavenFileName(name, version, mavenClassifier(), mavenExtension());
	}

	static String mavenFileName(String artifactId, String version, String classifier, String extension) {
		return artifactId + "-" + version + (null == classifier ? "" : "-" + classifier) + "." + extension;
	}

	/**
	 * The npm tarball name {@code name-version.tgz} (the scope is not part of it), as the npm registry and its
	 * mirrors name a published tarball.
	 */
	static String npmTarballName(String name, String version) {
		return name + "-" + version + ".tgz";
	}

	/** The pypi file name the purl names, or null. */
	public String pypiFileName() {
		return Ecosystem.PYPI == ecosystem ? selector : null;
	}

	// ------------------------------------------------------------------ a node

	/**
	 * The key of a component node (rule 1, then {@link #ofPurl}): empty when the node carries a hash or is marked as
	 * the organization's own entry ({@link SupportBomInjector#PROP_SELF}). The metadata root is never passed here by
	 * {@link #nodes}.
	 */
	public static Optional<RegistryHashKey> of(JsonNode component, List<String> orgSkipPatterns, RegistryHosts hosts) {
		if (null == component || !component.isObject()) return Optional.empty();
		JsonNode hashes = component.get("hashes");
		if (null != hashes && hashes.isArray() && !hashes.isEmpty()) return Optional.empty();
		if (null != hashes && !hashes.isArray() && !hashes.isNull()) return Optional.empty();
		if (ownEntry(component)) return Optional.empty();
		JsonNode purl = component.get("purl");
		if (null == purl || !purl.isTextual()) return Optional.empty();
		return ofPurl(purl.asText(), orgSkipPatterns, hosts);
	}

	/** Rules 2 to 6 over a purl. */
	public static Optional<RegistryHashKey> ofPurl(String purl, List<String> orgSkipPatterns, RegistryHosts hosts) {
		if (null == purl || purl.isBlank()) return Optional.empty();
		PackageURL p;
		try {
			// '+' is encoded first exactly as the support lookup encodes it (SupportBomInjector.parsesAsPurl)
			p = new PackageURL(purl.replace("+", "%2B"));
		} catch (MalformedPackageURLException | RuntimeException e) {
			return Optional.empty();
		}
		Optional<Ecosystem> eco = Ecosystem.ofPurlType(p.getType());
		if (eco.isEmpty()) return Optional.empty();
		if (skipped(purl, orgSkipPatterns)) return Optional.empty();
		Map<String, String> q = null == p.getQualifiers() ? Map.of() : p.getQualifiers();
		if (q.containsKey("vcs_url")) return Optional.empty();
		if (q.containsKey("repository_url") && !hosts.metadataHost(eco.get(), hostOf(q.get("repository_url")))) {
			return Optional.empty();
		}
		if (q.containsKey("download_url") && !hosts.fileHost(eco.get(), hostOf(q.get("download_url")))) {
			return Optional.empty();
		}
		return switch (eco.get()) {
			case NPM -> npm(p);
			case PYPI -> pypi(p, q);
			case MAVEN -> maven(p, q);
		};
	}

	/**
	 * Parses a stored lookup key back and validates every part again with the same grammars, so a row can only be
	 * fetched under a key {@link #ofPurl} could have made.
	 */
	public static Optional<RegistryHashKey> parse(String lookupKey) {
		if (null == lookupKey) return Optional.empty();
		int colon = lookupKey.indexOf(':');
		if (colon <= 0) return Optional.empty();
		Optional<Ecosystem> eco = Ecosystem.ofPurlType(lookupKey.substring(0, colon));
		if (eco.isEmpty() || !eco.get().purlType().equals(lookupKey.substring(0, colon))) return Optional.empty();
		String rest = lookupKey.substring(colon + 1);
		String selector = null;
		int hash = rest.indexOf('#');
		if (hash >= 0) {
			selector = rest.substring(hash + 1);
			rest = rest.substring(0, hash);
		}
		int at = rest.lastIndexOf('@');
		if (at <= 0) return Optional.empty();
		String version = rest.substring(at + 1);
		String fullName = rest.substring(0, at);
		Optional<RegistryHashKey> k = switch (eco.get()) {
			case NPM -> npmParts(fullName, version);
			case PYPI -> {
				if (fullName.contains("/")) yield Optional.empty();
				yield pypiParts(fullName, version, selector);
			}
			case MAVEN -> {
				int slash = fullName.indexOf('/');
				if (slash <= 0) yield Optional.empty();
				String classifier = null;
				String ext = MAVEN_DEFAULT_EXTENSION;
				if (null != selector) {
					int dot = selector.lastIndexOf('.');
					if (dot < 0) yield Optional.empty();
					classifier = dot == 0 ? null : selector.substring(0, dot);
					ext = selector.substring(dot + 1);
				}
				yield mavenParts(fullName.substring(0, slash), fullName.substring(slash + 1), version, classifier, ext);
			}
		};
		return k.filter(key -> key.lookupKey().equals(lookupKey));
	}

	// ------------------------------------------------------------------ a document

	/**
	 * The lookup keys of a document's component nodes, in document order and distinct: {@code components[]} at
	 * every depth and the children of {@code metadata.component}, never {@code metadata.component} itself (the
	 * release's own root).
	 */
	public static List<RegistryHashKey> keysOf(JsonNode bom, List<String> orgSkipPatterns, RegistryHosts hosts) {
		Map<String, RegistryHashKey> out = new LinkedHashMap<>();
		for (ObjectNode n : nodes(bom)) {
			of(n, orgSkipPatterns, hosts).ifPresent(k -> out.putIfAbsent(k.lookupKey(), k));
		}
		return new ArrayList<>(out.values());
	}

	/**
	 * Per component key ({@link SupportBomInjector#componentKey}), the lookup key of its first node that has one;
	 * a component key none of whose nodes has one is absent. The metadata root is not walked.
	 */
	public static Map<String, String> lookupKeysByComponentKey(JsonNode bom, List<String> orgSkipPatterns,
			RegistryHosts hosts) {
		Map<String, String> out = new LinkedHashMap<>();
		for (ObjectNode n : nodes(bom)) {
			String key = SupportBomInjector.componentKey(n);
			if (null == key || out.containsKey(key)) continue;
			of(n, orgSkipPatterns, hosts).ifPresent(k -> out.put(key, k.lookupKey()));
		}
		return out;
	}

	/** The component nodes the lookups walk: every depth, the metadata root's children, not the root. */
	public static List<ObjectNode> nodes(JsonNode bom) {
		List<ObjectNode> out = new ArrayList<>();
		if (null == bom || !bom.isObject()) return out;
		walk(bom.get("components"), out);
		JsonNode md = bom.get("metadata");
		if (null != md && md.isObject()) {
			JsonNode root = md.get("component");
			if (null != root && root.isObject()) walk(root.get("components"), out);
		}
		return out;
	}

	private static void walk(JsonNode components, List<ObjectNode> out) {
		if (null == components || !components.isArray()) return;
		for (JsonNode c : components) {
			if (c.isObject()) out.add((ObjectNode) c);
			walk(c.get("components"), out);
		}
	}

	// ------------------------------------------------------------------ the rules

	private static boolean ownEntry(JsonNode component) {
		JsonNode props = component.get("properties");
		if (null == props || !props.isArray()) return false;
		for (JsonNode p : props) {
			JsonNode n = p.get("name");
			JsonNode v = p.get("value");
			if (null != n && n.isTextual() && SupportBomInjector.PROP_SELF.equals(n.asText()) && null != v
					&& v.isTextual() && "true".equals(v.asText())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Rule 3: a case-insensitive substring of the purl, BEAR's skip pattern, matched against the purl as written and
	 * against it percent-decoded, so {@code @acme/} matches {@code pkg:npm/%40acme/x@1.0.0}.
	 */
	static boolean skipped(String purl, List<String> patterns) {
		if (null == patterns || patterns.isEmpty()) return false;
		String lower = purl.toLowerCase(Locale.ROOT);
		String decoded;
		try {
			decoded = URLDecoder.decode(purl.replace("+", "%2B"), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException malformed) {
			decoded = lower;
		}
		for (String p : patterns) {
			if (null == p || p.isEmpty()) continue;
			String l = p.toLowerCase(Locale.ROOT);
			if (lower.contains(l) || decoded.contains(l)) return true;
		}
		return false;
	}

	/** Rule 4: the host of an {@code http}/{@code https} qualifier value, or null when it does not parse or has none. */
	static String hostOf(String value) {
		if (null == value) return null;
		try {
			URI u = new URI(value);
			String scheme = null == u.getScheme() ? null : u.getScheme().toLowerCase(Locale.ROOT);
			if (!"https".equals(scheme) && !"http".equals(scheme)) return null;
			return u.getHost();
		} catch (URISyntaxException e) {
			return null;
		}
	}

	/** Rule 5's first part: empty or only {@code .} characters. */
	static boolean dotsOrEmpty(String part) {
		if (null == part || part.isEmpty()) return true;
		for (int i = 0; i < part.length(); i++) {
			if (part.charAt(i) != '.') return false;
		}
		return true;
	}

	private static Optional<RegistryHashKey> npm(PackageURL p) {
		String full = null == p.getNamespace() ? p.getName() : p.getNamespace() + "/" + p.getName();
		return npmParts(full, p.getVersion());
	}

	private static Optional<RegistryHashKey> npmParts(String fullName, String version) {
		if (null == fullName || fullName.length() > NPM_MAX_NAME || dotsOrEmpty(version)) return Optional.empty();
		String namespace = null;
		String name = fullName;
		if (fullName.startsWith("@")) {
			if (!NPM_SCOPED.matcher(fullName).matches()) return Optional.empty();
			int slash = fullName.indexOf('/');
			namespace = fullName.substring(0, slash);
			name = fullName.substring(slash + 1);
			if (dotsOrEmpty(namespace.substring(1))) return Optional.empty();
		} else if (!NPM_UNSCOPED.matcher(fullName).matches()) {
			return Optional.empty();
		}
		if (dotsOrEmpty(name)) return Optional.empty();
		if (!NPM_VERSION.matcher(version).matches() || !NPM_EXACT_VERSION.matcher(version).matches()) {
			return Optional.empty();
		}
		if (npmTarballName(name, version).length() > MAX_FILE_NAME) return Optional.empty();
		return Optional.of(new RegistryHashKey(Ecosystem.NPM, namespace, name, version, null));
	}

	private static Optional<RegistryHashKey> pypi(PackageURL p, Map<String, String> q) {
		if (null != p.getNamespace() && !p.getNamespace().isEmpty()) return Optional.empty();
		return pypiParts(pep503(p.getName()), p.getVersion(), q.get("file_name"));
	}

	private static Optional<RegistryHashKey> pypiParts(String name, String version, String fileName) {
		if (dotsOrEmpty(name) || dotsOrEmpty(version)) return Optional.empty();
		if (!PYPI_NAME.matcher(name).matches() || !PYPI_VERSION.matcher(version).matches()) return Optional.empty();
		if (null != fileName) {
			if (dotsOrEmpty(fileName) || !FILE_NAME.matcher(fileName).matches()
					|| !(fileName.endsWith(".whl") || fileName.endsWith(".tar.gz") || fileName.endsWith(".zip"))) {
				return Optional.empty();
			}
		}
		return Optional.of(new RegistryHashKey(Ecosystem.PYPI, null, name, version, fileName));
	}

	/** PEP 503: lower case, every run of {@code -}, {@code _} and {@code .} to one {@code -}. */
	static String pep503(String name) {
		return null == name ? null : name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
	}

	private static Optional<RegistryHashKey> maven(PackageURL p, Map<String, String> q) {
		return mavenParts(p.getNamespace(), p.getName(), p.getVersion(), q.get("classifier"),
				q.containsKey("type") ? q.get("type") : MAVEN_DEFAULT_EXTENSION);
	}

	private static Optional<RegistryHashKey> mavenParts(String groupId, String artifactId, String version,
			String classifier, String extension) {
		if (dotsOrEmpty(groupId) || dotsOrEmpty(artifactId) || dotsOrEmpty(version)) return Optional.empty();
		for (String segment : groupId.split("\\.", -1)) {
			if (segment.isEmpty()) return Optional.empty();
		}
		if (!MAVEN_PART.matcher(groupId).matches() || !MAVEN_PART.matcher(artifactId).matches()
				|| !MAVEN_VERSION.matcher(version).matches() || version.endsWith("-SNAPSHOT")) {
			return Optional.empty();
		}
		if (null != classifier && (dotsOrEmpty(classifier) || !MAVEN_CLASSIFIER.matcher(classifier).matches())) {
			return Optional.empty();
		}
		if (null == extension || !MAVEN_EXTENSIONS.contains(extension)) return Optional.empty();
		if (mavenFileName(artifactId, version, classifier, extension).length() > MAX_FILE_NAME) return Optional.empty();
		String selector = null == classifier && MAVEN_DEFAULT_EXTENSION.equals(extension) ? null
				: (null == classifier ? "" : classifier) + "." + extension;
		return Optional.of(new RegistryHashKey(Ecosystem.MAVEN, groupId, artifactId, version, selector));
	}
}
