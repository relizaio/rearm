/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ReleaseRebomData.ReleaseBom;
import io.reliza.model.Rebom.MissingSbomMode;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.service.RebomService.BomStructureType;

/**
 * TEA-15 (4.3 case 16): {@link ReleaseBom#sameRequest} compares the missing-SBOM mode, so a product's
 * TEA publication row sits beside its placeholder row; the five comparisons it made before are unchanged.
 * FDAW-19 row 9: it compares each keep switch on its own, null read as off.
 */
class ReleaseBomSameRequestTest {

	private static final RebomOptions A = new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null,
			BomStructureType.FLAT).withMergeVersion(10).withReleaseNodeFactsKey("0".repeat(64));

	@Test
	void placeholderWrittenOutIsTheSameRequestAsNoMode() {
		assertTrue(ReleaseBom.sameRequest(A, A.withMissingSbomMode(MissingSbomMode.PLACEHOLDER)));
	}

	@Test
	void omitIsAnotherRequest() {
		assertFalse(ReleaseBom.sameRequest(A, A.withMissingSbomMode(MissingSbomMode.OMIT)));
		assertTrue(ReleaseBom.sameRequest(A.withMissingSbomMode(MissingSbomMode.OMIT),
				A.withMissingSbomMode(MissingSbomMode.OMIT).withMergeVersion(9)));
	}

	@Test
	void belongsToIsCompared() {
		assertFalse(ReleaseBom.sameRequest(A, A.withBelongsTo(ArtifactBelongsTo.DELIVERABLE)));
	}

	@Test
	void tldOnlyIsCompared() {
		assertFalse(ReleaseBom.sameRequest(A, new RebomOptions(ArtifactBelongsTo.RELEASE, true, false, null,
				BomStructureType.FLAT)));
	}

	@Test
	void ignoreDevIsCompared() {
		assertFalse(ReleaseBom.sameRequest(A, new RebomOptions(ArtifactBelongsTo.RELEASE, false, true, null,
				BomStructureType.FLAT)));
	}

	@Test
	void structureIsCompared() {
		assertFalse(ReleaseBom.sameRequest(A, new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null,
				BomStructureType.HIERARCHICAL)));
	}

	@Test
	void theFileComponentSwitchIsComparedWithNullReadAsOff() {
		assertTrue(ReleaseBom.sameRequest(A, new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, false,
				BomStructureType.FLAT)));
		assertFalse(ReleaseBom.sameRequest(A, new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, true,
				BomStructureType.FLAT)));
	}

	/**
	 * FDAW-19 row 9: the options with exactly one keep switch {@code TRUE}, by index (0 none, 1
	 * keepExcludedScope, 2 keepPersonalData, 3 keepLocalPaths), the other two null.
	 */
	static RebomOptions keeping(RebomOptions o, int knob) {
		return o.withKeepPasses(1 == knob ? Boolean.TRUE : null, 2 == knob ? Boolean.TRUE : null,
				3 == knob ? Boolean.TRUE : null);
	}

	@ParameterizedTest(name = "row {0} against request {1}")
	@CsvSource({ "0,0", "0,1", "0,2", "0,3", "1,0", "1,1", "1,2", "1,3", "2,0", "2,1", "2,2", "2,3", "3,0", "3,1",
			"3,2", "3,3" })
	void eachKeepSwitchIsComparedOnItsOwn(int rowKnob, int requestKnob) {
		assertEquals(rowKnob == requestKnob, ReleaseBom.sameRequest(keeping(A, rowKnob), keeping(A, requestKnob)));
	}

	@Test
	void aKeepSwitchFalseIsTheSameRequestAsNull() {
		RebomOptions allFalse = A.withKeepPasses(false, false, false);
		assertTrue(ReleaseBom.sameRequest(A, allFalse));
		assertTrue(ReleaseBom.sameRequest(allFalse, A));
		for (int knob = 1; knob <= 3; knob++) {
			assertFalse(ReleaseBom.sameRequest(allFalse, keeping(A, knob)), "knob " + knob);
		}
	}

	@Test
	void theMergeVersionAndTheFactsKeyAreNot() {
		assertTrue(ReleaseBom.sameRequest(A, A.withMergeVersion(9).withReleaseNodeFactsKey(null)));
	}
}
