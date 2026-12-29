/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-400 4.4 (walk 2 W17): a finding assessed exploitable with a risk level and controls and then moved to not
 * affected, as the dialog sends it ({@link AssessmentFields#NONE}: keep), prints neither in the VDR, the CycloneDX VEX
 * or the OpenVEX, though the record keeps them; back to exploitable, every typed field prints again.
 */
class ReleaseVdrHiddenAssessmentFieldsIntegrationTest extends AssessmentIntegrationTestBase {

	private static final String SUPPRESSED = "reliza:assessment:suppressed=true";
	private static final String DISCOVERY = "reliza:assessment:discoveryMethod=SBOM_ANALYSIS";
	private static final List<String> TYPED_A = List.of(DISCOVERY, "reliza:assessment:riskLevel=MEDIUM",
			"reliza:assessment:control=COMPENSATING: Network segmentation",
			"reliza:assessment:control=LABELING: Stated in the instructions for use");
	private static final String NOT_REACHED = "The parser is never called.";
	private static final String NOT_AFFECTED_DETAIL = NOT_REACHED + " | Discovery method: SBOM analysis";
	private static final String DETAIL_A = REACHABLE + " | Discovery method: SBOM analysis | Risk level: Medium"
			+ " | Control (Compensating): Network segmentation | Control (Labeling): Stated in the instructions for use";

	@Autowired OpenVexService openVexService;

	private String impactStatement(UUID release, String id) throws Exception {
		JsonNode openVex = Utils.OM.readTree(openVexService.generateOpenVex(rd(release), true, false, null, null));
		for (JsonNode s : openVex.path("statements")) {
			if (id.equals(s.path("vulnerability").path("name").asString())) return s.path("impact_statement").asString();
		}
		throw new AssertionError(id + " not in " + openVex);
	}

	@Test
	void aFindingMovedToNotAffectedDropsItsRiskLevelAndControls() throws Exception {
		World w = componentRelease(null);
		seedFindings(w.release(), finding(P1, CVE_A, false));
		VulnAnalysisData r = completeExploitable(AnalysisScope.RELEASE, w.release(), P1, CVE_A, SEGMENTATION,
				INSTRUCTIONS);
		vulnAnalysisService.updateAnalysisState(r.getUuid(), AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE, NOT_REACHED, null, null, null, null, null,
				AssessmentFields.NONE, WU);

		JsonNode v = vulnerability(vdr(w.release()), CVE_A);
		assertEquals(List.of(SUPPRESSED, DISCOVERY), pairs(v));
		assertEquals(NOT_AFFECTED_DETAIL, v.path("analysis").path("detail").asString());
		JsonNode x = vulnerability(Utils.OM.readTree(releaseService.generateCdxVex(rd(w.release()), true, false, null,
				null)), CVE_A);
		assertEquals(List.of(SUPPRESSED, DISCOVERY), pairs(x));
		assertEquals(NOT_AFFECTED_DETAIL, x.path("analysis").path("detail").asString());
		assertEquals(NOT_AFFECTED_DETAIL, impactStatement(w.release(), CVE_A));

		// no data change: the record keeps what it was given
		VulnAnalysisData stored = vulnAnalysisService.getVulnAnalysisData(r.getUuid()).orElseThrow();
		assertEquals(RiskLevel.MEDIUM, stored.getRiskLevel());
		assertEquals(List.of(SEGMENTATION, INSTRUCTIONS), stored.getControls());

		vulnAnalysisService.updateAnalysisState(r.getUuid(), AnalysisState.EXPLOITABLE, null, REACHABLE, null, null,
				null, null, null, AssessmentFields.NONE, WU);
		JsonNode back = vulnerability(vdr(w.release()), CVE_A);
		assertEquals(TYPED_A, pairs(back));
		assertEquals(DETAIL_A, back.path("analysis").path("detail").asString());
	}
}
