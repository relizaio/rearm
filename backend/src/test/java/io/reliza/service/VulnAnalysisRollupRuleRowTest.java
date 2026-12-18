/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.SeveritySource;
import io.reliza.model.dto.ReleaseMetricsDto.SeveritySourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityReferenceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * TPF-221 mutation round: {@link VulnAnalysisService#processReleaseMetricsDto} called directly, over a row that
 * carries every field. The product rows of {@code ProductRollup*Test} hold only the fields a leaf stores, so they
 * cannot tell which fields the rule's row keeps; these rows can. Also the four-argument form (no voters: today's
 * path) and the order of the two layers (an analysis on the scope wins over the rule, reading 2).
 */
class VulnAnalysisRollupRuleRowTest extends TriageRequeueTestBase {

	private static final ZonedDateTime D1 = ZonedDateTime.of(2026, 11, 1, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D2 = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D3 = ZonedDateTime.of(2026, 11, 3, 10, 0, 0, 0, ZoneOffset.UTC);

	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID OUTSIDE = UUID.randomUUID();

	private static FindingSourceDto stamped(UUID release, AnalysisState state, ZonedDateTime date) {
		return new FindingSourceDto(null, release, null, state, date, null);
	}

	/** A row with every field set, a leftover state and date from a merge, and the sources as given. */
	private static VulnerabilityDto fullRow(String id, AnalysisState leftover, ZonedDateTime leftoverDate,
			FindingSourceDto... sources) {
		return new VulnerabilityDto(PURL, id, VulnerabilitySeverity.HIGH,
				new LinkedHashSet<>(List.of(new VulnerabilityAliasDto(VulnerabilityAliasType.GHSA, "GHSA-aaaa-bbbb-cccc"))),
				new LinkedHashSet<>(List.of(sources)),
				new LinkedHashSet<>(List.of(new SeveritySourceDto(SeveritySource.NVD, VulnerabilitySeverity.HIGH))),
				leftover, leftoverDate, D3, "a description", new LinkedHashSet<>(List.of("CWE-79")),
				new LinkedHashSet<>(List.of(new VulnerabilityReferenceDto("ref-1", "src", "https://example.invalid/r1"))),
				D1, D2, Boolean.TRUE);
	}

	private static ReleaseMetricsDto metricsOf(VulnerabilityDto row) {
		ReleaseMetricsDto m = new ReleaseMetricsDto();
		m.setVulnerabilityDetails(new LinkedList<>(List.of(row)));
		m.setLastScanned(ZonedDateTime.now());
		return m;
	}

	private static VulnerabilityDto single(ReleaseMetricsDto m) {
		assertEquals(1, m.getVulnerabilityDetails().size());
		return m.getVulnerabilityDetails().get(0);
	}

	/** The row with only the state and date as given: every other field exactly as {@code in} had it. */
	private static VulnerabilityDto withStateAndDate(VulnerabilityDto in, AnalysisState state, ZonedDateTime date) {
		return new VulnerabilityDto(in.purl(), in.vulnId(), in.severity(), in.aliases(), in.sources(), in.severities(),
				state, date, in.attributedAt(), in.description(), in.cwes(), in.references(), in.published(),
				in.updated(), in.knownExploited());
	}

	private VulnerabilityDto process(UUID org, UUID scopeUuid, VulnerabilityDto in, Set<UUID> voters) {
		ReleaseMetricsDto m = metricsOf(in);
		vulnAnalysisService.processReleaseMetricsDto(org, scopeUuid, AnalysisScope.RELEASE, m, voters);
		return single(m);
	}

	@Test
	void aRowWithVotersTakesTheRulesStateAndDateAndKeepsEveryOtherFieldAsItIs() {
		UUID org = org();
		VulnerabilityDto in = fullRow(findingId(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, AnalysisState.NOT_AFFECTED, D2));
		VulnerabilityDto out = process(org, UUID.randomUUID(), in, Set.of(A, B));
		assertEquals(withStateAndDate(in, AnalysisState.NOT_AFFECTED, D2), out);
	}

	@Test
	void anUntriagedResultIsWrittenExplicitlyOverTheLeftoverStateAndKeepsEveryOtherField() {
		UUID org = org();
		VulnerabilityDto in = fullRow(findingId(), AnalysisState.FALSE_POSITIVE, D1,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		VulnerabilityDto out = process(org, UUID.randomUUID(), in, Set.of(A, B));
		assertEquals(withStateAndDate(in, null, null), out);
	}

	@Test
	void aRaisingResultKeepsItsOwnDateAndEveryOtherField() {
		UUID org = org();
		VulnerabilityDto in = fullRow(findingId(), null, null,
				stamped(A, AnalysisState.IN_TRIAGE, D1), stamped(B, AnalysisState.IN_TRIAGE, D2),
				stamped(OUTSIDE, AnalysisState.FALSE_POSITIVE, D3));
		VulnerabilityDto out = process(org, UUID.randomUUID(), in, Set.of(A, B));
		assertEquals(withStateAndDate(in, AnalysisState.IN_TRIAGE, D2), out);
	}

	@Test
	void theFourArgumentFormTakesTodaysPathWhateverTheStampedSourcesSay() {
		UUID org = org();
		// today's path: the highest stated source wins and an untriaged source has no vote; description,
		// cwes, references, published and updated are dropped.
		VulnerabilityDto in = fullRow(findingId(), AnalysisState.EXPLOITABLE, D3,
				stamped(A, AnalysisState.FALSE_POSITIVE, D1), stamped(B, null, null));
		ReleaseMetricsDto m = metricsOf(in);
		vulnAnalysisService.processReleaseMetricsDto(org, UUID.randomUUID(), AnalysisScope.RELEASE, m);
		VulnerabilityDto out = single(m);
		assertEquals(new VulnerabilityDto(in.purl(), in.vulnId(), in.severity(), in.aliases(), in.sources(),
				in.severities(), AnalysisState.FALSE_POSITIVE, D1, in.attributedAt(), null, null, null, null, null,
				in.knownExploited()), out);
	}

	@Test
	void aRowWhoseSourcesNameNoVoterTakesTodaysPathAlso() {
		UUID org = org();
		VulnerabilityDto in = fullRow(findingId(), null, null, stamped(OUTSIDE, AnalysisState.NOT_AFFECTED, D2),
				stamped(B, null, null));
		VulnerabilityDto out = process(org, UUID.randomUUID(), in, Set.of(A));
		assertEquals(new VulnerabilityDto(in.purl(), in.vulnId(), in.severity(), in.aliases(), in.sources(),
				in.severities(), AnalysisState.NOT_AFFECTED, D2, in.attributedAt(), null, null, null, null, null,
				in.knownExploited()), out);
	}

	@Test
	void anAnalysisOnTheScopeWinsOverTheRuleWhateverTheVotersSay() throws Exception {
		UUID org = org();
		String x = findingId();
		UUID scope = leaf(org, x);
		analyse(org, AnalysisScope.RELEASE, scope, x, AnalysisState.EXPLOITABLE);
		VulnerabilityDto in = fullRow(x, null, null, stamped(A, AnalysisState.FALSE_POSITIVE, D1),
				stamped(B, AnalysisState.NOT_AFFECTED, D2));
		VulnerabilityDto out = process(org, scope, in, Set.of(A, B));
		assertAll(
				() -> assertEquals(AnalysisState.EXPLOITABLE, out.analysisState(), "the analysis of the scope"),
				() -> assertNotNull(out.analysisDate(), "its date"),
				() -> assertNull(out.description(), "the analysis path drops the legacy fields as today"),
				() -> assertEquals(in.sources(), out.sources()));
	}
}
