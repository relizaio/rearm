/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData;

/**
 * FDAW-465 architecture-2 4.1 cases 1 to 4 (REQ-465-1; threat model T-1): {@link ReleaseService#mergedRootPurlOf}, the
 * purl both merge paths and the release SBOM identity upload send to rebom as the root, is the release's preferred
 * purl with the S10 credential removed by UrlCredentials.stripPurl. Pure: no collaborator.
 */
class ReleaseServiceMergedRootPurlTest {

	/** FDAW-465 architecture-2 4 fixtures: a user name with a password in a vcs_url with a scheme, and its S10 strip. */
	static final String C1 = "pkg:generic/dev@1.0.0?vcs_url=https%3A%2F%2Fuser%3As3cret%40git.example.com%2Fdev.git";
	static final String S1 = "pkg:generic/dev@1.0.0?vcs_url=https%3A%2F%2Fgit.example.com%2Fdev.git";
	/** A token alone in an https download_url, and its S10 strip. */
	static final String T1 = "pkg:generic/dev@1.0.0?download_url=https%3A%2F%2Ftok%40dl.example.com%2Fdev.tgz";
	static final String U1 = "pkg:generic/dev@1.0.0?download_url=https%3A%2F%2Fdl.example.com%2Fdev.tgz";
	/** Residual (S10 keeps it): a repository_url without a scheme, as the purl specification writes an oci one. */
	static final String R1 = "pkg:oci/app@sha256%3Aabc?repository_url=user%3As3cret%40registry.example.com%2Fns";
	/** Residual (S10 keeps it): a user name alone in a git+ssh vcs_url. */
	static final String G1 = "pkg:generic/lib@1.0?vcs_url=git%2Bssh%3A%2F%2Fgit%40github.com%2Facme%2Flib.git";

	static ReleaseData releaseWith(RearmIdentifier... identifiers) {
		ReleaseData rd = new ReleaseData();
		rd.setIdentifiers(new ArrayList<>(List.of(identifiers)));
		return rd;
	}

	static RearmIdentifier purl(String value) {
		return new RearmIdentifier(RearmIdentifierType.PURL, value);
	}

	// 1
	@Test
	void theMergedRootTakesThePreferredPurlWithTheS10CredentialRemoved() {
		String stripped = ReleaseService.mergedRootPurlOf(releaseWith(purl(C1)));
		assertEquals(S1, stripped);
		assertFalse(stripped.contains("s3cret"), stripped);
	}

	// 1
	@Test
	void aTokenAloneInAnHttpsUrlIsRemovedFromTheMergedRoot() {
		String stripped = ReleaseService.mergedRootPurlOf(releaseWith(purl(T1)));
		assertEquals(U1, stripped);
		assertFalse(stripped.contains("tok%40"), stripped);
	}

	// 2
	@Test
	void aPurlWithNothingToRemoveIsTheIdentifiersOwnInstance() {
		RearmIdentifier id = purl(new String(S1));
		assertSame(id.getIdValue(), ReleaseService.mergedRootPurlOf(releaseWith(id)));
	}

	// 3: S10 keeps these; a change here is a change to the S10 rule shared with rebom, not a fix to this test.
	@Test
	void aSchemelessRepositoryUrlAndAUserNameAloneInGitSshAreSentAsStored() {
		RearmIdentifier r = purl(R1);
		RearmIdentifier g = purl(G1);
		assertSame(r.getIdValue(), ReleaseService.mergedRootPurlOf(releaseWith(r)));
		assertSame(g.getIdValue(), ReleaseService.mergedRootPurlOf(releaseWith(g)));
	}

	// 4
	@Test
	void noIdentifiersOrOnlyACpeGiveNoRootPurl() {
		assertNull(ReleaseService.mergedRootPurlOf(releaseWith()));
		assertNull(ReleaseService.mergedRootPurlOf(new ReleaseData()));
		assertNull(ReleaseService.mergedRootPurlOf(
				releaseWith(new RearmIdentifier(RearmIdentifierType.CPE, "cpe:2.3:a:acme:dev:1.0.0:*:*:*:*:*:*:*"))));
	}

	// 4: pickPreferredPurl is unchanged, so a sid purl still wins over a plain one, whatever their order.
	@Test
	void aSidPurlStillWinsOverAPlainPurl() {
		String sid = "pkg:sid/example.com/dev@1.0.0";
		assertEquals(sid, ReleaseService.mergedRootPurlOf(releaseWith(purl(C1), purl(sid))));
		assertEquals(sid, ReleaseService.mergedRootPurlOf(releaseWith(purl(sid), purl(C1))));
	}
}
