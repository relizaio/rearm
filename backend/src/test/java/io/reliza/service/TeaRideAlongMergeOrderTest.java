/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.service.TeaPublicationService.RideAlong;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;

/**
 * SAFE-48 (architecture-5 4.1, REQ-4806): the order of the two skip rules that meet in
 * {@code TeaPublicationService.rideAlong} after the main merge. SAFE-11's unknown-type check runs
 * first, then FDAW-80's snapshot check; both skip, the order only decides the reason.
 */
class TeaRideAlongMergeOrderTest {

	private static ArtifactData snapshotRow() {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setVersion("1");
		ad.setStoredIn(StoredIn.REARM);
		ad.getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "ee55", DigestScope.AS_UPLOADED));
		ad.setTags(new ArrayList<>(List.of(
				new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "v", Removable.NO))));
		return ad;
	}

	/** Arm a: a row of a type this build does not know, tagged as a snapshot, is skipped as unknown type. */
	@Test
	void anUnknownTypeRowWithTheSnapshotTagIsSkippedAsUnknownType() {
		ArtifactData ad = snapshotRow();
		ad.setStoredTypeName("SAFE48_FUTURE_TYPE");
		assertEquals(ArtifactType.UNKNOWN, ad.getType());

		RideAlong r = TeaPublicationService.rideAlong(ad);

		assertEquals(TeaRideAlongStatus.SKIPPED_UNKNOWN_TYPE, r.skip());
		assertEquals("type SAFE48_FUTURE_TYPE is not known to this server version", r.detail());
	}

	/** Arm b: a known type with the snapshot tag is still skipped by FDAW-80's rule. */
	@Test
	void aKnownTypeRowWithTheSnapshotTagIsSkippedAsSnapshot() {
		ArtifactData ad = snapshotRow();
		ad.setType(ArtifactType.VDR);

		RideAlong r = TeaPublicationService.rideAlong(ad);

		assertEquals(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, r.skip());
		assertEquals(TeaPublicationService.VDR_SNAPSHOT_SKIP_DETAIL, r.detail());
	}
}
