/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import io.reliza.common.Utils;
import io.reliza.model.ComponentClassification;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.repositories.SbomComponentOverlayRepository;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-280 4.1 S8: {@code includeDevClassifiedComponents} on {@code releaseSbomExportProgrammatic} and
 * {@code releaseSbomScoreProgrammatic}, over HTTP as the CLI calls them. Organization A classifies one component of
 * the merged document DEV (a RULE row); the export lists it only when asked, says which in the document, and records
 * what the caller sent in the download log; the score scores what the export serves. A class of its own over
 * {@link ProgrammaticReleaseSbomTestBase} (same Spring context), so the shared export class stays as it is.
 */
class ReleaseSbomDevClassifiedProgrammaticIntegrationTest extends ProgrammaticReleaseSbomTestBase {

	private static final String EXPORT_FIELD = "releaseSbomExportProgrammatic";
	private static final String SCORE_FIELD = "releaseSbomScoreProgrammatic";
	private static final String INCLUDED = "reliza:export:devClassifiedIncluded";
	private static final String EXCLUDED = "reliza:export:devClassifiedExcluded";

	private static final String EXPORT_DEV = "mutation($r: ID, $m: BomMediaType, $dc: Boolean) {"
			+ " releaseSbomExportProgrammatic(release: $r, mediaType: $m, includeDevClassifiedComponents: $dc) }";
	private static final String SCORE_DEV = "query($r: ID, $dc: Boolean, $p: [String!]!) {"
			+ " releaseSbomScoreProgrammatic(release: $r, includeDevClassifiedComponents: $dc, profiles: $p) }";

	@Autowired private SbomComponentOverlayRepository overlayRepository;

	private String devPurl;

	@BeforeEach
	void aMergedDocumentWithADevClassifiedComponent() {
		if (null == devPurl) {
			devPurl = "pkg:npm/fdaw280-dev-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0";
			SbomComponentOverlay row = new SbomComponentOverlay();
			row.setOrg(w.org().getUuid());
			row.setCanonicalPurl(devPurl);
			row.setKind(OverlayKind.COMPONENT);
			row.setProvenance(OverlayProvenance.RULE);
			row.setRecordData(new SbomComponentOverlayData(null, null, null, null, null, null, null, null, null, null,
					null, ComponentClassification.DEV));
			overlayRepository.save(row);
		}
		String doc = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":["
				+ "{\"type\":\"library\",\"name\":\"score17-lib\",\"version\":\"1.0\"},"
				+ "{\"type\":\"library\",\"name\":\"fdaw280-dev\",\"version\":\"1.0.0\",\"purl\":\"" + devPurl + "\"}]}";
		when(rebomService.findBomByIdJson(any(), any())).thenAnswer(inv -> Utils.OM.readTree(doc));
		when(rebomService.renderCsv(any())).thenReturn("csv-rendered");
		when(rebomService.renderExcel(any(), anyList())).thenReturn("xlsx-rendered");
	}

	private String export(Object... pairs) throws Exception {
		return value(gql(basic(w.orgKey()), EXPORT_DEV, byUuid(r.covered(), pairs)), EXPORT_FIELD);
	}

	private static String metadataProperty(String doc, String name) {
		for (JsonNode p : Utils.OM.readTree(doc).path("metadata").path("properties")) {
			if (name.equals(p.get("name").asText())) return p.get("value").asText();
		}
		return null;
	}

	@Test
	void jsonListsTheDevComponentOnlyWhenAskedAndSaysWhichHappened() throws Exception {
		String included = export("m", "JSON", "dc", true);
		assertTrue(included.contains(devPurl), included);
		assertEquals("1", metadataProperty(included, INCLUDED), included);
		assertNull(metadataProperty(included, EXCLUDED), included);

		for (Boolean flag : Arrays.asList(null, false)) {
			String left = export("m", "JSON", "dc", flag);
			assertFalse(left.contains(devPurl), "dc " + flag + ": " + left);
			assertTrue(left.contains("score17-lib"), left);
			assertEquals("1", metadataProperty(left, EXCLUDED), left);
			assertNull(metadataProperty(left, INCLUDED), left);
		}
		String omitted = value(gql(basic(w.orgKey()), EXPORT_DEV, byUuid(r.covered(), "m", "JSON")), EXPORT_FIELD);
		assertFalse(omitted.contains(devPurl), omitted);
	}

	@Test
	void theDownloadLogRecordsWhatTheCallerSent() throws Exception {
		// the uncovered release, which no other case of this class exports: a log row carries no timestamp in its
		// record, so rows of equal configs cannot be told apart by content
		List<Map<String, Object>> before = downloadLogs(r.uncovered().uuid());
		for (Boolean flag : Arrays.asList(true, false, null)) {
			value(gql(basic(w.orgKey()), EXPORT_DEV, byUuid(r.uncovered(), "m", "JSON", "dc", flag)), EXPORT_FIELD);
		}
		List<Map<String, Object>> rows = downloadLogs(r.uncovered().uuid());
		assertEquals(before.size() + 3, rows.size(), rows.toString());
		List<Object> recorded = new ArrayList<>();
		for (Map<String, Object> row : rows) {
			@SuppressWarnings("unchecked")
			Map<String, Object> config = (Map<String, Object>) row.get("downloadConfig");
			recorded.add(null == config ? "no config" : config.get("includeDevClassifiedComponents"));
		}
		assertEquals(1, recorded.stream().filter(Boolean.TRUE::equals).count(), recorded.toString());
		assertEquals(1, recorded.stream().filter(Boolean.FALSE::equals).count(), recorded.toString());
		assertEquals(before.size() + 1, recorded.stream().filter(v -> null == v).count(),
				"an omitted argument is recorded as null: " + recorded);
	}

	@Test
	void theScoreScoresWhatTheExportServes() throws Exception {
		clearInvocations(rebomService);
		value(gql(basic(w.orgKey()), SCORE_DEV, byUuid(r.covered(), "dc", true, "p", List.of("cisa-2026"))),
				SCORE_FIELD);
		value(gql(basic(w.orgKey()), SCORE_DEV, byUuid(r.covered(), "p", List.of("cisa-2026"))), SCORE_FIELD);
		ArgumentCaptor<String> scored = ArgumentCaptor.forClass(String.class);
		verify(rebomService, times(2)).scoreBom(scored.capture(), any());
		assertTrue(scored.getAllValues().get(0).contains(devPurl), scored.getAllValues().get(0));
		assertFalse(scored.getAllValues().get(1).contains(devPurl), scored.getAllValues().get(1));
	}

	@Test
	void csvAndExcelGoThroughTheClassificationStep() throws Exception {
		clearInvocations(rebomService);
		assertEquals("csv-rendered", export("m", "CSV"));
		assertEquals(CSV, export("m", "CSV", "dc", true));
		assertEquals("xlsx-rendered", export("m", "EXCEL", "dc", true));
		verify(rebomService, times(1)).renderCsv(any());
		verify(rebomService, times(1)).findBomByIdCsv(any(), any());
		verify(rebomService, times(1)).renderExcel(any(), anyList());
		verify(rebomService, never()).findBomByIdExcel(any(), any());
	}
}
