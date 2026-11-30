/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Text rules shared by the chat card builders (TPF-214 design 3.4): how a value is made one line, how it is cut,
 * and which link targets a card may carry. Static methods only and no Spring; it imports nothing from a
 * {@code saas} package, because the two chat formatters are shared with the open-source edition.
 *
 * <p>Nothing here encodes for a markup: each channel's builder ({@link SlackText}) does that after these rules.
 */
public final class CardText {

	/** What one value may contribute to a card, in code points. */
	public static final int MAX_VALUE = 300;
	/** What a headline composed around values may contribute, in code points. */
	public static final int MAX_HEADLINE = 600;
	/** A commit message, in code points. */
	public static final int MAX_COMMIT_MESSAGE = 200;
	/** A stand-alone body (a board message, a seat message), in code points. */
	public static final int MAX_BODY = 2900;

	private static final char LINE_SEPARATOR = '\u2028';
	private static final char PARAGRAPH_SEPARATOR = '\u2029';
	/** The characters {@link #linkTarget} percent-encodes: they end a Slack link token or a markdown destination. */
	private static final String LINK_DELIMITERS = " \"<>|\\^`{}()[]";

	private CardText() {}

	/** {@code value} cut to at most {@code maxCodePoints} code points, at a code-point boundary; null stays null. */
	public static String cut(String value, int maxCodePoints) {
		if (null == value || value.codePointCount(0, value.length()) <= maxCodePoints) return value;
		return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
	}

	/**
	 * {@code value} cut to at most {@code maxChars} UTF-16 characters (the unit of {@link String#length()}), for the
	 * limits a platform states: the first {@code maxChars} characters, less the last one when it is a high surrogate.
	 * The result is a prefix of the value, never longer than {@code maxChars}, and never ends in half a pair. Null
	 * stays null.
	 */
	public static String cutChars(String value, int maxChars) {
		if (null == value || value.length() <= maxChars) return value;
		int end = maxChars;
		if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
		return value.substring(0, end);
	}

	/**
	 * {@code value} on one line: every maximal run of control characters ({@link Character#isISOControl}) and of
	 * U+2028 and U+2029 becomes one space. Nothing else changes, nothing is trimmed. Null is the empty string.
	 */
	public static String oneLine(String value) {
		if (null == value) return "";
		StringBuilder out = new StringBuilder(value.length());
		boolean inRun = false;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (isBreaking(c)) {
				if (!inRun) out.append(' ');
				inRun = true;
			} else {
				out.append(c);
				inRun = false;
			}
		}
		return out.toString();
	}

	/**
	 * {@code value} as the lines of a stand-alone body: CR LF, a lone CR, U+2028 and U+2029 become LF; every other
	 * control character becomes a space; three or more LF in a row become two. Null is the empty string.
	 */
	public static String lines(String value) {
		if (null == value) return "";
		StringBuilder out = new StringBuilder(value.length());
		int feeds = 0;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			boolean feed;
			if ('\r' == c) {
				if (i + 1 < value.length() && '\n' == value.charAt(i + 1)) i++;
				feed = true;
			} else {
				feed = '\n' == c || LINE_SEPARATOR == c || PARAGRAPH_SEPARATOR == c;
			}
			if (feed) {
				if (feeds < 2) out.append('\n');
				feeds++;
				continue;
			}
			feeds = 0;
			out.append(Character.isISOControl(c) ? ' ' : c);
		}
		return out.toString();
	}

	/**
	 * The target a card may link to, or null when it may link to nothing: null or blank, a scheme other than
	 * {@code http://} or {@code https://} (compared without case), or a control character, U+2028 or U+2029
	 * anywhere. Otherwise the URL with each character that ends a Slack link token or a markdown destination (space,
	 * double quote, angle brackets, pipe, backslash, caret, backtick, braces, parentheses, square brackets) replaced
	 * by the percent-encoding of its UTF-8 bytes. Everything else, {@code %} and {@code &} included, is unchanged, so
	 * an encoded URL is not encoded twice.
	 */
	public static String linkTarget(String url) {
		if (null == url || url.isBlank()) return null;
		String lower = url.toLowerCase(Locale.ROOT);
		if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null;
		StringBuilder out = new StringBuilder(url.length());
		for (int i = 0; i < url.length(); i++) {
			char c = url.charAt(i);
			if (isBreaking(c)) return null;
			if (LINK_DELIMITERS.indexOf(c) >= 0) {
				for (byte b : String.valueOf(c).getBytes(StandardCharsets.UTF_8)) {
					out.append('%').append(String.format(Locale.ROOT, "%02X", b & 0xff));
				}
			} else {
				out.append(c);
			}
		}
		return out.toString();
	}

	private static boolean isBreaking(char c) {
		return Character.isISOControl(c) || LINE_SEPARATOR == c || PARAGRAPH_SEPARATOR == c;
	}
}
