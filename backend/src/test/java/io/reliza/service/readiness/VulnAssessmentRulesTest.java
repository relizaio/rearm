/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.SubmissionRefusal;
import io.reliza.model.VulnAnalysisData;
import io.reliza.service.readiness.rules.FindingUnassessedRule;
import io.reliza.service.readiness.rules.KevAffectsDeviceRule;
import io.reliza.service.readiness.rules.KevUnassessedRule;

/**
 * FDAW-17 / FDAW-73 row 27 (REQ-348, REQ-349): (a) the three rules are plain objects that read their context only;
 * (b) the gate over reports of the three rows, with this design's required list; (c) the required list holds the
 * three ids in order.
 */
class VulnAssessmentRulesTest {

	static final String CVE_A = "CVE-2025-31125";
	static final String CVE_B = "CVE-2024-0001";
	static final String CVE_C = "CVE-2024-0002";
	static final String CVE_Z = "CVE-2020-9999";
	static final String P1 = "pkg:npm/vite@5.4.8";
	static final String P2 = "pkg:npm/lodash@4.17.20";
	static final List<RiskControl> CTL = List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"));

	static final String NOT_ENABLED = "No KEV catalog is enabled for this organization, so the release cannot be checked"
			+ " against one; an organization administrator enables the CISA KEV integration under Organization Settings >"
			+ " Integrations";

	static VulnAnalysisData.AnalysisHistory exploitable(String details) {
		return ReadinessFixtures.entry(AnalysisState.EXPLOITABLE, null, details, List.of(AnalysisResponse.UPDATE), null,
				null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, CTL);
	}

	/** L1 to L7 of row 12. */
	static List<ResolvedFinding> seven() {
		return List.of(
				ReadinessFixtures.line(CVE_A, P1, AnalysisState.EXPLOITABLE,
						exploitable("Reachable only from the service port."), true),
				ReadinessFixtures.line(CVE_A, P2, AnalysisState.NOT_AFFECTED, ReadinessFixtures.entry(
						AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_PRESENT, " ", null, null, null,
						DiscoveryMethod.SBOM_ANALYSIS, null, null), true),
				ReadinessFixtures.line(CVE_B, P1, null, null, false),
				ReadinessFixtures.line(CVE_B, P2, AnalysisState.EXPLOITABLE, exploitable(""), false),
				ReadinessFixtures.line(CVE_C, P1, AnalysisState.IN_TRIAGE, ReadinessFixtures.entry(AnalysisState.IN_TRIAGE,
						null, null, null, null, null, null, null, null), true),
				ReadinessFixtures.line(CVE_C, P2, AnalysisState.RESOLVED, ReadinessFixtures.entry(AnalysisState.RESOLVED,
						null, "Fixed in 5.4.9.", null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null), null),
				ReadinessFixtures.line(CVE_Z, null, AnalysisState.NOT_AFFECTED, null, true));
	}

	static ReadinessContext ctx(AssessmentSnapshot s) {
		return new ReadinessContext(null, null, null, null, 0, s);
	}

	static final List<ReadinessRule> RULES = List.of(new KevUnassessedRule(), new FindingUnassessedRule(),
			new KevAffectsDeviceRule());

	static List<ReadinessRow> rows(AssessmentSnapshot s) {
		return RULES.stream().map(r -> r.evaluate(ctx(s))).toList();
	}

	static List<Object> sevOutCount(ReadinessRow r) {
		return List.of(r.severity(), r.outcome(), r.count());
	}

	// ------------------------------------------------------------------ (a)

	@Test
	void aTheRulesAreBuiltWithoutArgumentAndHoldNoField() {
		for (ReadinessRule r : RULES) {
			for (Field f : r.getClass().getDeclaredFields()) {
				assertTrue(Modifier.isStatic(f.getModifiers()), r.getClass().getSimpleName() + "." + f.getName());
			}
		}
		assertEquals(List.of("VULN_KEV_UNASSESSED", "VULN_FINDING_UNASSESSED", "VULN_KEV_AFFECTS_DEVICE"),
				RULES.stream().map(ReadinessRule::id).toList());
		assertEquals(List.of(ReadinessSeverity.MUST_FIX, ReadinessSeverity.MUST_FIX, ReadinessSeverity.REVIEW),
				RULES.stream().map(ReadinessRule::severity).toList());
		assertEquals(List.of("Known exploited (KEV) findings are assessed", "Every finding has an assessment",
				"Known exploited (KEV) findings that affect the device"), RULES.stream().map(ReadinessRule::label).toList());
	}

	@Test
	void aTheSevenLinesWithAUsableCatalog() {
		List<ReadinessRow> r = rows(new AssessmentSnapshot(UUID.randomUUID(), seven(),
				Optional.of(ReadinessFixtures.USABLE_CATALOG)));
		assertEquals(List.of(ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 3), sevOutCount(r.get(0)));
		assertEquals(List.of(ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 3), sevOutCount(r.get(1)));
		assertEquals(List.of(ReadinessSeverity.REVIEW, ReadinessOutcome.FAIL, 1), sevOutCount(r.get(2)));
	}

	@Test
	void aTheSevenLinesWithoutACatalog() {
		ReadinessRow kev = new KevUnassessedRule().evaluate(ctx(new AssessmentSnapshot(UUID.randomUUID(), seven(),
				Optional.empty())));
		assertEquals(List.of(ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 3), sevOutCount(kev));
		assertEquals(NOT_ENABLED, kev.text());
	}

	@Test
	void aNoFindingWithAUsableCatalogPassesTheThree() {
		assertEquals(List.of(
				new ReadinessRow("VULN_KEV_UNASSESSED", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
						"No known exploited (KEV) findings", null, List.of(), false),
				new ReadinessRow("VULN_FINDING_UNASSESSED", ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
						"No findings to assess", null, List.of(), false),
				new ReadinessRow("VULN_KEV_AFFECTS_DEVICE", ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
						"No known exploited (KEV) finding is assessed as exploitable in this device", null, List.of(),
						false)),
				rows(ReadinessFixtures.noFindings(UUID.randomUUID())));
	}

	// ------------------------------------------------------------------ (b): the gate, with this design's list

	static final List<RequiredRule> THREE = List.of(
			new RequiredRule("VULN_KEV_UNASSESSED", "Known exploited (KEV) findings are assessed"),
			new RequiredRule("VULN_FINDING_UNASSESSED", "Every finding has an assessment"),
			new RequiredRule("VULN_KEV_AFFECTS_DEVICE", "Known exploited (KEV) findings that affect the device"));

	static ReadinessRow row(String rule, ReadinessOutcome outcome) {
		ReadinessSeverity sev = "VULN_KEV_AFFECTS_DEVICE".equals(rule) ? ReadinessSeverity.REVIEW
				: ReadinessSeverity.MUST_FIX;
		return new ReadinessRow(rule, sev, outcome, ReadinessOutcome.PASS == outcome ? 0 : 1, null,
				ReadinessOutcome.ERROR == outcome ? ReadinessService.ERROR_TEXT : rule + " " + outcome, null, List.of(),
				false);
	}

	static Optional<GateRefusal> gate(ReadinessRow... rows) {
		return ReadinessGate.refusalOf(new ReadinessReport("2", List.of(rows)), THREE);
	}

	static ReadinessRow kev(ReadinessOutcome o) {
		return row("VULN_KEV_UNASSESSED", o);
	}

	static ReadinessRow finding(ReadinessOutcome o) {
		return row("VULN_FINDING_UNASSESSED", o);
	}

	static ReadinessRow review(ReadinessOutcome o) {
		return row("VULN_KEV_AFFECTS_DEVICE", o);
	}

	static String failed(String labels) {
		return "Readiness could not be checked, so nothing was changed: " + labels
				+ ". Rebuild the draft; if it fails again, contact your ReARM administrator.";
	}

	static final ReadinessOutcome PASS = ReadinessOutcome.PASS;
	static final ReadinessOutcome FAIL = ReadinessOutcome.FAIL;
	static final ReadinessOutcome ERROR = ReadinessOutcome.ERROR;

	@Test
	void bTheGateOverTheThreeRows() {
		assertEquals(Optional.empty(), gate(kev(PASS), finding(PASS), review(PASS)));
		// a review row does not refuse
		assertEquals(Optional.empty(), gate(kev(PASS), finding(PASS), review(FAIL)));
		assertEquals(SubmissionRefusal.MUST_FIX_OPEN,
				gate(kev(FAIL), finding(PASS), review(PASS)).orElseThrow().refusal());
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failed("Known exploited (KEV) findings are assessed"))), gate(finding(PASS), review(PASS)));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failed("Known exploited (KEV) findings that affect the device"))), gate(kev(PASS), finding(PASS)));
		assertEquals(SubmissionRefusal.READINESS_CHECK_FAILED,
				gate(kev(PASS), finding(ERROR), review(PASS)).orElseThrow().refusal());
		// a review row's error refuses too
		assertEquals(SubmissionRefusal.READINESS_CHECK_FAILED,
				gate(kev(PASS), finding(PASS), review(ERROR)).orElseThrow().refusal());
		// an error comes before an open must-fix row
		assertEquals(SubmissionRefusal.READINESS_CHECK_FAILED,
				gate(kev(FAIL), finding(ERROR), review(PASS)).orElseThrow().refusal());
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failed("Known exploited (KEV) findings are assessed; Known exploited (KEV) findings that affect the"
						+ " device"))), gate(finding(PASS)));
	}

	@Test
	void bARowOutsideTheListIsTheAdditionalCheckOnceAndLast() {
		ReadinessRow extra = new ReadinessRow("TEST_THROWS", ReadinessSeverity.REVIEW, ERROR, 0, null,
				ReadinessService.ERROR_TEXT, null, List.of(), false);
		ReadinessRow extra2 = new ReadinessRow("TEST_THROWS_TOO", ReadinessSeverity.REVIEW, ERROR, 0, null,
				ReadinessService.ERROR_TEXT, null, List.of(), false);
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failed("an additional check"))), gate(kev(PASS), finding(PASS), review(PASS), extra));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
				failed("Every finding has an assessment; an additional check"))),
				gate(extra, kev(PASS), finding(ERROR), review(PASS), extra2));
	}

	@Test
	void bTwoOpenMustFixRowsListTheKevRowFirst() {
		GateRefusal g = gate(finding(FAIL), kev(FAIL), review(PASS)).orElseThrow();
		assertEquals(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN,
				"2 must-fix items open: VULN_KEV_UNASSESSED FAIL; VULN_FINDING_UNASSESSED FAIL"), g);
	}

	// ------------------------------------------------------------------ (c)

	@Test
	void cTheRequiredListHoldsTheThreeInOrder() {
		List<String> ids = new ArrayList<>(ReadinessService.REQUIRED_RULES.stream().map(RequiredRule::id).toList());
		int at = ids.indexOf("VULN_KEV_UNASSESSED");
		assertTrue(at >= 0);
		assertEquals(List.of("VULN_KEV_UNASSESSED", "VULN_FINDING_UNASSESSED", "VULN_KEV_AFFECTS_DEVICE"),
				ids.subList(at, at + 3));
		assertEquals(THREE, ReadinessService.REQUIRED_RULES.subList(at, at + 3));
		assertTrue(RULES.get(0).order() < RULES.get(1).order() && RULES.get(1).order() < RULES.get(2).order());
		assertEquals(List.of(150, 160, 170), RULES.stream().map(ReadinessRule::order).toList());
	}
}
