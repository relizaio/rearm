/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.UserData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatched;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedReason;

/**
 * FDAW-244 section 4 T-8: the release VEX import against a real database, through
 * {@link ReleaseVexImportDataFetcher}. A document with one entry of an unknown analysis state and two readable
 * entries that match findings: the preview counts 3, lists the refused entry as {@code INVALID_STATEMENT} with its
 * reason and previews the two rows at their document index; applying those rows writes both.
 */
class ReleaseVexImportUnreadableEntryIntegrationTest extends ReleaseVexImportTestBase {

	private static final String STATE_TEXT = "analysis.state \"affected\" is not a CycloneDX analysis state (resolved, "
			+ "resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected)";

	@Test
	void theRefusedEntryIsListedAndTheTwoReadableEntriesArePreviewedAndApplied() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c0 = cve(), c1 = cve(), c2 = cve();
		seedFindings(w.release(), finding(w.purl(), c0, VulnerabilitySeverity.HIGH),
				finding(w.purl(), c1, VulnerabilitySeverity.HIGH), finding(w.purl(), c2, VulnerabilitySeverity.HIGH));
		String doc = cdxDoc(entry(c0, notAffectedAnalysis(), "high", w.purl()),
				entry(c1, "{\"state\":\"affected\"}", "high", w.purl()),
				entry(c2, notAffectedAnalysis(), "high", w.purl()));

		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE);
		assertEquals(3, p.statementsTotal());
		assertEquals(1, p.unmatched().size(), "unmatched " + p.unmatched());
		ReleaseVexImportUnmatched refused = p.unmatched().get(0);
		assertEquals(ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, refused.reason());
		assertEquals(1, refused.statementIndex());
		assertEquals(c1, refused.findingId());
		assertEquals(STATE_TEXT, refused.message());
		assertEquals(2, p.rows().size(), "rows " + p.rows());
		assertEquals(0, row(p, c0).statementIndex());
		assertEquals(2, row(p, c2).statementIndex());

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(),
				List.of(row(p, c0), row(p, c2)));
		assertEquals(2, r.applied());
		assertEquals(0, r.errored());
		assertEquals(List.of(), r.skipped());
		UUID art = r.artifact();
		for (String c : List.of(c0, c2)) {
			assertAutoAccepted(proposal(art, c), c);
		}
		assertEquals(List.of(c0, c2).stream().sorted().toList(),
				proposals(art).stream().map(x -> x.getFindingId()).sorted().toList(), "nothing for the refused entry");
	}
}
