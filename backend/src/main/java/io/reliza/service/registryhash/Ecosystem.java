/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The ecosystems whose registries publish a digest for every file they serve (FDAW-168 3.2): the purl type, the
 * registry name written in {@code record_data.registry} and the public default hosts a purl qualifier may name.
 */
public enum Ecosystem {
	NPM("npm", "npm", Set.of("registry.npmjs.org"), Set.of("registry.npmjs.org")),
	PYPI("pypi", "pypi", Set.of("pypi.org"), Set.of("files.pythonhosted.org")),
	MAVEN("maven", "maven-central", Set.of("repo1.maven.org", "repo.maven.apache.org"),
			Set.of("repo1.maven.org", "repo.maven.apache.org"));

	private final String purlType;
	private final String registry;
	private final Set<String> defaultMetadataHosts;
	private final Set<String> defaultFileHosts;

	Ecosystem(String purlType, String registry, Set<String> defaultMetadataHosts, Set<String> defaultFileHosts) {
		this.purlType = purlType;
		this.registry = registry;
		this.defaultMetadataHosts = defaultMetadataHosts;
		this.defaultFileHosts = defaultFileHosts;
	}

	/** The purl type and the lookup key's prefix. */
	public String purlType() { return purlType; }

	/** {@code npm}, {@code pypi} or {@code maven-central}. */
	public String registry() { return registry; }

	/** The public hosts a {@code repository_url} qualifier may name. */
	public Set<String> defaultMetadataHosts() { return defaultMetadataHosts; }

	/** The public hosts a {@code download_url} qualifier may name. */
	public Set<String> defaultFileHosts() { return defaultFileHosts; }

	/** The ecosystem whose {@link #registry()} is exactly {@code registry} (case-sensitive, as written); empty otherwise. */
	public static Optional<Ecosystem> ofRegistry(String registry) {
		if (null == registry) return Optional.empty();
		for (Ecosystem e : values()) {
			if (e.registry.equals(registry)) return Optional.of(e);
		}
		return Optional.empty();
	}

	/** The ecosystem of a purl type, case-insensitive. */
	public static Optional<Ecosystem> ofPurlType(String type) {
		if (null == type) return Optional.empty();
		String t = type.toLowerCase(Locale.ROOT);
		for (Ecosystem e : values()) {
			if (e.purlType.equals(t)) return Optional.of(e);
		}
		return Optional.empty();
	}
}
