/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import io.reliza.service.registryhash.RegistryExchanges.Failed;
import io.reliza.service.registryhash.RegistryHttp.Answer;

/**
 * Maven (FDAW-168 3.5): {@code GET {maven}/{groupId as path}/{artifactId}/{version}/{artifactId}-{version}[-{classifier}].{ext}}
 * (404: NOT_FOUND), then the same path plus {@code .sha1} (required: 404 is FAILED), {@code .sha256} and
 * {@code .sha512} (404 ignored); each is the first whitespace-separated token, hex of its length, and every one
 * fetched must equal the computed digest.
 */
public final class MavenLookup implements RegistryLookup {

	/** Checksum file extension to the Java algorithm name and the hex length. */
	private static final Map<String, Object[]> CHECKSUMS = new LinkedHashMap<>();
	static {
		CHECKSUMS.put("sha1", new Object[] {"SHA-1", 40});
		CHECKSUMS.put("sha256", new Object[] {"SHA-256", 64});
		CHECKSUMS.put("sha512", new Object[] {"SHA-512", 128});
	}

	@Override
	public LookupOutcome lookUp(RegistryHashKey key, RegistryExchanges ex) throws Failed {
		RegistryBase base = ex.bases().metadata(Ecosystem.MAVEN);
		URI fileUrl = RegistryUrls.mavenFile(base, key);
		String fileName = RegistryLookup.fileName(fileUrl, true);
		Answer file = ex.file(fileUrl, base, true);
		if (404 == file.status()) return LookupOutcome.notFound("file 404");
		if (file.body().tooLarge()) return LookupOutcome.tooLarge("file over the file cap");
		for (Map.Entry<String, Object[]> c : CHECKSUMS.entrySet()) {
			String algorithm = (String) c.getValue()[0];
			int length = (Integer) c.getValue()[1];
			URI sumUrl = RegistryUrls.mavenChecksum(fileUrl, c.getKey());
			Answer sum = ex.metadata(sumUrl, base, true);
			if (404 == sum.status()) {
				if ("sha1".equals(c.getKey())) throw new Failed(".sha1 404");
				continue;
			}
			if (sum.body().tooLarge()) return LookupOutcome.tooLarge("." + c.getKey() + " over the metadata cap");
			String text = new String(sum.body().bytes(), StandardCharsets.US_ASCII).trim();
			String token = text.isEmpty() ? "" : text.split("\\s+", 2)[0];
			if (token.length() != length || !RegistryLookup.HEX.matcher(token).matches()) {
				throw new Failed("." + c.getKey() + " does not parse");
			}
			if (!RegistryLookup.equalHex(token, file.body().digests().get(algorithm))) {
				return LookupOutcome.mismatch(algorithm + " at " + fileUrl);
			}
		}
		return RegistryLookup.found(file.body(), fileName);
	}
}
