/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.SubmissionRefusal;
import io.reliza.model.VulnAnalysisData;
import io.reliza.service.readiness.rules.OrgScopedAssessmentRule;

/**
 * FDAW-165 T-1 and T-2: row 19, {@link OrgScopedAssessmentRule}, counts every line an organization-wide record
 * answers, complete or not, suppressed or not; the gate refuses on it alone; the service needs a rule of its id.
 */
class OrgScopedAssessmentRuleTest {

	static final String P1 = "pkg:npm/vite@5.4.8";
	static final String P2 = "pkg:npm/lodash@4.17.20";
	static final String P3 = "pkg:npm/axios@1.6.0";
	static final String FAIL_1_OF_3 = "1 of 3 findings rest on an assessment recorded once for the whole organization;"
			+ " confirm each for this release or assess it for this release";

	static final OrgScopedAssessmentRule RULE = new OrgScopedAssessmentRule();

	static VulnAnalysisData.AnalysisHistory notAffected() {
		return ReadinessFixtures.entry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
				"The device never loads it at run time.", null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null);
	}

	static VulnAnalysisData.AnalysisHistory inTriage() {
		return ReadinessFixtures.entry(AnalysisState.IN_TRIAGE, null, null, null, null, null, null, null, null);
	}

	static ResolvedFinding org(String cve, String purl, AnalysisState group, VulnAnalysisData.AnalysisHistory e) {
		return ReadinessFixtures.line(cve, purl, group, e, false, AnalysisScope.ORG);
	}

	/** A line answered by a narrow (RELEASE) record of a source release, not the documented one (rule 4). */
	static ResolvedFinding sourceRelease(String cve, String purl) {
		ResolvedFinding l = ReadinessFixtures.line(cve, purl, AnalysisState.NOT_AFFECTED, notAffected(), false);
		l.record().setScopeUuid(new UUID(0L, 9L));
		return l;
	}

	static ReadinessRow rowOf(List<ResolvedFinding> lines) {
		return RULE.evaluate(new ReadinessContext(null, null, null, null, 0,
				new AssessmentSnapshot(ReadinessFixtures.RELEASE, lines, Optional.of(ReadinessFixtures.USABLE_CATALOG))));
	}

	@Test
	void theRuleAsDeclared() {
		assertEquals("VULN_ORG_SCOPED_UNCONFIRMED", RULE.id());
		assertEquals("Organization-wide assessments confirmed for this release", RULE.label());
		assertEquals(ReadinessSeverity.MUST_FIX, RULE.severity());
		assertEquals(190, RULE.order());
		assertEquals("CONFIRM_ORG_ASSESSMENTS", ReadinessVerbs.CONFIRM_ORG_ASSESSMENTS);
	}

	@Test
	void aNoFindings() {
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
				"No findings to assess", null, List.of(), false), rowOf(List.of()));
	}

	@Test
	void bNarrowRecordsPass() {
		ReadinessRow row = rowOf(List.of(
				ReadinessFixtures.line("CVE-2024-0001", P1, AnalysisState.NOT_AFFECTED, notAffected(), false,
						AnalysisScope.RELEASE),
				ReadinessFixtures.line("CVE-2024-0002", P1, AnalysisState.NOT_AFFECTED, notAffected(), false,
						AnalysisScope.BRANCH),
				ReadinessFixtures.line("CVE-2024-0003", P1, AnalysisState.NOT_AFFECTED, notAffected(), false,
						AnalysisScope.COMPONENT),
				sourceRelease("CVE-2024-0004", P1)));
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
				"No finding rests on an organization-wide assessment", null, List.of(), false), row);
	}

	@Test
	void cOneCompleteOrgLineOfThree() {
		ReadinessRow row = rowOf(List.of(
				org("CVE-2024-0001", P1, AnalysisState.NOT_AFFECTED, notAffected()),
				ReadinessFixtures.line("CVE-2024-0002", P2, AnalysisState.NOT_AFFECTED, notAffected(), false),
				ReadinessFixtures.line("CVE-2024-0003", P3, AnalysisState.NOT_AFFECTED, notAffected(), false)));
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.FAIL, 1, null, FAIL_1_OF_3,
				"CONFIRM_ORG_ASSESSMENTS", List.of(new ReadinessItem("CVE-2024-0001|" + P1 + "|NOT_AFFECTED",
						"CVE-2024-0001 on " + P1, "organization-wide assessment")), false), row);
	}

	@Test
	void dAnOrgLineInTriageIsCountedNotComplete() {
		ReadinessRow row = rowOf(List.of(org("CVE-2024-0001", P1, AnalysisState.IN_TRIAGE, inTriage())));
		assertEquals(ReadinessOutcome.FAIL, row.outcome());
		assertEquals(1, row.count());
		assertEquals("organization-wide assessment, not complete", row.items().get(0).detail());
	}

	@Test
	void eASuppressedOrgLineIsCounted() {
		ResolvedFinding l = org("CVE-2024-0001", P1, AnalysisState.NOT_AFFECTED, notAffected());
		assertTrue(l.suppressed());
		ReadinessRow row = rowOf(List.of(l));
		assertEquals(List.of(ReadinessOutcome.FAIL, 1), List.of(row.outcome(), row.count()));
	}

	@Test
	void fTwoLinesOfOneKeySplitByGroupState() {
		ResolvedFinding a = org("CVE-2024-0001", P1, AnalysisState.EXPLOITABLE, notAffected());
		// the same record answers the second group
		ResolvedFinding b = new ResolvedFinding(a.finding(), AnalysisState.NOT_AFFECTED, List.of(), a.record(), a.entry(),
				a.effectiveState());
		ReadinessRow row = rowOf(List.of(a, b));
		assertEquals(2, row.count());
		assertEquals("2 of 2 findings rest on an assessment recorded once for the whole organization; confirm each for"
				+ " this release or assess it for this release", row.text());
		assertEquals(List.of("CVE-2024-0001|" + P1 + "|EXPLOITABLE", "CVE-2024-0001|" + P1 + "|NOT_AFFECTED"),
				row.items().stream().map(ReadinessItem::key).toList());
	}

	@Test
	void gHundredAndOneLines() {
		List<ResolvedFinding> lines = new ArrayList<>();
		for (int i = 0; i < 101; i++) {
			lines.add(org(String.format("CVE-2024-%04d", i), P1, AnalysisState.NOT_AFFECTED, notAffected()));
		}
		ReadinessRow row = rowOf(lines);
		assertEquals(101, row.count());
		assertEquals(100, row.items().size());
		assertTrue(row.itemsTruncated());
	}

	@Test
	void hALineWithNoRecordIsNotCounted() {
		ReadinessRow row = rowOf(List.of(ReadinessFixtures.line("CVE-2024-0001", P1, AnalysisState.IN_TRIAGE, null, false)));
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.MUST_FIX, ReadinessOutcome.PASS, 0, null,
				"No finding rests on an organization-wide assessment", null, List.of(), false), row);
		assertFalse(row.itemsTruncated());
	}

	@Test
	void aMissingReadingThrowsSoTheServiceWritesAnErrorRow() {
		ReadinessContext none = new ReadinessContext(null, null, null, null, 0,
				new AssessmentSnapshot(ReadinessFixtures.RELEASE, null, null));
		assertThrows(RuntimeException.class, () -> RULE.evaluate(none));
		ReadinessRow row = ReadinessFixtures.service().evaluate(none).rows().stream()
				.filter(r -> RULE.id().equals(r.rule())).findFirst().orElseThrow();
		assertEquals(List.of(ReadinessOutcome.ERROR, ReadinessSeverity.MUST_FIX), List.of(row.outcome(), row.severity()));
	}

	// ------------------------------------------------------------------ T-2

	@Test
	void t2TheGateRefusesOnThisRowAlone() {
		ReadinessRow row = rowOf(List.of(
				org("CVE-2024-0001", P1, AnalysisState.NOT_AFFECTED, notAffected()),
				ReadinessFixtures.line("CVE-2024-0002", P2, AnalysisState.NOT_AFFECTED, notAffected(), false),
				ReadinessFixtures.line("CVE-2024-0003", P3, AnalysisState.NOT_AFFECTED, notAffected(), false)));
		ReadinessReport report = ReadinessGateTest.report(Map.of(RULE.id(), row));
		assertEquals(Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN, "1 must-fix item open: " + FAIL_1_OF_3)),
				ReadinessGate.refusalOf(report, ReadinessService.REQUIRED_RULES));
	}

	@Test
	void t2TheServiceRefusesToStartWithoutTheRule() {
		List<ReadinessRule> without = ReadinessFixtures.rules().stream().filter(r -> !RULE.id().equals(r.id())).toList();
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> new ReadinessService(without));
		assertEquals("No readiness rule has the id VULN_ORG_SCOPED_UNCONFIRMED", e.getMessage());
	}
}
