/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.common.CommonVariables.ArtifactCoverageType;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomExcludedScope;
import io.reliza.model.SbomProfileData.SbomLocalPaths;
import io.reliza.model.SbomProfileData.SbomPersonalData;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import io.reliza.service.RebomService.BomStructureType;

/**
 * FDAW-19 row 10: a recipe's merge request. The built-in fda leaves optional components out, keeps every pass
 * and asks for support metadata; each keep knob set to INCLUDE turns on exactly its own switch; the request's
 * shape before the keep switches runs every pass.
 */
class TeaPublicationMergeRequestTest {

	private static final UUID ORG = UUID.randomUUID();

	@Test
	void theBuiltInFdaRequest() {
		PublicationMergeRequest r = TeaPublicationService.mergeRequestOf(SbomProfileData.builtInFda(ORG));
		assertTrue(r.ignoreDev(), "componentScope RUNTIME_ONLY");
		assertFalse(r.tldOnly());
		assertFalse(r.keepExcludedScope());
		assertFalse(r.keepPersonalData());
		assertFalse(r.keepLocalPaths());
		assertEquals(BomStructureType.FLAT, r.structure());
		assertEquals(Set.of(ArtifactCoverageType.DEV, ArtifactCoverageType.TEST, ArtifactCoverageType.BUILD_TIME),
				Set.copyOf(r.excludeCoverageTypes()));
		assertEquals(ExportMetadataChoice.INCLUDE, r.exportMetadata().supportMetadata());
		assertEquals(ExportMetadataChoice.EXCLUDE, r.exportMetadata().internalMetadata());
		assertEquals("fda", r.profileName());
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 1, 2})
	void eachKnobTurnsOnExactlyItsOwnSwitch(int knob) {
		SbomProfileData d = SbomProfileData.builtInDefault(ORG);
		if (0 == knob) d.setExcludedScope(SbomExcludedScope.INCLUDE);
		if (1 == knob) d.setPersonalData(SbomPersonalData.INCLUDE);
		if (2 == knob) d.setLocalPaths(SbomLocalPaths.INCLUDE);
		PublicationMergeRequest r = TeaPublicationService.mergeRequestOf(d);
		assertEquals(List.of(0 == knob, 1 == knob, 2 == knob),
				List.of(r.keepExcludedScope(), r.keepPersonalData(), r.keepLocalPaths()));
	}

	@Test
	void theShapeBeforeTheKeepSwitchesRunsEveryPass() {
		PublicationMergeRequest r = new PublicationMergeRequest(Set.of(), false, true, BomStructureType.FLAT, null,
				null, "default");
		assertFalse(r.keepExcludedScope());
		assertFalse(r.keepPersonalData());
		assertFalse(r.keepLocalPaths());
		assertTrue(r.ignoreDev());
	}
}
