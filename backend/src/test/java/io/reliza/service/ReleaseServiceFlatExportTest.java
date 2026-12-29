/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.RebomService.BomMediaType;
import io.reliza.service.RebomService.BomStructureType;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-361 architecture-2 4.2: the JSON branch of {@code ReleaseService.exportReleaseSbom} lifts nested
 * {@code components[]} under FLAT (or no structure), after the seam (Dev classification removes a holder with its
 * nested components first) and before the signing stamp; HIERARCHICAL is not lifted, and the release's own parts
 * stay under {@code metadata.component}. The rig is a copy of {@code ReleaseSbomTableExportTest.wire()}: rebom is
 * mocked, the {@link SupportInjectionService} is the real one over a mocked overlay repository.
 */
class ReleaseServiceFlatExportTest {

	private static final UUID BOM_ID = UUID.randomUUID();
	private static final UUID ORG = UUID.randomUUID();
	private static final UUID RELEASE = UUID.randomUUID();
	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final String D_PURL = "pkg:npm/fx-dev@1.0.0";
	private static final String M1_PURL = "pkg:npm/fx-m1@1.0.0";
	private static final List<CommonVariables.ArtifactCoverageType> COVERAGE =
			List.of(CommonVariables.ArtifactCoverageType.values()[0]);

	/** The 4.1 fixture: D holding n1 and n2, then R and R2. */
	private static final String BASE = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app-root","type":"application","name":"app","version":"1.0.0"}},
			 "components":[
			  {"bom-ref":"D","type":"library","name":"fx-dev","version":"1.0.0","purl":"pkg:npm/fx-dev@1.0.0",
			   "components":[
			    {"bom-ref":"n1","type":"library","name":"fx-dev-n1","version":"1.1.0","purl":"pkg:npm/fx-dev-n1@1.1.0"},
			    {"bom-ref":"n2","type":"library","name":"fx-dev-n2","version":"1.2.0","purl":"pkg:npm/fx-dev-n2@1.2.0"}]},
			  {"bom-ref":"R","type":"library","name":"fx-run","version":"2.0.0","purl":"pkg:npm/fx-run@2.0.0"},
			  {"bom-ref":"R2","type":"library","name":"fx-run-b","version":"3.1.0","purl":"pkg:npm/fx-run-b@3.1.0"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R","R2"]},{"ref":"D","dependsOn":["n1","n2"]}]}""";

	/** Nothing nested under components[]; the root has parts. */
	private static final String NOTHING_NESTED = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app-root","type":"application","name":"app","version":"1.0.0",
			   "components":[{"bom-ref":"m1","type":"library","name":"m1","purl":"pkg:npm/fx-m1@1.0.0"}]}},
			 "components":[
			  {"bom-ref":"D","type":"library","name":"fx-dev","version":"1.0.0","purl":"pkg:npm/fx-dev@1.0.0"},
			  {"bom-ref":"R","type":"library","name":"fx-run","version":"2.0.0","purl":"pkg:npm/fx-run@2.0.0"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["m1","D","R"]}]}""";

	private RebomService rebom;
	private SbomComponentOverlayRepository overlays;
	private SbomExportSigningService signing;
	private ReleaseService svc;
	private String served;

	@BeforeEach
	void wire() {
		svc = new ReleaseService(null) {
			@Override
			UUID getReleaseBomId(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
					ArtifactBelongsTo belongsTo, BomStructureType structure, WhoUpdated wu,
					List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
				return BOM_ID;
			}

			@Override
			String displayedVersionOf(UUID r, UUID o) {
				return null;
			}
		};
		rebom = mock(RebomService.class);
		serving(BASE);
		overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of());
		SupportInjectionService injector = new SupportInjectionService(mock(SbomComponentRepository.class),
				mock(SbomComponentSupportRepository.class), mock(GetOrganizationService.class), mock(UserService.class));
		ReflectionTestUtils.setField(injector, "sbomComponentOverlayRepository", overlays);
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "supportInjectionService", injector);
		signing = spy(SbomExportSigningFixtures.keylessService());
		ReflectionTestUtils.setField(svc, "sbomExportSigningService", signing);
	}

	private void serving(String text) {
		when(rebom.findBomByIdJson(BOM_ID, ORG)).thenAnswer(inv -> Utils.OM.readTree(text));
	}

	private static String resourceText(String name) throws Exception {
		try (InputStream in = ReleaseServiceFlatExportTest.class.getResourceAsStream("/flat-export/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private void devRow(String purl) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(ORG);
		row.setCanonicalPurl(purl);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(OverlayProvenance.RULE);
		row.setRecordData(new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, null, null, null,
				null, ComponentClassification.DEV));
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of(row));
		when(overlays.existsDevClassifiedByOrg(ORG)).thenReturn(true);
	}

	private JsonNode export(BomStructureType structure, ExportMetadataOptions options) throws Exception {
		served = svc.exportReleaseSbom(RELEASE, false, false, true, ArtifactBelongsTo.RELEASE, structure,
				BomMediaType.JSON, ORG, WU, COVERAGE, options);
		return Utils.OM.readTree(served);
	}

	private static List<String> refs(JsonNode bom) {
		List<String> out = new ArrayList<>();
		for (JsonNode c : bom.get("components")) {
			out.add(c.get("bom-ref").asText());
		}
		return out;
	}

	private static boolean anyHolds(JsonNode bom) {
		for (JsonNode c : bom.get("components")) {
			if (c.has("components")) {
				return true;
			}
		}
		return false;
	}

	private static JsonNode entryOf(JsonNode bom, String ref) {
		for (JsonNode e : bom.get("dependencies")) {
			if (ref.equals(e.get("ref").asText())) {
				return e;
			}
		}
		return null;
	}

	private static String property(JsonNode bom, String name) {
		JsonNode props = bom.get("metadata").get("properties");
		if (props == null) {
			return null;
		}
		for (JsonNode p : props) {
			if (name.equals(p.get("name").asText())) {
				return p.get("value").asText();
			}
		}
		return null;
	}

	private void assertFlatBase(JsonNode bom) {
		assertFalse(anyHolds(bom));
		assertEquals(List.of("D", "n1", "n2", "R", "R2"), refs(bom));
		assertEquals(Utils.OM.readTree("[\"n1\",\"n2\"]"), entryOf(bom, "D").get("dependsOn"));
	}

	@Test
	void aFlatJsonExportListsEveryComponentAtTheTopLevel() throws Exception {
		assertFlatBase(export(BomStructureType.FLAT, ExportMetadataOptions.callerSilent()));
	}

	@Test
	void anExportWithoutAStructureIsFlat() throws Exception {
		assertFlatBase(export(null, ExportMetadataOptions.callerSilent()));
	}

	@Test
	void aHierarchicalExportIsNotLifted() throws Exception {
		JsonNode bom = export(BomStructureType.HIERARCHICAL, ExportMetadataOptions.callerSilent());
		assertEquals(List.of("D", "R", "R2"), refs(bom));
		JsonNode d = bom.get("components").get(0);
		assertEquals(List.of("n1", "n2"), refs(d));
	}

	@Test
	void theRootsPartsAreServedUnderTheRoot() throws Exception {
		String text = resourceText("root-parts.cdx.json");
		serving(text);
		JsonNode bom = export(BomStructureType.FLAT, ExportMetadataOptions.callerSilent());
		JsonNode parts = bom.get("metadata").get("component").get("components");
		assertEquals(Utils.OM.readTree(text).get("metadata").get("component").get("components"), parts);
		assertEquals(List.of("D", "n1", "n2", "R"), refs(bom));
		assertFalse(refs(bom).contains("m1"));
		assertFalse(refs(bom).contains("m2"));
	}

	@Test
	void aRootPartWithADevRowStaysUnderTheRootAsToday() throws Exception {
		serving(resourceText("root-parts.cdx.json"));
		devRow(M1_PURL);
		JsonNode bom = export(BomStructureType.FLAT, null);
		assertEquals(List.of("m1", "m2"), refs(bom.get("metadata").get("component")));
		assertFalse(refs(bom).contains("m1"));
		assertNull(property(bom, SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY));
	}

	@Test
	void aDevClassifiedHolderIsStillLeftOutWithItsNestedComponents() throws Exception {
		devRow(D_PURL);
		JsonNode bom = export(BomStructureType.FLAT, null);
		assertEquals(List.of("R", "R2"), refs(bom));
		assertEquals("3", property(bom, SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY));
	}

	@Test
	void anIncludeExportListsTheDevHolderAndItsPartsAtTheTopLevel() throws Exception {
		devRow(D_PURL);
		JsonNode bom = export(BomStructureType.FLAT, ExportMetadataOptions.fromCallerInput(null, null, true));
		assertFlatBase(bom);
		assertEquals("3", property(bom, SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY));
	}

	/**
	 * The lift runs before the signature: the tree handed to the stamp holds nothing nested at the moment of the
	 * call (checked inside the call, not on the mutable node afterwards), and what is served is the stamp's answer.
	 */
	@Test
	void theSigningStampReceivesTheLiftedDocument() throws Exception {
		AtomicBoolean nestedAtCall = new AtomicBoolean(true);
		List<String> refsAtCall = new ArrayList<>();
		List<String> stamped = new ArrayList<>();
		doAnswer(inv -> {
			JsonNode bom = inv.getArgument(0);
			nestedAtCall.set(anyHolds(bom));
			refsAtCall.addAll(refs(bom));
			String answer = (String) inv.callRealMethod();
			stamped.add(answer);
			return answer;
		}).when(signing).stampAndSign(any(), eq(ORG), eq(RELEASE));
		export(BomStructureType.FLAT, ExportMetadataOptions.callerSilent());
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(signing, times(1)).stampAndSign(sent.capture(), eq(ORG), eq(RELEASE));
		assertFalse(nestedAtCall.get());
		assertEquals(List.of("D", "n1", "n2", "R", "R2"), refsAtCall);
		assertEquals(List.of(served), stamped);
	}

	@Test
	void aDocumentWithNothingNestedIsServedAsBefore() throws Exception {
		serving(NOTHING_NESTED);
		String flat = svc.exportReleaseSbom(RELEASE, false, false, true, ArtifactBelongsTo.RELEASE,
				BomStructureType.FLAT, BomMediaType.JSON, ORG, WU, COVERAGE, ExportMetadataOptions.callerSilent());
		String hierarchical = svc.exportReleaseSbom(RELEASE, false, false, true, ArtifactBelongsTo.RELEASE,
				BomStructureType.HIERARCHICAL, BomMediaType.JSON, ORG, WU, COVERAGE,
				ExportMetadataOptions.callerSilent());
		assertEquals(hierarchical, flat);
		assertTrue(Utils.OM.readTree(flat).get("metadata").get("component").has("components"));
	}
}
