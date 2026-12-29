/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import io.reliza.service.registryhash.RegistryExchanges.Failed;
import io.reliza.service.registryhash.RegistryHttp.Answer;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * npm (FDAW-168 3.5): {@code GET {npm}/{name}/{version}} (the version document, not the packument); its
 * {@code dist.tarball} is checked against the same base and downloaded; every digest of {@code dist.integrity}
 * ({@code sha512-}, {@code sha384-}, {@code sha256-}, {@code sha1-}, base64) and {@code dist.shasum} (SHA-1 hex) must
 * equal the computed one, and at least one must be published.
 */
public final class NpmLookup implements RegistryLookup {

	private static final Map<String, String> INTEGRITY_ALGORITHMS = Map.of("sha512", "SHA-512", "sha384", "SHA-384",
			"sha256", "SHA-256", "sha1", "SHA-1");

	/** One published digest: the Java algorithm name and lower-case hex. */
	record Published(String algorithm, String hex) {}

	@Override
	public LookupOutcome lookUp(RegistryHashKey key, RegistryExchanges ex) throws Failed {
		RegistryBase base = ex.bases().metadata(Ecosystem.NPM);
		Answer meta = ex.metadata(RegistryUrls.npmVersion(base, key), base, true);
		if (404 == meta.status()) return LookupOutcome.notFound("version document 404");
		if (meta.body().tooLarge()) return LookupOutcome.tooLarge("version document over the metadata cap");
		JsonNode dist = RegistryLookup.json(meta).get("dist");
		if (null == dist || !dist.isObject()) throw new Failed("no dist");
		JsonNode tarball = dist.get("tarball");
		if (null == tarball || !tarball.isTextual()) throw new Failed("no dist.tarball");
		List<Published> published = published(dist);
		if (published.isEmpty()) throw new Failed("neither dist.integrity nor dist.shasum");
		URI fileUrl;
		try {
			fileUrl = new URI(tarball.asText());
		} catch (URISyntaxException e) {
			throw new Failed("URL refused: not a URL (step 1)");
		}
		RegistryBase files = ex.bases().files(Ecosystem.NPM);
		Optional<String> refused = RegistryUrls.check(fileUrl, files, false);
		if (refused.isPresent()) throw new Failed("URL refused: " + refused.get());
		String fileName = RegistryLookup.fileName(fileUrl, false);
		Answer file = ex.file(fileUrl, files, false);
		if (404 == file.status()) return LookupOutcome.notFound("tarball 404");
		if (file.body().tooLarge()) return LookupOutcome.tooLarge("tarball over the file cap");
		for (Published p : published) {
			if (!RegistryLookup.equalHex(p.hex(), file.body().digests().get(p.algorithm()))) {
				return LookupOutcome.mismatch(p.algorithm() + " at " + fileUrl);
			}
		}
		return RegistryLookup.found(file.body(), fileName);
	}

	/** Every digest {@code dist} publishes; an entry that does not decode ends FAILED. */
	static List<Published> published(JsonNode dist) throws Failed {
		List<Published> out = new ArrayList<>();
		JsonNode integrity = dist.get("integrity");
		if (null != integrity && integrity.isTextual()) {
			for (String entry : integrity.asText().trim().split("\\s+")) {
				if (entry.isEmpty()) continue;
				int dash = entry.indexOf('-');
				if (dash <= 0) throw new Failed("dist.integrity entry does not parse");
				String alg = INTEGRITY_ALGORITHMS.get(entry.substring(0, dash));
				if (null == alg) continue;
				String b64 = entry.substring(dash + 1);
				int option = b64.indexOf('?');
				if (option >= 0) b64 = b64.substring(0, option);
				try {
					out.add(new Published(alg, HexFormat.of().formatHex(Base64.getDecoder().decode(b64))));
				} catch (IllegalArgumentException e) {
					throw new Failed("dist.integrity entry does not decode");
				}
			}
		}
		JsonNode shasum = dist.get("shasum");
		if (null != shasum && shasum.isTextual()) {
			String hex = shasum.asText().trim();
			if (hex.length() != 40 || !RegistryLookup.HEX.matcher(hex).matches()) throw new Failed("dist.shasum");
			out.add(new Published("SHA-1", hex));
		}
		return out;
	}
}
