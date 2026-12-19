/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisState;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.service.RollupAnalysisState.Outcome;

/**
 * TPF-221 mutation round: the edges of {@link RollupAnalysisState#ofVoters} that the table and the vote tests of
 * {@link RollupAnalysisStateTest} leave to a second layer: the order in which an own artifact source meets the
 * stamped ones, the sources of other releases and of own artifacts in the date, a null element, a date that
 * compares equal as an instant, and each guard asked on its own with a failure by assertion and not by exception.
 */
class RollupAnalysisStateEdgesTest {

	private static final AnalysisState EX = AnalysisState.EXPLOITABLE;
	private static final AnalysisState IT = AnalysisState.IN_TRIAGE;
	private static final AnalysisState RE = AnalysisState.RESOLVED;
	private static final AnalysisState NA = AnalysisState.NOT_AFFECTED;
	private static final AnalysisState FP = AnalysisState.FALSE_POSITIVE;

	private static final ZonedDateTime D1 = ZonedDateTime.of(2026, 11, 1, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D2 = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
	private static final ZonedDateTime D3 = ZonedDateTime.of(2026, 11, 3, 10, 0, 0, 0, ZoneOffset.UTC);

	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();
	private static final UUID OUTSIDE = UUID.randomUUID();

	private static FindingSourceDto stamped(UUID release, AnalysisState state, ZonedDateTime date) {
		return new FindingSourceDto(null, release, null, state, date, null);
	}

	/** An artifact of the release being computed: no release on the source. */
	private static FindingSourceDto own(AnalysisState stateField, ZonedDateTime date) {
		return new FindingSourceDto(UUID.randomUUID(), null, null, stateField, date, null);
	}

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

	private static Outcome of(Set<FindingSourceDto> sources, Set<UUID> voters) {
		return RollupAnalysisState.ofVoters(sources, voters).orElseThrow();
	}

	// ---- an own artifact source meets the stamped ones in every order ----

	@Test
	void anOwnArtifactSourceVotesUntriagedWhereverItSitsAmongStampedSuppressingVoters() {
		List<Set<FindingSourceDto>> orders = everyOrder(List.of(stamped(A, FP, D1), stamped(B, NA, D2), own(FP, D3)));
		assertEquals(6, orders.size());
		for (Set<FindingSourceDto> s : orders) {
			assertEquals(new Outcome(null, null), of(s, Set.of(A, B)), s.toString());
		}
	}

	@Test
	void anOwnArtifactSourceDoesNotOutrankARaisingStampedVoterInAnyOrder() {
		List<Set<FindingSourceDto>> orders = everyOrder(List.of(stamped(A, IT, D1), stamped(B, FP, D2), own(RE, D3)));
		for (Set<FindingSourceDto> s : orders) {
			assertEquals(new Outcome(IT, D1), of(s, Set.of(A, B)), s.toString());
		}
	}

	@Test
	void twoOwnArtifactSourcesAndOneStampedSuppressingVoterStayUntriagedInAnyOrder() {
		List<Set<FindingSourceDto>> orders = everyOrder(List.of(own(null, null), own(FP, D3), stamped(A, RE, D1)));
		for (Set<FindingSourceDto> s : orders) {
			assertEquals(new Outcome(null, null), of(s, Set.of(A)), s.toString());
		}
	}

	// ---- the date reads only the stamped voters of the set ----

	@Test
	void theDateIgnoresAnOwnArtifactSourceAndASourceOfAnotherReleaseWithTheSameState() {
		List<Set<FindingSourceDto>> orders = everyOrder(
				List.of(stamped(A, IT, D1), own(IT, D3), stamped(OUTSIDE, IT, D3)));
		assertEquals(6, orders.size());
		for (Set<FindingSourceDto> s : orders) {
			assertEquals(new Outcome(IT, D1), of(s, Set.of(A)), s.toString());
		}
	}

	@Test
	void theDateIgnoresASourceOfAnotherReleaseThatIsLaterAndHasTheSameSuppressingState() {
		for (Set<FindingSourceDto> s : everyOrder(List.of(stamped(A, FP, D1), stamped(OUTSIDE, FP, D3)))) {
			assertEquals(new Outcome(FP, D1), of(s, Set.of(A)), s.toString());
		}
	}

	@Test
	void theDateIsOfTheWinningStateAndNotOfALaterVoterOfAnotherState() {
		for (Set<FindingSourceDto> s : everyOrder(List.of(stamped(A, NA, D1), stamped(B, FP, D3)))) {
			assertEquals(new Outcome(NA, D1), of(s, Set.of(A, B)), s.toString());
		}
	}

	@Test
	void ofTwoDatesThatAreTheSameInstantTheOneThatComparesGreaterWinsInEveryOrder() {
		ZonedDateTime utc = ZonedDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
		ZonedDateTime plusOne = ZonedDateTime.of(2026, 11, 2, 11, 0, 0, 0, ZoneOffset.ofHours(1));
		assertTrue(utc.toInstant().equals(plusOne.toInstant()), "sanity: the same instant");
		assertTrue(plusOne.compareTo(utc) > 0, "sanity: the second compares greater");
		for (Set<FindingSourceDto> s : everyOrder(List.of(stamped(A, FP, utc), stamped(B, FP, plusOne)))) {
			assertEquals(new Outcome(FP, plusOne), of(s, Set.of(A, B)), s.toString());
		}
	}

	// ---- a failure by assertion, not by exception ----

	@Test
	void aSingleDatedVoterGivesItsDateWithoutAnException() {
		Optional<Outcome> o = assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(
				new LinkedHashSet<>(List.of(stamped(A, FP, D2))), Set.of(A)));
		assertEquals(Optional.of(new Outcome(FP, D2)), o);
	}

	@Test
	void aDatelessVoterAfterADatedOneOfTheSameStateIsSkippedWithoutAnException() {
		Optional<Outcome> o = assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(
				new LinkedHashSet<>(List.of(stamped(B, FP, D1), stamped(A, FP, null))), Set.of(A, B)));
		assertEquals(Optional.of(new Outcome(FP, D1)), o);
	}

	@Test
	void aNullSourcesSetAndANullVoterSetAnswerEmptyWithoutAnException() {
		Set<FindingSourceDto> one = new LinkedHashSet<>(List.of(stamped(A, FP, D1)));
		assertAll(
				() -> assertEquals(Optional.empty(), assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(null, Set.of(A))),
						"null sources"),
				() -> assertEquals(Optional.empty(), assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(one, null)),
						"null voters"),
				() -> assertEquals(Optional.empty(),
						assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(Set.of(), Set.of(A))), "empty sources"),
				() -> assertEquals(Optional.empty(),
						assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(one, Set.of())), "empty voters"));
	}

	@Test
	void aNullElementAmongTheSourcesIsSkippedInTheVoteAndInTheDate() {
		for (Set<FindingSourceDto> s : nullAmong(stamped(A, FP, D1), stamped(B, FP, D2))) {
			assertEquals(new Outcome(FP, D2), assertDoesNotThrow(() -> of(s, Set.of(A, B))), s.toString());
		}
		for (Set<FindingSourceDto> s : nullAmong(stamped(A, FP, D1), own(FP, D3))) {
			assertEquals(new Outcome(null, null), assertDoesNotThrow(() -> of(s, Set.of(A))), s.toString());
		}
	}

	/** The two sources with a null element before, between and after them (insertion order kept). */
	private static List<Set<FindingSourceDto>> nullAmong(FindingSourceDto x, FindingSourceDto y) {
		List<Set<FindingSourceDto>> out = new ArrayList<>();
		for (int pos = 0; pos < 3; pos++) {
			List<FindingSourceDto> l = new ArrayList<>(List.of(x, y));
			l.add(pos, null);
			out.add(new LinkedHashSet<>(l));
		}
		return out;
	}

	@Test
	void aNullElementAloneAmongSourcesIsEmptyWithoutAnException() {
		Set<FindingSourceDto> s = new LinkedHashSet<>();
		s.add(null);
		assertEquals(Optional.empty(), assertDoesNotThrow(() -> RollupAnalysisState.ofVoters(s, Set.of(A))));
	}

	@Test
	void aRaisingWinnerTakesTheLatestDateOfItsOwnState() {
		// EXPLOITABLE beats IN_TRIAGE and keeps its own date; two IN_TRIAGE voters give the later date.
		assertAll(
				() -> assertEquals(new Outcome(EX, D2), of(new LinkedHashSet<>(List.of(stamped(A, EX, D2),
						stamped(B, IT, D3))), Set.of(A, B))),
				() -> assertEquals(new Outcome(IT, D3), of(new LinkedHashSet<>(List.of(stamped(A, IT, D1),
						stamped(B, IT, D3))), Set.of(A, B))));
	}
}
