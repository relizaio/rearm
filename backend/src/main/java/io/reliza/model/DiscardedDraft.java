/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.List;
import java.util.UUID;

/**
 * A draft that was discarded (FDAW-1 F-4, FDAW-24 3.2): its kind as the release recorded it (null when no release
 * event names it) and its act record, oldest first. Derived on read; nothing of it is stored as such.
 */
public record DiscardedDraft(UUID draft, UUID release, PackageKind kind, List<SubmissionActData> acts) {

	/** The DISCARD_DRAFT act, the last of the record; null if the record holds none. */
	public SubmissionActData discardAct() {
		if (null == acts) return null;
		SubmissionActData last = null;
		for (SubmissionActData a : acts) {
			if (SubmissionActKind.DISCARD_DRAFT == a.getKind()) last = a;
		}
		return last;
	}
}
