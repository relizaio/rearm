/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RebomResponseTooLargeException;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-280 4.1 S5: the CSV and EXCEL media types of the release SBOM export through the classification step
 * ({@code ReleaseService.renderTable}). rebom is mocked; the {@link SupportInjectionService} is the real one over a
 * mocked overlay repository, so the plan, the removal and the count are production code. When the merged JSON is
 * read, when the document renderers are called and with what, and when today's id call is made.
 */
class ReleaseSbomTableExportTest {

	private static final UUID BOM_ID = UUID.randomUUID();
	private static final UUID ORG = UUID.randomUUID();
	private static final UUID RELEASE = UUID.randomUUID();
	private static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	private static final String DEV_KEY = "pkg:npm/jest@29.0.0";
	private static final List<CommonVariables.ArtifactCoverageType> COVERAGE =
			List.of(CommonVariables.ArtifactCoverageType.values()[0]);

	/** jest (with two nested components: 3 nodes), react, lodash; top-level jest is the DEV one. */
	private static final String DOC = """
			{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"name":"device"}},
			 "components":[
			  {"type":"library","name":"jest","version":"29.0.0","purl":"pkg:npm/jest@29.0.0","bom-ref":"jest",
			   "components":[{"type":"library","name":"jest-a","purl":"pkg:npm/jest-a@1.0.0"},
			                 {"type":"library","name":"jest-b","purl":"pkg:npm/jest-b@1.0.0"}]},
			  {"type":"library","name":"react","version":"18.0.0","purl":"pkg:npm/react@18.0.0","bom-ref":"react",
			   "licenses":[{"license":{"id":"MIT"}}],"properties":[{"name":"reliza:x","value":"y"}]},
			  {"type":"library","name":"lodash","version":"4.0.0","purl":"pkg:npm/lodash@4.0.0","bom-ref":"lodash"}
			 ],
			 "dependencies":[{"ref":"react","dependsOn":["jest","lodash"]}]}""";

	private static final String LEFT_OUT_3 =
			"Components your organization classified as Dev (with their nested components) left out of this export: 3";
	private static final String INCLUDED_3 =
			"Components your organization classified as Dev (with their nested components) included in this export: 3";

	private RebomService rebom;
	private SbomComponentOverlayRepository overlays;
	private ReleaseService svc;
	private final List<Object[]> bomIdCalls = new ArrayList<>();
	private CapturingAppender logs;
	private Level savedLevel;

	private static class CapturingAppender extends AbstractAppender {
		private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
		CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
		@Override public void append(LogEvent event) { events.add(event.toImmutable()); }
	}

	@BeforeEach
	void wire() {
		svc = new ReleaseService(null) {
			@Override
			UUID getReleaseBomId(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
					ArtifactBelongsTo belongsTo, BomStructureType structure, WhoUpdated wu,
					List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
				bomIdCalls.add(new Object[] { releaseUuid, excludeFileComponents, excludeCoverageTypes });
				return BOM_ID;
			}
		};
		rebom = mock(RebomService.class);
		when(rebom.findBomByIdJson(BOM_ID, ORG)).thenAnswer(inv -> Utils.OM.readTree(DOC));
		when(rebom.findBomByIdCsv(BOM_ID, ORG)).thenReturn("csv-by-id");
		when(rebom.findBomByIdExcel(BOM_ID, ORG)).thenReturn("xlsx-by-id");
		when(rebom.renderCsv(any())).thenReturn("csv-rendered");
		when(rebom.renderExcel(any(), anyList())).thenReturn("xlsx-rendered");
		overlays = mock(SbomComponentOverlayRepository.class);
		devRowsPresent(true);
		SupportInjectionService injector = new SupportInjectionService(mock(SbomComponentRepository.class),
				mock(SbomComponentSupportRepository.class), mock(GetOrganizationService.class), mock(UserService.class));
		ReflectionTestUtils.setField(injector, "sbomComponentOverlayRepository", overlays);
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "supportInjectionService", injector);
		logs = new CapturingAppender();
		logs.start();
		Logger logger = releaseServiceLogger();
		logger.addAppender(logs);
		// After the appender: adding it rebuilds the logger's config at the configured level. The WARN of the
		// existence check must reach the capture whatever level the configuration sets.
		savedLevel = logger.getLevel();
		logger.setLevel(Level.ALL);
	}

	private static Logger releaseServiceLogger() {
		return (Logger) LogManager.getLogger(ReleaseService.class);
	}

	@AfterEach
	void detach() {
		releaseServiceLogger().setLevel(savedLevel);
		releaseServiceLogger().removeAppender(logs);
		logs.stop();
	}

	private void devRowsPresent(boolean devInDocument) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(ORG);
		row.setCanonicalPurl(DEV_KEY);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(OverlayProvenance.RULE);
		row.setRecordData(new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, null, null, null,
				null, devInDocument ? ComponentClassification.DEV : ComponentClassification.RUNTIME));
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of(row));
		when(overlays.existsDevClassifiedByOrg(ORG)).thenReturn(true);
	}

	/** A MANUAL licence row for {@code key}; with {@code alsoDev} the DEV RULE row of devRowsPresent(true) as well. */
	private void licenceRow(String key, String licence, boolean alsoDev) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(ORG);
		row.setCanonicalPurl(key);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(OverlayProvenance.MANUAL);
		row.setRecordData(new SbomComponentOverlayData(null, licence, null, null, null, null, null, null, null));
		List<SbomComponentOverlay> rows = new ArrayList<>(List.of(row));
		if (alsoDev) {
			SbomComponentOverlay dev = new SbomComponentOverlay();
			dev.setOrg(ORG);
			dev.setCanonicalPurl(DEV_KEY);
			dev.setKind(OverlayKind.COMPONENT);
			dev.setProvenance(OverlayProvenance.RULE);
			dev.setRecordData(new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, null, null, null,
					null, ComponentClassification.DEV));
			rows.add(dev);
		}
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(rows);
		when(overlays.existsDevClassifiedByOrg(ORG)).thenReturn(alsoDev);
		when(overlays.existsTableValueByOrg(ORG)).thenReturn(true);
	}

	/** {@link #projection} with the node named {@code name} stating {@code licensesJson}. */
	private static JsonNode projectionWithLicence(String name, String licensesJson, String... names) {
		JsonNode p = projection(names);
		for (JsonNode c : p.get("components")) {
			if (name.equals(c.get("name").asText())) ((ObjectNode) c).set("licenses", Utils.OM.readTree(licensesJson));
		}
		return p;
	}

	private static final String LODASH_EXPRESSION = "[{\"expression\":\"MIT OR CC0-1.0\"}]";

	private String export(BomMediaType mediaType, Boolean include) throws Exception {
		return svc.exportReleaseSbom(RELEASE, false, false, true, ArtifactBelongsTo.RELEASE, BomStructureType.FLAT,
				mediaType, ORG, WU, COVERAGE, ExportMetadataOptions.fromCallerInput(null, null, include));
	}

	private static JsonNode projection(String... names) {
		JsonNode doc = Utils.OM.readTree(DOC);
		JsonNode full = TableProjection.of(doc);
		var out = Utils.OM.createObjectNode();
		var list = out.putArray("components");
		for (JsonNode c : full.get("components")) {
			if (List.of(names).contains(c.get("name").asText())) list.add(c);
		}
		return out;
	}

	private List<LogEvent> at(Level level) {
		return logs.events.stream().filter(e -> e.getLevel() == level).toList();
	}

	@Test
	void csvDefaultWithADevNodeRendersAProjectionWithoutIt() throws Exception {
		assertEquals("csv-rendered", export(BomMediaType.CSV, null));
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom, times(1)).renderCsv(sent.capture());
		assertEquals(projection("react", "lodash"), sent.getValue());
		verify(rebom, never()).findBomByIdCsv(any(), any());
	}

	@Test
	void csvIncludeTakesTodaysIdCallWithoutReadingAnything() throws Exception {
		assertEquals("csv-by-id", export(BomMediaType.CSV, true));
		verify(rebom, times(1)).findBomByIdCsv(BOM_ID, ORG);
		verify(rebom, never()).renderCsv(any());
		verify(rebom, never()).findBomByIdJson(any(), any());
		verify(overlays, never()).existsDevClassifiedByOrg(any());
		verify(overlays, never()).findByOrgAndCanonicalPurlIn(any(), any());
	}

	@Test
	void csvWithNoDevRowInTheDocumentTakesTheIdCall() throws Exception {
		devRowsPresent(false);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		verify(rebom, times(1)).findBomByIdCsv(BOM_ID, ORG);
		verify(rebom, never()).renderCsv(any());
	}

	@Test
	void excelDefaultWithADevNodeRendersWithoutItAndSaysSo() throws Exception {
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, false));
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom, times(1)).renderExcel(sent.capture(), eq(List.of(LEFT_OUT_3)));
		assertEquals(projection("react", "lodash"), sent.getValue());
		verify(rebom, never()).findBomByIdExcel(any(), any());
	}

	@Test
	void excelIncludeWithADevNodeRendersWithItAndSaysSo() throws Exception {
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, true));
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom, times(1)).renderExcel(sent.capture(), eq(List.of(INCLUDED_3)));
		assertEquals(projection("jest", "react", "lodash"), sent.getValue());
		verify(rebom, never()).findBomByIdExcel(any(), any());
	}

	@Test
	void excelWithNoDevRowInTheDocumentTakesTheIdCall() throws Exception {
		devRowsPresent(false);
		for (Boolean include : new Boolean[] { null, true }) {
			assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, include));
		}
		verify(rebom, times(2)).findBomByIdExcel(BOM_ID, ORG);
		verify(rebom, never()).renderExcel(any(), anyList());
	}

	/**
	 * FDAW-385 3.2: CSV, and EXCEL that includes the DEV components, take the by-id path; EXCEL that leaves them out
	 * renders every row as uploaded with the one note that says the classifications were not applied.
	 */
	@Test
	void aFailedOverlayReadServesEveryRowAndTheDefaultExcelSaysSo() throws Exception {
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, true));
		verify(rebom, never()).renderCsv(any());
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom, times(1)).renderExcel(sent.capture(), eq(List.of("ReARM could not read or apply your organization's "
				+ "component classifications when it made this export: components classified as Dev, if there are any, are "
				+ "listed")));
		assertEquals(projection("jest", "react", "lodash"), sent.getValue());
		verify(rebom, times(1)).findBomByIdExcel(BOM_ID, ORG);
		assertEquals(3, at(Level.ERROR).size(), at(Level.ERROR).toString());
		assertTrue(at(Level.ERROR).get(0).getMessage().getFormattedMessage().contains(RELEASE.toString()));
	}

	@Test
	void aNullMergedDocumentTakesTheIdPath() throws Exception {
		when(rebom.findBomByIdJson(BOM_ID, ORG)).thenReturn(null);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, true));
		verify(rebom, never()).renderCsv(any());
		verify(rebom, never()).renderExcel(any(), anyList());
	}

	// FDAW-280 R-1: a rebom without the document renderers fails the export; it never falls back to the id render,
	// which would list the DEV components silently.
	@Test
	void aFailedDocumentRenderFailsTheExportAndNeverTakesTheIdPath() throws Exception {
		RuntimeException csvDown = new RuntimeException("Validation error: bomDocumentCsv undefined");
		RuntimeException excelDown = new RuntimeException("Validation error: bomDocumentExcel undefined");
		when(rebom.renderCsv(any())).thenThrow(csvDown);
		when(rebom.renderExcel(any(), anyList())).thenThrow(excelDown);

		assertSame(csvDown, assertThrows(RuntimeException.class, () -> export(BomMediaType.CSV, null)));
		assertSame(excelDown, assertThrows(RuntimeException.class, () -> export(BomMediaType.EXCEL, null)));
		assertSame(excelDown, assertThrows(RuntimeException.class, () -> export(BomMediaType.EXCEL, true)));

		verify(rebom, times(1)).renderCsv(any());
		verify(rebom, times(2)).renderExcel(any(), anyList());
		verify(rebom, never()).findBomByIdCsv(any(), any());
		verify(rebom, never()).findBomByIdExcel(any(), any());
	}

	// FDAW-280 3.4 step 2, R-2: an over-limit merged JSON fails the export; no id render, no document render.
	@Test
	void anOverLimitMergedDocumentFailsTheExportAndRendersNothing() throws Exception {
		RebomResponseTooLargeException tooLarge = new RebomResponseTooLargeException(new RuntimeException("buffer"));
		when(rebom.findBomByIdJson(BOM_ID, ORG)).thenThrow(tooLarge);

		assertSame(tooLarge, assertThrows(RebomResponseTooLargeException.class, () -> export(BomMediaType.CSV, null)));
		assertSame(tooLarge, assertThrows(RebomResponseTooLargeException.class,
				() -> export(BomMediaType.EXCEL, null)));
		assertSame(tooLarge, assertThrows(RebomResponseTooLargeException.class,
				() -> export(BomMediaType.EXCEL, true)));

		verify(rebom, times(3)).findBomByIdJson(BOM_ID, ORG);
		verify(rebom, never()).findBomByIdCsv(any(), any());
		verify(rebom, never()).findBomByIdExcel(any(), any());
		verify(rebom, never()).renderCsv(any());
		verify(rebom, never()).renderExcel(any(), anyList());
	}

	@Test
	void anOrganizationWithoutADevRowReadsNoDocumentAndNoOverlays() throws Exception {
		when(overlays.existsDevClassifiedByOrg(ORG)).thenReturn(false);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, true));
		verify(rebom, never()).findBomByIdJson(any(), any());
		verify(overlays, never()).findByOrgAndCanonicalPurlIn(any(), any());
		verify(rebom, times(1)).findBomByIdCsv(BOM_ID, ORG);
		verify(rebom, times(2)).findBomByIdExcel(BOM_ID, ORG);
		verify(overlays, times(3)).existsDevClassifiedByOrg(ORG);
		verify(overlays, times(3)).existsTableValueByOrg(ORG);
	}

	@Test
	void aFailedExistenceCheckWarnsAndStillLeavesTheDevNodeOut() throws Exception {
		RuntimeException down = new RuntimeException("exists down");
		when(overlays.existsDevClassifiedByOrg(ORG)).thenThrow(down);
		assertEquals("csv-rendered", export(BomMediaType.CSV, null));
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom).renderCsv(sent.capture());
		assertEquals(projection("react", "lodash"), sent.getValue());
		assertEquals(1, at(Level.WARN).size(), at(Level.WARN).toString());
		assertTrue(at(Level.WARN).get(0).getMessage().getFormattedMessage().contains(RELEASE.toString()));
		Assertions.assertSame(down, at(Level.WARN).get(0).getThrown());
	}

	// ---- FDAW-315 (REQ-423, REQ-424): the table export states the overlay licence, read only when a row can change

	/** Row 9. */
	@Test
	void csvStatesAManualLicenceInEitherMode() throws Exception {
		licenceRow("pkg:npm/lodash@4.0.0", "MIT OR CC0-1.0", false);
		assertEquals("csv-rendered", export(BomMediaType.CSV, null));
		assertEquals("csv-rendered", export(BomMediaType.CSV, true));
		ArgumentCaptor<JsonNode> sent = ArgumentCaptor.forClass(JsonNode.class);
		verify(rebom, times(2)).renderCsv(sent.capture());
		JsonNode expected = projectionWithLicence("lodash", LODASH_EXPRESSION, "jest", "react", "lodash");
		assertEquals(List.of(expected, expected), sent.getAllValues());
		verify(rebom, never()).findBomByIdCsv(any(), any());
		// the licence row answers the table check, so the DEV check is skipped (short-circuit, design 3.2.3 decision 1)
		verify(overlays, never()).existsDevClassifiedByOrg(any());
		assertEquals(List.of(), at(Level.ERROR));
		assertEquals(List.of(), at(Level.WARN));
	}

	/** Row 10. */
	@Test
	void excelStatesAManualLicenceWithoutAnAboutNote() throws Exception {
		licenceRow("pkg:npm/lodash@4.0.0", "MIT OR CC0-1.0", false);
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, null));
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, true));
		verify(rebom, times(2)).renderExcel(
				eq(projectionWithLicence("lodash", LODASH_EXPRESSION, "jest", "react", "lodash")), eq(List.of()));
		verify(rebom, never()).findBomByIdExcel(any(), any());
		// the licence row answers the table check, so the DEV check is skipped (short-circuit, design 3.2.3 decision 1)
		verify(overlays, never()).existsDevClassifiedByOrg(any());
	}

	/** Row 11. */
	@Test
	void excelLeavesTheDevNodeOutAndStatesTheLicence() throws Exception {
		licenceRow("pkg:npm/react@18.0.0", "Apache-2.0", true);
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, false));
		verify(rebom, times(1)).renderExcel(
				eq(projectionWithLicence("react", "[{\"license\":{\"id\":\"Apache-2.0\"}}]", "react", "lodash")),
				eq(List.of(LEFT_OUT_3)));
	}

	/** Row 12. */
	@Test
	void csvIncludingDevIsReadForTheLicenceRowWithoutTheDevCheck() throws Exception {
		licenceRow("pkg:npm/react@18.0.0", "Apache-2.0", true);
		assertEquals("csv-rendered", export(BomMediaType.CSV, true));
		verify(rebom, times(1)).renderCsv(eq(projectionWithLicence("react",
				"[{\"license\":{\"id\":\"Apache-2.0\"}}]", "jest", "react", "lodash")));
		// CSV with DEV included skips the DEV check whatever the table check answers; rows 9 and 10 pin the short-circuit
		verify(overlays, never()).existsDevClassifiedByOrg(any());
	}

	/** Row 13. */
	@Test
	void aLicenceEqualToTheUploadedOneTakesTheIdCall() throws Exception {
		licenceRow("pkg:npm/react@18.0.0", "MIT", false);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, null));
		verify(rebom, times(2)).findBomByIdJson(BOM_ID, ORG);
		verify(rebom, never()).renderCsv(any());
		verify(rebom, never()).renderExcel(any(), anyList());
	}

	/** Row 14. */
	@Test
	void aLicenceRowForAKeyNotInTheDocumentTakesTheIdCall() throws Exception {
		licenceRow("pkg:npm/other@1.0.0", "MIT OR CC0-1.0", false);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		verify(rebom, never()).renderCsv(any());
	}

	/** Row 15. */
	@Test
	void aFailedTableValueCheckWarnsAndReads() throws Exception {
		licenceRow("pkg:npm/lodash@4.0.0", "MIT OR CC0-1.0", false);
		when(overlays.existsTableValueByOrg(ORG)).thenThrow(new RuntimeException("exists down"));
		assertEquals("csv-rendered", export(BomMediaType.CSV, null));
		verify(rebom, times(1)).renderCsv(
				eq(projectionWithLicence("lodash", LODASH_EXPRESSION, "jest", "react", "lodash")));
		List<LogEvent> warns = at(Level.WARN);
		assertEquals(1, warns.size(), warns.toString());
		assertTrue(warns.get(0).getMessage().getFormattedMessage().contains(RELEASE.toString()),
				warns.get(0).getMessage().getFormattedMessage());
	}

	/** Row 16. */
	@Test
	void aFailedOverlayReadServesTodaysFileWithTheUploadedLicences() throws Exception {
		licenceRow("pkg:npm/lodash@4.0.0", "MIT OR CC0-1.0", false);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, true));
		List<LogEvent> errors = at(Level.ERROR);
		assertEquals(2, errors.size(), errors.toString());
		for (LogEvent e : errors) {
			assertTrue(e.getMessage().getFormattedMessage().contains(RELEASE.toString()),
					e.getMessage().getFormattedMessage());
		}
		verify(rebom, never()).renderCsv(any());
		verify(rebom, never()).renderExcel(any(), anyList());
	}

	/**
	 * FDAW-416 T-8: on the projection path the nested tree reaches rebom with each bom-ref, so its renderers list every
	 * component with its holder; with nothing classified or overlaid the id call is made as today.
	 */
	@Test
	void theProjectionCarriesTheNestedTreeWithItsBomRefs() throws Exception {
		licenceRow("pkg:npm/lodash@4.0.0", "MIT OR CC0-1.0", false);
		assertEquals("csv-rendered", export(BomMediaType.CSV, null));
		assertEquals("xlsx-rendered", export(BomMediaType.EXCEL, null));
		JsonNode expected = Utils.OM.readTree("""
				{"components":[
				  {"name":"jest","version":"29.0.0","purl":"pkg:npm/jest@29.0.0","bom-ref":"jest",
				   "components":[{"name":"jest-a","purl":"pkg:npm/jest-a@1.0.0"},{"name":"jest-b","purl":"pkg:npm/jest-b@1.0.0"}]},
				  {"name":"react","version":"18.0.0","purl":"pkg:npm/react@18.0.0","bom-ref":"react",
				   "licenses":[{"license":{"id":"MIT"}}]},
				  {"name":"lodash","version":"4.0.0","purl":"pkg:npm/lodash@4.0.0","bom-ref":"lodash",
				   "licenses":[{"expression":"MIT OR CC0-1.0"}]}]}""");
		verify(rebom, times(1)).renderCsv(eq(expected));
		verify(rebom, times(1)).renderExcel(eq(expected), eq(List.of()));
		when(overlays.existsTableValueByOrg(ORG)).thenReturn(false);
		when(overlays.existsDevClassifiedByOrg(ORG)).thenReturn(false);
		assertEquals("csv-by-id", export(BomMediaType.CSV, null));
		assertEquals("xlsx-by-id", export(BomMediaType.EXCEL, null));
	}

	@Test
	void everyRebomCallUsesTheIdGetReleaseBomIdAnsweredForTheCallersOptions() throws Exception {
		export(BomMediaType.CSV, null);
		export(BomMediaType.EXCEL, true);
		devRowsPresent(false);
		export(BomMediaType.CSV, null);
		assertEquals(3, bomIdCalls.size());
		for (Object[] call : bomIdCalls) {
			assertEquals(RELEASE, call[0]);
			assertEquals(Boolean.TRUE, call[1]);
			assertEquals(COVERAGE, call[2]);
		}
		verify(rebom, times(3)).findBomByIdJson(BOM_ID, ORG);
		verify(rebom, times(1)).findBomByIdCsv(BOM_ID, ORG);
	}
}
