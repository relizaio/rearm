/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;

/**
 * TPF-287 D14: since the programmatic chain claims the error dispatch of the upload key check, the chain's own filters
 * must do nothing on it, so a fault of the check is answered by the container (its status, the marker set before the
 * fault) and not rewritten, counted or challenged a second time. Each filter is pinned on its own, with an error
 * dispatch whose own path is the check path, the case the filter's path test alone would let through (in the container
 * the own path of an error dispatch is the error page's, which that path test keeps out too).
 */
class UploadCheckErrorDispatchFiltersTest {

	private static MockHttpServletRequest request(boolean errorDispatch) {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", UploadCheckController.PATH);
		req.setRequestURI(UploadCheckController.PATH);
		req.setServletPath(UploadCheckController.PATH);
		if (errorDispatch) {
			req.setDispatcherType(DispatcherType.ERROR);
			req.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, UploadCheckController.PATH);
			req.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
		}
		return req;
	}

	private static MockHttpServletResponse run(OncePerRequestFilter filter, MockHttpServletRequest req, MockFilterChain chain) throws Exception {
		MockHttpServletResponse resp = new MockHttpServletResponse();
		filter.doFilter(req, resp, chain);
		return resp;
	}

	@Test
	void theAuthenticationFilterDoesNothingOnTheErrorDispatchOfTheCheck() throws Exception {
		ProgrammaticAuthenticationFilter f = new ProgrammaticAuthenticationFilter(null, null, null, null, null);

		MockFilterChain control = new MockFilterChain();
		MockHttpServletResponse refused = run(f, request(false), control);
		assertEquals(401, refused.getStatus(), "control: the same request as an ordinary dispatch is refused");
		assertNotNull(refused.getHeader(HttpHeaders.WWW_AUTHENTICATE), "control: with its challenge");
		assertNull(control.getRequest(), "control: and does not reach the chain");

		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse resp = run(f, request(true), chain);
		assertNotNull(chain.getRequest(), "the error dispatch reaches the rest of the chain");
		assertEquals(200, resp.getStatus(), "no refusal is written on the error dispatch");
		assertNull(resp.getHeader(HttpHeaders.WWW_AUTHENTICATE), "no challenge on the error dispatch");
		assertEquals("", resp.getContentAsString(), "no body on the error dispatch");
	}

	@Test
	void theUploadCheckFilterDoesNothingOnTheErrorDispatchOfTheCheck() throws Exception {
		UploadCheckFilter f = new UploadCheckFilter();

		MockFilterChain control = new MockFilterChain();
		MockHttpServletResponse marked = run(f, request(false), control);
		assertEquals(UploadCheckFilter.MARKER_VALUE, marked.getHeader(UploadCheckFilter.MARKER_HEADER), "control: the ordinary dispatch gets the marker");
		assertNotNull(control.getRequest(), "control: and reaches the chain");

		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse resp = run(f, request(true), chain);
		assertNotNull(chain.getRequest(), "the error dispatch reaches the rest of the chain");
		assertNull(resp.getHeader(UploadCheckFilter.MARKER_HEADER), "the marker was set before the fault, not again on the error dispatch");
		assertNull(resp.getHeader(UploadCheckFilter.REFUSAL_STATUS_HEADER), "no refusal header on the error dispatch");
		assertEquals(200, resp.getStatus(), "the status is not touched on the error dispatch");
	}
}
