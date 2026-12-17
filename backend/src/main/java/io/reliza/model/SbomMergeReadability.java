/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import io.reliza.model.ArtifactData.SpecVersion;

/**
 * Which stored BOM files the SBOM merge is handed (task TPF-322): the one list of the spec versions the merge
 * reads, and the one rule that classifies an artifact by it.
 *
 * <p>The rule reads the artifact's stored {@code specVersion} and nothing else: no component, kind, nature,
 * artifact type, inventory type or identifier. The stored value is set from the uploaded file at upload, never from
 * the caller. A missing version is read as today: rows uploaded before the version was recorded are CycloneDX 1.x
 * or SPDX, and rebom makes the same choice for a missing version.
 *
 * <p>rebom has a list of its own, the versions it processes when it stores a document
 * ({@code PROCESSABLE_SPEC_VERSIONS} in {@code rebom-backend/src/services/cyclonedx/cdxSpecDowngrade.ts}). The two
 * agree today for every version string both can see, and change together: that one says what rebom processes at
 * storage, this one what the backend hands to the merge. They can become one list only when rebom reports its
 * decision for a document it stores.
 *
 * <p>An allow-list: a {@link SpecVersion} constant added later is left out of the merge until it is listed here.
 * Compared by set membership, never by {@code ordinal()} (see {@link SpecVersion}).
 */
public final class SbomMergeReadability {

	private SbomMergeReadability() {}

	// TODO(TPF-322): temporary, until the SBOM merge reads CycloneDX 2.0. A BOM file whose spec version
	// is not in this set is left out of every merged SBOM. When rebom's merge reads 2.0: add
	// CYCLONEDX_2_0 here, add "2.0" to PROCESSABLE_SPEC_VERSIONS in rebom
	// (rebom-backend/src/services/cyclonedx/cdxSpecDowngrade.ts), raise ReleaseService.MERGE_VERSION,
	// and rework the tests that use a 2.0 file as the left-out file (SbomMergeReadabilityTest first).
	/** The spec versions of a stored BOM the merge reads. */
	public static final Set<SpecVersion> READABLE_SPEC_VERSIONS = Collections.unmodifiableSet(EnumSet.of(
			SpecVersion.CYCLONEDX_1_0, SpecVersion.CYCLONEDX_1_1, SpecVersion.CYCLONEDX_1_2,
			SpecVersion.CYCLONEDX_1_3, SpecVersion.CYCLONEDX_1_4, SpecVersion.CYCLONEDX_1_5,
			SpecVersion.CYCLONEDX_1_6, SpecVersion.CYCLONEDX_1_7,
			SpecVersion.SPDX_2_0, SpecVersion.SPDX_2_1, SpecVersion.SPDX_2_2, SpecVersion.SPDX_2_3,
			SpecVersion.SPDX_3_0));

	/** What the merge does with one artifact. A second reason to leave a file out would be a further value. */
	public enum SbomMergeUse {
		/** The artifact has no stored BOM: it is never a merge input. */
		NO_STORED_BOM,
		/** A stored BOM the merge reads: its version is missing or in {@link #READABLE_SPEC_VERSIONS}. */
		READ,
		/** A stored BOM of a spec version the merge does not read: left out of every merge. */
		LEFT_OUT_SPEC_VERSION
	}

	/** Classifies {@code ad} by its stored BOM and stored spec version only. */
	public static SbomMergeUse useOf(ArtifactData ad) {
		if (null == ad || null == ad.getInternalBom()) return SbomMergeUse.NO_STORED_BOM;
		SpecVersion v = ad.getSpecVersion();
		if (null == v || READABLE_SPEC_VERSIONS.contains(v)) return SbomMergeUse.READ;
		return SbomMergeUse.LEFT_OUT_SPEC_VERSION;
	}
}
