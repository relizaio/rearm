/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextViewPolicy.LevelSummary;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;

/**
 * SAFE-4 u1-u4, u6: the "most stringent" summary of a release view (architecture 3.5.3, d4, d5,
 * d18). Pure.
 */
class SafetyContextViewPolicyTest {

	private static final String IEC = "IEC-62304";

	private static ReleaseData release() {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		return rd;
	}

	private static SafetyContextRecordData record(UUID uuid, String scheme, String normalized, String raw, Integer rank,
			RecordStatus status) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(uuid);
		d.setSchemeKey(scheme);
		d.setLevelNormalized(normalized);
		d.setLevelRaw(raw);
		d.setLevelRank(rank);
		d.setStatus(status);
		return d;
	}

	private static ViewRow row(ReleaseData rd, SafetyContextRecordData d, boolean carried) {
		return new ViewRow(rd, "component", new AppliedLevel(d, null, carried, carried ? "pkg:generic/x@2" : null));
	}

	private static ViewRow row(ReleaseData rd, String scheme, String level, Integer rank) {
		return row(rd, record(UUID.randomUUID(), scheme, level, level, rank, RecordStatus.ACTIVE), false);
	}

	@Test
	void u1HighestRankPerSchemeWithReleaseCountAndSchemesInCodePointOrder() {
		ReleaseData c1 = release();
		ReleaseData c2 = release();
		ReleaseData c3 = release();
		List<ViewRow> rows = List.of(row(c1, IEC, "Class A", 0), row(c2, IEC, "Class C", 2), row(c3, IEC, "Class C", 2));
		List<LevelSummary> one = SafetyContextViewPolicy.summarize(rows);
		assertEquals(1, one.size());
		LevelSummary s = one.get(0);
		assertEquals(IEC, s.schemeKey());
		assertEquals("Class C", s.level());
		assertEquals(2, s.levelRank());
		assertEquals(2, s.releaseCount());
		assertEquals(2, s.recordCount());
		assertFalse(s.fromCarriedOnly());
		assertEquals(List.of(), s.unrankedLevels());

		List<ViewRow> two = List.of(row(c1, "ISO-26262", "ASIL B", 2), rows.get(0), rows.get(1), rows.get(2));
		assertEquals(List.of(IEC, "ISO-26262"), SafetyContextViewPolicy.summarize(two).stream()
			.map(LevelSummary::schemeKey).toList());
		assertEquals("ASIL B", SafetyContextViewPolicy.summarize(two).get(1).level());
	}

	@Test
	void u2UnrankedLevelsAreListedBesideTheRankedOneNeverRanked() {
		ReleaseData c1 = release();
		List<ViewRow> rows = List.of(row(c1, IEC, "Class B", 1), row(c1, IEC, "foo", null),
			row(c1, IEC, "Class X", null), row(c1, IEC, "foo", null));
		LevelSummary s = SafetyContextViewPolicy.summarize(rows).get(0);
		assertEquals("Class B", s.level());
		assertEquals(1, s.levelRank());
		assertEquals(List.of("Class X", "foo"), s.unrankedLevels());

		LevelSummary unrankedOnly = SafetyContextViewPolicy.summarize(List.of(row(c1, IEC, "foo", null),
			row(release(), IEC, "Class X", null))).get(0);
		assertNull(unrankedOnly.level());
		assertNull(unrankedOnly.levelRank());
		assertEquals(0, unrankedOnly.releaseCount());
		assertEquals(0, unrankedOnly.recordCount());
		assertFalse(unrankedOnly.fromCarriedOnly());
		assertEquals(List.of("Class X", "foo"), unrankedOnly.unrankedLevels());
	}

	@Test
	void u2UnrankedLabelIsNormalizedElseRawWithNoCaseFolding() {
		ReleaseData c1 = release();
		List<ViewRow> rows = List.of(
			row(c1, record(UUID.randomUUID(), IEC, null, "foo", null, RecordStatus.ACTIVE), false),
			row(c1, record(UUID.randomUUID(), IEC, null, "Foo", null, RecordStatus.ACTIVE), false),
			row(c1, record(UUID.randomUUID(), IEC, "Norm", "raw", null, RecordStatus.ACTIVE), false));
		assertEquals(List.of("Foo", "Norm", "foo"), SafetyContextViewPolicy.summarize(rows).get(0).unrankedLevels());
	}

	@Test
	void u3FromCarriedOnlyWhenEveryTopRankRowIsCarried() {
		ReleaseData c1 = release();
		ReleaseData c2 = release();
		SafetyContextRecordData carriedC = record(UUID.randomUUID(), IEC, "Class C", "Class C", 2, RecordStatus.ACTIVE);
		List<ViewRow> carriedOnly = List.of(row(c1, carriedC, true), row(c2, IEC, "Class A", 0));
		LevelSummary s = SafetyContextViewPolicy.summarize(carriedOnly).get(0);
		assertEquals("Class C", s.level());
		assertTrue(s.fromCarriedOnly());

		List<ViewRow> withExact = List.of(row(c1, carriedC, true), row(c2, IEC, "Class C", 2));
		LevelSummary t = SafetyContextViewPolicy.summarize(withExact).get(0);
		assertEquals("Class C", t.level());
		assertFalse(t.fromCarriedOnly());
		assertEquals(2, t.releaseCount());
	}

	@Test
	void u4SupersededRowsAreIgnoredAndTheRankIsComparedNotTheLabel() {
		ReleaseData c1 = release();
		SafetyContextRecordData superseded = record(UUID.randomUUID(), IEC, "Class C", "Class C", 2, RecordStatus.SUPERSEDED);
		LevelSummary s = SafetyContextViewPolicy.summarize(List.of(row(c1, superseded, false),
			row(c1, IEC, "Class A", 0))).get(0);
		assertEquals("Class A", s.level());
		assertEquals(0, s.levelRank());
		assertEquals(1, s.recordCount());

		assertTrue(SafetyContextViewPolicy.summarize(List.of(row(c1, superseded, false))).isEmpty(),
			"a scheme with only superseded rows has no summary");

		LevelSummary dal = SafetyContextViewPolicy.summarize(List.of(row(c1, "DO-178C", "DAL C", 2),
			row(release(), "DO-178C", "DAL A", 4))).get(0);
		assertEquals("DAL A", dal.level());
		assertEquals(4, dal.levelRank());
	}

	@Test
	void u6CountsDistinctReleasesAndDistinctRecords() {
		ReleaseData c1 = release();
		ReleaseData c2 = release();
		ReleaseData c3 = release();
		SafetyContextRecordData orgC = record(UUID.randomUUID(), IEC, "Class C", "Class C", 2, RecordStatus.ACTIVE);
		SafetyContextRecordData secondC = record(UUID.randomUUID(), IEC, "Class C", "Class C", 2, RecordStatus.ACTIVE);
		LevelSummary s = SafetyContextViewPolicy.summarize(List.of(row(c1, orgC, false), row(c2, orgC, false),
			row(c3, orgC, false), row(c2, secondC, false))).get(0);
		assertEquals(3, s.releaseCount());
		assertEquals(2, s.recordCount());

		LevelSummary twice = SafetyContextViewPolicy.summarize(List.of(row(c1, orgC, false), row(c1, orgC, false))).get(0);
		assertEquals(1, twice.releaseCount());
		assertEquals(1, twice.recordCount());
	}
}
