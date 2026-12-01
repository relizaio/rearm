/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.service.ReleaseService.DeliverableArtifacts;
import io.reliza.service.ReleaseService.ProgrammaticArtifactTargets;
import io.reliza.service.ReleaseService.SceArtifacts;

/** SAFE-3 REQ-301 (q6): a programmatic call attaches inventory when any part carries a BOM. */
class ProgrammaticArtifactTargetsTest {

	private static Map<String, Object> art(Object type) {
		return Map.of("type", type);
	}

	private static ProgrammaticArtifactTargets targets(List<Map<String, Object>> release,
			List<Map<String, Object>> deliverable, List<Map<String, Object>> sce) {
		return new ProgrammaticArtifactTargets(release,
			deliverable == null ? List.of() : List.of(new DeliverableArtifacts(null, deliverable)),
			sce == null ? List.of() : List.of(new SceArtifacts(null, sce)));
	}

	@Test
	void noBomInAnyPartAttachesNoInventory() {
		assertFalse(targets(List.of(), null, null).attachesInventory());
		assertFalse(targets(List.of(art("SAFETY_CONTEXT"), art(ArtifactType.VEX)), List.of(art("OTHER")),
			List.of(art("ATTESTATION"))).attachesInventory());
		// An unrecognised or absent type is not a BOM.
		assertFalse(targets(List.of(art("NOT_A_TYPE"), Map.of()), null, null).attachesInventory());
	}

	@Test
	void aBomInAnyPartAttachesInventory() {
		assertTrue(targets(List.of(art("SAFETY_CONTEXT"), art("BOM")), null, null).attachesInventory());
		assertTrue(targets(List.of(art("SAFETY_CONTEXT")), List.of(art(ArtifactType.BOM)), null).attachesInventory());
		assertTrue(targets(List.of(art("SAFETY_CONTEXT")), null, List.of(art("BOM"))).attachesInventory());
	}

	@Test
	void aBomInTheDeliverablePartOnlyAttachesInventory() {
		assertTrue(targets(List.of(), List.of(art("BOM")), List.of()).attachesInventory());
	}
}
