/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData;
import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.dto.ImportSummary;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * SAFE-4 architecture 4.4 e4 to e6 (SAFE-20): accepted levels later superseded or overridden, a level in effect
 * through another target of the release's chain, in-place versions, a superseded pending proposal, and levels the
 * release's own view does not show (unmatched, carried). Outcome rows p1, p3, p4, p5, p6, p10 to p14 of 3.10.3.
 */
public class TeaPublicationSafetyContextSupersedeIntegrationTest extends TeaPublicationSafetyContextTestBase {

	/**
	 * e4 (F-2, accepted then superseded): A1 auto-accepted (p1) and A2 unchanged against it (p3) are published; D2
	 * at the same identity supersedes D's record (p11): A1 and A2 skipped, D2 published. Separately (p4): D accepted
	 * at ORG scope from release S is the level release R shows, so R's own pending COMPONENT upload of D is published.
	 */
	@Test
	void e4AcceptedPublishedThenSupersededSkippedOrgRecordPublishesPendingUpload() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a1 = upload(r, d, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a1).getProposalsAutoAccepted());
		UUID a2 = upload(r, d, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a2).getStatementsUnchanged());
		assertTrue(proposalsOf(a2).isEmpty(), proposalsOf(a2).toString());

		TeaPublishResult both = publish(r);
		assertPublished(both, r, a1, d);
		assertPublished(both, r, a2, d);

		byte[] d2 = level(pump, "C");
		UUID a3 = upload(r, d2, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a3).getProposalsAutoAccepted());
		TeaPublishResult superseded = publish(r);
		assertSkipped(superseded, r, a1, notInEffect(1, 1));
		assertSkipped(superseded, r, a2, notInEffect(1, 1));
		assertPublished(superseded, r, a3, d2);

		// p4: the ORG record from S is R's level for the key, byte for byte
		String shared = purl("shared", "2.0.0");
		Rel s = rel(shared);
		Rel rr = rel(shared);
		byte[] ds = level(shared, "B");
		UUID onS = stored(s, ds);
		assertEquals(1, runImport(onS, s, ds, ImportMode.AUTO_ACCEPT, AnalysisScope.ORG).getProposalsAutoAccepted());
		UUID onR = stored(rr, ds);
		assertEquals(1, runImport(onR, rr, ds, ImportMode.STAGE, AnalysisScope.COMPONENT).getProposalsCreated());
		assertEquals(ProposalStatus.PENDING, proposalOf(onR).getStatus());
		assertPublished(publish(rr), rr, onR, ds);
	}

	/**
	 * e5 (F-2 in place, F-5): a new in-place version of a staged A1 with the same bytes is unchanged against its own
	 * pending proposal (p6): skipped. On a fresh release a staged A1 whose proposal a later staged upload of the
	 * lineage supersedes (p10) is skipped, and so is that later upload A2 (p5).
	 */
	@Test
	void e5InPlaceUnchangedSkippedSupersededPendingSkipped() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a1 = upload(r, d, ImportMode.STAGE);
		newVersion(a1, "2", d);
		ImportSummary again = runImport(a1, r, d, ImportMode.STAGE, AnalysisScope.COMPONENT);
		assertEquals(1, again.getStatementsUnchanged());
		assertEquals(0, again.getProposalsCreated());
		assertEquals("2", artifactService.getArtifactData(a1).orElseThrow().getVersion());
		assertSkipped(publish(r), r, a1, notInEffect(1, 1));

		String pump2 = purl("pump", "1.0.0");
		Rel f = rel(pump2);
		byte[] df = level(pump2, "B");
		UUID b1 = upload(f, df, ImportMode.STAGE);
		byte[] d3 = level(pump2, "C");
		UUID b2 = upload(f, d3, ImportMode.STAGE);
		assertEquals(ProposalStatus.SUPERSEDED, proposalOf(b1).getStatus());
		assertEquals(ProposalStatus.PENDING, proposalOf(b2).getStatus());
		ArtifactData stored = artifactService.getArtifactData(b1).orElseThrow();
		ResponseEntity<byte[]> content = sharedArtifactSpy.downloadArtifact(stored).block();
		assertArrayEquals(df, content.getBody());

		TeaPublishResult res = publish(f);
		assertSkipped(res, f, b1, notInEffect(1, 1));
		assertSkipped(res, f, b2, notInEffect(1, 1));
	}

	/**
	 * e6: a COMPONENT-scope D overridden by a RELEASE-scope E of the same key (p12): D skipped, E published; an
	 * unmatched level accepted with a chosen component (p13): skipped; F accepted on R1 of component K, the same F
	 * on R3 of K whose inventory holds only the next version shows only as carried there (p14): R3 skipped, R1
	 * published.
	 */
	@Test
	void e6OverriddenUnmatchedAndCarriedSkipped() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID ad = stored(r, d);
		assertEquals(1, runImport(ad, r, d, ImportMode.STAGE, AnalysisScope.COMPONENT).getProposalsCreated());
		accept(ad, null);
		byte[] e = level(pump, "C");
		UUID ae = stored(r, e);
		assertEquals(1, runImport(ae, r, e, ImportMode.STAGE, AnalysisScope.RELEASE).getProposalsCreated());
		accept(ae, null);
		TeaPublishResult overridden = publish(r);
		assertSkipped(overridden, r, ad, notInEffect(1, 1));
		assertPublished(overridden, r, ae, e);

		// p13
		String inInventory = purl("present", "1.0.0");
		Rel u = rel(inInventory);
		byte[] du = level(purl("absent", "1.0.0"), "B");
		UUID au = upload(u, du, ImportMode.AUTO_ACCEPT);
		assertEquals(MatchStatus.UNMATCHED, proposalOf(au).getMatchStatus());
		accept(au, u.componentOf(inInventory));
		assertEquals(ProposalStatus.ACCEPTED, proposalOf(au).getStatus());
		assertSkipped(publish(u), u, au, notInEffect(1, 1));

		// p14
		String base = "pkg:generic/safe20-" + UUID.randomUUID().toString().substring(0, 8) + "/carried";
		Rel r1 = rel(base + "@1.0.0");
		byte[] df = level(base + "@1.0.0", "B");
		UUID f1 = upload(r1, df, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(f1).getProposalsAutoAccepted());
		Rel r3 = sibling(r1, base + "@2.0.0");
		UUID f3 = upload(r3, df, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(f3).getStatementsUnchanged());
		SafetyContextService.ReleaseLevels view = safetyContextSpy.appliedFor(org.getUuid(),
				sharedReleaseService.getReleaseData(r3.release()).orElseThrow(), false);
		assertEquals(1, view.levels().size(), view.toString());
		assertTrue(view.levels().get(0).carried(), view.toString());
		assertSkipped(publish(r3), r3, f3, notInEffect(1, 1));
		assertPublished(publish(r1), r1, f1, df);
	}
}
