/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Every URL the registry hash lookups send, built and checked (FDAW-168 3.5, rounds 3 and 4). Built URLs come from a
 * configured base and the validated parts of a {@link RegistryHashKey}, one {@link URLEncoder}-encoded path segment
 * per part. {@link #check} is applied to every URL before it is sent, built ones and the ones a registry returns
 * alike; a refusal means nothing is sent and the row is FAILED.
 */
public final class RegistryUrls {

	/** Every public default host: {@code http} is refused for them at startup. */
	static final Set<String> PUBLIC_HOSTS = Set.of("registry.npmjs.org", "pypi.org", "files.pythonhosted.org",
			"repo1.maven.org", "repo.maven.apache.org");

	/**
	 * The one exception of step 2: a built npm metadata URL's first segment, a scoped name as {@link #npmVersion} encodes
	 * it. Scope and name each follow the 3.2 scoped-name grammar {@code [a-z0-9-~][a-z0-9-._~]*} as {@link #enc} writes
	 * it ({@code ~} as {@code %7E}), so neither can start with {@code .} or be dots only (FDAW-207 r2, T-2:
	 * {@code %40..%2F..} is refused).
	 */
	private static final String NPM_SCOPED_PART = "(?:[a-z0-9-]|%7[Ee])(?:[a-z0-9._-]|%7[Ee])*";
	private static final Pattern NPM_SCOPED_SEGMENT = Pattern
			.compile("%40" + NPM_SCOPED_PART + "%2[Ff]" + NPM_SCOPED_PART);

	/** Path text refused anywhere, either case: encoded {@code %}, encoded {@code ;}, then the encoded separators. */
	private static final List<String> ALWAYS_REFUSED = List.of("%25", "%3b");
	private static final List<String> ENCODED_SEPARATORS = List.of("%2e", "%2f", "%5c");

	private RegistryUrls() {}

	// ------------------------------------------------------------------ building

	/** npm: {@code {base}/{name}/{version}}, a scoped name as one segment {@code %40scope%2Fname}. */
	public static URI npmVersion(RegistryBase base, RegistryHashKey key) {
		String name = null == key.namespace() ? enc(key.name())
				: enc(key.namespace()) + "%2F" + enc(key.name());
		return fromEncoded(base, List.of(name, enc(key.version())));
	}

	/** PyPI: {@code {base}/pypi/{name}/{version}/json}. */
	public static URI pypiJson(RegistryBase base, RegistryHashKey key) {
		return fromEncoded(base, List.of("pypi", enc(key.name()), enc(key.version()), "json"));
	}

	/** Maven: {@code {base}/{groupId, . as /}/{artifactId}/{version}/{artifactId}-{version}[-{classifier}].{ext}}. */
	public static URI mavenFile(RegistryBase base, RegistryHashKey key) {
		List<String> segments = new ArrayList<>();
		for (String piece : key.namespace().split("\\.", -1)) segments.add(enc(piece));
		segments.add(enc(key.name()));
		segments.add(enc(key.version()));
		segments.add(enc(key.mavenFileName()));
		return fromEncoded(base, segments);
	}

	/** A Maven checksum file: the file's URL plus {@code .sha1}, {@code .sha256} or {@code .sha512}. */
	public static URI mavenChecksum(URI file, String extension) {
		return URI.create(file.toString() + "." + extension);
	}

	/**
	 * A URL from raw parts, each encoded as one segment, with no {@link RegistryHashKey} in between. Only for tests
	 * that show {@link #check} refuses what a key could never give.
	 */
	static URI fromParts(RegistryBase base, List<String> parts) {
		return fromEncoded(base, parts.stream().map(RegistryUrls::enc).toList());
	}

	private static URI fromEncoded(RegistryBase base, List<String> encodedSegments) {
		return URI.create(base.prefixUrl() + String.join("/", encodedSegments));
	}

	static String enc(String part) {
		return URLEncoder.encode(part, StandardCharsets.UTF_8);
	}

	// ------------------------------------------------------------------ checking

	/** A returned URL as text: parsed, then {@link #check}ed; a text that does not parse is refused. */
	public static Optional<String> check(String candidate, RegistryBase base, boolean built) {
		if (null == candidate) return Optional.of("no URL");
		try {
			return check(new URI(candidate), base, built);
		} catch (URISyntaxException e) {
			return Optional.of("not a URL (step 1)");
		}
	}

	/**
	 * Empty when {@code candidate} may be sent under {@code base}, else the rule it breaks:
	 * <ol>
	 * <li>absolute, no user info, query or fragment;</li>
	 * <li>its raw path after the base's path has no empty, {@code .} or {@code ..} segment and no {@code %2E},
	 * {@code %2F} or {@code %5C} (either case), except a built npm metadata URL's first segment
	 * {@code %40<scope>%2F<name>}; and no {@code ;}, {@code %25} or {@code %3B} anywhere, with no exception;</li>
	 * <li>{@code normalize()} leaves it unchanged;</li>
	 * <li>scheme, host and effective port equal the base's, and the path starts with the base's path prefix.</li>
	 * </ol>
	 */
	public static Optional<String> check(URI candidate, RegistryBase base, boolean built) {
		if (null == candidate || !candidate.isAbsolute() || null == candidate.getHost()) {
			return Optional.of("not an absolute URL with a host (step 1)");
		}
		if (null != candidate.getRawUserInfo() || null != candidate.getRawQuery()
				|| null != candidate.getRawFragment()) {
			return Optional.of("user info, query or fragment (step 1)");
		}
		String scheme = candidate.getScheme().toLowerCase(Locale.ROOT);
		String host = candidate.getHost().toLowerCase(Locale.ROOT);
		if (!scheme.equals(base.scheme()) || !host.equals(base.host())
				|| effectivePort(scheme, candidate.getPort()) != base.port()) {
			return Optional.of("another scheme, host or port than the base (step 4)");
		}
		String rawPath = null == candidate.getRawPath() ? "" : candidate.getRawPath();
		if (!rawPath.startsWith(base.pathPrefix())) return Optional.of("outside the base path (step 4)");
		String remainder = rawPath.substring(base.pathPrefix().length());
		Optional<String> pathRefusal = pathRefusal(remainder, built && Ecosystem.NPM == base.ecosystem());
		if (pathRefusal.isPresent()) return pathRefusal.map(r -> r + " (step 2)");
		if (!candidate.normalize().equals(candidate)) return Optional.of("normalizing would change it (step 3)");
		return Optional.empty();
	}

	/**
	 * Step 2 over a raw path (without its leading {@code /}): empty when every segment is non-empty, not {@code .}
	 * or {@code ..}, and holds no {@code %2E}, {@code %2F}, {@code %5C}, {@code %25}, {@code %3B} or {@code ;}.
	 * With {@code npmScopedFirst} the first segment may instead be exactly an encoded scoped name.
	 */
	static Optional<String> pathRefusal(String rawPathWithoutLeadingSlash, boolean npmScopedFirst) {
		if (rawPathWithoutLeadingSlash.indexOf(';') >= 0) return Optional.of("holds a ; path parameter");
		String lower = rawPathWithoutLeadingSlash.toLowerCase(Locale.ROOT);
		for (String refused : ALWAYS_REFUSED) {
			if (lower.contains(refused)) return Optional.of("holds " + refused.toUpperCase(Locale.ROOT));
		}
		String[] segments = rawPathWithoutLeadingSlash.split("/", -1);
		for (int i = 0; i < segments.length; i++) {
			String s = segments[i];
			if (s.isEmpty()) return Optional.of("has an empty segment");
			if (".".equals(s) || "..".equals(s)) return Optional.of("has a dot segment");
			if (0 == i && npmScopedFirst && NPM_SCOPED_SEGMENT.matcher(s).matches()) continue;
			String l = s.toLowerCase(Locale.ROOT);
			for (String sep : ENCODED_SEPARATORS) {
				if (l.contains(sep)) return Optional.of("holds an encoded " + sep.toUpperCase(Locale.ROOT));
			}
		}
		return Optional.empty();
	}

	static int effectivePort(String scheme, int port) {
		if (port >= 0) return port;
		return "http".equals(scheme) ? 80 : 443;
	}

	/** The raw last path segment of a file URL; {@link RegistryLookup#fileName} decodes and checks it. */
	static String lastSegment(URI uri) {
		String p = null == uri.getRawPath() ? "" : uri.getRawPath();
		int slash = p.lastIndexOf('/');
		return slash < 0 ? p : p.substring(slash + 1);
	}
}
