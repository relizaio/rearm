/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.cyclonedx.Version;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Component.Type;
import org.cyclonedx.model.ExternalReference;
import org.cyclonedx.model.vulnerability.Vulnerability;
import org.cyclonedx.parsers.JsonParser;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AssessmentDisclosure;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.VdrAnalysisState;
import io.reliza.model.WhoUpdated;
import io.reliza.dto.HistoricallyResolvedFinding;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.kev.KevCatalogStateService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-7 row 11 (3.6): what a package VDR or CycloneDX VEX adds for its pinned release SBOM: one {@code bom}
 * external reference on the metadata component, and per finding one BOM-Link affect per component of the
 * pinned document carrying the finding's purl, beside the purl affect. The builder's own wiring is
 * covered over the test database by PackagePartGeneratorsIntegrationTest (row 12); a null pin keeps the
 * existing VDR suites' bytes.
 */
class ReleaseServiceBomLinkTest {

	static final UUID SERIAL = UUID.fromString("3e671687-395b-41f5-a30f-a58921a69b79");
	static final ReleaseSbomRef PIN = new ReleaseSbomRef(SERIAL, 2, "ab".repeat(32), UUID.randomUUID());
	static final String CDX = "pkg:npm/left-pad@1.3.0";
	static final String SYFT_REF = "pkg:deb/debian/zlib@1.3?package-id=abc";
	static final String SYFT_PURL = "pkg:deb/debian/zlib@1.3?arch=amd64&distro=debian-13";
	static final String UUID_PURL = "pkg:maven/org.acme/core@2.0";
	static final String UUID_REF = "0e9f6c47-2d5c-4b9e-8a0f-36f1b2c4d5e6";
	static final String NESTED = "pkg:npm/nested@5";

	/** The pinned document: cdxgen-, syft- and uuid-shaped components, a HIERARCHICAL parent with a nested one. */
	static JsonNode pinned() {
		return Utils.OM.readTree("""
				{"bomFormat": "CycloneDX", "specVersion": "1.6", "serialNumber": "urn:uuid:%s", "version": 2,
				 "metadata": {"component": {"type": "application", "name": "pump", "bom-ref": "root",
				   "purl": "pkg:generic/pump@1"}},
				 "components": [
				   {"type": "library", "name": "left-pad", "bom-ref": "%s", "purl": "%s"},
				   {"type": "library", "name": "zlib", "bom-ref": "%s", "purl": "%s"},
				   {"type": "library", "name": "core", "bom-ref": "%s", "purl": "%s"},
				   {"type": "library", "name": "parent", "bom-ref": "parent", "purl": "pkg:npm/parent@4",
				    "components": [{"type": "library", "name": "nested", "bom-ref": "n5", "purl": "%s"}]},
				   {"type": "library", "name": "twice-a", "bom-ref": "x", "purl": "pkg:npm/twice@9"},
				   {"type": "library", "name": "twice-b", "bom-ref": "y", "purl": "pkg:npm/twice@9"}]}"""
				.formatted(SERIAL, CDX, CDX, SYFT_REF, SYFT_PURL, UUID_REF, UUID_PURL, NESTED));
	}

	static List<Vulnerability.Version> versions() {
		Vulnerability.Version v = new Vulnerability.Version();
		v.setRange("vers:npm/<1.3.1");
		v.setStatus(Vulnerability.Version.Status.AFFECTED);
		return List.of(v);
	}

	static List<String> refs(List<Vulnerability.Affect> affects) {
		return affects.stream().map(Vulnerability.Affect::getRef).toList();
	}

	@Test
	void aFindingOnEachShapeGetsOneBomLinkToItsComponentWithThePurlAffectsVersions() {
		BomLinkIndex idx = BomLinkIndex.of(pinned());
		String base = "urn:cdx:" + SERIAL + "/2#";
		List<Vulnerability.Affect> cdx = ReleaseService.bomLinkAffects(PIN, idx, CDX, versions(), "CVE-1");
		assertEquals(List.of(base + CDX), refs(cdx));
		assertEquals("vers:npm/<1.3.1", cdx.get(0).getVersions().get(0).getRange());
		assertEquals(List.of(base + SYFT_REF), refs(ReleaseService.bomLinkAffects(PIN, idx, "pkg:deb/debian/zlib@1.3",
				versions(), "CVE-2")), "the qualifier-free finding purl");
		assertEquals(List.of(base + UUID_REF), refs(ReleaseService.bomLinkAffects(PIN, idx, UUID_PURL, List.of(),
				"CVE-3")));
		assertEquals(List.of(base + "n5"), refs(ReleaseService.bomLinkAffects(PIN, idx, NESTED, List.of(), "CVE-4")),
				"the nested component too");
		assertNull(ReleaseService.bomLinkAffects(PIN, idx, NESTED, List.of(), "CVE-4").get(0).getVersions(),
				"no versions when the purl affect has none");
		assertEquals(List.of(), ReleaseService.bomLinkAffects(PIN, idx, "pkg:npm/elsewhere@1", versions(), "CVE-5"),
				"a purl in no component: the purl affect only");
		assertEquals(List.of(base + "x", base + "y"),
				refs(ReleaseService.bomLinkAffects(PIN, idx, "pkg:npm/twice@9", List.of(), "CVE-6")), "document order");
		assertEquals(List.of(), ReleaseService.bomLinkAffects(null, null, CDX, versions(), "CVE-7"), "no pin, no link");
	}

	@Test
	void aPurlCarriedByMoreThanTheCapIsLinkedUpToTheCapWithOneWarn() {
		StringBuilder components = new StringBuilder();
		for (int i = 0; i < 130; i++) {
			if (i > 0) components.append(',');
			components.append("{\"type\":\"library\",\"name\":\"c\",\"bom-ref\":\"r").append(i)
					.append("\",\"purl\":\"pkg:npm/many@1\"}");
		}
		BomLinkIndex idx = BomLinkIndex.of(Utils.OM.readTree("{\"components\":[" + components + "]}"));
		List<LogEvent> warns = Collections.synchronizedList(new ArrayList<>());
		AbstractAppender appender = new AbstractAppender("fdaw7-cap-" + UUID.randomUUID(), null, null, true,
				Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				if (Level.WARN == event.getLevel()) warns.add(event.toImmutable());
			}
		};
		appender.start();
		var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseService.class);
		Level level = logger.getLevel();
		Configurator.setLevel(ReleaseService.class.getName(), Level.WARN);
		logger.addAppender(appender);
		try {
			List<Vulnerability.Affect> affects = ReleaseService.bomLinkAffects(PIN, idx, "pkg:npm/many@1", List.of(),
					"CVE-9");
			assertEquals(BomLinkIndex.MAX_LINKS_PER_FINDING, affects.size());
			assertEquals("urn:cdx:" + SERIAL + "/2#r0", affects.get(0).getRef());
		} finally {
			logger.removeAppender(appender);
			appender.stop();
			Configurator.setLevel(ReleaseService.class.getName(), level);
		}
		assertEquals(1, warns.size());
		assertTrue(warns.get(0).getMessage().getFormattedMessage().contains("130 components of the pinned release SBOM "
				+ SERIAL + " carry its purl; the first 100 are linked"), warns.get(0).getMessage().getFormattedMessage());
	}

	// ---------------------------------------------------------------- FDAW-152 T-2 / T-3: the device link

	static final String ROOT_REF = "pkg:generic/IT%20Run%20org/GlucoView@2.4.0";
	static final String DEVICE = "urn:cdx:" + SERIAL + "/2#pkg:generic/IT%2520Run%2520org/GlucoView@2.4.0";
	static final String AXIOS = "pkg:npm/axios@1.7.7";
	static final String VITE = "pkg:npm/vite@5.4.8";
	static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-000000152001");
	static final UUID PRODUCT = UUID.fromString("00000000-0000-0000-0000-000000152002");
	static final UUID SRC_A = UUID.fromString("bcd5af33-0000-4000-8000-000000152003");
	static final UUID SRC_B = UUID.fromString("9f6b807b-0000-4000-8000-000000152004");
	static final String HISTORIC = "CVE-2020-0001";
	/** The release that resolved {@link #HISTORIC}: a uuid and a version (FDAW-152 3.8). */
	static final UUID RESOLVING = UUID.fromString("5a1e0000-0000-4000-8000-000000152005");

	/** The pinned release SBOM of the package: the device root (bom-ref = its purl) and axios; vite is not listed. */
	static JsonNode devicePinned(boolean rootBomRef) {
		ObjectNode d = Utils.OM.createObjectNode();
		d.put("bomFormat", "CycloneDX").put("specVersion", "1.6").put("serialNumber", "urn:uuid:" + SERIAL)
				.put("version", 2);
		ObjectNode root = d.putObject("metadata").putObject("component");
		root.put("type", "application").put("name", "GlucoView").put("purl", ROOT_REF);
		if (rootBomRef) root.put("bom-ref", ROOT_REF);
		d.putArray("components").addObject().put("type", "library").put("name", "axios").put("bom-ref", "axios-ref")
				.put("purl", AXIOS);
		return d;
	}

	static VulnerabilityDto deviceFinding(String purl, String id, boolean kev, UUID source) {
		return new VulnerabilityDto(purl, id, VulnerabilitySeverity.HIGH, Set.of(),
				new LinkedHashSet<>(List.of(new FindingSourceDto(UUID.randomUUID(), source, null))), Set.of(), null,
				null, null, null, null, null, null, null, kev);
	}

	static ReleaseData release(UUID uuid) {
		ReleaseData rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", uuid);
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "sidComponentName", "GlucoView");
		rd.setVersion("2.4.0");
		return rd;
	}

	/**
	 * A ReleaseService over mocks for a product release with two component-release sources that carry no purl
	 * identifier (so their preferred bom identifier is their uuid), four findings (axios listed, vite not and KEV,
	 * one without purl, one on the root's own purl), and one historically resolved finding.
	 */
	static ReleaseService deviceService(JsonNode pinnedDocument) throws Exception {
		ReleaseService svc = new ReleaseService(null) {
			@Override
			public VdrAnalysisState.Derived vdrAnalysisStateOf(ReleaseData rd) {
				return new VdrAnalysisState.Derived(VdrAnalysisState.COMPLETED, null, null, 1, 0, 0);
			}

			@Override
			Optional<JsonNode> mergedBomForVdr(UUID releaseUuid, UUID org, WhoUpdated wu) {
				return Optional.empty();
			}
		};
		RebomService rebom = mock(RebomService.class);
		doReturn(pinnedDocument).when(rebom).findBomByVersion(SERIAL, ORG, 2);
		GetOrganizationService orgs = mock(GetOrganizationService.class);
		when(orgs.getOrganizationData(any())).thenReturn(Optional.empty());
		GetComponentService components = mock(GetComponentService.class);
		when(components.getComponentData(any())).thenReturn(Optional.empty());
		SharedReleaseService shared = mock(SharedReleaseService.class);
		when(shared.getReleaseData(SRC_A)).thenReturn(Optional.of(release(SRC_A)));
		when(shared.getReleaseData(SRC_B)).thenReturn(Optional.of(release(SRC_B)));
		KevCatalogStateService kev = mock(KevCatalogStateService.class);
		when(kev.forOrg(any())).thenReturn(Optional.empty());
		VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
		when(records.getDataByOrgAndPrimaryVulnIds(any(), any())).thenReturn(Map.of());
		when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
		FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
		when(resolver.liveFindings(any())).thenReturn(List.of(
				deviceFinding(AXIOS, "CVE-2024-0001", false, SRC_A),
				deviceFinding(VITE, "CVE-2025-31125", true, SRC_B),
				deviceFinding(null, "CVE-2024-0002", false, SRC_A),
				deviceFinding(ROOT_REF, "CVE-2024-0003", false, SRC_B)));
		when(resolver.candidatesByKey(any())).thenReturn(Map.of());
		when(resolver.sourceCandidates(any(), any())).thenReturn(Map.of());
		when(resolver.analysisByKey(any())).thenReturn(Map.of());
		FindingComparisonService comparison = mock(FindingComparisonService.class);
		when(comparison.findHistoricallyResolvedForRelease(any(), anyBoolean(), any())).thenReturn(List.of(
				new HistoricallyResolvedFinding(deviceFinding("pkg:npm/old@1.0.0", HISTORIC, false, SRC_A),
						RESOLVING, "2.3.0", ZonedDateTime.parse("2026-01-01T00:00:00Z"))));
		ReflectionTestUtils.setField(svc, "rebomService", rebom);
		ReflectionTestUtils.setField(svc, "getOrganizationService", orgs);
		ReflectionTestUtils.setField(svc, "getComponentService", components);
		ReflectionTestUtils.setField(svc, "sharedReleaseService", shared);
		ReflectionTestUtils.setField(svc, "kevCatalogStateService", kev);
		ReflectionTestUtils.setField(svc, "vulnerabilityRecordService", records);
		ReflectionTestUtils.setField(svc, "findingAssessmentResolver", resolver);
		ReflectionTestUtils.setField(svc, "findingComparisonService", comparison);
		return svc;
	}

	/**
	 * A VDR of the fixture; {@code packageSbom} as {@code VdrPartGenerator} passes it (FDAW-152 3.0, FDAW-187 3.2:
	 * the package's SBOM, null for a build that is not a package build).
	 */
	static String vdrOf(ReleaseService svc, ReleaseSbomRef pin, JsonNode packageSbom) throws Exception {
		return svc.generateVdrWithSnapshot(release(PRODUCT), Boolean.TRUE, null, null, null,
				"urn:uuid:" + UUID.randomUUID(), pin, AssessmentDisclosure.FULL, packageSbom);
	}

	/** A CycloneDX VEX of the fixture; {@code packageSbom} as {@code VexPartGenerator} passes it (3.0, FDAW-187). */
	static Bom vexOf(ReleaseService svc, ReleaseSbomRef pin, JsonNode packageSbom) throws Exception {
		return svc.buildCdxVexBom(release(PRODUCT), Boolean.TRUE, Boolean.TRUE, null, null, null,
				"urn:uuid:" + UUID.randomUUID(), pin, packageSbom);
	}

	/** The values of the properties named {@code name} on an entry. */
	static List<String> propertyValues(JsonNode v, String name) {
		List<String> out = new ArrayList<>();
		if (null != v.get("properties")) {
			for (JsonNode p : v.get("properties")) if (name.equals(p.get("name").asString())) out.add(p.get("value").asString());
		}
		return out;
	}

	static JsonNode entry(JsonNode doc, String id) {
		for (JsonNode v : doc.get("vulnerabilities")) if (id.equals(v.get("id").asString())) return v;
		throw new AssertionError("no entry " + id + " in " + doc);
	}

	static List<String> affectRefs(JsonNode v) {
		List<String> out = new ArrayList<>();
		if (null != v.get("affects")) v.get("affects").forEach(a -> out.add(a.get("ref").asString()));
		return out;
	}

	static long marks(JsonNode v) {
		long n = 0;
		if (null != v.get("properties")) {
			for (JsonNode p : v.get("properties")) {
				if (ReleaseService.ASSESSMENT_OUTSIDE_RELEASE_SBOM.equals(p.get("name").asString())) {
					assertEquals("true", p.get("value").asString());
					n++;
				}
			}
		}
		return n;
	}

	/** The four entries of the fixture's VDR or VEX with a pin over a root with bom-ref: T-2 (a) to (e). */
	static void assertDeviceShape(JsonNode doc, String json) {
		String deviceLink = BomLinkIndex.elementLink(SERIAL, 2, ROOT_REF);
		assertEquals(DEVICE, deviceLink, "the encoded form, %2520 (round 2, F-1)");
		assertEquals(ROOT_REF, BomLinkIndex.decodeFragment(deviceLink.substring(deviceLink.indexOf('#') + 1)));
		// (a) in the SBOM: purl, its BOM-Link, the device; no versions on the device link; no mark
		JsonNode axios = entry(doc, "CVE-2024-0001");
		assertEquals(List.of(AXIOS, "urn:cdx:" + SERIAL + "/2#axios-ref", deviceLink), affectRefs(axios));
		assertNull(axios.get("affects").get(2).get("versions"), "the device link has no versions");
		assertEquals(0, marks(axios));
		// (b) outside the SBOM: purl, the device; marked once
		JsonNode vite = entry(doc, "CVE-2025-31125");
		assertEquals(List.of(VITE, deviceLink), affectRefs(vite));
		assertEquals(1, marks(vite));
		// (d) no purl: the device link only, no mark
		JsonNode noPurl = entry(doc, "CVE-2024-0002");
		assertEquals(List.of(deviceLink), affectRefs(noPurl));
		assertEquals(0, marks(noPurl));
		// (e) on the root's own purl: the device link once
		JsonNode root = entry(doc, "CVE-2024-0003");
		assertEquals(List.of(ROOT_REF, deviceLink), affectRefs(root));
		assertEquals(0, marks(root));
		// (c) no release ref, no release node, no source release uuid anywhere
		assertNoRelease(doc, json);
	}

	static void assertNoRelease(JsonNode doc, String json) {
		for (JsonNode v : doc.get("vulnerabilities")) {
			for (String ref : affectRefs(v)) {
				assertFalse(ref.equals(SRC_A.toString()) || ref.equals(SRC_B.toString()), ref);
			}
		}
		if (null != doc.get("components")) {
			for (JsonNode c : doc.get("components")) {
				assertFalse("application".equals(c.get("type").asString()), "a release node: " + c);
			}
		}
		assertFalse(json.contains(SRC_A.toString()), "source release A in the document");
		assertFalse(json.contains(SRC_B.toString()), "source release B in the document");
	}

	@Test
	void aPinnedVdrNamesTheComponentNodeAndTheDeviceAndNoRelease() throws Exception {
		String json = vdrOf(deviceService(devicePinned(true)), PIN, devicePinned(true));
		assertDeviceShape(Utils.OM.readTree(json), json);
		assertSchemaValid(new JsonParser().parse(json.getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void aPinnedRootWithoutBomRefNamesNoDeviceAndNoReleaseWithOneWarn() throws Exception {
		List<LogEvent> warns = Collections.synchronizedList(new ArrayList<>());
		AbstractAppender appender = new AbstractAppender("fdaw152-root-" + UUID.randomUUID(), null, null, true,
				Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				if (Level.WARN == event.getLevel()) warns.add(event.toImmutable());
			}
		};
		appender.start();
		var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseService.class);
		Level level = logger.getLevel();
		Configurator.setLevel(ReleaseService.class.getName(), Level.WARN);
		logger.addAppender(appender);
		String json;
		try {
			json = vdrOf(deviceService(devicePinned(false)), PIN, devicePinned(false));
		} finally {
			logger.removeAppender(appender);
			appender.stop();
			Configurator.setLevel(ReleaseService.class.getName(), level);
		}
		JsonNode doc = Utils.OM.readTree(json);
		assertEquals(List.of(AXIOS, "urn:cdx:" + SERIAL + "/2#axios-ref"), affectRefs(entry(doc, "CVE-2024-0001")));
		assertEquals(0, marks(entry(doc, "CVE-2024-0001")));
		assertEquals(List.of(VITE), affectRefs(entry(doc, "CVE-2025-31125")));
		assertEquals(1, marks(entry(doc, "CVE-2025-31125")));
		assertNull(entry(doc, "CVE-2024-0002").get("affects"), "no purl and no device: no affect");
		assertNoRelease(doc, json);
		List<String> rootWarns = warns.stream().map(e -> e.getMessage().getFormattedMessage())
				.filter(m -> m.contains("has no root bom-ref")).toList();
		assertEquals(List.of("VDR of release " + PRODUCT + ": the pinned release SBOM " + SERIAL
				+ " version 2 has no root bom-ref; findings name no device"), rootWarns);
	}

	@Test
	void withoutAPinTheVdrKeepsTodaysReleaseRefsAndNodesAndNoMark() throws Exception {
		// the package's SBOM without a pin changes nothing (3.0; FDAW-187 U-1(f))
		String json = vdrOf(deviceService(devicePinned(true)), null, devicePinned(true));
		JsonNode doc = Utils.OM.readTree(json);
		assertEquals(List.of(AXIOS, SRC_A.toString()), affectRefs(entry(doc, "CVE-2024-0001")));
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(entry(doc, "CVE-2025-31125")));
		assertEquals(List.of(SRC_A.toString()), affectRefs(entry(doc, "CVE-2024-0002")));
		List<String> releaseNodes = new ArrayList<>();
		for (JsonNode c : doc.get("components")) {
			if ("application".equals(c.get("type").asString())) releaseNodes.add(c.get("bom-ref").asString());
		}
		assertEquals(List.of(SRC_A.toString(), SRC_B.toString()), releaseNodes);
		for (JsonNode v : doc.get("vulnerabilities")) assertEquals(0, marks(v));
		assertFalse(json.contains("urn:cdx:"), "no BOM-Link without a pin");
	}

	@Test
	void aPinnedCycloneDxVexCarriesTheSameAffectsAndMarksAndTheHistoricEntryNamesTheDevice() throws Exception {
		Bom vex = vexOf(deviceService(devicePinned(true)), PIN, devicePinned(true));
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString();
		JsonNode doc = Utils.OM.readTree(json);
		assertDeviceShape(doc, json);
		assertEquals(List.of(BomLinkIndex.elementLink(SERIAL, 2, ROOT_REF)), affectRefs(entry(doc, HISTORIC)));
		assertEquals(List.of(DEVICE), affectRefs(entry(doc, HISTORIC)), "the %2520 form");
		assertSchemaValid(vex);
	}

	@Test
	void aPackageVexsHistoricEntryKeepsTheResolvingVersionAndNotTheResolvingReleaseUuid() throws Exception {
		// FDAW-152 3.8 (round 3, Q-2)
		Bom vex = vexOf(deviceService(devicePinned(true)), PIN, devicePinned(true));
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString();
		JsonNode historic = entry(Utils.OM.readTree(json), HISTORIC);
		assertEquals(List.of("2.3.0"), propertyValues(historic, "rearm:vex:resolvedInVersion"));
		assertEquals(List.of(), propertyValues(historic, "rearm:vex:resolvedInRelease"));
		assertFalse(json.contains("rearm:vex:resolvedInRelease"), "no entry carries the property");
		assertFalse(json.contains(RESOLVING.toString()), "the resolving release's uuid in the document");
	}

	@Test
	void withoutAPinTheHistoricEntryOfTheVexNamesTheProductsPreferredIdentifier() throws Exception {
		Bom vex = vexOf(deviceService(devicePinned(true)), null, devicePinned(true));
		JsonNode doc = Utils.OM.readTree(BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString());
		assertEquals(List.of(release(PRODUCT).getPreferredBomIdentifier()), affectRefs(entry(doc, HISTORIC)));
		assertEquals(List.of(RESOLVING.toString()), propertyValues(entry(doc, HISTORIC), "rearm:vex:resolvedInRelease"));
		assertEquals(List.of("2.3.0"), propertyValues(entry(doc, HISTORIC), "rearm:vex:resolvedInVersion"));
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(entry(doc, "CVE-2025-31125")));
	}

	/** T-2(h): pinned but not a package build (TEA's living VEX's shape, 3.0): FDAW-7 3.6's pinned VDR exactly. */
	@Test
	void aPinnedVdrThatIsNotAPackageBuildKeepsTheReleaseRefsAndNodesAndNoDeviceAndNoMark() throws Exception {
		ReleaseService svc = deviceService(devicePinned(true));
		String serial = "urn:uuid:" + UUID.randomUUID();
		String json = svc.generateVdrWithSnapshot(release(PRODUCT), Boolean.TRUE, null, null, null, serial, PIN,
				AssessmentDisclosure.FULL, null);
		JsonNode doc = Utils.OM.readTree(json);
		String axiosLink = "urn:cdx:" + SERIAL + "/2#axios-ref";
		assertEquals(List.of(AXIOS, axiosLink, SRC_A.toString()), affectRefs(entry(doc, "CVE-2024-0001")));
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(entry(doc, "CVE-2025-31125")));
		assertEquals(List.of(SRC_A.toString()), affectRefs(entry(doc, "CVE-2024-0002")));
		List<String> releaseNodes = new ArrayList<>();
		for (JsonNode c : doc.get("components")) {
			if ("application".equals(c.get("type").asString())) releaseNodes.add(c.get("bom-ref").asString());
		}
		assertEquals(List.of(SRC_A.toString(), SRC_B.toString()), releaseNodes);
		for (JsonNode v : doc.get("vulnerabilities")) assertEquals(0, marks(v));
		assertNoDeviceAffect(doc);
		String current = svc.generateVdrWithSnapshot(release(PRODUCT), Boolean.TRUE, null, null, null, serial, PIN);
		assertEquals(withoutVolatile(current), withoutVolatile(json), "the current pinned overload's VDR");
	}

	/** T-3 (pinned, not a package build): the VEX keeps the release refs and both historic properties. */
	@Test
	void aPinnedCycloneDxVexThatIsNotAPackageBuildKeepsTodaysShape() throws Exception {
		Bom vex = vexOf(deviceService(devicePinned(true)), PIN, null);
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString();
		JsonNode doc = Utils.OM.readTree(json);
		JsonNode vite = entry(doc, "CVE-2025-31125");
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(vite));
		assertEquals(0, marks(vite));
		assertNoDeviceAffect(doc);
		JsonNode historic = entry(doc, HISTORIC);
		assertEquals(List.of(release(PRODUCT).getPreferredBomIdentifier()), affectRefs(historic));
		assertEquals(List.of(RESOLVING.toString()), propertyValues(historic, "rearm:vex:resolvedInRelease"));
		assertEquals(List.of("2.3.0"), propertyValues(historic, "rearm:vex:resolvedInVersion"));
	}

	/**
	 * No entry names the device, except the one on the root's own purl, whose FDAW-7 component BOM-Link to the root
	 * node is the same element link.
	 */
	static void assertNoDeviceAffect(JsonNode doc) {
		for (JsonNode v : doc.get("vulnerabilities")) {
			if (!"CVE-2024-0003".equals(v.get("id").asString())) {
				assertFalse(affectRefs(v).contains(DEVICE), "a device link on " + v);
			}
		}
		assertEquals(List.of(ROOT_REF, DEVICE, SRC_B.toString()), affectRefs(entry(doc, "CVE-2024-0003")),
				"FDAW-7: the root node's link, then the release");
	}

	// ---------------------------------------------------------------- FDAW-187 U-1: the device link names the zip's SBOM

	/** rebom's ingest qualifier on the root (FDAW-187 1: {@code establishPurl} adds {@code belongsTo=SYNTHETIC}). */
	static final String QUALIFIED_ROOT_REF = ROOT_REF + "?belongsto=SYNTHETIC";

	/**
	 * rebom's processed copy of {@link #devicePinned}: the same document except at the root, whose {@code bom-ref}
	 * and {@code purl} carry rebom's ingest qualifier, as the stored merge does on sb1 (FDAW-186 finding 1).
	 */
	static JsonNode rebomCopy() {
		ObjectNode d = (ObjectNode) devicePinned(true);
		((ObjectNode) d.get("metadata").get("component")).put("bom-ref", QUALIFIED_ROOT_REF).put("purl",
				QUALIFIED_ROOT_REF);
		return d;
	}

	static RebomService rebomOf(ReleaseService svc) {
		return (RebomService) ReflectionTestUtils.getField(svc, "rebomService");
	}

	/** U-1 (a), (b), (d): the VDR names the unqualified root of the package's SBOM and does not read rebom. */
	@Test
	void aPackageVdrNamesTheRootOfThePackageSbomNotRebomsQualifiedRoot() throws Exception {
		ReleaseService svc = deviceService(rebomCopy());
		String json = vdrOf(svc, PIN, devicePinned(true));
		JsonNode doc = Utils.OM.readTree(json);
		assertDeviceShape(doc, json);
		for (JsonNode v : doc.get("vulnerabilities")) {
			assertTrue(affectRefs(v).contains("urn:cdx:" + SERIAL + "/2#pkg:generic/IT%2520Run%2520org/GlucoView@2.4.0"),
					"the device link on " + v);
		}
		assertFalse(json.contains("belongsto"), json);
		verify(rebomOf(svc), never()).findBomByVersion(any(), any(), any());
	}

	/** U-1 (a), (b), (c), (d): the CycloneDX VEX, its historically resolved entry included. */
	@Test
	void aPackageCycloneDxVexNamesTheRootOfThePackageSbomNotRebomsQualifiedRoot() throws Exception {
		ReleaseService svc = deviceService(rebomCopy());
		Bom vex = svc.buildCdxVexBom(release(PRODUCT), Boolean.TRUE, Boolean.TRUE, null, null, null,
				"urn:uuid:" + UUID.randomUUID(), PIN, devicePinned(true));
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString();
		JsonNode doc = Utils.OM.readTree(json);
		assertDeviceShape(doc, json);
		for (JsonNode v : doc.get("vulnerabilities")) {
			assertTrue(affectRefs(v).contains("urn:cdx:" + SERIAL + "/2#pkg:generic/IT%2520Run%2520org/GlucoView@2.4.0"),
					"the device link on " + v);
		}
		assertEquals(List.of(DEVICE), affectRefs(entry(doc, HISTORIC)), "(c) the historic entry names the same link");
		assertFalse(json.contains("belongsto"), json);
		verify(rebomOf(svc), never()).findBomByVersion(any(), any(), any());
		String generated = svc.generateCdxVexWithSnapshot(release(PRODUCT), Boolean.TRUE, Boolean.TRUE, null, null,
				null, "urn:uuid:" + UUID.randomUUID(), PIN, devicePinned(true));
		assertFalse(generated.contains("belongsto"), generated);
		assertTrue(generated.contains(DEVICE), generated);
		verify(rebomOf(svc), never()).findBomByVersion(any(), any(), any());
	}

	/** U-1 (e): a pin without the package's SBOM (TEA's living VEX) still reads rebom and names no device. */
	@Test
	void aPinWithoutThePackageSbomReadsRebomAndKeepsTodaysReleaseAffects() throws Exception {
		ReleaseService svc = deviceService(rebomCopy());
		String json = vdrOf(svc, PIN, null);
		JsonNode doc = Utils.OM.readTree(json);
		verify(rebomOf(svc)).findBomByVersion(SERIAL, ORG, 2);
		assertEquals(List.of(AXIOS, "urn:cdx:" + SERIAL + "/2#axios-ref", SRC_A.toString()),
				affectRefs(entry(doc, "CVE-2024-0001")));
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(entry(doc, "CVE-2025-31125")));
		assertEquals(List.of(SRC_A.toString()), affectRefs(entry(doc, "CVE-2024-0002")));
		for (JsonNode v : doc.get("vulnerabilities")) {
			assertEquals(0, marks(v));
			// the finding on the root's own purl keeps FDAW-7's component link to the root node of rebom's copy
			if ("CVE-2024-0003".equals(v.get("id").asString())) continue;
			assertFalse(affectRefs(v).contains(DEVICE), "a device link on " + v);
			assertFalse(affectRefs(v).contains(BomLinkIndex.elementLink(SERIAL, 2, QUALIFIED_ROOT_REF)),
					"a device link on " + v);
		}
		assertEquals(List.of(ROOT_REF, BomLinkIndex.elementLink(SERIAL, 2, QUALIFIED_ROOT_REF), SRC_B.toString()),
				affectRefs(entry(doc, "CVE-2024-0003")), "FDAW-7: the root node's link, then the release");
		ReleaseService vexSvc = deviceService(rebomCopy());
		Bom vex = vexOf(vexSvc, PIN, null);
		verify(rebomOf(vexSvc)).findBomByVersion(SERIAL, ORG, 2);
		JsonNode vexDoc = Utils.OM.readTree(BomGeneratorFactory.createJson(Version.VERSION_16, vex).toJsonString());
		assertEquals(List.of(VITE, SRC_B.toString()), affectRefs(entry(vexDoc, "CVE-2025-31125")));
		assertEquals(List.of(release(PRODUCT).getPreferredBomIdentifier()), affectRefs(entry(vexDoc, HISTORIC)));
	}

	/** U-1 (f): the package's SBOM without a pin: today's no-pin output, no BOM-Link, rebom not read. */
	@Test
	void thePackageSbomWithoutAPinKeepsTodaysNoPinOutput() throws Exception {
		ReleaseService svc = deviceService(rebomCopy());
		String serial = "urn:uuid:" + UUID.randomUUID();
		String with = svc.generateVdrWithSnapshot(release(PRODUCT), Boolean.TRUE, null, null, null, serial, null,
				AssessmentDisclosure.FULL, devicePinned(true));
		String without = svc.generateVdrWithSnapshot(release(PRODUCT), Boolean.TRUE, null, null, null, serial, null,
				AssessmentDisclosure.FULL, null);
		assertFalse(with.contains("urn:cdx:"), "no BOM-Link without a pin");
		assertEquals(withoutVolatile(without), withoutVolatile(with));
		verify(rebomOf(svc), never()).findBomByVersion(any(), any(), any());
	}

	/** A VDR's JSON without the values that differ between two builds of the same input (timestamp, entry ids). */
	static String withoutVolatile(String json) throws Exception {
		ObjectNode doc = (ObjectNode) Utils.OM.readTree(json);
		if (doc.get("metadata") instanceof ObjectNode m) m.remove("timestamp");
		if (null != doc.get("vulnerabilities")) {
			for (JsonNode v : doc.get("vulnerabilities")) ((ObjectNode) v).remove("bom-ref");
		}
		return doc.toString();
	}

	/** A VDR as buildVdrBom shapes it with a pin: the bom reference on the root, a finding with both affects. */
	static Bom vdrWithPin() {
		Bom bom = new Bom();
		bom.setSerialNumber("urn:uuid:" + UUID.randomUUID());
		bom.setVersion(1);
		Component root = new Component();
		root.setType(Type.APPLICATION);
		root.setName("pump");
		root.setVersion("1.2.3");
		Utils.augmentRootBomComponent("Acme", root);
		ReleaseService.addReleaseSbomReference(root, PIN);
		Utils.setRearmBomMetadata(bom, root);
		Vulnerability v = new Vulnerability();
		v.setBomRef(UUID.randomUUID().toString());
		v.setId("CVE-2026-0001");
		Vulnerability.Source src = new Vulnerability.Source();
		src.setName("NVD");
		v.setSource(src);
		Vulnerability.Analysis a = new Vulnerability.Analysis();
		a.setState(Vulnerability.Analysis.State.EXPLOITABLE);
		v.setAnalysis(a);
		Vulnerability.Affect purl = new Vulnerability.Affect();
		purl.setRef(CDX);
		purl.setVersions(versions());
		List<Vulnerability.Affect> affects = new ArrayList<>(List.of(purl));
		affects.addAll(ReleaseService.bomLinkAffects(PIN, BomLinkIndex.of(pinned()), CDX, versions(), v.getId()));
		v.setAffects(affects);
		bom.setVulnerabilities(new ArrayList<>(List.of(v)));
		return bom;
	}

	static void assertSchemaValid(Bom bom) throws Exception {
		String json = BomGeneratorFactory.createJson(Version.VERSION_16, bom).toJsonString();
		List<ParseException> errors = new JsonParser().validate(json.getBytes(StandardCharsets.UTF_8),
				Version.VERSION_16);
		assertTrue(errors.isEmpty(), () -> errors + "\n" + json);
	}

	@Test
	void theRootNamesThePinOnceAndTheDocumentIsCdx16Valid() throws Exception {
		Bom bom = vdrWithPin();
		List<ExternalReference> boms = bom.getMetadata().getComponent().getExternalReferences().stream()
				.filter(r -> ExternalReference.Type.BOM == r.getType()).toList();
		assertEquals(1, boms.size());
		assertEquals("urn:cdx:" + SERIAL + "/2", boms.get(0).getUrl());
		assertEquals("the release SBOM this document describes", boms.get(0).getComment());
		assertEquals(List.of(CDX, "urn:cdx:" + SERIAL + "/2#" + CDX),
				refs(bom.getVulnerabilities().get(0).getAffects()), "the purl affect first, then the BOM-Link");
		assertSchemaValid(bom);
	}

	@Test
	void theCycloneDxVexKeepsTheReferenceAndTheBomLinks() throws Exception {
		Bom bom = vdrWithPin();
		ReleaseService.transformVdrBomToCdxVex(bom, UUID.randomUUID(), Boolean.FALSE, null, null, null, Boolean.FALSE,
				"urn:uuid:" + UUID.randomUUID());
		assertEquals("urn:cdx:" + SERIAL + "/2", bom.getMetadata().getComponent().getExternalReferences().stream()
				.filter(r -> ExternalReference.Type.BOM == r.getType()).findFirst().orElseThrow().getUrl());
		assertEquals(List.of(CDX, "urn:cdx:" + SERIAL + "/2#" + CDX), refs(bom.getVulnerabilities().get(0).getAffects()));
		assertSchemaValid(bom);
	}

	@Test
	void anUnreadablePinnedDocumentIsARelizaExceptionNamingThePin() throws Exception {
		RebomService rebom = mock(RebomService.class);
		ReleaseService service = new ReleaseService(null);
		ReflectionTestUtils.setField(service, "rebomService", rebom);
		UUID org = UUID.randomUUID();

		when(rebom.findBomByVersion(any(), any(), any())).thenThrow(new IllegalStateException("rebom down"));
		RelizaException thrown = assertThrows(RelizaException.class, () -> service.pinnedDocument(PIN, org));
		assertEquals("the pinned release SBOM " + SERIAL + " version 2 could not be read: rebom down",
				thrown.getMessage());

		doReturn(null).when(rebom).findBomByVersion(any(), any(), any());
		assertEquals("the pinned release SBOM " + SERIAL + " version 2 could not be read: rebom answered no document",
				assertThrows(RelizaException.class, () -> service.pinnedDocument(PIN, org)).getMessage());
		doReturn(Utils.OM.createObjectNode()).when(rebom).findBomByVersion(any(), any(), any());
		assertThrows(RelizaException.class, () -> service.pinnedDocument(PIN, org));

		doReturn(pinned()).when(rebom).findBomByVersion(SERIAL, org, 2);
		assertEquals(pinned(), service.pinnedDocument(PIN, org));
	}
}
