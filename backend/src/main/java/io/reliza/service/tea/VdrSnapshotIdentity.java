/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.tea;

import java.util.List;
import java.util.Set;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ArtifactData;

/**
 * Whether an artifact row is a VDR snapshot stored by a release action (FDAW-80): such a row carries the
 * analyst's free text and is never served on TEA. Only the action's system tags identify it; the row's type,
 * name, storage and content are not read, and a user's tag with the same key has no effect.
 */
public final class VdrSnapshotIdentity {

	/** The system tag keys only the VDR snapshot action writes (ReleaseTriggerService, FDAW-80). */
	public static final Set<String> TAG_KEYS = Set.of(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY,
			CommonVariables.VDR_SNAPSHOT_VALUE_TAG_KEY, CommonVariables.VDR_SNAPSHOT_TRIGGER_TAG_KEY,
			CommonVariables.VDR_SNAPSHOT_KEY_TAG_KEY);

	private VdrSnapshotIdentity() {}

	/** Whether these tags hold a system tag (Removable.NO) whose key is one of TAG_KEYS (Set.of refuses a null key, hence the check). */
	public static boolean carriesSystemTag(List<TagRecord> tags) {
		if (null == tags) return false;
		return tags.stream().anyMatch(t -> null != t && Removable.NO == t.removable() && null != t.key()
				&& TAG_KEYS.contains(t.key()));
	}

	/** Whether this row, as it is at the version read, is a stored VDR snapshot. Null answers false. */
	public static boolean isSnapshot(ArtifactData ad) {
		return null != ad && carriesSystemTag(ad.getTags());
	}
}
