/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.Rebom.InternalBom;

/**
 * TPF-184 design 3.5 c (TPF-205), unit: {@link TeaPublicationService#withheldFromPublication} leaves an inventory
 * artifact out exactly when the upstream source withholds it and it is not an analysed SBOM (type BOM with an
 * {@code internalBom}).
 */
class TeaPublicationWithheldRideAlongTest {

	private static ArtifactData artifact(ArtifactType type, boolean internalBom) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", UUID.randomUUID());
		ad.setType(type);
		if (internalBom) ad.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		return ad;
	}

	@Test
	void anAnalysedSbomIsNeverLeftOut() {
		ArtifactData sbom = artifact(ArtifactType.BOM, true);
		assertFalse(TeaPublicationService.withheldFromPublication(sbom, Set.of(sbom.getUuid())));
	}

	@Test
	void aWithheldDocumentOtherThanAnAnalysedSbomIsLeftOut() {
		for (ArtifactData ad : new ArtifactData[] { artifact(ArtifactType.BOM, false), artifact(ArtifactType.VEX, false),
				artifact(ArtifactType.ATTESTATION, false), artifact(ArtifactType.VEX, true) }) {
			assertTrue(TeaPublicationService.withheldFromPublication(ad, Set.of(ad.getUuid())),
					ad.getType() + " internalBom " + (null != ad.getInternalBom()));
		}
	}

	@Test
	void whatTheSourceDoesNotWithholdIsNeverLeftOut() {
		for (ArtifactData ad : new ArtifactData[] { artifact(ArtifactType.BOM, false), artifact(ArtifactType.VEX, false),
				artifact(ArtifactType.BOM, true), artifact(ArtifactType.USER_DOCUMENT, false) }) {
			assertFalse(TeaPublicationService.withheldFromPublication(ad, Set.of(UUID.randomUUID())), ad.getType().name());
			assertFalse(TeaPublicationService.withheldFromPublication(ad, Set.of()), ad.getType().name());
		}
	}
}
