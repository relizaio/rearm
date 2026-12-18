/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;

/**
 * TPF-287, mutation round 1: the wire contract of {@link UploadCheckFilter} with every name, value, status and path
 * written as a literal, never taken from the production constants (a test that reads an expected value from the
 * constant cannot fail when the constant changes, and the UI nginx of TPF-280 reads these exact texts), plus the
 * paths and methods the filter covers and the one log line it writes.
 */
class UploadCheckWireContractTest {

	private static final String CHECK = "/api/programmatic/upload/check";

	private static FilterChain answering(int status, byte[] body) {
		return (req, res) -> {
			HttpServletResponse r = (HttpServletResponse) res;
			r.setStatus(status);
			if (null != body) {
				r.getOutputStream().write(body);
			}
		};
	}

	private static MockHttpServletResponse run(String method, String path, int status, byte[] body) throws Exception {
		MockHttpServletRequest req = new MockHttpServletRequest(method, path);
		req.setRequestURI(path);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, resp, answering(status, body));
		return resp;
	}

	private static MockHttpServletResponse check(int status, byte[] body) throws Exception {
		return run("GET", CHECK, status, body);
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] filled(int length, char c) {
		byte[] b = new byte[length];
		Arrays.fill(b, (byte) c);
		return b;
	}

	private static void assertNoRefusalHeaders(MockHttpServletResponse r, String what) {
		assertNull(r.getHeader("X-Rearm-Refusal-Status"), what);
		assertNull(r.getHeader("X-Rearm-Refusal-Body"), what);
	}

	/** An admitted check: the marker header, spelled as nginx reads it, with the value 1, once, and nothing else of the contract. */
	@Test
	void anAdmittedCheckCarriesTheMarkerByItsLiteralNameAndValue() throws Exception {
		MockHttpServletResponse r = check(204, null);
		assertEquals(204, r.getStatus());
		assertEquals(List.of("1"), r.getHeaders("X-Rearm-Upload-Check"));
		assertEquals(0, r.getContentAsByteArray().length);
		assertNoRefusalHeaders(r, "an admitted check");
	}

	/** A 401 as the authentication filter answers it: the marker, the status header and the body header, by literal name. */
	@Test
	void aRefusalCarriesTheStatusAndBodyHeadersByTheirLiteralNames() throws Exception {
		byte[] body = ascii("{\"error\":\"invalid_token\"}");
		MockHttpServletResponse r = check(401, body);
		assertEquals(401, r.getStatus());
		assertEquals(List.of("1"), r.getHeaders("X-Rearm-Upload-Check"));
		assertEquals(List.of("401"), r.getHeaders("X-Rearm-Refusal-Status"));
		assertEquals(List.of("{\"error\":\"invalid_token\"}"), r.getHeaders("X-Rearm-Refusal-Body"));
		assertArrayEquals(body, r.getContentAsByteArray());
	}

	/** The limiter's 429: answered 401, the real status and the body in the two headers, Retry-After left alone. */
	@Test
	void aRateLimitedCheckIsA401WithTheRealStatusInTheLiteralHeader() throws Exception {
		byte[] body = ascii("{\"error\":\"Rate limit exceeded\"}");
		MockHttpServletRequest req = new MockHttpServletRequest("GET", CHECK);
		req.setRequestURI(CHECK);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
			HttpServletResponse r = (HttpServletResponse) rs;
			r.setHeader("Retry-After", "30");
			r.setStatus(429);
			r.getOutputStream().write(body);
		});
		assertEquals(401, resp.getStatus());
		assertEquals(List.of("1"), resp.getHeaders("X-Rearm-Upload-Check"));
		assertEquals(List.of("429"), resp.getHeaders("X-Rearm-Refusal-Status"));
		assertEquals(List.of("{\"error\":\"Rate limit exceeded\"}"), resp.getHeaders("X-Rearm-Refusal-Body"));
		assertEquals(List.of("30"), resp.getHeaders("Retry-After"));
		assertArrayEquals(body, resp.getContentAsByteArray());
	}

	/** The body goes into the header up to 1024 bytes and not one byte more: the numbers are the contract's, not the constant's. */
	@Test
	void theBodyHeaderTakesAtMost1024Bytes() throws Exception {
		for (int length : new int[] { 1, 1023, 1024 }) {
			MockHttpServletResponse r = check(401, filled(length, 'a'));
			assertEquals(new String(filled(length, 'a'), StandardCharsets.US_ASCII), r.getHeader("X-Rearm-Refusal-Body"), length + " bytes");
		}
		for (int length : new int[] { 1025, 1026, 2048, 4096 }) {
			MockHttpServletResponse r = check(401, filled(length, 'a'));
			assertEquals("401", r.getHeader("X-Rearm-Refusal-Status"), length + " bytes");
			assertNull(r.getHeader("X-Rearm-Refusal-Body"), length + " bytes");
			assertArrayEquals(filled(length, 'a'), r.getContentAsByteArray(), length + " bytes: the body is still answered");
		}
	}

	/** Space (0x20) and tilde (0x7E) are printable and relayed; 0x1F and 0x7F are not, and the body then stays out of the header. */
	@Test
	void thePrintableRangeIsFromSpaceToTildeInclusive() throws Exception {
		assertEquals(" ~ a ~ ", check(401, ascii(" ~ a ~ ")).getHeader("X-Rearm-Refusal-Body"));
		assertEquals("~", check(401, ascii("~")).getHeader("X-Rearm-Refusal-Body"));
		assertEquals(" ", check(401, ascii(" ")).getHeader("X-Rearm-Refusal-Body"));
		for (int bad : new int[] { 0x1F, 0x7F, 0x00, 0x80, 0xFF }) {
			byte[] body = { 'x', (byte) bad, 'y' };
			MockHttpServletResponse r = check(401, body);
			assertEquals("401", r.getHeader("X-Rearm-Refusal-Status"), "byte " + bad);
			assertNull(r.getHeader("X-Rearm-Refusal-Body"), "byte " + bad);
			assertArrayEquals(body, r.getContentAsByteArray(), "byte " + bad);
		}
	}

	/** Every status that is neither 401 nor 429 passes as it is with the marker and nothing of the refusal contract. */
	@Test
	void everyOtherStatusPassesUnchanged() throws Exception {
		byte[] body = ascii("{\"x\":1}");
		for (int status : new int[] { 200, 201, 204, 301, 302, 304, 400, 402, 403, 404, 405, 406, 408, 409, 410, 413, 415, 422, 428, 431,
				500, 501, 502, 503, 504 }) {
			MockHttpServletResponse r = check(status, 204 == status ? null : body);
			assertEquals(status, r.getStatus());
			assertEquals(List.of("1"), r.getHeaders("X-Rearm-Upload-Check"), "status " + status);
			assertNoRefusalHeaders(r, "status " + status);
			assertArrayEquals(204 == status ? new byte[0] : body, r.getContentAsByteArray(), "status " + status);
		}
	}

	/** The filter covers the check path for every method and with a query string, and the answer is the same. */
	@Test
	void theCheckPathIsCoveredForEveryMethodAndWithAQuery() throws Exception {
		for (String method : new String[] { "GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS" }) {
			MockHttpServletResponse r = run(method, CHECK, 401, ascii("{}"));
			assertEquals(List.of("1"), r.getHeaders("X-Rearm-Upload-Check"), method);
			assertEquals("401", r.getHeader("X-Rearm-Refusal-Status"), method);
		}
		MockHttpServletRequest req = new MockHttpServletRequest("GET", CHECK);
		req.setRequestURI(CHECK);
		req.setQueryString("a=b");
		MockHttpServletResponse resp = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, resp, answering(401, ascii("{}")));
		assertEquals(List.of("1"), resp.getHeaders("X-Rearm-Upload-Check"), "with a query string");
	}

	/** One path segment off, another case, a longer or shorter name, a sub path: not the check, so no marker and nothing relayed. */
	@Test
	void everyOtherPathIsLeftAlone() throws Exception {
		for (String path : new String[] { "/api/programmatic/upload/Check", "/api/programmatic/upload/CHECK", "/api/programmatic/upload/chec",
				"/api/programmatic/upload/checks", "/api/programmatic/upload/check/x", "/api/programmatic/upload/check.json",
				"/api/programmatic/upload/", "/api/programmatic/upload", "/api/programmatic/check", "/api/programmatic/upload/check/../other",
				"/api/programmatic/graphql", "/api/programmatic/token", "/api/programmatic/upload/other", "/api/upload/check", "/upload/check",
				"/graphql", "/", "/api/programmatic/v1/webhook/a/b", "/api/programmatic/artifact/x/download" }) {
			for (String method : new String[] { "GET", "POST" }) {
				MockHttpServletResponse r = run(method, path, 401, ascii("{\"error\":\"x\"}"));
				assertEquals(401, r.getStatus(), method + " " + path);
				assertNull(r.getHeader("X-Rearm-Upload-Check"), method + " " + path);
				assertNoRefusalHeaders(r, method + " " + path);
			}
		}
		MockHttpServletResponse limited = run("GET", "/api/programmatic/graphql", 429, ascii("{}"));
		assertEquals(429, limited.getStatus(), "a 429 on another path is not rewritten");
	}

	/** An in-memory appender on the filter's own logger; the level and the formatted message are what is read. */
	private static final class Captured extends AbstractAppender {
		private final List<LogEvent> events = new CopyOnWriteArrayList<>();

		Captured() {
			super("upload-check-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent event) {
			events.add(event.toImmutable());
		}
	}

	/** Without the application's logging configuration the level of a bare unit test is ERROR; it is set for the test and put back. */
	private static Level levelBefore;

	private static Captured listen() {
		Captured appender = new Captured();
		appender.start();
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(UploadCheckFilter.class);
		levelBefore = logger.getLevel();
		Configurator.setLevel(UploadCheckFilter.class.getName(), Level.DEBUG);
		logger.addAppender(appender);
		// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives DEBUG events (the
		// level set above) before any test asserts that a line is absent. The canary is dropped again.
		String canary = "fdaw312-canary-" + UUID.randomUUID();
		LogManager.getLogger(UploadCheckFilter.class).debug(canary);
		assertTrue(appender.events.removeIf(e -> canary.equals(e.getMessage().getFormattedMessage())),
				"no DEBUG event reaches the capture on UploadCheckFilter");
		return appender;
	}

	private static void unlisten(Captured appender) {
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(UploadCheckFilter.class);
		logger.removeAppender(appender);
		appender.stop();
		Configurator.setLevel(UploadCheckFilter.class.getName(), levelBefore);
	}

	/** A body that cannot go into a header is logged once, as a warning, by its length and the status; never by its text or the credential. */
	@Test
	void aBodyLeftOutOfTheHeadersIsLoggedByLengthAndStatusOnly() throws Exception {
		Captured appender = listen();
		try {
			byte[] longBody = filled(1025, 'q');
			MockHttpServletRequest req = new MockHttpServletRequest("GET", CHECK);
			req.setRequestURI(CHECK);
			req.addHeader("Authorization", "Basic c2VjcmV0LWtleS12YWx1ZQ==");
			new UploadCheckFilter().doFilter(req, new MockHttpServletResponse(), answering(401, longBody));
			assertEquals(1, appender.events.size(), "one line for a long body");
			LogEvent e = appender.events.get(0);
			assertEquals(Level.WARN, e.getLevel());
			assertEquals("Upload check: the refusal body (1025 bytes, status 401) is over 1024 bytes or not printable ASCII; "
					+ "X-Rearm-Refusal-Body left out", e.getMessage().getFormattedMessage());
			assertFalse(e.getMessage().getFormattedMessage().contains("qqq"), "the body text is not logged");
			assertFalse(e.getMessage().getFormattedMessage().contains("c2VjcmV0"), "the credential is not logged");

			appender.events.clear();
			byte[] control = { '{', 's', 'e', 'c', 'r', 'e', 't', 0x0A, '}' };
			new UploadCheckFilter().doFilter(req, new MockHttpServletResponse(), answering(429, control));
			assertEquals(1, appender.events.size(), "one line for a body with a control byte");
			assertEquals("Upload check: the refusal body (9 bytes, status 429) is over 1024 bytes or not printable ASCII; "
					+ "X-Rearm-Refusal-Body left out", appender.events.get(0).getMessage().getFormattedMessage());
		} finally {
			unlisten(appender);
		}
	}

	/** Nothing is logged for a body that is relayed, for an admitted check or for a fault. */
	@Test
	void nothingIsLoggedWhenTheBodyIsRelayedOrTheCheckIsNotARefusal() throws Exception {
		Captured appender = listen();
		try {
			check(401, ascii("{\"error\":\"invalid_token\"}"));
			check(401, filled(1024, 'a'));
			check(429, ascii("{\"error\":\"Rate limit exceeded\"}"));
			check(204, null);
			check(500, filled(2000, 'a'));
			check(500, new byte[] { 0x00 });
			run("GET", "/api/programmatic/graphql", 401, filled(2000, 'a'));
			assertTrue(appender.events.isEmpty(), "no log line: " + appender.events);
		} finally {
			unlisten(appender);
		}
	}

	/** The filter's own values replace what an earlier or later writer put under the same names: one value each, never a list. */
	@Test
	void theContractHeadersAreSetOnceNotAppended() throws Exception {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", CHECK);
		req.setRequestURI(CHECK);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		resp.setStatus(401);
		resp.setHeader("X-Rearm-Upload-Check", "0");
		new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
			HttpServletResponse r = (HttpServletResponse) rs;
			r.setHeader("X-Rearm-Refusal-Status", "999");
			r.setHeader("X-Rearm-Refusal-Body", "from the chain");
			r.setStatus(401);
			r.getOutputStream().write(ascii("{\"error\":\"x\"}"));
		});
		assertEquals(List.of("1"), resp.getHeaders("X-Rearm-Upload-Check"), "the marker, once, with the filter's value, and set on a response whose status was already an error");
		assertEquals(List.of("401"), resp.getHeaders("X-Rearm-Refusal-Status"));
		assertEquals(List.of("{\"error\":\"x\"}"), resp.getHeaders("X-Rearm-Refusal-Body"));
	}

	/** All 256 byte values, alone and inside a body: a byte is relayed exactly when it is 0x20 to 0x7E, and the header then holds that character. */
	@Test
	void everyByteValueIsClassifiedByTheLiteralRange() throws Exception {
		for (int v = 0; v < 256; v++) {
			boolean printable = v >= 0x20 && v <= 0x7E;
			assertEquals(printable, UploadCheckFilter.isRelayable(new byte[] { (byte) v }), "byte " + v + " alone");
			byte[] body = { '{', (byte) v, '}' };
			MockHttpServletResponse r = check(401, body);
			assertEquals(printable ? "{" + (char) v + "}" : null, r.getHeader("X-Rearm-Refusal-Body"), "byte " + v + " in a body");
			assertEquals("401", r.getHeader("X-Rearm-Refusal-Status"), "byte " + v);
			assertArrayEquals(body, r.getContentAsByteArray(), "byte " + v + ": the body is answered whole");
		}
	}

	/** A chain that writes, flushes and then answers by sendError or by setStatus leaves the headers and the status as the filter sets them. */
	@Test
	void aChainThatFlushesOrSendsAnErrorIsAnsweredTheSame() throws Exception {
		byte[] body = ascii("{\"error\":\"x\"}");
		MockHttpServletRequest req = new MockHttpServletRequest("GET", CHECK);
		req.setRequestURI(CHECK);
		MockHttpServletResponse flushed = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, flushed, (rq, rs) -> {
			HttpServletResponse r = (HttpServletResponse) rs;
			r.setStatus(401);
			r.getOutputStream().write(body);
			r.flushBuffer();
		});
		assertEquals(401, flushed.getStatus());
		assertEquals(List.of("1"), flushed.getHeaders("X-Rearm-Upload-Check"));
		assertEquals(List.of("401"), flushed.getHeaders("X-Rearm-Refusal-Status"));
		assertEquals(List.of("{\"error\":\"x\"}"), flushed.getHeaders("X-Rearm-Refusal-Body"));
		assertArrayEquals(body, flushed.getContentAsByteArray());

		MockHttpServletResponse errored = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, errored, (rq, rs) -> ((HttpServletResponse) rs).sendError(401));
		assertEquals(401, errored.getStatus());
		assertEquals(List.of("1"), errored.getHeaders("X-Rearm-Upload-Check"));
		assertEquals(List.of("401"), errored.getHeaders("X-Rearm-Refusal-Status"));
	}
}
