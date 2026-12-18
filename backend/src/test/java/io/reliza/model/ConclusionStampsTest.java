/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;

/**
 * FDAW-220 T-3: {@link ConclusionStamps#stampOf}, {@link ConclusionStamps#notReconfirmed} and
 * {@link ConclusionStamps#kindOf} over literal histories with fixed dates: every case of design 3.2, the derived run,
 * a cut-off, an entry outside the history, the stamping entry (F-2) and the position rule (F-3).
 */
class ConclusionStampsTest {

	private static final ZonedDateTime T0 = ZonedDateTime.of(2026, 11, 10, 9, 0, 0, 0, ZoneOffset.UTC);
	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID EVE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, null);
	private static final WhoUpdated BY_EVE = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, EVE, null);
	private static final String A = "Isolated device network.";
	private static final ResidualRiskAcceptability OK = ResidualRiskAcceptability.ACCEPTABLE;

	/** A legacy entry (no stamp) on day {@code day} written by {@code wu}. */
	private static VulnAnalysisData.AnalysisHistory e(AnalysisState state, ResidualRiskAcceptability acc,
			String rationale, PatchDisposition plan, int day, WhoUpdated wu) {
		VulnAnalysisData.AnalysisHistory h = new VulnAnalysisData.AnalysisHistory();
		h.setState(state);
		h.setResidualRiskAcceptability(acc);
		h.setResidualRiskRationale(rationale);
		h.setPatchDisposition(plan);
		h.setCreatedDate(T0.plusDays(day));
		h.setWhoUpdated(wu);
		return h;
	}

	private static VulnAnalysisData.AnalysisHistory exp(int day) {
		return e(AnalysisState.EXPLOITABLE, OK, A, null, day, BY_DANA);
	}

	private static VulnAnalysisData.AnalysisHistory na(int day) {
		return e(AnalysisState.NOT_AFFECTED, OK, A, null, day, BY_DANA);
	}

	/** {@code h} stamped by its own write. */
	private static VulnAnalysisData.AnalysisHistory stamped(VulnAnalysisData.AnalysisHistory h, ConcludedBy by) {
		h.setConcludedBy(by);
		h.setConcludedAt(ConclusionStamps.format(h.getCreatedDate()));
		return h;
	}

	/** {@code h} carrying {@code from}'s stamp. */
	private static VulnAnalysisData.AnalysisHistory carrying(VulnAnalysisData.AnalysisHistory h,
			VulnAnalysisData.AnalysisHistory from) {
		h.setConcludedBy(from.getConcludedBy());
		h.setConcludedAt(from.getConcludedAt());
		return h;
	}

	private static VulnAnalysisData.AnalysisHistory last(List<VulnAnalysisData.AnalysisHistory> h) {
		return h.get(h.size() - 1);
	}

	private static final ConcludedBy DANA_C = new ConcludedBy(DANA, "Dana Analyst");

	// ---------------------------------------------------------------- the cases of 3.2

	@Test
	void createdExploitableWithAConclusionIsNotFlagged() {
		List<VulnAnalysisData.AnalysisHistory> h = List.of(stamped(exp(0), DANA_C));
		assertFalse(ConclusionStamps.notReconfirmed(h, last(h)));
	}

	@Test
	void aRoundTripCarryingTheConclusionIsFlagged() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(na(1), first), carrying(exp(2), first));
		assertTrue(ConclusionStamps.notReconfirmed(h, last(h)));
		// the stamp of a carried entry is the stamping entry's, not the carrier's (F-2)
		ConclusionStamps.Stamp s = ConclusionStamps.stampOf(h, last(h)).orElseThrow();
		assertSame(first, s.source());
		assertFalse(s.derived());
		assertEquals(DANA_C, s.by());
	}

	@Test
	void aRoundTripSendingTheConclusionAgainIsNotFlagged() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory again = stamped(exp(2), new ConcludedBy(EVE, null));
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(na(1), first), again);
		assertFalse(ConclusionStamps.notReconfirmed(h, again));
		assertSame(again, ConclusionStamps.stampOf(h, again).orElseThrow().source());
	}

	@Test
	void aConclusionStatedForAnotherStateIsFlaggedWhenTheFindingBecomesExploitable() {
		VulnAnalysisData.AnalysisHistory first = stamped(na(0), DANA_C);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(exp(1), first));
		assertTrue(ConclusionStamps.notReconfirmed(h, last(h)));
	}

	@Test
	void aWithdrawnThenExploitableFindingHasNoStampAndIsNotFlagged() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory withdrawn = e(AnalysisState.EXPLOITABLE, null, null, null, 1, BY_EVE);
		withdrawn.setConclusionWithdrawal(new ConclusionWithdrawal("wrong scope", EVE, "Eve"));
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, withdrawn,
				e(AnalysisState.NOT_AFFECTED, null, null, null, 2, BY_EVE),
				e(AnalysisState.EXPLOITABLE, null, null, null, 3, BY_EVE));
		assertTrue(ConclusionStamps.stampOf(h, last(h)).isEmpty());
		assertFalse(ConclusionStamps.notReconfirmed(h, last(h)));
	}

	@Test
	void aLegacyRoundTripIsDerivedAndFlagged() {
		VulnAnalysisData.AnalysisHistory first = exp(0);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, e(AnalysisState.NOT_AFFECTED, OK, A, null, 1, BY_EVE),
				e(AnalysisState.EXPLOITABLE, OK, A, null, 2, BY_EVE));
		ConclusionStamps.Stamp s = ConclusionStamps.stampOf(h, last(h)).orElseThrow();
		assertTrue(s.derived());
		assertEquals(ConclusionStamps.format(T0), s.at());
		assertEquals(new ConcludedBy(DANA, null), s.by());
		assertSame(first, s.source());
		assertTrue(ConclusionStamps.notReconfirmed(h, last(h)));
	}

	// ---------------------------------------------------------------- the derived run

	@Test
	void theDerivedRunBreaksOnAChangedRationaleAndPlanNotOnState() {
		// a changed rationale breaks the run; blank and null are the same rationale; surrounding space is ignored
		List<VulnAnalysisData.AnalysisHistory> h = List.of(e(AnalysisState.EXPLOITABLE, OK, "Other.", null, 0, BY_DANA),
				e(AnalysisState.EXPLOITABLE, OK, A, null, 1, BY_EVE),
				e(AnalysisState.NOT_AFFECTED, OK, "  " + A + " ", null, 2, BY_DANA));
		assertEquals(ConclusionStamps.format(T0.plusDays(1)), ConclusionStamps.stampOf(h, last(h)).orElseThrow().at());
		List<VulnAnalysisData.AnalysisHistory> blank = List.of(e(AnalysisState.EXPLOITABLE, OK, null, null, 0, BY_DANA),
				e(AnalysisState.EXPLOITABLE, OK, "   ", null, 1, BY_EVE));
		assertEquals(ConclusionStamps.format(T0), ConclusionStamps.stampOf(blank, last(blank)).orElseThrow().at());
		// a changed effective plan breaks it; a Not acceptable conclusion reads out-of-cycle whatever is stored
		List<VulnAnalysisData.AnalysisHistory> plan = List.of(
				e(AnalysisState.EXPLOITABLE, OK, A, PatchDisposition.REGULAR_CYCLE, 0, BY_DANA),
				e(AnalysisState.EXPLOITABLE, OK, A, PatchDisposition.NOT_NEEDED, 1, BY_EVE));
		assertEquals(ConclusionStamps.format(T0.plusDays(1)),
				ConclusionStamps.stampOf(plan, last(plan)).orElseThrow().at());
		List<VulnAnalysisData.AnalysisHistory> forced = List.of(
				e(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE, A, null, 0, BY_DANA),
				e(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE, A, PatchDisposition.OUT_OF_CYCLE,
						1, BY_EVE));
		assertEquals(ConclusionStamps.format(T0), ConclusionStamps.stampOf(forced, last(forced)).orElseThrow().at());
	}

	@Test
	void anEntryAtACutOffIgnoresLaterEntries() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory atCutOff = carrying(exp(1), first);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, atCutOff, carrying(na(2), first),
				carrying(exp(3), first));
		assertFalse(ConclusionStamps.notReconfirmed(h, atCutOff));
		assertTrue(ConclusionStamps.notReconfirmed(h, last(h)));
		// a derived stamp at a cut-off: a later entry with the same value does not move it
		List<VulnAnalysisData.AnalysisHistory> legacy = List.of(exp(0), exp(1), e(AnalysisState.EXPLOITABLE, OK, "x",
				null, 2, BY_EVE));
		assertEquals(ConclusionStamps.format(T0), ConclusionStamps.stampOf(legacy, legacy.get(1)).orElseThrow().at());
	}

	@Test
	void aTransitionWithoutADateIsNeverFlagged() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory transition = carrying(exp(2), first);
		transition.setCreatedDate(null);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(na(1), first), transition);
		assertFalse(ConclusionStamps.notReconfirmed(h, transition));
	}

	@Test
	void aStampEqualToTheTransitionDateIsNotFlagged() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory transition = stamped(exp(2), DANA_C);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(na(1), first), transition);
		assertFalse(ConclusionStamps.notReconfirmed(h, transition));
	}

	// ---------------------------------------------------------------- round 2

	@Test
	void anEntryOutsideTheHistoryIsJudgedAlone() {
		VulnAnalysisData.AnalysisHistory outside = exp(5);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(stamped(exp(0), DANA_C), na(1));
		ConclusionStamps.Stamp s = ConclusionStamps.stampOf(h, outside).orElseThrow();
		assertTrue(s.derived());
		assertSame(outside, s.source());
		assertEquals(ConclusionStamps.format(T0.plusDays(5)), s.at());
		assertFalse(ConclusionStamps.notReconfirmed(h, outside));
		assertFalse(ConclusionStamps.notReconfirmed(null, outside));
	}

	@Test
	void theSourceIsTheStampingEntryTheRunsFirstOrNone() {
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(first, carrying(exp(1), first), carrying(exp(2), first));
		assertSame(first, ConclusionStamps.stampOf(h, last(h)).orElseThrow().source());
		VulnAnalysisData.AnalysisHistory legacyFirst = exp(0);
		List<VulnAnalysisData.AnalysisHistory> legacy = List.of(legacyFirst, exp(1), exp(2));
		assertSame(legacyFirst, ConclusionStamps.stampOf(legacy, last(legacy)).orElseThrow().source());
		VulnAnalysisData.AnalysisHistory foreign = exp(1);
		foreign.setConcludedBy(DANA_C);
		foreign.setConcludedAt("2020-01-01T00:00:00.000000Z");
		List<VulnAnalysisData.AnalysisHistory> none = List.of(exp(0), foreign);
		assertNull(ConclusionStamps.stampOf(none, foreign).orElseThrow().source());
	}

	@Test
	void theConcluderKindFollowsTheStampingWrite() {
		VulnAnalysisData.AnalysisHistory src = exp(0);
		assertEquals(ConcluderKind.USER, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(DANA_C, "x", false, src)));
		src.setWhoUpdated(WhoUpdated.getApiWhoUpdated(UUID.randomUUID(), null));
		assertEquals(ConcluderKind.API_KEY, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(null, "x", false, src)));
		src.setWhoUpdated(null);
		assertEquals(ConcluderKind.AUTOMATED, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(null, "x", false, src)));
		src.setWhoUpdated(WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, null, null));
		assertEquals(ConcluderKind.UNKNOWN, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(null, "x", false, src)));
		src.setWhoUpdated(WhoUpdated.getAutoWhoUpdated());
		assertEquals(ConcluderKind.AUTOMATED, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(null, "x", false, src)));
		assertEquals(ConcluderKind.UNKNOWN, ConclusionStamps.kindOf(new ConclusionStamps.Stamp(null, "x", false, null)));
	}

	// ---------------------------------------------------------------- round 3 (F-3): positions, not times

	@Test
	void theRuleComparesPositions() {
		// the transition entry itself is the stamping entry: confirmed
		VulnAnalysisData.AnalysisHistory first = stamped(exp(0), DANA_C);
		VulnAnalysisData.AnalysisHistory transition = stamped(exp(2), DANA_C);
		assertFalse(ConclusionStamps.notReconfirmed(List.of(first, carrying(na(1), first), transition), transition));
		// the stamping entry is before the transition: flagged
		VulnAnalysisData.AnalysisHistory carried = carrying(exp(2), first);
		assertTrue(ConclusionStamps.notReconfirmed(List.of(first, carrying(na(1), first), carried), carried));
		// the read-back case of F-3: the transition's date is one nanosecond after the stamp, but it is the source
		VulnAnalysisData.AnalysisHistory late = exp(2);
		late.setConcludedBy(DANA_C);
		late.setConcludedAt(ConclusionStamps.format(late.getCreatedDate()));
		late.setCreatedDate(late.getCreatedDate().plusNanos(1));
		List<VulnAnalysisData.AnalysisHistory> h = new ArrayList<>(List.of(first, carrying(na(1), first), late));
		assertSame(late, ConclusionStamps.stampOf(h, late).orElseThrow().source());
		assertFalse(ConclusionStamps.notReconfirmed(h, late));
	}

	@Test
	void aStampWithoutAStampingEntryFallsBackToTime() {
		VulnAnalysisData.AnalysisHistory na = na(1);
		VulnAnalysisData.AnalysisHistory before = exp(2);
		before.setConcludedBy(DANA_C);
		before.setConcludedAt("2026-11-10T12:00:00.000000Z");
		List<VulnAnalysisData.AnalysisHistory> h = List.of(na, before);
		assertNull(ConclusionStamps.stampOf(h, before).orElseThrow().source());
		assertTrue(ConclusionStamps.notReconfirmed(h, before));
		VulnAnalysisData.AnalysisHistory equal = exp(2);
		equal.setConcludedBy(DANA_C);
		// the transition's own instant written another way (a hand-edited record): no entry matches the text, and the
		// time is equal, so it is not before the transition
		equal.setConcludedAt("2026-11-12T09:00:00Z");
		List<VulnAnalysisData.AnalysisHistory> h2 = List.of(na, equal);
		assertNull(ConclusionStamps.stampOf(h2, equal).orElseThrow().source());
		assertFalse(ConclusionStamps.notReconfirmed(h2, equal));
	}
}
