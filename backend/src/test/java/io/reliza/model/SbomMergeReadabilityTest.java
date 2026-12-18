/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.SbomMergeReadability.SbomMergeUse;

/**
 * Task TPF-322, design 3.3 and tests T-2800, T-2801: the one list of spec versions the SBOM merge reads, and the
 * rule that classifies an artifact by its stored BOM and stored spec version only.
 *
 * <p>Temporary (design 3.12): when the merge reads CycloneDX 2.0, CYCLONEDX_2_0 moves from {@link #LEFT_OUT} to
 * {@link #READ}, and this test fails until someone moves it.
 */
class SbomMergeReadabilityTest {

	/** The versions the merge reads, written out (design 3.3). */
	private static final List<SpecVersion> READ = List.of(SpecVersion.CYCLONEDX_1_0, SpecVersion.CYCLONEDX_1_1,
			SpecVersion.CYCLONEDX_1_2, SpecVersion.CYCLONEDX_1_3, SpecVersion.CYCLONEDX_1_4, SpecVersion.CYCLONEDX_1_5,
			SpecVersion.CYCLONEDX_1_6, SpecVersion.CYCLONEDX_1_7, SpecVersion.SPDX_2_0, SpecVersion.SPDX_2_1,
			SpecVersion.SPDX_2_2, SpecVersion.SPDX_2_3, SpecVersion.SPDX_3_0);

	/** The versions it leaves out, written out. */
	private static final List<SpecVersion> LEFT_OUT = List.of(SpecVersion.CYCLONEDX_2_0, SpecVersion.SARIF_2_0,
			SpecVersion.SARIF_2_1, SpecVersion.OPENVEX_0_2, SpecVersion.CSAF_2_0, SpecVersion.CSAF_2_1);

	private static ArtifactData artifact(boolean storedBom, SpecVersion version) {
		ArtifactData ad = new ArtifactData();
		if (storedBom) ad.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		ad.setSpecVersion(version);
		return ad;
	}

	// T-2800
	@Test
	void everySpecVersionIsClassified() {
		Set<SpecVersion> union = EnumSet.noneOf(SpecVersion.class);
		union.addAll(READ);
		union.addAll(LEFT_OUT);
		assertEquals(READ.size() + LEFT_OUT.size(), union.size(), "a version is in both lists");
		assertEquals(EnumSet.allOf(SpecVersion.class), union,
				"a SpecVersion constant is not classified: add it to READ or LEFT_OUT, and to the readable list if read");
		assertEquals(EnumSet.copyOf(READ), SbomMergeReadability.READABLE_SPEC_VERSIONS);
		for (SpecVersion v : READ) {
			assertEquals(SbomMergeUse.READ, SbomMergeReadability.useOf(artifact(true, v)), v.name());
		}
		for (SpecVersion v : LEFT_OUT) {
			assertEquals(SbomMergeUse.LEFT_OUT_SPEC_VERSION, SbomMergeReadability.useOf(artifact(true, v)), v.name());
		}
	}

	// T-2801
	@Test
	void aMissingVersionIsReadAndAFileWithoutAStoredBomIsNoInput() {
		assertEquals(SbomMergeUse.READ, SbomMergeReadability.useOf(artifact(true, null)),
				"a stored BOM without a recorded version is merged as before (D4)");
		assertEquals(SbomMergeUse.NO_STORED_BOM, SbomMergeReadability.useOf(artifact(false, SpecVersion.CYCLONEDX_2_0)));
		assertEquals(SbomMergeUse.NO_STORED_BOM, SbomMergeReadability.useOf(artifact(false, null)));
		assertTrue(SbomMergeReadability.READABLE_SPEC_VERSIONS.stream().noneMatch(LEFT_OUT::contains));
	}
}
