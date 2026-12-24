/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.DeviceLifecycle;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.ReleaseSbomRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-416 architecture-2 3.10, T-28 and T-29: the processed download of a release SBOM identity row (a SYNTHETIC row a
 * release SBOM head names: a TEA aggregate or a package SBOM ReARM made) puts ReARM's own
 * {@code reliza:export:containmentDependsOn} back on the top-level components after the seam's reserved sweep, on every
 * seam branch and on the seam's failure fallback; every other row, and every other node, stays swept. rebom and the
 * head repository are mocked; the seam is answered by the real {@code SupportBomInjector.inject}, {@code stripOnly} and
 * {@code stripSilently} (support included, excluded, organization disabled), then the internal strip when declined.
 */
class SharedArtifactServiceContainmentRecordTest {

	private static final String MARK = SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY;
	private static final String STORED_VALUE = "[\"n1\",\"n2\"]";

	/** A stored aggregate: D with a supplier property and ReARM's mark; copies on the root, a nested node, a service. */
	private static final String STORED = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app","name":"app",
			   "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"root\\"]"}]}},
			 "components":[
			  {"bom-ref":"D","name":"D","properties":[{"name":"supplier:x","value":"1"},
			     {"name":"reliza:export:containmentDependsOn","value":"[\\"n1\\",\\"n2\\"]"}],
			   "components":[{"bom-ref":"inner","name":"inner",
			     "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"x\\"]"}]}]},
			  {"bom-ref":"n1","name":"n1"},{"bom-ref":"n2","name":"n2"}],
			 "services":[{"bom-ref":"s","name":"s",
			   "properties":[{"name":"reliza:export:containmentDependsOn","value":"[\\"y\\"]"}]}],
			 "dependencies":[{"ref":"D","dependsOn":["n1","n2"]}]}""";

	private enum Seam { INCLUDE, EXCLUDE, DISABLED, THROWS }

	private ReleaseSbomRepository heads;

	private SharedArtifactService service(Seam seam) {
		SharedArtifactService svc = new SharedArtifactService(null, "", "");
		RebomService rebom = new RebomService("http://rebom.invalid") {
			@Override
			public JsonNode findBomByIdJson(UUID bomSerialNumber, UUID org) {
				return Utils.OM.readTree(STORED);
			}

			@Override
			public JsonNode findBomByVersion(UUID bomSerialNumber, UUID org, Integer version) {
				return Utils.OM.readTree(STORED);
			}

			@Override
			public JsonNode findRawBomById(UUID bomSerialNumber, UUID org, BomFormat format) {
				return Utils.OM.readTree(STORED);
			}
		};
		SupportInjectionService injector = new SupportInjectionService(null, null, null, null) {
			@Override
			public JsonNode injectIfEnabledElseStrip(JsonNode bom, UUID orgUuid, DeviceLifecycle device,
					ExportMetadataOptions options) {
				JsonNode served = switch (seam) {
					case INCLUDE -> SupportBomInjector.inject(bom, Map.of(), LocalDate.of(2026, 12, 22));
					case EXCLUDE -> SupportBomInjector.stripOnly(bom);
					case DISABLED -> SupportBomInjector.stripSilently(bom);
					case THROWS -> throw new IllegalStateException("seam down");
				};
				return stripInternalIfDeclined(served, options);
			}
		};
		heads = mock(ReleaseSbomRepository.class);
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "supportInjectionService", injector);
		ReflectionTestUtils.setField(svc, "releaseSbomRepository", heads);
		return svc;
	}

	private static ArtifactData row(String belongsTo, String format, String version) {
		Map<String, Object> rd = new HashMap<>();
		rd.put("uuid", UUID.randomUUID().toString());
		rd.put("org", UUID.randomUUID().toString());
		rd.put("bomFormat", format);
		if (null != version) rd.put("version", version);
		rd.put("internalBom", Map.of("id", UUID.randomUUID().toString(), "belongsTo", belongsTo));
		return Utils.OM.convertValue(rd, ArtifactData.class);
	}

	private JsonNode download(SharedArtifactService svc, ArtifactData ad, boolean head, ExportMetadataOptions options)
			throws Exception {
		doReturn(head).when(heads).existsByArtifact(ad.getUuid());
		ResponseEntity<byte[]> resp = svc.downloadArtifact(ad, null, options).block();
		assertNotNull(resp);
		return Utils.OM.readTree(new String(resp.getBody(), StandardCharsets.UTF_8));
	}

	private static List<String> marks(JsonNode node) {
		List<String> out = new ArrayList<>();
		collect(node, out);
		return out;
	}

	private static void collect(JsonNode node, List<String> out) {
		if (node instanceof ObjectNode o && o.get("properties") != null && o.get("properties").isArray()) {
			for (JsonNode p : o.get("properties")) {
				if (MARK.equals(p.path("name").asText(null))) {
					out.add(o.path("bom-ref").asText("?") + "=" + p.get("value").asText());
				}
			}
		}
		for (JsonNode child : node) {
			collect(child, out);
		}
	}

	private static final List<ExportMetadataOptions> OPTIONS = List.of(
			new ExportMetadataOptions(ExportMetadataChoice.DEFAULT, ExportMetadataChoice.INCLUDE),
			new ExportMetadataOptions(ExportMetadataChoice.DEFAULT, ExportMetadataChoice.EXCLUDE));

	/** T-28: every seam branch, the failure fallback, internal metadata kept or declined, latest and a version. */
	@Test
	void theIdentityRowServesReArmsOwnMarkOnceAfterTheSweep() throws Exception {
		for (Seam seam : Seam.values()) {
			for (ExportMetadataOptions options : OPTIONS) {
				for (String version : new String[] {null, "3"}) {
					JsonNode served = download(service(seam), row("SYNTHETIC", "CYCLONEDX", version), true, options);
					String what = seam + " " + options + " " + version;
					assertEquals(List.of("D=" + STORED_VALUE), marks(served), what);
					JsonNode props = served.get("components").get(0).get("properties");
					assertEquals("supplier:x", props.get(0).get("name").asText(), what);
					JsonNode last = props.get(props.size() - 1);
					assertEquals(MARK, last.get("name").asText(), what);
					assertEquals(STORED_VALUE, last.get("value").asText(), what);
				}
			}
		}
	}

	/** T-29 (a): an uploaded row (belongsTo RELEASE) is swept, head or not. */
	@Test
	void anUploadedRowIsSwept() throws Exception {
		for (Seam seam : Seam.values()) {
			assertEquals(List.of(), marks(download(service(seam), row("RELEASE", "CYCLONEDX", null), true, OPTIONS.get(0))),
					seam.toString());
		}
	}

	/** T-29 (b): a SYNTHETIC row no head names (a TEA VEX row, say) is swept. */
	@Test
	void aSyntheticRowNoHeadNamesIsSwept() throws Exception {
		for (Seam seam : Seam.values()) {
			assertEquals(List.of(), marks(download(service(seam), row("SYNTHETIC", "CYCLONEDX", null), false,
					OPTIONS.get(0))), seam.toString());
		}
	}

	/** T-29 (c): an SPDX row is served by the SPDX branch, unchanged by this task: swept. */
	@Test
	void anSpdxRowIsSwept() throws Exception {
		SharedArtifactService svc = service(Seam.EXCLUDE);
		ArtifactData ad = row("SYNTHETIC", "SPDX", null);
		assertEquals(List.of(), marks(download(svc, ad, true, OPTIONS.get(0))));
		verify(heads, never()).existsByArtifact(any());
	}

	/** The repository is not asked for a row that is not SYNTHETIC. */
	@Test
	void theHeadIsAskedOnlyForASyntheticRow() throws Exception {
		SharedArtifactService svc = service(Seam.EXCLUDE);
		download(svc, row("DELIVERABLE", "CYCLONEDX", null), true, OPTIONS.get(0));
		verify(heads, never()).existsByArtifact(any());
	}
}
