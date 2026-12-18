/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code registry_hashes.record_data} (FDAW-168 3.3). {@code hashes} are ReARM's own SHA-256 and SHA-512 of the
 * registry's file (CycloneDX algorithm names, lower-case hex), set only on FOUND; {@code registry} is {@code npm},
 * {@code pypi} or {@code maven-central}; {@code mirror} is true when a configured base other than the public default
 * served it; {@code file} is the file name; {@code fetchedAt} RFC 3339 UTC; {@code fileCount} only on a pypi
 * AMBIGUOUS. Every field is boxed and may be absent: an empty object is a PENDING row.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record RegistryHashData(List<Hash> hashes, String registry, Boolean mirror, String file, String fetchedAt,
		Integer fileCount) implements Serializable {

	/** One hash, as CycloneDX writes it: {@code alg} (SHA-256, SHA-512) and lower-case hex {@code content}. */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Hash(String alg, String content) implements Serializable {}

	public RegistryHashData {
		hashes = null == hashes ? null : List.copyOf(hashes);
	}

	public static RegistryHashData empty() {
		return new RegistryHashData(null, null, null, null, null, null);
	}
}
