/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.service.SbomComponentService.ReconcileRole;

/**
 * SAFE-36 u1 (REQ-3600): {@link SbomComponentService#reconcileRole} over every row shape of
 * architecture 3.3, built in memory. No Spring.
 */
class SbomReconcileRoleTest {

	private static final DigestRecord OCI = new DigestRecord(DigestAlgorithm.SHA_256, "a".repeat(64), DigestScope.OCI_STORAGE);
	private static final DigestRecord ORIGINAL = new DigestRecord(DigestAlgorithm.SHA_256, "b".repeat(64), DigestScope.ORIGINAL_FILE);
	private static final DigestRecord NULL_SCOPE = new DigestRecord(DigestAlgorithm.SHA_256, "c".repeat(64), null);

	private static ArtifactData row(ArtifactType type, StoredIn storedIn, InternalBom internalBom, BomFormat format,
			DigestRecord... digests) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setType(type);
		ad.setStoredIn(storedIn);
		ad.setInternalBom(internalBom);
		ad.setBomFormat(format);
		ad.setDigestRecords(new LinkedHashSet<>(Arrays.asList(digests)));
		return ad;
	}

	private static InternalBom ib(ArtifactBelongsTo belongsTo) {
		return new InternalBom(UUID.randomUUID(), belongsTo);
	}

	private static ReconcileRole role(ArtifactData ad) {
		return SbomComponentService.reconcileRole(ad);
	}

	@Test
	void r1AnAnalysedBomIsInventory() {
		assertEquals(ReconcileRole.INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), BomFormat.CYCLONEDX, OCI)));
		assertEquals(ReconcileRole.INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), BomFormat.SPDX)));
	}

	@Test
	void r2AnInternalBomWinsOverAMissingFormatAndMissingDigests() {
		assertEquals(ReconcileRole.INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), null, OCI)));
		assertEquals(ReconcileRole.INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), null)));
		ArtifactData nullDigests = row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), null);
		nullDigests.setDigestRecords(null);
		assertEquals(ReconcileRole.INVENTORY, role(nullDigests));
	}

	@Test
	void r3ASyntheticDocumentIsSyntheticListedWhateverItsType() {
		assertEquals(ReconcileRole.SYNTHETIC_LISTED, role(row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.SYNTHETIC), BomFormat.CYCLONEDX)));
		assertEquals(ReconcileRole.SYNTHETIC_LISTED, role(row(ArtifactType.VEX, StoredIn.REARM, ib(ArtifactBelongsTo.SYNTHETIC), null)));
	}

	@Test
	void r4AFormatLessStoredBomDocumentIsNotInventory() {
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, null, null, OCI)));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, null, null, OCI, ORIGINAL)));
	}

	@Test
	void r4wAFormatLessBomWithoutAStoredFileRecordIsRetried() {
		ArtifactData nullDigests = row(ArtifactType.BOM, StoredIn.REARM, null, null);
		nullDigests.setDigestRecords(null);
		assertEquals(ReconcileRole.RETRY, role(nullDigests));
		assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, null, null)));
		assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, null, null, ORIGINAL)), "r4w-o");
		assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, null, null, NULL_SCOPE)));
	}

	@Test
	void r5ABomWithAFormatButNoInternalBomIsRetriedWhateverItsDigests() {
		for (BomFormat f : new BomFormat[] { BomFormat.CYCLONEDX, BomFormat.SPDX }) {
			assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, null, f)), f.name());
			assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, null, f, OCI)), f.name() + " with OCI_STORAGE");
		}
	}

	@Test
	void r6AnInternalBomWithoutIdReadsAsTheRowsWithoutOne() {
		InternalBom noId = new InternalBom(null, ArtifactBelongsTo.RELEASE);
		assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, noId, BomFormat.CYCLONEDX)));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, StoredIn.REARM, noId, null, OCI)));
		assertEquals(ReconcileRole.RETRY, role(row(ArtifactType.BOM, StoredIn.REARM, noId, null)));
	}

	@Test
	void r7AMetadataOnlyOrExternalBomIsNotInventory() {
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, StoredIn.EXTERNALLY, null, BomFormat.CYCLONEDX)));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, StoredIn.EXTERNALLY, null, BomFormat.CYCLONEDX, OCI)));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, null, null, null)));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.BOM, null, null, null, OCI)));
	}

	@Test
	void r8OtherTypesWithoutInternalBomAreNotInventory() {
		for (ArtifactType t : new ArtifactType[] { ArtifactType.VEX, ArtifactType.SAFETY_CONTEXT, ArtifactType.ATTESTATION }) {
			assertEquals(ReconcileRole.NOT_INVENTORY, role(row(t, StoredIn.REARM, null, BomFormat.CYCLONEDX)), t.name());
		}
		assertEquals(ReconcileRole.NOT_INVENTORY, role(row(ArtifactType.VEX, StoredIn.REARM, null, null)));
	}

	@Test
	void r9AnUnknownStoredTypeIsNotInventory() {
		ArtifactData ad = row(ArtifactType.BOM, StoredIn.REARM, null, null);
		ReflectionTestUtils.setField(ad, "type", "FUTURE_TYPE");
		assertEquals(ArtifactType.UNKNOWN, ad.getType());
		assertEquals(ReconcileRole.NOT_INVENTORY, role(ad));
	}

	@Test
	void r10ANonBomTypeWithAnInternalBomIsInventory() {
		assertEquals(ReconcileRole.INVENTORY, role(row(ArtifactType.VEX, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), null)));
	}

	@Test
	void r11TheStatusIsNotRead() {
		ArtifactData r1 = row(ArtifactType.BOM, StoredIn.REARM, ib(ArtifactBelongsTo.RELEASE), BomFormat.CYCLONEDX);
		ArtifactData r4 = row(ArtifactType.BOM, StoredIn.REARM, null, null, OCI);
		ArtifactData r4w = row(ArtifactType.BOM, StoredIn.REARM, null, null);
		for (ArtifactData ad : new ArtifactData[] { r1, r4, r4w }) ad.setStatus(StatusEnum.ARCHIVED);
		assertEquals(ReconcileRole.INVENTORY, role(r1));
		assertEquals(ReconcileRole.NOT_INVENTORY, role(r4));
		assertEquals(ReconcileRole.RETRY, role(r4w));
	}
}
