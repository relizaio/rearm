/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartException;

/**
 * A multipart request that uses {@code fileCompression} refused by {@link CompressedUploadResolver} before any handler
 * exists (task TPF-281, decision D14). It carries one {@link Refusal} and nothing of the request: no file name, size or
 * configured limit. {@link CompressedUploadRefusalHandler} answers it.
 *
 * <p>Deliberately not a {@code MaxUploadSizeExceededException}: PFA-3's
 * {@link UploadLimitExceededHandler} keeps answering the wire limit alone, and neither advice answers for the other.
 */
public class CompressedUploadException extends MultipartException {

	private static final long serialVersionUID = 1L;

	/** The four refusals, each with its status and constant body (architecture 3.9). */
	public enum Refusal {
		UNPACKED_SIZE_LIMIT(HttpStatus.CONTENT_TOO_LARGE,
				"{\"message\":\"Request exceeds the upload limit after unpacking: the limit applies to the unpacked size of the files of one request\",\"code\":\"UNPACKED_SIZE_LIMIT\"}"),
		INVALID_GZIP(HttpStatus.BAD_REQUEST,
				"{\"message\":\"A file sent with fileCompression GZIP is not one complete gzip stream\",\"code\":\"INVALID_GZIP\"}"),
		MISPLACED_MARKER(HttpStatus.BAD_REQUEST,
				"{\"message\":\"fileCompression must be set in the variables of the request, in the same object as the uploaded file it describes, and a compressed file belongs to one object only\",\"code\":\"MISPLACED_MARKER\"}"),
		CALLER_NOT_VERIFIED(HttpStatus.UNAUTHORIZED,
				"{\"message\":\"A compressed upload needs a verified credential\",\"code\":\"CALLER_NOT_VERIFIED\"}");

		private final HttpStatus status;
		private final String body;

		Refusal(HttpStatus status, String body) {
			this.status = status;
			this.body = body;
		}

		public HttpStatus status() {
			return status;
		}

		/** The constant JSON answer: {@code message} and {@code code}, nothing of the request. */
		public String body() {
			return body;
		}
	}

	private final Refusal refusal;

	public CompressedUploadException(Refusal refusal) {
		super("Compressed upload refused: " + refusal.name());
		this.refusal = refusal;
	}

	public Refusal refusal() {
		return refusal;
	}
}
