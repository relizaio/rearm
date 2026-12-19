/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.BuildCheck;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.service.readiness.CheckReportReader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-197 4.2: the shared check report body the CHECK_REPORT part and the release's FDA check both write, its key
 * order and values, its read-back through {@link CheckReportReader}, and the injector's counts on the pinned
 * document.
 */
class ReleaseSbomChecksTest {

	static final UUID ORG = new UUID(0L, 1L);
	static final ReleaseSbomRef PIN = new ReleaseSbomRef(UUID.fromString("11111111-1111-1111-1111-111111111111"), 3,
			"ab".repeat(32), UUID.fromString("22222222-2222-2222-2222-222222222222"));
	static final String RAN_AT = "2026-12-01T10:00:00Z";

	static String resource(String name) {
		try (InputStream in = ReleaseSbomChecksTest.class.getResourceAsStream("/readiness/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	static JsonNode json(String text) {
		return Utils.OM.readTree(text);
	}

	static List<String> keys(JsonNode n) {
		List<String> out = new ArrayList<>();
		n.propertyNames().forEach(out::add);
		return out;
	}

	@Test
	void aTheBodyKeysInOrderAndValues() {
		JsonNode document = json(resource("fixture-keyless-2.cdx.json"));
		JsonNode report = json(resource("fixture-keyless-report-2.json"));
		ObjectNode body = ReleaseSbomChecks.checkReportBody(PIN, document, report, ORG, RAN_AT);
		assertEquals(List.of("checkReportVersion", "ranAt", "rearmVersion", "releaseSbom", "unidentifiedComponents",
				"describableComponents", "inferredDependencyLinks", "engineReport"), keys(body));
		assertEquals(1, body.get("checkReportVersion").asInt());
		assertEquals(ReleaseSbomChecks.CHECK_REPORT_VERSION, body.get("checkReportVersion").asInt());
		assertEquals(RAN_AT, body.get("ranAt").asString());
		assertEquals(Utils.rearmBuildVersion(), body.get("rearmVersion").asString(null));
		assertEquals(List.of("serial", "version", "sha256", "artifact"), keys(body.get("releaseSbom")));
		assertEquals(PIN.serial().toString(), body.get("releaseSbom").get("serial").asString());
		assertEquals(3, body.get("releaseSbom").get("version").asInt());
		assertEquals(PIN.sha256(), body.get("releaseSbom").get("sha256").asString());
		assertEquals(PIN.artifact().toString(), body.get("releaseSbom").get("artifact").asString());
		assertEquals(2, body.get("unidentifiedComponents").asInt());
		assertEquals(1, body.get("describableComponents").asInt());
		assertTrue(body.get("inferredDependencyLinks").isNull(), "no inferred-links record is JSON null");
		assertEquals(report, body.get("engineReport"));
	}

	@Test
	void bNullCountsAreWrittenAsJsonNull() {
		JsonNode document = json(resource("fixture-keyless-2.cdx.json").replace("reliza:support:unidentifiedComponents",
				"reliza:support:other"));
		ObjectNode body = ReleaseSbomChecks.checkReportBody(PIN, document,
				json(resource("fixture-keyless-report-2.json")), ORG, RAN_AT);
		assertTrue(body.has("unidentifiedComponents"));
		assertTrue(body.get("unidentifiedComponents").isNull());
		assertTrue(body.has("inferredDependencyLinks"));
		assertTrue(body.get("inferredDependencyLinks").isNull());
	}

	@Test
	void cTheInferredLinksOfTheDocument() {
		ObjectNode document = (ObjectNode) json(resource("fixture-keyless-2.cdx.json"));
		((ArrayNode) document.get("components")).addObject().put("type", "library").put("bom-ref", "holder")
				.put("name", "holder").putArray("properties").addObject()
				.put("name", SupportBomInjector.DEPENDENCIES_INFERRED_PROPERTY).put("value", "2");
		ObjectNode body = ReleaseSbomChecks.checkReportBody(PIN, document,
				json(resource("fixture-keyless-report-2.json")), ORG, RAN_AT);
		assertEquals(2, body.get("inferredDependencyLinks").asInt());
	}

	@Test
	void dTheBodyReadsBackThroughTheReader() {
		JsonNode report = json(resource("fixture-keyless-report-2.json"));
		ObjectNode body = ReleaseSbomChecks.checkReportBody(PIN, json(resource("fixture-keyless-2.cdx.json")), report,
				ORG, RAN_AT);
		BuildCheck check = CheckReportReader.read(ReleaseFdaCheckService.CHECK_PROFILE, Utils.OM.writeValueAsBytes(body));
		assertEquals(PIN, check.releaseSbom());
		assertEquals("rearm-cli 26.10.17", check.checkerVersion());
		assertEquals(CheckReportReader.checkerOf(report), check.checkerVersion());
		assertEquals("NOT_READY", check.verdict());
		assertEquals(66, check.score());
		assertEquals(2, check.unidentifiedComponents());
		assertEquals(1, check.describableComponents());
		assertNull(check.inferredDependencyLinks());
		assertEquals(RAN_AT, check.ranAt().toInstant().toString());
	}

	@Test
	void eUnidentifiedOfTheStamp() {
		String fixture = resource("fixture-keyless-2.cdx.json");
		assertEquals(2, ReleaseSbomChecks.unidentifiedOf(json(fixture)));
		assertNull(ReleaseSbomChecks.unidentifiedOf(json(fixture.replace("reliza:support:unidentifiedComponents",
				"reliza:support:other"))), "no stamp is null");
		assertNull(ReleaseSbomChecks.unidentifiedOf(json(fixture.replace(
				"\"name\":\"reliza:support:unidentifiedComponents\",\"value\":\"2\"",
				"\"name\":\"reliza:support:unidentifiedComponents\",\"value\":\"not-a-number\""))),
				"not a number is null, not zero");
	}

	@Test
	void fDescribableOfCountsNodesNotKeys() {
		ObjectNode doc = (ObjectNode) json(resource("fixture-keyless-2.cdx.json"));
		assertEquals(1, ReleaseSbomChecks.describableOf(ORG, doc));
		// the file made a library is describable too
		ObjectNode control = doc.deepCopy();
		((ObjectNode) control.get("components").get(2)).put("type", "library");
		assertEquals(2, ReleaseSbomChecks.describableOf(ORG, control));
		// nodes, not keys, and no blank name
		ArrayNode components = (ArrayNode) doc.get("components");
		components.addObject().put("type", "library").put("bom-ref", "lib-2").put("name", "libdosecalc")
				.put("version", "2.3");
		components.addObject().put("type", "library").put("bom-ref", "lib-3").put("name", "");
		assertEquals(2, ReleaseSbomChecks.describableOf(ORG, doc));
	}
}
