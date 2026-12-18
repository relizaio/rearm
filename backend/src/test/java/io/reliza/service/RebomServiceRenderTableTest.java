/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-280 4.1 S7: {@link RebomService#renderCsv} and {@link RebomService#renderExcel} against a stub rebom (the
 * {@code RebomServiceScoreBomTest} rig): the query each sends, the projection and notes as variables, and the answer
 * returned as the server's string.
 */
class RebomServiceRenderTableTest {

	private HttpServer server;
	private ExecutorService stubThreads;
	private final List<byte[]> requests = Collections.synchronizedList(new ArrayList<>());
	private volatile String body;
	private RebomService service;

	@BeforeEach
	void start() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		stubThreads = Executors.newCachedThreadPool();
		server.setExecutor(stubThreads);
		server.createContext("/", exchange -> {
			try (InputStream in = exchange.getRequestBody()) {
				requests.add(in.readAllBytes());
			}
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, out.length);
			try (OutputStream os = exchange.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
		service = new RebomService("http://127.0.0.1:" + server.getAddress().getPort() + "/");
	}

	@AfterEach
	void stop() {
		server.stop(0);
		stubThreads.shutdownNow();
	}

	private static String answer(String field, String value) {
		return Utils.OM.writeValueAsString(Map.of("data", Map.of(field, value)));
	}

	private static JsonNode projection() {
		return TableProjection.of(Utils.OM.readTree("""
				{"components":[{"name":"react","version":"18.0.0","purl":"pkg:npm/react@18.0.0",
				  "licenses":[{"license":{"id":"MIT"}}]},{"name":"lodash","group":"g"}]}"""));
	}

	private JsonNode onlyRequest() {
		assertEquals(1, requests.size());
		return Utils.OM.readTree(requests.get(0));
	}

	@Test
	void renderCsvSendsTheProjectionToBomDocumentCsvAndAnswersTheString() {
		body = answer("bomDocumentCsv", "name,version\nreact,18.0.0\n");
		JsonNode p = projection();

		assertEquals("name,version\nreact,18.0.0\n", service.renderCsv(p));

		JsonNode sent = onlyRequest();
		assertTrue(sent.get("query").asText().contains("bomDocumentCsv(bom: $bom)"), sent.toString());
		assertTrue(sent.get("query").asText().contains("$bom: Object!"), sent.toString());
		assertEquals(p, sent.get("variables").get("bom"));
	}

	@Test
	void renderExcelSendsTheProjectionAndNotesToBomDocumentExcelAndAnswersTheBase64() {
		body = answer("bomDocumentExcel", "UEsDBBQ=");
		JsonNode p = projection();
		List<String> notes = List.of("Components your organization classified as Dev (with their nested components) "
				+ "left out of this export: 3");

		assertEquals("UEsDBBQ=", service.renderExcel(p, notes));

		JsonNode sent = onlyRequest();
		assertTrue(sent.get("query").asText().contains("bomDocumentExcel(bom: $bom, notes: $notes)"), sent.toString());
		assertTrue(sent.get("query").asText().contains("$notes: [String!]"), sent.toString());
		assertEquals(p, sent.get("variables").get("bom"));
		assertEquals(Utils.OM.valueToTree(notes), sent.get("variables").get("notes"));
	}
}
