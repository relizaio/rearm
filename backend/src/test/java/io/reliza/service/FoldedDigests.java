/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;

import io.reliza.repositories.ArtifactCanonicalMapRepository;

/**
 * SAFE-12 test helper (architecture section 4 preamble, F-9): draws digests whose content keys'
 * folded advisory lock values (REQ-1223) satisfy a constraint, computing each value in SQL with the
 * production query, so a test that names, compares or orders lock values is deterministic.
 */
final class FoldedDigests {

	private static final int MAX_DRAWS = 10_000;

	private FoldedDigests() {}

	/** A drawn digest and the folded lock value of its content key in the org. */
	record Drawn(String digest, int value) {}

	/** The folded lock value of {@code digest}'s content key in {@code org}. */
	static int valueOf(ArtifactCanonicalMapRepository repository, UUID org, String digest) {
		return repository.contentLockValues(org.toString(),
				new String[] { CanonicalContentLocks.digestKey(org, digest) }).get(0);
	}

	/** {@code n} digests with pairwise distinct folded values. */
	static List<Drawn> pick(ArtifactCanonicalMapRepository repository, UUID org, int n) {
		return pick(repository, org, n, (drawn, candidate) -> drawn.stream().noneMatch(d -> d.value() == candidate.value()));
	}

	/**
	 * {@code n} digests, each candidate accepted when {@code constraint} holds for the ones drawn so
	 * far and the candidate.
	 */
	static List<Drawn> pick(ArtifactCanonicalMapRepository repository, UUID org, int n,
			BiPredicate<List<Drawn>, Drawn> constraint) {
		List<Drawn> drawn = new ArrayList<>();
		for (int i = 0; i < MAX_DRAWS && drawn.size() < n; i++) {
			String d = "folded-" + UUID.randomUUID();
			Drawn candidate = new Drawn(d, valueOf(repository, org, d));
			if (constraint.test(drawn, candidate)) drawn.add(candidate);
		}
		if (drawn.size() < n) throw new IllegalStateException("could not draw " + n + " digests under the constraint");
		return drawn;
	}
}
