/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.model.SubmissionRefusal;

/**
 * FDAW-16 row 5: the pure gate. An ERROR row or a required rule without a row refuses READINESS_CHECK_FAILED,
 * naming labels in the required list's order; else an open MUST_FIX row refuses MUST_FIX_OPEN, its texts in the
 * required list's order; a REVIEW row neither refuses nor is counted or listed.
 */
class ReadinessGateTest {

	static final String SUPPLIER_FAIL = "Supplier name: 5 of 10 not met";
	static final String SUPPORT_FAIL = "Level of support: 1 of 2 not met";

	static ReadinessSeverity severityOf(String rule) {
		return "DEVICE_DATES".equals(rule) || "OPTIONAL_PARTS_OFF".equals(rule) || "VULN_KEV_AFFECTS_DEVICE".equals(rule)
				|| "VULN_UNCONTROLLED".equals(rule)
				? ReadinessSeverity.REVIEW
				: ReadinessSeverity.MUST_FIX;
	}

	static ReadinessRow row(String rule, ReadinessOutcome outcome, String text) {
		return new ReadinessRow(rule, severityOf(rule), outcome, ReadinessOutcome.PASS == outcome ? 0 : 1, null, text,
				null, List.of(), false);
	}

	/** Every required rule PASS, except the rules of {@code changed}, and no row for the rules of {@code absent}. */
	static ReadinessReport report(Map<String, ReadinessRow> changed, String... absent) {
		List<String> without = List.of(absent);
		List<ReadinessRow> rows = new ArrayList<>();
		for (RequiredRule r : ReadinessService.REQUIRED_RULES) {
			if (without.contains(r.id())) continue;
			rows.add(changed.getOrDefault(r.id(), row(r.id(), ReadinessOutcome.PASS, r.label() + ": Pass")));
		}
		return new ReadinessReport("1", rows);
	}

	static Optional<GateRefusal> gate(ReadinessReport r) {
		return ReadinessGate.refusalOf(r, ReadinessService.REQUIRED_RULES);
	}

	static String failedText(String labels) {
		return "Readiness could not be checked, so nothing was changed: " + labels
				+ ". Rebuild the draft; if it fails again, contact your ReARM administrator.";
	}

	@Test
	void aAllPassIsEmpty() {
		assertEquals(Optional.empty(), gate(report(Map.of())));
	}

	@Test
	void bReviewRowsFailingIsEmpty() {
		assertEquals(Optional.empty(), gate(report(Map.of(
				"DEVICE_DATES", row("DEVICE_DATES", ReadinessOutcome.FAIL, "Device dates"),
				"OPTIONAL_PARTS_OFF", row("OPTIONAL_PARTS_OFF", ReadinessOutcome.FAIL, "2 optional parts")))));
	}

	@Test
	void cOneMustFixAndOneReviewListsTheMustFixOnly() {
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN, "1 must-fix item open: " + SUPPLIER_FAIL)),
				gate(report(Map.of(
						"SBOM_SUPPLIER", row("SBOM_SUPPLIER", ReadinessOutcome.FAIL, SUPPLIER_FAIL),
						"DEVICE_DATES", row("DEVICE_DATES", ReadinessOutcome.FAIL, "Device dates")))));
	}

	@Test
	void dTwoMustFixInTheRequiredOrderNotTheReportOrder() {
		List<ReadinessRow> rows = new ArrayList<>(report(Map.of(), "SBOM_SUPPLIER", "SUPPORT_LEVEL").rows());
		// the report holds row 9 before row 3
		rows.add(0, row("SBOM_SUPPLIER", ReadinessOutcome.FAIL, SUPPLIER_FAIL));
		rows.add(0, row("SUPPORT_LEVEL", ReadinessOutcome.FAIL, SUPPORT_FAIL));
		rows.replaceAll(r -> "DEVICE_DATES".equals(r.rule()) ? row("DEVICE_DATES", ReadinessOutcome.FAIL, "Device dates") : r);
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN,
				"2 must-fix items open: " + SUPPLIER_FAIL + "; " + SUPPORT_FAIL)), gate(new ReadinessReport("1", rows)));
	}

	@Test
	void eAReviewRowInErrorRefusesTheCheck() {
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failedText("Device support dates"))), gate(report(Map.of(
						"DEVICE_DATES", row("DEVICE_DATES", ReadinessOutcome.ERROR, ReadinessService.ERROR_TEXT)))));
	}

	@Test
	void fARequiredRuleWithoutARowRefusesTheCheck() {
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED, failedText("Cover summary"))),
				gate(report(Map.of(), "COVER_SUMMARY")));
	}

	@Test
	void gAnErrorWinsOverAnOpenMustFix() {
		assertEquals(SubmissionRefusal.READINESS_CHECK_FAILED, gate(report(Map.of(
				"SBOM_SUPPLIER", row("SBOM_SUPPLIER", ReadinessOutcome.FAIL, SUPPLIER_FAIL),
				"SBOM_TIMESTAMP", row("SBOM_TIMESTAMP", ReadinessOutcome.ERROR, ReadinessService.ERROR_TEXT))))
				.orElseThrow().refusal());
	}

	/** FDAW-224 T-3: row 20 FAIL alone refuses MUST_FIX_OPEN; row 20 ERROR refuses READINESS_CHECK_FAILED. */
	@Test
	void gTheSbomAnalysisRowRefusesOnItsOwn() {
		String fail = "1 of 2 releases in this package has no SBOM that ReARM can scan for vulnerabilities, so its"
				+ " components were not analysed; attach an SBOM whose components carry package URLs to it, then rebuild"
				+ " the draft";
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN, "1 must-fix item open: " + fail)),
				gate(report(Map.of("VULN_SBOM_NOT_ANALYSED",
						row("VULN_SBOM_NOT_ANALYSED", ReadinessOutcome.FAIL, fail)))));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failedText("Vulnerability scan ran on an SBOM of each release"))),
				gate(report(Map.of("VULN_SBOM_NOT_ANALYSED",
						row("VULN_SBOM_NOT_ANALYSED", ReadinessOutcome.ERROR, ReadinessService.ERROR_TEXT)))));
	}

	/**
	 * FDAW-227 T-4: row 21 is a review row: FAIL alone refuses nothing; beside an open must-fix row the refusal lists
	 * the must-fix row's text only; ERROR refuses READINESS_CHECK_FAILED naming its label.
	 */
	@Test
	void gTheUncontrolledRiskRowIsAReviewRow() {
		String fail = "1 of 3 findings of this release is assessed as exploitable with the residual risk conclusion Not"
				+ " acceptable (uncontrolled risk)";
		ReadinessRow open = row("VULN_UNCONTROLLED", ReadinessOutcome.FAIL, fail);
		assertEquals(ReadinessSeverity.REVIEW, open.severity());
		assertEquals(Optional.empty(), gate(report(Map.of("VULN_UNCONTROLLED", open))));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN, "1 must-fix item open: " + SUPPLIER_FAIL)),
				gate(report(Map.of("VULN_UNCONTROLLED", open,
						"SBOM_SUPPLIER", row("SBOM_SUPPLIER", ReadinessOutcome.FAIL, SUPPLIER_FAIL)))));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failedText("Uncontrolled risks in this release"))),
				gate(report(Map.of("VULN_UNCONTROLLED",
						row("VULN_UNCONTROLLED", ReadinessOutcome.ERROR, ReadinessService.ERROR_TEXT)))));
	}

	@Test
	void hAnErrorOfAnUnknownRuleIsTheAdditionalCheck() {
		List<ReadinessRow> rows = new ArrayList<>(report(Map.of()).rows());
		rows.add(new ReadinessRow("KEV_FINDINGS", ReadinessSeverity.MUST_FIX, ReadinessOutcome.ERROR, 0, null,
				ReadinessService.ERROR_TEXT, null, List.of(), false));
		GateRefusal g = gate(new ReadinessReport("1", rows)).orElseThrow();
		assertEquals(SubmissionRefusal.READINESS_CHECK_FAILED, g.refusal());
		assertEquals(failedText("an additional check"), g.text());
		assertTrue(g.text().endsWith(
				"an additional check. Rebuild the draft; if it fails again, contact your ReARM administrator."));
	}

	@Test
	void iTwoRowsOfTheSameRuleKeepTheFirst() {
		// a malformed report that somehow holds two rows for SBOM_SUPPLIER: the gate keeps the first (PASS) and
		// ignores the duplicate FAIL, so the required rule reads as satisfied
		List<ReadinessRow> rows = new ArrayList<>(report(Map.of()).rows());
		rows.add(row("SBOM_SUPPLIER", ReadinessOutcome.FAIL, SUPPLIER_FAIL));
		assertEquals(Optional.empty(), gate(new ReadinessReport("1", rows)));
	}
}
