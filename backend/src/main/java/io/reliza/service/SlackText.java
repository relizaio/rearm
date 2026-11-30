/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.List;

/**
 * The text of a Slack card, kept in two renderings (TPF-214 design 3.5): {@link #plain()} for a {@code plain_text}
 * object (the header), {@link #mrkdwn()} for a mrkdwn object (sections, context elements, the top-level
 * {@code text}). The sinks of {@link SlackBlockKitFormatter} take this type, not a {@code String}, so a payload value
 * reaches a card only through {@link #value}, {@link #body}, {@link #link} or {@link #url}, which make it one line,
 * cut it and, in the mrkdwn rendering, encode {@code &}, {@code <} and {@code >} as entities.
 *
 * <p>{@link #fixed} takes ReARM's own words only: a string literal, an enum name, a number, a uuid, a word of
 * {@link NotificationLabelProvider}, a fixed sentence or count of a render-support class, a date token. Never a
 * {@code String} read from a payload: that is a value, even when ReARM wrote it.
 */
final class SlackText {

	/** One piece, in both renderings. */
	private record Piece(String plain, String mrkdwn) {}

	private final List<Piece> pieces = new ArrayList<>();

	SlackText() {}

	/** ReARM's own words, the same in both renderings. */
	SlackText fixed(String text) {
		String t = null == text ? "" : text;
		pieces.add(new Piece(t, t));
		return this;
	}

	/** A value cut at {@link CardText#MAX_VALUE} code points. */
	SlackText value(String value) {
		return value(value, CardText.MAX_VALUE);
	}

	/** A value: one line, cut at {@code max} code points, then entity-encoded in the mrkdwn rendering. */
	SlackText value(String value, int max) {
		String v = valueText(value, max);
		pieces.add(new Piece(v, entities(v)));
		return this;
	}

	/** A stand-alone body: its lines kept ({@link CardText#lines}), cut at {@code max} code points, then encoded. */
	SlackText body(String body, int max) {
		String v = CardText.cut(CardText.lines(body), max);
		pieces.add(new Piece(v, entities(v)));
		return this;
	}

	/** A link labelled with a value cut at {@link CardText#MAX_VALUE} code points. */
	SlackText link(String url, String label) {
		return link(url, label, CardText.MAX_VALUE);
	}

	/**
	 * A link: in the mrkdwn rendering a link token to {@link CardText#linkTarget} of {@code url} labelled with the
	 * label as a value; the label alone as a value when the URL may not be linked, and in the plain rendering.
	 */
	SlackText link(String url, String label, int max) {
		String v = valueText(label, max);
		String encoded = entities(v);
		String target = CardText.linkTarget(url);
		pieces.add(new Piece(v, null == target ? encoded : "<" + target + "|" + encoded + ">"));
		return this;
	}

	/** A URL shown as a link: a link token without a label, or the URL as a value when it may not be linked. */
	SlackText url(String url) {
		String v = valueText(url, CardText.MAX_VALUE);
		String target = CardText.linkTarget(url);
		pieces.add(new Piece(v, null == target ? entities(v) : "<" + target + ">"));
		return this;
	}

	/** Another text appended as it is: its pieces were made by their own entries and are not encoded again. */
	SlackText append(SlackText other) {
		pieces.addAll(other.pieces);
		return this;
	}

	/** The parts in order with the fixed {@code separator} between them. */
	static SlackText join(String separator, List<SlackText> parts) {
		SlackText out = new SlackText();
		for (int i = 0; i < parts.size(); i++) {
			if (i > 0) out.fixed(separator);
			out.append(parts.get(i));
		}
		return out;
	}

	/** The rendering for a {@code plain_text} object: values one line and cut, nothing encoded. */
	String plain() {
		StringBuilder sb = new StringBuilder();
		for (Piece p : pieces) sb.append(p.plain());
		return sb.toString();
	}

	/** The rendering for a mrkdwn object: values one line, cut and entity-encoded; ReARM's links as tokens. */
	String mrkdwn() {
		StringBuilder sb = new StringBuilder();
		for (Piece p : pieces) sb.append(p.mrkdwn());
		return sb.toString();
	}

	/** The one call of the Slack entity encoder: every value passes here once, and nothing else does. */
	private static String entities(String text) {
		return SlackBlockKitFormatter.escapeMrkdwn(text);
	}

	private static String valueText(String value, int max) {
		return CardText.cut(CardText.oneLine(value), max);
	}
}
