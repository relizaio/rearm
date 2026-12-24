/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.Utils.StripBom;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;

/**
 * FDAW-465 architecture-2 4.1 cases 8a and 8b (REQ-465-1; threat model T-1, functional review F-1): the release SBOM
 * identity upload of {@link ReleaseSbomService#ensureVersion}, by a package and by a TEA writer, sends rebom the
 * release's preferred purl with the S10 credential removed as the root of its stored copy; every other option is what
 * the first package and TEA writes of ReleaseSbomServiceTest send. A class of its own on
 * {@link ReleaseSbomServiceTestBase}: the shared ReleaseSbomServiceTest is not appended to.
 */
class ReleaseSbomServiceRootPurlTest extends ReleaseSbomServiceTestBase {

	private static final String C1 = ReleaseServiceMergedRootPurlTest.C1;
	private static final String S1 = ReleaseServiceMergedRootPurlTest.S1;
	private static final String T1 = ReleaseServiceMergedRootPurlTest.T1;
	private static final String U1 = ReleaseServiceMergedRootPurlTest.U1;
	private static final String R1 = ReleaseServiceMergedRootPurlTest.R1;

	private RearmIdentifier withPurl(String value) {
		RearmIdentifier id = ReleaseServiceMergedRootPurlTest.purl(value);
		rd.setIdentifiers(new ArrayList<>(List.of(id)));
		return id;
	}

	/** The options of the one upload so far. */
	private RebomOptions sentOptions() throws Exception {
		ArgumentCaptor<RebomOptions> options = ArgumentCaptor.forClass(RebomOptions.class);
		verify(synthetic).upload(any(UUID.class), any(ArtifactDto.class), any(Resource.class), options.capture(), any());
		return options.getValue();
	}

	/** What the identity upload sent before this task, with {@code purl} as the root. */
	private static RebomOptions expected(String purl) {
		return new RebomOptions("pump", "Acme", "1.2.3", ArtifactBelongsTo.SYNTHETIC, null, StripBom.FALSE, purl);
	}

	private void firstWrite(ReleaseSbomWriter writer) throws Exception {
		EnsureOutcome o = ensure(doc("pkg:generic/a@1"), writer);
		assertTrue(o.created());
	}

	// 8a
	@Test
	void aFirstPackageWriteSendsTheIdentityRootWithTheS10CredentialRemoved() throws Exception {
		withPurl(C1);
		firstWrite(pkg());
		assertEquals(expected(S1), sentOptions());
	}

	// 8a
	@Test
	void aFirstTeaWriteSendsTheIdentityRootWithTheS10CredentialRemoved() throws Exception {
		withPurl(C1);
		firstWrite(tea(UUID.randomUUID()));
		assertEquals(expected(S1), sentOptions());
	}

	// 8a
	@Test
	void aTokenAloneIsRemovedFromTheIdentityRoot() throws Exception {
		withPurl(T1);
		firstWrite(pkg());
		assertEquals(expected(U1), sentOptions());
	}

	// 8b
	@Test
	void aPurlWithNothingToRemoveIsSentAsTheIdentifiersOwnInstance() throws Exception {
		RearmIdentifier id = withPurl(new String(S1));
		firstWrite(pkg());
		RebomOptions sent = sentOptions();
		assertEquals(expected(S1), sent);
		assertSame(id.getIdValue(), sent.purl());
	}

	// 8b: S10 keeps a repository_url without a scheme; a change here is a change to the S10 rule shared with rebom,
	// not a fix to this test.
	@Test
	void aSchemelessRepositoryUrlIsSentAsStored() throws Exception {
		RearmIdentifier id = withPurl(R1);
		firstWrite(tea(UUID.randomUUID()));
		RebomOptions sent = sentOptions();
		assertEquals(expected(R1), sent);
		assertSame(id.getIdValue(), sent.purl());
	}
}
