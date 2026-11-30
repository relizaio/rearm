/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationDto;
import io.reliza.model.dto.ReleaseMetricsDto.ViolationType;
import io.reliza.model.dto.ReleaseMetricsDto.WeaknessDto;

/**
 * TPF-209 design rows T-404 to T-407 (TPF-222): the product rollup rule of {@link RollupAnalysisState} for
 * violations and weaknesses. A nested release without triage keeps the product row open whichever nested release
 * was merged first; when every nested release suppresses, the row stays suppressed with its sources and the latest
 * date; an analysis on the product itself is looked up before the rule even when the merge left a state on the
 * row; a leaf (no stamped voter) keeps today's short-circuit; the feature set's day list agrees with the product.
 *
 * <p>Fixtures as in {@link ProductRollupContributionTest}: A and B are leaves of two components holding one finding
 * F of the type, P is a PRODUCT release nesting both, rolled up and settled. "Counted" is the SECURITY violation
 * count for a violation and the weakness count for a weakness, the only finding of a fixture.
 */
class ProductRollupTwinsTest extends ProductRollupContributionTestBase {

	@Autowired private AnalyticsMetricsService analyticsMetricsService;

	/** The two finding types the rule is extended to. */
	enum Kind { VIOLATION, WEAKNESS }

	/**
	 * One finding no other test row holds: a SECURITY violation at {@code purl}, or a weakness of {@code cwe} at
	 * {@code location} keyed by {@code fingerprint}.
	 */
	private record Finding(Kind kind, String purl, String cwe, String location, String fingerprint) {}

	/** The state, date and sources of a stored row, whatever its type. */
	private record Row(AnalysisState state, ZonedDateTime date, Set<FindingSourceDto> sources) {}

	private record TwoOf(UUID org, Finding f, UUID a, UUID b, UUID p) {}

	private static Finding finding(Kind kind) {
		String id = suffix();
		return Kind.VIOLATION == kind
				? new Finding(kind, "pkg:npm/tpf222-violation-" + id + "@1.0.0", null, null, null)
				: new Finding(kind, null, "CWE-79", "src/main/java/tpf222/W" + id + ".java:42", "tpf222-" + id);
	}

	private UUID leafOf(UUID org, Finding... fs) throws RelizaException {
		List<ViolationDto> violations = new ArrayList<>();
		List<WeaknessDto> weaknesses = new ArrayList<>();
		for (Finding f : fs) {
			if (Kind.VIOLATION == f.kind()) violations.add(securityViolation(f.purl()));
			else weaknesses.add(weaknessAt(f.cwe(), f.location(), f.fingerprint()));
		}
		return leafHolding(org, violations, weaknesses);
	}

	private VulnAnalysisData analyse(UUID org, AnalysisScope scope, UUID scopeUuid, Finding f, AnalysisState state)
			throws RelizaException {
		return Kind.VIOLATION == f.kind()
				? analyseViolation(org, scope, scopeUuid, f.purl(), ViolationType.SECURITY, state)
				: analyseWeakness(org, scope, scopeUuid, f.cwe(), f.location(), state);
	}

	private Row rowOf(UUID release, Finding f) {
		return rowIn(metricsOf(release), f);
	}

	private static Row rowIn(ReleaseMetricsDto m, Finding f) {
		if (Kind.VIOLATION == f.kind()) {
			ViolationDto v = m.getViolationDetails().stream().filter(x -> f.purl().equals(x.purl())).findFirst()
					.orElseThrow(() -> new AssertionError("no violation at " + f.purl()));
			return new Row(v.analysisState(), v.analysisDate(), v.sources());
		}
		WeaknessDto w = m.getWeaknessDetails().stream().filter(x -> f.fingerprint().equals(x.fingerprint())).findFirst()
				.orElseThrow(() -> new AssertionError("no weakness " + f.fingerprint()));
		return new Row(w.analysisState(), w.analysisDate(), w.sources());
	}

	private int countedOf(UUID release, Finding f) {
		return countedIn(metricsOf(release), f);
	}

	private static int countedIn(ReleaseMetricsDto m, Finding f) {
		return Kind.VIOLATION == f.kind() ? m.getPolicyViolationsSecurityTotal() : m.getWeaknesses();
	}

	/** The states the row's sources carry for {@code child}. */
	private static Set<AnalysisState> statesFor(Row row, UUID child) {
		List<FindingSourceDto> l = forChild(row, child);
		Set<AnalysisState> out = new HashSet<>();
		l.forEach(s -> out.add(s.analysisState()));
		return out;
	}

	/** The date the row's single source for {@code child} carries. */
	private static ZonedDateTime dateFor(Row row, UUID child) {
		List<FindingSourceDto> l = forChild(row, child);
		assertEquals(1, l.size(), "one source for " + child + ": " + row.sources());
		return l.get(0).analysisDate();
	}

	private static List<FindingSourceDto> forChild(Row row, UUID child) {
		Set<FindingSourceDto> sources = null == row.sources() ? Set.of() : row.sources();
		List<FindingSourceDto> l = sources.stream().filter(s -> child.equals(s.release())).toList();
		assertFalse(l.isEmpty(), "the row has a source for " + child + ": " + sources);
		return l;
	}

	private void assertOpenRow(UUID release, Finding f) {
		Row row = rowOf(release, f);
		assertAll(
				() -> assertNull(row.state(), "the row is open: " + row.sources()),
				() -> assertNull(row.date(), "an untriaged row has no date"),
				() -> assertEquals(1, countedOf(release, f), "the row is counted"));
	}

	private void assertRowState(UUID release, Finding f, AnalysisState state) {
		Row row = rowOf(release, f);
		int expected = null == state || !state.isSuppressing() ? 1 : 0;
		assertAll(
				() -> assertEquals(state, row.state(), "the row state: " + row.sources()),
				() -> assertEquals(expected, countedOf(release, f), "counted only when the state contributes"));
	}

	/** A and B holding F untriaged, P nesting them in {@code order}. */
	private TwoOf two(Kind kind, ParentOrder order) throws RelizaException {
		UUID org = org();
		Finding f = finding(kind);
		UUID a = leafOf(org, f);
		UUID b = leafOf(org, f);
		UUID p = ParentOrder.A_B == order ? product(org, a, b) : product(org, b, a);
		Row row = rowOf(p, f);
		assertAll(
				() -> assertNull(row.state(), "sanity: P rolled up F untriaged"),
				() -> assertEquals(noState(), statesFor(row, a), "sanity: P's source for A"),
				() -> assertEquals(noState(), statesFor(row, b), "sanity: P's source for B"),
				() -> assertEquals(1, countedOf(p, f), "sanity: F is counted on P"));
		return new TwoOf(org, f, a, b, p);
	}

	/** T-394's flow: {@code state} for F at RELEASE scope of B, then the tick on P (queued by TPF-208's push). */
	private TwoOf part1(Kind kind, ParentOrder order, AnalysisState state) throws RelizaException {
		TwoOf t = two(kind, order);
		analyse(t.org(), AnalysisScope.RELEASE, t.b(), t.f(), state);
		assertEquals(state, rowOf(t.b(), t.f()).state(), "sanity: B's stored row takes the analysis");
		tick(t.p());
		return t;
	}

	/** T-395's flow: part 1 with FALSE_POSITIVE, then FALSE_POSITIVE for F at RELEASE scope of A and the tick on P. */
	private TwoOf part2(Kind kind, ParentOrder order) throws RelizaException {
		TwoOf t = part1(kind, order, AnalysisState.FALSE_POSITIVE);
		analyse(t.org(), AnalysisScope.RELEASE, t.a(), t.f(), AnalysisState.FALSE_POSITIVE);
		tick(t.p());
		return t;
	}

	static Stream<Arguments> suppressingStatesInBothOrders() {
		List<Arguments> out = new ArrayList<>();
		for (AnalysisState s : List.of(AnalysisState.FALSE_POSITIVE, AnalysisState.NOT_AFFECTED, AnalysisState.RESOLVED)) {
			for (ParentOrder o : ParentOrder.values()) {
				out.add(Arguments.of(s, o));
			}
		}
		return out.stream();
	}

	/** T-394 for a twin: P's row is open, untriaged, counted; A's source has no state, B's the suppressing one. */
	private void assertPart1(Kind kind, AnalysisState state, ParentOrder order) throws RelizaException {
		TwoOf t = part1(kind, order, state);

		assertOpenRow(t.p(), t.f());
		Row row = rowOf(t.p(), t.f());
		assertAll(
				() -> assertEquals(noState(), statesFor(row, t.a()), "P's source for A has no state"),
				() -> assertEquals(Set.of(state), statesFor(row, t.b()), "P's source for B carries B's state"));
	}

	/**
	 * T-395 for a twin: P's row stays, FALSE_POSITIVE, with both sources, not counted, carrying the later of the two
	 * dates (A's); the non-rescan compute agrees (no change, no revision) and keeps that date.
	 */
	private void assertPart2(Kind kind, ParentOrder order) throws RelizaException {
		TwoOf t = part2(kind, order);

		assertRowState(t.p(), t.f(), AnalysisState.FALSE_POSITIVE);
		Row row = rowOf(t.p(), t.f());
		ZonedDateTime ofA = dateFor(row, t.a());
		ZonedDateTime ofB = dateFor(row, t.b());
		assertAll(
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), statesFor(row, t.a()), "A's source kept"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), statesFor(row, t.b()), "B's source kept"),
				() -> assertFalse(ofA.isEqual(ofB), "the two sources carry different dates: " + ofA + " " + ofB),
				() -> assertTrue(ofA.isAfter(ofB), "A's analysis was written second"),
				() -> assertTrue(ofA.isEqual(row.date()), "the row carries the later date, A's: " + row.date()));

		long revisions = auditRevisions(t.p());
		assertFalse(nonRescan(t.p()), "the non-rescan compute agrees with the tick: no change");
		assertEquals(revisions, auditRevisions(t.p()), "no new metrics audit revision for P");
		assertTrue(ofA.isEqual(rowOf(t.p(), t.f()).date()), "the row keeps that date");
	}

	// ---- T-404 ----

	@ParameterizedTest(name = "{0}, parents {1}")
	@MethodSource("suppressingStatesInBothOrders")
	void t404_part1_anUntriagedNestedReleaseKeepsTheProductViolationOpen(AnalysisState state, ParentOrder order)
			throws Exception {
		assertPart1(Kind.VIOLATION, state, order);
	}

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t404_part2_whenEveryNestedReleaseSuppressesTheViolationStaysSuppressedWithTheLatestDate(ParentOrder order)
			throws Exception {
		assertPart2(Kind.VIOLATION, order);
	}

	// ---- T-405 ----

	@ParameterizedTest(name = "{0}, parents {1}")
	@MethodSource("suppressingStatesInBothOrders")
	void t405_part1_anUntriagedNestedReleaseKeepsTheProductWeaknessOpen(AnalysisState state, ParentOrder order)
			throws Exception {
		assertPart1(Kind.WEAKNESS, state, order);
	}

	@ParameterizedTest(name = "parents {0}")
	@EnumSource(ParentOrder.class)
	void t405_part2_whenEveryNestedReleaseSuppressesTheWeaknessStaysSuppressedWithTheLatestDate(ParentOrder order)
			throws Exception {
		assertPart2(Kind.WEAKNESS, order);
	}

	// ---- T-406 ----

	@ParameterizedTest(name = "{0}")
	@EnumSource(Kind.class)
	void t406_arm1_theProductsOwnExploitableWinsWhenASuppressingReleaseIsMergedFirst(Kind kind) throws Exception {
		TwoOf t = part1(kind, ParentOrder.B_A, AnalysisState.FALSE_POSITIVE);
		assertOpenRow(t.p(), t.f());

		analyse(t.org(), AnalysisScope.RELEASE, t.p(), t.f(), AnalysisState.EXPLOITABLE);

		assertProductOwnState(t, AnalysisState.EXPLOITABLE);
		rescan(t.p());
		assertProductOwnState(t, AnalysisState.EXPLOITABLE);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(Kind.class)
	void t406_arm2_theProductsOwnSuppressionWinsWhenASuppressingReleaseIsMergedFirst(Kind kind) throws Exception {
		TwoOf t = part1(kind, ParentOrder.B_A, AnalysisState.FALSE_POSITIVE);
		assertOpenRow(t.p(), t.f());

		analyse(t.org(), AnalysisScope.RELEASE, t.p(), t.f(), AnalysisState.FALSE_POSITIVE);

		assertProductOwnState(t, AnalysisState.FALSE_POSITIVE);
		rescan(t.p());
		assertProductOwnState(t, AnalysisState.FALSE_POSITIVE);
	}

	/** P's row takes its own analysis; the sources keep the nested releases' states (A none, B FALSE_POSITIVE). */
	private void assertProductOwnState(TwoOf t, AnalysisState rowState) {
		assertRowState(t.p(), t.f(), rowState);
		Row row = rowOf(t.p(), t.f());
		assertAll(
				() -> assertEquals(noState(), statesFor(row, t.a()), "P's source for A unchanged"),
				() -> assertEquals(Set.of(AnalysisState.FALSE_POSITIVE), statesFor(row, t.b()), "P's source for B unchanged"));
	}

	// ---- T-407 ----

	@ParameterizedTest(name = "{0}")
	@EnumSource(Kind.class)
	void t407_aLeafKeepsTodaysPathForItsViolationsAndWeaknesses(Kind kind) throws Exception {
		UUID org = org();
		Finding untouched = finding(kind);
		Finding analysed = finding(kind);
		UUID leaf = leafOf(org, untouched, analysed);
		assertLeafRow(leaf, untouched, null);
		assertLeafRow(leaf, analysed, null);
		assertEquals(2, countedOf(leaf, untouched), "sanity: both findings are counted");

		VulnAnalysisData analysis = analyse(org, AnalysisScope.RELEASE, leaf, analysed, AnalysisState.FALSE_POSITIVE);

		assertLeafRow(leaf, untouched, null);
		assertLeafRow(leaf, analysed, AnalysisState.FALSE_POSITIVE);
		assertEquals(1, countedOf(leaf, untouched), "only the untouched finding is counted");
		assertFalse(nonRescan(leaf), "a second non-rescan compute changes nothing");

		// Today's short-circuit for a row without voters (design 5.2, kept by point c): a leaf row that already
		// carries a state is returned before the lookup, so a later change of the analysis is not re-applied.
		update(analysis, AnalysisState.IN_TRIAGE);
		assertLeafRow(leaf, analysed, AnalysisState.FALSE_POSITIVE);
		assertEquals(1, countedOf(leaf, untouched), "the count is unchanged");
	}

	/** The leaf row is in {@code state} with no source added and no state written to a source. */
	private void assertLeafRow(UUID leaf, Finding f, AnalysisState state) {
		Row row = rowOf(leaf, f);
		assertAll(
				() -> assertEquals(state, row.state(), "the leaf row state"),
				() -> assertTrue(null == row.sources() || row.sources().isEmpty(), "no source: " + row.sources()));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(Kind.class)
	void t407_theFeatureSetDayListOfTheProductAgreesForTheTwins(Kind kind) throws Exception {
		TwoOf t = part1(kind, ParentOrder.A_B, AnalysisState.FALSE_POSITIVE);
		assertOpenRow(t.p(), t.f());

		String today = LocalDate.now(ZoneOffset.UTC).toString();
		ReleaseMetricsDto ofBranch = analyticsMetricsService.getFindingsPerDayForBranch(branchOf(t.p()), today)
				.orElseThrow();
		assertAll(
				() -> assertNull(rowIn(ofBranch, t.f()).state(), "the feature set's day list shows F open"),
				() -> assertEquals(1, countedIn(ofBranch, t.f()), "and counted"));
	}
}
