/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.Rebom.MissingSbomMode;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.service.RebomService.BomStructureType;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-19 row 9 (FDAW-45 3.2, F-8): {@link RebomService#mergeAndStoreBoms} against a stub rebom. The
 * keep switch a merge asks for reaches rebom's variables {@code true} after the two copies that drop
 * the stored-row-only fields, and a switch that is off sends no key, so a request without them is the
 * request rebom had before they existed.
 */
class RebomServiceMergeKeepPassesTest {

	private static final UUID MERGED = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-0000000000f1");
	private static final UUID ORG = UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-0000000000f2");
	private static final List<UUID> IDS = List.of(UUID.fromString("0b0f4a52-6c55-4d1f-9a8e-0000000000f3"));
	private static final List<String> KEEP_KEYS = List.of("keepExcludedScope", "keepPersonalData", "keepLocalPaths");

	private HttpServer server;
	private final List<byte[]> requests = Collections.synchronizedList(new ArrayList<>());
	private RebomService service;

	@BeforeEach
	void start() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try (InputStream in = exchange.getRequestBody()) {
				requests.add(in.readAllBytes());
			}
			byte[] out = ("{\"data\":{\"mergeAndStoreBoms\":{\"uuid\":\"" + MERGED + "\",\"meta\":{\"serialNumber\":\"urn:uuid:"
					+ MERGED + "\"}}}}").getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			try {
				exchange.sendResponseHeaders(200, out.length);
				try (OutputStream os = exchange.getResponseBody()) {
					os.write(out);
				}
			} catch (IOException e) {
				// the client went away; nothing to answer
			}
		});
		server.start();
		service = new RebomService("http://127.0.0.1:" + server.getAddress().getPort() + "/");
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	/** A merge with exactly one keep switch on, by index into {@link #KEEP_KEYS}, a facts key and OMIT. */
	private static RebomOptions merge(int knob) {
		return new RebomOptions(ArtifactBelongsTo.RELEASE, false, false, null, BomStructureType.FLAT).withMergeVersion(20)
				.withKeepPasses(0 == knob ? Boolean.TRUE : null, 1 == knob ? Boolean.TRUE : null,
						2 == knob ? Boolean.TRUE : null)
				.withReleaseNodeFactsKey("0".repeat(64)).withMissingSbomMode(MissingSbomMode.OMIT);
	}

	private JsonNode sentOptions() throws Exception {
		assertEquals(1, requests.size());
		return Utils.OM.readTree(requests.get(0)).get("variables").get("rebomOptions");
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2 })
	void theOneKeepSwitchSetReachesRebomAndTheOthersSendNoKey(int knob) throws Exception {
		assertEquals(MERGED, service.mergeAndStoreBoms(IDS, merge(knob), ORG));

		JsonNode sent = sentOptions();
		for (int k = 0; k < KEEP_KEYS.size(); k++) {
			String key = KEEP_KEYS.get(k);
			if (k == knob) {
				assertTrue(sent.get(key).isBoolean() && sent.get(key).asBoolean(), key + " in " + sent);
			} else {
				assertFalse(sent.has(key), key + " in " + sent);
			}
		}
		assertFalse(sent.has("releaseNodeFactsKey"), sent.toString());
		assertFalse(sent.has("missingSbomMode"), sent.toString());
		assertEquals(20, sent.get("mergeVersion").asInt());
	}

	@Test
	void aMergeThatKeepsNothingSendsNoKeepKey() throws Exception {
		service.mergeAndStoreBoms(IDS, merge(-1), ORG);

		JsonNode sent = sentOptions();
		for (String key : KEEP_KEYS) assertFalse(sent.has(key), key + " in " + sent);
	}
}
