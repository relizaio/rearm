/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.tea;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;

/**
 * FDAW-80 row 2 (REQ-119): only a system tag of the VDR snapshot action makes a row a snapshot, by exact key;
 * the type, the storage, the value and a user's tag are not read. Compared as one ordered list.
 */
class VdrSnapshotIdentityTest {

	private static final String TYPE = CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY;
	private static final String VALUE = CommonVariables.VDR_SNAPSHOT_VALUE_TAG_KEY;
	private static final String TRIGGER = CommonVariables.VDR_SNAPSHOT_TRIGGER_TAG_KEY;
	private static final String KEY = CommonVariables.VDR_SNAPSHOT_KEY_TAG_KEY;

	private static TagRecord no(String k) {
		return new TagRecord(k, "v", Removable.NO);
	}

	private static TagRecord yes(String k) {
		return new TagRecord(k, "v", Removable.YES);
	}

	private static ArtifactData row(TagRecord... tags) {
		ArtifactData ad = new ArtifactData();
		ad.setTags(new ArrayList<>(Arrays.asList(tags)));
		return ad;
	}

	@Test
	void onlyTheActionsSystemTagsMakeASnapshot() {
		ArtifactData other = row(yes("mediaType"), null, no(TYPE));
		other.setType(ArtifactType.OTHER);
		other.setStoredIn(StoredIn.EXTERNALLY);
		ArtifactData nullTags = new ArtifactData();
		nullTags.setTags(null);
		ArtifactData userTags = row(yes(TYPE), yes(VALUE), yes(TRIGGER), yes(KEY));
		userTags.setType(ArtifactType.VDR);

		List<ArtifactData> cases = new ArrayList<>();
		cases.add(row(no(TYPE)));
		cases.add(row(no(VALUE)));
		cases.add(row(no(TRIGGER)));
		cases.add(row(no(KEY)));
		cases.add(other);
		cases.add(row(new TagRecord(TYPE, null, Removable.NO)));
		cases.add(null);
		cases.add(nullTags);
		cases.add(row());
		cases.add(userTags);
		cases.add(row(no("vdr_snapshot_type")));
		cases.add(row(no("VDR_SNAPSHOT")));
		cases.add(row(no("VDR_SNAPSHOT_TYPE ")));
		cases.add(row(new TagRecord("mediaType", TYPE, Removable.NO)));

		assertEquals(List.of(true, true, true, true, true, true, false, false, false, false, false, false, false, false),
				cases.stream().map(VdrSnapshotIdentity::isSnapshot).toList());
		assertEquals(Set.of("VDR_SNAPSHOT_TYPE", "VDR_SNAPSHOT_VALUE", "VDR_SNAPSHOT_TRIGGER", "VDR_SNAPSHOT_KEY"),
				VdrSnapshotIdentity.TAG_KEYS);
	}
}
