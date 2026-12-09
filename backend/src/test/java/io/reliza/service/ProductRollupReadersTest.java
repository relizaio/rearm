/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import tools.jackson.databind.JsonNode;

/**
 * TPF-209 design rows T-401 (the two day lists that re-run the analysis pass over stored rows agree with the
 * product's stored row) and T-402 (the product VDR, built from the sources, agrees with the row and the counts).
 */
class ProductRollupReadersTest extends ProductRollupContributionTestBase {

	/** The CycloneDX analysis states that take a finding out of the counts. */
	private static final Set<String> SUPPRESSING = Set.of("false_positive", "not_affected", "resolved");

	@Autowired private AnalyticsMetricsService analyticsMetricsService;

	// ---- T-401 ----

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t401_theDayListsOfTheProductAgreeWithItsStoredRow(ParentOrder order) throws Exception {
		Two t = operatorPart1(order, AnalysisState.FALSE_POSITIVE);
		assertOpen(t.p(), t.x());
		assertDayLists(t, null);

		analyse(t.org(), AnalysisScope.RELEASE, t.a(), t.x(), AnalysisState.FALSE_POSITIVE);
		tick(t.p());
		assertState(t.p(), t.x(), AnalysisState.FALSE_POSITIVE);
		assertDayLists(t, AnalysisState.FALSE_POSITIVE);
	}

	private void assertDayLists(Two t, AnalysisState state) {
		String today = LocalDate.now(ZoneOffset.UTC).toString();
		ReleaseMetricsDto ofBranch = analyticsMetricsService.getFindingsPerDayForBranch(branchOf(t.p()), today).orElseThrow();
		ReleaseMetricsDto ofComponent = analyticsMetricsService.getFindingsPerDayForComponent(componentOf(t.p()), today)
				.orElseThrow();
		int counted = null == state ? 1 : 0;
		assertAll(
				() -> assertEquals(state, rowIn(ofBranch, t.x()).analysisState(), "the feature set's day list"),
				() -> assertEquals(counted, ofBranch.getHigh(), "counted in the feature set's day list"),
				() -> assertEquals(state, rowIn(ofComponent, t.x()).analysisState(), "the component's day list"),
				() -> assertEquals(counted, ofComponent.getHigh(), "counted in the component's day list"));
	}

	private static VulnerabilityDto rowIn(ReleaseMetricsDto m, String x) {
		return m.getVulnerabilityDetails().stream().filter(v -> x.equals(v.vulnId())).findFirst()
				.orElseThrow(() -> new AssertionError("no row for " + x));
	}

	// ---- T-402 ----

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t402_theProductVdrAgreesWithTheRow(ParentOrder order) throws Exception {
		Two t = operatorPart1(order, AnalysisState.FALSE_POSITIVE);

		List<String> without = vdrStates(t.p(), t.x(), false);
		assertEquals(1, without.size(), "without suppressed, exactly one entry for X: " + without);
		assertFalse(SUPPRESSING.contains(without.get(0)), "and it is open: " + without);
		List<String> with = vdrStates(t.p(), t.x(), true);
		assertEquals(2, with.size(), "with suppressed, a second entry: " + with);
		assertTrue(with.contains("false_positive"), "in state false positive: " + with);

		analyse(t.org(), AnalysisScope.RELEASE, t.a(), t.x(), AnalysisState.FALSE_POSITIVE);
		tick(t.p());

		assertTrue(vdrStates(t.p(), t.x(), false).isEmpty(), "without suppressed, no entry for X");
		List<String> all = vdrStates(t.p(), t.x(), true);
		assertFalse(all.isEmpty(), "with suppressed, X is listed");
		assertTrue(all.stream().allMatch("false_positive"::equals), "in state false positive only: " + all);
	}

	/** The analysis state of each VDR entry of P for {@code x}; an entry without an analysis reads "none". */
	private List<String> vdrStates(UUID p, String x, boolean includeSuppressed) throws Exception {
		String vdr = releaseService.generateVdr(sharedReleaseService.getReleaseData(p).orElseThrow(), includeSuppressed,
				null, null);
		JsonNode vulns = Utils.OM.readTree(vdr).get("vulnerabilities");
		List<String> out = new ArrayList<>();
		if (null == vulns) return out;
		for (JsonNode v : vulns) {
			if (!x.equals(v.get("id").asString())) continue;
			JsonNode state = null == v.get("analysis") ? null : v.get("analysis").get("state");
			out.add(null == state ? "none" : state.asString());
		}
		return out;
	}
}
