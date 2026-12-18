/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.reliza.model.RegistryHashData;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the support injection seam writes onto hashless nodes (FDAW-168 3.6, built as FDAW-208): the FOUND facts of the
 * cache by lookup key, with the organization's skip patterns and the installation's registry hosts, so the injector
 * computes each node's key with exactly the {@link RegistryHashKey#of} the queue and the fingerprint use. A node whose
 * key is skipped now gets nothing, even when a fact was fetched for it earlier (T-4 (f)).
 *
 * @param byLookupKey  the FOUND facts, by {@link RegistryHashKey#lookupKey}
 * @param skipPatterns the organization's skip patterns, read now
 * @param hosts        the registry hosts a purl qualifier may name
 */
public record RegistryHashFacts(Map<String, Fact> byLookupKey, List<String> skipPatterns, RegistryHosts hosts) {

	/**
	 * One FOUND row as the injector writes it: ReARM's own hashes of the registry's file (CycloneDX names, SHA-256 then
	 * SHA-512), the registry ({@code npm}, {@code pypi}, {@code maven-central}), whether a configured mirror served it,
	 * the file name and when it was fetched and checked (RFC 3339 UTC).
	 */
	public record Fact(List<RegistryHashData.Hash> hashes, String registry, boolean mirror, String file,
			String fetchedAt) {

		public Fact {
			hashes = null == hashes ? List.of() : List.copyOf(hashes);
		}

		/** The fact of a FOUND row's data, or empty when it carries no hash, registry, file or instant. */
		public static Optional<Fact> of(RegistryHashData data) {
			if (null == data || null == data.hashes() || data.hashes().isEmpty() || null == data.registry()
					|| null == data.file() || null == data.fetchedAt()) {
				return Optional.empty();
			}
			return Optional.of(new Fact(data.hashes(), data.registry(), Boolean.TRUE.equals(data.mirror()),
					data.file(), data.fetchedAt()));
		}
	}

	private static final RegistryHashFacts NONE = new RegistryHashFacts(Map.of(), List.of(), RegistryHosts.defaults());

	public RegistryHashFacts {
		byLookupKey = null == byLookupKey ? Map.of() : Map.copyOf(byLookupKey);
		skipPatterns = null == skipPatterns ? List.of() : List.copyOf(skipPatterns);
		hosts = null == hosts ? RegistryHosts.defaults() : hosts;
	}

	/** No fact: what a seam with either switch off passes, and what the existing overloads pass. */
	public static RegistryHashFacts none() {
		return NONE;
	}

	public boolean isEmpty() {
		return byLookupKey.isEmpty();
	}

	/** The fact for {@code component}: its {@link RegistryHashKey#of} key with the patterns and hosts, then the map. */
	public Optional<Fact> factFor(ObjectNode component) {
		if (byLookupKey.isEmpty()) return Optional.empty();
		return RegistryHashKey.of(component, skipPatterns, hosts).map(k -> byLookupKey.get(k.lookupKey()));
	}
}
