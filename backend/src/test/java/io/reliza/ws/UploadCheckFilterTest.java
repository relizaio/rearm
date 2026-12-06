/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;

/**
 * TPF-280 T-1436: {@link UploadCheckFilter} alone, with mock request and response and a chain stub that writes the
 * answer the limiter or the authentication filter would. What reaches a relayed header is bounded and printable, a
 * fault passes unchanged, and the marker is on every answer of the check path and on nothing else.
 */
class UploadCheckFilterTest {

	/** A chain stub that answers with {@code status} and, when not null, {@code body} through the writer, as the filters do. */
	private static FilterChain answering(int status, byte[] body) {
		return (req, res) -> {
			HttpServletResponse r = (HttpServletResponse) res;
			r.setStatus(status);
			if (null != body) {
				r.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
				r.setContentType(MediaType.APPLICATION_JSON_VALUE);
				r.getOutputStream().write(body);
			}
		};
	}

	private record Run(MockHttpServletResponse response, boolean reachedChain) {}

	private static Run run(String path, int status, byte[] body) throws Exception {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
		req.setRequestURI(path);
		req.setServletPath(path);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		boolean[] reached = new boolean[1];
		FilterChain inner = answering(status, body);
		new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
			reached[0] = true;
			inner.doFilter(rq, rs);
		});
		return new Run(resp, reached[0]);
	}

	private static Run check(int status, byte[] body) throws Exception {
		return run(UploadCheckController.PATH, status, body);
	}

	/** {@code length} printable ASCII bytes, a JSON-ish text cycling through the printable range. */
	private static byte[] printable(int length) {
		byte[] b = new byte[length];
		for (int i = 0; i < length; i++) {
			b[i] = (byte) (0x20 + (i % (0x7F - 0x20)));
		}
		return b;
	}

	private static void assertMarker(MockHttpServletResponse r, String what) {
		assertEquals(UploadCheckFilter.MARKER_VALUE, r.getHeader(UploadCheckFilter.MARKER_HEADER), what + ": the marker");
		assertEquals(1, r.getHeaders(UploadCheckFilter.MARKER_HEADER).size(), what + ": one marker");
	}

	/** (a) a 401 with exactly 1024 printable bytes: both refusal headers, the body copied. */
	@Test
	void a401WithA1024ByteAsciiBodyIsRelayedWhole() throws Exception {
		byte[] body = printable(UploadCheckFilter.MAX_REFUSAL_BODY_BYTES);
		Run r = check(HttpStatus.UNAUTHORIZED.value(), body);
		assertTrue(r.reachedChain());
		assertEquals(401, r.response().getStatus());
		assertMarker(r.response(), "1024 bytes");
		assertEquals("401", r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
		assertEquals(new String(body, StandardCharsets.US_ASCII), r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
		assertArrayEquals(body, r.response().getContentAsByteArray(), "the body still reaches a direct caller");
		assertEquals("no-store", r.response().getHeader(HttpHeaders.CACHE_CONTROL), "the chain's own headers pass");
	}

	/** (a) the real refusal texts of the path fit, the limiter's included. */
	@Test
	void theRefusalTextsOfThePathAreRelayable() throws Exception {
		for (String text : new String[] { ProgrammaticAuthenticationFilter.NO_CREDENTIAL_BODY,
				ProgrammaticAuthenticationFilter.INVALID_CREDENTIAL_BODY, "{\"error\":\"Rate limit exceeded\"}" }) {
			Run r = check(HttpStatus.UNAUTHORIZED.value(), text.getBytes(StandardCharsets.US_ASCII));
			assertEquals(text, r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
		}
	}

	/** (b) a 401 with 1025 bytes: the status header, no body header, the body still copied. */
	@Test
	void a401WithA1025ByteBodyKeepsTheBodyOutOfTheHeaders() throws Exception {
		byte[] body = printable(UploadCheckFilter.MAX_REFUSAL_BODY_BYTES + 1);
		Run r = check(HttpStatus.UNAUTHORIZED.value(), body);
		assertEquals(401, r.response().getStatus());
		assertMarker(r.response(), "1025 bytes");
		assertEquals("401", r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
		assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
		assertArrayEquals(body, r.response().getContentAsByteArray());
	}

	/** (c) a 401 whose body holds one byte outside 0x20-0x7E, at either end of the range and beyond: no body header. */
	@Test
	void a401WithAByteOutsideThePrintableRangeKeepsTheBodyOutOfTheHeaders() throws Exception {
		for (int bad : new int[] { 0x00, 0x0A, 0x0D, 0x09, 0x1F, 0x7F, 0x80, 0xC3, 0xFF }) {
			byte[] body = "{\"error\":\"x\"}".getBytes(StandardCharsets.US_ASCII);
			body = Arrays.copyOf(body, body.length + 1);
			body[body.length - 1] = (byte) bad;
			Run r = check(HttpStatus.UNAUTHORIZED.value(), body);
			String what = "byte 0x" + Integer.toHexString(bad);
			assertEquals(401, r.response().getStatus(), what);
			assertMarker(r.response(), what);
			assertEquals("401", r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER), what);
			assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER), what);
			assertArrayEquals(body, r.response().getContentAsByteArray(), what);
		}
	}

	/** The limiter's 429 is handed to nginx as a 401 carrying the real status and body; its Retry-After stays. */
	@Test
	void a429IsAnswered401WithTheRealStatusAndBodyInHeaders() throws Exception {
		byte[] body = "{\"error\":\"Rate limit exceeded\"}".getBytes(StandardCharsets.US_ASCII);
		MockHttpServletRequest req = new MockHttpServletRequest("GET", UploadCheckController.PATH);
		req.setRequestURI(UploadCheckController.PATH);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
			HttpServletResponse r = (HttpServletResponse) rs;
			r.setHeader(HttpHeaders.RETRY_AFTER, "7");
			r.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			r.setContentType(MediaType.APPLICATION_JSON_VALUE);
			r.getWriter().write(new String(body, StandardCharsets.US_ASCII));
		});
		assertEquals(401, resp.getStatus());
		assertMarker(resp, "429");
		assertEquals("429", resp.getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
		assertEquals(new String(body, StandardCharsets.US_ASCII), resp.getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
		assertEquals("7", resp.getHeader(HttpHeaders.RETRY_AFTER));
		assertArrayEquals(body, resp.getContentAsByteArray());
	}

	/** (d) a 500 with a body: status unchanged, the marker only, the body copied. */
	@Test
	void aFaultPassesUnchangedWithTheMarkerOnly() throws Exception {
		byte[] body = "{\"error\":\"boom\"}".getBytes(StandardCharsets.US_ASCII);
		for (int status : new int[] { 500, 400, 403, 405, 503 }) {
			Run r = check(status, body);
			assertEquals(status, r.response().getStatus());
			assertMarker(r.response(), "status " + status);
			assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER), "status " + status);
			assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER), "status " + status);
			assertArrayEquals(body, r.response().getContentAsByteArray(), "status " + status);
		}
	}

	/** (e) a 204: the marker only, no body. */
	@Test
	void anAdmittedCheckCarriesTheMarkerOnly() throws Exception {
		Run r = check(HttpStatus.NO_CONTENT.value(), null);
		assertEquals(204, r.response().getStatus());
		assertMarker(r.response(), "204");
		assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
		assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
		assertEquals(0, r.response().getContentAsByteArray().length);
	}

	/** A request on another path, the neighbours and the upload path included: the filter does not run. */
	@Test
	void theFilterDoesNotRunOnAnotherPath() throws Exception {
		for (String path : new String[] { ProgrammaticGraphQlConfig.PATH, "/api/programmatic/upload/other", "/api/programmatic/upload",
				"/api/programmatic/upload/check/x", ProgrammaticTokenController.PATH, "/graphql" }) {
			Run r = run(path, HttpStatus.UNAUTHORIZED.value(), "{\"error\":\"x\"}".getBytes(StandardCharsets.US_ASCII));
			assertTrue(r.reachedChain(), path);
			assertNull(r.response().getHeader(UploadCheckFilter.MARKER_HEADER), path + ": no marker");
			assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER), path);
			assertNull(r.response().getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER), path);
		}
	}

	/** The percent-encoded spelling the chain claims is handled here too (decoded servlet path, as the container hands it on). */
	@Test
	void anEncodedSpellingOfTheCheckPathIsHandled() throws Exception {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/programmatic/upload/%63heck");
		req.setRequestURI("/api/programmatic/upload/%63heck");
		req.setServletPath(UploadCheckController.PATH);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		new UploadCheckFilter().doFilter(req, resp, answering(HttpStatus.UNAUTHORIZED.value(), "{}".getBytes(StandardCharsets.US_ASCII)));
		assertMarker(resp, "encoded");
		assertEquals("401", resp.getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
	}

	/** An exception from the chain is not turned into an answer: it propagates, and nothing was copied as a 2xx. */
	@Test
	void anExceptionFromTheChainPropagates() throws Exception {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", UploadCheckController.PATH);
		req.setRequestURI(UploadCheckController.PATH);
		MockHttpServletResponse resp = new MockHttpServletResponse();
		IOException thrown = new IOException("backend fault");
		IOException caught = null;
		try {
			new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
				rs.getOutputStream().write("partial".getBytes(StandardCharsets.US_ASCII));
				throw thrown;
			});
		} catch (IOException e) {
			caught = e;
		}
		assertEquals(thrown, caught);
		assertFalse(resp.isCommitted(), "nothing was committed for the container to keep");
		assertEquals(0, resp.getContentAsByteArray().length, "no body copied");
	}

	/** A private fault type: no catch of a named JDK type may swallow what the chain throws. */
	private static final class ChainFault extends RuntimeException {
		private static final long serialVersionUID = 1L;

		ChainFault(String message) {
			super(message);
		}

		/** Throws any throwable from a lambda that declares only IOException and ServletException. */
		@SuppressWarnings("unchecked")
		static <T extends Throwable> void sneaky(Throwable t) throws T {
			throw (T) t;
		}
	}

	/** Runs the filter on the check path with a chain that throws {@code fault} after writing {@code partial}; returns what comes out. */
	private static Throwable thrownBy(Throwable fault, String partial, MockHttpServletResponse resp) {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", UploadCheckController.PATH);
		req.setRequestURI(UploadCheckController.PATH);
		return assertThrows(Throwable.class, () -> new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
			if (null != partial) {
				rs.getOutputStream().write(partial.getBytes(StandardCharsets.US_ASCII));
			}
			ChainFault.<RuntimeException>sneaky(fault);
		}), "an exception from the chain reaches the container, never a 2xx");
	}

	/**
	 * TPF-287 round 2 (T-1): a RuntimeException from the chain (a failed lookup in the limiter, in the authentication filter
	 * or in the database) must come out of the filter as the same instance, before or after a partial write; a catch of that
	 * type that sets a 204 or only logs it would turn a fault into the 2xx nginx reads as a yes.
	 */
	@Test
	void aRuntimeExceptionFromTheChainPropagatesAsTheSameInstance() {
		for (RuntimeException fault : new RuntimeException[] { new IllegalStateException("lookup failed"),
				new IllegalArgumentException("bad"), new NullPointerException("npe"), new UnsupportedOperationException("no"),
				new ChainFault("private") }) {
			for (String partial : new String[] { null, "partial" }) {
				MockHttpServletResponse resp = new MockHttpServletResponse();
				assertSame(fault, thrownBy(fault, partial, resp), fault.getClass().getSimpleName() + " after " + partial);
				assertEquals(200, resp.getStatus(), "the status was left as the chain had it, not set to a success");
				assertEquals(0, resp.getContentAsByteArray().length, "no body copied for a fault");
				assertFalse(resp.isCommitted(), "nothing committed for the container to keep");
				assertNull(resp.getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
				assertNull(resp.getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
			}
		}
	}

	/** Same for the other throwables a wider catch would take: a checked ServletException and an Error. */
	@Test
	void everyOtherThrowableFromTheChainPropagatesToo() {
		Throwable[] faults = { new ServletException("servlet fault"), new AssertionError("error"), new StackOverflowError(),
				new IOException("io fault") };
		for (Throwable fault : faults) {
			MockHttpServletResponse resp = new MockHttpServletResponse();
			assertSame(fault, thrownBy(fault, "partial", resp), fault.getClass().getSimpleName());
			assertEquals(200, resp.getStatus());
			assertEquals(0, resp.getContentAsByteArray().length);
		}
	}

	/** A fault after the chain had already refused (a 401 or a 429 on the way) is still a fault: no refusal headers, no rewrite. */
	@Test
	void aFaultAfterARefusalStatusIsNotRelayedAsARefusal() {
		for (int status : new int[] { 401, 429 }) {
			MockHttpServletRequest req = new MockHttpServletRequest("GET", UploadCheckController.PATH);
			req.setRequestURI(UploadCheckController.PATH);
			MockHttpServletResponse resp = new MockHttpServletResponse();
			ChainFault fault = new ChainFault("after " + status);
			ChainFault caught = assertThrows(ChainFault.class, () -> new UploadCheckFilter().doFilter(req, resp, (rq, rs) -> {
				HttpServletResponse r = (HttpServletResponse) rs;
				r.setStatus(status);
				r.getOutputStream().write("refused".getBytes(StandardCharsets.US_ASCII));
				throw fault;
			}));
			assertSame(fault, caught);
			assertEquals(status, resp.getStatus(), "a fault leaves the status as it was: the 429 is not rewritten");
			assertNull(resp.getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER));
			assertNull(resp.getHeader(UploadCheckFilter.REFUSAL_BODY_HEADER));
			assertEquals(0, resp.getContentAsByteArray().length);
		}
	}

	@Test
	void isRelayableBounds() {
		assertTrue(UploadCheckFilter.isRelayable(new byte[0]));
		assertTrue(UploadCheckFilter.isRelayable(printable(UploadCheckFilter.MAX_REFUSAL_BODY_BYTES)));
		assertFalse(UploadCheckFilter.isRelayable(printable(UploadCheckFilter.MAX_REFUSAL_BODY_BYTES + 1)));
		assertTrue(UploadCheckFilter.isRelayable(new byte[] { 0x20, 0x7E }));
		assertFalse(UploadCheckFilter.isRelayable(new byte[] { 0x1F }));
		assertFalse(UploadCheckFilter.isRelayable(new byte[] { 0x7F }));
	}
}
