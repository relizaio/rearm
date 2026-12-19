/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentGap;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.UserData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessFixtures;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.rules.FindingUnassessedRule;

/**
 * FDAW-220 round 4, T-17 parity (tester T-1): an import that makes a Not affected finding carrying a residual risk
 * conclusion exploitable again previews {@link AssessmentGap#CONCLUSION_NOT_RECONFIRMED}, and the preview's gaps
 * are the gaps the release's readiness reads for that finding once the row is applied, with
 * {@code VULN_FINDING_UNASSESSED} failing on it.
 */
class ReleaseVexImportReconfirmParityIntegrationTest extends ReleaseVexImportTestBase {

	@Test
	void thePreviewGapsAreTheReadinessGapsAfterApply() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		VulnAnalysisData stored = createAnalysis(w, AnalysisScope.RELEASE, w.purl(), c, d -> {
			d.setState(AnalysisState.NOT_AFFECTED);
			d.setJustification(codeNotReachable());
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
			d.setResidualRiskRationale("Reachable only from the service port, which the device closes.");
		});
		String stamp = stored.getConcludedAt();
		assertTrue(null != stamp, "the create stamps the conclusion");

		String doc = cdxDoc(entry(c, exploitableAnalysis("Reachable from the service port."), "high", w.purl()));
		// the discovery method apply sends (the base's apply always sends SBOM_ANALYSIS)
		ReleaseVexImportPreview p = preview(u, w, doc, AnalysisScope.RELEASE, "discoveryMethod", "SBOM_ANALYSIS");
		List<AssessmentGap> previewed = row(p, c).gaps();
		assertTrue(previewed.contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED), "preview gaps " + previewed);
		VulnAnalysisData unchanged = storedAnalysis(w, w.purl(), c, AnalysisScope.RELEASE);
		assertEquals(1, unchanged.getAnalysisHistory().size(), "the preview writes nothing");
		assertEquals(stamp, unchanged.getConcludedAt());

		ReleaseVexImportResult r = apply(u, w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT", p.documentDigest(), p.rows());
		if (0 == r.applied()) {
			assertEquals(1, r.staged(), "result " + r);
			acceptByHand(u, proposal(r.artifact(), c).getUuid(), null);
		}
		VulnAnalysisData after = storedAnalysis(w, w.purl(), c, AnalysisScope.RELEASE);
		assertEquals(AnalysisState.EXPLOITABLE, after.getAnalysisState());
		assertEquals(stamp, after.getConcludedAt(), "apply carries the stamp");

		List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd(w.release()), null);
		ResolvedFinding line = lines.stream().filter(l -> c.equals(l.finding().vulnId())).findFirst().orElseThrow();
		assertEquals(AssessmentCompleteness.gapsOf(line, line.knownExploited()), previewed);

		AssessmentSnapshot s = new AssessmentSnapshot(w.release(), lines, Optional.of(ReadinessFixtures.USABLE_CATALOG));
		ReadinessRow row = new FindingUnassessedRule().evaluate(new ReadinessContext(null, null, null, null, 0, s));
		assertEquals(ReadinessOutcome.FAIL, row.outcome(), row.text());
		assertTrue(row.text().contains("carries a residual risk conclusion from before it became exploitable again"),
				row.text());
	}
}
