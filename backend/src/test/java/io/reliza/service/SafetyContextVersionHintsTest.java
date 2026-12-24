/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.VersRanges;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextVersionDecisionRow;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextVersionRejectionRow;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextVersionHints.RejectedVersionHint;
import io.reliza.service.SafetyContextVersionHints.ReleaseLookup;
import io.reliza.service.SafetyContextVersionHints.VersionRejection;

/**
 * SAFE-72 architecture 4.1, u6-u24: {@link SafetyContextVersionHints#hintsFor} with mocked repositories,
 * release lookup and readability predicate. Purls are {@code pkg:maven/acme/pump@<v>} unless a case names
 * another type.
 */
class SafetyContextVersionHintsTest {

	private static final String SCHEME = "IEC-62304";
	private static final Instant T0 = Instant.parse("2026-11-30T10:00:00Z");
	private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
	private static final Instant T2 = Instant.parse("2026-12-02T10:00:00Z");
	private static final Instant T3 = Instant.parse("2026-12-03T10:00:00Z");

	/** A REJECTED proposal row as the package-base read returns it. */
	record RRow(String getSchemeKey, String getLevelRaw, String getLevelNormalized, String getLevelRank,
			String getDecidedAt, String getScope, String getScopeUuid, String getReleaseUuid, String getRejectKind,
			boolean getHasActor, String getComponentPurl) implements SafetyContextVersionRejectionRow {}

	/** A MANUAL record row as the package-base read returns it. */
	record ARow(String getSchemeKey, String getLevelRaw, String getLevelNormalized, String getLevelRank,
			String getDecidedAt, String getScope, String getScopeUuid, String getComponentPurl)
			implements SafetyContextVersionDecisionRow {}

	private final UUID org = UUID.randomUUID();
	private final UUID component = UUID.randomUUID();
	private SafetyContextProposalRepository proposals;
	private SafetyContextRecordRepository records;
	private ReleaseLookup lookup;
	private SafetyContextVersionHints hints;

	@BeforeEach
	void setUp() {
		proposals = mock(SafetyContextProposalRepository.class);
		records = mock(SafetyContextRecordRepository.class);
		lookup = mock(ReleaseLookup.class);
		hints = new SafetyContextVersionHints();
		ReflectionTestUtils.setField(hints, "proposalRepository", proposals);
		ReflectionTestUtils.setField(hints, "recordRepository", records);
	}

	static String maven(String version) {
		return "pkg:maven/acme/pump@" + version;
	}

	SafetyContextProposalData p(String purl, String level, Integer rank) {
		return p(purl, level, rank, ProposalStatus.PENDING);
	}

	SafetyContextProposalData p(String purl, String level, Integer rank, ProposalStatus status) {
		SafetyContextProposalData d = new SafetyContextProposalData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org);
		d.setStatus(status);
		d.setScope(AnalysisScope.COMPONENT);
		d.setScopeUuid(component);
		d.setComponentPurl(purl);
		d.setSchemeKey(SCHEME);
		d.setLevelRaw(level);
		d.setLevelNormalized(level);
		d.setLevelRank(rank);
		return d;
	}

	/** A REVIEWED rejection with an actor, at COMPONENT scope, naming no upload release. */
	RRow r(String purl, String level, Integer rank, Instant actedAt) {
		return new RRow(SCHEME, level, level, rank == null ? null : rank.toString(), actedAt == null ? null : actedAt.toString(),
			AnalysisScope.COMPONENT.name(), component.toString(), null, "REVIEWED", true, purl);
	}

	RRow r(String purl) {
		return r(purl, "Class C", 2, T1);
	}

	static RRow withScheme(RRow x, String scheme) {
		return new RRow(scheme, x.getLevelRaw(), x.getLevelNormalized(), x.getLevelRank(), x.getDecidedAt(), x.getScope(),
			x.getScopeUuid(), x.getReleaseUuid(), x.getRejectKind(), x.getHasActor(), x.getComponentPurl());
	}

	static RRow withKind(RRow x, String kind, boolean hasActor) {
		return new RRow(x.getSchemeKey(), x.getLevelRaw(), x.getLevelNormalized(), x.getLevelRank(), x.getDecidedAt(),
			x.getScope(), x.getScopeUuid(), x.getReleaseUuid(), kind, hasActor, x.getComponentPurl());
	}

	static RRow at(RRow x, AnalysisScope scope, UUID scopeUuid, UUID releaseUuid) {
		return new RRow(x.getSchemeKey(), x.getLevelRaw(), x.getLevelNormalized(), x.getLevelRank(), x.getDecidedAt(),
			scope.name(), scopeUuid.toString(), releaseUuid == null ? null : releaseUuid.toString(), x.getRejectKind(),
			x.getHasActor(), x.getComponentPurl());
	}

	ARow acceptance(String purl, Instant at, AnalysisScope scope, UUID scopeUuid) {
		return new ARow(SCHEME, "Class C", "Class C", "2", at.toString(), scope.name(), scopeUuid.toString(), purl);
	}

	void rejections(RRow... rows) {
		when(proposals.findRejectionsForPackageBases(eq(org.toString()), anyString(), eq("UPLOAD_UNDONE")))
			.thenReturn(new ArrayList<>(Arrays.asList(rows)));
	}

	void acceptances(ARow... rows) {
		when(records.findManualAcceptancesForPackageBases(eq(org.toString()), anyString(), eq("MANUAL")))
			.thenReturn(new ArrayList<>(Arrays.asList(rows)));
	}

	RejectedVersionHint hint(SafetyContextProposalData candidate) {
		return hint(candidate, r -> true);
	}

	RejectedVersionHint hint(SafetyContextProposalData candidate, Predicate<VersionRejection> readable) {
		return hints.hintsFor(org, List.of(candidate), lookup, readable).get(candidate.getUuid());
	}

	ReleaseData release(UUID uuid, UUID branch, UUID ofComponent) {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", uuid);
		ReflectionTestUtils.setField(rd, "org", org);
		ReflectionTestUtils.setField(rd, "branch", branch);
		ReflectionTestUtils.setField(rd, "component", ofComponent);
		return rd;
	}

	/** u6: an earlier version's rejection of the same level gives the hint. */
	@Test
	void u6_sameLevelOnAnEarlierVersion() {
		rejections(r(maven("3.2.0")));
		assertEquals(new RejectedVersionHint("3.2.0", "Class C", 0), hint(p(maven("3.3.0"), "Class C", 2)));
		verify(proposals).findRejectionsForPackageBases(org.toString(), "[\"pkg:maven/acme/pump\"]", "UPLOAD_UNDONE");
	}

	/** u7: another ranked level gives none (d1.5). */
	@Test
	void u7_anotherRankedLevel() {
		rejections(r(maven("3.2.0")));
		assertNull(hint(p(maven("3.3.0"), "Class B", 1)));
	}

	/** u8: UPLOAD_UNDONE is excluded by the bind; the recheck's import-mode rejection does not count; an actor without a kind does. */
	@Test
	void u8_onlyAPersonsRejectionCounts() {
		rejections(withKind(r(maven("3.2.0")), null, false));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
		verify(proposals).findRejectionsForPackageBases(anyString(), anyString(), eq("UPLOAD_UNDONE"));
		rejections(withKind(r(maven("3.2.0")), null, true));
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
	}

	/** u9: the same purl, the same version under another purl, and a purl without a readable version give none. */
	@Test
	void u9_samePurlSameVersionAndUnreadablePurls() {
		rejections(r(maven("3.3.0")));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
		rejections(r("pkg:rpm/fedora/curl@7.60.0-1.fc25?distro=fedora-25"));
		assertNull(hint(p("pkg:rpm/fedora/curl@7.60.0-1.fc25", "Class C", 2)));
		String unparsable = "pkg:maven/acme/pump@3.2.0?x=%zz";
		assertNull(VersRanges.versionOf(unparsable), "the fixture does not parse");
		rejections(r("pkg:maven/acme/pump"), r(unparsable));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
	}

	/** u10: another scheme gives none; two spellings of one custom scheme match (d1.3). */
	@Test
	void u10_schemeMatchKey() {
		rejections(withScheme(r(maven("3.2.0")), "IEC-61508"));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
		rejections(withScheme(r(maven("3.2.0")), "CUSTOM:Hazard Class"));
		SafetyContextProposalData custom = p(maven("3.3.0"), "Class C", 2);
		custom.setSchemeKey("CUSTOM:hazard-class");
		assertEquals("3.2.0", hint(custom).version());
	}

	/** u11: an unrankable candidate is not matched by a ranked rejection; two squashed-equal unranked labels are. */
	@Test
	void u11_levelsMustBeTheSame() {
		rejections(r(maven("3.2.0"), "Class C", 2, T1));
		assertNull(hint(p(maven("3.3.0"), "Class C (rev 2)", null)));
		rejections(r(maven("3.2.0"), "Class C (rev 2)", null, T1));
		assertEquals(new RejectedVersionHint("3.2.0", "Class C (rev 2)", 0), hint(p(maven("3.3.0"), "class-c (rev_2)", null)));
	}

	/** u12: a later MANUAL acceptance of R's purl at a clearing target on R's chain ends R; the others do not (d1.6). */
	@Test
	void u12_clearing() {
		UUID rel = UUID.randomUUID();
		UUID branch = UUID.randomUUID();
		when(lookup.release(org, rel)).thenReturn(Optional.of(release(rel, branch, component)));
		RRow rejected = at(r(maven("3.2.0")), AnalysisScope.COMPONENT, component, rel);
		rejections(rejected);

		// (1) of R's purl, after R, at R's own target: no hint; the chain was needed
		acceptances(acceptance(maven("3.2.0"), T2, AnalysisScope.COMPONENT, component));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
		InOrder order = inOrder(lookup);
		order.verify(lookup).preload(org, Set.of(rel));
		order.verify(lookup).release(org, rel);

		// (2) before R: hint, no chain needed
		lookup = mock(ReleaseLookup.class);
		acceptances(acceptance(maven("3.2.0"), T0, AnalysisScope.COMPONENT, component));
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
		verify(lookup, times(1)).preload(org, Set.of(rel));
		verify(lookup, never()).release(any(), any());

		// (3) after R, at a target outside clearingScopes(COMPONENT): hint; the chain was needed
		lookup = mock(ReleaseLookup.class);
		when(lookup.release(org, rel)).thenReturn(Optional.of(release(rel, branch, component)));
		acceptances(acceptance(maven("3.2.0"), T2, AnalysisScope.BRANCH, branch));
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
		verify(lookup, times(1)).preload(org, Set.of(rel));
		verify(lookup).release(org, rel);

		// (4) of another purl, after R: hint, no chain needed
		lookup = mock(ReleaseLookup.class);
		acceptances(acceptance(maven("3.1.0"), T2, AnalysisScope.COMPONENT, component));
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
		verify(lookup, times(1)).preload(org, Set.of(rel));
		verify(lookup, never()).release(any(), any());
	}

	/** u13: the predicate filters before the choice and the count (d5). */
	@Test
	void u13_readabilityFiltersFirst() {
		rejections(r(maven("3.2.0"), "Class C", 2, T2), r(maven("3.1.0"), "Class C", 2, T1));
		assertEquals(new RejectedVersionHint("3.1.0", "Class C", 0),
			hint(p(maven("3.3.0"), "Class C", 2), x -> !"3.2.0".equals(x.version())));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2), x -> false));
	}

	/** u14: REJECTED, SUPERSEDED and other-org proposals get none and cause no read. */
	@Test
	void u14_notACandidate() {
		rejections(r(maven("3.2.0")));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2, ProposalStatus.REJECTED)));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2, ProposalStatus.SUPERSEDED)));
		SafetyContextProposalData other = p(maven("3.3.0"), "Class C", 2);
		other.setOrg(UUID.randomUUID());
		assertNull(hint(other));
		verifyNoInteractions(proposals, records, lookup);
	}

	/** u15: reads are skipped when their input is empty, and the preload is one call over every needed release. */
	@Test
	void u15_readsSkippedAndOnePreload() {
		assertTrue(hints.hintsFor(org, List.of(), lookup, x -> true).isEmpty());
		verifyNoInteractions(proposals, records, lookup);

		rejections(r(maven("3.2.0")));
		assertNull(hint(p(maven("3.3.0"), "Class B", 1)));
		verify(records, never()).findManualAcceptancesForPackageBases(any(), any(), any());
		verifyNoInteractions(lookup);

		acceptances();
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
		verify(lookup, never()).preload(any(), any());

		UUID s1 = UUID.randomUUID();
		UUID r1 = UUID.randomUUID();
		UUID r2 = UUID.randomUUID();
		rejections(at(r(maven("3.2.0")), AnalysisScope.RELEASE, s1, r1), at(r(maven("3.1.0")), AnalysisScope.COMPONENT,
			component, r1), at(r(maven("3.0.0")), AnalysisScope.COMPONENT, component, r2));
		assertEquals(2, hint(p(maven("3.3.0"), "Class C", 2)).otherVersionCount());
		verify(lookup, times(1)).preload(any(), any());
		verify(lookup).preload(org, Set.of(s1, r1, r2));
	}

	/** u16: a rejection on a newer version (a backport proposal) gives none. */
	@Test
	void u16_orderDirection() {
		rejections(r(maven("3.2.0")));
		assertEquals("3.2.0", hint(p(maven("3.3.0"), "Class C", 2)).version());
		rejections(r(maven("3.3.0")));
		assertNull(hint(p(maven("3.2.0"), "Class C", 2)));
	}

	/** u17: the scheme order, not string order. */
	@Test
	void u17_schemeOrder() {
		rejections(r(maven("3.2.0")));
		assertEquals("3.2.0", hint(p(maven("3.10.0"), "Class C", 2)).version());
		rejections(r(maven("3.10.0")));
		assertNull(hint(p(maven("3.2.0"), "Class C", 2)));
	}

	/** u18: an unorderable pair gives none and no exception. */
	@Test
	void u18_unorderable() {
		rejections(r("pkg:generic/acme/pump@main"));
		assertNull(hint(p("pkg:generic/acme/pump@2.0.0", "Class C", 2)));
		rejections(r("pkg:generic/acme/pump@1.0.0-rc1"));
		assertNull(hint(p("pkg:generic/acme/pump@1.0.0", "Class C", 2)));
		rejections(r(maven("1." + "0".repeat(298))));
		assertNull(hint(p(maven("3.3.0"), "Class C", 2)));
	}

	/** u19: two spellings of one version under the scheme give none. */
	@Test
	void u19_sameVersionUnderTheScheme() {
		rejections(r(maven("1.0")));
		assertNull(hint(p(maven("1.0.0"), "Class C", 2)));
	}

	/** u20: the count under the scheme (1.0 and 1.0.0 are one version); a candidate without a version reads nothing. */
	@Test
	void u20_countUnderTheScheme() {
		rejections(r(maven("1.0"), "Class C", 2, T1), r(maven("1.0.0"), "Class C", 2, T2), r(maven("1.5"), "Class C", 2, T3));
		assertEquals(new RejectedVersionHint("1.5", "Class C", 1), hint(p(maven("2.0"), "Class C", 2)));
		SafetyContextProposalData noVersion = p("pkg:maven/acme/pump", "Class C", 2);
		proposals = mock(SafetyContextProposalRepository.class);
		ReflectionTestUtils.setField(hints, "proposalRepository", proposals);
		assertNull(hint(noVersion));
		verifyNoInteractions(proposals);
	}

	/** SAFE-72 mutant M-25: the fallback count, when the rejections' own versions do not order as a
	 * group under the scheme (though each individually orders against the candidate's higher version),
	 * is their full distinct count, not one less. */
	@Test
	void u20b_fallbackCountWhenRejectionsAreNotOrderableAsAGroup() {
		rejections(r("pkg:generic/acme/pump@1.0.0", "Class C", 2, T1),
			r("pkg:generic/acme/pump@1.0.0-rc1", "Class C", 2, T2));
		assertEquals(new RejectedVersionHint("1.0.0-rc1", "Class C", 1),
			hint(p("pkg:generic/acme/pump@3.0.0", "Class C", 2)));
	}

	/** u21: the order test and the count are memoized per call. */
	@Test
	void u21_orderMemo() {
		List<RRow> ten = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			ten.add(at(r(maven(i % 2 == 0 ? "3.1.0" : "3.2.0")), AnalysisScope.COMPONENT, UUID.randomUUID(), null));
		}
		rejections(ten.toArray(RRow[]::new));
		List<SafetyContextProposalData> five = new ArrayList<>();
		for (int i = 0; i < 5; i++) five.add(p(maven("3.3.0"), "Class C", 2));
		try (MockedStatic<VersRanges> vr = mockStatic(VersRanges.class, CALLS_REAL_METHODS)) {
			Map<UUID, RejectedVersionHint> out = hints.hintsFor(org, five, lookup, x -> true);
			assertEquals(5, out.size());
			assertTrue(out.values().stream().allMatch(h -> h.otherVersionCount() == 1), out.toString());
			vr.verify(() -> VersRanges.ascending(anyString(), eq(List.of("3.3.0", "3.1.0"))), atMost(1));
			vr.verify(() -> VersRanges.ascending(anyString(), eq(List.of("3.3.0", "3.2.0"))), atMost(1));
			vr.verify(() -> VersRanges.ascending(anyString(), eq(List.of("3.1.0", "3.2.0"))), atMost(1));
			vr.verify(() -> VersRanges.ascending(anyString(), anyList()), atMost(3));
		}
	}

	/** u22: an rpm epoch in the qualifier is part of the version (d1, F-5). */
	@Test
	void u22_rpmEpochQualifier() {
		rejections(r("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1"));
		assertNull(hint(p("pkg:rpm/fedora/curl@7.60.0-1.fc25", "Class C", 2)));
		rejections(r("pkg:rpm/fedora/curl@7.60.0-1.fc25"));
		assertEquals(new RejectedVersionHint("7.60.0-1.fc25", "Class C", 0),
			hint(p("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1", "Class C", 2)));
		rejections(r("pkg:rpm/fedora/curl@7.50.3-1.fc25"));
		assertEquals(new RejectedVersionHint("7.50.3-1.fc25", "Class C", 0),
			hint(p("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1", "Class C", 2)));
		rejections(r("pkg:rpm/fedora/curl@1%3A7.50.3-1.fc25"));
		assertNull(hint(p("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1", "Class C", 2)));
	}

	/** u23: two epochs of one version string are two versions; epoch 0 and none are one. */
	@Test
	void u23_rpmCountWithEpochs() {
		rejections(r("pkg:rpm/fedora/curl@7.50.3-1.fc25", "Class C", 2, T1),
			r("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1", "Class C", 2, T2));
		assertEquals(new RejectedVersionHint("1:7.50.3-1.fc25", "Class C", 1),
			hint(p("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=2", "Class C", 2)));
		rejections(r("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=0", "Class C", 2, T1),
			r("pkg:rpm/fedora/curl@7.50.3-1.fc25", "Class C", 2, T2));
		assertEquals(new RejectedVersionHint("7.50.3-1.fc25", "Class C", 0),
			hint(p("pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=2", "Class C", 2)));
	}

	/** u24: a deb epoch is in the version string. */
	@Test
	void u24_debEpochInTheVersion() {
		rejections(r("pkg:deb/debian/curl@7.60.0-1"));
		assertEquals(new RejectedVersionHint("7.60.0-1", "Class C", 0), hint(p("pkg:deb/debian/curl@1%3A7.50.3-1", "Class C", 2)));
		rejections(r("pkg:deb/debian/curl@1%3A7.50.3-1"));
		assertNull(hint(p("pkg:deb/debian/curl@7.60.0-1", "Class C", 2)));
	}
}
