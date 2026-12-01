/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

import io.reliza.common.Utils;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload.Entry;
import io.reliza.service.UpstreamAlertRenderSupport.Line;
import io.reliza.service.UpstreamAlertRenderSupport.Segment;
import io.reliza.service.UpstreamAlertRenderSupport.SegmentKind;

/**
 * TPF-183 design 3.2 (F-6, T-204): the pure parts of the encoding. The cut is by code points and comes before any
 * encoding; a line keeps fixed text and supplied values in separate segments; the two shared helpers (Slack's mrkdwn
 * escape, Teams' rich line) do exactly what the table of 3.2 says; the severity per kind; the fields of the activation.
 */
public class UpstreamAlertRenderSupportTest {

	private static UpstreamAlertPayload payload(UpstreamAlertKind kind, List<Entry> entries, int total) {
		return new UpstreamAlertPayload(kind, UUID.randomUUID(), UUID.randomUUID(), "Acme", UUID.randomUUID(),
				UUID.randomUUID(), null, entries, total, null, null, Instant.parse("2026-11-19T00:00:00Z"), List.of());
	}

	@Test
	public void theCutCountsCodePointsAndLeavesShortValuesAlone() {
		assertNull(UpstreamAlertRenderSupport.cut(null));
		String hundred = "a".repeat(100);
		assertEquals(hundred, UpstreamAlertRenderSupport.cut(hundred));
		assertEquals(hundred, UpstreamAlertRenderSupport.cut(hundred + "b"));
		// 100 astral code points are 200 chars: none is split, the 101st is cut
		String astral = "\uD83D\uDE00".repeat(101);
		String cut = UpstreamAlertRenderSupport.cut(astral);
		assertEquals(100, cut.codePointCount(0, cut.length()));
		assertEquals(200, cut.length());
		assertEquals("\uD83D\uDE00".repeat(100), cut);
	}

	@Test
	public void theCutComesBeforeTheEncodingSoNoEntityIsSplit() {
		String version = "9".repeat(98) + "&<>";
		String cut = UpstreamAlertRenderSupport.cut(version);
		assertEquals("9".repeat(98) + "&<", cut);
		assertEquals("9".repeat(98) + "&amp;&lt;", SlackBlockKitFormatter.escapeMrkdwn(cut));
	}

	@Test
	public void theMrkdwnEscapeReplacesTheThreeCharactersAmpersandFirst() {
		assertEquals("&lt;!channel&gt; &amp;lt; &amp;amp;", SlackBlockKitFormatter.escapeMrkdwn("<!channel> &lt; &amp;"));
		assertEquals("", SlackBlockKitFormatter.escapeMrkdwn(null));
		assertEquals("*b* [x](http://e.test) _i_", SlackBlockKitFormatter.escapeMrkdwn("*b* [x](http://e.test) _i_"));
	}

	@Test
	@SuppressWarnings("unchecked")
	public void aRichLineIsOneTextRunPerSegmentInARichTextBlock() {
		Map<String, Object> line = TeamsAdaptiveCardFormatter.richLine(Arrays.asList("Source: ", null, "[s](http://e.test)"));
		assertEquals("RichTextBlock", line.get("type"));
		List<Map<String, Object>> inlines = (List<Map<String, Object>>) line.get("inlines");
		assertEquals(2, inlines.size(), "a null segment is left out");
		assertEquals(Map.of("type", "TextRun", "text", "Source: "), inlines.get(0));
		assertEquals(Map.of("type", "TextRun", "text", "[s](http://e.test)"), inlines.get(1));
	}

	@Test
	public void aLineKeepsSuppliedValuesInSegmentsOfTheirOwn() {
		Entry e = new Entry("<!channel> lib", "1.0 & co", UpstreamDriftKind.UNPLACEABLE, null, null, null);
		List<Line> lines = UpstreamAlertRenderSupport.lines(payload(UpstreamAlertKind.DRIFT_HELD, List.of(e), 1));
		assertEquals(2, lines.size());
		assertEquals(List.of(new Segment(SegmentKind.FIXED, "Source: "), new Segment(SegmentKind.SUPPLIED, "Acme")),
				lines.get(0).segments());
		List<Segment> entry = lines.get(1).segments();
		assertEquals(new Segment(SegmentKind.SUPPLIED, "<!channel> lib"), entry.get(0));
		assertEquals(new Segment(SegmentKind.FIXED, " "), entry.get(1));
		assertEquals(new Segment(SegmentKind.SUPPLIED, "1.0 & co"), entry.get(2));
		assertEquals(SegmentKind.FIXED, entry.get(3).kind());
		assertEquals("<!channel> lib 1.0 & co: held, the version cannot be placed on a line", lines.get(1).plain());
	}

	@Test
	public void suppliedValuesAreCutInTheirSegments() {
		Entry e = new Entry("n".repeat(150), "v".repeat(150), null, null, null, "d".repeat(150));
		List<Line> lines = UpstreamAlertRenderSupport.lines(payload(UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE, List.of(e), 1));
		for (Segment s : lines.get(1).segments()) {
			if (SegmentKind.SUPPLIED == s.kind()) assertEquals(100, s.text().length(), s.text());
		}
		assertEquals("n".repeat(100) + " " + "v".repeat(100) + ": " + "d".repeat(100) + " was not stored",
				lines.get(1).plain());
	}

	@Test
	public void eachKindSaysItsOwnThing() {
		assertEquals("acme 2.0: held, the numbering restarted", UpstreamAlertRenderSupport.lines(payload(
				UpstreamAlertKind.DRIFT_HELD, List.of(new Entry("acme", "2.0", UpstreamDriftKind.NUMBERING_RESTART,
						null, null, null)), 1)).get(1).plain());
		assertEquals("acme: the shape of the versions changed, depth 2 to 1", UpstreamAlertRenderSupport.lines(payload(
				UpstreamAlertKind.DRIFT_ADAPTED, List.of(new Entry("acme", null, UpstreamDriftKind.SHAPE_CHANGE, 2, 1,
						null)), 1)).get(1).plain());
		assertEquals("acme 0.9: the version cannot be placed on a line, depth unchanged", UpstreamAlertRenderSupport
				.lines(payload(UpstreamAlertKind.DRIFT_ADAPTED, List.of(new Entry("acme", "0.9",
						UpstreamDriftKind.UNPLACEABLE, 2, 2, null)), 1)).get(1).plain());
		assertEquals("parser: now followed at depth 2", UpstreamAlertRenderSupport.lines(payload(
				UpstreamAlertKind.NEW_COMPONENT, List.of(new Entry("parser", null, null, null, 2, null)), 1)).get(1)
				.plain());
		UpstreamAlertPayload failing = new UpstreamAlertPayload(UpstreamAlertKind.SOURCE_FAILING, UUID.randomUUID(),
				UUID.randomUUID(), "Acme", null, null, UUID.randomUUID(), List.of(), 0, 3, "SERVER_ERROR",
				Instant.parse("2026-11-19T00:00:00Z"), List.of());
		assertEquals(List.of("Source: Acme", "Failed syncs in a row: 3", "Last failure: SERVER_ERROR"),
				UpstreamAlertRenderSupport.plainLines(failing));
	}

	@Test
	public void theFactsBeyondTheEntriesAreCounted() {
		List<Entry> twenty = new ArrayList<>();
		for (int i = 0; i < 20; i++) twenty.add(new Entry("acme", "1." + i, UpstreamDriftKind.UNPLACEABLE, null, null, null));
		List<String> lines = UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, twenty, 300));
		assertEquals(22, lines.size());
		assertEquals("and 280 more", lines.get(21));
		assertEquals(21, UpstreamAlertRenderSupport.plainLines(payload(UpstreamAlertKind.DRIFT_HELD, twenty, 20)).size(),
				"no count when nothing is left out");
	}

	@Test
	public void theSeverityIsHighForWhatHoldsOrStopsAndMediumForTheRest() {
		Map<UpstreamAlertKind, NotificationSeverity> expected = Map.of(UpstreamAlertKind.DRIFT_HELD, NotificationSeverity.HIGH,
				UpstreamAlertKind.SOURCE_FAILING, NotificationSeverity.HIGH, UpstreamAlertKind.DRIFT_ADAPTED,
				NotificationSeverity.MEDIUM, UpstreamAlertKind.NEW_COMPONENT, NotificationSeverity.MEDIUM,
				UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE, NotificationSeverity.MEDIUM);
		for (UpstreamAlertKind k : UpstreamAlertKind.values()) {
			assertEquals(expected.get(k), UpstreamAlertRenderSupport.severity(payload(k, List.of(), 0)), k.name());
		}
		assertEquals(NotificationSeverity.HIGH, UpstreamAlertRenderSupport.severity(null));
	}

	@Test
	@SuppressWarnings("unchecked")
	public void theActivationCarriesThePayloadFieldsWithCutValues() {
		UpstreamAlertPayload p = payload(UpstreamAlertKind.DRIFT_HELD, List.of(new Entry("x".repeat(120), "1.0",
				UpstreamDriftKind.SHAPE_CHANGE, 1, 2, null)), 7);
		Map<String, Object> m = new HashMap<>();
		UpstreamAlertRenderSupport.populate(m, p);
		assertEquals("DRIFT_HELD", m.get("kind"));
		assertEquals(p.source().toString(), m.get("source"));
		assertEquals("Acme", m.get("sourceName"));
		assertEquals(p.follow().toString(), m.get("follow"));
		assertEquals(p.run().toString(), m.get("run"));
		assertNull(m.get("sync"));
		assertEquals(7, m.get("total"));
		Map<String, Object> e = ((List<Map<String, Object>>) m.get("entries")).get(0);
		assertEquals("x".repeat(100), e.get("itemName"));
		assertEquals("SHAPE_CHANGE", e.get("driftKind"));
		assertEquals(1, e.get("depthBefore"));
		assertEquals(2, e.get("depthAfter"));
		Map<String, Object> none = new HashMap<>();
		UpstreamAlertRenderSupport.populate(none, null);
		assertTrue(none.isEmpty());
	}

	@Test
	@SuppressWarnings("unchecked")
	public void slackCutsTheLinesIntoPlainTextBlocksAtALineBoundaryUnder3000() {
		List<Entry> long20 = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			long20.add(new Entry(i + "n".repeat(120), "v".repeat(120), UpstreamDriftKind.NUMBERING_RESTART, null, null, null));
		}
		UpstreamAlertPayload p = payload(UpstreamAlertKind.DRIFT_HELD, long20, 25);
		NotificationOutboxEvent ev = new NotificationOutboxEvent();
		ev.setUuid(UUID.randomUUID());
		ev.setEventType(NotificationEventType.UPSTREAM_ALERT);
		ev.setRecordData(Utils.OM.convertValue(p, Map.class));
		Map<String, Object> out = new SlackBlockKitFormatter("", new NotificationLabelProvider()).format(ev);
		List<Map<String, Object>> blocks = (List<Map<String, Object>>) out.get("blocks");
		List<String> lines = UpstreamAlertRenderSupport.plainLines(p);
		assertEquals(3, blocks.size(), "the headline and two blocks of lines");
		List<String> texts = new ArrayList<>();
		for (Map<String, Object> b : blocks.subList(1, blocks.size())) {
			Map<String, Object> t = (Map<String, Object>) b.get("text");
			assertEquals("plain_text", t.get("type"));
			assertEquals(Boolean.FALSE, t.get("emoji"));
			String text = (String) t.get("text");
			assertTrue(text.length() < 3000, "under 3000: " + text.length());
			texts.add(text);
		}
		assertEquals(String.join("\n", lines), String.join("\n", texts), "no line is split or lost");
		int inFirst = texts.get(0).split("\n").length;
		assertTrue(texts.get(0).length() + 1 + lines.get(inFirst).length() >= 3000, "the first block takes every line that fits");
	}
}
