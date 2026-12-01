/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ImportMode;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.dto.ImportSummary;
import io.reliza.service.TeaPublicationService.TeaPublishResult;

/**
 * SAFE-4 architecture 4.4 e1 to e3 (SAFE-20): staged, accepted, auto-rejected and rejected levels, and the
 * unchanged-against-pending or -rejected statement (F-1, F-2). Outcome rows p1, p2, p5 to p9, p15, p16 of 3.10.3.
 */
public class TeaPublicationSafetyContextIntegrationTest extends TeaPublicationSafetyContextTestBase {

	/** e1: p5 then p2; p15 (SBOM_PENDING) skipped; p16 (ambiguous, accepted with a chosen component) published. */
	@Test
	void e1PendingSkippedThenAcceptedPublishedSbomPendingSkippedAmbiguousAcceptedPublished() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a = upload(r, d, ImportMode.STAGE);
		assertEquals(1, summaryOf(a).getProposalsCreated());
		assertEquals(ProposalStatus.PENDING, proposalOf(a).getStatus());

		assertSkipped(publish(r), r, a, notInEffect(1, 1));

		accept(a, null);
		assertPublished(publish(r), r, a, d);

		// p15: the purl is not indexed yet while a reconcile is pending
		String later = purl("later", "1.0.0");
		Rel pending = rel(true, inventoryOf(purl("indexed", "1.0.0")));
		byte[] dp = level(later, "B");
		UUID ap = upload(pending, dp, ImportMode.AUTO_ACCEPT);
		assertEquals(MatchStatus.SBOM_PENDING, proposalOf(ap).getMatchStatus());
		assertEquals(ProposalStatus.PENDING, proposalOf(ap).getStatus());
		assertSkipped(publish(pending), pending, ap, notInEffect(1, 1));

		// p16: the purl matches two inventory components; accepted with one of them
		String twice = purl("twice", "1.0.0");
		Map<UUID, String> inv = new LinkedHashMap<>();
		UUID chosen = UUID.randomUUID();
		inv.put(chosen, twice);
		inv.put(UUID.randomUUID(), twice);
		Rel ambiguous = rel(false, inv);
		byte[] da = level(twice, "B");
		UUID aa = upload(ambiguous, da, ImportMode.AUTO_ACCEPT);
		assertEquals(MatchStatus.AMBIGUOUS, proposalOf(aa).getMatchStatus());
		accept(aa, chosen);
		assertPublished(publish(ambiguous), ambiguous, aa, da);
	}

	/** e2 (F-1): p9, an auto-rejected level leaves no row and is skipped; p1 on a fresh org is published. */
	@Test
	void e2AutoRejectedSkippedAutoAcceptedPublished() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a = upload(r, d, ImportMode.REJECT);
		ImportSummary s = summaryOf(a);
		assertEquals(1, s.getProposalsAutoRejected());
		assertEquals(0, s.getStatementsErrored());
		assertTrue(proposalsOf(a).isEmpty(), proposalsOf(a).toString());
		assertSkipped(publish(r), r, a, notInEffect(1, 1));

		freshOrg();
		String pump2 = purl("pump", "1.0.0");
		Rel r2 = rel(pump2);
		byte[] d2 = level(pump2, "B");
		UUID a2 = upload(r2, d2, ImportMode.AUTO_ACCEPT);
		assertEquals(1, summaryOf(a2).getProposalsAutoAccepted());
		assertPublished(publish(r2), r2, a2, d2);
	}

	/**
	 * e3 (F-2, pending and rejected): A1 staged (p5), the same bytes as A2 auto-accept are unchanged against A1's
	 * pending proposal (p6): both skipped; A1 rejected (p8), A2 now unchanged against a rejected one (p7): both
	 * still skipped.
	 */
	@Test
	void e3UnchangedAgainstPendingAndRejectedSkipped() throws Exception {
		String pump = purl("pump", "1.0.0");
		Rel r = rel(pump);
		byte[] d = level(pump, "B");
		UUID a1 = upload(r, d, ImportMode.STAGE);
		UUID a2 = upload(r, d, ImportMode.AUTO_ACCEPT);
		ImportSummary s2 = summaryOf(a2);
		assertEquals(1, s2.getStatementsUnchanged());
		assertEquals(0, s2.getProposalsAutoAccepted());
		assertTrue(proposalsOf(a2).isEmpty(), proposalsOf(a2).toString());

		TeaPublishResult first = publish(r);
		assertSkipped(first, r, a1, notInEffect(1, 1));
		assertSkipped(first, r, a2, notInEffect(1, 1));

		reject(a1);
		assertEquals(ProposalStatus.REJECTED, proposalOf(a1).getStatus());
		TeaPublishResult second = publish(r);
		assertSkipped(second, r, a1, notInEffect(1, 1));
		assertSkipped(second, r, a2, notInEffect(1, 1));
	}
}
