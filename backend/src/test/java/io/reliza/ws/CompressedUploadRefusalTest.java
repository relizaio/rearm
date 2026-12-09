/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import io.reliza.common.Utils;
import io.reliza.ws.CompressedUploadException.Refusal;

/**
 * TPF-282 mutation round: the four refusals as the contract of the compressed upload writes them (architecture 3.9),
 * with the status number and the text of each written out here rather than read from the constants under test, and the
 * answer the advice gives for each. Plain JUnit.
 */
class CompressedUploadRefusalTest {

	private static final String LIMIT = "{\"message\":\"Request exceeds the upload limit after unpacking: the limit applies to the unpacked size of the files of one request\",\"code\":\"UNPACKED_SIZE_LIMIT\"}";
	private static final String INVALID = "{\"message\":\"A file sent with fileCompression GZIP is not one complete gzip stream\",\"code\":\"INVALID_GZIP\"}";
	private static final String MISPLACED = "{\"message\":\"fileCompression must be set in the variables of the request, in the same object as the uploaded file it describes, and a compressed file belongs to one object only\",\"code\":\"MISPLACED_MARKER\"}";
	private static final String CALLER = "{\"message\":\"A compressed upload needs a verified credential\",\"code\":\"CALLER_NOT_VERIFIED\"}";

	private final CompressedUploadRefusalHandler handler = new CompressedUploadRefusalHandler();

	@Test
	void eachRefusalHasItsStatusAndItsConstantBody() {
		assertEquals(4, Refusal.values().length, "four refusals");
		assertEquals(413, Refusal.UNPACKED_SIZE_LIMIT.status().value());
		assertEquals(400, Refusal.INVALID_GZIP.status().value());
		assertEquals(400, Refusal.MISPLACED_MARKER.status().value());
		assertEquals(401, Refusal.CALLER_NOT_VERIFIED.status().value());
		assertEquals(LIMIT, Refusal.UNPACKED_SIZE_LIMIT.body());
		assertEquals(INVALID, Refusal.INVALID_GZIP.body());
		assertEquals(MISPLACED, Refusal.MISPLACED_MARKER.body());
		assertEquals(CALLER, Refusal.CALLER_NOT_VERIFIED.body());
		for (Refusal r : Refusal.values()) {
			Map<?, ?> json = Utils.OM.readValue(r.body(), Map.class);
			assertEquals(2, json.size(), r + ": a message and a code, nothing else");
			assertEquals(r.name(), json.get("code"));
		}
	}

	@Test
	void theExceptionIsAMultipartExceptionNotTheWireLimitOne() {
		for (Refusal r : Refusal.values()) {
			CompressedUploadException e = new CompressedUploadException(r);
			assertSame(r, e.refusal());
			assertEquals("Compressed upload refused: " + r.name(), e.getMessage());
			assertInstanceOf(MultipartException.class, e);
			MultipartException asBase = e;
			assertFalse(asBase instanceof MaxUploadSizeExceededException, "the wire limit's advice must not answer for it");
			assertNull(e.getCause());
		}
	}

	@Test
	void theAdviceAnswersWithTheRefusalAsJsonAndNeverCachesIt() {
		for (Refusal r : Refusal.values()) {
			ResponseEntity<String> answer = handler.compressedUploadRefused(new CompressedUploadException(r));
			assertEquals(HttpStatus.valueOf(r.status().value()), answer.getStatusCode(), r.name());
			assertEquals(r.body(), answer.getBody(), r.name());
			assertEquals(MediaType.APPLICATION_JSON, answer.getHeaders().getContentType(), r.name());
			assertEquals("no-store", answer.getHeaders().getCacheControl(), r.name());
			if (Refusal.CALLER_NOT_VERIFIED == r) {
				assertEquals("Bearer realm=\"rearm\"", answer.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
				assertEquals(1, answer.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE).size());
			} else {
				assertNull(answer.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE), r.name() + ": no challenge");
			}
		}
		assertEquals(401, handler.compressedUploadRefused(new CompressedUploadException(Refusal.CALLER_NOT_VERIFIED)).getStatusCode().value());
		assertEquals(413, handler.compressedUploadRefused(new CompressedUploadException(Refusal.UNPACKED_SIZE_LIMIT)).getStatusCode().value());
	}
}
