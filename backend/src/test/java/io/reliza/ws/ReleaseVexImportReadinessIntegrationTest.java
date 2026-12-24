/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.reliza.service.readiness.ReadinessRule;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.UserData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessOutcome;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessFixtures;
import io.reliza.service.readiness.rules.FindingUnassessedRule;
import io.reliza.service.readiness.rules.OrgScopedAssessmentRule;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-8, with FDAW-211 r3's change: the readiness rows over an analysis the release
 * VEX import wrote. A NOT_AFFECTED with a justification and the chosen discovery method is complete; the same through
 * the upload path, which sends no method, lacks one; an ORG-scope import rests on an organization-wide assessment.
 */
class ReleaseVexImportReadinessIntegrationTest extends ReleaseVexImportTestBase {

	private ReadinessRow row(ReadinessRule rule, World w) throws Exception {
		AssessmentSnapshot s = new AssessmentSnapshot(w.release(),
				findingAssessmentResolver.resolve(rd(w.release()), null), Optional.of(ReadinessFixtures.USABLE_CATALOG));
		assertEquals(1, s.findings().size());
		return rule.evaluate(new ReadinessContext(null, null, null, null, 0, s));
	}

	@Test
	void anImportedNotAffectedWithAMethodIsComplete() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		ReleaseVexImportResult r = previewAndApply(u, w, cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl())),
				AnalysisScope.RELEASE, "AUTO_ACCEPT");
		assertEquals(1, r.applied());
		ReadinessRow row = row(new FindingUnassessedRule(), w);
		assertEquals(ReadinessOutcome.PASS, row.outcome(), row.text());
		assertEquals(ReadinessOutcome.PASS, row(new OrgScopedAssessmentRule(), w).outcome());
	}

	@Test
	void theUploadPathSendsNoMethodAndTheFindingLacksOne() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		UUID art = dispatchAsUser(u, w, cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl())), AnalysisScope.RELEASE);
		VulnAnalysisData va = analysisOf(proposal(art, c));
		assertNull(va.getDiscoveryMethod());
		ReadinessRow row = row(new FindingUnassessedRule(), w);
		assertEquals(ReadinessOutcome.FAIL, row.outcome());
		assertTrue(row.text().contains("discovery method"), row.text());
	}

	@Test
	void anOrgScopeImportRestsOnAnOrganizationWideAssessment() throws Exception {
		World w = world();
		UserData u = importer(w);
		String c = cve();
		seedFindings(w.release(), finding(w.purl(), c, VulnerabilitySeverity.HIGH));
		ReleaseVexImportResult r = previewAndApply(u, w, cdxDoc(entry(c, notAffectedAnalysis(), "high", w.purl())),
				AnalysisScope.ORG, "AUTO_ACCEPT");
		assertEquals(1, r.applied());
		ReadinessRow row = row(new OrgScopedAssessmentRule(), w);
		assertEquals(OrgScopedAssessmentRule.ID, row.rule());
		assertEquals(ReadinessOutcome.FAIL, row.outcome());
		assertEquals(1, row.count());
	}
}
