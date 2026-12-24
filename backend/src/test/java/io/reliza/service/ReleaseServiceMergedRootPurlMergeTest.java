/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.Utils.RootComponentMergeMode;
import io.reliza.common.Utils.StripBom;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.ReleaseData;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.Rebom.ReleaseNodeFacts;
import io.reliza.service.RebomService.BomStructureType;

/**
 * FDAW-465 architecture-2 4.1 cases 5 and 6 (REQ-465-1; threat model T-1): the product merge and a component release's
 * own merge send rebom the release's preferred purl with the S10 credential removed as the merged root's purl; every
 * other option is what they sent before. A class of its own on {@link ReleaseServiceMergeTestBase}: the shared merge
 * test classes are not appended to (case 7, ReleaseServiceProductMergeTest's infusion-pump case, stays unchanged).
 */
class ReleaseServiceMergedRootPurlMergeTest extends ReleaseServiceMergeTestBase {

	private static final String C1 = ReleaseServiceMergedRootPurlTest.C1;
	private static final String S1 = ReleaseServiceMergedRootPurlTest.S1;
	private static final UUID FIRMWARE = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-000000000465");
	private static final UUID UI = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-000000000466");

	private UUID request(UUID release) throws Exception {
		return svc.getReleaseBomId(release, false, false, false, ArtifactBelongsTo.RELEASE, BomStructureType.FLAT, WU,
				null);
	}

	private static List<RearmIdentifier> purlIdentifiers(String purl) {
		return List.of(ReleaseServiceMergedRootPurlTest.purl(purl));
	}

	// 5
	@Test
	void theProductMergeSendsTheProductsPurlWithTheS10CredentialRemoved() throws Exception {
		when(product.getIdentifiers()).thenReturn(purlIdentifiers(C1));
		unwindsTo(withBom(FIRMWARE, "1.0.0", null), withBom(UI, "2.0.0", null));

		UUID served = request(PRODUCT_RELEASE);

		assertEquals(1, productMerges().size(), merges.toString());
		Merge productMerge = productMerges().get(0);
		assertEquals(productMerge.merged(), served);
		assertEquals(List.of(componentMerges().get(0).merged(), componentMerges().get(1).merged()),
				productMerge.bomIds());
		// the request the product merge sent before, with the stripped purl in place of null
		assertEquals(new RebomOptions("product", "Example Org", "26.10.35", ArtifactBelongsTo.RELEASE, null, false, false,
				null, BomStructureType.FLAT, "sent from ReArm", StripBom.TRUE, "", "", S1,
				RootComponentMergeMode.PRESERVE_UNDER_NEW_ROOT).withMergeVersion(ReleaseService.MERGE_VERSION)
				.withReleaseNode(new ReleaseNodeFacts("Example Org", List.of(), null, null)), productMerge.options());
		assertFalse(Utils.OM.writeValueAsString(productMerge.options()).contains("s3cret"));
		// the children have no purl, so their own merges send none, as before
		componentMerges().forEach(m -> assertEquals(null, m.options().purl()));
	}

	// 6: the export path of a component release merged on its own
	@Test
	void aComponentReleasesOwnMergeSendsItsPurlWithTheS10CredentialRemoved() throws Exception {
		ReleaseData firmware = withBom(FIRMWARE, "1.0.0", null);
		when(firmware.getIdentifiers()).thenReturn(purlIdentifiers(C1));

		UUID served = request(FIRMWARE);

		assertEquals(1, merges.size(), merges.toString());
		Merge merge = merges.get(0);
		assertEquals(merge.merged(), served);
		assertEquals(RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT, merge.options().rootComponentMergeMode());
		assertEquals(S1, merge.options().purl());
		assertEquals("component", merge.options().name());
		assertEquals("Example Org", merge.options().group());
		assertEquals("1.0.0", merge.options().version());
		assertEquals(Integer.valueOf(ReleaseService.MERGE_VERSION), merge.options().mergeVersion());
		assertFalse(Utils.OM.writeValueAsString(merge.options()).contains("s3cret"));
	}

	// 6 with case 2: a component purl with nothing to remove reaches rebom as the identifier's own instance
	@Test
	void aComponentPurlWithNothingToRemoveIsSentAsTheIdentifiersOwnInstance() throws Exception {
		ReleaseData firmware = withBom(FIRMWARE, "1.0.0", null);
		List<RearmIdentifier> ids = purlIdentifiers(new String(S1));
		when(firmware.getIdentifiers()).thenReturn(ids);

		request(FIRMWARE);

		assertEquals(1, merges.size(), merges.toString());
		assertSame(ids.get(0).getIdValue(), merges.get(0).options().purl());
	}
}
