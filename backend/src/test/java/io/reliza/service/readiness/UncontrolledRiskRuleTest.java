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
import java.util.Optional;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.AwarenessSource;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.VulnAnalysisData;
import io.reliza.service.readiness.rules.FindingUnassessedRule;
import io.reliza.service.readiness.rules.UncontrolledRiskRule;

/**
 * FDAW-227 T-2: row 21, {@link UncontrolledRiskRule}, a review row that lists the lines assessed as exploitable with
 * the residual risk conclusion Not acceptable; texts hold counts only, details the awareness date; wording claims
 * only what the row checks.
 */
public class UncontrolledRiskRuleTest {

	static final String P1 = "pkg:npm/vite@5.4.8";
	static final String P2 = "pkg:npm/lodash@4.17.20";
	static final String P3 = "pkg:npm/axios@1.6.0";
	static final UncontrolledRiskRule RULE = new UncontrolledRiskRule();

	/** The words no text of row 21 may hold (FDAW-227 3.2), case-insensitive; "Sign" as a whole word below. */
	static final List<String> BANNED = List.of("is controlled", "complete", "fda", "complian", "reportable", "overdue",
			"exempt", "non-compliant", "critical", "signed", "approved", "authorized");
	static final Pattern SIGN = Pattern.compile("\\bSign\\b");
	static final Pattern UUID_LIKE = Pattern.compile("[0-9a-f]{8}-");
	static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

	/** The wording check of T-2 and T-5: none of {@link #BANNED}, no whole word "Sign", no uuid. */
	public static void assertNoClaim(String text) {
		String l = text.toLowerCase(Locale.ROOT);
		for (String b : BANNED) assertFalse(l.contains(b), b + " in: " + text);
		assertFalse(SIGN.matcher(text).find(), "Sign in: " + text);
		assertFalse(UUID_LIKE.matcher(text).find(), "a uuid in: " + text);
	}

	static VulnAnalysisData.AnalysisHistory exploitable(ResidualRiskAcceptability acceptability) {
		VulnAnalysisData.AnalysisHistory e = ReadinessFixtures.entry(AnalysisState.EXPLOITABLE, null,
				"Reachable only from the service port.", null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null);
		e.setResidualRiskAcceptability(acceptability);
		return e;
	}

	/** An uncontrolled line on (cve, purl) whose entry stores the awareness {@code at} (null: none, no createdDate). */
	static ResolvedFinding uncontrolled(String cve, String purl, String at) {
		VulnAnalysisData.AnalysisHistory e = exploitable(ResidualRiskAcceptability.NOT_ACCEPTABLE);
		if (null != at) {
			e.setAwarenessAt(at);
			e.setAwarenessSource(AwarenessSource.FIRST_ATTRIBUTED);
		}
		return ReadinessFixtures.line(cve, purl, AnalysisState.EXPLOITABLE, e, false);
	}

	/** An uncontrolled line with no stored awareness whose entry was created at {@code created} (LEGACY_ESTIMATED). */
	static ResolvedFinding legacy(String cve, String purl, String created) {
		VulnAnalysisData.AnalysisHistory e = exploitable(ResidualRiskAcceptability.NOT_ACCEPTABLE);
		e.setCreatedDate(ZonedDateTime.parse(created));
		return ReadinessFixtures.line(cve, purl, AnalysisState.EXPLOITABLE, e, false);
	}

	static ResolvedFinding acceptable(String cve, String purl) {
		return ReadinessFixtures.line(cve, purl, AnalysisState.EXPLOITABLE,
				exploitable(ResidualRiskAcceptability.ACCEPTABLE), false);
	}

	static ResolvedFinding notAffected(String cve, String purl) {
		return ReadinessFixtures.line(cve, purl, AnalysisState.NOT_AFFECTED,
				ReadinessFixtures.entry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_PRESENT, "Not shipped.",
						null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null), false);
	}

	static ReadinessRow rowOf(List<ResolvedFinding> lines) {
		return RULE.evaluate(new ReadinessContext(null, null, null, null, 0,
				new AssessmentSnapshot(ReadinessFixtures.RELEASE, lines, Optional.of(ReadinessFixtures.USABLE_CATALOG))));
	}

	@Test
	void theRuleAsDeclared() {
		assertEquals("VULN_UNCONTROLLED", RULE.id());
		assertEquals("Uncontrolled risks in this release", RULE.label());
		assertEquals(ReadinessSeverity.REVIEW, RULE.severity());
		assertEquals(210, RULE.order());
	}

	@Test
	void noFindingPassesWithTheNoFindingText() {
		ReadinessRow row = rowOf(List.of());
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
				FindingUnassessedRule.NO_FINDING_TEXT, null, List.of(), false), row);
	}

	@Test
	void noUncontrolledLinePassesWithThePassText() {
		ReadinessRow row = rowOf(List.of(acceptable("CVE-2024-0001", P1), notAffected("CVE-2024-0002", P2)));
		assertEquals(new ReadinessRow(RULE.id(), ReadinessSeverity.REVIEW, ReadinessOutcome.PASS, 0, null,
				UncontrolledRiskRule.PASS_TEXT, null, List.of(), false), row);
		assertEquals("No finding of this release is assessed as exploitable with the residual risk conclusion Not"
				+ " acceptable (uncontrolled risk)", UncontrolledRiskRule.PASS_TEXT);
	}

	@Test
	void oneOfOneFailsAsAReviewRow() {
		ReadinessRow row = rowOf(List.of(uncontrolled("CVE-2024-0001", P1, "2026-11-20T08:15:00.000000Z")));
		assertEquals(ReadinessSeverity.REVIEW, row.severity());
		assertEquals(ReadinessOutcome.FAIL, row.outcome());
		assertEquals(1, row.count());
		assertNull(row.justified());
		assertEquals("1 of 1 finding of this release is assessed as exploitable with the residual risk conclusion Not"
				+ " acceptable (uncontrolled risk)", row.text());
		assertEquals(ReadinessVerbs.ASSESS_FINDINGS, row.verb());
		assertEquals(List.of(new ReadinessItem("CVE-2024-0001|" + P1 + "|EXPLOITABLE", "CVE-2024-0001 on " + P1,
				"uncontrolled risk, aware since 2026-11-20 (UTC)")), row.items());
		assertFalse(row.itemsTruncated());
	}

	@Test
	void twoOfThreeListEachInOrderWithItsAwareness() {
		ReadinessRow row = rowOf(List.of(uncontrolled("CVE-2024-0001", P1, "2026-11-20T00:00:00.000000Z"),
				acceptable("CVE-2024-0002", P2), legacy("CVE-2024-0003", P3, "2026-10-02T23:59:59Z")));
		assertEquals(ReadinessOutcome.FAIL, row.outcome());
		assertEquals(2, row.count());
		assertEquals("2 of 3 findings of this release are assessed as exploitable with the residual risk conclusion Not"
				+ " acceptable (uncontrolled risk)", row.text());
		assertEquals(List.of(
				new ReadinessItem("CVE-2024-0001|" + P1 + "|EXPLOITABLE", "CVE-2024-0001 on " + P1,
						"uncontrolled risk, aware since 2026-11-20 (UTC)"),
				new ReadinessItem("CVE-2024-0003|" + P3 + "|EXPLOITABLE", "CVE-2024-0003 on " + P3,
						"uncontrolled risk, aware since 2026-10-02 (UTC, estimated)")), row.items());
	}

	@Test
	void aLineWithoutAwarenessSaysSo() {
		ReadinessRow row = rowOf(List.of(uncontrolled("CVE-2024-0001", P1, null)));
		assertEquals("uncontrolled risk, no awareness date", row.items().get(0).detail());
		assertEquals("1 of 1 finding of this release is assessed as exploitable with the residual risk conclusion Not"
				+ " acceptable (uncontrolled risk)", row.text());
	}

	@Test
	void hundredAndOneLinesGiveAHundredItemsTruncated() {
		List<ResolvedFinding> lines = new ArrayList<>();
		for (int i = 0; i < 101; i++) lines.add(uncontrolled(String.format("CVE-2024-%04d", i), P1, null));
		ReadinessRow row = rowOf(lines);
		assertEquals(ReadinessSeverity.REVIEW, row.severity());
		assertEquals(101, row.count());
		assertEquals(100, row.items().size());
		assertTrue(row.itemsTruncated());
		assertEquals("101 of 101 findings of this release are assessed as exploitable with the residual risk conclusion"
				+ " Not acceptable (uncontrolled risk)", row.text());
	}

	@Test
	void aContextWithoutAReadingThrows() {
		assertThrows(RuntimeException.class, () -> RULE.evaluate(new ReadinessContext(null, null, null, null, 0,
				new AssessmentSnapshot(ReadinessFixtures.RELEASE, null, null))));
	}

	@Test
	void theServiceMakesAnUnreadableRowAnErrorThatKeepsReview() {
		ReadinessReport report = ReadinessFixtures.service().evaluate(new ReadinessContext(null, null, null,
				null, 0, new AssessmentSnapshot(ReadinessFixtures.RELEASE, null, null)));
		ReadinessRow row = report.rows().stream().filter(r -> RULE.id().equals(r.rule())).findFirst().orElseThrow();
		assertEquals(ReadinessOutcome.ERROR, row.outcome());
	}

	@Test
	void theWordingClaimsOnlyWhatTheRowChecks() {
		List<String> texts = new ArrayList<>(List.of(UncontrolledRiskRule.LABEL, UncontrolledRiskRule.PASS_TEXT,
				UncontrolledRiskRule.NO_AWARENESS_DETAIL));
		ReadinessRow one = rowOf(List.of(uncontrolled("CVE-2024-0001", P1, "2026-11-20T00:00:00.000000Z")));
		ReadinessRow two = rowOf(List.of(uncontrolled("CVE-2024-0001", P1, null),
				legacy("CVE-2024-0002", P2, "2026-10-02T00:00:00Z"), acceptable("CVE-2024-0003", P3)));
		List<String> rowTexts = List.of(one.text(), two.text());
		texts.addAll(rowTexts);
		one.items().forEach(i -> texts.add(i.detail()));
		two.items().forEach(i -> texts.add(i.detail()));
		for (String t : texts) assertNoClaim(t);
		for (String t : rowTexts) assertFalse(DATE.matcher(t).find(), "a date in the row text: " + t);
		assertFalse(DATE.matcher(UncontrolledRiskRule.PASS_TEXT).find());
	}
}
