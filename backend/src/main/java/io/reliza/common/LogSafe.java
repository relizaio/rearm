/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;

/**
 * The bounded rendering of a request-derived string a log line writes (task TPF-24).
 *
 * <p>The rule on the credential paths (the token endpoint's grants and its Basic path, the device-code start and
 * revoke, the bearer verify, the Basic parse and lookup, the rate limiter on both chains, the download handlers' key
 * gate): no log line reached before a credential is verified writes a client-controlled string as sent. An
 * unverified value is written only (i) through {@link #text}, (ii) as
 * {@link CommonVariables.AuthHeaderParse#canonicalId()} (or the key service's refused identity built on it) for a
 * key-id text, (iii) as an exception's class name, never its message, (iv) as a length, a count or a hash, or (v) as
 * a fixed-vocabulary classification. In the classes on those paths every log argument that originates in a request
 * string (a header, a form value, a claim, a request target, an exception message a library built from request
 * bytes) takes one of these forms, verified at that line or not. The default layout writes the message unescaped,
 * so this helper, not the layout, is what bounds the line.
 */
public final class LogSafe {

	/** The longest rendering, in UTF-16 units, before the cut mark. */
	public static final int MAX_LENGTH = 256;

	private LogSafe() {}

	/**
	 * {@code -} for null; otherwise every UTF-16 unit outside printable ASCII (below 0x20 or above 0x7E) replaced by
	 * {@code ?}, and a result longer than {@value #MAX_LENGTH} units cut to that length with {@code ...} appended.
	 * Nothing else: no escaping, no quoting. An address, an issuer URL, a request target or a key id renders unchanged,
	 * so a line break, a tab, a control or a non-ASCII character never reaches the log.
	 */
	public static String text(String s) {
		if (s == null) return "-";
		int n = Math.min(s.length(), MAX_LENGTH);
		StringBuilder b = new StringBuilder(n + 3);
		for (int i = 0; i < n; i++) {
			char c = s.charAt(i);
			b.append(c < 0x20 || c > 0x7E ? '?' : c);
		}
		if (s.length() > MAX_LENGTH) b.append("...");
		return b.toString();
	}

	/** FDAW-364: how much of a text {@link #masked} scans for addresses, in UTF-16 units. */
	private static final int MASK_INPUT = 4096;
	/** FDAW-364: how far rule (q) of {@link #masked} looks for the closing quote of a quoted local part. */
	private static final int QUOTE_LOOKAHEAD = 130;
	/** FDAW-364: how far an address literal ({@code [192.0.2.1]}) may run before its closing bracket. */
	private static final int LITERAL_LOOKAHEAD = 64;
	/** FDAW-364: the most exception links {@link #failure} writes. */
	private static final int FAILURE_LINKS = 5;

	/**
	 * FDAW-364: an e-mail address as a log line may write it: {@code [} + the first 8 lower-case hex characters of
	 * SHA-256 over the UTF-8 bytes of the whole address lower-cased ({@link Locale#ROOT}) + {@code ]@} + the domain
	 * lower-cased, through {@link #text}. The domain is what follows the last {@code @} (always the unquoted one). A
	 * value without {@code @} is {@code [hash8]} alone; null is {@code -}. The hash is a correlation aid, not
	 * anonymity: anyone who can guess an address can confirm it.
	 */
	public static String address(String address) {
		if (address == null) return "-";
		String lower = address.toLowerCase(Locale.ROOT);
		int at = lower.lastIndexOf('@');
		if (at < 0) return "[" + hash8(lower) + "]";
		return "[" + hash8(lower) + "]@" + text(lower.substring(at + 1));
	}

	/**
	 * FDAW-364: {@code s} with every address-like run (an unquoted or quoted local part, an {@code @} and a domain or
	 * an address literal) replaced by its {@link #address} form, then through {@link #text}. Only the first
	 * {@value #MASK_INPUT} units are scanned; a longer input always ends with {@code ...}. The scan is linear and uses
	 * no regular expression (FDAW-364 architecture round 2, 3.2.2). It masks more than real addresses (the whole run
	 * {@code email=a@b.c}, {@code git@github.com}); that changes the hash, never shows a local part.
	 */
	public static String masked(String s) {
		if (s == null) return "-";
		String t = s.length() > MASK_INPUT ? s.substring(0, MASK_INPUT) : s;
		int n = t.length();
		StringBuilder out = new StringBuilder(n + 16);
		int copied = 0;
		int i = 0;
		while (i < n) {
			char c = t.charAt(i);
			if (c == '"') {
				// (q) a quoted local part, plain or JSON-escaped (\"..\")
				boolean esc = i - 1 >= copied && t.charAt(i - 1) == '\\';
				int start = esc ? i - 1 : i;
				int close = -1;
				int last = Math.min(n - 1, i + QUOTE_LOOKAHEAD);
				for (int k = i + 1; k <= last; k++) {
					char ck = t.charAt(k);
					if (ck == '\r' || ck == '\n') break;
					if (ck == '"' && (esc == (t.charAt(k - 1) == '\\'))) {
						close = k;
						break;
					}
				}
				if (close >= 0 && close + 1 < n && t.charAt(close + 1) == '@') {
					int de = domainEnd(t, close + 1);
					if (de >= 0) {
						int ls = walkBack(t, start, copied);
						out.append(t, copied, ls).append(address(t.substring(ls, de)));
						copied = i = de;
						continue;
					}
				}
				i++;
			} else if (c == '@') {
				// (a) an unquoted local part
				int de = domainEnd(t, i);
				if (de < 0) {
					i++;
					continue;
				}
				int ls;
				if (i - 1 >= copied && t.charAt(i - 1) == '"') {
					// fail safe: a closing quote (q) could not pair; take back to the nearest earlier quote
					int k = i - 1;
					while (k - 1 >= copied) {
						char ck = t.charAt(k - 1);
						if (ck == '\r' || ck == '\n') break;
						k--;
						if (ck == '"') break;
					}
					ls = walkBack(t, k, copied);
				} else {
					ls = walkBack(t, i, copied);
				}
				if (ls < i) {
					out.append(t, copied, ls).append(address(t.substring(ls, de)));
					copied = i = de;
				} else {
					i++;
				}
			} else {
				i++;
			}
		}
		out.append(t, copied, n);
		String r = text(out.toString());
		if (s.length() > MASK_INPUT && !r.endsWith("...")) r += "...";
		return r;
	}

	/**
	 * FDAW-364: an exception chain as one bounded line, without the stack trace: each link's class name, then
	 * {@code ": "} and its {@link #masked} message when it has one, joined with {@code " <- "}. The walk stops at a
	 * null cause, at a cause already seen, or after {@value #FAILURE_LINKS} links; {@code " <- ..."} marks a sixth
	 * link not already seen. Null is {@code -}.
	 */
	public static String failure(Throwable t) {
		if (t == null) return "-";
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		StringBuilder b = new StringBuilder();
		Throwable link = t;
		int links = 0;
		while (link != null && !seen.contains(link) && links < FAILURE_LINKS) {
			seen.add(link);
			if (links > 0) b.append(" <- ");
			b.append(link.getClass().getName());
			if (link.getMessage() != null) b.append(": ").append(masked(link.getMessage()));
			links++;
			link = link.getCause();
		}
		if (links == FAILURE_LINKS && link != null && !seen.contains(link)) b.append(" <- ...");
		return b.toString();
	}

	/** RFC 5322 atext, the backslash, and every char at or above U+0080. */
	private static boolean isLocal(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c >= 0x80
				|| "!#$%&'*+-/=?^_`{|}~.\\".indexOf(c) >= 0;
	}

	/**
	 * Extends a local part's start back over local chars, not before {@code copied}. A quoted word right before a
	 * dot ({@code "alice".smith}, {@code "alice"."smith"}) is taken whole: the walk jumps to its opening quote (the
	 * same {@value #QUOTE_LOOKAHEAD}-unit, no CR/LF bound as rule (q)) and goes on from there.
	 */
	private static int walkBack(String t, int ls, int copied) {
		while (true) {
			while (ls - 1 >= copied && isLocal(t.charAt(ls - 1))) ls--;
			if (!(ls - 2 >= copied && t.charAt(ls - 1) == '"' && ls < t.length() && t.charAt(ls) == '.')) return ls;
			// the opening quote is escaped as the closing one is (a JSON-escaped \"alice\".smith takes its backslash)
			boolean esc = t.charAt(ls - 2) == '\\';
			int open = -1;
			int stop = Math.max(copied, ls - 1 - QUOTE_LOOKAHEAD);
			for (int k = ls - 2; k >= stop; k--) {
				char ck = t.charAt(k);
				if (ck == '\r' || ck == '\n') break;
				if (ck == '"' && esc == (k - 1 >= copied && t.charAt(k - 1) == '\\')) {
					open = esc ? k - 1 : k;
					break;
				}
			}
			if (open < 0) return ls;
			ls = open;
		}
	}

	/** The end (exclusive) of the domain run after the {@code @} at {@code a}, or -1 when it is empty. */
	private static int domainEnd(String t, int a) {
		int n = t.length();
		int j = a + 1;
		if (j < n && t.charAt(j) == '[') {
			int last = Math.min(n - 1, j + LITERAL_LOOKAHEAD);
			for (int k = j + 1; k <= last; k++) {
				if (t.charAt(k) == ']') return k + 1;
			}
			return -1;
		}
		while (j < n) {
			char c = t.charAt(j);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '-'
					|| c >= 0x80) {
				j++;
			} else {
				break;
			}
		}
		while (j > a + 1 && (t.charAt(j - 1) == '.' || t.charAt(j - 1) == '-')) j--;
		return j > a + 1 ? j : -1;
	}

	private static String hash8(String lower) {
		try {
			byte[] d = MessageDigest.getInstance("SHA-256").digest(lower.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(d, 0, 4);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is missing from the JDK", e);
		}
	}
}
