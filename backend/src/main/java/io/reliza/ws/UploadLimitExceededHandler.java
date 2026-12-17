/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.apache.tomcat.util.http.fileupload.impl.FileCountLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.SizeLimitExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.reliza.common.Utils;

/**
 * Answers a multipart request over an upload limit with a fixed 413 (tasks PFA-3 and the multipart part limits).
 *
 * <p>The DispatcherServlet resolves a multipart request before it looks up a handler; the container refuses a body
 * or a part over a limit there and Spring raises {@link MaxUploadSizeExceededException}. The stock resolver answers
 * it with {@code sendError(413)}, which makes the container dispatch the request to /error: there the browser chain
 * answered 401 with a Bearer challenge in the task's reproduction (and a key client sent the whole upload again), and
 * in the test rig the dispatch fails on the same parse and the container writes its own HTML page. This handler
 * returns the 413 itself, so no error dispatch starts: no security chain, matcher or permit list is involved, and
 * every request refused by a filter on its REQUEST dispatch is refused exactly as before.
 *
 * <p>The advice has no selector on purpose: the exception is raised while there is no handler yet, and an advice
 * limited by type or package does not apply then. It handles this one exception type and nothing else.
 *
 * <p>Spring maps every container refusal whose text speaks of a limit to {@link MaxUploadSizeExceededException},
 * not only the byte size limits ({@code spring.servlet.multipart.max-file-size} / {@code max-request-size}). Three
 * Tomcat limits that are not about the size of the files are told apart by the cause chain (see {@link #classify})
 * and answered with a GraphQL-shaped body: {@code {"errors":[{"message":...,"extensions":{"code":...}}]}}, which the
 * CLI prints verbatim. Its message is constant apart from the configured limit, which it names together with what to
 * do. A refusal over the byte size limits keeps the fixed {@link #BODY}, byte for byte, because the CLI recognises it
 * and prints its own size wording.
 *
 * <p>The answer follows {@link FirewallRejectionHandler}: application/json, no-store and a constant body. It reads
 * nothing from the request and puts nothing from the exception (its text, the size sent) into the answer or the log.
 */
@ControllerAdvice
public class UploadLimitExceededHandler {

	private static final Logger log = LoggerFactory.getLogger(UploadLimitExceededHandler.class);

	/** The fixed answer over the byte size limits. Nothing of the request or the configured limit is echoed. */
	static final String BODY = "{\"message\":\"Request exceeds the upload limit\"}";

	/** How deep the cause chain is searched; it is two or three links deep in practice. */
	private static final int MAX_CAUSE_DEPTH = 16;

	/**
	 * The text with which Tomcat's form data refusal names its limit. Tomcat raises that refusal as a plain
	 * IllegalStateException; this attribute name is the one stable part of its text.
	 */
	private static final String MAX_POST_SIZE = "maxPostSize";

	/** The Tomcat multipart limits that are not about the size of the uploaded files; the name is the answer's code. */
	public enum PartLimit {
		/** {@code server.tomcat.max-part-count}: every part of the request, file or not. */
		PART_COUNT_LIMIT,
		/** {@code server.tomcat.max-part-header-size}: the headers of one part, the file name among them. */
		PART_HEADER_LIMIT,
		/** {@code server.tomcat.max-http-form-post-size}: the parts that are not files, as names and values. */
		FORM_DATA_LIMIT
	}

	private final ObjectProvider<TomcatServerProperties> tomcatProperties;
	private final ObjectProvider<MultipartProperties> multipartProperties;

	public UploadLimitExceededHandler(ObjectProvider<TomcatServerProperties> tomcatProperties,
			ObjectProvider<MultipartProperties> multipartProperties) {
		this.tomcatProperties = tomcatProperties;
		this.multipartProperties = multipartProperties;
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<String> uploadLimitExceeded(MaxUploadSizeExceededException e) {
		TomcatServerProperties tomcat = tomcatProperties.getIfAvailable(TomcatServerProperties::new);
		MultipartProperties multipart = multipartProperties.getIfAvailable(MultipartProperties::new);
		PartLimit limit = classify(e, bytes(tomcat.getMaxPartHeaderSize()), bytes(multipart.getMaxRequestSize()));
		String body;
		if (null == limit) {
			log.debug("Multipart request refused: over the upload limit");
			body = BODY;
		} else {
			log.debug("Multipart request refused: {}", limit.name());
			body = partLimitBody(limit, message(limit, tomcat));
		}
		return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
				.contentType(MediaType.APPLICATION_JSON)
				.cacheControl(CacheControl.noStore())
				.body(body);
	}

	/**
	 * Which part limit refused the request, or null for the byte size limits and anything else. Tomcat 11 refuses
	 * <ul>
	 * <li>too many parts with {@link FileCountLimitExceededException}, wrapped in {@link InvalidParameterException};</li>
	 * <li>a part's headers over the limit with {@link SizeLimitExceededException} whose permitted size is that limit
	 *     (the request size refusal is the same class, with max-request-size as its permitted size);</li>
	 * <li>the non-file parts over maxPostSize with a plain IllegalStateException that names maxPostSize.</li>
	 * </ul>
	 */
	static PartLimit classify(Throwable e, long partHeaderSizeBytes, long maxRequestSizeBytes) {
		Throwable t = e;
		for (int depth = 0; null != t && depth < MAX_CAUSE_DEPTH; depth++, t = t.getCause()) {
			if (t instanceof FileCountLimitExceededException) {
				return PartLimit.PART_COUNT_LIMIT;
			}
			if (t instanceof SizeLimitExceededException s && partHeaderSizeBytes > 0
					&& s.getPermittedSize() == partHeaderSizeBytes && partHeaderSizeBytes != maxRequestSizeBytes) {
				return PartLimit.PART_HEADER_LIMIT;
			}
			if (t instanceof IllegalStateException && !(t instanceof InvalidParameterException)
					&& null != t.getMessage() && t.getMessage().contains(MAX_POST_SIZE)) {
				return PartLimit.FORM_DATA_LIMIT;
			}
		}
		return null;
	}

	/** The constant message of a part limit, naming the configured limit and what to do. */
	static String message(PartLimit limit, TomcatServerProperties tomcat) {
		return switch (limit) {
		case PART_COUNT_LIMIT -> "This request has more parts than the server accepts: at most " + tomcat.getMaxPartCount()
				+ " multipart parts per request (each uploaded file is one part, plus two for the request itself)."
				+ " Send fewer releases or artifacts per call, or ask the administrator to raise the part limit"
				+ " (Helm value max_upload_part_count).";
		case PART_HEADER_LIMIT -> "A part of this request has larger headers than the server accepts: at most "
				+ bytes(tomcat.getMaxPartHeaderSize()) + " bytes of headers per multipart part, the file name included."
				+ " Use shorter file names, or ask the administrator to raise the part header limit"
				+ " (server.tomcat.max-part-header-size).";
		case FORM_DATA_LIMIT -> "The non-file data of this request (the GraphQL operations and the file map) is larger than"
				+ " the server accepts: at most " + bytes(tomcat.getMaxHttpFormPostSize()) + " bytes."
				+ " Send fewer releases or artifacts per call, or ask the administrator to raise the form data limit"
				+ " (server.tomcat.max-http-form-post-size).";
		};
	}

	/** {@code {"errors":[{"message":<message>,"extensions":{"code":<limit>}}]}}. */
	static String partLimitBody(PartLimit limit, String message) {
		ObjectNode error = Utils.OM.createObjectNode();
		error.put("message", message);
		error.putObject("extensions").put("code", limit.name());
		ObjectNode root = Utils.OM.createObjectNode();
		ArrayNode errors = root.putArray("errors");
		errors.add(error);
		return root.toString();
	}

	private static long bytes(DataSize size) {
		return null == size ? -1 : size.toBytes();
	}
}
