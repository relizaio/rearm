/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.List;

/**
 * The text of a Teams card in its one rendering, card markdown (TPF-214 design 3.6). The sinks of
 * {@link TeamsAdaptiveCardFormatter} (a {@code TextBlock}, a fact title, a fact value) take this type, not a
 * {@code String}, so a payload value reaches a card only through {@link #value}, {@link #body} or {@link #link}, which
 * make it one line (a body keeps its lines), cut it and pass it through
 * {@link TeamsAdaptiveCardFormatter#escapeMarkdown}, so no inline link and no reference definition typed into a name
 * survives.
 *
 * <p>{@link #fixed} takes ReARM's own words only: a string literal, an enum name, a number, a uuid, a word of
 * {@link NotificationLabelProvider}, a fixed sentence or count of a render-support class, a date. Never a
 * {@code String} read from a payload: that is a value, even when ReARM wrote it.
 */
final class TeamsText {

	/** One piece: its markdown, and whether it is ReARM's own words ({@link #fixed}) or holds a value. */
	private record Piece(String markdown, boolean fixed) {}

	private final List<Piece> pieces = new ArrayList<>();

	TeamsText() {}

	/** ReARM's own words, unchanged. */
	TeamsText fixed(String text) {
		pieces.add(new Piece(null == text ? "" : text, true));
		return this;
	}

	/** A value cut at {@link CardText#MAX_VALUE} code points. */
	TeamsText value(String value) {
		return value(value, CardText.MAX_VALUE);
	}

	/** A value: one line, cut at {@code max} code points, then its links broken by the markdown escape. */
	TeamsText value(String value, int max) {
		pieces.add(new Piece(escape(valueText(value, max)), false));
		return this;
	}

	/** A stand-alone body: its lines kept ({@link CardText#lines}), cut at {@code max} code points, then escaped. */
	TeamsText body(String body, int max) {
		pieces.add(new Piece(escape(CardText.cut(CardText.lines(body), max)), false));
		return this;
	}

	/** A link labelled with a value cut at {@link CardText#MAX_VALUE} code points. */
	TeamsText link(String url, String label) {
		return link(url, label, CardText.MAX_VALUE);
	}

	/**
	 * A markdown link to {@link CardText#linkTarget} of {@code url}, labelled with the label as a value; the label alone
	 * as a value when the URL may not be linked. After the escape the label holds no {@code ](}, so the only
	 * destination in the link is the one written here.
	 */
	TeamsText link(String url, String label, int max) {
		String encoded = escape(valueText(label, max));
		String target = CardText.linkTarget(url);
		pieces.add(new Piece(null == target ? encoded : "[" + encoded + "](" + target + ")", false));
		return this;
	}

	/** Another text appended as it is: its pieces were made by their own entries and are not escaped again. */
	TeamsText append(TeamsText other) {
		pieces.addAll(other.pieces);
		return this;
	}

	/** The parts in order with the fixed {@code separator} between them. */
	static TeamsText join(String separator, List<TeamsText> parts) {
		TeamsText out = new TeamsText();
		for (int i = 0; i < parts.size(); i++) {
			if (i > 0) out.fixed(separator);
			out.append(parts.get(i));
		}
		return out;
	}

	/**
	 * The pieces in order. The rule of the escape also holds across a seam: where one piece ends with {@code ]}, the
	 * next starts with {@code (} or {@code :}, and either of the two holds a value, a backslash is put between them.
	 * Empty pieces are passed over, so the seam is between the pieces that show.
	 */
	String markdown() {
		StringBuilder sb = new StringBuilder();
		Piece last = null;
		for (Piece p : pieces) {
			if (p.markdown().isEmpty()) continue;
			if (null != last && !(last.fixed() && p.fixed()) && last.markdown().endsWith("]")
					&& opensLinkTail(p.markdown().charAt(0))) {
				sb.append('\\');
			}
			sb.append(p.markdown());
			last = p;
		}
		return sb.toString();
	}

	/** The one call of the markdown escape: every value passes here once, and nothing else does. */
	private static String escape(String text) {
		return TeamsAdaptiveCardFormatter.escapeMarkdown(text);
	}

	private static boolean opensLinkTail(char c) {
		return '(' == c || ':' == c;
	}

	private static String valueText(String value, int max) {
		return CardText.cut(CardText.oneLine(value), max);
	}
}
