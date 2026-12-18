/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/**
 * One configured registry base URL (FDAW-168 3.9), parsed and validated once: its scheme, host and effective port,
 * and its path taken with a trailing {@code /} (an empty path is {@code /}), the prefix every URL sent under it must
 * start with (3.5 check step 4). {@code isDefault} is true when it is the public default, false for a mirror.
 */
public record RegistryBase(Ecosystem ecosystem, String scheme, String host, int port, String pathPrefix,
		boolean isDefault) {

	/**
	 * Parses and validates {@code url}, the value of {@code property}: {@code https}, or {@code http} only when the
	 * host is not one of the public defaults; a host; no user info, query or fragment; and a path that passes
	 * {@link RegistryUrls#pathRefusal} (no empty, {@code .} or {@code ..} segment except one trailing {@code /}, no
	 * {@code %2E}, {@code %2F}, {@code %5C}, {@code %25}, {@code %3B} or {@code ;}) and that {@code normalize()}
	 * leaves unchanged.
	 *
	 * @throws IllegalStateException naming the property when any rule fails
	 */
	public static RegistryBase parse(String property, String url, Ecosystem ecosystem, String defaultUrl) {
		if (null == url || url.isBlank()) throw refused(property, "is empty");
		URI uri;
		try {
			uri = new URI(url.trim());
		} catch (URISyntaxException e) {
			throw refused(property, "is not a URL");
		}
		String scheme = null == uri.getScheme() ? null : uri.getScheme().toLowerCase(Locale.ROOT);
		String host = null == uri.getHost() ? null : uri.getHost().toLowerCase(Locale.ROOT);
		if (null == host || !uri.isAbsolute()) throw refused(property, "has no host");
		if (null != uri.getRawUserInfo()) throw refused(property, "carries user info");
		if (null != uri.getRawQuery()) throw refused(property, "carries a query");
		if (null != uri.getRawFragment()) throw refused(property, "carries a fragment");
		boolean publicHost = ecosystem.defaultMetadataHosts().contains(host) || ecosystem.defaultFileHosts().contains(host)
				|| RegistryUrls.PUBLIC_HOSTS.contains(host);
		if (!"https".equals(scheme) && !("http".equals(scheme) && !publicHost)) {
			throw refused(property, "must be https (http only for a host other than the public registries)");
		}
		String rawPath = null == uri.getRawPath() ? "" : uri.getRawPath();
		String prefix = rawPath.isEmpty() ? "/" : rawPath.endsWith("/") ? rawPath : rawPath + "/";
		String inner = prefix.length() <= 1 ? "" : prefix.substring(1, prefix.length() - 1);
		if (!inner.isEmpty()) {
			Optional<String> pathRefusal = RegistryUrls.pathRefusal(inner, false);
			if (pathRefusal.isPresent()) throw refused(property, "has a path that " + pathRefusal.get());
		}
		if (!uri.normalize().equals(uri)) throw refused(property, "has a path that normalizing would change");
		int port = RegistryUrls.effectivePort(scheme, uri.getPort());
		boolean isDefault = null != defaultUrl && defaultUrl.equals(url.trim());
		return new RegistryBase(ecosystem, scheme, host, port, prefix, isDefault);
	}

	/** The base as a URL prefix: scheme, host, the port when not the scheme's default, and the path prefix. */
	public String prefixUrl() {
		boolean defaultPort = port == RegistryUrls.effectivePort(scheme, -1);
		return scheme + "://" + host + (defaultPort ? "" : ":" + port) + pathPrefix;
	}

	private static IllegalStateException refused(String property, String why) {
		return new IllegalStateException("relizaprops.registryHashes." + property + " " + why);
	}
}
