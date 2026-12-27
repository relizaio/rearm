/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.reliza.model.VdrAnalysisState;
import io.reliza.model.VdrAnalysisState.Derived;
import io.reliza.model.VdrAnalysisState.Reason;
import io.reliza.service.readiness.rules.VulnSbomNotAnalysedRule;

/**
 * FDAW-224 T-1: row 20 over each row of the 3.1 table (outcome, severity, verb, items, count, text), the null
 * analysis, the defensive null reason, and the wording checks (no uuid; security F-2: no over-claim).
 */
class VulnSbomNotAnalysedRuleTest {

	static final VulnSbomNotAnalysedRule RULE = new VulnSbomNotAnalysedRule();
	static final ZonedDateTime AT = ZonedDateTime.parse("2026-11-14T00:00:00Z");

	static final String NO_SBOM = "No SBOM is attached to this release or to its component releases, so no vulnerability"
			+ " analysis ran; attach the release's SBOM, then rebuild the draft";
	static final String NOT_SCANNABLE = "No SBOM of this release has a component that ReARM can scan for vulnerabilities"
			+ " (the scan matches components by package URL), so no vulnerability analysis ran; attach an SBOM whose"
			+ " components carry package URLs, then rebuild the draft";
	static final String PARTIAL_1_OF_2 = "1 of 2 releases in this package has no SBOM that ReARM can scan for"
			+ " vulnerabilities, so its components were not analysed; attach an SBOM whose components carry package URLs"
			+ " to it, then rebuild the draft";
	static final String PARTIAL_2_OF_3 = "2 of 3 releases in this package have no SBOM that ReARM can scan for"
			+ " vulnerabilities, so their components were not analysed; attach an SBOM whose components carry package"
			+ " URLs to each, then rebuild the draft";
	static final String PENDING_1_OF_1 = "1 of 1 release in this package waits for its vulnerability scan, a first scan"
			+ " or one whose results ReARM has not read for every package; rebuild the draft after the scan has finished, or"
			+ " ask an administrator of the organization if it does not finish";
	static final String PENDING_2_OF_4 = "2 of 4 releases in this package wait for their vulnerability scan, a first"
			+ " scan or one whose results ReARM has not read for every package; rebuild the draft after the scan has finished,"
			+ " or ask an administrator of the organization if it does not finish";

	static ReadinessContext ctx(Derived analysis) {
		return new ReadinessContext(null, null, null, null, 0, null, List.of(), List.of(), analysis);
	}

	static ReadinessRow rowOf(Derived analysis) {
		return RULE.evaluate(ctx(analysis));
	}

	static void assertFail(Derived d, int count, String text) {
		ReadinessRow r = rowOf(d);
		assertEquals(new ReadinessRow("VULN_SBOM_NOT_ANALYSED", ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, count,
				null, text, null, List.of(), false), r);
	}

	@Test
	void aTheRuleIsRow20MustFix() {
		assertEquals("VULN_SBOM_NOT_ANALYSED", RULE.id());
		assertEquals("Vulnerability scan ran on an SBOM of each release", RULE.label());
		assertEquals("Vulnerability scan ran on an SBOM of each release", VulnSbomNotAnalysedRule.LABEL);
		assertEquals(ReadinessSeverity.MUST_FIX, RULE.severity());
		assertEquals(200, RULE.order());
	}

	@Test
	void bCompletedPasses() {
		ReadinessRow r = rowOf(new Derived(VdrAnalysisState.COMPLETED, null, AT, 3, 0, 0));
		assertEquals(new ReadinessRow("VULN_SBOM_NOT_ANALYSED", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0,
				null, "Vulnerability scan ran on an SBOM of each release: Pass", null, List.of(), false), r);
		assertEquals(ReadinessOutcome.PASS, rowOf(ReadinessContext.ANALYSIS_COMPLETED).outcome());
	}

	@Test
	void cPartialFails() {
		assertFail(new Derived(VdrAnalysisState.PARTIAL, null, AT, 1, 1, 0), 1, PARTIAL_1_OF_2);
		assertFail(new Derived(VdrAnalysisState.PARTIAL, null, AT, 1, 2, 0), 2, PARTIAL_2_OF_3);
	}

	@Test
	void dNotAnalysedFailsForEachReason() {
		assertFail(new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.NO_SBOM, null, 0, 1, 0), 1, NO_SBOM);
		assertFail(new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SBOM_NOT_SCANNABLE, null, 0, 1, 0), 1,
				NOT_SCANNABLE);
		assertFail(new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SCAN_PENDING, null, 0, 0, 1), 1, PENDING_1_OF_1);
		assertFail(new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SCAN_PENDING, null, 2, 0, 2), 2, PENDING_2_OF_4);
	}

	@Test
	void eANullReasonGivesTheNoSbomText() {
		assertFail(new Derived(VdrAnalysisState.NOT_ANALYSED, null, null, 0, 1, 0), 1, NO_SBOM);
	}

	@Test
	void fNoCountedReleaseStillCountsOne() {
		// a derivation with no counted unit (never derived; defensive): count is at least 1
		assertEquals(1, rowOf(new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.NO_SBOM, null, 0, 0, 0)).count());
	}

	@Test
	void gANullAnalysisThrows() {
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> rowOf(null));
		assertEquals("the vulnerability analysis state was not read", e.getMessage());
		// through the service: the ERROR row
		assertNull(ctx(null).analysis());
	}

	static List<String> allTexts() {
		List<String> texts = new ArrayList<>(List.of(VulnSbomNotAnalysedRule.LABEL,
				rowOf(new Derived(VdrAnalysisState.COMPLETED, null, AT, 1, 0, 0)).text()));
		for (Derived d : List.of(new Derived(VdrAnalysisState.PARTIAL, null, AT, 1, 1, 0),
				new Derived(VdrAnalysisState.PARTIAL, null, AT, 1, 2, 0),
				new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.NO_SBOM, null, 0, 1, 0),
				new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SBOM_NOT_SCANNABLE, null, 0, 1, 0),
				new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SCAN_PENDING, null, 0, 0, 1),
				new Derived(VdrAnalysisState.NOT_ANALYSED, Reason.SCAN_PENDING, null, 2, 0, 2),
				new Derived(VdrAnalysisState.NOT_ANALYSED, null, null, 0, 1, 0))) {
			texts.add(rowOf(d).text());
		}
		return texts;
	}

	@Test
	void hNoTextCarriesAUuid() {
		Pattern uuid = Pattern.compile("[0-9a-f]{8}-");
		for (String t : allTexts()) assertFalse(uuid.matcher(t).find(), t);
	}

	@Test
	void iNoTextOverClaims() {
		List<String> texts = allTexts();
		assertEquals(9, texts.size());
		for (String t : texts) {
			String l = t.toLowerCase(Locale.ROOT);
			for (String banned : List.of("complete", "all sboms", "fda", "complian")) {
				assertFalse(l.contains(banned), banned + " in: " + t);
			}
			assertTrue(!t.isBlank());
		}
	}
}
