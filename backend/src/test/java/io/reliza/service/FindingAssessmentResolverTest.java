/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.service.FindingAssessmentResolver.Candidates;

/**
 * FDAW-17 / FDAW-73 row 23 (REQ-333): the pure parts of the resolver, {@code candidatesOf} (which records
 * are a release's, and their rank) and {@code resolveOne} (precedence across a release and its source
 * releases, the key, the split order), over literal records. Every pair is tried in both list orders.
 */
class FindingAssessmentResolverTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final UUID O1 = UUID.fromString("00000000-0000-0000-0000-00000000000a");
	private static final UUID O2 = UUID.fromString("00000000-0000-0000-0000-00000000000b");
	private static final UUID R1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
	private static final UUID R2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
	private static final UUID B1 = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID B2 = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
	private static final UUID C1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID S1 = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
	private static final String P1 = "pkg:npm/vite@5.4.8";
	private static final String CVE_A = "CVE-2025-31125";
	private static final String CVE_B = "CVE-2024-0001";
	private static final String KEY = ReleaseService.computeAnalysisKey(P1, CVE_A);

	/** A record of CVE-A on P1 at the scope given, with the hierarchy fields populateScopeHierarchy gives it. */
	private static VulnAnalysisData rec(AnalysisScope scope, UUID scopeUuid, UUID org, FindingType type,
			AnalysisState state) {
		UUID release = AnalysisScope.RELEASE == scope ? scopeUuid : null;
		UUID branch = AnalysisScope.RELEASE == scope ? B1 : AnalysisScope.BRANCH == scope ? scopeUuid : null;
		UUID component = AnalysisScope.ORG == scope ? null : C1;
		return VulnAnalysisData.createVulnAnalysisData(org, P1, null, LocationType.PURL, CVE_A, List.of(), type, scope,
				scopeUuid, release, branch, component, state, null, null, null, null, null, WU);
	}

	private static VulnAnalysisData rec(AnalysisScope scope, UUID scopeUuid) {
		return rec(scope, scopeUuid, O1, FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED);
	}

	/** The same record with the createdDate and uuid given, through the stored form. */
	private static VulnAnalysisData stamped(VulnAnalysisData vad, ZonedDateTime createdDate, UUID uuid) {
		Map<String, Object> data = vad.toRecordData();
		data.put(CommonVariables.CREATED_DATE_FIELD, createdDate.toString());
		VulnAnalysis va = new VulnAnalysis();
		va.setUuid(uuid);
		va.setRecordData(data);
		return VulnAnalysisData.dataFromRecord(va);
	}

	private static Map<String, Candidates> of(List<VulnAnalysisData> records) {
		return FindingAssessmentResolver.candidatesOf(records, O1, R1, B1, C1);
	}

	/** candidatesOf in both list orders: each order must give the same map, which is checked by {@code check}. */
	private static void bothOrders(List<VulnAnalysisData> records, Consumer<Map<String, Candidates>> check) {
		check.accept(of(records));
		List<VulnAnalysisData> reversed = new ArrayList<>(records);
		Collections.reverse(reversed);
		check.accept(of(reversed));
	}

	private static void narrowAndOrg(List<VulnAnalysisData> records, VulnAnalysisData narrow, VulnAnalysisData org) {
		bothOrders(records, m -> {
			Candidates c = m.get(KEY);
			assertEquals(narrow == null ? null : narrow.getUuid(), c.narrow() == null ? null : c.narrow().getUuid());
			assertEquals(org == null ? null : org.getUuid(), c.org() == null ? null : c.org().getUuid());
		});
	}

	private static void noEntry(List<VulnAnalysisData> records) {
		bothOrders(records, m -> assertFalse(m.containsKey(KEY), m.toString()));
	}

	// ------------------------------------------------------------------ eligibility (F-3)

	@Test
	void aSiblingReleasesRecordIsNotACandidate() {
		VulnAnalysisData r2 = rec(AnalysisScope.RELEASE, R2);
		VulnAnalysisData org = rec(AnalysisScope.ORG, O1);
		narrowAndOrg(List.of(r2, org), null, org);
	}

	@Test
	void aSiblingBranchsRecordIsNotACandidateButTheComponentsIs() {
		VulnAnalysisData b2 = rec(AnalysisScope.BRANCH, B2);
		VulnAnalysisData c1 = rec(AnalysisScope.COMPONENT, C1);
		narrowAndOrg(List.of(b2, c1), c1, null);
	}

	@Test
	void onlyTheReleasesOwnRecordsMakeAnEntry() {
		VulnAnalysisData r2 = rec(AnalysisScope.RELEASE, R2);
		VulnAnalysisData b2 = rec(AnalysisScope.BRANCH, B2);
		noEntry(List.of(r2, b2));
		VulnAnalysisData r1 = rec(AnalysisScope.RELEASE, R1);
		narrowAndOrg(List.of(r2, b2, r1), r1, null);
	}

	@Test
	void theScopeMakesARecordEligibleNotItsComponentField() {
		noEntry(List.of(rec(AnalysisScope.BRANCH, B2)));
		VulnAnalysisData c1 = rec(AnalysisScope.COMPONENT, C1);
		narrowAndOrg(List.of(c1), c1, null);
	}

	@Test
	void aResourceGroupRecordIsNeverEligible() {
		VulnAnalysisData rg = rec(AnalysisScope.RESOURCE_GROUP, C1);
		noEntry(List.of(rg));
		VulnAnalysisData org = rec(AnalysisScope.ORG, O1);
		narrowAndOrg(List.of(rg, org), null, org);
	}

	@Test
	void onlyAVulnerabilityRecordIsEligible() {
		noEntry(List.of(rec(AnalysisScope.RELEASE, R1, O1, FindingType.WEAKNESS, AnalysisState.NOT_AFFECTED)));
		VulnAnalysisData v = rec(AnalysisScope.RELEASE, R1);
		narrowAndOrg(List.of(v), v, null);
	}

	// ------------------------------------------------------------------ rank and legacy pairs

	@Test
	void theNarrowestScopeHoldsTheNarrowSlot() {
		VulnAnalysisData r1 = rec(AnalysisScope.RELEASE, R1);
		VulnAnalysisData b1 = rec(AnalysisScope.BRANCH, B1);
		VulnAnalysisData c1 = rec(AnalysisScope.COMPONENT, C1);
		VulnAnalysisData org = rec(AnalysisScope.ORG, O1);
		narrowAndOrg(List.of(r1, b1), r1, null);
		narrowAndOrg(List.of(b1, c1), b1, null);
		narrowAndOrg(List.of(r1, b1, c1, org), r1, org);
	}

	@Test
	void ofALegacyPairTheLaterThenTheLargerUuidStringWins() {
		ZonedDateTime t1 = ZonedDateTime.parse("2026-01-01T00:00:00Z");
		ZonedDateTime t2 = ZonedDateTime.parse("2026-02-01T00:00:00Z");
		VulnAnalysisData early = stamped(rec(AnalysisScope.COMPONENT, C1), t1, UUID.randomUUID());
		VulnAnalysisData late = stamped(rec(AnalysisScope.COMPONENT, C1), t2, UUID.randomUUID());
		narrowAndOrg(List.of(early, late), late, null);
		VulnAnalysisData small = stamped(rec(AnalysisScope.COMPONENT, C1), t1,
				UUID.fromString("10000000-0000-0000-0000-000000000000"));
		VulnAnalysisData large = stamped(rec(AnalysisScope.COMPONENT, C1), t1,
				UUID.fromString("80000000-0000-0000-0000-000000000000"));
		narrowAndOrg(List.of(small, large), large, null);
	}

	@Test
	void theKeyIsThePurlIdentityAndTheId() {
		Map<String, Candidates> m = of(List.of(rec(AnalysisScope.RELEASE, R1)));
		assertTrue(m.containsKey(ReleaseService.computeAnalysisKey("pkg:npm/vite@5.4.8?arch=x64", CVE_A)));
		assertFalse(m.containsKey(ReleaseService.computeAnalysisKey("pkg:npm/vite@5.4.9", CVE_A)));
	}

	// ------------------------------------------------------------------ organisation (F-7)

	@Test
	void anotherOrganisationsRecordIsNeverACandidate() {
		noEntry(List.of(rec(AnalysisScope.RELEASE, R1, O2, FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED)));
		noEntry(List.of(rec(AnalysisScope.ORG, O2, O2, FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED)));
		VulnAnalysisData orgOfO1 = rec(AnalysisScope.ORG, O1);
		narrowAndOrg(List.of(rec(AnalysisScope.RELEASE, R1, O2, FindingType.VULNERABILITY, AnalysisState.NOT_AFFECTED),
				orgOfO1), null, orgOfO1);
		// the control: the same two records of O1
		VulnAnalysisData r1 = rec(AnalysisScope.RELEASE, R1);
		narrowAndOrg(List.of(r1, orgOfO1), r1, orgOfO1);
	}

	// ------------------------------------------------------------------ across releases (F-4), resolveOne

	private static FindingSourceDto source(UUID release, AnalysisState state) {
		return new FindingSourceDto(null, release, null, state, null, null);
	}

	private static VulnerabilityDto finding(String purl, String id, Set<FindingSourceDto> sources) {
		return new VulnerabilityDto(purl, id, null, Set.of(), sources, Set.of(), null, null, null, null, null, null,
				null, null, null);
	}

	private static ResolvedFinding one(VulnerabilityDto f, Map<String, Candidates> self,
			Map<UUID, Map<String, Candidates>> sources) {
		List<ResolvedFinding> lines = FindingAssessmentResolver.resolveOne(f, R1, self, sources, null);
		assertEquals(1, lines.size());
		return lines.get(0);
	}

	private static VulnAnalysisData state(AnalysisScope scope, UUID scopeUuid, AnalysisState s) {
		return rec(scope, scopeUuid, O1, FindingType.VULNERABILITY, s);
	}

	@Test
	void aSourceReleasesNarrowRecordAnswersBeforeTheOrgRecord() {
		VulnAnalysisData org = state(AnalysisScope.ORG, O1, AnalysisState.NOT_AFFECTED);
		VulnAnalysisData s1 = state(AnalysisScope.RELEASE, S1, AnalysisState.EXPLOITABLE);
		VulnerabilityDto f = finding(P1, CVE_A, Set.of(source(S1, null)));
		ResolvedFinding l = one(f, Map.of(KEY, new Candidates(null, org)), Map.of(S1, Map.of(KEY, new Candidates(s1, null))));
		assertEquals(s1.getUuid(), l.record().getUuid());
		assertEquals(AnalysisState.EXPLOITABLE, l.effectiveState());
	}

	@Test
	void theReleasesOwnNarrowRecordAnswersFirst() {
		VulnAnalysisData own = state(AnalysisScope.RELEASE, R1, AnalysisState.NOT_AFFECTED);
		VulnAnalysisData s1 = state(AnalysisScope.RELEASE, S1, AnalysisState.EXPLOITABLE);
		VulnerabilityDto f = finding(P1, CVE_A, Set.of(source(S1, null)));
		assertEquals(own.getUuid(), one(f, Map.of(KEY, new Candidates(own, null)),
				Map.of(S1, Map.of(KEY, new Candidates(s1, null)))).record().getUuid());
	}

	@Test
	void theOrgRecordAnswersAloneAndASourcesOrgSlotIsNeverRead() {
		VulnAnalysisData org = state(AnalysisScope.ORG, O1, AnalysisState.NOT_AFFECTED);
		VulnerabilityDto f = finding(P1, CVE_A, Set.of(source(S1, null)));
		assertEquals(org.getUuid(), one(f, Map.of(KEY, new Candidates(null, org)), Map.of()).record().getUuid());
		ResolvedFinding none = one(f, Map.of(), Map.of(S1, Map.of(KEY, new Candidates(null, org))));
		assertNull(none.record());
		assertNull(none.entry());
	}

	@Test
	void sourceReleasesAreWalkedInUuidStringOrder() {
		UUID high = UUID.fromString("80000000-0000-0000-0000-000000000001");
		UUID low = UUID.fromString("10000000-0000-0000-0000-000000000001");
		VulnAnalysisData highRec = state(AnalysisScope.RELEASE, high, AnalysisState.EXPLOITABLE);
		VulnAnalysisData lowRec = state(AnalysisScope.RELEASE, low, AnalysisState.EXPLOITABLE);
		Set<FindingSourceDto> sources = new LinkedHashSet<>();
		sources.add(source(high, null));
		sources.add(source(low, null));
		Map<UUID, Map<String, Candidates>> by = new HashMap<>();
		by.put(high, Map.of(KEY, new Candidates(highRec, null)));
		by.put(low, Map.of(KEY, new Candidates(lowRec, null)));
		assertEquals(lowRec.getUuid(), one(finding(P1, CVE_A, sources), Map.of(), by).record().getUuid());
	}

	@Test
	void aSourceWithoutAReleaseOrNamingSelfIsSkipped() {
		VulnAnalysisData org = state(AnalysisScope.ORG, O1, AnalysisState.NOT_AFFECTED);
		VulnAnalysisData underSelf = state(AnalysisScope.RELEASE, R1, AnalysisState.EXPLOITABLE);
		Set<FindingSourceDto> sources = new LinkedHashSet<>();
		sources.add(source(null, null));
		sources.add(source(R1, null));
		ResolvedFinding l = one(finding(P1, CVE_A, sources), Map.of(KEY, new Candidates(null, org)),
				Map.of(R1, Map.of(KEY, new Candidates(underSelf, null))));
		assertEquals(org.getUuid(), l.record().getUuid());
	}

	@Test
	void aFindingWithoutAPackageIdentifierHasNoRecord() {
		VulnAnalysisData nullLocation = VulnAnalysisData.createVulnAnalysisData(O1, null, null, LocationType.PURL, CVE_B,
				List.of(), FindingType.VULNERABILITY, AnalysisScope.ORG, O1, null, null, null, AnalysisState.NOT_AFFECTED,
				null, null, null, null, null, WU);
		Map<String, Candidates> self = Map.of(ReleaseService.computeAnalysisKey(null, CVE_B),
				new Candidates(null, nullLocation), ReleaseService.computeAnalysisKey(P1, CVE_B),
				new Candidates(null, nullLocation));
		for (String purl : new String[] {null, ""}) {
			ResolvedFinding l = one(finding(purl, CVE_B, Set.of()), self, Map.of());
			assertNull(l.record(), "purl " + purl);
			assertNull(l.entry());
			assertFalse(l.identified());
		}
		// the control: the same map answers a finding on P1
		assertEquals(nullLocation.getUuid(), one(finding(P1, CVE_B, Set.of()), self, Map.of()).record().getUuid());
	}

	@Test
	void theLinesOfASplitFindingComeInStateOrder() {
		Set<FindingSourceDto> sources = new LinkedHashSet<>();
		sources.add(source(S1, AnalysisState.NOT_AFFECTED));
		sources.add(source(UUID.randomUUID(), AnalysisState.EXPLOITABLE));
		sources.add(source(UUID.randomUUID(), null));
		List<ResolvedFinding> lines = FindingAssessmentResolver.resolveOne(finding(P1, CVE_A, sources), R1, Map.of(),
				Map.of(), null);
		assertEquals(Arrays.asList(AnalysisState.EXPLOITABLE, AnalysisState.NOT_AFFECTED, null),
				lines.stream().map(ResolvedFinding::groupState).toList());
		for (ResolvedFinding l : lines) assertEquals(1, l.sources().size());
	}
}
