/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseMetricsDto.WeaknessDto;

/**
 * TPF-222 mutation round: {@link VulnAnalysisService#processReleaseMetricsDto} called directly, over a violation
 * row and a weakness row that carry every field. The product rows of {@code ProductRollupTwinsTest} hold the
 * fields a leaf stores (no license, no rule id, one attribution date), so they cannot tell which fields the rule's
 * row keeps; these rows can. Also the four-argument form (no voters: today's path), the row whose sources name no
 * voter, the order of the two layers (an analysis on the scope wins over the rule, reading 2), the leaf's
 * short-circuit, and the three finding types of one metrics each voting on its own sources.
 */
class VulnAnalysisTwinsRuleRowTest extends ProductRollupContributionTestBase {

	private static final ZonedDateTime D1 = ZonedDateTime.of(2026, 11, 1, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D2 = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D3 = ZonedDateTime.of(2026, 11, 3, 10, 0, 0, 0, ZoneOffset.UTC);

	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID OUTSIDE = UUID.randomUUID();

	private static FindingSourceDto stamped(UUID release, AnalysisState state, ZonedDateTime date) {
		return new FindingSourceDto(null, release, null, state, date, null);
	}

	private static Set<FindingSourceDto> setOf(FindingSourceDto... sources) {
		return new LinkedHashSet<>(List.of(sources));
	}

	// ---- violations ----

	private static String newPurl() {
		return "pkg:npm/tpf222-rows-" + suffix() + "@1.0.0";
	}

	/** A violation with every field set, a leftover state and date from a merge, and the sources as given. */
	private static ViolationDto fullViolation(String purl, AnalysisState leftover, ZonedDateTime leftoverDate,
			FindingSourceDto... sources) {
		return new ViolationDto(purl, ViolationType.SECURITY, "MIT", "the license is not allowed", setOf(sources),
				leftover, leftoverDate, D3);
	}

	private static ViolationDto withStateAndDate(ViolationDto in, AnalysisState state, ZonedDateTime date) {
		return new ViolationDto(in.purl(), in.type(), in.license(), in.violationDetails(), in.sources(), state, date,
				in.attributedAt());
	}

	private ViolationDto process(UUID org, UUID scopeUuid, ViolationDto in, Set<UUID> voters) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setViolationDetails(new LinkedList<>(List.of(in)));
		m.setLastScanned(ZonedDateTime.now());
		assertDoesNotThrow(() -> vulnAnalysisService.processReleaseMetricsDto(org, scopeUuid, AnalysisScope.RELEASE, m, voters));
		assertEquals(1, m.getViolationDetails().size());
		return m.getViolationDetails().get(0);
	}

	@Test
	void aViolationWithVotersTakesTheRulesStateAndDateAndKeepsEveryOtherFieldAsItIs() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, AnalysisState.NOT_AFFECTED, D2));
		assertEquals(withStateAndDate(in, AnalysisState.NOT_AFFECTED, D2), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void anUntriagedViolationResultIsWrittenExplicitlyOverTheLeftoverStateAndKeepsEveryOtherField() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), AnalysisState.FALSE_POSITIVE, D1,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		assertEquals(withStateAndDate(in, null, null), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void aRaisingViolationResultKeepsItsOwnDateAndEveryOtherFieldWhateverAnOutsideSourceSays() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), null, null, stamped(A, AnalysisState.IN_TRIAGE, D1),
				stamped(B, AnalysisState.IN_TRIAGE, D2), stamped(OUTSIDE, AnalysisState.FALSE_POSITIVE, D3));
		assertEquals(withStateAndDate(in, AnalysisState.IN_TRIAGE, D2), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void theFourArgumentFormTakesTodaysPathForAViolationWhateverTheStampedSourcesSay() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setViolationDetails(new LinkedList<>(List.of(in)));
		m.setLastScanned(ZonedDateTime.now());
		assertDoesNotThrow(() -> vulnAnalysisService.processReleaseMetricsDto(org, UUID.randomUUID(), AnalysisScope.RELEASE, m));
		// a row that carries a state is returned as it is, the rule is not asked
		assertEquals(List.of(in), m.getViolationDetails());
	}

	@Test
	void aViolationWithoutAStateAndWithoutVotersTakesTodaysPathFromItsSources() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), null, null, stamped(A, AnalysisState.FALSE_POSITIVE, D1),
				stamped(B, null, null));
		assertEquals(withStateAndDate(in, AnalysisState.FALSE_POSITIVE, D1), process(org, UUID.randomUUID(), in, Set.of()));
	}

	@Test
	void aViolationWhoseSourcesNameNoVoterTakesTodaysPathAlso() {
		UUID org = org();
		ViolationDto in = fullViolation(newPurl(), null, null, stamped(OUTSIDE, AnalysisState.NOT_AFFECTED, D2),
				stamped(B, null, null));
		assertEquals(withStateAndDate(in, AnalysisState.NOT_AFFECTED, D2), process(org, UUID.randomUUID(), in, Set.of(A)));
	}

	@Test
	void anAnalysisOnTheScopeWinsOverTheRuleForAViolationWhateverTheVotersAndTheLeftoverSay() throws RelizaException {
		UUID org = org();
		String purl = newPurl();
		UUID scope = leafHolding(org, List.of(securityViolation(purl)), List.of());
		analyseViolation(org, AnalysisScope.RELEASE, scope, purl, ViolationType.SECURITY, AnalysisState.EXPLOITABLE);
		for (AnalysisState leftover : new AnalysisState[] { null, AnalysisState.FALSE_POSITIVE }) {
			ViolationDto in = fullViolation(purl, leftover, leftover == null ? null : D1,
					stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, AnalysisState.NOT_AFFECTED, D2));
			ViolationDto out = process(org, scope, in, Set.of(A, B));
			assertAll("leftover " + leftover,
					() -> assertEquals(AnalysisState.EXPLOITABLE, out.analysisState(), "the analysis of the scope"),
					() -> assertNotNull(out.analysisDate(), "its date"),
					() -> assertEquals(withStateAndDate(in, out.analysisState(), out.analysisDate()), out));
		}
	}

	@Test
	void aViolationRowWithAStateAndWithoutVotersIsReturnedAsItIsEvenWhenAnAnalysisAppliesToTheScope() throws RelizaException {
		UUID org = org();
		String purl = newPurl();
		UUID scope = leafHolding(org, List.of(securityViolation(purl)), List.of());
		analyseViolation(org, AnalysisScope.RELEASE, scope, purl, ViolationType.SECURITY, AnalysisState.FALSE_POSITIVE);
		ViolationDto in = fullViolation(purl, AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.NOT_AFFECTED, D1));
		assertAll(
				() -> assertEquals(in, process(org, scope, in, Set.of()), "no voters"),
				() -> assertEquals(in, process(org, scope, in, Set.of(OUTSIDE)), "a voter none of the sources names"));
	}

	@Test
	void aViolationRowWithVotersTakesTheAnalysisOfTheScopeAndNotTheRuleWhenItsStateIsNull() throws RelizaException {
		UUID org = org();
		String purl = newPurl();
		UUID scope = leafHolding(org, List.of(securityViolation(purl)), List.of());
		analyseViolation(org, AnalysisScope.RELEASE, scope, purl, ViolationType.SECURITY, AnalysisState.IN_TRIAGE);
		ViolationDto in = fullViolation(purl, null, null, stamped(A, AnalysisState.NOT_AFFECTED, D1),
				stamped(B, AnalysisState.NOT_AFFECTED, D2));
		ViolationDto out = process(org, scope, in, Set.of(A, B));
		assertAll(
				() -> assertEquals(AnalysisState.IN_TRIAGE, out.analysisState()),
				() -> assertNotEquals(D2, out.analysisDate(), "the date of the analysis, not of the rule"));
	}

	@Test
	void aViolationRowIsShortCircuitedOnItsStateAloneNotOnItsDate() {
		UUID org = org();
		// a state without a date is a row already enriched: returned as it is, whatever its sources say
		ViolationDto stateOnly = fullViolation(newPurl(), AnalysisState.EXPLOITABLE, null,
				stamped(A, AnalysisState.NOT_AFFECTED, D1));
		// a date without a state is not: today's path takes the state and date of the sources
		ViolationDto dateOnly = fullViolation(newPurl(), null, D3, stamped(A, AnalysisState.NOT_AFFECTED, D1));
		assertAll(
				() -> assertEquals(stateOnly, process(org, UUID.randomUUID(), stateOnly, Set.of()), "state only"),
				() -> assertEquals(stateOnly, process(org, UUID.randomUUID(), stateOnly, Set.of(OUTSIDE)), "state only, a voter none names"),
				() -> assertEquals(withStateAndDate(dateOnly, AnalysisState.NOT_AFFECTED, D1),
						process(org, UUID.randomUUID(), dateOnly, Set.of()), "date only"));
	}

	// ---- weaknesses ----

	/** A weakness with every field set (cwe and rule), a leftover state and date, and the sources as given. */
	private static WeaknessDto fullWeakness(String location, String fingerprint, AnalysisState leftover,
			ZonedDateTime leftoverDate, FindingSourceDto... sources) {
		return new WeaknessDto("CWE-79", "rule-tpf222", location, fingerprint, VulnerabilitySeverity.HIGH,
				setOf(sources), leftover, leftoverDate, D3);
	}

	private static String newLocation() {
		return "src/main/java/tpf222/Row" + suffix() + ".java:42";
	}

	private static WeaknessDto withStateAndDate(WeaknessDto in, AnalysisState state, ZonedDateTime date) {
		return new WeaknessDto(in.cweId(), in.ruleId(), in.location(), in.fingerprint(), in.severity(), in.sources(),
				state, date, in.attributedAt());
	}

	private WeaknessDto process(UUID org, UUID scopeUuid, WeaknessDto in, Set<UUID> voters) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setWeaknessDetails(new LinkedList<>(List.of(in)));
		m.setLastScanned(ZonedDateTime.now());
		assertDoesNotThrow(() -> vulnAnalysisService.processReleaseMetricsDto(org, scopeUuid, AnalysisScope.RELEASE, m, voters));
		assertEquals(1, m.getWeaknessDetails().size());
		return m.getWeaknessDetails().get(0);
	}

	@Test
	void aWeaknessWithVotersTakesTheRulesStateAndDateAndKeepsEveryOtherFieldAsItIs() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, AnalysisState.NOT_AFFECTED, D2));
		assertEquals(withStateAndDate(in, AnalysisState.NOT_AFFECTED, D2), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void anUntriagedWeaknessResultIsWrittenExplicitlyOverTheLeftoverStateAndKeepsEveryOtherField() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), AnalysisState.FALSE_POSITIVE, D1,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		assertEquals(withStateAndDate(in, null, null), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void aRaisingWeaknessResultKeepsItsOwnDateAndEveryOtherFieldWhateverAnOutsideSourceSays() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), null, null,
				stamped(A, AnalysisState.IN_TRIAGE, D1), stamped(B, AnalysisState.IN_TRIAGE, D2),
				stamped(OUTSIDE, AnalysisState.FALSE_POSITIVE, D3));
		assertEquals(withStateAndDate(in, AnalysisState.IN_TRIAGE, D2), process(org, UUID.randomUUID(), in, Set.of(A, B)));
	}

	@Test
	void theFourArgumentFormTakesTodaysPathForAWeaknessWhateverTheStampedSourcesSay() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setWeaknessDetails(new LinkedList<>(List.of(in)));
		m.setLastScanned(ZonedDateTime.now());
		assertDoesNotThrow(() -> vulnAnalysisService.processReleaseMetricsDto(org, UUID.randomUUID(), AnalysisScope.RELEASE, m));
		assertEquals(List.of(in), m.getWeaknessDetails());
	}

	@Test
	void aWeaknessWithoutAStateAndWithoutVotersTakesTodaysPathFromItsSources() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), null, null,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		assertEquals(withStateAndDate(in, AnalysisState.FALSE_POSITIVE, D1), process(org, UUID.randomUUID(), in, Set.of()));
	}

	@Test
	void aWeaknessWhoseSourcesNameNoVoterTakesTodaysPathAlso() {
		UUID org = org();
		WeaknessDto in = fullWeakness(newLocation(), "fp-" + suffix(), null, null,
				stamped(OUTSIDE, AnalysisState.NOT_AFFECTED, D2), stamped(B, null, null));
		assertEquals(withStateAndDate(in, AnalysisState.NOT_AFFECTED, D2), process(org, UUID.randomUUID(), in, Set.of(A)));
	}

	@Test
	void anAnalysisOnTheScopeWinsOverTheRuleForAWeaknessWhateverTheVotersAndTheLeftoverSay() throws RelizaException {
		UUID org = org();
		String location = newLocation();
		String fp = "fp-" + suffix();
		UUID scope = leafHolding(org, List.of(), List.of(weaknessAt("CWE-79", location, fp)));
		analyseWeakness(org, AnalysisScope.RELEASE, scope, "CWE-79", location, AnalysisState.EXPLOITABLE);
		for (AnalysisState leftover : new AnalysisState[] { null, AnalysisState.FALSE_POSITIVE }) {
			WeaknessDto in = fullWeakness(location, fp, leftover, leftover == null ? null : D1,
					stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, AnalysisState.NOT_AFFECTED, D2));
			WeaknessDto out = process(org, scope, in, Set.of(A, B));
			assertAll("leftover " + leftover,
					() -> assertEquals(AnalysisState.EXPLOITABLE, out.analysisState(), "the analysis of the scope"),
					() -> assertNotNull(out.analysisDate(), "its date"),
					() -> assertEquals(withStateAndDate(in, out.analysisState(), out.analysisDate()), out));
		}
	}

	@Test
	void aWeaknessRowWithAStateAndWithoutVotersIsReturnedAsItIsEvenWhenAnAnalysisAppliesToTheScope() throws RelizaException {
		UUID org = org();
		String location = newLocation();
		String fp = "fp-" + suffix();
		UUID scope = leafHolding(org, List.of(), List.of(weaknessAt("CWE-79", location, fp)));
		analyseWeakness(org, AnalysisScope.RELEASE, scope, "CWE-79", location, AnalysisState.FALSE_POSITIVE);
		WeaknessDto in = fullWeakness(location, fp, AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.NOT_AFFECTED, D1));
		assertAll(
				() -> assertEquals(in, process(org, scope, in, Set.of()), "no voters"),
				() -> assertEquals(in, process(org, scope, in, Set.of(OUTSIDE)), "a voter none of the sources names"));
	}

	@Test
	void aWeaknessRowWithVotersTakesTheAnalysisOfTheScopeAndNotTheRuleWhenItsStateIsNull() throws RelizaException {
		UUID org = org();
		String location = newLocation();
		String fp = "fp-" + suffix();
		UUID scope = leafHolding(org, List.of(), List.of(weaknessAt("CWE-79", location, fp)));
		analyseWeakness(org, AnalysisScope.RELEASE, scope, "CWE-79", location, AnalysisState.IN_TRIAGE);
		WeaknessDto in = fullWeakness(location, fp, null, null, stamped(A, AnalysisState.NOT_AFFECTED, D1),
				stamped(B, AnalysisState.NOT_AFFECTED, D2));
		WeaknessDto out = process(org, scope, in, Set.of(A, B));
		assertAll(
				() -> assertEquals(AnalysisState.IN_TRIAGE, out.analysisState()),
				() -> assertNotEquals(D2, out.analysisDate(), "the date of the analysis, not of the rule"));
	}

	@Test
	void aWeaknessRowIsShortCircuitedOnItsStateAloneNotOnItsDate() {
		UUID org = org();
		WeaknessDto stateOnly = fullWeakness(newLocation(), "fp-" + suffix(), AnalysisState.EXPLOITABLE, null,
				stamped(A, AnalysisState.NOT_AFFECTED, D1));
		WeaknessDto dateOnly = fullWeakness(newLocation(), "fp-" + suffix(), null, D3,
				stamped(A, AnalysisState.NOT_AFFECTED, D1));
		assertAll(
				() -> assertEquals(stateOnly, process(org, UUID.randomUUID(), stateOnly, Set.of()), "state only"),
				() -> assertEquals(stateOnly, process(org, UUID.randomUUID(), stateOnly, Set.of(OUTSIDE)), "state only, a voter none names"),
				() -> assertEquals(withStateAndDate(dateOnly, AnalysisState.NOT_AFFECTED, D1),
						process(org, UUID.randomUUID(), dateOnly, Set.of()), "date only"));
	}

	// ---- the three finding types of one metrics ----

	@Test
	void aViolationAWeaknessAndAVulnerabilityOfOneMetricsEachVoteOnTheirOwnSources() {
		UUID org = org();
		// the sources of the three rows disagree, so a row that read the sources of another row ends in the wrong state
		ViolationDto violation = fullViolation(newPurl(), null, null, stamped(A, AnalysisState.FALSE_POSITIVE, D1),
				stamped(B, AnalysisState.FALSE_POSITIVE, D2));
		WeaknessDto weakness = fullWeakness(newLocation(), "fp-" + suffix(), null, null,
				stamped(A, AnalysisState.NOT_AFFECTED, D1), stamped(B, null, null));
		VulnerabilityDto vulnerability = new VulnerabilityDto(newPurl(), findingId(), VulnerabilitySeverity.HIGH,
				new LinkedHashSet<>(), setOf(stamped(A, AnalysisState.IN_TRIAGE, D2), stamped(B, AnalysisState.FALSE_POSITIVE, D1)),
				new LinkedHashSet<>(), null, null, D3, null, null, null, null, null, Boolean.FALSE);
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setViolationDetails(new LinkedList<>(List.of(violation)));
		m.setWeaknessDetails(new LinkedList<>(List.of(weakness)));
		m.setVulnerabilityDetails(new LinkedList<>(List.of(vulnerability)));
		m.setLastScanned(ZonedDateTime.now());
		assertDoesNotThrow(() -> vulnAnalysisService.processReleaseMetricsDto(org, UUID.randomUUID(), AnalysisScope.RELEASE, m, Set.of(A, B)));
		assertAll(
				() -> assertEquals(withStateAndDate(violation, AnalysisState.FALSE_POSITIVE, D2),
						m.getViolationDetails().get(0), "the violation"),
				() -> assertEquals(withStateAndDate(weakness, null, null), m.getWeaknessDetails().get(0), "the weakness"),
				() -> assertEquals(AnalysisState.IN_TRIAGE, m.getVulnerabilityDetails().get(0).analysisState(),
						"the vulnerability"),
				() -> assertEquals(D2, m.getVulnerabilityDetails().get(0).analysisDate(), "its date"));
	}
}
