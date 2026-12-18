/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import io.reliza.common.Utils;
import io.reliza.service.registryhash.CappedDigestingSubscriber.Body;
import io.reliza.service.registryhash.RegistryExchanges.Failed;
import io.reliza.service.registryhash.RegistryHttp.Answer;
import tools.jackson.databind.JsonNode;

/**
 * One ecosystem's lookup (FDAW-168 3.5): from a validated key to an outcome, every exchange through
 * {@link RegistryExchanges}. Implementations never return a registry's text; a {@link Failed} thrown by an exchange
 * becomes FAILED.
 */
public interface RegistryLookup {

	Pattern HEX = Pattern.compile("[0-9a-fA-F]+");

	LookupOutcome lookUp(RegistryHashKey key, RegistryExchanges ex) throws Failed;

	/** The lookup for {@code e}. */
	static RegistryLookup of(Ecosystem e) {
		return switch (e) {
			case NPM -> new NpmLookup();
			case PYPI -> new PypiLookup();
			case MAVEN -> new MavenLookup();
		};
	}

	/** A metadata body as JSON; an unparseable one ends FAILED. */
	static JsonNode json(Answer a) throws Failed {
		try {
			JsonNode n = Utils.OM.readTree(a.body().bytes());
			if (null == n || !n.isObject()) throw new Failed("the answer is not a JSON object");
			return n;
		} catch (RuntimeException e) {
			throw new Failed("the answer does not parse as JSON");
		}
	}

	/** A file outcome from its computed digests: FOUND with SHA-256 and SHA-512, the file name checked. */
	static LookupOutcome found(Body file, String fileName) {
		Map<String, String> d = file.digests();
		return LookupOutcome.found(d.get("SHA-256"), d.get("SHA-512"), fileName);
	}

	/**
	 * The stored file name: the URL's last segment, percent-decoded (FDAW-207 r2, T-3: a maven version {@code 1.0+b}
	 * is built as {@code d-1.0%2Bb.jar} and its file is {@code d-1.0+b.jar}), which must match
	 * {@link RegistryHashKey#FILE_NAME}. A literal {@code +} stays a {@code +}; an escape that does not decode is refused.
	 * A refused name of a URL ReARM {@code built} from the key is ReARM's own refusal; of a URL the registry returned
	 * (npm {@code dist.tarball}, pypi {@code urls[].url}) it is the registry failing, and counts (FDAW-207 r4, T-5).
	 */
	static String fileName(URI fileUrl, boolean built) throws Failed {
		String name;
		try {
			name = URLDecoder.decode(RegistryUrls.lastSegment(fileUrl).replace("+", "%2B"), StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			throw fileNameRefused(built);
		}
		if (!RegistryHashKey.FILE_NAME.matcher(name).matches() || RegistryHashKey.dotsOrEmpty(name)) {
			throw fileNameRefused(built);
		}
		return name;
	}

	private static Failed fileNameRefused(boolean built) {
		return built ? Failed.refused("file name refused") : new Failed("file name refused");
	}

	/** Whether the hex digests are equal, case-insensitive. */
	static boolean equalHex(String published, String computed) {
		return null != published && null != computed
				&& published.toLowerCase(Locale.ROOT).equals(computed.toLowerCase(Locale.ROOT));
	}
}
