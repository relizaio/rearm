/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Link;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;

/**
 * FDAW-80 row 8 (REQ-117): a VDR snapshot stored by a release action never rides along. The rule is the first
 * of {@code rideAlong}, before a TEA id is minted, under NON_BOM and ALL, and the tag alone decides it.
 */
class TeaPublicationVdrSnapshotTest extends TeaPublicationServiceTestBase {

	private static final String D = TeaPublicationService.VDR_SNAPSHOT_SKIP_DETAIL;

	private static TagRecord snapshotTag() {
		return new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "v", Removable.NO);
	}

	private static ArtifactData row(ArtifactType type, String version, StoredIn storedIn, TagRecord... tags) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setType(type);
		ad.setVersion(version);
		ad.setStoredIn(storedIn);
		ad.getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "ee55", DigestScope.AS_UPLOADED));
		ad.setTags(new ArrayList<>(Arrays.asList(tags)));
		return ad;
	}

	private record Judged(TeaRideAlongStatus skip, String detail, int revision) {}

	private static Judged judge(ArtifactData ad) {
		TeaPublicationService.RideAlong r = TeaPublicationService.rideAlong(ad);
		return new Judged(r.skip(), r.detail(), r.revision());
	}

	private record Outcome(UUID artifact, TeaRideAlongStatus status) {}

	private static List<Outcome> outcomes(TeaPublishResult r) {
		return r.artifacts().stream().map(o -> new Outcome(o.artifact(), o.status())).toList();
	}

	private static List<UUID> realEntries(TeaPublishResult r) {
		return r.collection().getEntries().stream().filter(e -> TeaArtifactOrigin.REAL == e.origin())
				.map(TeaPublishedEntry::artifact).toList();
	}

	/** (a) The rule, first: before the signature, version and storage rules. */
	@Test
	void aSnapshotIsSkippedBeforeEveryOtherRideAlongRule() {
		ArtifactData vdr = row(ArtifactType.VDR, "1", StoredIn.REARM, snapshotTag());
		vdr.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		ArtifactData notInteger = row(ArtifactType.VDR, "abc", StoredIn.REARM, snapshotTag());
		ArtifactData signature = row(ArtifactType.SIGNATURE, "1", StoredIn.REARM, snapshotTag());
		ArtifactData external = row(ArtifactType.VDR, "1", StoredIn.EXTERNALLY, snapshotTag());
		Link link = new Link();
		link.setUri("https://example.com/vdr.json");
		external.setDownloadLinks(new ArrayList<>(List.of(link)));
		external.getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "ff66", DigestScope.ORIGINAL_FILE));
		ArtifactData untagged = row(ArtifactType.VDR, "1", StoredIn.REARM);
		untagged.setInternalBom(vdr.getInternalBom());
		ArtifactData userTagged = row(ArtifactType.VDR, "1", StoredIn.REARM,
				new TagRecord(CommonVariables.VDR_SNAPSHOT_TYPE_TAG_KEY, "v", Removable.YES));
		userTagged.setInternalBom(vdr.getInternalBom());

		assertEquals(List.of(new Judged(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D, 0),
				new Judged(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D, 0),
				new Judged(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D, 0),
				new Judged(TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT, D, 0),
				new Judged(null, null, 1),
				new Judged(null, null, 1)),
				List.of(judge(vdr), judge(notInteger), judge(signature), judge(external), judge(untagged),
						judge(userTagged)));
	}

	private UUID snap, plain, pdf;

	private void inventory() {
		snap = artifact(ArtifactType.VDR, "snap.json", "1", StoredIn.REARM, true, "ee55");
		artifacts.get(snap).getTags().add(snapshotTag());
		plain = artifact(ArtifactType.VDR, "vdr.json", "4", StoredIn.REARM, true, "dd44");
		pdf = artifact(ArtifactType.USER_DOCUMENT, "manual.pdf", "2", StoredIn.REARM, false, null);
		artifacts.get(pdf).getDigestRecords().add(new DigestRecord(DigestAlgorithm.SHA_256, "BB22", DigestScope.ORIGINAL_FILE));
		artifacts.get(pdf).getTags().add(new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/pdf", Removable.NO));
		setInventory(release, List.of(inventoryBom, snap, plain, pdf));
	}

	/** (b), (c) and (d): ALL, then the control that the tag, and nothing else about the row, skipped it. */
	@Test
	void underAllTheSnapshotIsSkippedWithoutATeaIdAndPublishedOnceItsTagIsGone() throws Exception {
		inventory();
		profile.setRawArtifacts(TeaRawArtifacts.ALL);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		assertEquals(List.of(new Outcome(inventoryBom, TeaRideAlongStatus.PUBLISHED),
				new Outcome(snap, TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT),
				new Outcome(plain, TeaRideAlongStatus.PUBLISHED), new Outcome(pdf, TeaRideAlongStatus.PUBLISHED)),
				outcomes(r));
		assertEquals(List.of(inventoryBom, plain, pdf), realEntries(r));
		assertFalse(teaIds.containsKey(snap));
		assertTrue(teaIds.containsKey(plain));

		artifacts.get(snap).getTags().clear();
		TeaPublishResult again = publish(TeaPublishMode.REPUBLISH);

		assertEquals(List.of(inventoryBom, snap, plain, pdf), realEntries(again));
	}

	/** (b) NON_BOM: the BOM row is left out before the rule is asked, the snapshot is skipped by it. */
	@Test
	void underNonBomTheSnapshotIsSkipped() throws Exception {
		inventory();
		profile.setRawArtifacts(TeaRawArtifacts.NON_BOM);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		assertEquals(List.of(new Outcome(snap, TeaRideAlongStatus.SKIPPED_VDR_SNAPSHOT),
				new Outcome(plain, TeaRideAlongStatus.PUBLISHED), new Outcome(pdf, TeaRideAlongStatus.PUBLISHED)),
				outcomes(r));
		assertEquals(List.of(plain, pdf), realEntries(r));
	}

	/** (b) NONE: nothing rides along, so no rule is asked. */
	@Test
	void underNoneNothingRidesAlong() throws Exception {
		inventory();
		profile.setRawArtifacts(TeaRawArtifacts.NONE);

		TeaPublishResult r = publish(TeaPublishMode.PUBLISH);

		assertEquals(List.of(), r.artifacts());
		assertEquals(List.of(), realEntries(r));
	}

	/** (e) The one place a Java test spells the detail. */
	@Test
	void theSkipDetailIsAFixedText() {
		assertEquals("a VDR snapshot stored by a release action is not published on TEA",
				TeaPublicationService.VDR_SNAPSHOT_SKIP_DETAIL);
	}
}
