/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import io.reliza.common.Utils;

/**
 * The Tomcat multipart limits that are not about the size of the files (part count, part header size, form data
 * size), through a real Tomcat with small limits: each is answered 413 with a GraphQL-shaped error that names the
 * configured limit and carries its code, a request at the part limit is accepted, and a request over the byte size
 * limit keeps the fixed answer of PFA-3. Before this change every one of them got that fixed size answer, so the CLI
 * told a caller with too many files that the request was too large.
 *
 * <p>The limits here differ from Tomcat's and ReARM's defaults, so an answer that names them proves the configured
 * value is read. {@link MultipartPartCountDefaultServerIntegrationTest} pins the default part count.
 */
@TestPropertySource(properties = { "spring.servlet.multipart.max-file-size=64KB",
		"spring.servlet.multipart.max-request-size=64KB", "server.tomcat.max-part-count=10",
		"server.tomcat.max-part-header-size=300B", "server.tomcat.max-http-form-post-size=8KB" })
class MultipartPartLimitServerIntegrationTest extends ProgrammaticArtifactDownloadTestBase {

	static final String PROGRAMMATIC_GRAPHQL = "/api/programmatic/graphql";
	private static final String UPLOAD_OPERATIONS = "{\"query\":\"mutation ($file: Upload!) { __typename }\","
			+ "\"variables\":{\"file\":null}}";
	private static final String UPLOAD_MAP = "{\"0\":[\"variables.file\"]}";
	/** Fresh addresses from 198.51.100.0/24 (documentation range), so no request shares a limiter bucket. */
	private static final AtomicInteger ADDRESSES = new AtomicInteger(101);

	static final String PART_COUNT_MESSAGE_10 = "This request has more parts than the server accepts: at most 10 multipart"
			+ " parts per request (each uploaded file is one part, plus two for the request itself). Send fewer releases or"
			+ " artifacts per call, or ask the administrator to raise the part limit (Helm value max_upload_part_count).";
	private static final String PART_HEADER_MESSAGE_300 = "A part of this request has larger headers than the server"
			+ " accepts: at most 300 bytes of headers per multipart part, the file name included. Use shorter file names,"
			+ " or ask the administrator to raise the part header limit (server.tomcat.max-part-header-size).";
	private static final String FORM_DATA_MESSAGE_8K = "The non-file data of this request (the GraphQL operations and"
			+ " the file map) is larger than the server accepts: at most 8192 bytes. Send fewer releases or artifacts per"
			+ " call, or ask the administrator to raise the form data limit (server.tomcat.max-http-form-post-size).";

	/** A multipart body as rearm-client-go builds it: operations, map, then the file parts in order. */
	record Multipart(String boundary, byte[] body) {
		String contentType() {
			return "multipart/form-data; boundary=" + boundary;
		}
	}

	/** operations, map and {@code files} file parts named 0..n-1 with the given file name and content. */
	static Multipart multipart(String operations, String map, int files, String fileName, byte[] content) throws Exception {
		String boundary = "parts-" + UUID.randomUUID();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		textPart(out, boundary, "operations", operations);
		textPart(out, boundary, "map", map);
		for (int i = 0; i < files; i++) {
			out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + i + "\"; filename=\"" + fileName
					+ "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
			out.write(content);
			out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
		}
		out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
		return new Multipart(boundary, out.toByteArray());
	}

	/** A request of {@code parts} parts in all: operations, map and parts - 2 small files. */
	static Multipart withParts(int parts) throws Exception {
		return multipart(UPLOAD_OPERATIONS, UPLOAD_MAP, parts - 2, "bom.json", "{}".getBytes(StandardCharsets.US_ASCII));
	}

	private static void textPart(ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
		out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
				.getBytes(StandardCharsets.UTF_8));
	}

	/** The multipart POST to the programmatic GraphQL endpoint, from a fresh address, with the given bearer token. */
	static HttpResponse<String> send(HttpClient http, int port, Multipart m, String token) throws Exception {
		HttpRequest r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PROGRAMMATIC_GRAPHQL))
				.header("X-Forwarded-For", "198.51.100." + ADDRESSES.getAndIncrement())
				.header(HttpHeaders.CONTENT_TYPE, m.contentType())
				.header(HttpHeaders.AUTHORIZATION, bearer(token))
				.POST(HttpRequest.BodyPublishers.ofByteArray(m.body())).build();
		return http.send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	/** 413, JSON, no-store, no challenge, and {"errors":[{"message":<message>,"extensions":{"code":<code>}}]}. */
	static void assertPartLimit413(HttpResponse<String> r, String code, String message, String what) throws Exception {
		assertStatus(413, r, what);
		assertEquals("application/json", header(r, HttpHeaders.CONTENT_TYPE), what);
		assertEquals("no-store", header(r, HttpHeaders.CACHE_CONTROL), what);
		assertNull(header(r, HttpHeaders.WWW_AUTHENTICATE), what + ": no challenge");
		JsonNode body = Utils.OM.readTree(r.body());
		assertEquals(1, body.size(), what + ": errors only, got " + r.body());
		JsonNode errors = body.get("errors");
		assertTrue(null != errors && errors.isArray() && 1 == errors.size(), what + ": one error, got " + r.body());
		assertEquals(message, errors.get(0).get("message").asText(), what);
		assertEquals(code, errors.get(0).get("extensions").get("code").asText(), what);
	}

	/** Not refused by a limit: GraphQL answered it. */
	static void assertAnsweredByGraphql(HttpResponse<String> r, String what) throws Exception {
		assertNotEquals(413, r.statusCode(), () -> what + ": " + r.body());
		JsonNode envelope = Utils.OM.readTree(r.body());
		assertTrue(envelope.has("data") || envelope.has("errors"), what + ": a GraphQL envelope, got " + r.body());
		assertTrue(!r.body().contains("PART_COUNT_LIMIT"), what + ": not the part limit, got " + r.body());
	}

	@Test
	void aRequestAtThePartLimitIsAccepted() throws Exception {
		assertAnsweredByGraphql(send(http, port, withParts(10), exchanged(w.orgKey())), "10 parts, limit 10");
	}

	@Test
	void aRequestOverThePartLimitIsAPartCountRefusalThatNamesTheLimit() throws Exception {
		String token = exchanged(w.orgKey());
		assertPartLimit413(send(http, port, withParts(11), token), "PART_COUNT_LIMIT", PART_COUNT_MESSAGE_10, "11 parts");
		assertPartLimit413(send(http, port, withParts(60), token), "PART_COUNT_LIMIT", PART_COUNT_MESSAGE_10, "60 parts");
	}

	@Test
	void aPartWithHeadersOverTheLimitIsAPartHeaderRefusal() throws Exception {
		char[] longName = new char[400];
		Arrays.fill(longName, 'n');
		Multipart m = multipart(UPLOAD_OPERATIONS, UPLOAD_MAP, 1, new String(longName) + ".json",
				"{}".getBytes(StandardCharsets.US_ASCII));
		assertPartLimit413(send(http, port, m, exchanged(w.orgKey())), "PART_HEADER_LIMIT", PART_HEADER_MESSAGE_300,
				"a 400 character file name");
	}

	@Test
	void operationsOverTheFormDataLimitAreAFormDataRefusal() throws Exception {
		char[] padding = new char[10 * 1024];
		Arrays.fill(padding, 'p');
		String operations = "{\"query\":\"mutation ($file: Upload!) { __typename }\",\"variables\":{\"file\":null,"
				+ "\"padding\":\"" + new String(padding) + "\"}}";
		Multipart m = multipart(operations, UPLOAD_MAP, 1, "bom.json", "{}".getBytes(StandardCharsets.US_ASCII));
		assertPartLimit413(send(http, port, m, exchanged(w.orgKey())), "FORM_DATA_LIMIT", FORM_DATA_MESSAGE_8K,
				"10 KB of operations");
	}

	@Test
	void aFileOverTheSizeLimitKeepsTheFixedSizeAnswer() throws Exception {
		byte[] big = new byte[200 * 1024];
		Arrays.fill(big, (byte) 'a');
		HttpResponse<String> r = send(http, port, multipart(UPLOAD_OPERATIONS, UPLOAD_MAP, 1, "bom.json", big),
				exchanged(w.orgKey()));
		assertStatus(413, r, "200 KB file");
		assertEquals(UploadLimitExceededHandler.BODY, r.body(), "200 KB file: the unchanged size answer");
		assertEquals("application/json", header(r, HttpHeaders.CONTENT_TYPE));
		assertEquals("no-store", header(r, HttpHeaders.CACHE_CONTROL));
	}
}
