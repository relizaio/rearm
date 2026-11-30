/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload.Entry;
import io.reliza.service.UpstreamAlertRenderSupport.Line;

/**
 * TPF-183 T-203/T-204 (design 3.2), the edges of the text support that the first tests leave to the formatters: the cut
 * at its exact limit and on code points; the headline of each kind word for word; each line of each kind with its
 * absent parts; what the activation and the log record carry, field by field, with the values cut.
 */
public class UpstreamAlertTextEdgesTest {

	private static final Instant AT = Instant.parse("2026-11-19T00:00:00Z");

	private static UpstreamAlertPayload payload(UpstreamAlertKind kind, String sourceName, List<Entry> entries, int total,
			Integer failures, String failure) {
		return new UpstreamAlertPayload(kind, UUID.randomUUID(), UUID.randomUUID(), sourceName, UUID.randomUUID(),
				UUID.randomUUID(), null, entries, total, failures, failure, AT, List.of());
	}

	private static List<String> plain(UpstreamAlertKind kind, Entry... entries) {
		return UpstreamAlertRenderSupport.plainLines(payload(kind, "Acme", Arrays.asList(entries), entries.length, null,
				null));
	}

	@Test
	public void theCutIsExactAtItsLimitAndNeverThrows() {
		assertDoesNotThrow(() -> assertNull(UpstreamAlertRenderSupport.cut(null)));
		assertEquals("", UpstreamAlertRenderSupport.cut(""));
		assertEquals("a".repeat(99), UpstreamAlertRenderSupport.cut("a".repeat(99)));
		assertEquals("a".repeat(100), UpstreamAlertRenderSupport.cut("a".repeat(100)));
		assertEquals("a".repeat(100), UpstreamAlertRenderSupport.cut("a".repeat(101)));
		assertEquals("a".repeat(100), UpstreamAlertRenderSupport.cut("a".repeat(500)));
		assertEquals(100, UpstreamAlertRenderSupport.MAX_VALUE_CODE_POINTS);
		// 60 astral code points are 120 chars: more chars than the limit, fewer code points, so untouched
		String sixty = "\uD83D\uDE00".repeat(60);
		assertDoesNotThrow(() -> assertEquals(sixty, UpstreamAlertRenderSupport.cut(sixty)));
		String hundred = "\uD83D\uDE00".repeat(100);
		assertDoesNotThrow(() -> assertEquals(hundred, UpstreamAlertRenderSupport.cut(hundred)));
		// one ASCII char and 100 astral: the cut keeps 99 of the astral ones, whole
		assertEquals("a" + "\uD83D\uDE00".repeat(99), UpstreamAlertRenderSupport.cut("a" + hundred));
	}

	@Test
	public void theSourceNameIsCutAndAnAbsentOneIsEmpty() {
		assertEquals("n".repeat(100), UpstreamAlertRenderSupport.sourceName(payload(UpstreamAlertKind.DRIFT_HELD,
				"n".repeat(150), List.of(), 0, null, null)));
		assertEquals("Acme", UpstreamAlertRenderSupport.sourceName(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", List.of(),
				0, null, null)));
		assertEquals("", UpstreamAlertRenderSupport.sourceName(payload(UpstreamAlertKind.DRIFT_HELD, null, List.of(), 0,
				null, null)));
		assertEquals("", UpstreamAlertRenderSupport.sourceName(null));
	}

	@Test
	public void theHeadlineOfEachKindIsFixedWordForWord() {
		Map<UpstreamAlertKind, String> expected = Map.of(
				UpstreamAlertKind.DRIFT_HELD, "Upstream releases held: they do not fit the follow's version lines",
				UpstreamAlertKind.DRIFT_ADAPTED, "Upstream follow adapted to a change of versioning",
				UpstreamAlertKind.NEW_COMPONENT, "Upstream product references a new component, now followed",
				UpstreamAlertKind.SOURCE_FAILING, "Upstream source keeps failing to sync",
				UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE,
				"Upstream SBOM versions not stored: another component holds their lineage");
		for (UpstreamAlertKind kind : UpstreamAlertKind.values()) {
			assertEquals(expected.get(kind), UpstreamAlertRenderSupport.headline(payload(kind, "Acme", List.of(), 0, null,
					null)), kind.name());
		}
		assertEquals("Upstream alert", UpstreamAlertRenderSupport.headline(null));
		assertEquals("Upstream alert", UpstreamAlertRenderSupport.headline(payload(null, "Acme", List.of(), 0, null, null)));
	}

	@Test
	public void theSeverityOfAnAlertWithoutAKindIsHigh() {
		assertEquals(NotificationSeverity.HIGH, UpstreamAlertRenderSupport.severity(payload(null, "Acme",
				List.of(), 0, null, null)));
	}

	@Test
	public void anEventWithoutDataHasNoPayload() {
		assertDoesNotThrow(() -> assertNull(UpstreamAlertRenderSupport.payload(null)));
		NotificationOutboxEvent none = new NotificationOutboxEvent();
		none.setEventType(NotificationEventType.UPSTREAM_ALERT);
		assertDoesNotThrow(() -> assertNull(UpstreamAlertRenderSupport.payload(none)));
	}

	@Test
	public void aLineWithoutPartsIsStillTheSourceLine() {
		assertDoesNotThrow(() -> assertEquals(List.of(), UpstreamAlertRenderSupport.lines(null)));
		assertDoesNotThrow(() -> assertEquals(List.of(), UpstreamAlertRenderSupport.plainLines(null)));
		assertDoesNotThrow(() -> assertEquals(List.of("Source: Acme"), UpstreamAlertRenderSupport.plainLines(payload(
				UpstreamAlertKind.DRIFT_HELD, "Acme", null, 0, null, null))));
		assertDoesNotThrow(() -> assertEquals(List.of("Source: Acme", "a: held, does not fit"),
				UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", Arrays.asList(null,
						new Entry("a", null, null, null, null, null)), 2, null, null))));
		assertDoesNotThrow(() -> assertEquals(List.of("Source: "), UpstreamAlertRenderSupport.plainLines(payload(
				UpstreamAlertKind.DRIFT_HELD, null, List.of(), 0, null, null))));
	}

	@Test
	public void aMissingSourceNameIsAnEmptySuppliedSegment() {
		List<Line> lines = UpstreamAlertRenderSupport.lines(payload(UpstreamAlertKind.DRIFT_HELD, null, List.of(), 0, null,
				null));
		assertEquals(1, lines.size());
		assertEquals(List.of(new UpstreamAlertRenderSupport.Segment(UpstreamAlertRenderSupport.SegmentKind.FIXED, "Source: "),
				new UpstreamAlertRenderSupport.Segment(UpstreamAlertRenderSupport.SegmentKind.SUPPLIED, "")),
				lines.get(0).segments());
	}

	@Test
	public void aFailingSourceHasOnlyItsCountAndItsReason() {
		UpstreamAlertPayload p = payload(UpstreamAlertKind.SOURCE_FAILING, "Acme", List.of(), 7, 3, "SERVER_ERROR");
		assertEquals(List.of("Source: Acme", "Failed syncs in a row: 3", "Last failure: SERVER_ERROR"),
				UpstreamAlertRenderSupport.plainLines(p), "no count of more facts: a sync's alert has none");
		assertEquals(List.of("Source: Acme", "Failed syncs in a row: 0"), UpstreamAlertRenderSupport.plainLines(payload(
				UpstreamAlertKind.SOURCE_FAILING, "Acme", List.of(), 0, null, null)));
		assertEquals(List.of("Source: Acme", "Failed syncs in a row: 5"), UpstreamAlertRenderSupport.plainLines(payload(
				UpstreamAlertKind.SOURCE_FAILING, "Acme", List.of(), 0, 5, null)));
		List<String> other = UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", List.of(),
				0, 3, "SERVER_ERROR"));
		assertEquals(List.of("Source: Acme"), other, "the count and the reason belong to SOURCE_FAILING only");
	}

	@Test
	public void eachKindWritesItsEntryWithItsAbsentPartsLeftOut() {
		assertEquals(List.of("Source: Acme", "a 1.0: held, the version cannot be placed on a line"),
				plain(UpstreamAlertKind.DRIFT_HELD, new Entry("a", "1.0", UpstreamDriftKind.UNPLACEABLE, 5, 6, "doc")));
		assertEquals(List.of("Source: Acme", "a 1.0: held, the shape of the versions changed"),
				plain(UpstreamAlertKind.DRIFT_HELD, new Entry("a", "1.0", UpstreamDriftKind.SHAPE_CHANGE, null, null, null)));
		assertEquals(List.of("Source: Acme", "a: held, does not fit"),
				plain(UpstreamAlertKind.DRIFT_HELD, new Entry("a", null, null, null, null, null)));
		assertEquals(List.of("Source: Acme", "a: the numbering restarted, depth 1 to 2"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", null, UpstreamDriftKind.NUMBERING_RESTART, 1, 2, null)));
		assertEquals(List.of("Source: Acme", "a 3.1: the numbering restarted, depth 2 to 1"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", "3.1", UpstreamDriftKind.NUMBERING_RESTART, 2, 1, null)));
		assertEquals(List.of("Source: Acme", "a: the numbering restarted, depth unchanged"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", null, UpstreamDriftKind.NUMBERING_RESTART, 2, 2, null)));
		assertEquals(List.of("Source: Acme", "a: the numbering restarted, depth unchanged"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", null, UpstreamDriftKind.NUMBERING_RESTART, null, 2, null)));
		assertEquals(List.of("Source: Acme", "a: the numbering restarted, depth unchanged"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", null, UpstreamDriftKind.NUMBERING_RESTART, 2, null, null)));
		assertEquals(List.of("Source: Acme", "a: does not fit, depth unchanged"),
				plain(UpstreamAlertKind.DRIFT_ADAPTED, new Entry("a", null, null, null, null, null)));
		assertEquals(List.of("Source: Acme", "p: now followed"),
				plain(UpstreamAlertKind.NEW_COMPONENT, new Entry("p", "9.9", UpstreamDriftKind.SHAPE_CHANGE, 4, null, "d")));
		assertEquals(List.of("Source: Acme", "p: now followed at depth 3"),
				plain(UpstreamAlertKind.NEW_COMPONENT, new Entry("p", "9.9", UpstreamDriftKind.SHAPE_CHANGE, 4, 3, "d")));
		assertEquals(List.of("Source: Acme", "a 2.1.0: acme SBOM was not stored"),
				plain(UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE, new Entry("a", "2.1.0", UpstreamDriftKind.SHAPE_CHANGE, 1, 2,
						"acme SBOM")));
		assertEquals(List.of("Source: Acme", "a:  was not stored"),
				plain(UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE, new Entry("a", null, null, null, null, null)));
	}

	@Test
	public void noSegmentOfAnyLineIsAbsent() {
		for (UpstreamAlertKind kind : UpstreamAlertKind.values()) {
			UpstreamAlertPayload p = payload(kind, "Acme", List.of(new Entry("a", null, null, null, null, null)), 1, null,
					null);
			for (Line line : UpstreamAlertRenderSupport.lines(p)) {
				for (String text : line.texts()) assertNotNull(text, kind + " " + line.plain());
				assertFalse(line.plain().contains("null"), kind + " " + line.plain());
			}
		}
	}

	@Test
	public void theFactsBeyondTheEntriesAreCountedFromTheEntriesShown() {
		List<Entry> three = List.of(new Entry("a", "1", UpstreamDriftKind.UNPLACEABLE, null, null, null),
				new Entry("b", "2", UpstreamDriftKind.UNPLACEABLE, null, null, null),
				new Entry("c", "3", UpstreamDriftKind.UNPLACEABLE, null, null, null));
		List<String> more = UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", three, 4,
				null, null));
		assertEquals(5, more.size());
		assertEquals("and 1 more", more.get(4));
		assertEquals(4, UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", three, 3, null,
				null)).size(), "all the facts are shown: no count");
		assertEquals(4, UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, "Acme", three, 0, null,
				null)).size(), "a total below the entries adds nothing");
	}

	@Test
	@SuppressWarnings("unchecked")
	public void theActivationAndTheLogRecordCarryEveryFieldWithTheValuesCut() {
		UUID org = UUID.randomUUID();
		UUID source = UUID.randomUUID();
		UUID follow = UUID.randomUUID();
		UUID run = UUID.randomUUID();
		UUID sync = UUID.randomUUID();
		Entry e = new Entry("i".repeat(120), "v".repeat(120), UpstreamDriftKind.NUMBERING_RESTART, 4, 7, "d".repeat(120));
		UpstreamAlertPayload p = new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_ADAPTED, org, source, "s".repeat(120),
				follow, run, sync, Arrays.asList(null, e), 9, 6, "SERVER_ERROR", AT, List.of());
		Map<String, Object> m = new HashMap<>();
		UpstreamAlertRenderSupport.populate(m, p);
		assertEquals("DRIFT_ADAPTED", m.get("kind"));
		assertEquals(source.toString(), m.get("source"));
		assertEquals("s".repeat(100), m.get("sourceName"));
		assertEquals(follow.toString(), m.get("follow"));
		assertEquals(run.toString(), m.get("run"));
		assertEquals(sync.toString(), m.get("sync"));
		assertEquals(9, m.get("total"));
		assertEquals(6, m.get("failures"));
		assertEquals("SERVER_ERROR", m.get("failure"));
		List<Map<String, Object>> entries = (List<Map<String, Object>>) m.get("entries");
		assertEquals(1, entries.size(), "the absent entry is left out");
		Map<String, Object> got = entries.get(0);
		assertEquals("i".repeat(100), got.get("itemName"));
		assertEquals("v".repeat(100), got.get("version"));
		assertEquals("NUMBERING_RESTART", got.get("driftKind"));
		assertEquals(4, got.get("depthBefore"));
		assertEquals(7, got.get("depthAfter"));
		assertEquals("d".repeat(100), got.get("documentName"));
		assertEquals(6, got.size(), "no other field");
		assertEquals(10, m.size(), "no other field");
	}

	@Test
	@SuppressWarnings("unchecked")
	public void theActivationOfAnAlertWithAbsentPartsHasNullsAndNoException() {
		UpstreamAlertPayload p = new UpstreamAlertPayload(null, UUID.randomUUID(), null, null, null, null, null, null, 0,
				null, null, AT, List.of());
		Map<String, Object> m = new HashMap<>();
		assertDoesNotThrow(() -> UpstreamAlertRenderSupport.populate(m, p));
		assertTrue(m.containsKey("kind") && null == m.get("kind"));
		assertNull(m.get("source"));
		assertNull(m.get("follow"));
		assertNull(m.get("run"));
		assertNull(m.get("sync"));
		assertEquals(new ArrayList<>(), m.get("entries"));
		assertEquals(0, m.get("total"));
		Map<String, Object> nothing = new HashMap<>();
		assertDoesNotThrow(() -> UpstreamAlertRenderSupport.populate(nothing, null));
		assertTrue(nothing.isEmpty());
		Map<String, Object> noKinds = new HashMap<>();
		UpstreamAlertRenderSupport.populate(noKinds, new UpstreamAlertPayload(UpstreamAlertKind.DRIFT_HELD, UUID.randomUUID(),
				UUID.randomUUID(), "x", null, null, null, List.of(new Entry("a", null, null, null, null, null)), 1, null,
				null, AT, List.of()));
		Map<String, Object> entry = ((List<Map<String, Object>>) noKinds.get("entries")).get(0);
		assertTrue(entry.containsKey("driftKind") && null == entry.get("driftKind"));
		assertNull(entry.get("depthBefore"));
		assertNull(entry.get("depthAfter"));
		assertNull(entry.get("version"));
		assertNull(entry.get("documentName"));
	}
}
