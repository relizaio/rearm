/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.reliza.service.registryhash.RegistryExchanges.Failed;
import io.reliza.service.registryhash.RegistryHttp.Answer;
import tools.jackson.databind.JsonNode;

/**
 * PyPI (FDAW-168 3.5): {@code GET {pypi}/pypi/{name}/{version}/json}; from {@code urls[]} the entry whose
 * {@code filename} equals the {@code file_name} qualifier, or the only entry (several and no qualifier: AMBIGUOUS
 * with the count, no file request; no match: NOT_FOUND). Its {@code url} is checked against the files base and
 * downloaded; {@code digests.sha256} must be present and equal (md5 and blake2b_256 are not checked).
 */
public final class PypiLookup implements RegistryLookup {

	@Override
	public LookupOutcome lookUp(RegistryHashKey key, RegistryExchanges ex) throws Failed {
		RegistryBase base = ex.bases().metadata(Ecosystem.PYPI);
		Answer meta = ex.metadata(RegistryUrls.pypiJson(base, key), base, true);
		if (404 == meta.status()) return LookupOutcome.notFound("JSON 404");
		if (meta.body().tooLarge()) return LookupOutcome.tooLarge("JSON over the metadata cap");
		JsonNode urls = RegistryLookup.json(meta).get("urls");
		if (null == urls || !urls.isArray()) throw new Failed("no urls");
		List<JsonNode> entries = new ArrayList<>();
		urls.forEach(entries::add);
		JsonNode entry;
		if (null != key.pypiFileName()) {
			entry = entries.stream().filter(e -> e.isObject() && null != e.get("filename") && e.get("filename").isTextual()
					&& key.pypiFileName().equals(e.get("filename").asText())).findFirst().orElse(null);
			if (null == entry) return LookupOutcome.notFound("no file of that file_name");
		} else if (entries.isEmpty()) {
			return LookupOutcome.notFound("no file");
		} else if (entries.size() > 1) {
			return LookupOutcome.ambiguous(entries.size());
		} else {
			entry = entries.get(0);
		}
		JsonNode url = entry.get("url");
		if (null == url || !url.isTextual()) throw new Failed("no url");
		JsonNode digests = entry.get("digests");
		JsonNode sha256 = null == digests ? null : digests.get("sha256");
		if (null == sha256 || !sha256.isTextual() || sha256.asText().length() != 64
				|| !RegistryLookup.HEX.matcher(sha256.asText()).matches()) {
			throw new Failed("no digests.sha256");
		}
		URI fileUrl;
		try {
			fileUrl = new URI(url.asText());
		} catch (URISyntaxException e) {
			throw new Failed("URL refused: not a URL (step 1)");
		}
		RegistryBase files = ex.bases().files(Ecosystem.PYPI);
		Optional<String> refused = RegistryUrls.check(fileUrl, files, false);
		if (refused.isPresent()) throw new Failed("URL refused: " + refused.get());
		String fileName = RegistryLookup.fileName(fileUrl, false);
		Answer file = ex.file(fileUrl, files, false);
		if (404 == file.status()) return LookupOutcome.notFound("file 404");
		if (file.body().tooLarge()) return LookupOutcome.tooLarge("file over the file cap");
		if (!RegistryLookup.equalHex(sha256.asText(), file.body().digests().get("SHA-256"))) {
			return LookupOutcome.mismatch("SHA-256 at " + fileUrl);
		}
		return RegistryLookup.found(file.body(), fileName);
	}
}
