/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.util.List;

import io.reliza.model.RegistryHashData.Hash;
import io.reliza.model.RegistryHashState;

/**
 * What one lookup found (FDAW-168 3.5): the state, and for FOUND the computed SHA-256 and SHA-512 and the file name;
 * for AMBIGUOUS the file count. {@code why} is for the log line only (a rule, a deadline, an algorithm and a URL),
 * never a registry body, and never shown to a user.
 */
public record LookupOutcome(RegistryHashState state, List<Hash> hashes, String file, Integer fileCount, String why) {

	public static LookupOutcome found(String sha256, String sha512, String file) {
		return new LookupOutcome(RegistryHashState.FOUND,
				List.of(new Hash("SHA-256", sha256), new Hash("SHA-512", sha512)), file, null, null);
	}

	public static LookupOutcome notFound(String why) {
		return new LookupOutcome(RegistryHashState.NOT_FOUND, null, null, null, why);
	}

	public static LookupOutcome failed(String why) {
		return new LookupOutcome(RegistryHashState.FAILED, null, null, null, why);
	}

	public static LookupOutcome tooLarge(String why) {
		return new LookupOutcome(RegistryHashState.TOO_LARGE, null, null, null, why);
	}

	public static LookupOutcome ambiguous(int fileCount) {
		return new LookupOutcome(RegistryHashState.AMBIGUOUS, null, null, fileCount, "several files, no file_name");
	}

	public static LookupOutcome mismatch(String why) {
		return new LookupOutcome(RegistryHashState.MISMATCH, null, null, null, why);
	}
}
