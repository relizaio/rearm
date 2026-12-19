/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentGap;
import io.reliza.model.VulnAssessmentCheck.Item;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * FDAW-169 T-3: the count part of the two must-fix assessment rows ({@link VulnAssessmentRows#gapCounts}); FDAW-231
 * T-3: their verb ({@link VulnAssessmentRows#verbOf}).
 */
class VulnAssessmentRowsTest {

	private static final String P1 = "pkg:npm/vite@5.4.8";

	private static Item item(String vulnId, AssessmentGap... gaps) {
		return new Item(vulnId, P1, null, AnalysisState.NOT_AFFECTED, false, List.of(gaps));
	}

	@Test
	void anEmptyListHasNoCountPart() {
		assertEquals("", VulnAssessmentRows.gapCounts(List.of()));
	}

	@Test
	void oneItemIsSingular() {
		assertEquals(": 1 lacks a discovery method",
				VulnAssessmentRows.gapCounts(List.of(item("CVE-1", AssessmentGap.DISCOVERY_METHOD))));
	}

	@Test
	void thePartsFollowTheGapOrderAndCountEachGap() {
		List<Item> list = List.of(item("CVE-1", AssessmentGap.DISCOVERY_METHOD, AssessmentGap.RISK_LEVEL),
				item("CVE-2", AssessmentGap.DISCOVERY_METHOD), item("CVE-3", AssessmentGap.NO_ASSESSMENT));
		assertEquals(": 1 has no assessment, 2 lack a discovery method, 1 lacks a risk level",
				VulnAssessmentRows.gapCounts(list));
	}

	@Test
	void thePackageIdentifierIsLeftToThePurlSuffix() {
		assertEquals("", VulnAssessmentRows.gapCounts(List.of(item("CVE-1", AssessmentGap.NO_PACKAGE_IDENTIFIER))));
	}

	@Test
	void theWholeListIsCountedNotOnlyTheItems() {
		List<Item> list = new ArrayList<>();
		for (int i = 0; i <= VulnAssessmentRows.MAX_ITEMS; i++) list.add(item("CVE-" + i, AssessmentGap.DISCOVERY_METHOD));
		assertEquals(101, list.size());
		assertEquals(": 101 lack a discovery method", VulnAssessmentRows.gapCounts(list));
	}

	@Test
	void everyGapButThePackageIdentifierHasBothForms() {
		for (AssessmentGap g : AssessmentGap.values()) {
			if (AssessmentGap.NO_PACKAGE_IDENTIFIER == g) continue;
			String one = VulnAssessmentRows.countWords(g, true);
			String many = VulnAssessmentRows.countWords(g, false);
			assertFalse(one.isBlank(), g.name());
			assertFalse(many.isBlank(), g.name());
			assertTrue(!one.equals(many), g.name());
			assertEquals(": 1 " + one, VulnAssessmentRows.gapCounts(List.of(item("CVE-1", g))), g.name());
			assertEquals(": 2 " + many, VulnAssessmentRows.gapCounts(List.of(item("CVE-1", g), item("CVE-2", g))),
					g.name());
		}
	}

	/** FDAW-223 T-4: the words of the two gaps of an Acceptable conclusion, and their counts in one text. */
	@Test
	void theControlInPlaceAndUpdatePlanGapsAreCounted() {
		assertEquals("lacks a risk control in place (a planned update is not one)",
				VulnAssessmentRows.countWords(AssessmentGap.CONTROLS_NOT_IN_PLACE, true));
		assertEquals("lack a risk control in place (a planned update is not one)",
				VulnAssessmentRows.countWords(AssessmentGap.CONTROLS_NOT_IN_PLACE, false));
		assertEquals("lacks an update plan", VulnAssessmentRows.countWords(AssessmentGap.UPDATE_PLAN, true));
		assertEquals("lack an update plan", VulnAssessmentRows.countWords(AssessmentGap.UPDATE_PLAN, false));
		assertEquals(": 1 lacks a risk control in place (a planned update is not one), 2 lack an update plan",
				VulnAssessmentRows.gapCounts(List.of(item("CVE-1", AssessmentGap.CONTROLS_NOT_IN_PLACE),
						item("CVE-2", AssessmentGap.UPDATE_PLAN), item("CVE-3", AssessmentGap.UPDATE_PLAN))));
		assertEquals(ReadinessVerbs.ASSESS_FINDINGS, VulnAssessmentRows.verbOf(AssessmentGap.CONTROLS_NOT_IN_PLACE));
		assertEquals(ReadinessVerbs.ASSESS_FINDINGS, VulnAssessmentRows.verbOf(AssessmentGap.UPDATE_PLAN));
	}

	// ------------------------------------------------------------------ FDAW-231 T-3: the verb, keyed by gap

	@Test
	void everyGapButThePackageIdentifierAsksToAssessTheFindings() {
		for (AssessmentGap g : AssessmentGap.values()) {
			String want = AssessmentGap.NO_PACKAGE_IDENTIFIER == g ? null : ReadinessVerbs.ASSESS_FINDINGS;
			assertEquals(want, VulnAssessmentRows.verbOf(g), g.name());
		}
	}

	@Test
	void theVerbOfAListIsTheFirstGapWithAVerb() {
		Item noPurl = item("CVE-1", AssessmentGap.NO_PACKAGE_IDENTIFIER);
		Item discovery = item("CVE-2", AssessmentGap.DISCOVERY_METHOD);
		assertNull(VulnAssessmentRows.verbOf(List.<Item>of()));
		assertNull(VulnAssessmentRows.verbOf(List.of(noPurl)));
		assertNull(VulnAssessmentRows.verbOf(List.of(noPurl, item("CVE-3", AssessmentGap.NO_PACKAGE_IDENTIFIER))));
		assertEquals(ReadinessVerbs.ASSESS_FINDINGS, VulnAssessmentRows.verbOf(List.of(noPurl, discovery)));
		assertEquals(ReadinessVerbs.ASSESS_FINDINGS, VulnAssessmentRows.verbOf(List.of(discovery, noPurl)));
	}
}
