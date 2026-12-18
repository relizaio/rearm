/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.service.RollupAnalysisState.Outcome;

/**
 * TPF-209 design rows T-391 (every pair of states, the table of section 3.2) and T-392 (who votes, and the
 * date of a row with voters): plain unit tests of {@link RollupAnalysisState}.
 */
class RollupAnalysisStateTest {

	private static final AnalysisState EX = AnalysisState.EXPLOITABLE;
	private static final AnalysisState IT = AnalysisState.IN_TRIAGE;
	/** Untriaged. */
	private static final AnalysisState UN = null;
	private static final AnalysisState RE = AnalysisState.RESOLVED;
	private static final AnalysisState NA = AnalysisState.NOT_AFFECTED;
	private static final AnalysisState FP = AnalysisState.FALSE_POSITIVE;

	/** Row and column order of the table. */
	private static final AnalysisState[] ORDER = { EX, IT, UN, RE, NA, FP };

	/** The table of design section 3.2, typed out (not computed from rank). */
	private static final AnalysisState[][] TABLE = {
			/* EX */ { EX, EX, EX, EX, EX, EX },
			/* IT */ { EX, IT, IT, IT, IT, IT },
			/* UN */ { EX, IT, UN, UN, UN, UN },
			/* RE */ { EX, IT, UN, RE, RE, RE },
			/* NA */ { EX, IT, UN, RE, NA, NA },
			/* FP */ { EX, IT, UN, RE, NA, FP },
	};

	private static final ZonedDateTime D1 = ZonedDateTime.of(2026, 11, 1, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D2 = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D3 = ZonedDateTime.of(2026, 11, 3, 10, 0, 0, 0, ZoneOffset.UTC);

	// ---- T-391 ----

	static Stream<Arguments> everyOrderedPair() {
		List<Arguments> out = new ArrayList<>();
		for (int i = 0; i < ORDER.length; i++) {
			for (int j = 0; j < ORDER.length; j++) {
				out.add(Arguments.of(ORDER[i], ORDER[j], TABLE[i][j]));
			}
		}
		return out.stream();
	}

	@ParameterizedTest(name = "{0} vs {1} -> {2}")
	@MethodSource("everyOrderedPair")
	void t391_higherFollowsTheTableForEveryPair(AnalysisState a, AnalysisState b, AnalysisState expected) {
		assertAll(
				() -> assertEquals(expected, RollupAnalysisState.higher(a, b), "higher(a, b)"),
				() -> assertEquals(RollupAnalysisState.higher(a, b), RollupAnalysisState.higher(b, a), "symmetric"));
	}

	@Test
	void t391_theTableHasThirtySixCellsAndIsSymmetric() {
		assertEquals(36, everyOrderedPair().count());
		for (int i = 0; i < ORDER.length; i++) {
			for (int j = 0; j < ORDER.length; j++) {
				assertEquals(TABLE[i][j], TABLE[j][i], "the typed table is symmetric at " + i + "," + j);
			}
		}
	}

	// ---- T-392 ----

	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID C = UUID.randomUUID();
	private static final UUID OUTSIDE = UUID.randomUUID();

	private static FindingSourceDto stamped(UUID release, AnalysisState state, ZonedDateTime date) {
		return new FindingSourceDto(null, release, null, state, date, null);
	}

	/** An artifact of the release being computed: no release on the source. */
	private static FindingSourceDto own(AnalysisState stateField) {
		return new FindingSourceDto(UUID.randomUUID(), null, null, stateField, null == stateField ? null : D3, null);
	}

	private static Set<FindingSourceDto> sources(FindingSourceDto... s) {
		return new LinkedHashSet<>(List.of(s));
	}

	@Test
	void t392a_emptyWithoutAVoterSourceOrWithoutInput() {
		Set<UUID> voters = Set.of(A, B);
		assertAll(
				() -> assertTrue(RollupAnalysisState.ofVoters(sources(stamped(OUTSIDE, FP, D1)), voters).isEmpty(),
						"no source names a voter release"),
				() -> assertTrue(RollupAnalysisState.ofVoters(null, voters).isEmpty(), "null sources"),
				() -> assertTrue(RollupAnalysisState.ofVoters(Set.of(), voters).isEmpty(), "empty sources"),
				() -> assertTrue(RollupAnalysisState.ofVoters(sources(stamped(A, FP, D1)), null).isEmpty(), "null set"),
				() -> assertTrue(RollupAnalysisState.ofVoters(sources(stamped(A, FP, D1)), Set.of()).isEmpty(),
						"empty set"));
	}

	@ParameterizedTest
	@EnumSource(AnalysisState.class)
	void t392b_oneStampedVoterGivesItsState(AnalysisState state) {
		Optional<Outcome> o = RollupAnalysisState.ofVoters(sources(stamped(A, state, D1)), Set.of(A));
		assertEquals(Optional.of(new Outcome(state, D1)), o);
	}

	@Test
	void t392b_oneUntriagedStampedVoter() {
		assertEquals(Optional.of(new Outcome(null, null)),
				RollupAnalysisState.ofVoters(sources(stamped(A, null, null)), Set.of(A)));
	}

	@Test
	void t392c_aSourceOfAReleaseOutsideTheSetHasNoVote() {
		Optional<Outcome> o = RollupAnalysisState.ofVoters(sources(stamped(A, FP, D1), stamped(OUTSIDE, null, null)),
				Set.of(A));
		assertEquals(Optional.of(new Outcome(FP, D1)), o);
	}

	@Test
	void t392d_anOwnArtifactSourceVotesUntriagedWhateverItsField() {
		Optional<Outcome> o = RollupAnalysisState.ofVoters(sources(stamped(A, FP, D1), own(FP)), Set.of(A));
		assertEquals(Optional.of(new Outcome(null, null)), o);
	}

	@Test
	void t392e_onlyOwnArtifactSourcesIsEmpty() {
		assertAll(
				() -> assertTrue(RollupAnalysisState.ofVoters(sources(own(null), own(FP)), Set.of(A)).isEmpty()),
				() -> assertTrue(RollupAnalysisState.ofVoters(sources(own(EX)), Set.of(A)).isEmpty()));
	}

	/** Every permutation of the list, as LinkedHashSets in that insertion order. */
	private static List<Set<FindingSourceDto>> everyOrder(List<FindingSourceDto> in) {
		List<Set<FindingSourceDto>> out = new ArrayList<>();
		permute(new ArrayList<>(in), 0, out);
		return out;
	}

	private static void permute(List<FindingSourceDto> l, int k, List<Set<FindingSourceDto>> out) {
		if (k == l.size()) {
			out.add(new LinkedHashSet<>(l));
			return;
		}
		for (int i = k; i < l.size(); i++) {
			Collections.swap(l, k, i);
			permute(l, k + 1, out);
			Collections.swap(l, k, i);
		}
	}

	static Stream<Arguments> threeVoters() {
		return Stream.of(
				Arguments.of(null, FP, NA, null),
				Arguments.of(FP, null, IT, IT),
				Arguments.of(RE, NA, FP, RE),
				Arguments.of(EX, null, FP, EX),
				Arguments.of(FP, FP, NA, NA),
				Arguments.of(null, null, FP, null));
	}

	@ParameterizedTest(name = "{0}, {1}, {2} -> {3}")
	@MethodSource("threeVoters")
	void t392f_theSameResultInEveryOrder(AnalysisState a, AnalysisState b, AnalysisState c, AnalysisState expected) {
		List<FindingSourceDto> l = List.of(stamped(A, a, null == a ? null : D1), stamped(B, b, null == b ? null : D2),
				stamped(C, c, null == c ? null : D3));
		List<Set<FindingSourceDto>> orders = everyOrder(l);
		assertEquals(6, orders.size());
		for (Set<FindingSourceDto> s : orders) {
			assertEquals(expected, RollupAnalysisState.ofVoters(s, Set.of(A, B, C)).orElseThrow().state(), s.toString());
		}
	}

	@Test
	void t392g_theDateIsTheLatestAmongTheWinnersInEveryOrderAndSetType() {
		List<FindingSourceDto> l = List.of(stamped(A, NA, D1), stamped(B, NA, D2), stamped(C, FP, D3));
		List<Set<FindingSourceDto>> sets = everyOrder(l);
		assertEquals(6, sets.size());
		sets.add(new HashSet<>(l));
		for (Set<FindingSourceDto> s : sets) {
			Outcome o = RollupAnalysisState.ofVoters(s, Set.of(A, B, C)).orElseThrow();
			assertEquals(new Outcome(NA, D2), o, s.getClass().getSimpleName() + " " + s);
		}
	}

	@Test
	void t392h_aVoterWithoutADateIsIgnored() {
		assertAll(
				() -> assertEquals(new Outcome(FP, D1), RollupAnalysisState.ofVoters(
						sources(stamped(A, FP, null), stamped(B, FP, D1)), Set.of(A, B)).orElseThrow()),
				() -> assertEquals(new Outcome(FP, D1), RollupAnalysisState.ofVoters(
						sources(stamped(B, FP, D1), stamped(A, FP, null)), Set.of(A, B)).orElseThrow()),
				() -> assertEquals(new Outcome(FP, null), RollupAnalysisState.ofVoters(
						sources(stamped(A, FP, null), stamped(B, FP, null)), Set.of(A, B)).orElseThrow()));
	}

	@Test
	void t392_theDateIsNullWheneverTheResultIsUntriaged() {
		Outcome o = RollupAnalysisState.ofVoters(sources(stamped(A, FP, D1), stamped(B, null, D2)), Set.of(A, B))
				.orElseThrow();
		assertNull(o.state());
		assertNull(o.date(), "a dated untriaged voter gives no date either");
	}
}
