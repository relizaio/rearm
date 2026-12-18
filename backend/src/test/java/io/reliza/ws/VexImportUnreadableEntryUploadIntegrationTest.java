/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.UserData;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ImportSummary;

/**
 * FDAW-244 section 4 T-9: the artifact upload ({@code addArtifactManual}, then {@code dispatch} and the pipeline)
 * against a real database. A CycloneDX VEX with an entry of an unknown analysis state stores the proposals of the
 * readable entries, and the stored import summary counts and names the refused entry; with 30 refused entries the
 * summary keeps 10 refused-entry lines and the count line (F-6).
 */
class VexImportUnreadableEntryUploadIntegrationTest extends VexImportAuthorityTestBase {

	private static final String STATE_TEXT = "analysis.state \"affected\" is not a CycloneDX analysis state (resolved, "
			+ "resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected)";
	private static final String NO_ANALYSIS_LINE = "1 vulnerability entry skipped: no analysis block (a CycloneDX "
			+ "vulnerability without an analysis section carries no exploitability statement to import)";

	private static String refusedLine(int index, String id) {
		return "vulnerabilities[" + index + "] " + id + ": " + STATE_TEXT + "; the entry was not imported";
	}

	@Test
	void theReadableEntriesAreImportedAndTheRefusedOneIsCountedWithItsReason() throws Exception {
		World w = world();
		UserData u = orgFawUser(w);
		String c0 = cve(), c1 = cve(), c2 = cve();
		String doc = vex(w.purl(), notAffected(c0), new Stmt(c1, "affected", null, "high"), notAffected(c2));
		UUID art = manualUpload(u, w, doc, AnalysisScope.COMPONENT, null);

		List<String> withProposals = proposals(art).stream().map(VexStatementProposalData::getFindingId).sorted()
				.toList();
		assertEquals(List.of(c0, c2).stream().sorted().toList(), withProposals);
		ImportSummary s = summary(art);
		assertEquals(3, s.getStatementsTotal());
		assertEquals(1, s.getStatementsErrored());
		assertEquals(List.of(refusedLine(1, c1)), s.getErrorMessages());
	}

	@Test
	void thirtyRefusedEntriesKeepTenLinesAndTheCountLineInTheStoredSummary() throws Exception {
		World w = world();
		UserData u = orgFawUser(w);
		List<String> ids = new ArrayList<>();
		StringBuilder vulns = new StringBuilder();
		for (int i = 0; i < 30; i++) {
			String id = cve();
			ids.add(id);
			vulns.append("{\"id\":\"").append(id).append("\",\"analysis\":{\"state\":\"affected\"},\"affects\":[{\"ref\":\"")
					.append(w.purl()).append("\"}]},");
		}
		vulns.append("{\"id\":\"").append(cve()).append("\",\"affects\":[{\"ref\":\"").append(w.purl()).append("\"}]},");
		String valid = cve();
		vulns.append("{\"id\":\"").append(valid).append("\",\"ratings\":[{\"severity\":\"high\"}],\"analysis\":")
				.append("{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"},\"affects\":[{\"ref\":\"")
				.append(w.purl()).append("\"}]}");
		String doc = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":[" + vulns
				+ "]}";
		UUID art = manualUpload(u, w, doc, AnalysisScope.COMPONENT, null);

		ImportSummary s = summary(art);
		assertEquals(32, s.getStatementsTotal());
		assertEquals(31, s.getStatementsErrored(), "30 refused plus the no-analysis entry");
		List<String> expected = new ArrayList<>();
		expected.add(NO_ANALYSIS_LINE);
		for (int i = 0; i < 10; i++) expected.add(refusedLine(i, ids.get(i)));
		expected.add("20 more entries were not imported");
		assertEquals(expected, s.getErrorMessages());
		assertEquals(List.of(valid), proposals(art).stream().map(VexStatementProposalData::getFindingId).toList());
	}
}
