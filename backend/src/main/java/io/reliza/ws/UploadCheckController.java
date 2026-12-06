/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The upload key check (TPF-280): the UI nginx asks this path, by an {@code auth_request} subrequest that carries the
 * client's {@code Authorization} header and no body, whether a large upload to {@link ProgrammaticGraphQlConfig#PATH}
 * may be read. The path is on the programmatic chain, so {@link RateLimitingFilter} counts the call in the caller's
 * bucket and {@link ProgrammaticAuthenticationFilter} verifies the credential exactly as it does for the upload path;
 * {@link UploadCheckFilter} hands a refusal to nginx in a form it can relay. This handler decides nothing: it is reached
 * only with a verified credential, and answers 204 with no body.
 */
@RestController
public class UploadCheckController {

	public static final String PATH = "/api/programmatic/upload/check";

	@GetMapping(PATH)
	public ResponseEntity<Void> check() {
		return ResponseEntity.noContent().build();
	}
}
