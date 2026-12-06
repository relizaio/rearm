/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import io.reliza.ws.CompressedUploadException.Refusal;

/**
 * Answers a refused compressed upload (task TPF-281, decision D14): the status and constant body of its
 * {@link Refusal}, {@code application/json} and {@code no-store}, and for {@link Refusal#CALLER_NOT_VERIFIED} the
 * challenge of the programmatic filter.
 *
 * <p>{@link CompressedUploadResolver} throws the exception while the DispatcherServlet resolves the multipart request,
 * before a handler exists, exactly where PFA-3's {@link UploadLimitExceededHandler} answers the wire limit; for that
 * reason this advice has no selector either. Nothing of the request, the configured limit or the sizes is echoed or
 * logged: one debug line with the refusal's name.
 */
@ControllerAdvice
public class CompressedUploadRefusalHandler {

	private static final Logger log = LoggerFactory.getLogger(CompressedUploadRefusalHandler.class);

	@ExceptionHandler(CompressedUploadException.class)
	public ResponseEntity<String> compressedUploadRefused(CompressedUploadException e) {
		Refusal refusal = e.refusal();
		log.debug("Compressed upload refused: {}", refusal.name());
		ResponseEntity.BodyBuilder answer = ResponseEntity.status(refusal.status())
				.contentType(MediaType.APPLICATION_JSON)
				.cacheControl(CacheControl.noStore());
		if (Refusal.CALLER_NOT_VERIFIED == refusal) {
			answer.header(HttpHeaders.WWW_AUTHENTICATE, ProgrammaticAuthenticationFilter.NO_CREDENTIAL_CHALLENGE);
		}
		return answer.body(refusal.body());
	}
}
