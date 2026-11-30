/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static io.reliza.model.AssessmentGap.EXPLANATION;
import static io.reliza.model.AssessmentGap.IN_TRIAGE;
import static io.reliza.model.AssessmentGap.NO_ASSESSMENT;
import static io.reliza.model.AssessmentGap.NO_PACKAGE_IDENTIFIER;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.model.VulnAssessmentCheck.Item;
import io.reliza.model.VulnAssessmentCheck.KevCatalogUse;
import io.reliza.model.VulnAssessmentCheck.Result;
import io.reliza.service.kev.KevCatalogStateService.KevCatalogState;
import io.reliza.service.readiness.ReadinessFixtures;

/**
 * FDAW-17 / FDAW-73 row 12 (REQ-338): the evaluator sorts the lines it is handed into the three lists, in the order
 * it is given, and the catalog's use is read from the state alone.
 */
class VulnAssessmentCheckTest {

	static final String CVE_A = "CVE-2025-31125";
	static final String CVE_B = "CVE-2024-0001";
	static final String CVE_C = "CVE-2024-0002";
	static final String CVE_Z = "CVE-2020-9999";
	static final String P1 = "pkg:npm/vite@5.4.8";
	static final String P2 = "pkg:npm/lodash@4.17.20";
	static final List<RiskControl> CTL = List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"));

	static VulnAnalysisData.AnalysisHistory exploitable(String details) {
		return ReadinessFixtures.entry(AnalysisState.EXPLOITABLE, null, details, List.of(AnalysisResponse.UPDATE), null,
				null, DiscoveryMethod.SBOM_ANALYSIS, RiskLevel.MEDIUM, CTL);
	}

	static ResolvedFinding line(String id, String purl, AnalysisState group, VulnAnalysisData.AnalysisHistory e,
			Boolean kev) {
		return ReadinessFixtures.line(id, purl, group, e, kev);
	}

	/** L1 to L7 of row 12, in this order. */
	static List<ResolvedFinding> seven(VulnAnalysisData.AnalysisHistory l1Entry, Boolean l7Kev) {
		return List.of(
				line(CVE_A, P1, AnalysisState.EXPLOITABLE, l1Entry, true),
				line(CVE_A, P2, AnalysisState.NOT_AFFECTED, ReadinessFixtures.entry(AnalysisState.NOT_AFFECTED,
						AnalysisJustification.CODE_NOT_PRESENT, "  ", null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null,
						null), true),
				line(CVE_B, P1, null, null, false),
				line(CVE_B, P2, AnalysisState.EXPLOITABLE, exploitable(" "), false),
				line(CVE_C, P1, AnalysisState.IN_TRIAGE, ReadinessFixtures.entry(AnalysisState.IN_TRIAGE, null, null, null,
						null, null, null, null, null), true),
				line(CVE_C, P2, AnalysisState.RESOLVED, ReadinessFixtures.entry(AnalysisState.RESOLVED, null,
						"Fixed in 5.4.9.", null, null, null, DiscoveryMethod.SBOM_ANALYSIS, null, null), null),
				line(CVE_Z, null, AnalysisState.NOT_AFFECTED, null, l7Kev));
	}

	/** (id, purl, gaps) of each item, the way the row asserts them by equality. */
	static List<List<Object>> idPurlGaps(List<Item> items) {
		List<List<Object>> out = new ArrayList<>();
		for (Item i : items) out.add(java.util.Arrays.asList(i.vulnId(), i.purl(), i.gaps()));
		return out;
	}

	static List<Object> ipg(String id, String purl, List<AssessmentGap> gaps) {
		return java.util.Arrays.asList(id, purl, gaps);
	}

	@Test
	void theSevenLinesFallIntoTheirListsInTheOrderGiven() {
		Result r = VulnAssessmentCheck.evaluate(seven(exploitable("Reachable only from the service port."), true));
		assertEquals(7, r.findings());
		assertEquals(4, r.kevFindings());
		assertEquals(List.of(ipg(CVE_B, P1, List.of(NO_ASSESSMENT)), ipg(CVE_C, P1, List.of(IN_TRIAGE)),
				ipg(CVE_Z, null, List.of(NO_PACKAGE_IDENTIFIER))), idPurlGaps(r.unassessed()));
		assertEquals(List.of(ipg(CVE_A, P2, List.of(EXPLANATION)), ipg(CVE_C, P1, List.of(IN_TRIAGE)),
				ipg(CVE_Z, null, List.of(NO_PACKAGE_IDENTIFIER))), idPurlGaps(r.kevUnassessed()));
		assertEquals(List.of(ipg(CVE_A, P1, List.of())), idPurlGaps(r.kevAffecting()));
		// the item carries the line's group state, effective state and live KEV answer
		assertEquals(new Item(CVE_A, P1, AnalysisState.EXPLOITABLE, AnalysisState.EXPLOITABLE, true, List.of()),
				r.kevAffecting().get(0));
	}

	@Test
	void l1WithBlankDetailsIsKevUnassessedFirstAndAffectsNothing() {
		Result r = VulnAssessmentCheck.evaluate(seven(exploitable(""), true));
		assertEquals(List.of(ipg(CVE_A, P1, List.of(EXPLANATION)), ipg(CVE_A, P2, List.of(EXPLANATION)),
				ipg(CVE_C, P1, List.of(IN_TRIAGE)), ipg(CVE_Z, null, List.of(NO_PACKAGE_IDENTIFIER))),
				idPurlGaps(r.kevUnassessed()));
		assertEquals(List.of(), r.kevAffecting());
	}

	@Test
	void l7NotKevIsInTheUnassessedListOnly() {
		Result r = VulnAssessmentCheck.evaluate(seven(exploitable("Reachable only from the service port."), false));
		assertEquals(3, r.kevFindings());
		assertEquals(List.of(ipg(CVE_A, P2, List.of(EXPLANATION)), ipg(CVE_C, P1, List.of(IN_TRIAGE))),
				idPurlGaps(r.kevUnassessed()));
		assertEquals(ipg(CVE_Z, null, List.of(NO_PACKAGE_IDENTIFIER)), idPurlGaps(r.unassessed()).get(2));
	}

	@Test
	void emptyInputGivesNoFindingAndThreeEmptyLists() {
		assertEquals(new Result(0, 0, List.of(), List.of(), List.of()), VulnAssessmentCheck.evaluate(List.of()));
	}

	@Test
	void aSplitFindingCountsOncePerLine() {
		Result r = VulnAssessmentCheck.evaluate(List.of(line(CVE_B, P1, AnalysisState.EXPLOITABLE, null, false),
				line(CVE_B, P1, null, null, false)));
		assertEquals(2, r.findings());
		assertEquals(List.of(new Item(CVE_B, P1, AnalysisState.EXPLOITABLE, AnalysisState.EXPLOITABLE, false,
				List.of(NO_ASSESSMENT)), new Item(CVE_B, P1, null, null, false, List.of(NO_ASSESSMENT))), r.unassessed());
	}

	@Test
	void theCatalogUseIsReadFromTheStateAlone() {
		Instant date = Instant.parse("2026-11-04T00:00:00Z");
		Instant synced = Instant.parse("2026-11-05T06:00:00Z");
		assertEquals(KevCatalogUse.NOT_ENABLED, VulnAssessmentCheck.catalogUse(Optional.empty()));
		assertEquals(KevCatalogUse.NEVER_SYNCED,
				VulnAssessmentCheck.catalogUse(Optional.of(new KevCatalogState(KevSource.CISA, date, null))));
		assertEquals(KevCatalogUse.NEVER_SYNCED,
				VulnAssessmentCheck.catalogUse(Optional.of(new KevCatalogState(KevSource.VULNCHECK, null, null))));
		// the catalog date is not the test
		assertEquals(KevCatalogUse.USABLE,
				VulnAssessmentCheck.catalogUse(Optional.of(new KevCatalogState(KevSource.CISA, null, synced))));
		assertEquals(KevCatalogUse.USABLE,
				VulnAssessmentCheck.catalogUse(Optional.of(new KevCatalogState(KevSource.VULNCHECK, null, synced))));
	}
}
