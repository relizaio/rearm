/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentClassification;
import io.reliza.model.ExportMetadataChoice;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.RebomService.BomMediaType;
import io.reliza.service.RebomService.BomStructureType;
import io.reliza.service.ReleaseService.PublicationMergeRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-416 architecture-2 4.1, T-1 to T-4, T-20 and T-32: {@code generateMergedBomForPublication} (the TEA aggregate and
 * the FDA package SBOM) lifts under FLAT (or no structure) as the JSON export does, after the seam and the displayed
 * version stamp, and writes ReARM's mark on each holder; HIERARCHICAL is served as today. The rig is the
 * {@link ReleaseServiceFlatExportTest} rig (rebom mocked, the real {@link SupportInjectionService} over a mocked overlay
 * repository) with the publication merge answered by one stored row.
 */
class ReleaseServicePublicationFlatTest {

	private static final UUID BOM_ID = UUID.randomUUID();
	private static final UUID ORG = UUID.randomUUID();
	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final String D_PURL = "pkg:npm/fx-dev@1.0.0";
	private static final String MARK = SupportBomInjector.CONTAINMENT_DEPENDS_ON_PROPERTY;
	private static final List<CommonVariables.ArtifactCoverageType> COVERAGE =
			List.of(CommonVariables.ArtifactCoverageType.values()[0]);
	private static final ExportMetadataOptions INTERNAL_EXCLUDE =
			new ExportMetadataOptions(ExportMetadataChoice.EXCLUDE, ExportMetadataChoice.EXCLUDE);
	private static final ExportMetadataOptions INTERNAL_INCLUDE =
			new ExportMetadataOptions(ExportMetadataChoice.EXCLUDE, ExportMetadataChoice.INCLUDE);

	/** FDAW-361's fixture shape: D holding n1 and n2, no entry for D, then R. */
	private static final String NESTED = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app-root","type":"application","name":"app","version":"1.0.0",
			   "components":[{"bom-ref":"m1","type":"library","name":"m1"}]}},
			 "components":[
			  {"bom-ref":"D","type":"library","name":"fx-dev","version":"1.0.0","purl":"pkg:npm/fx-dev@1.0.0",
			   "components":[
			    {"bom-ref":"n1","type":"library","name":"fx-dev-n1","version":"1.1.0","purl":"pkg:npm/fx-dev-n1@1.1.0"},
			    {"bom-ref":"n2","type":"library","name":"fx-dev-n2","version":"1.2.0","purl":"pkg:npm/fx-dev-n2@1.2.0"}]},
			  {"bom-ref":"R","type":"library","name":"fx-run","version":"2.0.0","purl":"pkg:npm/fx-run@2.0.0"}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	/** The same with an uploader's forged mark on D. */
	private static final String FORGED = NESTED.replace("\"purl\":\"pkg:npm/fx-dev@1.0.0\",",
			"\"purl\":\"pkg:npm/fx-dev@1.0.0\",\"properties\":[{\"name\":\"reliza:export:containmentDependsOn\",\"value\":\"[\\\"n9\\\"]\"}],");

	/** Only empty components lists under components[] (T-32). */
	private static final String EMPTY_LISTS_ONLY = """
			{"bomFormat":"CycloneDX","specVersion":"1.6",
			 "metadata":{"component":{"bom-ref":"app-root","type":"application","name":"app","version":"1.0.0"}},
			 "components":[
			  {"bom-ref":"D","type":"library","name":"fx-dev","version":"1.0.0","components":[]},
			  {"bom-ref":"R","type":"library","name":"fx-run","version":"2.0.0","components":[]}],
			 "dependencies":[{"ref":"app-root","dependsOn":["D","R"]}]}""";

	private RebomService rebom;
	private SbomComponentOverlayRepository overlays;
	private ReleaseService svc;
	private ReleaseData rd;

	@BeforeEach
	void wire() {
		svc = new ReleaseService(null) {
			@Override
			Optional<UUID> matchOrGenerateSingleBomForRelease(ReleaseData r, RebomOptions options, Boolean forced,
					UUID componentFilter, WhoUpdated wu, List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
					Set<ArtifactBelongsTo> sourceFilter, MergeContext ctx) {
				return Optional.of(BOM_ID);
			}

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
		serving(NESTED);
		overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of());
		SupportInjectionService injector = new SupportInjectionService(mock(SbomComponentRepository.class),
				mock(SbomComponentSupportRepository.class), mock(GetOrganizationService.class), mock(UserService.class));
		ReflectionTestUtils.setField(injector, "sbomComponentOverlayRepository", overlays);
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "supportInjectionService", injector);
		ReflectionTestUtils.setField(svc, "sbomExportSigningService", SbomExportSigningFixtures.keylessService());
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
	}

	private void serving(String text) {
		when(rebom.findBomByIdJson(BOM_ID, ORG)).thenAnswer(inv -> Utils.OM.readTree(text));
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

	private static PublicationMergeRequest request(BomStructureType structure, ExportMetadataOptions metadata) {
		return new PublicationMergeRequest(Set.of(), false, false, structure, null, metadata, null);
	}

	private JsonNode publish(BomStructureType structure, ExportMetadataOptions metadata) throws RelizaException {
		return svc.generateMergedBomForPublication(rd, request(structure, metadata), WU);
	}

	private static List<String> refs(JsonNode node) {
		List<String> out = new ArrayList<>();
		for (JsonNode c : node.get("components")) {
			out.add(c.get("bom-ref").asText());
		}
		return out;
	}

	private static JsonNode entryOf(JsonNode bom, String ref) {
		for (JsonNode e : bom.get("dependencies")) {
			if (ref.equals(e.get("ref").asText())) {
				return e;
			}
		}
		return null;
	}

	private static JsonNode top(JsonNode bom, String ref) {
		for (JsonNode c : bom.get("components")) {
			if (ref.equals(c.path("bom-ref").asText(null))) {
				return c;
			}
		}
		throw new AssertionError("no top-level " + ref);
	}

	/** Every mark entry anywhere in the document, as (holder bom-ref or "?", value). */
	private static List<String> marks(JsonNode node) {
		List<String> out = new ArrayList<>();
		collectMarks(node, out);
		return out;
	}

	private static void collectMarks(JsonNode node, List<String> out) {
		if (node instanceof ObjectNode o && o.get("properties") != null && o.get("properties").isArray()) {
			for (JsonNode p : o.get("properties")) {
				if (MARK.equals(p.path("name").asText(null))) {
					out.add(o.path("bom-ref").asText("?") + "=" + p.get("value").asText());
				}
			}
		}
		for (JsonNode child : node) {
			collectMarks(child, out);
		}
	}

	private static boolean anyHolds(JsonNode bom) {
		for (JsonNode c : bom.get("components")) {
			JsonNode m = c.get("components");
			if (m != null && !(m.isArray() && m.isEmpty())) {
				return true;
			}
		}
		return false;
	}

	private void assertFlatAndMarked(JsonNode bom) {
		assertFalse(anyHolds(bom), bom.toString());
		assertEquals(List.of("D", "n1", "n2", "R"), refs(bom));
		assertEquals(Utils.OM.readTree("[\"n1\",\"n2\"]"), entryOf(bom, "D").get("dependsOn"));
		JsonNode props = top(bom, "D").get("properties");
		JsonNode last = props.get(props.size() - 1);
		assertEquals(MARK, last.get("name").asText());
		assertEquals("[\"n1\",\"n2\"]", last.get("value").asText());
		assertEquals(List.of("D=[\"n1\",\"n2\"]"), marks(bom));
		JsonNode root = Utils.OM.readTree(NESTED).get("metadata").get("component");
		assertEquals(root, bom.get("metadata").get("component"));
	}

	/** T-1: FLAT and no structure. */
	@Test
	void aFlatPublicationListsEveryComponentAtTheTopLevelAndMarksTheHolder() throws Exception {
		assertFlatAndMarked(publish(BomStructureType.FLAT, INTERNAL_EXCLUDE));
		assertFlatAndMarked(publish(null, INTERNAL_EXCLUDE));
	}

	/** T-2: HIERARCHICAL is served as today. */
	@Test
	void aHierarchicalPublicationIsNotLifted() throws Exception {
		JsonNode bom = publish(BomStructureType.HIERARCHICAL, INTERNAL_EXCLUDE);
		assertEquals(List.of("D", "R"), refs(bom));
		assertEquals(List.of("n1", "n2"), refs(top(bom, "D")));
		assertEquals(List.of(), marks(bom));
		assertEquals(null, entryOf(bom, "D"));
	}

	/** T-3: a Dev classification on D removes D with n1 and n2; classifiedOut gets the same keys under both structures. */
	@Test
	void aDevHolderIsLeftOutWithItsNestedComponentsAndTheKeysAreAsBefore() throws Exception {
		devRow(D_PURL);
		List<List<String>> flatKeys = new ArrayList<>();
		JsonNode flat = svc.generateMergedBomForPublication(rd, request(BomStructureType.FLAT, INTERNAL_EXCLUDE), WU,
				flatKeys::add);
		List<List<String>> hierarchicalKeys = new ArrayList<>();
		JsonNode hierarchical = svc.generateMergedBomForPublication(rd,
				request(BomStructureType.HIERARCHICAL, INTERNAL_EXCLUDE), WU, hierarchicalKeys::add);
		assertEquals(List.of("R"), refs(flat));
		assertEquals(List.of("R"), refs(hierarchical));
		assertEquals(List.of(), marks(flat));
		assertEquals(hierarchicalKeys, flatKeys);
		// the classified node's key, as before the change (n1 and n2 go with their holder and carry no row of their own)
		assertEquals(List.of(List.of(D_PURL)), flatKeys);
	}

	/** T-4: the published document is the export with the same knobs, apart from the export's signing record. */
	@Test
	void thePublishedNestedDocumentIsTheExportWithTheSameKnobs() throws Exception {
		ObjectNode published = (ObjectNode) publish(BomStructureType.FLAT, INTERNAL_INCLUDE);
		ObjectNode exported = (ObjectNode) Utils.OM.readTree(svc.exportReleaseSbom(rd.getUuid(), false, false, false,
				null, BomStructureType.FLAT, BomMediaType.JSON, ORG, WU, COVERAGE, INTERNAL_INCLUDE));
		SupportBomInjector.stripPropertiesNamedEverywhere(exported, SupportBomInjector.SIGNING_RECORD_PROPERTIES);
		exported.remove("signature");
		assertEquals(published, exported);
		assertFlatAndMarked(published);
	}

	/** T-20 (publication): a forged mark is swept; FLAT carries only the lift's, with either internal choice. */
	@Test
	void aForgedMarkIsNeverPublished() throws Exception {
		serving(FORGED);
		for (ExportMetadataOptions options : List.of(INTERNAL_EXCLUDE, INTERNAL_INCLUDE)) {
			JsonNode flat = publish(BomStructureType.FLAT, options);
			assertEquals(List.of("D=[\"n1\",\"n2\"]"), marks(flat), options.toString());
			JsonNode hierarchical = publish(BomStructureType.HIERARCHICAL, options);
			assertEquals(List.of(), marks(hierarchical), options.toString());
			assertFalse(hierarchical.toString().contains("n9"));
		}
	}

	/** T-20 (export): the same on the JSON export. */
	@Test
	void aForgedMarkIsNeverExported() throws Exception {
		serving(FORGED);
		for (ExportMetadataOptions options : List.of(INTERNAL_EXCLUDE, INTERNAL_INCLUDE)) {
			JsonNode flat = Utils.OM.readTree(svc.exportReleaseSbom(rd.getUuid(), false, false, false, null,
					BomStructureType.FLAT, BomMediaType.JSON, ORG, WU, COVERAGE, options));
			assertEquals(List.of("D=[\"n1\",\"n2\"]"), marks(flat), options.toString());
			JsonNode hierarchical = Utils.OM.readTree(svc.exportReleaseSbom(rd.getUuid(), false, false, false, null,
					BomStructureType.HIERARCHICAL, BomMediaType.JSON, ORG, WU, COVERAGE, options));
			assertEquals(List.of(), marks(hierarchical), options.toString());
		}
	}

	/** T-32: only empty components lists: nothing removed, no mark, the row as the seam serves it. */
	@Test
	void emptyComponentsListsAreServedAsTheSeamServesThem() throws Exception {
		serving(EMPTY_LISTS_ONLY);
		JsonNode flat = publish(BomStructureType.FLAT, INTERNAL_EXCLUDE);
		JsonNode hierarchical = publish(BomStructureType.HIERARCHICAL, INTERNAL_EXCLUDE);
		assertEquals(hierarchical, flat);
		assertTrue(top(flat, "D").get("components").isEmpty());
		assertEquals(List.of(), marks(flat));
		assertEquals(Utils.OM.readTree(EMPTY_LISTS_ONLY).get("dependencies"), flat.get("dependencies"));
	}
}
