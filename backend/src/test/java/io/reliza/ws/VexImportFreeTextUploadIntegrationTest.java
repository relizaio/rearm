/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.dto.ImportSummary;

/**
 * FDAW-232 T-5 (R-6 (c), architecture 3.1, 3.2 step 1 and 3.2.1): a statement whose details, recommendation or
 * workaround is longer than 20 000 characters or holds a control or invisible formatting character is refused on
 * the upload paths: errored with a message that names the field and shows the id rendered, nothing stored for it,
 * the other statements imported; a statement that matches nothing is not checked.
 */
class VexImportFreeTextUploadIntegrationTest extends VexImportAuthorityTestBase {

	private static final String DETAILS_TOO_LONG = ": The VEX details is longer than 20000 characters";
	private static final String RECOMMENDATION_CHARS =
			": The VEX recommendation holds a control or invisible formatting character";
	private static final String WORKAROUND_CHARS = ": The VEX workaround holds a control or invisible formatting character";

	/** One CycloneDX vulnerability: EXPLOITABLE, rated high, on {@code ref}, with the three texts (null: absent). */
	private record TextStmt(String id, String ref, String detail, String recommendation, String workaround) {}

	private static String doc(TextStmt... statements) {
		List<Object> vulns = new ArrayList<>();
		for (TextStmt s : statements) {
			Map<String, Object> analysis = new LinkedHashMap<>();
			analysis.put("state", "exploitable");
			if (null != s.detail()) analysis.put("detail", s.detail());
			Map<String, Object> v = new LinkedHashMap<>();
			v.put("id", s.id());
			v.put("ratings", List.of(Map.of("severity", "high")));
			if (null != s.recommendation()) v.put("recommendation", s.recommendation());
			if (null != s.workaround()) v.put("workaround", s.workaround());
			v.put("analysis", analysis);
			v.put("affects", List.of(Map.of("ref", s.ref())));
			vulns.add(v);
		}
		Map<String, Object> bom = new LinkedHashMap<>();
		bom.put("bomFormat", "CycloneDX");
		bom.put("specVersion", "1.6");
		bom.put("version", 1);
		bom.put("vulnerabilities", vulns);
		return Utils.OM.writeValueAsString(bom);
	}

	private ApiKey orgFawKey(World w) throws RelizaException {
		return freeformKey(w, grant(PermissionScope.ORGANIZATION, w.orgUuid(), PermissionFunction.RESOURCE,
				PermissionFunction.FINDING_ANALYSIS_WRITE));
	}

	/** The bad statement errored with {@code message}, nothing stored for it; the good one auto-accepted. */
	private ImportSummary assertRefusedBesideAGoodOne(World w, ApiKey key, TextStmt bad, String message)
			throws Exception {
		String good = cve();
		Map<UUID, String> before = analysisState(w);
		UUID art = progUpload(key, w, doc(bad, new TextStmt(good, w.purl(), "fine", null, null)),
				AnalysisScope.COMPONENT, null);
		ImportSummary s = summary(art);
		assertEquals(1, s.getStatementsErrored(), message);
		assertEquals(List.of(message), s.getErrorMessages());
		assertTrue(proposals(art).stream().noneMatch(p -> bad.id().equals(p.getFindingId())), "no proposal for it");
		VexStatementProposalData g = proposal(art, good);
		assertAutoAccepted(g, "the good statement");
		assertEquals(before.size() + 1, analysisState(w).size(), "one analysis: the good statement's");
		return s;
	}

	@Test
	void tooLongDetailsAreRefusedAndTheNextStatementImported() throws Exception {
		World w = world();
		String id = cve();
		String longDetail = "0123456789abcdefghijklmnopqrst".repeat(667);
		assertTrue(longDetail.length() > 20_000);
		ImportSummary s = assertRefusedBesideAGoodOne(w, orgFawKey(w),
				new TextStmt(id, w.purl(), longDetail, null, null), id + DETAILS_TOO_LONG);
		// (f) the text is not echoed
		assertTrue(s.getErrorMessages().stream().noneMatch(m -> m.contains(longDetail.substring(0, 30))));
	}

	@Test
	void aBidiOverrideOrAZeroWidthSpaceIsRefused() throws Exception {
		World w = world();
		String id1 = cve();
		ImportSummary s = assertRefusedBesideAGoodOne(w, orgFawKey(w),
				new TextStmt(id1, w.purl(), null, "upgrade \u202E now", null), id1 + RECOMMENDATION_CHARS);
		assertTrue(s.getErrorMessages().stream().noneMatch(m -> m.contains("\u202E")), "(f)");
		String id2 = cve();
		assertRefusedBesideAGoodOne(w, orgFawKey(w), new TextStmt(id2, w.purl(), null, null, "turn\u200Boff"),
				id2 + WORKAROUND_CHARS);
	}

	@Test
	void onTheStagePathTheBadStatementIsErroredNotStaged() throws Exception {
		World w = world();
		String bad = cve();
		String good = cve();
		UUID art = progUpload(componentKey(w), w, doc(new TextStmt(bad, w.purl(), "a".repeat(20_001), null, null),
				new TextStmt(good, w.purl(), "fine", null, null)), AnalysisScope.COMPONENT, null);
		ImportSummary s = summary(art);
		assertEquals(1, s.getStatementsErrored());
		assertEquals(List.of(bad + DETAILS_TOO_LONG), s.getErrorMessages());
		assertTrue(proposals(art).stream().noneMatch(p -> bad.equals(p.getFindingId())), "(c) not staged");
		assertStagedForPermission(proposal(art, good), "(c) the good statement");
		assertEquals(Map.of(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 1), demotions(s));
	}

	@Test
	void tabAndLineBreaksAreImported() throws Exception {
		World w = world();
		String id = cve();
		UUID art = progUpload(orgFawKey(w), w, doc(new TextStmt(id, w.purl(), "line one\n\tline two", null, null)),
				AnalysisScope.COMPONENT, null);
		assertEquals(0, summary(art).getStatementsErrored());
		assertAutoAccepted(proposal(art, id), "(d) TAB and LF");
	}

	@Test
	void anUnmatchedStatementIsNotChecked() throws Exception {
		World w = world();
		String id = cve();
		UUID art = progUpload(orgFawKey(w), w,
				doc(new TextStmt(id, randomPurl(), "a".repeat(20_001), "bad \u202E", null)), AnalysisScope.COMPONENT,
				null);
		ImportSummary s = summary(art);
		assertEquals(1, s.getStatementsUnmatched(), "(e) unmatched");
		assertEquals(0, s.getStatementsErrored(), "(e) not errored");
	}

	@Test
	void theRefusedStatementsIdIsShownNotEchoed() throws Exception {
		World w = world();
		// 80 code points; U+202E at the 12th and an LF at the 20th
		String id = "CVE-2099-12\u202E3456789\nX" + "y".repeat(59);
		assertEquals(80, id.codePointCount(0, id.length()));
		String rendered = "CVE-2099-12?3456789?X" + "y".repeat(43) + "...";
		String good = cve();
		UUID art = progUpload(orgFawKey(w), w, doc(new TextStmt(id, w.purl(), null, null, "turn\u200Boff"),
				new TextStmt(good, w.purl(), null, null, null)), AnalysisScope.COMPONENT, null);
		ImportSummary s = summary(art);
		assertEquals(1, s.getStatementsErrored());
		assertEquals(List.of(rendered + WORKAROUND_CHARS), s.getErrorMessages());
		String entry = s.getErrorMessages().get(0);
		assertFalse(entry.contains("\u202E"));
		assertFalse(entry.contains("\n"));
		assertFalse(entry.contains(id));
		assertAutoAccepted(proposal(art, good), "(g) the good statement");
	}
}
