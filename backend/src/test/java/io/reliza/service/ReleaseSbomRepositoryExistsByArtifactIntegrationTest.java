/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.SbomProfileData;
import io.reliza.repositories.ReleaseSbomRepository;

/**
 * FDAW-416 architecture-2 3.10, T-30: {@link ReleaseSbomRepository#existsByArtifact} over the test database: true for
 * the artifact row a release SBOM head names, false for an artifact no head names.
 */
class ReleaseSbomRepositoryExistsByArtifactIntegrationTest extends ReleaseSbomIntegrationTestBase {

	@Autowired ReleaseSbomRepository releaseSbomRepository;

	@Test
	void onlyTheRowAHeadNamesExists() throws Exception {
		World w = componentRelease("pkg:generic/pump@4.1.6");
		SbomProfileData recipe = SbomProfileData.builtInDefault(org.getUuid());
		recipe.setUuid(UUID.randomUUID());
		recipe.setRevision(1);
		ReleaseSbomRef pin = ensure(w.release(), doc("pkg:generic/pump@4.1.6"), ReleaseSbomWriter.pkg(recipe)).pin();
		assertTrue(releaseSbomRepository.existsByArtifact(pin.artifact()));
		assertFalse(releaseSbomRepository.existsByArtifact(UUID.randomUUID()));
		assertFalse(releaseSbomRepository.existsByArtifact(w.release()));
	}
}
