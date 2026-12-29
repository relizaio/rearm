/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-369 T-7 (architecture 3.2, F-5): {@link RebomService#removedComponentsOf} against a stub rebom (the
 * HttpServer stub of RebomServiceMergeKeepPassesTest). Only the exact field-undefined validation answer of an older
 * rebom reads as names not recorded, with one warn line; every other error throws.
 */
class RebomServiceRemovedComponentsTest {

	private static final UUID BOM = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-0000000000a1");
	private static final UUID ORG = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-0000000000a2");
	private static final String DEV = SupportBomInjector.DEV_COMPONENTS_EXCLUDED_PROPERTY;
	private static final String EXCLUDED = SupportBomInjector.EXCLUDED_SCOPE_DROPPED_PROPERTY;
	private static final String OPTIONAL = SupportBomInjector.OPTIONAL_SCOPE_DROPPED_PROPERTY;

	private HttpServer server;
	private final List<byte[]> requests = Collections.synchronizedList(new ArrayList<>());
	private volatile int status = 200;
	private volatile byte[] answer = "{}".getBytes(StandardCharsets.UTF_8);
	private RebomService service;
	private CapturingAppender logs;
	private Level previousLevel;

	/** In-memory appender on RebomService's own logger; only the level and the message matter. */
	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	@BeforeEach
	void start() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try (InputStream in = exchange.getRequestBody()) {
				requests.add(in.readAllBytes());
			}
			byte[] out = answer;
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			try {
				exchange.sendResponseHeaders(status, out.length);
				try (OutputStream os = exchange.getResponseBody()) {
					os.write(out);
				}
			} catch (IOException e) {
				// the client went away; nothing to answer
			}
		});
		server.start();
		service = new RebomService("http://127.0.0.1:" + server.getAddress().getPort() + "/");
		logs = new CapturingAppender();
		logs.start();
		org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(RebomService.class);
		previousLevel = logger.getLevel();
		Configurator.setLevel(RebomService.class.getName(), Level.WARN);
		logger.addAppender(logs);
	}

	@AfterEach
	void stop() {
		server.stop(0);
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(RebomService.class)).removeAppender(logs);
		Configurator.setLevel(RebomService.class.getName(), previousLevel);
		logs.stop();
	}

	private void answer(int code, JsonNode body) {
		status = code;
		answer = body.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static ObjectNode list(String property, boolean truncated, String... names) {
		ObjectNode l = Utils.OM.createObjectNode().put("property", property).put("truncated", truncated);
		ArrayNode components = l.putArray("components");
		for (String n : names) components.addObject().put("name", n).put("version", "1.0").put("purl", "pkg:npm/" + n + "@1.0");
		return l;
	}

	private static ObjectNode data(ArrayNode lists) {
		ObjectNode root = Utils.OM.createObjectNode();
		ObjectNode row = root.putObject("data").putObject("bomMetadataById");
		if (null == lists) row.putNull("removedComponents");
		else row.set("removedComponents", lists);
		return root;
	}

	private static ObjectNode error(String message, String code) {
		ObjectNode root = Utils.OM.createObjectNode();
		ObjectNode e = root.putArray("errors").addObject().put("message", message);
		e.putObject("extensions").put("code", code);
		return root;
	}

	private List<LogEvent> warnings() {
		return logs.events.stream().filter(e -> Level.WARN == e.getLevel()).toList();
	}

	@Test
	void threeListsByPropertyInRebomsOrderEachSortedAndCapped() throws Exception {
		String[] many = new String[501];
		for (int i = 0; i < many.length; i++) many[i] = String.format("m%03d", i);
		ArrayNode lists = Utils.OM.createArrayNode();
		lists.add(list(DEV, false, "zeta", "alpha"));
		lists.add(list(EXCLUDED, false, many));
		lists.add(list(OPTIONAL, true, "opt"));
		lists.add(list("reliza:export:somethingElse", false, "ignored"));
		answer(200, data(lists));

		Map<String, ExclusionNames.NameList> out = service.removedComponentsOf(BOM, ORG);

		assertEquals(List.of(DEV, EXCLUDED, OPTIONAL), List.copyOf(out.keySet()));
		assertEquals(List.of("alpha 1.0", "zeta 1.0"),
				out.get(DEV).components().stream().map(ExclusionNames.RemovedComponent::text).toList());
		assertEquals("pkg:npm/alpha@1.0", out.get(DEV).components().get(0).purl());
		assertEquals(false, out.get(DEV).truncated());
		assertEquals(500, out.get(EXCLUDED).components().size());
		assertTrue(out.get(EXCLUDED).truncated(), "501 cut to 500 and truncated");
		assertTrue(out.get(OPTIONAL).truncated(), "rebom's truncated is kept");
		JsonNode sent = Utils.OM.readTree(requests.get(0));
		assertEquals(BOM.toString(), sent.path("variables").path("id").asString());
		assertEquals(ORG.toString(), sent.path("variables").path("org").asString());
		assertTrue(sent.path("query").asString().contains("removedComponents"), sent.toString());
		assertTrue(warnings().isEmpty());
	}

	@Test
	void aNullFieldIsAnEmptyMap() {
		answer(200, data(null));
		assertEquals(Map.of(), service.removedComponentsOf(BOM, ORG));
	}

	@Test
	void anOlderRebomIsReadAsNamesNotRecordedWithOneWarnLine() {
		assertEquals("Cannot query field \"removedComponents\" on type \"BomMeta\".", RebomService.REMOVED_COMPONENTS_NOT_SERVED);
		answer(400, error("Cannot query field \"removedComponents\" on type \"BomMeta\".", "GRAPHQL_VALIDATION_FAILED"));

		assertEquals(Map.of(), service.removedComponentsOf(BOM, ORG));

		List<LogEvent> warnings = warnings();
		assertEquals(1, warnings.size(), warnings.toString());
		assertEquals("rebom does not serve BomMeta.removedComponents (a rebom without FDAW-369); bom " + BOM
				+ " is read as names not recorded", warnings.get(0).getMessage().getFormattedMessage());
	}

	@Test
	void anotherValidationMessageThrows() {
		answer(400, error("Cannot query field \"somethingElse\" on type \"BomMeta\".", "GRAPHQL_VALIDATION_FAILED"));
		assertThrows(RuntimeException.class, () -> service.removedComponentsOf(BOM, ORG));
	}

	@Test
	void anotherGraphQlErrorOnA200Throws() {
		answer(200, error("BOM_NOT_FOUND", "BOM_NOT_FOUND"));
		assertThrows(RuntimeException.class, () -> service.removedComponentsOf(BOM, ORG));
	}

	@Test
	void anHttp500Throws() {
		answer(500, Utils.OM.createObjectNode().put("message", "boom"));
		assertThrows(RuntimeException.class, () -> service.removedComponentsOf(BOM, ORG));
		assertTrue(warnings().isEmpty());
	}
}
