/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.reliza.common.Utils;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.UpstreamAlertKind;
import io.reliza.model.UpstreamDriftKind;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload.Entry;

/**
 * The only code that turns an UPSTREAM_ALERT payload into text (TPF-183 design 3.2, "Encoding per channel"). It offers
 * the fixed parts and the supplied parts separately: {@link #headline} is a fixed sentence per kind with no supplied
 * string, and {@link #lines} are lines made of {@link Segment}s, each either fixed text or one supplied value. A
 * supplied value is cut to {@link #MAX_VALUE_CODE_POINTS} code points when its segment is made, before any channel
 * encodes it, so a cut never splits an entity. Each formatter writes the segments by its channel's rule; none
 * concatenates a supplied value into a string by any other path.
 */
public final class UpstreamAlertRenderSupport {

	/** A supplied value is cut to this many code points before any encoding. */
	public static final int MAX_VALUE_CODE_POINTS = 100;

	private UpstreamAlertRenderSupport() {}

	/** Whether a segment's text is ReARM's own or a value someone else chose. */
	public enum SegmentKind {
		FIXED,
		SUPPLIED
	}

	/** A piece of a line: fixed text, or one supplied value already cut. */
	public record Segment(SegmentKind kind, String text) {

		static Segment fixed(String text) {
			return new Segment(SegmentKind.FIXED, text);
		}

		static Segment supplied(String value) {
			return new Segment(SegmentKind.SUPPLIED, cut(value));
		}
	}

	/** One line of an alert's body. */
	public record Line(List<Segment> segments) {

		/** The segments' texts, in order. */
		public List<String> texts() {
			return segments.stream().map(Segment::text).toList();
		}

		/** The line as plain text: the segments' texts joined. A channel that encodes encodes this whole string. */
		public String plain() {
			return String.join("", texts());
		}
	}

	public static UpstreamAlertPayload payload(NotificationOutboxEvent event) {
		if (null == event || null == event.getRecordData()) return null;
		return Utils.OM.convertValue(event.getRecordData(), UpstreamAlertPayload.class);
	}

	/** {@code value} cut to {@link #MAX_VALUE_CODE_POINTS} code points; null stays null. The cut is {@link CardText#cut}. */
	public static String cut(String value) {
		return CardText.cut(value, MAX_VALUE_CODE_POINTS);
	}

	/** The source's name, cut; the empty string when the payload has none. */
	public static String sourceName(UpstreamAlertPayload p) {
		String s = null == p ? null : cut(p.sourceName());
		return null == s ? "" : s;
	}

	/** The fixed sentence of a kind: no supplied string. */
	public static String headline(UpstreamAlertPayload p) {
		UpstreamAlertKind kind = null == p ? null : p.kind();
		if (null == kind) return "Upstream alert";
		return switch (kind) {
			case DRIFT_HELD -> "Upstream releases held: they do not fit the follow's version lines";
			case DRIFT_ADAPTED -> "Upstream follow adapted to a change of versioning";
			case NEW_COMPONENT -> "Upstream product references a new component, now followed";
			case SOURCE_FAILING -> "Upstream source keeps failing to sync";
			case LINEAGE_HELD_ELSEWHERE -> "Upstream SBOM versions not stored: another component holds their lineage";
		};
	}

	/** The body: the source first, then one line per entry of the kind, then how many facts the entries leave out. */
	public static List<Line> lines(UpstreamAlertPayload p) {
		List<Line> out = new ArrayList<>();
		if (null == p) return out;
		out.add(line(Segment.fixed("Source: "), Segment.supplied(sourceName(p))));
		if (UpstreamAlertKind.SOURCE_FAILING == p.kind()) {
			out.add(line(Segment.fixed("Failed syncs in a row: " + (null == p.failures() ? 0 : p.failures()))));
			if (null != p.failure()) out.add(line(Segment.fixed("Last failure: " + p.failure())));
			return out;
		}
		List<Entry> entries = null == p.entries() ? List.of() : p.entries();
		for (Entry e : entries) {
			if (null != e) out.add(entryLine(p.kind(), e));
		}
		if (p.total() > entries.size()) {
			out.add(line(Segment.fixed("and " + (p.total() - entries.size()) + " more")));
		}
		return out;
	}

	/** The lines as plain text, one per line. */
	public static List<String> plainLines(UpstreamAlertPayload p) {
		return lines(p).stream().map(Line::plain).toList();
	}

	private static Line entryLine(UpstreamAlertKind kind, Entry e) {
		List<Segment> s = new ArrayList<>();
		s.add(Segment.supplied(e.itemName()));
		if (UpstreamAlertKind.NEW_COMPONENT == kind) {
			s.add(Segment.fixed(null == e.depthAfter() ? ": now followed" : ": now followed at depth " + e.depthAfter()));
			return line(s.toArray(new Segment[0]));
		}
		if (null != e.version()) {
			s.add(Segment.fixed(" "));
			s.add(Segment.supplied(e.version()));
		}
		if (UpstreamAlertKind.LINEAGE_HELD_ELSEWHERE == kind) {
			s.add(Segment.fixed(": "));
			s.add(Segment.supplied(e.documentName()));
			s.add(Segment.fixed(" was not stored"));
		} else if (UpstreamAlertKind.DRIFT_ADAPTED == kind) {
			s.add(Segment.fixed(": " + drift(e.driftKind()) + ", " + depth(e.depthBefore(), e.depthAfter())));
		} else {
			s.add(Segment.fixed(": held, " + drift(e.driftKind())));
		}
		return line(s.toArray(new Segment[0]));
	}

	private static String drift(UpstreamDriftKind kind) {
		if (null == kind) return "does not fit";
		return switch (kind) {
			case UNPLACEABLE -> "the version cannot be placed on a line";
			case NUMBERING_RESTART -> "the numbering restarted";
			case SHAPE_CHANGE -> "the shape of the versions changed";
		};
	}

	private static String depth(Integer before, Integer after) {
		if (null == before || null == after || before.equals(after)) return "depth unchanged";
		return "depth " + before + " to " + after;
	}

	private static Line line(Segment... segments) {
		List<Segment> l = new ArrayList<>();
		for (Segment s : segments) {
			if (null != s.text()) l.add(s);
		}
		return new Line(List.copyOf(l));
	}

	/** HIGH for what holds releases or stops a source, as the seat event; MEDIUM, the next lower value, for the rest. */
	public static NotificationSeverity severity(UpstreamAlertPayload p) {
		UpstreamAlertKind kind = null == p ? null : p.kind();
		if (null == kind) return NotificationSeverity.HIGH;
		return switch (kind) {
			case DRIFT_HELD, SOURCE_FAILING -> NotificationSeverity.HIGH;
			case DRIFT_ADAPTED, NEW_COMPONENT, LINEAGE_HELD_ELSEWHERE -> NotificationSeverity.MEDIUM;
		};
	}

	/**
	 * The payload's fields for the CEL activation and the log sink's records: event.kind, event.source,
	 * event.sourceName, event.follow, event.run, event.sync, event.entries, event.total, event.failures,
	 * event.failure. Supplied values are cut; they are data in both places (JSON values, CEL strings).
	 */
	public static void populate(Map<String, Object> m, UpstreamAlertPayload p) {
		if (null == p) return;
		m.put("kind", null == p.kind() ? null : p.kind().name());
		m.put("source", null == p.source() ? null : p.source().toString());
		m.put("sourceName", cut(p.sourceName()));
		m.put("follow", null == p.follow() ? null : p.follow().toString());
		m.put("run", null == p.run() ? null : p.run().toString());
		m.put("sync", null == p.sync() ? null : p.sync().toString());
		List<Map<String, Object>> entries = new ArrayList<>();
		if (null != p.entries()) {
			for (Entry e : p.entries()) {
				if (null == e) continue;
				Map<String, Object> em = new HashMap<>();
				em.put("itemName", cut(e.itemName()));
				em.put("version", cut(e.version()));
				em.put("driftKind", null == e.driftKind() ? null : e.driftKind().name());
				em.put("depthBefore", e.depthBefore());
				em.put("depthAfter", e.depthAfter());
				em.put("documentName", cut(e.documentName()));
				entries.add(em);
			}
		}
		m.put("entries", entries);
		m.put("total", p.total());
		m.put("failures", p.failures());
		m.put("failure", p.failure());
	}
}
