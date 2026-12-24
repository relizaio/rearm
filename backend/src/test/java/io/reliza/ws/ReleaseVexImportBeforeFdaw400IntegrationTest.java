/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.service.OpenVexService;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-400 4.11 (a): a ReARM VEX exported before FDAW-400 (the committed {@code rearm-full.cdx.json}, whose
 * NOT_AFFECTED statement states a risk level and controls) still imports with them kept on the record, and ReARM's
 * CycloneDX VEX and OpenVEX of that record leave them out, as the finding analysis dialog hides them for that state.
 */
class ReleaseVexImportBeforeFdaw400IntegrationTest extends ReleaseVexImportTestBase {

	private static final String TYPED = "CVE-2026-41001";
	private static final String DETAIL = "The parser is never called with input from the network. Only the build"
			+ " reads it. | Discovery method: Supplier notification";

	@Autowired OpenVexService openVexService;

	private static String fixture(String name) throws IOException {
		try (InputStream in = ReleaseVexImportBeforeFdaw400IntegrationTest.class
				.getResourceAsStream("/vex-release-import/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static JsonNode vulnerability(JsonNode doc, String id) {
		for (JsonNode v : doc.path("vulnerabilities")) {
			if (id.equals(v.path("id").asString())) return v;
		}
		throw new AssertionError(id + " not in " + doc);
	}

	@Test
	void aVexExportedBeforeFdaw400ImportsItsRiskLevelAndControlsAndTheExportHidesThem() throws Exception {
		World base = world();
		World w = new World(base.org(), base.a(), base.branch(), base.release(), base.bom(), base.inbound(),
				base.outbound(), ReleaseVexImportFixtureWriterTest.PURL);
		seedFindings(w.release(), finding(ReleaseVexImportFixtureWriterTest.PURL, TYPED, VulnerabilitySeverity.HIGH));
		String doc = fixture("rearm-full.cdx.json");

		ReleaseVexImportResult r = previewAndApply(importer(w), w, doc, AnalysisScope.RELEASE, "AUTO_ACCEPT");
		assertEquals(1, r.applied(), "result " + r);

		VulnAnalysisData va = storedAnalysis(w, ReleaseVexImportFixtureWriterTest.PURL, TYPED, AnalysisScope.RELEASE);
		assertEquals(AnalysisState.NOT_AFFECTED, va.getAnalysisState());
		assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, va.getDiscoveryMethod());
		assertEquals(RiskLevel.LOW, va.getRiskLevel(), "import keeps the stated risk level");
		assertEquals(List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"),
				new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use"),
				new RiskControl(RiskControlType.PLANNED_UPDATE, "Parser update in 2.5.0")), va.getControls(),
				"import keeps the stated controls in order");

		JsonNode v = vulnerability(Utils.OM.readTree(
				releaseService.generateCdxVex(rd(w.release()), true, true, null, null)), TYPED);
		assertEquals(DETAIL, v.path("analysis").path("detail").asString());
		List<String> names = new ArrayList<>();
		for (JsonNode p : v.path("properties")) {
			names.add(p.path("name").asString());
			if ("reliza:assessment:discoveryMethod".equals(p.path("name").asString())) {
				assertEquals("SUPPLIER_NOTIFICATION", p.path("value").asString());
			}
		}
		assertTrue(names.contains("reliza:assessment:discoveryMethod"), "properties " + names);
		assertFalse(names.contains("reliza:assessment:riskLevel"), "properties " + names);
		assertFalse(names.contains("reliza:assessment:control"), "properties " + names);

		JsonNode openVex = Utils.OM.readTree(openVexService.generateOpenVex(rd(w.release()), true, true, null, null));
		String impact = null;
		for (JsonNode s : openVex.path("statements")) {
			if (TYPED.equals(s.path("vulnerability").path("name").asString())) impact = s.path("impact_statement").asString();
		}
		assertEquals(DETAIL, impact);
	}
}
