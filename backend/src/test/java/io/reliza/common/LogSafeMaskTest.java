/**
* Copyright 2019 - 2026 Reliza Incorporated. Licensed under MIT License.
* https://reliza.io
*/

package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import jakarta.mail.MessagingException;

/**
 * FDAW-364 architecture round 2, 4.1 cases 1 to 11: the e-mail address renderings of {@link LogSafe} ({@code address},
 * {@code masked}, {@code failure}). Plain JUnit, no Spring. The inputs in the design's tables are the strings'
 * characters; here they are Java literals.
 */
public class LogSafeMaskTest {

	/** 3.2.1: input to output. */
	private static final Map<String, String> ADDRESS = new LinkedHashMap<>();
	static {
		ADDRESS.put("alice.smith@example.com", "[7dcd3a39]@example.com");
		ADDRESS.put("Alice.Smith@Example.COM", "[7dcd3a39]@example.com");
		ADDRESS.put("bob@example.org", "[686b5e4c]@example.org");
		ADDRESS.put("jöse@example.com", "[408dcd55]@example.com");
		ADDRESS.put("\"alice smith\"@example.com", "[943475c5]@example.com");
		ADDRESS.put("\"a@b\"@example.com", "[4c23f530]@example.com");
		ADDRESS.put("no-at-sign", "[ec212403]");
	}

	/** 3.2.2: input to output; the round-2 rows (quoted, backslash, JSON-escaped, fail-safe) included. */
	private static final Map<String, String> MASKED = new LinkedHashMap<>();
	/** 3.2.2: the rows that come back unchanged (as {@code LogSafe.text} of the input). */
	private static final List<String> UNCHANGED = List.of("no address here", "a@", "@b", "the \"quote\"@");
	static {
		MASKED.put("550 5.1.1 <alice.smith@example.com>: Recipient address rejected",
				"550 5.1.1 <[7dcd3a39]@example.com>: Recipient address rejected");
		MASKED.put("to alice.smith@example.com, bob@example.org.", "to [7dcd3a39]@example.com, [686b5e4c]@example.org.");
		MASKED.put("{\"errors\":[{\"message\":\"bad to: bob@example.org\",\"field\":\"personalizations.0.to.0.email\"}]}",
				"{\"errors\":[{\"message\":\"bad to: [686b5e4c]@example.org\",\"field\":\"personalizations.0.to.0.email\"}]}");
		MASKED.put("a@[192.0.2.1]", "[4145d730]@[192.0.2.1]");
		MASKED.put("line1\r\njöse@example.com", "line1??[408dcd55]@example.com");
		MASKED.put("550 5.1.1 <\"alice smith\"@example.com>: Recipient address rejected",
				"550 5.1.1 <[943475c5]@example.com>: Recipient address rejected");
		MASKED.put("\"alice smith\"@example.com", "[943475c5]@example.com");
		MASKED.put("alice\\.smith@example.com", "[43f3fe69]@example.com");
		MASKED.put("\"a@b\"@example.com", "[4c23f530]@example.com");
		MASKED.put("\"al\\\"ice\"@example.com", "[923bf2b9]@example.com");
		MASKED.put("{\"message\":\"bad to: \\\"alice smith\\\"@example.com\"}", "{\"message\":\"bad to: [ca88e8a3]@example.com\"}");
		MASKED.put("say \"hi\" to bob@example.org", "say \"hi\" to [686b5e4c]@example.org");
		MASKED.put("note: \"" + "a".repeat(140) + "\"@example.com", "note: [eab2ed38]@example.com");
		MASKED.put("x\"@example.com", "[f0985961]@example.com");
		// functional review round 2 F-6 (ACCEPTED, fix applied): a quoted word next to a dot-atom word is taken whole
		MASKED.put("<\"alice\".\"smith\"@example.com>", "<[db30970e]@example.com>");
		MASKED.put("<\"alice\".smith@example.com>", "<[6dedb7d3]@example.com>");
		MASKED.put("{\"message\":\"bad to: \\\"alice\\\".smith@example.com\"}", "{\"message\":\"bad to: [17b3283c]@example.com\"}");
	}

	/** Fragments of a local part no masked output of case 2 may show. */
	private static final List<String> LOCAL_FRAGMENTS = List.of("alice", "smith", "al\\\"ice", "a@b", "aaaaaaaaaa");

	@Test
	public void case1AddressRendersHashAndDomain() {
		ADDRESS.forEach((in, out) -> assertEquals(out, LogSafe.address(in), in));
		assertEquals("-", LogSafe.address(null));
	}

	@Test
	public void case2MaskedReplacesEveryAddressLikeRun() {
		MASKED.forEach((in, out) -> {
			String r = LogSafe.masked(in);
			assertEquals(out, r, in);
			for (String f : LOCAL_FRAGMENTS) assertFalse(r.contains(f), in + " shows " + f + ": " + r);
		});
		for (String in : UNCHANGED) assertEquals(LogSafe.text(in), LogSafe.masked(in), in);
		assertEquals("-", LogSafe.masked(null));
	}

	@Test
	public void case3MaskedIsIdempotent() {
		List<String> inputs = new ArrayList<>(MASKED.keySet());
		inputs.addAll(UNCHANGED);
		for (String in : inputs) {
			String once = LogSafe.masked(in);
			assertEquals(once, LogSafe.masked(once), in);
		}
	}

	@Test
	public void case4NoAtSignIsPlainText() {
		assertEquals(LogSafe.text("plain text 203.0.113.7"), LogSafe.masked("plain text 203.0.113.7"));
	}

	@Test
	public void case5LongInputIsMaskedThenCut() {
		String r = LogSafe.masked("<alice.smith@example.com> " + "x".repeat(10_000));
		assertTrue(r.startsWith("<[7dcd3a39]@example.com> "), r);
		assertTrue(r.endsWith("..."), r);
		assertTrue(r.length() <= LogSafe.MAX_LENGTH + 3, "length " + r.length());
		assertFalse(r.contains("alice"), r);
	}

	@Test
	public void case6AddressPastTheMaskWindowIsCutAway() {
		String r = LogSafe.masked("x".repeat(5000) + " alice.smith@example.com");
		assertFalse(r.contains("alice"), r);
		assertTrue(r.endsWith("..."), r);
	}

	@Test
	public void case7HostileInputsReturnFast() {
		List<String> hostile = List.of("@".repeat(200_000), "a@".repeat(100_000), "a".repeat(200_000) + "@",
				"\"".repeat(200_000), "\"@".repeat(100_000), "\\\"".repeat(100_000), "a\"@a".repeat(70_000));
		for (String h : hostile) {
			String r = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> LogSafe.masked(h));
			assertFalse(r.contains("a@a"), h.substring(0, 8) + ": " + r);
		}
	}

	@Test
	public void case8FailureMasksEveryLink() {
		assertEquals("java.lang.RuntimeException: outer <[7dcd3a39]@example.com> <- java.lang.IllegalStateException: "
				+ "inner [686b5e4c]@example.org", LogSafe.failure(new RuntimeException("outer <alice.smith@example.com>",
						new IllegalStateException("inner bob@example.org"))));
	}

	@Test
	public void case9FailureOfNullMessageAndOfNull() {
		assertEquals("java.lang.IllegalStateException", LogSafe.failure(new IllegalStateException()));
		assertEquals("-", LogSafe.failure(null));
	}

	@Test
	public void case10FailureStopsAfterFiveLinksAndAtLoops() {
		Throwable deep = null;
		for (int i = 6; i >= 0; i--) deep = new RuntimeException("n" + i, deep);
		assertEquals("java.lang.RuntimeException: n0 <- java.lang.RuntimeException: n1 <- java.lang.RuntimeException: n2"
				+ " <- java.lang.RuntimeException: n3 <- java.lang.RuntimeException: n4 <- ...", LogSafe.failure(deep));

		RuntimeException a = new RuntimeException("a");
		RuntimeException b = new RuntimeException("b");
		a.initCause(b);
		b.initCause(a);
		assertEquals("java.lang.RuntimeException: a <- java.lang.RuntimeException: b", LogSafe.failure(a));

		RuntimeException[] ring = new RuntimeException[5];
		for (int i = 0; i < 5; i++) ring[i] = new RuntimeException("r" + i);
		for (int i = 0; i < 4; i++) ring[i].initCause(ring[i + 1]);
		ring[4].initCause(ring[0]);
		assertEquals("java.lang.RuntimeException: r0 <- java.lang.RuntimeException: r1 <- java.lang.RuntimeException: r2"
				+ " <- java.lang.RuntimeException: r3 <- java.lang.RuntimeException: r4", LogSafe.failure(ring[0]));
	}

	@Test
	public void case11FailureReachesJakartaMailNextException() {
		assertEquals("jakarta.mail.MessagingException: Invalid Addresses <- jakarta.mail.MessagingException: 550 5.1.1 "
				+ "<[7dcd3a39]@example.com>: Recipient address rejected",
				LogSafe.failure(new MessagingException("Invalid Addresses",
						new MessagingException("550 5.1.1 <alice.smith@example.com>: Recipient address rejected"))));
	}
}
