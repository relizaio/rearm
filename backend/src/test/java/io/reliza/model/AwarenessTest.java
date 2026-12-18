/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.ProgrammaticType;

/**
 * FDAW-226 T-1: the pure rules of {@link Awareness}: the earliest candidate and its tie order, when a write computes
 * the default, the person's date and reason, the awareness of a history as read (stored, derived, first seen, later
 * than first seen) and the entry a document prints for an awareness change.
 */
class AwarenessTest {

	private static final UUID DANA = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final WhoUpdated BY_DANA = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, DANA, "10.0.0.1");
	private static final AwarenessEdit EDIT = new AwarenessEdit(DANA, "Dana Analyst");

	private static Instant at(String iso) {
		return Instant.parse(iso);
	}

	private static Awareness.Candidate c(String iso, AwarenessSource s) {
		return new Awareness.Candidate(at(iso), s);
	}

	private static VulnAnalysisData.AnalysisHistory entry(AnalysisState state, String iso) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(state, null, null, null, BY_DANA);
		e.setCreatedDate(ZonedDateTime.parse(iso));
		return e;
	}

	private static VulnAnalysisData.AnalysisHistory stored(AnalysisState state, String iso, String awarenessAt,
			AwarenessSource source, String reason, AwarenessEdit edit) {
		VulnAnalysisData.AnalysisHistory e = entry(state, iso);
		e.setAwarenessAt(awarenessAt);
		e.setAwarenessSource(source);
		e.setAwarenessReason(reason);
		e.setAwarenessEdit(edit);
		return e;
	}

	private static VulnAnalysisData record(AnalysisState first) {
		return VulnAnalysisData.createVulnAnalysisData(UUID.randomUUID(), "pkg:npm/vite@5.4.8", null,
				LocationType.PURL, "CVE-2025-31125", List.of(), FindingType.VULNERABILITY, AnalysisScope.RELEASE,
				UUID.randomUUID(), null, null, null, first, null, "Reachable.", List.of(AnalysisResponse.UPDATE), null,
				null, BY_DANA);
	}

	private static void state(VulnAnalysisData vad, AnalysisState s) {
		vad.addAnalysisHistoryEntry(s, null, "Reachable.", null, List.of(AnalysisResponse.UPDATE), null, null, BY_DANA);
	}

	// (a)

	@Test
	void theEarliestCandidateWins() {
		List<Awareness.Candidate> list = new ArrayList<>(List.of(
				c("2026-11-01T00:00:00Z", AwarenessSource.FIRST_ATTRIBUTED),
				c("2026-10-15T08:30:00Z", AwarenessSource.SUPPLIER_VEX_RECEIVED),
				c("2026-11-20T09:00:00Z", AwarenessSource.FIRST_RECORDED)));
		Awareness.Value v = Awareness.earliest(list).orElseThrow();
		assertEquals(AwarenessSource.SUPPLIER_VEX_RECEIVED, v.source());
		assertEquals("2026-10-15T08:30:00.000000Z", v.at());
		assertNull(v.reason());
		list.add(c("2026-10-01T00:00:00Z", AwarenessSource.OWN_VEX_RECEIVED));
		v = Awareness.earliest(list).orElseThrow();
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, v.source());
		assertEquals("2026-10-01T00:00:00.000000Z", v.at());
	}

	@Test
	void equalInstantsGoToTheLowerSource() {
		String same = "2026-10-01T12:00:00.123456Z";
		List<Awareness.Candidate> all = List.of(c(same, AwarenessSource.FIRST_RECORDED),
				c(same, AwarenessSource.OWN_VEX_RECEIVED), c(same, AwarenessSource.SUPPLIER_VEX_RECEIVED),
				c(same, AwarenessSource.FIRST_ATTRIBUTED));
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, Awareness.earliest(all).orElseThrow().source());
		assertEquals(AwarenessSource.SUPPLIER_VEX_RECEIVED, Awareness.earliest(all.subList(0, 3)).orElseThrow().source());
		assertEquals(AwarenessSource.OWN_VEX_RECEIVED, Awareness.earliest(all.subList(0, 2)).orElseThrow().source());
		assertEquals(AwarenessSource.FIRST_RECORDED, Awareness.earliest(all.subList(0, 1)).orElseThrow().source());
		assertEquals(same, Awareness.earliest(all).orElseThrow().at());
		assertTrue(Awareness.earliest(List.of()).isEmpty());
	}

	@Test
	void theOrgValueWinsOnlyWhenStrictlyEarlier() {
		List<Awareness.Candidate> device = List.of(c("2026-10-01T00:00:00Z", AwarenessSource.FIRST_ATTRIBUTED),
				c("2026-11-20T00:00:00Z", AwarenessSource.FIRST_RECORDED));
		Awareness.Value equal = new Awareness.Value("2026-10-01T00:00:00.000000Z", AwarenessSource.MANUAL, "minutes");
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, Awareness.earliest(device, equal).orElseThrow().source());
		Awareness.Value earlier = new Awareness.Value("2026-08-01T00:00:00.000000Z", AwarenessSource.MANUAL,
				"board minutes");
		assertEquals(earlier, Awareness.earliest(device, earlier).orElseThrow());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, Awareness.earliest(device, null).orElseThrow().source());
	}

	@Test
	void theValueHasSixFractionDigitsAndZ() {
		Awareness.Value v = Awareness.earliest(List.of(new Awareness.Candidate(
				Instant.ofEpochSecond(1793577600L, 5_000L), AwarenessSource.FIRST_RECORDED))).orElseThrow();
		assertTrue(v.at().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z"), v.at());
		assertEquals(Instant.ofEpochSecond(1793577600L, 5_000L), Instant.parse(v.at()));
	}

	// (b)

	@Test
	void aWriteComputesOnlyOnFirstExploitable() {
		assertTrue(Awareness.computesDefault(record(AnalysisState.EXPLOITABLE)));
		VulnAnalysisData triage = record(AnalysisState.IN_TRIAGE);
		assertFalse(Awareness.computesDefault(triage));
		state(triage, AnalysisState.EXPLOITABLE);
		assertTrue(Awareness.computesDefault(triage));

		VulnAnalysisData back = record(AnalysisState.EXPLOITABLE);
		back.recordAwareness(new Awareness.Value("2026-10-01T00:00:00.000000Z", AwarenessSource.FIRST_RECORDED, null),
				null);
		state(back, AnalysisState.NOT_AFFECTED);
		state(back, AnalysisState.EXPLOITABLE);
		assertFalse(Awareness.computesDefault(back));

		VulnAnalysisData legacy = record(AnalysisState.EXPLOITABLE);
		state(legacy, AnalysisState.NOT_AFFECTED);
		state(legacy, AnalysisState.EXPLOITABLE);
		assertFalse(Awareness.computesDefault(legacy), "legacy: an earlier EXPLOITABLE entry and no stored value");

		VulnAnalysisData notAffected = record(AnalysisState.IN_TRIAGE);
		state(notAffected, AnalysisState.NOT_AFFECTED);
		assertFalse(Awareness.computesDefault(notAffected));
	}

	// (c)

	@Test
	void theDateIsAStrictCalendarDateNotAfterToday() {
		LocalDate today = LocalDate.parse("2026-12-03");
		assertEquals(today, Awareness.validatedDate("2026-12-03", today));
		assertEquals(LocalDate.parse("2026-08-01"), Awareness.validatedDate("2026-08-01", today));
		assertEquals(Awareness.DATE_IN_FUTURE,
				assertThrows(IllegalArgumentException.class, () -> Awareness.validatedDate("2026-12-04", today))
						.getMessage());
		for (String bad : new String[] {"2026-02-30", "2026-1-5", "03/12/2026", "", "+2026-12-0", "2026-12-03T00:00"}) {
			assertEquals(Awareness.DATE_FORMAT,
					assertThrows(IllegalArgumentException.class, () -> Awareness.validatedDate(bad, today)).getMessage(),
					bad);
		}
		assertEquals(Awareness.DATE_FORMAT,
				assertThrows(IllegalArgumentException.class, () -> Awareness.validatedDate(null, today)).getMessage());
		assertEquals("2026-11-20T00:00:00.000000Z", Awareness.startOfDay(LocalDate.parse("2026-11-20")));
	}

	// (d)

	@Test
	void theReasonIsOneBoundedLine() {
		assertEquals("Supplier email", Awareness.validatedReason("  Supplier email \t"));
		assertEquals(Awareness.REASON_REQUIRED,
				assertThrows(IllegalArgumentException.class, () -> Awareness.validatedReason(null)).getMessage());
		assertEquals(Awareness.REASON_REQUIRED,
				assertThrows(IllegalArgumentException.class, () -> Awareness.validatedReason("  \n ")).getMessage());
		assertEquals(512, Awareness.validatedReason("x".repeat(512)).length());
		String tooLong = "y".repeat(513);
		String rlo = "abc\u202Edef";
		for (String bad : new String[] {tooLong, "first line\nsecond line", rlo}) {
			IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
					() -> Awareness.validatedReason(bad));
			assertFalse(e.getMessage().contains(bad), "the message never holds the value");
			assertTrue(e.getMessage().startsWith("awareness reason"), e.getMessage());
		}
		IllegalArgumentException cred = assertThrows(IllegalArgumentException.class,
				() -> Awareness.validatedReason("see https://u:p@host/x"));
		assertEquals(Awareness.REASON_URL_CREDENTIAL, cred.getMessage());
	}

	// (e)

	@Test
	void ofReadsTheStoredValue() {
		String computed = "2026-10-01T00:00:00.000000Z";
		List<VulnAnalysisData.AnalysisHistory> h = List.of(
				stored(AnalysisState.EXPLOITABLE, "2026-11-20T09:00:00Z", computed, AwarenessSource.FIRST_ATTRIBUTED,
						null, null));
		Awareness.View v = Awareness.of(h).orElseThrow();
		assertFalse(v.derived());
		assertEquals(new Awareness.Value(computed, AwarenessSource.FIRST_ATTRIBUTED, null), v.current());
		assertEquals(v.current(), v.firstSeen());
		assertFalse(v.laterThanFirstSeen());
	}

	@Test
	void aLegacyRecordIsDerivedFromItsFirstExploitableEntry() {
		List<VulnAnalysisData.AnalysisHistory> h = List.of(entry(AnalysisState.IN_TRIAGE, "2026-09-01T10:00:00Z"),
				entry(AnalysisState.EXPLOITABLE, "2026-09-05T11:12:13.456789Z"),
				entry(AnalysisState.NOT_AFFECTED, "2026-09-10T00:00:00Z"),
				entry(AnalysisState.EXPLOITABLE, "2026-09-20T00:00:00Z"));
		Awareness.View v = Awareness.of(h).orElseThrow();
		assertTrue(v.derived());
		assertEquals(new Awareness.Value("2026-09-05T11:12:13.456789Z", AwarenessSource.LEGACY_ESTIMATED, null),
				v.current());
		assertEquals(v.current(), v.firstSeen());
		assertFalse(v.laterThanFirstSeen());
	}

	@Test
	void neverExploitableHasNoAwareness() {
		assertTrue(Awareness.of(List.of(entry(AnalysisState.IN_TRIAGE, "2026-09-01T10:00:00Z"),
				entry(AnalysisState.NOT_AFFECTED, "2026-09-02T10:00:00Z"))).isEmpty());
		assertTrue(Awareness.of(List.of()).isEmpty());
		assertTrue(Awareness.of(null).isEmpty());
	}

	@Test
	void firstSeenAfterAManualChangeIsTheComputedValue() {
		String computed = "2026-10-01T00:00:00.000000Z";
		List<VulnAnalysisData.AnalysisHistory> h = List.of(
				stored(AnalysisState.EXPLOITABLE, "2026-11-20T09:00:00Z", computed, AwarenessSource.FIRST_ATTRIBUTED,
						null, null),
				stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z", "2026-08-01T00:00:00.000000Z",
						AwarenessSource.MANUAL, "Supplier email", EDIT));
		Awareness.View v = Awareness.of(h).orElseThrow();
		assertEquals(AwarenessSource.MANUAL, v.current().source());
		assertEquals("Supplier email", v.current().reason());
		assertEquals(computed, v.firstSeen().at());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, v.firstSeen().source());
		assertFalse(v.laterThanFirstSeen());
	}

	@Test
	void aManualChangeOnALegacyRecordKeepsTheDerivedFirstSeen() {
		List<VulnAnalysisData.AnalysisHistory> h = List.of(entry(AnalysisState.EXPLOITABLE, "2026-09-05T00:00:00Z"),
				stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z", "2026-09-20T00:00:00.000000Z",
						AwarenessSource.MANUAL, "Later", EDIT));
		Awareness.View v = Awareness.of(h).orElseThrow();
		assertFalse(v.derived());
		assertEquals(AwarenessSource.LEGACY_ESTIMATED, v.firstSeen().source());
		assertEquals("2026-09-05T00:00:00.000000Z", v.firstSeen().at());
		assertTrue(v.laterThanFirstSeen());
	}

	@Test
	void laterThanFirstSeenComparesUtcDates() {
		String computed = "2026-10-01T00:00:00.000000Z";
		List<VulnAnalysisData.AnalysisHistory> sameDay = List.of(
				stored(AnalysisState.EXPLOITABLE, "2026-11-20T09:00:00Z", computed, AwarenessSource.FIRST_ATTRIBUTED,
						null, null),
				stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z", "2026-10-01T23:59:59.999999Z",
						AwarenessSource.MANUAL, "same day", EDIT));
		assertFalse(Awareness.of(sameDay).orElseThrow().laterThanFirstSeen());
		List<VulnAnalysisData.AnalysisHistory> nextDay = List.of(sameDay.get(0),
				stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z", "2026-10-02T00:00:00.000000Z",
						AwarenessSource.MANUAL, "next day", EDIT));
		assertTrue(Awareness.of(nextDay).orElseThrow().laterThanFirstSeen());
	}

	/** Round 2, F-3: a value a confirm copied (awarenessEdit null) is first seen, whatever its source. */
	@Test
	void aCopiedValueIsFirstSeenWhateverItsSource() {
		for (AwarenessSource copied : new AwarenessSource[] {AwarenessSource.MANUAL,
				AwarenessSource.ADVISORY_PUBLISHED, AwarenessSource.LEGACY_ESTIMATED}) {
			String first = "2026-08-01T00:00:00.000000Z";
			List<VulnAnalysisData.AnalysisHistory> h = List.of(
					stored(AnalysisState.EXPLOITABLE, "2026-11-20T09:00:00Z", first, copied, "board minutes", null),
					stored(AnalysisState.EXPLOITABLE, "2026-11-22T09:00:00Z", "2026-09-01T00:00:00.000000Z",
							AwarenessSource.MANUAL, "later", EDIT));
			Awareness.View v = Awareness.of(h).orElseThrow();
			assertEquals(first, v.firstSeen().at(), copied.name());
			assertEquals(copied, v.firstSeen().source());
			assertTrue(v.laterThanFirstSeen(), copied.name());
		}
	}

	/** Round 2, F-3: on a legacy record, a state entry carrying a person's change is not read as a server value. */
	@Test
	void aCarriedChangeOnALegacyRecordIsNotFirstSeen() {
		String changed = "2026-09-20T00:00:00.000000Z";
		List<VulnAnalysisData.AnalysisHistory> h = List.of(entry(AnalysisState.EXPLOITABLE, "2026-09-05T00:00:00Z"),
				stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z", changed, AwarenessSource.MANUAL, "Later",
						EDIT),
				stored(AnalysisState.NOT_AFFECTED, "2026-11-22T09:00:00Z", changed, AwarenessSource.MANUAL, "Later",
						null));
		Awareness.View v = Awareness.of(h).orElseThrow();
		assertEquals(changed, v.current().at());
		assertEquals(AwarenessSource.LEGACY_ESTIMATED, v.firstSeen().source());
		assertEquals("2026-09-05T00:00:00.000000Z", v.firstSeen().at());
		assertTrue(v.laterThanFirstSeen());
	}

	// (f)

	@Test
	void assessingEntrySkipsAwarenessChanges() {
		VulnAnalysisData.AnalysisHistory assessment = entry(AnalysisState.EXPLOITABLE, "2026-11-20T09:00:00Z");
		VulnAnalysisData.AnalysisHistory change1 = stored(AnalysisState.EXPLOITABLE, "2026-11-21T09:00:00Z",
				"2026-08-01T00:00:00.000000Z", AwarenessSource.MANUAL, "one", EDIT);
		VulnAnalysisData.AnalysisHistory change2 = stored(AnalysisState.EXPLOITABLE, "2026-11-22T09:00:00Z",
				"2026-07-01T00:00:00.000000Z", AwarenessSource.MANUAL, "two", EDIT);
		List<VulnAnalysisData.AnalysisHistory> h = List.of(entry(AnalysisState.IN_TRIAGE, "2026-11-01T00:00:00Z"),
				assessment, change1, change2);
		assertSame(assessment, Awareness.assessingEntryOf(h, change2));
		assertSame(assessment, Awareness.assessingEntryOf(h, change1));
		assertSame(assessment, Awareness.assessingEntryOf(h, assessment));
		VulnAnalysisData.AnalysisHistory outside = stored(AnalysisState.EXPLOITABLE, "2026-11-23T09:00:00Z",
				"2026-07-01T00:00:00.000000Z", AwarenessSource.MANUAL, "three", EDIT);
		assertSame(outside, Awareness.assessingEntryOf(h, outside));
		assertSame(outside, Awareness.assessingEntryOf(null, outside));
		assertNull(Awareness.assessingEntryOf(h, null));
	}
}
