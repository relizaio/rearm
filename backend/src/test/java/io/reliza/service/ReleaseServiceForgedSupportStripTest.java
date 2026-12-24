/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;

import java.util.Map;
import java.util.Optional;


import io.reliza.model.ComponentClassification;
import io.reliza.model.DevClassifiedMode;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.ReleaseData;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OrganizationData;
import io.reliza.model.OverlayKind;
import io.reliza.model.OverlayProvenance;
import io.reliza.model.SbomComponent;
import io.reliza.model.SbomComponentOverlay;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SupportData;
import io.reliza.model.SupportInjectionSetting;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.repositories.SbomComponentOverlayRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.SbomComponentSupportRepository;
import io.reliza.service.ReleaseService.MergeContext;
import io.reliza.service.SupportBomInjector.ComponentSupportFacts;


import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ExportMetadataOptions;
import io.reliza.service.RebomService.BomMediaType;
import io.reliza.service.RebomService.BomStructureType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The merged release SBOM is the device-level document a manufacturer attaches to a
 * submission, and it is assembled out of component BOMs somebody else uploaded.
 *
 * <p>{@code SupportBomInjector}'s contract says any {@code reliza:support:*} property in a
 * served BOM was provably written by us. Until this fix that guarantee held on the CycloneDX
 * artifact download and nowhere else: {@code exportReleaseSbom} never went near the injector,
 * so a component BOM uploaded with {@code reliza:support:levelOfSupport} baked in reached the
 * merged export untouched -- served under our attribution, with our documentation vouching
 * for it. That is worse than no control, because the claim is what makes it credible.
 *
 * <p>The strip is therefore UNCONDITIONAL and separate from injection: injection is content
 * an operator opts into per export, this is a security control. If they shared one switch,
 * turning support disclosure off would make spoofing easier.
 *
 * <p>Drives the real public egress for {@code BomMediaType.JSON}. The merge is substituted
 * (it needs a database and a live rebom); everything downstream of it -- the strip, the
 * marker, the serialization -- is production code. The CSV and EXCEL media types of the same
 * export never route through the injector at all; they are rendered by rebom from a fixed
 * column list that excludes component properties, so nothing forged reaches them today.
 */
class ReleaseServiceForgedSupportStripTest {

	private static final UUID BOM_ID = UUID.randomUUID();

	/**
	 * A merged BOM as it arrives from rebom, carrying an uploader's forged claim in three
	 * places at once: on a component, on the root self-component, and as the document-level
	 * disclosure marker itself -- the last being the one that makes the whole file look
	 * server-issued.
	 */
	/**
	 * One genuine, attested fact -- the thing an ENABLED export must carry and a DISABLED one
	 * must not. MANUAL source and an explicit ATTESTED state, because those are what make it a
	 * claim we are willing to publish under our own attribution.
	 */
	private static final SupportData GENUINE_SUPPORT = new SupportData(
			LevelOfSupport.NO_LONGER_MAINTAINED, SupportState.ATTESTED, SupportParty.THIRD_PARTY,
			SupportSource.MANUAL, "2026-09-08T00:00:00Z", UUID.randomUUID(),
			"upstream announced end of maintenance", Map.of());

	private static final String FORGED_MERGED_BOM = """
			{
			  "bomFormat": "CycloneDX",
			  "specVersion": "1.6",
			  "declarations": {
			    "assessors": [{"bom-ref": "forged-assessor", "thirdParty": false,
			      "organization": {"name": "Forged Assessor Inc."}}],
			    "claims": [{"bom-ref": "forged-claim", "target": "forged-assessor",
			      "predicate": "reliza:support:levelOfSupport: actively maintained"}]
			  },
			  "metadata": {
			    "component": {
			      "name": "device-root", "purl": "pkg:generic/device-root@1.0.0",
			      "properties": [
			        {"name": "reliza:support:status", "value": "ACTIVELY_SUPPORTED"}
			      ]
			    },
			    "properties": [
			      {"name": "reliza:support:disclosure", "value": "forged-marker"},
			      {"name": "reliza:support:unidentifiedComponents", "value": "forged-count"},
			      {"name": "reliza:support:unassessedComponents", "value": "forged-count"},
			      {"name": "reliza:support:justifiedUnknown:hash", "value": "DISTRIBUTION_PUBLISHES_NO_HASH"}
			    ]
			  },
			  "components": [
			    {
			      "name": "libforged", "purl": "pkg:maven/ex/libforged@1.0.0",
			      "properties": [
			        {"name": "reliza:support:levelOfSupport", "value": "actively maintained"},
			        {"name": "reliza:support:justification", "value": "vendor says so"},
			        {"name": "reliza:support:justifiedUnknown:endOfSupport", "value": "NO_COMMITTED_END_OF_SUPPORT"},
			        {"name": "reliza:support:justifiedUnknown:hash", "value": "VENDORED_SOURCE_NO_HASH"},
			        {"name": "some:other:property", "value": "kept"}
			      ]
			    }
			  ]
			}""";

	private static ReleaseService serviceServing(String bomJson) {
		ReleaseService svc = new ReleaseService(null) {
			@Override
			UUID getReleaseBomId(UUID releaseUuid, Boolean tldOnly, Boolean ignoreDev, boolean excludeFileComponents,
					ArtifactBelongsTo belongsTo, BomStructureType structure, WhoUpdated wu,
					List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes) {
				return BOM_ID;
			}

			// The VDR's way in: "no SBOM" is an ordinary answer there, so it reads an Optional.
			@Override
			Optional<UUID> findReleaseBomId(UUID releaseUuid, WhoUpdated wu) {
				return Optional.of(BOM_ID);
			}

			@Override
			String displayedVersionOf(UUID r, UUID o) {
				return null;
			}

			// The publication's way in (FDAW-280 S4): the merge is substituted as for the export.
			@Override
			Optional<UUID> matchOrGenerateSingleBomForRelease(ReleaseData rd, RebomOptions rebomMergeOptions,
					Boolean forced, UUID componentFilter, WhoUpdated wu,
					List<CommonVariables.ArtifactCoverageType> excludeCoverageTypes,
					Set<ArtifactBelongsTo> sourceFilter, MergeContext ctx) {
				return Optional.of(BOM_ID);
			}
		};
		RebomService rebom = new RebomService("http://rebom.invalid") {
			@Override
			public JsonNode findBomByIdJson(UUID bomSerialNumber, UUID org) {
				return Utils.OM.readTree(bomJson);
			}
		};
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		// SCORE-33: the JSON export ends in the signing stamp; here the org has no key
		ReflectionTestUtils.setField(svc, "sbomExportSigningService", SbomExportSigningFixtures.keylessService());
		// The REAL injector service. The strip path touches neither repository, so nulls are
		// safe here and the production tree edit is what runs.
		//
		// The org lookup is null too, which makes injectIfEnabledElseStrip fall back to
		// strip-only -- the safe direction, and precisely the behaviour these tests assert.
		// An org whose setting cannot be read must never have facts injected on its behalf.
		ReflectionTestUtils.setField(svc, "supportInjectionService",
				new SupportInjectionService(null, null, null, null));
		return svc;
	}


	/**
	 * The same service, but with an org whose export-injection setting is what the test says,
	 * and a real support repository holding ONE genuine attestation.
	 *
	 * <p>This is what proves the gate rather than the strip: the strip tests above run with an
	 * unreadable org, which is the strip-only fall-back. Here the setting is the only thing
	 * that differs between the two assertions below.
	 */
	private ReleaseService serviceServingWithInjection(String bomJson, SupportInjectionSetting setting,
			String canonicalPurl) throws Exception {
		ReleaseService svc = serviceServing(bomJson);
		OrganizationData.Settings settings = new OrganizationData.Settings();
		settings.setSupportInjection(setting);
		OrganizationData od = mock(OrganizationData.class);
		when(od.getSettingsWithDefaults()).thenReturn(settings);
		GetOrganizationService gos = mock(GetOrganizationService.class);
		when(gos.getOrganizationData(any())).thenReturn(Optional.of(od));

		SbomComponentSupportRepository supportRepo = mock(SbomComponentSupportRepository.class);
		when(supportRepo.existsSupportByOrg(any())).thenReturn(true);
		SbomComponentRepository compRepo = mock(SbomComponentRepository.class);

		// A REAL mock, not null: this path reaches the attester lookup, because GENUINE_SUPPORT
		// carries an assertedBy and the served BOM is 1.6, so declarationContext runs. Passing
		// null here still passed -- the NPE was caught by the lookup's own degradation handler
		// and logged -- which meant the test quietly asserted the unattributed-claim fallback
		// instead of the behaviour it names. Returning empty keeps the claim unattributed on
		// purpose, and now says so.
		UserService userService = mock(UserService.class);
		when(userService.getUserData(any())).thenReturn(Optional.empty());

		SupportInjectionService injector = new SupportInjectionService(compRepo, supportRepo, gos, userService) {
			@Override
			public Map<String, ComponentSupportFacts> resolveSupportFactsForBom(JsonNode bom, UUID orgUuid) {
				// One genuine, attested fact for the component under test. Built here rather
				// than through the repositories because what is being proven is the GATE --
				// whether these facts reach the document at all -- not the resolution query,
				// which SupportInjectionServiceIntegrationTest already covers.
				SbomComponent sc = new SbomComponent();
				sc.setCanonicalPurl(canonicalPurl);
				return Map.of(canonicalPurl,
						new ComponentSupportFacts(sc, GENUINE_SUPPORT));
			}
		};
		ReflectionTestUtils.setField(svc, "supportInjectionService", injector);
		return svc;
	}


	/**
	 * THE GATE, on the egress this task was opened for.
	 *
	 * <p>Two assertions that differ in ONE input: the org's export-injection setting. The
	 * merged release export used to strip and never inject, so an org at full attestation
	 * coverage exported a release SBOM carrying nothing while the single-artifact download
	 * beside it carried everything.
	 */

	/**
	 * THE REGRESSION THIS SEAM ALMOST SHIPPED: with injection ENABLED, a failure during fact
	 * resolution must still leave the document stripped and marked.
	 *
	 * <p>Before the gate, these egresses called the DB-FREE strip, which effectively cannot
	 * fail. Afterwards the ENABLED branch resolved facts from the database BEFORE inject()
	 * reached stripReservedEverywhere -- so a transient DB error served an uploader's forged
	 * properties intact, under our attribution, with no marker. Turning the feature ON made
	 * spoofing easier, which is the inverse of what this class promises.
	 */
	@Test
	void aFailedResolutionStillStripsAndMarksWhenInjectionIsEnabled() throws Exception {
		ReleaseService svc = serviceServing(FORGED_MERGED_BOM);
		OrganizationData.Settings settings = new OrganizationData.Settings();
		settings.setSupportInjection(SupportInjectionSetting.ENABLED);
		OrganizationData od = mock(OrganizationData.class);
		when(od.getSettingsWithDefaults()).thenReturn(settings);
		GetOrganizationService gos = mock(GetOrganizationService.class);
		when(gos.getOrganizationData(any())).thenReturn(Optional.of(od));

		SbomComponentSupportRepository supportRepo = mock(SbomComponentSupportRepository.class);
		// The blip: resolution throws on the very first DB touch inject() makes.
		when(supportRepo.existsSupportByOrg(any()))
				.thenThrow(new IllegalStateException("transient db failure"));
		ReflectionTestUtils.setField(svc, "supportInjectionService",
				new SupportInjectionService(mock(SbomComponentRepository.class), supportRepo, gos, null));

		String served = svc.exportReleaseSbom(UUID.randomUUID(), false, false, null,
				BomStructureType.FLAT, BomMediaType.JSON, UUID.randomUUID(),
				WhoUpdated.getAutoWhoUpdated(), null);

		assertFalse(served.contains("actively maintained"),
				"a resolution failure on an injection-ENABLED org served the uploader's forged"
						+ " level of support: " + served);
		assertFalse(served.contains("forged-marker"),
				"the uploader's forged disclosure marker survived a resolution failure: " + served);
		assertTrue(served.contains("provenance-stripped-no-disclosure"),
				"the fallback must still MARK the document, so an absent property cannot read"
						+ " as 'we checked and there is nothing to report': " + served);
	}

	/**
	 * An org that has never saved settings has a NULL settings block -- createOrganization
	 * writes only the name. Reading it must not NPE, and must report the determinate answer
	 * (DISABLED) rather than being swallowed into UNKNOWN.
	 */
	@Test
	void anOrgThatNeverSavedSettingsStripsWithoutError() throws Exception {
		ReleaseService svc = serviceServing(FORGED_MERGED_BOM);
		OrganizationData od = mock(OrganizationData.class);
		when(od.getSettingsWithDefaults()).thenReturn(new OrganizationData.Settings());
		GetOrganizationService gos = mock(GetOrganizationService.class);
		when(gos.getOrganizationData(any())).thenReturn(Optional.of(od));
		ReflectionTestUtils.setField(svc, "supportInjectionService",
				new SupportInjectionService(null, null, gos, null));

		String served = svc.exportReleaseSbom(UUID.randomUUID(), false, false, null,
				BomStructureType.FLAT, BomMediaType.JSON, UUID.randomUUID(),
				WhoUpdated.getAutoWhoUpdated(), null);
		assertFalse(served.contains("actively maintained"), served);
		assertTrue(served.contains("provenance-stripped-no-disclosure"), served);
	}

	@Test
	void theMergedExportCarriesGenuineAttestationsWhenInjectionIsEnabled() throws Exception {
		String served = serviceServingWithInjection(FORGED_MERGED_BOM,
				SupportInjectionSetting.ENABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		assertTrue(served.contains("no longer maintained"),
				"injection is ENABLED, so the merged export must carry the genuine attested"
						+ " level of support. Served: " + served);
		assertTrue(served.contains("upstream announced end of maintenance"),
				"the genuine justification did not reach the merged export: " + served);
		// The forged one is still gone: the strip runs inside injection too.
		assertFalse(served.contains("actively maintained"),
				"an uploader's forged level survived an INJECTED export -- the strip must run"
						+ " on both branches, not just the strip-only one: " + served);
		assertFalse(served.contains("forged-marker"), "forged marker survived: " + served);
	}

	@Test
	void theMergedExportCarriesNoSupportFactsWhenInjectionIsDisabled() throws Exception {
		String served = serviceServingWithInjection(FORGED_MERGED_BOM,
				SupportInjectionSetting.DISABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		assertFalse(served.contains("no longer maintained"),
				"injection is DISABLED, so no support facts may appear -- not even genuine"
						+ " ones. Served: " + served);
		assertFalse(served.contains("upstream announced end of maintenance"),
				"a genuine justification leaked into a DISABLED export: " + served);
		// And the security control is unaffected by the content choice.
		assertFalse(served.contains("actively maintained"),
				"turning injection off must never turn off the forged-provenance strip: " + served);
		assertFalse(served.contains("forged-marker"), "forged marker survived: " + served);
	}

	/** The served document carries the mark of FDAW-385 once, in metadata.properties with the value true, and no count. */
	private static void marked(String served) {
		assertEquals("true", metaProperty(served, SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY), served);
		assertEquals(1, served.split(SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY, -1).length - 1, served);
		assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY), served);
		assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY), served);
	}

	private static void notMarked(String served) {
		assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY), served);
	}

	/** Value of a document-level property of a served export, or null. */
	private static String metaProperty(String served, String name) {
		for (JsonNode p : Utils.OM.readTree(served).get("metadata").get("properties")) {
			if (name.equals(p.get("name").asText())) return p.get("value").asText();
		}
		return null;
	}

	/**
	 * T-10 (SCORE-21, SCORE-12 ADR-7) through the merged export: the injected document counts its
	 * own components in place of the uploader's forged counts; the org-DISABLED (stripOnly) and
	 * the declined (stripSilently) documents carry no count at all.
	 */
	@Test
	void theInjectedMergedExportCountsItsComponentsAndTheStrippedOnesCarryNoCount() throws Exception {
		String injected = serviceServingWithInjection(FORGED_MERGED_BOM,
				SupportInjectionSetting.ENABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);
		assertEquals("0", metaProperty(injected, "reliza:support:unidentifiedComponents"), injected);
		assertEquals("1", metaProperty(injected, "reliza:support:unassessedComponents"),
				"device-root has a purl and no facts: " + injected);
		assertFalse(injected.contains("forged-count"), "a forged count survived: " + injected);

		String disabled = serviceServingWithInjection(FORGED_MERGED_BOM,
				SupportInjectionSetting.DISABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);
		String declined = serviceServingWithInjection(FORGED_MERGED_BOM,
				SupportInjectionSetting.ENABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null,
						ExportMetadataOptions.fromCallerInput(false, null));
		for (String doc : List.of(disabled, declined)) {
			assertFalse(doc.contains("unidentifiedComponents"), "a stripped document carries a count: " + doc);
			assertFalse(doc.contains("unassessedComponents"), "a stripped document carries a count: " + doc);
		}
	}

	/** FDAW-15 row 5: an overlay read that fails costs the overlays, never the strip or the injection. */
	@Test
	void aFailedOverlayReadServesTheDocumentSweptAndInjectedWithoutOverlays() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED,
				"pkg:maven/ex/libforged@1.0.0");
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		ReflectionTestUtils.setField(ReflectionTestUtils.getField(svc, "supportInjectionService"),
				"sbomComponentOverlayRepository", overlays);

		String served = svc.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
				BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		verify(overlays).findByOrgAndCanonicalPurlIn(any(), any());
		marked(served);
		assertTrue(served.contains("libforged"), served);
		assertFalse(served.contains("vendor says so"), "the sweep did not run: " + served);
		assertFalse(served.contains("forged-marker"), "the sweep did not run: " + served);
		assertTrue(served.contains("derived-non-attested-current-state"), "the injection did not run: " + served);
	}

	// ---- FDAW-20 row 26 (FDAW-59, REQ-10): the classification drop shares the one overlay read, and a throw in any
	// step serves the document as it was before the step, marked, and leaves the build recording no key (FDAW-385)

	private static final String FORGED_KEY = "pkg:maven/ex/libforged@1.0.0";

	/** A working overlay read answering a DEV RULE row for {@link #FORGED_KEY}. */
	private static SbomComponentOverlayRepository devRuleRow() {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(UUID.randomUUID());
		row.setCanonicalPurl(FORGED_KEY);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(OverlayProvenance.RULE);
		row.setRecordData(new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, null, null, null, null,
				ComponentClassification.DEV));
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of(row));
		return overlays;
	}

	/** The injection rig's service with {@code overlays} and its injector replaced by a spy of the real one. */
	private SupportInjectionService spiedInjector(ReleaseService svc, SbomComponentOverlayRepository overlays) {
		Object injector = ReflectionTestUtils.getField(svc, "supportInjectionService");
		ReflectionTestUtils.setField(injector, "sbomComponentOverlayRepository", overlays);
		SupportInjectionService spy = spy((SupportInjectionService) injector);
		ReflectionTestUtils.setField(svc, "supportInjectionService", spy);
		return spy;
	}

	// ---- FDAW-315 (REQ-420 to REQ-422): the VDR's merged bom takes the overlays, every node kept, never injected

	/** An overlay row for {@code key}: kind COMPONENT, provenance as given. */
	private static SbomComponentOverlay overlayRow(String key, OverlayProvenance provenance,
			SbomComponentOverlayData data) {
		SbomComponentOverlay row = new SbomComponentOverlay();
		row.setOrg(UUID.randomUUID());
		row.setCanonicalPurl(key);
		row.setKind(OverlayKind.COMPONENT);
		row.setProvenance(provenance);
		row.setRecordData(data);
		return row;
	}

	/** A working overlay read answering {@code rows}. */
	private static SbomComponentOverlayRepository overlayRows(SbomComponentOverlay... rows) {
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenReturn(List.of(rows));
		return overlays;
	}

	private static final String PLAIN_KEY = "pkg:maven/ex/libplain@2.0.0";

	/**
	 * FORGED_MERGED_BOM with libforged stating an upstream supplier, licence and description, and a second component
	 * libplain that states no supplier.
	 */
	private static final String PLAIN_UPSTREAM_BOM = FORGED_MERGED_BOM.replace(
			"\"name\": \"libforged\", \"purl\": \"pkg:maven/ex/libforged@1.0.0\",",
			"\"name\": \"libforged\", \"purl\": \"pkg:maven/ex/libforged@1.0.0\","
					+ " \"supplier\": {\"name\": \"Upstream Inc\", \"url\": [\"https://up.example\"]},"
					+ " \"licenses\": [{\"license\": {\"id\": \"MIT\"}}], \"description\": \"upstream\",")
			.replace("\"components\": [\n",
					"\"components\": [\n    {\"name\": \"libplain\", \"purl\": \"" + PLAIN_KEY + "\"},\n");

	/** The VDR's merged bom of the injection rig over {@link #PLAIN_UPSTREAM_BOM} with {@code overlays}. */
	private JsonNode vdrBomWith(SbomComponentOverlayRepository overlays) throws Exception {
		assertTrue(PLAIN_UPSTREAM_BOM.contains("Upstream Inc") && PLAIN_UPSTREAM_BOM.contains("libplain"),
				"the fixture's replacements did not take: " + PLAIN_UPSTREAM_BOM);
		ReleaseService svc = serviceServingWithInjection(PLAIN_UPSTREAM_BOM, SupportInjectionSetting.ENABLED,
				FORGED_KEY);
		spiedInjector(svc, overlays);
		return svc.mergedBomForVdr(UUID.randomUUID(), UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated())
				.orElseThrow();
	}

	/** The component node named {@code name}, or null. */
	private static JsonNode node(JsonNode bom, String name) {
		for (JsonNode c : bom.get("components")) {
			if (name.equals(c.path("name").asString())) return c;
		}
		return null;
	}

	/** The forged document with a forged {@code devClassifiedExcluded} copy on the component. */
	private static JsonNode forgedWithACount() {
		JsonNode bom = Utils.OM.readTree(FORGED_MERGED_BOM);
		((ArrayNode) bom.get("components").get(0).get("properties")).addObject()
				.put("name", SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY).put("value", "9");
		return bom;
	}

	private static void sweptAndInjected(String served) {
		assertFalse(served.contains("vendor says so"), "the sweep did not run: " + served);
		assertFalse(served.contains("forged-marker"), "the sweep did not run: " + served);
		assertTrue(served.contains("derived-non-attested-current-state"), "the injection did not run: " + served);
	}

	@Test
	void aDevRuleRowDropsTheNodeFromTheOneOverlayRead() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SbomComponentOverlayRepository overlays = devRuleRow();
		ReflectionTestUtils.setField(ReflectionTestUtils.getField(svc, "supportInjectionService"),
				"sbomComponentOverlayRepository", overlays);

		String served = svc.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
				BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
		assertFalse(served.contains("libforged"), served);
		assertTrue(served.contains(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY), served);
	}

	@Test
	void aFailedReadCallsNoConsumerAndServesEveryNodeSweptAndInjected() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		spiedInjector(svc, overlays);
		List<List<String>> consumed = new ArrayList<>();

		String served = svc.applyExportMetadata(forgedWithACount(), UUID.randomUUID(), UUID.randomUUID(),
				ExportMetadataOptions.callerSilent(), null, consumed::add).toString();

		assertEquals(List.of(), consumed);
		assertTrue(served.contains("libforged"), served);
		assertFalse(served.contains("RuleCo"), served);
		marked(served);
		sweptAndInjected(served);
	}

	/**
	 * FDAW-280 3.3, TM 3: when the overlay read fails, neither include() nor remove() runs, so the egress strip
	 * ({@code stripMergeCountCopies}) is the only thing that removes a forged {@code devClassifiedIncluded} copy on a
	 * component, in either mode.
	 */
	@Test
	void aFailedReadStillStripsAForgedIncludedCopyInEitherMode() throws Exception {
		for (Boolean include : Arrays.asList(null, true)) {
			ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED,
					FORGED_KEY);
			SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
			when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
			spiedInjector(svc, overlays);
			JsonNode forged = Utils.OM.readTree(FORGED_MERGED_BOM);
			((ArrayNode) forged.get("components").get(0).get("properties")).addObject()
					.put("name", SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY).put("value", "9");

			String served = svc.applyExportMetadata(forged, UUID.randomUUID(), UUID.randomUUID(),
					ExportMetadataOptions.fromCallerInput(null, null, include), null, l -> {}).toString();

			assertTrue(served.contains("libforged"), "include " + include + ": " + served);
			assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY),
					"include " + include + ": " + served);
			sweptAndInjected(served);
		}
	}

	/**
	 * FDAW-280 3.3: {@code devClassifiedIncluded} is a document record ({@code DOCUMENT_RECORD_PROPERTIES}), so an
	 * include export that declines ReARM's internal markers still says in metadata.properties what it included.
	 */
	@Test
	void anIncludeExportWithoutInternalMetadataKeepsTheIncludedRecord() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(svc, devRuleRow());
		JsonNode doc = Utils.OM.readTree(FORGED_MERGED_BOM);
		((ArrayNode) doc.get("components").get(0).get("properties")).addObject()
				.put("name", "reliza:containerSafeVersion").put("value", "1.0.0");

		String served = svc.applyExportMetadata(doc, UUID.randomUUID(), UUID.randomUUID(),
				ExportMetadataOptions.fromCallerInput(null, false, true), null, l -> {}).toString();

		assertFalse(served.contains("reliza:containerSafeVersion"), "the internal strip did not run: " + served);
		assertTrue(served.contains("libforged"), served);
		assertEquals("1", metaProperty(served, SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY), served);
	}

	/** FDAW-385 3.1 item 4: a fill that fails after a real removal puts the removed node back and records no key. */
	@Test
	void aFailedFillAfterTheDropPutsTheNodeBackAndRecordsNoKey() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SupportInjectionService spy = spiedInjector(svc, devRuleRow());
		doThrow(new RuntimeException("fill down")).when(spy).fillOverlays(any(), any(), any(), any(), any());
		List<List<String>> consumed = new ArrayList<>();

		String served = svc.applyExportMetadata(Utils.OM.readTree(FORGED_MERGED_BOM), UUID.randomUUID(),
				UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null, consumed::add).toString();

		assertEquals(List.of(List.of(FORGED_KEY), List.of()), consumed);
		assertTrue(served.contains("libforged"), served);
		assertFalse(served.contains("RuleCo"), served);
		marked(served);
		sweptAndInjected(served);
	}

	@Test
	void aFailedRemovalServesTheNodeAndRecordsNoKey() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SupportInjectionService spy = spiedInjector(svc, devRuleRow());
		doThrow(new RuntimeException("removal down")).when(spy).excludeClassified(any(), any());
		List<List<String>> consumed = new ArrayList<>();

		String served = svc.applyExportMetadata(Utils.OM.readTree(FORGED_MERGED_BOM), UUID.randomUUID(),
				UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null, consumed::add).toString();

		assertEquals(List.of(List.of(FORGED_KEY), List.of()), consumed);
		assertTrue(served.contains("libforged"), served);
		assertFalse(served.contains("RuleCo"), served);
		marked(served);
		sweptAndInjected(served);
	}

	/**
	 * FDAW-385 with FDAW-369: when the removal or the fill fails, the names consumer gets the planned names first and
	 * an empty list last, as the keys consumer does, since nothing is then left out.
	 */
	@Test
	void aFailedRemovalOrFillHandsTheNamesConsumerAnEmptyListLast() throws Exception {
		for (String step : List.of("removal", "fill")) {
			ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
			SupportInjectionService spy = spiedInjector(svc, devRuleRow());
			if ("removal".equals(step)) doThrow(new RuntimeException("removal down")).when(spy).excludeClassified(any(), any());
			else doThrow(new RuntimeException("fill down")).when(spy).fillOverlays(any(), any(), any(), any(), any());
			List<ExclusionNames.NameList> names = new ArrayList<>();

			String served = svc.applyExportMetadata(Utils.OM.readTree(FORGED_MERGED_BOM), UUID.randomUUID(),
					UUID.randomUUID(), ExportMetadataOptions.callerSilent(), null, l -> {}, names::add).toString();

			assertEquals(2, names.size(), step + ": " + names);
			assertEquals(1, names.get(0).components().size(), step + ": " + names);
			assertEquals(List.of(), names.get(1).components(), step + ": " + names);
			assertFalse(names.get(1).truncated(), step);
			assertTrue(served.contains("libforged"), step + ": " + served);
			marked(served);
		}
	}

	// ---- FDAW-385 (ARCHITECTURE round 5, 3.1): the mark of a document whose overlay step failed

	private static final String UNAVAILABLE = SupportBomInjector.DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY;

	private static SbomComponentOverlayRepository failingRead() {
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		return overlays;
	}

	/** {@code doc} through the seam of {@code svc}, with {@code options} and no profile; every list the seam hands over. */
	private static String seam(ReleaseService svc, JsonNode doc, ExportMetadataOptions options,
			List<List<String>> consumed) throws Exception {
		return svc.applyExportMetadata(doc, UUID.randomUUID(), UUID.randomUUID(), options, null, consumed::add).toString();
	}

	/** U4: a throw halfway through the removal, or halfway through the fill, serves no half-finished document. */
	@Test
	void aStepThatFailsHalfwayServesTheComponentsAsBeforeIt() throws Exception {
		SbomComponentOverlay supplier = overlayRow(PLAIN_KEY, OverlayProvenance.MANUAL, new SbomComponentOverlayData(
				"SetCo", null, null, null, null, null, null, null, null, null, null, null));
		SbomComponentOverlay dev = overlayRow(FORGED_KEY, OverlayProvenance.RULE, new SbomComponentOverlayData("RuleCo",
				null, null, null, null, null, null, null, null, null, null, ComponentClassification.DEV));
		// what the seam serves when there is no overlay row at all: the components as the merge has them
		ReleaseService clean = serviceServingWithInjection(PLAIN_UPSTREAM_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(clean, overlayRows());
		JsonNode before = Utils.OM.readTree(seam(clean, Utils.OM.readTree(PLAIN_UPSTREAM_BOM),
				ExportMetadataOptions.callerSilent(), new ArrayList<>())).get("components");
		assertEquals(2, before.size());

		for (boolean inTheRemoval : new boolean[] { true, false }) {
			ReleaseService svc = serviceServingWithInjection(PLAIN_UPSTREAM_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
			SupportInjectionService spy = spiedInjector(svc, overlayRows(supplier, dev));
			org.mockito.stubbing.Answer<Object> halfway = inv -> {
				inv.callRealMethod();
				throw new RuntimeException("halfway");
			};
			if (inTheRemoval) doAnswer(halfway).when(spy).excludeClassified(any(), any());
			else doAnswer(halfway).when(spy).fillOverlays(any(), any(), any(), any(), any());
			List<List<String>> consumed = new ArrayList<>();

			String served = seam(svc, Utils.OM.readTree(PLAIN_UPSTREAM_BOM), ExportMetadataOptions.callerSilent(), consumed);

			assertEquals(before, Utils.OM.readTree(served).get("components"), "in the removal: " + inTheRemoval);
			assertFalse(served.contains("SetCo"), served);
			assertEquals(List.of(), consumed.get(consumed.size() - 1));
			marked(served);
		}
	}

	/** U5, U6: a step that worked, and an export that asked to include the DEV components, carry no mark. */
	@Test
	void noMarkOnSuccessNorInTheIncludeMode() throws Exception {
		ReleaseService works = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(works, devRuleRow());
		String left = seam(works, Utils.OM.readTree(FORGED_MERGED_BOM), ExportMetadataOptions.callerSilent(), new ArrayList<>());
		assertFalse(left.contains("libforged"), left);
		notMarked(left);

		ReleaseService fails = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(fails, failingRead());
		String included = seam(fails, Utils.OM.readTree(FORGED_MERGED_BOM),
				ExportMetadataOptions.fromCallerInput(null, null, true), new ArrayList<>());
		assertTrue(included.contains("libforged"), included);
		notMarked(included);
	}

	/** {@code bom} with a copy of the mark in the document's metadata, on its first component and on a nested one. */
	private static JsonNode withForgedMarks(String bom) {
		ObjectNode doc = (ObjectNode) Utils.OM.readTree(bom);
		mark((ObjectNode) doc.get("metadata"));
		ObjectNode first = (ObjectNode) doc.get("components").get(0);
		mark(first);
		mark(first.putArray("components").addObject().put("type", "library").put("name", "nested"));
		return doc;
	}

	private static void mark(ObjectNode holder) {
		ArrayNode properties = holder.get("properties") instanceof ArrayNode a ? a : holder.putArray("properties");
		properties.addObject().put("name", UNAVAILABLE).put("value", "true");
	}

	/** U7 (threat model T3): an uploaded mark cannot block Finalize or a TEA publication; the seam alone writes it. */
	@Test
	void anUploadedMarkIsNeverServed() throws Exception {
		String keyless = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"metadata\":{},"
				+ "\"components\":[{\"type\":\"library\",\"name\":\"no-key\"}]}";
		ExportMetadataOptions include = ExportMetadataOptions.fromCallerInput(null, null, true);
		record Case(String what, String bom, SbomComponentOverlayRepository overlays, ExportMetadataOptions options) {}
		for (Case c : List.of(
				new Case("the step works", PLAIN_UPSTREAM_BOM, devRuleRow(), ExportMetadataOptions.callerSilent()),
				new Case("include", PLAIN_UPSTREAM_BOM, devRuleRow(), include),
				new Case("include, the read fails", PLAIN_UPSTREAM_BOM, failingRead(), include),
				new Case("no overlay row", PLAIN_UPSTREAM_BOM, overlayRows(), ExportMetadataOptions.callerSilent()),
				new Case("no component key", keyless, devRuleRow(), ExportMetadataOptions.callerSilent()))) {
			ReleaseService svc = serviceServingWithInjection(c.bom(), SupportInjectionSetting.ENABLED, FORGED_KEY);
			spiedInjector(svc, c.overlays());
			String served = seam(svc, withForgedMarks(c.bom()), c.options(), new ArrayList<>());
			assertFalse(served.contains(UNAVAILABLE), c.what() + ": " + served);
			assertTrue(served.contains("nested"), c.what() + ": " + served);
		}
		ReleaseService fails = serviceServingWithInjection(PLAIN_UPSTREAM_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(fails, failingRead());
		marked(seam(fails, withForgedMarks(PLAIN_UPSTREAM_BOM), ExportMetadataOptions.callerSilent(), new ArrayList<>()));
	}

	/** U8 (threat model T4): the mark is a document record, so an export without internal metadata keeps it. */
	@Test
	void anExportWithoutInternalMetadataKeepsTheMark() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(svc, failingRead());
		JsonNode doc = Utils.OM.readTree(FORGED_MERGED_BOM);
		((ArrayNode) doc.get("components").get(0).get("properties")).addObject()
				.put("name", "reliza:containerSafeVersion").put("value", "1.0.0");

		String served = seam(svc, doc, ExportMetadataOptions.fromCallerInput(null, false, null), new ArrayList<>());

		assertFalse(served.contains("reliza:containerSafeVersion"), "the internal strip did not run: " + served);
		marked(served);
	}

	/** U9: a publication's document is made and marked, never refused here, also when its request asks to include DEV. */
	@Test
	void aPublicationDocumentIsMarkedAndDoesNotThrow() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		spiedInjector(svc, failingRead());
		ReleaseData rd = mock(ReleaseData.class);
		when(rd.getOrg()).thenReturn(UUID.randomUUID());
		when(rd.getUuid()).thenReturn(UUID.randomUUID());
		List<List<String>> consumed = new ArrayList<>();

		JsonNode document = svc.generateMergedBomForPublication(rd, new ReleaseService.PublicationMergeRequest(
				java.util.Set.of(), false, false, BomStructureType.FLAT, null,
				ExportMetadataOptions.fromCallerInput(null, null, true), null), WhoUpdated.getAutoWhoUpdated(),
				consumed::add);

		assertTrue(OverlayClassificationExclusion.isUnavailable(document));
		marked(document.toString());
		assertTrue(document.toString().contains("libforged"), document.toString());
		assertEquals(List.of(), consumed);
	}

	// ---- FDAW-280 S4 and S3 (read once): a publication always leaves DEV out; the include mode keeps the one read

	@Test
	void aPublicationLeavesTheDevNodeOutEvenWhenItsRequestAsksToIncludeIt() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SbomComponentOverlayRepository overlays = devRuleRow();
		ReflectionTestUtils.setField(ReflectionTestUtils.getField(svc, "supportInjectionService"),
				"sbomComponentOverlayRepository", overlays);
		ReleaseData rd = mock(ReleaseData.class);
		when(rd.getOrg()).thenReturn(UUID.randomUUID());
		when(rd.getUuid()).thenReturn(UUID.randomUUID());
		List<List<String>> consumed = new ArrayList<>();

		String served = svc.generateMergedBomForPublication(rd, new ReleaseService.PublicationMergeRequest(
				Set.of(), false, false, BomStructureType.FLAT, null,
				ExportMetadataOptions.fromCallerInput(null, null, true), null), WhoUpdated.getAutoWhoUpdated(),
				consumed::add).toString();

		assertFalse(served.contains("libforged"), served);
		assertTrue(served.contains(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY), served);
		assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY), served);
		assertEquals(List.of(List.of(FORGED_KEY)), consumed);
		verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
	}

	@Test
	void theIncludeModeKeepsAndFillsTheDevNodeFromTheOneOverlayRead() throws Exception {
		ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED, FORGED_KEY);
		SbomComponentOverlayRepository overlays = devRuleRow();
		spiedInjector(svc, overlays);
		List<List<String>> consumed = new ArrayList<>();

		String served = svc.applyExportMetadata(Utils.OM.readTree(FORGED_MERGED_BOM), UUID.randomUUID(),
				UUID.randomUUID(), ExportMetadataOptions.fromCallerInput(null, null, true), null, consumed::add)
				.toString();

		verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
		assertEquals(List.of(List.of()), consumed);
		assertTrue(served.contains("libforged"), served);
		assertTrue(served.contains("RuleCo"), "the DEV node's empty supplier is filled: " + served);
		assertEquals("1", metaProperty(served, SupportBomInjector.DEV_CLASSIFIED_INCLUDED_PROPERTY), served);
		assertFalse(served.contains(SupportBomInjector.DEV_CLASSIFIED_EXCLUDED_PROPERTY), served);
		sweptAndInjected(served);
	}

	@Test
	void classifyOnlyReadsTheOverlaysOnceInEachModeAndFillsNothing() throws Exception {
		for (DevClassifiedMode mode : DevClassifiedMode.values()) {
			ReleaseService svc = serviceServingWithInjection(FORGED_MERGED_BOM, SupportInjectionSetting.ENABLED,
					FORGED_KEY);
			SbomComponentOverlayRepository overlays = devRuleRow();
			SupportInjectionService spy = spiedInjector(svc, overlays);
			JsonNode doc = Utils.OM.readTree(FORGED_MERGED_BOM);

			OverlayClassificationExclusion.DevClassified d = spy.classifyOnly(doc, UUID.randomUUID(), mode);

			verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
			verify(spy, never()).fillOverlays(any(), any(), any(), any(), any());
			assertEquals(new OverlayClassificationExclusion.DevClassified(mode, 1), d);
			assertFalse(doc.toString().contains("RuleCo"), mode + ": " + doc);
			assertEquals(DevClassifiedMode.INCLUDE == mode, doc.toString().contains("libforged"), mode + ": " + doc);
		}
	}

	@Test
	void forgedSupportPropertiesDoNotSurviveTheMergedExport() throws Exception {
		String served = serviceServing(FORGED_MERGED_BOM).exportReleaseSbom(
				UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
				BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		assertFalse(served.contains("actively maintained"),
				"an uploader's forged level of support reached the merged release export, where"
						+ " SupportBomInjector's contract says every reliza:support:* property"
						+ " was written by us. Served BOM: " + served);
		assertFalse(served.contains("vendor says so"),
				"forged justification survived the merged export: " + served);
		assertFalse(served.contains("ACTIVELY_SUPPORTED"),
				"forged status survived on the root self-component: " + served);
		assertFalse(served.contains("forged-marker"),
				"an uploader stamped our own disclosure marker and it survived: " + served);
		// FDAW-13 T-11: the justified unknowns of FDAW-1 D5, on the component and in metadata.
		assertFalse(served.contains("reliza:support:justifiedUnknown:"),
				"an uploader's forged justified unknown survived the merged export: " + served);
	}

	/**
	 * The declarations strip THROUGH THE EGRESS, not at the injector. The unit test proves the
	 * tree edit; this proves the merged export actually performs it, which is the question a
	 * reader of SupportBomInjector's contract is really asking.
	 */
	@Test
	void aForgedDeclarationsBlockDoesNotSurviveTheMergedExport() throws Exception {
		String served = serviceServing(FORGED_MERGED_BOM).exportReleaseSbom(
				UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
				BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		assertFalse(served.contains("Forged Assessor Inc."),
				"an uploader's forged assessor reached the merged export: " + served);
		assertFalse(served.contains("forged-claim"),
				"an uploader's forged claim reached the merged export: " + served);
	}

	@Test
	void theExportIsMarkedAsOursAndKeepsPropertiesWeDoNotOwn() throws Exception {
		String served = serviceServing(FORGED_MERGED_BOM).exportReleaseSbom(
				UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
				BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);

		// Exactly one, ours. Two would mean the sweep ran after the stamp rather than before.
		assertTrue(served.contains("reliza:support:disclosure"),
				"the served document carries no disclosure marker at all: " + served);
		// The STRIPPED-ONLY value, not the current-state one. This egress injects nothing, and
		// the current-state marker would tell a reader that a component with no support
		// property has no recorded date -- across the whole document, including components we
		// hold an end-of-support date for.
		assertTrue(served.contains("provenance-stripped-no-disclosure"),
				"a swept-but-not-disclosed export must not claim a current-state disclosure: "
						+ served);
		assertFalse(served.contains("derived-non-attested-current-state"),
				"the merged export injects nothing, so it must not carry the current-state"
						+ " disclosure marker: " + served);
		assertFalse(served.replaceFirst("reliza:support:disclosure", "")
						.contains("reliza:support:disclosure"),
				"more than one disclosure marker in the served document: " + served);
		// The strip is scoped to the namespaces we own. It is not a general property purge.
		assertTrue(served.contains("some:other:property"),
				"the strip removed a property outside the reliza:support: namespace: " + served);
	}

	/**
	 * The merged bom with a lifecycle milestone the SOURCE declared on the component this
	 * test attests -- what inject() overwrites, and what the VDR must keep -- plus one forged
	 * property, which every reader must still drop.
	 */
	private static final String BOM_WITH_SOURCE_MILESTONE = """
			{
			  "bomFormat": "CycloneDX",
			  "specVersion": "1.6",
			  "metadata": {"component": {"name": "device-root", "purl": "pkg:generic/device-root@1.0.0"}},
			  "components": [
				{
				  "name": "libforged", "purl": "pkg:maven/ex/libforged@1.0.0",
				  "properties": [
					{"name": "cdx:lifecycle:milestone:endOfSupport", "value": "2099-01-01"},
					{"name": "reliza:support:levelOfSupport", "value": "actively maintained"}
				  ]
				}
			  ]
			}""";

	/**
	 * THE VDR IS NOT ONE OF THE GATED EGRESSES -- and the sweep alone could not make that
	 * true. The VDR used to read the merged bom through the export's gate and then sweep it,
	 * but inject() owns the standard cdx:lifecycle:milestone:* keys on an attested component
	 * (it deletes the source's and writes the attestation's, or nothing), and the sweep only
	 * removes reliza:*. So with injection ON the VDR carried the attestation's dates -- here,
	 * none, so the source's 2099 end-of-support vanished -- and with it OFF the source's. A
	 * disclosure report's lifecycle dates tracked a setting about BOM exports.
	 */
	@Test
	void theVdrReadsTheSameMergedBomWhateverTheInjectionSetting() throws Exception {
		String purl = "pkg:maven/ex/libforged@1.0.0";
		// FDAW-315 row 6: a MANUAL licence overlay on both rigs changes nothing of the comparison
		ReleaseService enabledRig = serviceServingWithInjection(BOM_WITH_SOURCE_MILESTONE,
				SupportInjectionSetting.ENABLED, purl);
		spiedInjector(enabledRig, overlayRows(overlayRow(FORGED_KEY, OverlayProvenance.MANUAL,
				new SbomComponentOverlayData(null, "Apache-2.0", null, null, null, null, null, null, null))));
		ReleaseService disabledRig = serviceServingWithInjection(BOM_WITH_SOURCE_MILESTONE,
				SupportInjectionSetting.DISABLED, purl);
		spiedInjector(disabledRig, overlayRows(overlayRow(FORGED_KEY, OverlayProvenance.MANUAL,
				new SbomComponentOverlayData(null, "Apache-2.0", null, null, null, null, null, null, null))));
		String enabled = enabledRig
				.mergedBomForVdr(UUID.randomUUID(), UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated())
				.orElseThrow().toString();
		String disabled = disabledRig
				.mergedBomForVdr(UUID.randomUUID(), UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated())
				.orElseThrow().toString();
		assertEquals(disabled, enabled,
				"the VDR's merged bom changed with the org's BOM-export injection setting");
		assertTrue(enabled.contains("2099-01-01"),
				"the source-declared end-of-support was lost from the VDR: " + enabled);
		assertFalse(enabled.contains("no longer maintained"),
				"an attested level was injected into the VDR: " + enabled);
		assertFalse(enabled.contains("actively maintained"),
				"the forged property survived into the VDR: " + enabled);
		assertTrue(enabled.contains("provenance-stripped-no-disclosure"), enabled);
		assertTrue(enabled.contains("\"Apache-2.0\"") && disabled.contains("\"Apache-2.0\""),
				"the overlay licence is missing from a VDR: " + enabled);
	}

	/** FDAW-74 row 4: a displayed version an upload carries on a component is swept from the VDR's merged bom. */
	@Test
	void theVdrsMergedBomCarriesNoDisplayedVersionCopy() throws Exception {
		String forged = FORGED_MERGED_BOM.replace("{\"name\": \"some:other:property\"",
				"{\"name\": \"reliza:displayedVersion\", \"value\": \"forged\"}, {\"name\": \"some:other:property\"");
		assertTrue(forged.contains("reliza:displayedVersion"), "the control: the served document holds a copy");
		String vdr = serviceServing(forged)
				.mergedBomForVdr(UUID.randomUUID(), UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated())
				.orElseThrow().toString();
		assertFalse(vdr.contains("reliza:displayedVersion"), vdr);
		assertTrue(vdr.contains("some:other:property"), vdr);
	}

	/** FDAW-315 row 1: a MANUAL supplier, licence and description replace the uploaded ones in the VDR's bom. */
	@Test
	void theVdrsMergedBomTakesTheManualOverlayValues() throws Exception {
		SbomComponentOverlayRepository overlays = overlayRows(overlayRow(FORGED_KEY, OverlayProvenance.MANUAL,
				new SbomComponentOverlayData("Person Co", "MIT OR CC0-1.0", "person text", null, null, null, null,
						null, null)));
		JsonNode vdr = vdrBomWith(overlays);
		JsonNode forged = node(vdr, "libforged");
		assertEquals(Utils.OM.readTree("{\"name\":\"Person Co\"}"), forged.get("supplier"), vdr.toString());
		assertEquals(Utils.OM.readTree("[{\"expression\":\"MIT OR CC0-1.0\"}]"), forged.get("licenses"),
				vdr.toString());
		assertEquals("person text", forged.path("description").asString(), vdr.toString());
		String served = vdr.toString();
		assertFalse(served.contains("vendor says so"), "the sweep did not run: " + served);
		assertFalse(served.contains("forged-marker"), "the sweep did not run: " + served);
		assertFalse(served.contains("derived-non-attested-current-state"), "the VDR was injected: " + served);
		verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
	}

	/** FDAW-315 row 2: a MANUAL licence alone replaces the licence; supplier and description stay as uploaded. */
	@Test
	void aManualLicenceAloneLeavesTheUploadedSupplierAndDescription() throws Exception {
		JsonNode vdr = vdrBomWith(overlayRows(overlayRow(FORGED_KEY, OverlayProvenance.MANUAL,
				new SbomComponentOverlayData(null, "Apache-2.0", null, null, null, null, null, null, null))));
		JsonNode forged = node(vdr, "libforged");
		assertEquals(Utils.OM.readTree("[{\"license\":{\"id\":\"Apache-2.0\"}}]"), forged.get("licenses"),
				vdr.toString());
		assertEquals(Utils.OM.readTree("{\"name\":\"Upstream Inc\",\"url\":[\"https://up.example\"]}"),
				forged.get("supplier"), vdr.toString());
		assertEquals("upstream", forged.path("description").asString(), vdr.toString());
	}

	/** FDAW-315 row 3: a RULE supplier fills only a node that states none. */
	@Test
	void aRuleSupplierFillsOnlyTheNodeWithoutOne() throws Exception {
		SbomComponentOverlayData d = new SbomComponentOverlayData("RuleCo", null, null, null, null, null, null, null,
				null, null, null);
		JsonNode vdr = vdrBomWith(overlayRows(overlayRow(FORGED_KEY, OverlayProvenance.RULE, d),
				overlayRow(PLAIN_KEY, OverlayProvenance.RULE, d)));
		assertEquals("Upstream Inc", node(vdr, "libforged").path("supplier").path("name").asString(), vdr.toString());
		assertEquals(Utils.OM.readTree("{\"name\":\"RuleCo\"}"), node(vdr, "libplain").get("supplier"),
				vdr.toString());
	}

	/** FDAW-315 row 4: the VDR keeps a DEV-classified node (INCLUDE), filled by the fill rule. */
	@Test
	void theVdrKeepsADevClassifiedNode() throws Exception {
		SbomComponentOverlayRepository overlays = devRuleRow();
		JsonNode vdr = vdrBomWith(overlays);
		assertTrue(null != node(vdr, "libforged"), "the DEV-classified node left the VDR: " + vdr);
		assertEquals("Upstream Inc", node(vdr, "libforged").path("supplier").path("name").asString(), vdr.toString());
		assertTrue(null != node(vdr, "libplain"), vdr.toString());
		verify(overlays, times(1)).findByOrgAndCanonicalPurlIn(any(), any());
	}

	/** FDAW-315 row 5: a failed overlay read serves the VDR's bom swept and marked, without the overlays. */
	@Test
	void aFailedOverlayReadServesTheVdrsBomWithoutOverlays() throws Exception {
		SbomComponentOverlayRepository overlays = mock(SbomComponentOverlayRepository.class);
		when(overlays.findByOrgAndCanonicalPurlIn(any(), any())).thenThrow(new RuntimeException("overlay read down"));
		JsonNode vdr = vdrBomWith(overlays);
		String served = vdr.toString();
		assertFalse(served.contains("vendor says so"), "the sweep did not run: " + served);
		assertTrue(served.contains("provenance-stripped-no-disclosure"), served);
		assertEquals("Upstream Inc", node(vdr, "libforged").path("supplier").path("name").asString(), served);
		assertEquals("MIT", node(vdr, "libforged").get("licenses").get(0).path("license").path("id").asString(),
				served);
	}

	/**
	 * The contrast that makes the test above necessary: the injected EXPORT does rewrite the
	 * milestone keys, by design. Reading the un-injected bom, not sweeping harder, is what
	 * keeps the VDR out of it.
	 */
	@Test
	void theInjectedExportOwnsTheMilestoneKeysTheVdrMustNot() throws Exception {
		String served = serviceServingWithInjection(BOM_WITH_SOURCE_MILESTONE,
				SupportInjectionSetting.ENABLED, "pkg:maven/ex/libforged@1.0.0")
				.exportReleaseSbom(UUID.randomUUID(), false, false, null, BomStructureType.FLAT,
						BomMediaType.JSON, UUID.randomUUID(), WhoUpdated.getAutoWhoUpdated(), null);
		assertFalse(served.contains("2099-01-01"),
				"inject() owns cdx:lifecycle:milestone:* on an attested component, and this"
						+ " attestation carries no end-of-support, so the source's must not survive"
						+ " the injected export: " + served);
		assertTrue(served.contains("no longer maintained"), served);
	}
}
