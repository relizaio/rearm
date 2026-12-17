/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.EnumUtils;

import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceSupersession;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;

/**
 * "Latest" and the superseded mark of release links (TPF-352, design 3.5): one definition, one function. Pure
 * functions in the style of {@link ReleaseReferenceScopes}; nothing here reads the database.
 *
 * <p>{@link #reached} is the only place that compares lifecycles, {@link #NEWEST_FIRST} the only order and
 * {@link #latest} the only place that picks.
 */
public final class ReleaseReferenceSupersessions {

	private ReleaseReferenceSupersessions() {}

	/** The lifecycle names a release may have to count for any threshold: those that reach the lowest threshold. */
	static final List<String> COUNTED_LIFECYCLES = Arrays.stream(ReleaseLifecycle.values())
			.filter(l -> reached(l, ReleaseReferenceMinLifecycle.DRAFT)).map(Enum::name).toList();

	/**
	 * Whether a release at {@code have} counts for {@code threshold}: its maturity is at least the threshold's. A
	 * cancelled, rejected or pending release and an unknown lifecycle (null) reach none.
	 */
	static boolean reached(ReleaseLifecycle have, ReleaseReferenceMinLifecycle threshold) {
		return null != have && null != threshold
				&& ReleaseLifecycle.maturity(have) >= ReleaseLifecycle.maturity(threshold.lifecycle());
	}

	/**
	 * Newest first: a release with a line order before one without, the higher line order first (plain character
	 * order); then the later creation date; then the uuid as text, which makes the order total.
	 */
	static final Comparator<BranchReleaseMark> NEWEST_FIRST = Comparator
			.comparing(BranchReleaseMark::getLineOrder, Comparator.nullsLast(Comparator.<String>reverseOrder()))
			.thenComparing(BranchReleaseMark::getCreatedDate,
					Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
			.thenComparing(m -> String.valueOf(m.getUuid()));

	/** The first by {@link #NEWEST_FIRST} among the marks that reached the threshold; empty when none did. */
	static Optional<BranchReleaseMark> latest(Collection<BranchReleaseMark> newestPerLifecycle,
			ReleaseReferenceMinLifecycle threshold) {
		return newestPerLifecycle.stream()
				.filter(m -> reached(EnumUtils.getEnum(ReleaseLifecycle.class, m.getLifecycle()), threshold))
				.min(NEWEST_FIRST);
	}

	/**
	 * The mark of a release link: SUPERSEDED when the latest release of its source release's branch is another
	 * release that comes before the source in {@link #NEWEST_FIRST}; else CURRENT (a source that is itself newer
	 * than the latest, a draft above the assembled release for example, is not superseded).
	 */
	static ReleaseReferenceSupersession ofReleaseLink(BranchReleaseMark source,
			Optional<BranchReleaseMark> latestOfItsBranch) {
		if (latestOfItsBranch.isPresent() && !latestOfItsBranch.get().getUuid().equals(source.getUuid())
				&& NEWEST_FIRST.compare(latestOfItsBranch.get(), source) < 0) {
			return ReleaseReferenceSupersession.SUPERSEDED;
		}
		return ReleaseReferenceSupersession.CURRENT;
	}

	/**
	 * The mark of a branch link. Without a viewed release: CURRENT when it resolves, else NOT_IN_EFFECT. With
	 * {@code viewed}: CURRENT when the resolved release is the viewed one, SUPERSEDED when it comes before the viewed
	 * one in {@link #NEWEST_FIRST}, else NOT_IN_EFFECT (the viewed release is newer, or nothing resolves).
	 */
	static ReleaseReferenceSupersession ofBranchLink(Optional<BranchReleaseMark> resolved, BranchReleaseMark viewed) {
		if (resolved.isEmpty()) return ReleaseReferenceSupersession.NOT_IN_EFFECT;
		if (null == viewed) return ReleaseReferenceSupersession.CURRENT;
		if (resolved.get().getUuid().equals(viewed.getUuid())) return ReleaseReferenceSupersession.CURRENT;
		return NEWEST_FIRST.compare(resolved.get(), viewed) < 0 ? ReleaseReferenceSupersession.SUPERSEDED
				: ReleaseReferenceSupersession.NOT_IN_EFFECT;
	}
}
