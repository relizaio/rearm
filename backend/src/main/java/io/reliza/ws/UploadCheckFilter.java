/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs on the programmatic chain in front of {@link RateLimitingFilter}, on {@link UploadCheckController#PATH} only
 * (TPF-280). The UI nginx asks that path by {@code auth_request} before it reads a large upload, and relays a refusal
 * to the client from headers of the answer, because {@code auth_request} reads only the header of the answer and
 * passes a 2xx or a 401 only. This filter puts the answer of the limiter and of
 * {@link ProgrammaticAuthenticationFilter} into that form; it decides nothing itself.
 *
 * <ul>
 * <li>Every answer of the path carries {@link #MARKER_HEADER}: {@link #MARKER_VALUE}, so nginx can tell this backend's
 *     refusal from the 401 a backend without the endpoint gives for an unknown path.</li>
 * <li>A 401 or a 429 gets {@link #REFUSAL_STATUS_HEADER} with that status and, when the body is at most
 *     {@link #MAX_REFUSAL_BODY_BYTES} bytes of printable ASCII (0x20 to 0x7E), {@link #REFUSAL_BODY_HEADER} with the
 *     body; a longer body or one with any other byte is left out of the headers and logged, so no line break or
 *     control byte can reach a header. A 429 is then answered 401, the only refusal {@code auth_request} relays.</li>
 * <li>Any other status passes unchanged (a fault stays a fault, and nginx fails closed on it).</li>
 * <li>The body is copied to the response in every case, so a direct caller still reads it. An exception from the
 *     chain is not caught: the container answers it as a fault, never with a 2xx. The error dispatch of this path stays
 *     on the programmatic chain ({@code App.isUploadCheckErrorDispatch}, TPF-287 D14), so that fault, and a status sent
 *     with {@code sendError}, reach nginx with their own status (500 for an exception) and the marker, not as a 401.</li>
 * </ul>
 * Not a Spring component on purpose: it is registered on the programmatic chain only. It matches its path with the
 * matcher type the chain is built from, on the parsed and decoded request path, so every spelling the chain claims
 * for the path is handled here too.
 */
@Slf4j
public class UploadCheckFilter extends OncePerRequestFilter {

	public static final String MARKER_HEADER = "X-Rearm-Upload-Check";
	public static final String MARKER_VALUE = "1";
	public static final String REFUSAL_STATUS_HEADER = "X-Rearm-Refusal-Status";
	public static final String REFUSAL_BODY_HEADER = "X-Rearm-Refusal-Body";
	public static final int MAX_REFUSAL_BODY_BYTES = 1024;

	private static final int FIRST_PRINTABLE = 0x20;
	private static final int LAST_PRINTABLE = 0x7E;

	private static final RequestMatcher CHECK_PATH = PathPatternRequestMatcher.withDefaults().matcher(UploadCheckController.PATH);

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !CHECK_PATH.matches(request);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		response.setHeader(MARKER_HEADER, MARKER_VALUE);
		ContentCachingResponseWrapper cached = new ContentCachingResponseWrapper(response);
		chain.doFilter(request, cached);
		int status = cached.getStatus();
		if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.TOO_MANY_REQUESTS.value()) {
			cached.setHeader(REFUSAL_STATUS_HEADER, String.valueOf(status));
			byte[] body = cached.getContentAsByteArray();
			if (isRelayable(body)) {
				cached.setHeader(REFUSAL_BODY_HEADER, new String(body, StandardCharsets.US_ASCII));
			} else {
				log.warn("Upload check: the refusal body ({} bytes, status {}) is over {} bytes or not printable ASCII; {} left out",
						body.length, status, MAX_REFUSAL_BODY_BYTES, REFUSAL_BODY_HEADER);
			}
			if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
				cached.setStatus(HttpStatus.UNAUTHORIZED.value());
			}
		}
		cached.copyBodyToResponse();
	}

	/** At most {@link #MAX_REFUSAL_BODY_BYTES} bytes, each from 0x20 to 0x7E. */
	static boolean isRelayable(byte[] body) {
		if (body.length > MAX_REFUSAL_BODY_BYTES) {
			return false;
		}
		for (byte b : body) {
			int c = b & 0xFF;
			if (c < FIRST_PRINTABLE || c > LAST_PRINTABLE) {
				return false;
			}
		}
		return true;
	}
}
