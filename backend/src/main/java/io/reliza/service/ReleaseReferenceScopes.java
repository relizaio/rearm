/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.EnumUtils;

import io.reliza.common.VersRanges.ReleaseRange;
import io.reliza.common.VersRanges.ReleaseRange.Membership;
import io.reliza.common.VersRanges.ReleaseRange.Reading;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseReferenceScopeState;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;

/**
 * The scope of a live release reference: which releases of its target component it reaches now (TPF-306, design
 * 3.7). Pure functions over what the caller read; nothing here reads the database.
 */
public final class ReleaseReferenceScopes {

	private ReleaseReferenceScopes() {}

	/**
	 * The scope of a range over a component's releases, newest first. The first {@code scanLimit} releases are
	 * tested; the newest {@code listLimit} of those inside are listed. PARTIAL when the list holds more than
	 * {@code scanLimit} releases (the finder is asked for one more); SCHEME_CHANGED for a range of another scheme and
	 * UNREADABLE for any other unreadable range, both with nothing tested.
	 */
	public static ReleaseReferenceView.Scope evaluate(ReleaseRange range, List<? extends ReleaseMark> newestFirst,
			int scanLimit, int listLimit) {
		if (!range.readable()) {
			ReleaseReferenceScopeState state = Reading.OTHER_SCHEME == range.reading()
					? ReleaseReferenceScopeState.SCHEME_CHANGED : ReleaseReferenceScopeState.UNREADABLE;
			return new ReleaseReferenceView.Scope(state, 0, 0, 0, List.of());
		}
		int tested = Math.min(newestFirst.size(), scanLimit);
		int total = 0;
		int noOrder = 0;
		List<ReleaseReferenceView.Release> releases = new ArrayList<>();
		for (int i = 0; i < tested; i++) {
			ReleaseMark m = newestFirst.get(i);
			Membership membership = range.test(m.getVersion());
			if (Membership.INSIDE == membership) {
				total++;
				if (releases.size() < listLimit) releases.add(release(m));
			} else if (Membership.NO_ORDER == membership) {
				noOrder++;
			}
		}
		ReleaseReferenceScopeState state = newestFirst.size() > scanLimit ? ReleaseReferenceScopeState.PARTIAL
				: ReleaseReferenceScopeState.RESOLVED;
		return new ReleaseReferenceView.Scope(state, tested, total, noOrder, List.copyOf(releases));
	}

	/** The scope of a pin: the one release it names. */
	public static ReleaseReferenceView.Scope pin(ReleaseReferenceView.Release pinned) {
		return new ReleaseReferenceView.Scope(ReleaseReferenceScopeState.RESOLVED, 1, 1, 0, List.of(pinned));
	}

	/** A release as a link shows it. */
	public static ReleaseReferenceView.Release release(ReleaseMark m) {
		return new ReleaseReferenceView.Release(m.getUuid(), m.getVersion(),
				EnumUtils.getEnum(ReleaseLifecycle.class, m.getLifecycle()),
				null == m.getCreatedDate() ? null : m.getCreatedDate().atZone(ZoneOffset.UTC));
	}
}
