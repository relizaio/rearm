/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.repositories.ArtifactCanonicalMapRepository;

/**
 * The content keys of the SBOM canonical lock protocol (SAFE-12, architecture 3.6) and the one
 * helper every SAFE-12 transaction takes them through.
 *
 * <p>Global order: A (advisory namespace 61, these keys), then B (at most one
 * artifact_canonical_map row, FOR UPDATE or the insert), then C (release_artifact_index rows),
 * then D (artifact_sbom_components rows), then E (sbom_components rows), then F (the release's own
 * releases row). Every SAFE-12 transaction calls {@link #lockAll} or {@link #lockKeys} first, with
 * all its keys at once, and never takes an A lock after a row lock. The locks are taken in
 * ascending lock value with duplicates removed: two key strings can hash in either order relative
 * to their text and two can share a value, so sorting the values actually locked makes the order
 * total, and a shared value only serializes more.
 *
 * <p>Content keys: {@code org|digest} for recorded or derived content, {@code org|canonical:<uuid>}
 * for an undecidable legacy canonical. Every transaction works in one org, so its values lie in
 * the org's band and there are at most {@link #SLOTS_PER_ORG} of them (REQ-1223).
 */
@Component
public class CanonicalContentLocks {

	/**
	 * Lock values per org band (REQ-1223): the low four bits of a key's hashtext. Tied to the
	 * literals {@code & -16} and {@code & 15} of ArtifactCanonicalMapRepository.contentLockValues;
	 * change both together. 16 keeps one transaction within the default max_locks_per_transaction
	 * together with its relation locks (architecture 3.6.1).
	 */
	public static final int SLOTS_PER_ORG = 16;

	private final ArtifactCanonicalMapRepository repository;

	CanonicalContentLocks(ArtifactCanonicalMapRepository repository) {
		this.repository = repository;
	}

	/** The content key of recorded or derived content {@code digest} in {@code org}. */
	public static String digestKey(UUID org, String digest) {
		return org + "|" + Objects.requireNonNull(digest);
	}

	/** The content key of an undecidable legacy canonical. */
	public static String canonicalKey(UUID org, UUID canonical) {
		return org + "|canonical:" + Objects.requireNonNull(canonical);
	}

	/**
	 * Take the content keys of the given digests and undecidable legacy canonicals, in ascending
	 * lock value, once per distinct value. Must run inside the caller's transaction, before any row
	 * lock or write.
	 */
	public void lockAll(UUID org, Collection<String> digests, Collection<UUID> legacyCanonicals) {
		Set<String> keys = new LinkedHashSet<>();
		if (digests != null) {
			for (String d : digests) if (d != null) keys.add(digestKey(org, d));
		}
		if (legacyCanonicals != null) {
			for (UUID c : legacyCanonicals) if (c != null) keys.add(canonicalKey(org, c));
		}
		lockKeys(org, keys);
	}

	/** As {@link #lockAll}, over content keys already built ({@link #digestKey}, {@link #canonicalKey}). */
	public void lockKeys(UUID org, Collection<String> keys) {
		if (keys == null || keys.isEmpty()) return;
		List<Integer> values = repository.contentLockValues(org.toString(),
				keys.stream().filter(Objects::nonNull).distinct().toArray(String[]::new));
		int ns = AdvisoryLockKey.SBOM_CANONICAL_CONTENT.getQueryVal();
		for (Integer v : values) {
			repository.lockContentValue(ns, v);
		}
	}
}
