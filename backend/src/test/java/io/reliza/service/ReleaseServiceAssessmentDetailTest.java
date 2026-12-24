/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.Set;

import org.cyclonedx.Version;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.vulnerability.Vulnerability;
import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentLabels;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * FDAW-138 rows 1 and 2 (REQ-354; replaces the Detail part of FDAW-73 row 7): the composed
 * {@code analysis.detail} as exact strings, and what the CycloneDX serialiser serves of it.
 */
class ReleaseServiceAssessmentDetailTest {

	private static final String DETAIL_A = "Reachable only from the service port. | Discovery method: SBOM analysis"
			+ " | Risk level: Medium | Control (Compensating): Network segmentation"
			+ " | Control (Labeling): Stated in the instructions for use";

	private static VulnAnalysisData.AnalysisHistory entry(String details, DiscoveryMethod discovery, RiskLevel risk,
			RiskControl... controls) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(AnalysisState.EXPLOITABLE, null,
				details, null, null);
		e.setDiscoveryMethod(discovery);
		e.setRiskLevel(risk);
		e.setControls(List.of(controls));
		return e;
	}

	private static String detail(VulnAnalysisData.AnalysisHistory e) {
		return ReleaseService.assessmentDetail(e.getDetails(), e.getState(), e);
	}

	// ------------------------------------------------------------------ row 1: the composed string

	@Test
	void theTypedItemsFollowTheDetailsOnOneLine() {
		// (a)
		assertEquals(DETAIL_A, detail(entry("Reachable only from the service port.", DiscoveryMethod.SBOM_ANALYSIS,
				RiskLevel.MEDIUM, new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"),
				new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use"))));
	}

	@Test
	void blankDetailsStartAtTheFirstItem() {
		// (b)
		assertEquals("Discovery method: SBOM analysis", detail(entry("  ", DiscoveryMethod.SBOM_ANALYSIS, null)));
		assertEquals("Discovery method: SBOM analysis", detail(entry(null, DiscoveryMethod.SBOM_ANALYSIS, null)));
	}

	@Test
	void withNothingTypedTheDetailsAreUnchanged() {
		// (c), (d), (h)
		assertEquals("x", detail(entry("x", null, null)));
		assertNull(detail(entry(null, null, null)));
		String untouched = " x \n";
		assertSame(untouched, detail(entry(untouched, null, null)));
	}

	@Test
	void anItemOnlyForAFieldThatIsSet() {
		// (e), (i)
		assertEquals("x | Risk level: High", detail(entry("x", null, RiskLevel.HIGH)));
		assertEquals("x | Control (Design): Port closed",
				detail(entry("x", null, null, new RiskControl(RiskControlType.DESIGN, "Port closed"))));
	}

	@Test
	void theDetailsAreStrippedButNotFlattened() {
		// (f), (g)
		assertEquals("x | Risk level: High", detail(entry(" x \n", null, RiskLevel.HIGH)));
		assertEquals("a\n\nb | Risk level: High", detail(entry("a\n\nb", null, RiskLevel.HIGH)));
	}

	@Test
	void aPlannedUpdatePrintsAsNotYetInPlaceAndTheConclusionIsNotPrinted() {
		// FDAW-218 T-6, FDAW-221 T-1 (a): a planned update is no control in place; the conclusion and the plan are not printed
		VulnAnalysisData.AnalysisHistory e = entry("x", null, null,
				new RiskControl(RiskControlType.PLANNED_UPDATE, "Upgrade in 2.1"));
		e.setResidualRiskAcceptability(ResidualRiskAcceptability.ACCEPTABLE);
		e.setPatchDisposition(PatchDisposition.OUT_OF_CYCLE);
		assertEquals("x | Planned update (not yet in place): Upgrade in 2.1", detail(e));
	}

	@Test
	void onlyThePlannedUpdateLosesControlAndTheStoredOrderIsKept() {
		// FDAW-221 T-1 (b)
		assertEquals("x | Control (Design): Port closed | Planned update (not yet in place): Upgrade in 2.1"
				+ " | Control (Labeling): Stated in the instructions for use",
				detail(entry("x", null, null, new RiskControl(RiskControlType.DESIGN, "Port closed"),
						new RiskControl(RiskControlType.PLANNED_UPDATE, "Upgrade in 2.1"),
						new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use"))));
	}

	@Test
	void thePlannedUpdateItemRepeatsTheDecidedLabel() {
		// FDAW-221 T-1 (c): the item and FDAW-218's label cannot drift apart
		assertEquals(AssessmentLabels.of(RiskControlType.PLANNED_UPDATE) + ": %s", AssessmentDetailTexts.PLANNED_UPDATE_ITEM);
	}

	@Test
	void aPercentInADescriptionIsPrintedAsItIs() {
		// FDAW-221 T-1 (d): the description is a format argument, never the format
		assertEquals("x | Planned update (not yet in place): 100% in %s %n | Control (Design): %d%%",
				detail(entry("x", null, null, new RiskControl(RiskControlType.PLANNED_UPDATE, "100% in %s %n"),
						new RiskControl(RiskControlType.DESIGN, "%d%%"))));
	}

	@Test
	void withNoTypedFieldThereIsNoSuffix() {
		// FDAW-221 T-1 (e)
		assertNull(ReleaseService.assessmentDetailSuffix(null, null, List.of()));
		assertNull(ReleaseService.assessmentDetailSuffix(null, null, null));
		String details = "unchanged";
		assertSame(details, detail(entry(details, null, null)));
	}

	// ------------------------------------------------------------------ FDAW-400 4.3: a field the state hides

	private static final String W17_DETAILS = "The parser is never called.";

	/** An entry in {@code state} holding all three typed fields (the W17 line of FDAW-400 3.4). */
	private static VulnAnalysisData.AnalysisHistory w17(AnalysisState state, String details) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(state, null, details, null, null);
		e.setDiscoveryMethod(DiscoveryMethod.SBOM_ANALYSIS);
		e.setRiskLevel(RiskLevel.MEDIUM);
		e.setControls(List.of(new RiskControl(RiskControlType.PLANNED_UPDATE, "Upgrade axios to 0.21.2"),
				new RiskControl(RiskControlType.DESIGN, "Input length is limited")));
		return e;
	}

	private static ResolvedFinding line(VulnAnalysisData.AnalysisHistory e) {
		VulnerabilityDto f = new VulnerabilityDto("pkg:npm/axios@0.21.1", "CVE-2021-3749", null, Set.of(), Set.of(),
				Set.of(), null, null, null, null, null, null, null, null, false);
		return new ResolvedFinding(f, e.getState(), List.of(), null, e, e.getState());
	}

	private static List<String> props(ResolvedFinding line, boolean full) {
		return ReleaseService.assessmentProperties(line, full).stream().map(p -> p.getName() + "=" + p.getValue())
				.toList();
	}

	@Test
	void aNotAffectedEntryPrintsOnlyItsDiscoveryMethod() {
		assertEquals("The parser is never called. | Discovery method: SBOM analysis",
				detail(w17(AnalysisState.NOT_AFFECTED, W17_DETAILS)));
	}

	@Test
	void anInTriageEntryPrintsNoTypedItem() {
		assertEquals("x", detail(w17(AnalysisState.IN_TRIAGE, "x")));
	}

	@Test
	void aFalsePositiveEntryPrintsOnlyItsDiscoveryMethod() {
		assertEquals("x | Discovery method: SBOM analysis", detail(w17(AnalysisState.FALSE_POSITIVE, "x")));
	}

	@Test
	void aResolvedEntryPrintsAllThreeItems() {
		assertEquals("x | Discovery method: SBOM analysis | Risk level: Medium"
				+ " | Planned update (not yet in place): Upgrade axios to 0.21.2 | Control (Design): Input length is limited",
				detail(w17(AnalysisState.RESOLVED, "x")));
	}

	@Test
	void theW17LineCarriesOnlyTheSuppressedMarkerAndTheDiscoveryMethod() {
		assertEquals(List.of("reliza:assessment:suppressed=true", "reliza:assessment:discoveryMethod=SBOM_ANALYSIS"),
				props(line(w17(AnalysisState.NOT_AFFECTED, W17_DETAILS)), true));
	}

	@Test
	void anExploitableLineWithTheSameValuesKeepsEveryProperty() {
		assertEquals(List.of("reliza:assessment:discoveryMethod=SBOM_ANALYSIS", "reliza:assessment:riskLevel=MEDIUM",
				"reliza:assessment:control=PLANNED_UPDATE: Upgrade axios to 0.21.2",
				"reliza:assessment:control=DESIGN: Input length is limited"),
				props(line(w17(AnalysisState.EXPLOITABLE, W17_DETAILS)), true));
	}

	@Test
	void withoutFullDisclosureOnlyTheMarkersArePrinted() {
		assertEquals(List.of("reliza:assessment:suppressed=true"),
				props(line(w17(AnalysisState.NOT_AFFECTED, W17_DETAILS)), false));
		assertEquals(List.of(), props(line(w17(AnalysisState.EXPLOITABLE, W17_DETAILS)), false));
	}

	// ------------------------------------------------------------------ row 2: what the serialiser serves

	private static String served(String detail) throws Exception {
		Vulnerability.Analysis analysis = new Vulnerability.Analysis();
		analysis.setDetail(detail);
		Vulnerability vuln = new Vulnerability();
		vuln.setId("CVE-2024-0001");
		vuln.setAnalysis(analysis);
		Bom bom = new Bom();
		bom.setVulnerabilities(List.of(vuln));
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, bom).toJsonString();
		return Utils.OM.readTree(json).path("vulnerabilities").path(0).path("analysis").path("detail").asString();
	}

	@Test
	void theComposedDetailIsServedAsComposed() throws Exception {
		// (a)
		assertEquals(DETAIL_A, served(DETAIL_A));
	}

	@Test
	void aMultiLineDetailIsServedCollapsed() throws Exception {
		// (b): pins the library's collapse; a change here must be decided, not absorbed
		assertEquals("a b | Risk level: High", served("a\n\nb | Risk level: High"));
	}
}
