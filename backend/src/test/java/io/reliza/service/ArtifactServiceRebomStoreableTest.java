/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;

import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;

/**
 * SAFE-36 u3 (REQ-3602): the one predicate behind the upload's route to rebom and the reconcile's
 * reading of a BOM without internalBom. No Spring.
 */
class ArtifactServiceRebomStoreableTest {

	@Test
	void onlyABomWithAFormatIsRebomStoreable() {
		assertTrue(ArtifactService.rebomStoreable(ArtifactType.BOM, BomFormat.CYCLONEDX));
		assertTrue(ArtifactService.rebomStoreable(ArtifactType.BOM, BomFormat.SPDX));
		assertFalse(ArtifactService.rebomStoreable(ArtifactType.BOM, null));
		assertFalse(ArtifactService.rebomStoreable(ArtifactType.VEX, BomFormat.CYCLONEDX));
		assertFalse(ArtifactService.rebomStoreable(ArtifactType.SAFETY_CONTEXT, null));
		assertFalse(ArtifactService.rebomStoreable(null, BomFormat.CYCLONEDX));
	}

	@Test
	void theRowOverloadAnswersTheSame() {
		ArtifactService service = mock(ArtifactService.class, CALLS_REAL_METHODS);
		ArtifactData bom = new ArtifactData();
		bom.setType(ArtifactType.BOM);
		assertFalse(service.isRebomStoreable(bom));
		bom.setBomFormat(BomFormat.CYCLONEDX);
		assertTrue(service.isRebomStoreable(bom));
	}
}
