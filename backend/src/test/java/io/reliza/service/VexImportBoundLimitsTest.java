/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ImportSummary;
import io.reliza.ws.App;

/**
 * The three limits of the VEX import's plan, each above and at its boundary, through the upload's
 * entry: a document above a limit is refused with nothing written and no exception, one at the
 * limit is imported. Scope ORG: every reference is one candidate at the organization. The fixture
 * indexes the purls each document names, because an ORG target needs a release of the organization
 * to hold the purl (SAFE-1 REQ-105).
 */
@SpringBootTest(classes = {App.class})
public class VexImportBoundLimitsTest extends VexProposalImportTestBase {

	/** T-337: the limit on proposals, above it (five) and at it (four). */
	@Test
	public void theLimitOnProposals() throws Exception {
		Fixture f = fixture(purls("t337-", 5).toArray(String[]::new));
		limit(MAX_PROPOSALS, 4L);

		UUID above = UUID.randomUUID();
		Before before = before(f, above);
		ImportSummary refused = uploadCdx(f, above, AnalysisScope.ORG,
				cdx(notAffected("CVE-2026-33701", purls("t337-", 5))));
		assertRefused(refused, f, above, before);

		UUID at = UUID.randomUUID();
		List<String> four = purls("t337-", 4);
		ImportSummary imported = uploadCdx(f, at, AnalysisScope.ORG, cdx(notAffected("CVE-2026-33701", four)));
		assertNotRefused(imported);
		assertEquals(4, imported.getProposalsCreated());
		List<VexStatementProposalData> rows = proposalsOf(at);
		assertEquals(4, withStatus(rows, ProposalStatus.PENDING).size());
		assertEquals(0, withStatus(rows, ProposalStatus.SUPERSEDED).size());
		assertEquals(minimized(four), locationsOf(rows));
		for (VexStatementProposalData p : rows) {
			assertEquals(AnalysisScope.ORG, p.getScope());
			assertEquals(f.org(), p.getScopeUuid());
		}
	}

	/** T-338: the limit on proposal text, at 3 x s - 1 (refused) and at 3 x s (imported). */
	@Test
	public void theLimitOnProposalText() throws Exception {
		Fixture f = fixture(purls("t338-", 3).toArray(String[]::new));
		String doc = cdx(notAffected("CVE-2026-33801", purls("t338-", 3)));
		long s = cdxTextLength(doc);

		limit(MAX_PROPOSAL_CHARS, 3 * s - 1);
		UUID above = UUID.randomUUID();
		Before before = before(f, above);
		assertRefused(uploadCdx(f, above, AnalysisScope.ORG, doc), f, above, before);

		limit(MAX_PROPOSAL_CHARS, 3 * s);
		UUID at = UUID.randomUUID();
		assertImportedThreePending(uploadCdx(f, at, AnalysisScope.ORG, doc), at);
	}

	/** T-339: the limit on dedupe reads, at 3 x 3 x (s + 1,000) - 1 (refused) and at it (imported). */
	@Test
	public void theLimitOnDedupeReads() throws Exception {
		Fixture f = fixture(purls("t339-", 3).toArray(String[]::new));
		String doc = cdx(notAffected("CVE-2026-33901", purls("t339-", 3)));
		long reads = 3 * 3 * (cdxTextLength(doc) + 1_000L);

		limit(MAX_DEDUPE_READ_CHARS, reads - 1);
		UUID above = UUID.randomUUID();
		Before before = before(f, above);
		assertRefused(uploadCdx(f, above, AnalysisScope.ORG, doc), f, above, before);

		limit(MAX_DEDUPE_READ_CHARS, reads);
		UUID at = UUID.randomUUID();
		assertImportedThreePending(uploadCdx(f, at, AnalysisScope.ORG, doc), at);
	}

	private void assertImportedThreePending(ImportSummary s, UUID artifact) {
		assertNotRefused(s);
		assertEquals(3, s.getProposalsCreated());
		List<VexStatementProposalData> rows = proposalsOf(artifact);
		assertEquals(3, rows.size());
		assertEquals(3, withStatus(rows, ProposalStatus.PENDING).size());
	}
}
