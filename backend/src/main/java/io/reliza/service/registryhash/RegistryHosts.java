/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Per ecosystem, the hosts a purl qualifier may name (FDAW-168 3.2 rule 4): the public defaults plus the configured
 * metadata base's host ({@code repository_url}) and the configured file base's host ({@code download_url}). Built
 * from the configured bases; all hosts lower case.
 */
public final class RegistryHosts {

	private final Map<Ecosystem, Set<String>> metadata = new EnumMap<>(Ecosystem.class);
	private final Map<Ecosystem, Set<String>> files = new EnumMap<>(Ecosystem.class);

	private RegistryHosts() {}

	/** The public defaults only. */
	public static RegistryHosts defaults() {
		RegistryHosts h = new RegistryHosts();
		for (Ecosystem e : Ecosystem.values()) {
			h.metadata.put(e, lower(e.defaultMetadataHosts()));
			h.files.put(e, lower(e.defaultFileHosts()));
		}
		return h;
	}

	/** The defaults plus each configured base's host. */
	public static RegistryHosts of(RegistryBases bases) {
		RegistryHosts h = defaults();
		for (Ecosystem e : Ecosystem.values()) {
			h.metadata.get(e).add(bases.metadata(e).host());
			h.files.get(e).add(bases.files(e).host());
		}
		return h;
	}

	public boolean metadataHost(Ecosystem e, String host) {
		return null != host && metadata.get(e).contains(host.toLowerCase(Locale.ROOT));
	}

	public boolean fileHost(Ecosystem e, String host) {
		return null != host && files.get(e).contains(host.toLowerCase(Locale.ROOT));
	}

	private static Set<String> lower(Set<String> hosts) {
		Set<String> out = new HashSet<>();
		hosts.forEach(x -> out.add(x.toLowerCase(Locale.ROOT)));
		return out;
	}
}
