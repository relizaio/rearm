/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * FDAW-227 T-1: {@link UncontrolledRisks} (3.1 and 3.8's record form and gate) and {@link Awareness#asOf}.
 */
class UncontrolledRisksTest {

	static final UUID ORG = new UUID(0L, 1L);
	static final UUID OTHER_ORG = new UUID(0L, 2L);
	static final UUID R1 = new UUID(0L, 11L);
	static final String P1 = "pkg:npm/vite@5.4.8";

	static VulnAnalysisData.AnalysisHistory entry(AnalysisState state, ResidualRiskAcceptability a) {
		VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory();
		e.setState(state);
		e.setResidualRiskAcceptability(a);
		return e;
	}

	static VulnAnalysisData record(List<VulnAnalysisData.AnalysisHistory> history) {
		VulnAnalysisData r = VulnAnalysisData.createVulnAnalysisData(ORG, P1, null, LocationType.PURL, "CVE-1", null,
				FindingType.VULNERABILITY, AnalysisScope.RELEASE, R1, null, null, null, AnalysisState.EXPLOITABLE, null,
				null, null);
		r.setAnalysisHistory(new ArrayList<>(history));
		return r;
	}

	static VulnerabilityDto finding(String cve, AnalysisState group) {
		return new VulnerabilityDto(P1, cve, null, Set.of(), Set.of(), Set.of(), group, null, null, null, null, null, null,
				null, false);
	}

	/** A line answered by a record whose history is {@code [e]}, its effective state the entry's. */
	static ResolvedFinding line(String cve, VulnAnalysisData.AnalysisHistory e) {
		return new ResolvedFinding(finding(cve, e.getState()), e.getState(), List.of(), record(List.of(e)), e, e.getState());
	}

	@Test
	void isUncontrolledHoldsOnlyForExploitableNotAcceptableWithARecordAndAnEntry() {
		assertTrue(UncontrolledRisks.isUncontrolled(line("CVE-1",
				entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE))));
		assertFalse(UncontrolledRisks.isUncontrolled(line("CVE-1",
				entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.ACCEPTABLE))));
		assertFalse(UncontrolledRisks.isUncontrolled(line("CVE-1", entry(AnalysisState.EXPLOITABLE, null))));
		for (AnalysisState s : List.of(AnalysisState.NOT_AFFECTED, AnalysisState.FALSE_POSITIVE, AnalysisState.RESOLVED,
				AnalysisState.IN_TRIAGE)) {
			assertFalse(UncontrolledRisks.isUncontrolled(line("CVE-1", entry(s, ResidualRiskAcceptability.NOT_ACCEPTABLE))),
					s.name());
		}
		// no record: only the scanner says exploitable
		assertFalse(UncontrolledRisks.isUncontrolled(new ResolvedFinding(finding("CVE-1", AnalysisState.EXPLOITABLE),
				AnalysisState.EXPLOITABLE, List.of(), null, null, AnalysisState.EXPLOITABLE)));
		// a record with no entry at the cut-off
		VulnAnalysisData.AnalysisHistory e = entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
		assertFalse(UncontrolledRisks.isUncontrolled(new ResolvedFinding(finding("CVE-1", AnalysisState.EXPLOITABLE),
				AnalysisState.EXPLOITABLE, List.of(), record(List.of(e)), null, AnalysisState.EXPLOITABLE)));
		assertFalse(UncontrolledRisks.isUncontrolled(null));
	}

	@Test
	void ofKeepsOrderAndReadsTheAwarenessAtTheEntry() {
		VulnAnalysisData.AnalysisHistory stored = entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
		stored.setAwarenessAt("2026-11-20T00:00:00.000000Z");
		stored.setAwarenessSource(AwarenessSource.FIRST_ATTRIBUTED);
		VulnAnalysisData.AnalysisHistory legacy = entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
		legacy.setCreatedDate(ZonedDateTime.parse("2026-10-02T10:00:00Z"));
		VulnAnalysisData.AnalysisHistory undated = entry(AnalysisState.EXPLOITABLE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE);
		List<UncontrolledRisks.Line> lines = UncontrolledRisks.of(List.of(line("CVE-1", stored),
				line("CVE-2", entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.ACCEPTABLE)), line("CVE-3", legacy),
				line("CVE-4", undated)));
		assertEquals(List.of("CVE-1", "CVE-3", "CVE-4"),
				lines.stream().map(l -> l.finding().finding().vulnId()).toList());
		assertEquals("2026-11-20T00:00:00.000000Z", lines.get(0).awareness().orElseThrow().at());
		assertEquals(AwarenessSource.FIRST_ATTRIBUTED, lines.get(0).awareness().orElseThrow().source());
		assertFalse(lines.get(0).awarenessDerived());
		assertEquals(AwarenessSource.LEGACY_ESTIMATED, lines.get(1).awareness().orElseThrow().source());
		assertTrue(lines.get(1).awareness().orElseThrow().at().startsWith("2026-10-02"));
		assertTrue(lines.get(1).awarenessDerived());
		assertTrue(lines.get(2).awareness().isEmpty(), "an entry without createdDate: none can be read");
		assertFalse(lines.get(2).awarenessDerived());
		assertEquals(2, UncontrolledRisks.of(List.of(
				line("CVE-1", entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE)),
				line("CVE-2", entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE)))).size());
		assertThrows(NullPointerException.class, () -> UncontrolledRisks.of(null));
	}

	@Test
	void asOfReadsTheValueInForceAtTheEntry() {
		VulnAnalysisData.AnalysisHistory first = entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
		first.setAwarenessAt("2026-11-20T00:00:00.000000Z");
		first.setAwarenessSource(AwarenessSource.FIRST_ATTRIBUTED);
		VulnAnalysisData.AnalysisHistory person = entry(AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
		person.setAwarenessAt("2026-11-01T00:00:00.000000Z");
		person.setAwarenessSource(AwarenessSource.MANUAL);
		person.setAwarenessReason("advisory read earlier");
		person.setAwarenessEdit(new AwarenessEdit(UUID.randomUUID(), "A Person"));
		List<VulnAnalysisData.AnalysisHistory> history = List.of(first, person);
		assertEquals("2026-11-20T00:00:00.000000Z", Awareness.asOf(history, first).orElseThrow().current().at());
		assertEquals(AwarenessSource.MANUAL, Awareness.asOf(history, person).orElseThrow().current().source());
		VulnAnalysisData.AnalysisHistory elsewhere = entry(AnalysisState.EXPLOITABLE, null);
		assertEquals(Awareness.of(history), Awareness.asOf(history, elsewhere));
	}

	static VulnAnalysisData row(UUID org, AnalysisScope scope, UUID scopeUuid, AnalysisState state,
			ResidualRiskAcceptability a) {
		VulnAnalysisData r = VulnAnalysisData.createVulnAnalysisData(org, P1, null, LocationType.PURL, "CVE-1", null,
				FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, state, null, null, null);
		r.setResidualRiskAcceptability(a);
		return r;
	}

	@Test
	void isUncontrolledRecordReadsTheMirror() {
		assertTrue(UncontrolledRisks.isUncontrolledRecord(row(ORG, AnalysisScope.ORG, ORG, AnalysisState.EXPLOITABLE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE)));
		assertFalse(UncontrolledRisks.isUncontrolledRecord(row(ORG, AnalysisScope.ORG, ORG, AnalysisState.IN_TRIAGE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE)));
		assertFalse(UncontrolledRisks.isUncontrolledRecord(null));
	}

	@Test
	void uncontrolledElsewhereIsTheGateOf6b() {
		VulnAnalysisData orgRow = row(ORG, AnalysisScope.ORG, ORG, AnalysisState.EXPLOITABLE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE);
		List<VulnAnalysisData> rows = List.of(orgRow);
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE, rows));
		// the same row at RELEASE R1 itself: 6a's case
		assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
				List.of(row(ORG, AnalysisScope.RELEASE, R1, AnalysisState.EXPLOITABLE,
						ResidualRiskAcceptability.NOT_ACCEPTABLE))));
		assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
				List.of(row(OTHER_ORG, AnalysisScope.ORG, OTHER_ORG, AnalysisState.EXPLOITABLE,
						ResidualRiskAcceptability.NOT_ACCEPTABLE))));
		for (ResidualRiskAcceptability a : Arrays.asList(ResidualRiskAcceptability.ACCEPTABLE, null)) {
			assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
					List.of(row(ORG, AnalysisScope.ORG, ORG, AnalysisState.EXPLOITABLE, a))), String.valueOf(a));
		}
		assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
				List.of()));
		assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE, null));
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, null, rows));
		for (AnalysisScope s : Arrays.asList(AnalysisScope.ORG, AnalysisScope.RESOURCE_GROUP, null)) {
			assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, s, R1, AnalysisState.IN_TRIAGE, rows),
					String.valueOf(s));
		}
		assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, null, AnalysisState.IN_TRIAGE,
				rows));
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.BRANCH, R1, AnalysisState.IN_TRIAGE, rows));
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.COMPONENT, R1, AnalysisState.IN_TRIAGE,
				rows));
	}

	/** FDAW-250 round 1 (T-2): an EXPLOITABLE state passes the gate unless its own slot's record carries NOT_ACCEPTABLE. */
	@Test
	void uncontrolledElsewhereLetsAnExploitableStatementThroughUnlessItsSlotKeepsNotAcceptable() {
		VulnAnalysisData orgRow = row(ORG, AnalysisScope.ORG, ORG, AnalysisState.EXPLOITABLE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE);
		AnalysisState ex = AnalysisState.EXPLOITABLE;
		// no row at R1
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, ex, List.of(orgRow)));
		// O's R1 row IN_TRIAGE with ACCEPTABLE or with no conclusion: the write would carry no Not acceptable
		for (ResidualRiskAcceptability a : Arrays.asList(ResidualRiskAcceptability.ACCEPTABLE, null)) {
			assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, ex,
					List.of(orgRow, row(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE, a))), String.valueOf(a));
		}
		// O's R1 row carrying NOT_ACCEPTABLE (IN_TRIAGE or EXPLOITABLE): the write keeps it, the risk stays
		for (AnalysisState s : List.of(AnalysisState.IN_TRIAGE, AnalysisState.EXPLOITABLE)) {
			assertFalse(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, ex,
					List.of(orgRow, row(ORG, AnalysisScope.RELEASE, R1, s, ResidualRiskAcceptability.NOT_ACCEPTABLE))),
					s.name());
		}
		// another org's R1 row carrying NOT_ACCEPTABLE: only O's row counts
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, ex,
				List.of(orgRow, row(OTHER_ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
						ResidualRiskAcceptability.NOT_ACCEPTABLE))));
		// IN_TRIAGE: the slot's conclusion matters only for EXPLOITABLE
		assertTrue(UncontrolledRisks.uncontrolledElsewhere(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
				List.of(orgRow, row(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE,
						ResidualRiskAcceptability.NOT_ACCEPTABLE))));
	}

	/** FDAW-250 round 1 (T-2): the conclusion a write at the slot would carry. */
	@Test
	void conclusionAtReadsTheOrgsRowAtTheSlot() {
		UUID r2 = new UUID(0L, 12L);
		for (ResidualRiskAcceptability a : Arrays.asList(ResidualRiskAcceptability.NOT_ACCEPTABLE,
				ResidualRiskAcceptability.ACCEPTABLE, null)) {
			assertEquals(a, UncontrolledRisks.conclusionAt(ORG, AnalysisScope.RELEASE, R1,
					List.of(row(ORG, AnalysisScope.RELEASE, R1, AnalysisState.IN_TRIAGE, a))), String.valueOf(a));
		}
		List<VulnAnalysisData> rows = List.of(
				row(ORG, AnalysisScope.ORG, ORG, AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE),
				row(ORG, AnalysisScope.RELEASE, r2, AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE),
				row(OTHER_ORG, AnalysisScope.RELEASE, R1, AnalysisState.EXPLOITABLE,
						ResidualRiskAcceptability.NOT_ACCEPTABLE));
		// no row at the slot; a row at the same scope of another object; another org's row at the slot
		assertEquals(null, UncontrolledRisks.conclusionAt(ORG, AnalysisScope.RELEASE, R1, rows));
		assertEquals(null, UncontrolledRisks.conclusionAt(ORG, AnalysisScope.RELEASE, R1, List.of()));
		List<VulnAnalysisData> atSlot = List.of(row(ORG, AnalysisScope.RELEASE, R1, AnalysisState.EXPLOITABLE,
				ResidualRiskAcceptability.NOT_ACCEPTABLE));
		assertEquals(null, UncontrolledRisks.conclusionAt(ORG, AnalysisScope.RELEASE, R1, null));
		assertEquals(null, UncontrolledRisks.conclusionAt(null, AnalysisScope.RELEASE, R1, atSlot));
		assertEquals(null, UncontrolledRisks.conclusionAt(ORG, null, R1, atSlot));
		assertEquals(null, UncontrolledRisks.conclusionAt(ORG, AnalysisScope.RELEASE, null, atSlot));
	}
}
