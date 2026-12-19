/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.cyclonedx.Version;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.model.Bom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.UrlCredentials;
import io.reliza.common.Utils;
import io.reliza.dto.HistoricallyResolvedFinding;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ComponentData;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseVex;
import io.reliza.model.ReleaseVexVersion;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.ReleaseVexRepository;
import io.reliza.repositories.ReleaseVexVersionRepository;
import io.reliza.service.ReleaseVexService.EnsureOutcome;
import io.reliza.service.ReleaseVexService.StrippedVex;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-34 rows 1, 2 and the walk of row 34: the living VEX identity over in-memory rows, its digest, and
 * what a customer may read. The generator, the upload and the artifact rows are mocks.
 */
class ReleaseVexServiceTest {

	private static final UUID RELEASE = UUID.randomUUID();
	private static final UUID ORG = UUID.randomUUID();
	private static final UUID COMPONENT = UUID.randomUUID();
	private static final UUID PUBLICATION = UUID.randomUUID();
	private static final UUID SBOM_SERIAL = UUID.randomUUID();
	private static final ReleaseSbomRef PIN = new ReleaseSbomRef(SBOM_SERIAL, 3, "ab", UUID.randomUUID());
	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final String CREDENTIAL_PURL = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fx.tgz";
	private static final String CLEAN_STRIPPED_PURL = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Freg.example%2Fx.tgz";

	private final ReleaseVexRepository heads = mock(ReleaseVexRepository.class);
	private final ReleaseVexVersionRepository versions = mock(ReleaseVexVersionRepository.class);
	private final ReleaseService releaseService = mock(ReleaseService.class);
	private final SyntheticArtifactService synthetic = mock(SyntheticArtifactService.class);
	private final ArtifactService artifacts = mock(ArtifactService.class);
	private final GetComponentService components = mock(GetComponentService.class);
	private final ReleaseVexService service = new ReleaseVexService();

	private final Map<UUID, ReleaseVex> headRows = new LinkedHashMap<>();
	private final Map<String, ReleaseVexVersion> versionRows = new LinkedHashMap<>();
	private final Map<UUID, ArtifactData> rows = new LinkedHashMap<>();
	/** What the next upload's stored row answers, when a case breaks it. */
	private String storedSha;
	private String storedVersion;
	private final List<ArtifactDto> uploads = new ArrayList<>();
	private final List<byte[]> uploadedBytes = new ArrayList<>();
	private final Capture logs = new Capture();
	private ReleaseData rd;
	private Level previousLevel;

	private static final class Capture extends AbstractAppender {
		final List<String> lines = new ArrayList<>();

		Capture() {
			super("vex-capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent e) {
			lines.add(e.getLevel() + " " + e.getMessage().getFormattedMessage());
		}

		List<String> at(String level) {
			return lines.stream().filter(l -> l.startsWith(level + " ")).toList();
		}
	}

	@BeforeEach
	void wire() throws Exception {
		ReflectionTestUtils.setField(service, "releaseVexRepository", heads);
		ReflectionTestUtils.setField(service, "releaseVexVersionRepository", versions);
		ReflectionTestUtils.setField(service, "releaseService", releaseService);
		ReflectionTestUtils.setField(service, "syntheticArtifactService", synthetic);
		ReflectionTestUtils.setField(service, "artifactService", artifacts);
		ReflectionTestUtils.setField(service, "getComponentService", components);
		ReflectionTestUtils.setField(service, "self", service);
		rd = new ReleaseData();
		ReflectionTestUtils.setField(rd, "uuid", RELEASE);
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", COMPONENT);
		rd.setVersion("1.0.0");
		ComponentData cd = new ComponentData();
		cd.setName("pump");
		when(components.getComponentData(COMPONENT)).thenReturn(Optional.of(cd));
		when(heads.findByReleaseAndProfileName(any(UUID.class), anyString())).thenAnswer(inv -> headRows.values().stream()
				.filter(h -> inv.getArgument(0).equals(h.getRelease()) && inv.getArgument(1).equals(h.getProfileName()))
				.findFirst());
		when(heads.save(any(ReleaseVex.class))).thenAnswer(inv -> {
			ReleaseVex h = inv.getArgument(0);
			headRows.put(h.getUuid(), h);
			return h;
		});
		when(versions.save(any(ReleaseVexVersion.class))).thenAnswer(inv -> {
			ReleaseVexVersion v = inv.getArgument(0);
			versionRows.put(v.getUuid() + ":" + v.getVersion(), v);
			return v;
		});
		when(versions.latest(any(UUID.class))).thenAnswer(inv -> versionRows.values().stream()
				.filter(v -> inv.getArgument(0).equals(v.getUuid())).max(Comparator.comparingInt(ReleaseVexVersion::getVersion)));
		when(artifacts.getArtifactData(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<UUID>getArgument(0))));
		when(synthetic.upload(any(UUID.class), any(ArtifactDto.class), any(Resource.class), isNull(), any())).thenAnswer(inv -> {
			ArtifactDto dto = inv.getArgument(1);
			byte[] bytes = inv.<Resource>getArgument(2).getContentAsByteArray();
			uploads.add(dto);
			uploadedBytes.add(bytes);
			UUID id = null == dto.getUuid() ? UUID.randomUUID() : dto.getUuid();
			rows.put(id, row(id, null != storedVersion ? storedVersion : dto.getVersion(),
					null != storedSha ? storedSha : Utils.bytesToHexSha256(bytes)));
			return id;
		});
		generates(vex("not_affected"));
		logger().addAppender(logs);
		logs.start();
		previousLevel = logger().getLevel();
		Configurator.setLevel(ReleaseVexService.class, Level.INFO);
		// FDAW-312 (design 3.4.1b): the build logs tests at WARN; show that this capture receives INFO events (the
		// level set above) before any test asserts that a line is absent. The canary is dropped again.
		String canary = "fdaw312-canary-" + UUID.randomUUID();
		LogManager.getLogger(ReleaseVexService.class).info(canary);
		assertTrue(logs.lines.removeIf(l -> l.equals("INFO " + canary)), "no INFO event reaches the capture");
	}

	@AfterEach
	void unhook() {
		logger().removeAppender(logs);
		Configurator.setLevel(ReleaseVexService.class, previousLevel);
	}

	private static Logger logger() {
		return (Logger) LogManager.getLogger(ReleaseVexService.class);
	}

	private static ArtifactData row(UUID id, String version, String sha) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", id);
		ad.setVersion(version);
		ad.setDisplayIdentifier("stored-name.cdx.json");
		ad.setDigestRecords(new HashSet<>(Set.of(new DigestRecord(DigestAlgorithm.SHA_256, sha, DigestScope.ORIGINAL_FILE))));
		return ad;
	}

	private void generates(String document) throws Exception {
		when(releaseService.generateCdxVex(any(), any(), any(), any(), any(), any(), any())).thenReturn(document);
	}

	private static String vex(String state) {
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"serialNumber\":\"urn:uuid:x\",\"version\":1,"
				+ "\"metadata\":{\"timestamp\":\"2026-11-07T00:00:00Z\"},\"vulnerabilities\":[{\"id\":\"CVE-1\","
				+ "\"analysis\":{\"state\":\"" + state + "\",\"justification\":\"code_not_present\"}}]}";
	}

	private EnsureOutcome ensure(ReleaseSbomRef describes) throws RelizaException {
		return service.ensureVersion(rd, "default", describes, PUBLICATION, new TeaPublishLock.Lease(null, RELEASE), WU);
	}

	private static ReleaseSbomRef pinAt(int version) {
		return new ReleaseSbomRef(SBOM_SERIAL, version, "ab", UUID.randomUUID());
	}

	private JsonNode lastDocument() {
		return Utils.OM.readTree(uploadedBytes.getLast());
	}

	// ------------------------------------------------------------------ row 1

	@Test
	void noHeadMintsAFreshSerialAtVersionOne() throws Exception {
		EnsureOutcome o = ensure(PIN);

		assertTrue(o.created());
		assertEquals(1, o.pin().version());
		UUID serial = o.pin().serial();
		verify(releaseService).generateCdxVex(rd, true, false, null, null, "urn:uuid:" + serial, PIN);
		ArtifactDto dto = uploads.getFirst();
		assertEquals(ArtifactType.VEX, dto.getType());
		assertNull(dto.getUuid());
		assertEquals("1", dto.getVersion());
		assertEquals("pump-1.0.0-default-tea-vex.cdx.json", dto.getDisplayIdentifier());
		ReleaseVexVersion v = versionRows.get(serial + ":1");
		assertEquals(SBOM_SERIAL, v.getSbomSerial());
		assertEquals(3, v.getSbomVersion());
		assertEquals(Utils.bytesToHexSha256(uploadedBytes.getFirst()), v.getSha256());
		assertEquals("TEA", v.getRecordData().get("writer"));
		assertEquals(1, lastDocument().get("version").asInt());
		assertEquals(serial, headRows.get(serial).getUuid());
	}

	@Test
	void theTagsAreTheSystemTagsOfAVex() throws Exception {
		ensure(PIN);
		Map<String, String> tags = new LinkedHashMap<>();
		uploads.getFirst().getTags().forEach(t -> tags.put(t.key(), t.value()));
		assertEquals(Map.of("teaVex", "true", "teaProfileName", "default", "teaPublication", PUBLICATION.toString()), tags);
	}

	@Test
	void anEqualDigestOfTheSamePinReusesTheLatest() throws Exception {
		EnsureOutcome first = ensure(PIN);

		EnsureOutcome second = ensure(PIN);

		assertFalse(second.created());
		assertEquals(first.pin(), second.pin());
		assertEquals(1, uploads.size());
		assertEquals(1, versionRows.size());
	}

	@Test
	void anEqualDigestOfAMovedPinIsANewVersion() throws Exception {
		EnsureOutcome first = ensure(pinAt(3));

		EnsureOutcome second = ensure(pinAt(4));

		assertTrue(second.created());
		assertEquals(2, second.pin().version());
		assertEquals(first.pin().serial(), second.pin().serial());
		assertEquals(first.pin().artifact(), second.pin().artifact());
		assertEquals(4, second.pin().sbomVersion());
		assertEquals(first.pin().artifact(), uploads.getLast().getUuid());
		assertEquals("stored-name.cdx.json", uploads.getLast().getDisplayIdentifier());
	}

	@Test
	void aChangedDigestIsANewVersionOnTheBumpedRow() throws Exception {
		ensure(PIN);
		generates(vex("false_positive"));
		EnsureOutcome second = ensure(PIN);
		assertTrue(second.created());
		assertEquals(2, second.pin().version());
		assertEquals("2", uploads.getLast().getVersion());
		assertEquals(2, headRows.values().iterator().next().getLatestVersion());
	}

	@Test
	void aLeaseOfAnotherReleaseIsRefusedBeforeAnyRead() {
		assertThrows(IllegalArgumentException.class, () -> service.ensureVersion(rd, "default", PIN, PUBLICATION,
				new TeaPublishLock.Lease(null, UUID.randomUUID()), WU));
		assertThrows(IllegalArgumentException.class, () -> service.ensureVersion(rd, "default", PIN, PUBLICATION, null, WU));
		verifyNoInteractions(heads, versions, releaseService, synthetic, artifacts);
	}

	@Test
	void aReadBackWithAnotherShaArchivesTheFirstUploadAndWritesNoRow() {
		storedSha = "00".repeat(32);
		assertThrows(RelizaException.class, () -> ensure(PIN));
		assertTrue(versionRows.isEmpty());
		assertTrue(headRows.isEmpty());
		verify(artifacts).archiveArtifact(rows.keySet().iterator().next(), WU);
	}

	@Test
	void aReadBackWithAnotherVersionArchivesTheFirstUploadAndWritesNoRow() {
		storedVersion = "7";
		assertThrows(RelizaException.class, () -> ensure(PIN));
		assertTrue(versionRows.isEmpty());
		verify(artifacts).archiveArtifact(rows.keySet().iterator().next(), WU);
	}

	@Test
	void aReadBackFailureOfABumpArchivesNothing() throws Exception {
		ensure(PIN);
		generates(vex("false_positive"));
		storedSha = "00".repeat(32);
		assertThrows(RelizaException.class, () -> ensure(PIN));
		assertEquals(1, versionRows.size());
		verify(artifacts, never()).archiveArtifact(any(), any());
	}

	@Test
	void aRowFailureArchivesTheFirstUpload() {
		when(versions.save(any(ReleaseVexVersion.class))).thenThrow(new IllegalStateException("no database"));
		assertThrows(IllegalStateException.class, () -> ensure(PIN));
		verify(artifacts).archiveArtifact(rows.keySet().iterator().next(), WU);
	}

	@Test
	void aRowAheadOfTheHeadSetsTheNextVersionAndWarnsOnce() throws Exception {
		ensure(pinAt(1));
		generates(vex("false_positive"));
		ensure(pinAt(1));
		ReleaseVex head = headRows.values().iterator().next();
		assertEquals(2, head.getLatestVersion());
		rows.get(head.getArtifact()).setVersion("3");
		generates(vex("resolved"));

		EnsureOutcome o = ensure(pinAt(1));

		assertEquals(4, o.pin().version());
		assertEquals("4", uploads.getLast().getVersion());
		assertEquals(4, lastDocument().get("version").asInt());
		assertTrue(versionRows.containsKey(o.pin().serial() + ":4"));
		List<String> warns = logs.at("WARN").stream().filter(l -> l.contains("ahead of the recorded latest")).toList();
		assertEquals(1, warns.size());
		assertTrue(warns.getFirst().contains("artifact row at version 3 is ahead of the recorded latest 2"), warns.getFirst());
	}

	@Test
	void aCheckedGenerationFailureIsASkip() throws Exception {
		when(releaseService.generateCdxVex(any(), any(), any(), any(), any(), any(), any()))
				.thenThrow(new RelizaException("the scan is pending"));
		EnsureOutcome o = ensure(PIN);
		assertTrue(o.skipped());
		assertEquals("the scan is pending", o.skipDetail());
		assertEquals(List.of(), logs.at("ERROR"));
		verify(synthetic, never()).upload(any(), any(), any(), any(), any());
	}

	@Test
	void aRuntimeGenerationFailureIsASkip() throws Exception {
		when(releaseService.generateCdxVex(any(), any(), any(), any(), any(), any(), any()))
				.thenThrow(new IllegalStateException("no metrics"));
		EnsureOutcome o = ensure(PIN);
		assertTrue(o.skipped());
		assertEquals(TeaPublicationService.DOCUMENT_FAULT_DETAIL, o.skipDetail());
		verify(synthetic, never()).upload(any(), any(), any(), any(), any());
	}

	@Test
	void anUnparseableDocumentIsASkip() throws Exception {
		generates("this is no json");
		assertTrue(ensure(PIN).skipped());
		verify(synthetic, never()).upload(any(), any(), any(), any(), any());
	}

	// ---------------------------------------------------------------- FDAW-72 row 8: site V1, a fault is not served

	@Test
	void aCheckedFaultInTheGenerationServesTheConstantAndIsLoggedOnceWithASafeName() throws Exception {
		ComponentData hostile = new ComponentData();
		hostile.setName(FaultLogCapture.HOSTILE);
		when(components.getComponentData(COMPONENT)).thenReturn(Optional.of(hostile));
		String mh = FaultLogCapture.marker();
		Exception f = new Exception(mh);
		when(releaseService.generateCdxVex(any(), any(), any(), any(), any(), any(), any())).thenThrow(f);
		EnsureOutcome o;
		List<LogEvent> events;
		try (FaultLogCapture capture = new FaultLogCapture(ReleaseVexService.class)) {
			o = ensure(PIN);
			events = capture.events();
		}
		assertEquals(EnsureOutcome.skip(TeaPublicationService.DOCUMENT_FAULT_DETAIL), o);
		List<LogEvent> thrown = events.stream().filter(e -> null != e.getThrown()).toList();
		assertEquals(1, thrown.size(), String.valueOf(thrown));
		assertEquals(Level.ERROR, thrown.get(0).getLevel());
		assertSame(f, thrown.get(0).getThrown());
		assertEquals("TEA VEX of release " + FaultLogCapture.SAFE + " 1.0.0 (" + RELEASE
				+ ") profile default: generating the document failed", thrown.get(0).getMessage().getFormattedMessage());
		assertTrue(events.stream().noneMatch(e -> e.getMessage().getFormattedMessage().contains(mh)));
		verify(synthetic, never()).upload(any(), any(), any(), any(), any());
	}

	@Test
	void aParserFaultQuotingTheDocumentServesTheConstantAndLogsTheParserMessage() throws Exception {
		String mi = "fdaw72" + UUID.randomUUID().toString().replace("-", "");
		generates(mi + " is no json");
		EnsureOutcome o;
		List<LogEvent> events;
		try (FaultLogCapture capture = new FaultLogCapture(ReleaseVexService.class)) {
			o = ensure(PIN);
			events = capture.events();
		}
		assertEquals(EnsureOutcome.skip(TeaPublicationService.DOCUMENT_FAULT_DETAIL), o);
		List<LogEvent> thrown = events.stream().filter(e -> null != e.getThrown()).toList();
		assertEquals(1, thrown.size(), String.valueOf(thrown));
		assertTrue(thrown.get(0).getThrown().getMessage().contains(mi), thrown.get(0).getThrown().getMessage());
	}

	@Test
	void aBusinessReasonFromTheGenerationIsServedAndNotLoggedAsAFault() throws Exception {
		String mj = FaultLogCapture.marker();
		when(releaseService.generateCdxVex(any(), any(), any(), any(), any(), any(), any()))
				.thenThrow(new RelizaException("the pinned release SBOM could not be read " + mj));
		EnsureOutcome o;
		List<LogEvent> events;
		try (FaultLogCapture capture = new FaultLogCapture(ReleaseVexService.class)) {
			o = ensure(PIN);
			events = capture.events();
		}
		assertEquals(EnsureOutcome.skip("the pinned release SBOM could not be read " + mj), o);
		assertTrue(events.stream().noneMatch(e -> Level.ERROR == e.getLevel() || null != e.getThrown()),
				String.valueOf(events));
	}

	// ------------------------------------------------------------------ row 2

	private static ObjectNode digestible() {
		return (ObjectNode) Utils.OM.readTree("{\"serialNumber\":\"urn:uuid:a\",\"version\":1,\"metadata\":{\"timestamp\":\"t1\","
				+ "\"properties\":[{\"name\":\"VDR_KEV_CATALOG_SYNCED_AT\",\"value\":\"s1\"},"
				+ "{\"name\":\"VDR_ANALYSIS_COMPLETED_AT\",\"value\":\"c1\"},{\"name\":\"VDR_KEV_CATALOG_DATE\",\"value\":\"d1\"}]},"
				+ "\"vulnerabilities\":[{\"id\":\"CVE-1\",\"analysis\":{\"state\":\"not_affected\"},"
				+ "\"affects\":[{\"ref\":\"urn:cdx:a/1#x\"}]}]}");
	}

	private static void setProperty(ObjectNode doc, int index, String value) {
		((ObjectNode) doc.get("metadata").get("properties").get(index)).put("value", value);
	}

	@Test
	void theDigestIgnoresWhatEveryScanOrUploadRewrites() {
		ObjectNode other = digestible();
		other.put("serialNumber", "urn:uuid:b");
		other.put("version", 2);
		((ObjectNode) other.get("metadata")).put("timestamp", "t2");
		setProperty(other, 0, "s2");
		setProperty(other, 1, "c2");
		assertEquals(ReleaseVexService.vexContentDigest(digestible()), ReleaseVexService.vexContentDigest(other));
	}

	@Test
	void theDigestSeesAnalysisStateCatalogDateAndBomLink() {
		String base = ReleaseVexService.vexContentDigest(digestible());
		ObjectNode state = digestible();
		((ObjectNode) state.get("vulnerabilities").get(0).get("analysis")).put("state", "exploitable");
		ObjectNode catalog = digestible();
		setProperty(catalog, 2, "d2");
		ObjectNode link = digestible();
		((ObjectNode) link.get("vulnerabilities").get(0).get("affects").get(0)).put("ref", "urn:cdx:a/2#x");
		assertNotEquals(base, ReleaseVexService.vexContentDigest(state));
		assertNotEquals(base, ReleaseVexService.vexContentDigest(catalog));
		assertNotEquals(base, ReleaseVexService.vexContentDigest(link));
	}

	/** Two findings, two components, two affects and two ratings, each list in the order given. */
	private static ObjectNode claims(String tools, String vulnerabilities, String components) {
		return (ObjectNode) Utils.OM.readTree("{\"metadata\":{\"tools\":" + tools + "},\"components\":[" + components
				+ "],\"vulnerabilities\":[" + vulnerabilities + "]}");
	}

	private static final String TOOLS = "{\"components\":[{\"name\":\"ReARM\",\"version\":\"1\"}]}";
	private static final String COMPONENT_A = "{\"bom-ref\":\"a\",\"name\":\"a\"}";
	private static final String COMPONENT_B = "{\"bom-ref\":\"b\",\"name\":\"b\"}";
	private static final String AFFECT_A = "{\"ref\":\"a\"}";
	private static final String AFFECT_B = "{\"ref\":\"b\"}";
	private static final String RATING_1 = "{\"severity\":\"high\"}";
	private static final String RATING_2 = "{\"severity\":\"low\"}";
	private static final String CVE_2 = "{\"id\":\"CVE-2\",\"analysis\":{\"state\":\"resolved\"}}";

	private static String cve1(String bomRef, String first, String second, String firstRating, String secondRating) {
		return "{" + bomRef + "\"id\":\"CVE-1\",\"analysis\":{\"state\":\"not_affected\"},\"affects\":[" + first + "," + second
				+ "],\"ratings\":[" + firstRating + "," + secondRating + "]}";
	}

	private static String plainCve1() {
		return cve1("", AFFECT_A, AFFECT_B, RATING_1, RATING_2);
	}

	private static String digestOfClaims(String tools, String vulnerabilities, String components) {
		return ReleaseVexService.vexContentDigest(claims(tools, vulnerabilities, components));
	}

	private static String plainDigest() {
		return digestOfClaims(TOOLS, plainCve1() + "," + CVE_2, COMPONENT_A + "," + COMPONENT_B);
	}

	@Test
	void theDigestIgnoresAVulnerabilityBomRef() {
		String withRef = cve1("\"bom-ref\":\"6c1f\",", AFFECT_A, AFFECT_B, RATING_1, RATING_2);
		assertEquals(plainDigest(), digestOfClaims(TOOLS, withRef + "," + CVE_2, COMPONENT_A + "," + COMPONENT_B));
	}

	@Test
	void theDigestIgnoresTheToolBlockInEitherShape() {
		String components = COMPONENT_A + "," + COMPONENT_B;
		String vulnerabilities = plainCve1() + "," + CVE_2;
		assertEquals(plainDigest(), digestOfClaims("{\"components\":[{\"name\":\"ReARM\",\"version\":\"2\"}]}", vulnerabilities, components));
		assertEquals(plainDigest(), digestOfClaims("{\"components\":[{\"name\":\"ReARM\",\"version\":\"1\"},{\"name\":\"added\"}]}",
				vulnerabilities, components));
		assertEquals(plainDigest(), digestOfClaims("[{\"vendor\":\"Reliza\",\"name\":\"ReARM\"}]", vulnerabilities, components));
	}

	@Test
	void theDigestIgnoresTheOrderOfEveryArray() {
		String components = COMPONENT_A + "," + COMPONENT_B;
		assertEquals(plainDigest(), digestOfClaims(TOOLS, CVE_2 + "," + plainCve1(), components));
		assertEquals(plainDigest(), digestOfClaims(TOOLS, cve1("", AFFECT_B, AFFECT_A, RATING_1, RATING_2) + "," + CVE_2, components));
		assertEquals(plainDigest(), digestOfClaims(TOOLS, plainCve1() + "," + CVE_2, COMPONENT_B + "," + COMPONENT_A));
		assertEquals(plainDigest(), digestOfClaims(TOOLS, cve1("", AFFECT_A, AFFECT_B, RATING_2, RATING_1) + "," + CVE_2, components));
	}

	@Test
	void theDigestSortsInnerArraysBeforeTheirElements() {
		// the outer order can only agree once each element's inner list is sorted
		String one = cve1("", AFFECT_A, AFFECT_B, RATING_1, RATING_2);
		String other = cve1("", AFFECT_B, AFFECT_A, RATING_2, RATING_1).replace("CVE-1", "CVE-3");
		String same = cve1("", AFFECT_A, AFFECT_B, RATING_1, RATING_2).replace("CVE-1", "CVE-3");
		assertEquals(digestOfClaims(TOOLS, one + "," + same, COMPONENT_A), digestOfClaims(TOOLS, other + "," + one, COMPONENT_A));
	}

	@Test
	void theDigestSeesAComponentBomRefWithTheAffectNamingIt() {
		String renamed = cve1("", "{\"ref\":\"a2\"}", AFFECT_B, RATING_1, RATING_2);
		assertNotEquals(plainDigest(), digestOfClaims(TOOLS, renamed + "," + CVE_2,
				"{\"bom-ref\":\"a2\",\"name\":\"a\"}," + COMPONENT_B));
	}

	@Test
	void theDigestKeepsAnElementHeldTwice() {
		String once = digestOfClaims(TOOLS, CVE_2, COMPONENT_A);
		assertNotEquals(once, digestOfClaims(TOOLS, CVE_2 + "," + CVE_2, COMPONENT_A));
	}

	/** One finding through the real builder, written as {@code generateCdxVexWithSnapshot} writes it. */
	private static String builtFromOneFinding() throws Exception {
		Bom bom = new Bom();
		VulnerabilityDto finding = new VulnerabilityDto("pkg:npm/x@1.0.0", "CVE-2026-0001", VulnerabilitySeverity.HIGH, Set.of(),
				Set.of(), Set.of(), null, null, null, null, Set.of(), Set.of(), null, null, false);
		ReleaseService.appendHistoricallyResolvedToBom(bom, List.of(new HistoricallyResolvedFinding(finding, RELEASE, "1.0.0",
				ZonedDateTime.parse("2026-11-07T00:00:00Z"))), Map.of(), Map.of(), "pkg:generic/pump@1.0.0");
		return BomGeneratorFactory.createJson(Version.VERSION_16, bom).toJsonString();
	}

	@Test
	void twoBuildsOfOneResolvedFindingDifferInBytesAndNotInDigest() throws Exception {
		String one = builtFromOneFinding();
		String other = builtFromOneFinding();
		assertNotEquals(one, other);
		assertEquals(ReleaseVexService.vexContentDigest(Utils.OM.readTree(one)),
				ReleaseVexService.vexContentDigest(Utils.OM.readTree(other)));
	}

	@Test
	void theUploadedDocumentIsNeverNormalised() throws Exception {
		generates(claims(TOOLS, CVE_2 + "," + cve1("\"bom-ref\":\"6c1f\",", AFFECT_B, AFFECT_A, RATING_2, RATING_1),
				COMPONENT_B + "," + COMPONENT_A).toString());

		ensure(PIN);

		JsonNode served = lastDocument();
		assertEquals("ReARM", served.get("metadata").get("tools").get("components").get(0).get("name").asString());
		assertEquals("CVE-2", served.get("vulnerabilities").get(0).get("id").asString());
		assertEquals("6c1f", served.get("vulnerabilities").get(1).get("bom-ref").asString());
		assertEquals("b", served.get("vulnerabilities").get(1).get("affects").get(0).get("ref").asString());
		assertEquals("b", served.get("components").get(0).get("bom-ref").asString());
	}

	// ------------------------------------------------------------------ what a customer reads

	@Test
	void forCustomersDropsEveryDetailAndCountsTheBareDecidedStatements() throws Exception {
		generates("{\"vulnerabilities\":["
				+ "{\"id\":\"A\",\"analysis\":{\"state\":\"not_affected\",\"justification\":\"code_not_present\",\"detail\":\"secret a\"}},"
				+ "{\"id\":\"B\",\"analysis\":{\"state\":\"not_affected\",\"detail\":\"secret b\"}},"
				+ "{\"id\":\"C\",\"analysis\":{\"state\":\"false_positive\",\"detail\":\"secret c\"}},"
				+ "{\"id\":\"D\",\"analysis\":{\"state\":\"exploitable\",\"response\":[\"update\"],\"detail\":\"secret d\"}}]}");

		ensure(PIN);

		String served = new String(uploadedBytes.getFirst(), StandardCharsets.UTF_8);
		assertFalse(served.contains("secret"), served);
		JsonNode vulns = lastDocument().get("vulnerabilities");
		assertEquals("code_not_present", vulns.get(0).get("analysis").get("justification").asString());
		assertEquals("update", vulns.get(3).get("analysis").get("response").get(0).asString());
		List<String> infos = logs.at("INFO").stream().filter(l -> l.contains("NOT_AFFECTED/FALSE_POSITIVE")).toList();
		assertEquals(1, infos.size());
		assertTrue(infos.getFirst().contains(": 2 NOT_AFFECTED/FALSE_POSITIVE statement(s) carry neither"), infos.getFirst());
		assertFalse(infos.getFirst().contains("secret"));
	}

	@Test
	void noBareStatementLogsNothing() throws Exception {
		ensure(PIN);
		assertTrue(logs.at("INFO").stream().noneMatch(l -> l.contains("NOT_AFFECTED/FALSE_POSITIVE")));
		assertTrue(logs.at("INFO").stream().noneMatch(l -> l.contains("EXPLOITABLE")));
	}

	private static final String ANALYST_TEXT = "\"recommendation\":\"secret r\",\"workaround\":\"secret w\"";

	@Test
	void forCustomersDropsTheAnalystTextOfEveryVulnerabilityAndKeepsTheCodes() {
		JsonNode vex = Utils.OM.readTree("{\"vulnerabilities\":["
				+ "{\"id\":\"A\"," + ANALYST_TEXT + ",\"analysis\":{\"state\":\"exploitable\",\"justification\":\"code_not_present\","
				+ "\"response\":[\"update\"],\"detail\":\"secret d\"}},"
				+ "{\"id\":\"B\"," + ANALYST_TEXT + "}]}");

		JsonNode out = ReleaseVexService.forCustomers(vex).document();

		assertFalse(out.toString().contains("secret"), out.toString());
		assertFalse(out.get("vulnerabilities").get(0).has("recommendation"));
		assertFalse(out.get("vulnerabilities").get(1).has("workaround"));
		JsonNode analysis = out.get("vulnerabilities").get(0).get("analysis");
		assertEquals("exploitable", analysis.get("state").asString());
		assertEquals("code_not_present", analysis.get("justification").asString());
		assertEquals("update", analysis.get("response").get(0).asString());
	}

	/** Defined by the missing response, whichever text the analyst wrote (F-36). */
	@Test
	void theExploitableCountIsOfTheStatementsWithNoResponse() throws Exception {
		generates("{\"vulnerabilities\":["
				+ "{\"id\":\"recommendation only\",\"recommendation\":\"secret\",\"analysis\":{\"state\":\"exploitable\"}},"
				+ "{\"id\":\"workaround only\",\"workaround\":\"secret\",\"analysis\":{\"state\":\"exploitable\"}},"
				+ "{\"id\":\"empty response\",\"recommendation\":\"secret\",\"analysis\":{\"state\":\"exploitable\",\"response\":[]}},"
				+ "{\"id\":\"both\",\"recommendation\":\"secret\",\"analysis\":{\"state\":\"exploitable\",\"response\":[\"update\"]}},"
				+ "{\"id\":\"another state\",\"recommendation\":\"secret\",\"analysis\":{\"state\":\"in_triage\"}}]}");

		ensure(PIN);

		List<String> infos = logs.at("INFO").stream().filter(l -> l.contains("EXPLOITABLE")).toList();
		assertEquals(1, infos.size(), logs.lines.toString());
		assertTrue(infos.getFirst().endsWith(": 3 EXPLOITABLE statement(s) carry no response once the recommendation and "
				+ "workaround are left out"), infos.getFirst());
		assertFalse(infos.getFirst().contains("secret"));
	}

	// ------------------------------------------------------------------ row 34, the walk

	private static String quoted(String s) {
		return "\"" + s + "\"";
	}

	private static JsonNode doc(String components, String vulnerabilities) {
		return Utils.OM.readTree("{\"metadata\":{\"component\":{\"bom-ref\":\"release-ref\",\"name\":\"pump\"}},\"components\":["
				+ components + "],\"vulnerabilities\":[" + vulnerabilities + "]}");
	}

	private static String component(String purl, String bomRef) {
		return "{\"name\":\"x\",\"purl\":" + quoted(purl) + ",\"bom-ref\":" + quoted(bomRef) + "}";
	}

	private static String vuln(String... refs) {
		StringBuilder b = new StringBuilder("{\"id\":\"CVE-1\",\"affects\":[");
		for (int i = 0; i < refs.length; i++) {
			if (i > 0) b.append(',');
			b.append("{\"ref\":").append(quoted(refs[i])).append("}");
		}
		return b.append("]}").toString();
	}

	private static List<String> refs(JsonNode vulnerability) {
		List<String> out = new ArrayList<>();
		vulnerability.get("affects").forEach(a -> out.add(a.get("ref").asString()));
		return out;
	}

	private static String link(String bomRef) {
		return BomLinkIndex.elementLink(SBOM_SERIAL, 3, bomRef);
	}

	@Test
	void theFallbackShapeLosesTheCredentialEverywhere() {
		String clean = link("pkg:npm/x@1.0.0?package-id=abc");
		JsonNode vex = doc("{\"name\":\"x\",\"purl\":" + quoted(CREDENTIAL_PURL) + ",\"bom-ref\":" + quoted(CREDENTIAL_PURL) + ","
				+ "\"externalReferences\":[{\"type\":\"vcs\",\"url\":\"https://u:p@git.example/o/r.git\"}],"
				+ "\"properties\":[{\"name\":\"src\",\"value\":\"see https://u:p@h.example/x for details\"},"
				+ "{\"name\":\"vcs\",\"value\":\"git+ssh://git@github.com/o/r.git\"}]}", vuln(CREDENTIAL_PURL, clean));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertEquals(5, s.credentials());
		assertEquals(0, s.bomLinksDropped());
		JsonNode c = s.document().get("components").get(0);
		assertEquals(CLEAN_STRIPPED_PURL, c.get("purl").asString());
		assertEquals(CLEAN_STRIPPED_PURL, c.get("bom-ref").asString());
		assertEquals("https://git.example/o/r.git", c.get("externalReferences").get(0).get("url").asString());
		assertEquals("see https://h.example/x for details", c.get("properties").get(0).get("value").asString());
		assertEquals("git+ssh://git@github.com/o/r.git", c.get("properties").get(1).get("value").asString());
		assertEquals(List.of(CLEAN_STRIPPED_PURL, clean), refs(s.document().get("vulnerabilities").get(0)));
	}

	@Test
	void anUnparseablePurlAsTheNameIsRenamedToo() {
		String raw = "pkg:not a parseable purl@1?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fx.tgz";
		String stripped = "pkg:not a parseable purl@1?download_url=https%3A%2F%2Freg.example%2Fx.tgz";
		JsonNode vex = doc("{\"name\":" + quoted(raw) + ",\"purl\":" + quoted(raw) + ",\"bom-ref\":" + quoted(raw) + "}", vuln(raw));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertEquals(4, s.credentials());
		JsonNode c = s.document().get("components").get(0);
		assertEquals(stripped, c.get("name").asString());
		assertEquals(stripped, c.get("purl").asString());
		assertEquals(stripped, c.get("bom-ref").asString());
		assertEquals(List.of(stripped), refs(s.document().get("vulnerabilities").get(0)));
	}

	@Test
	void theEnrichedShapeKeepsItsCleanPurl() {
		String purl = "pkg:npm/x@1.0.0";
		StrippedVex s = ReleaseVexService.stripCredentials(doc(component(purl, CREDENTIAL_PURL), vuln(CREDENTIAL_PURL)));

		assertEquals(2, s.credentials());
		JsonNode c = s.document().get("components").get(0);
		assertEquals(purl, c.get("purl").asString());
		assertEquals(CLEAN_STRIPPED_PURL, c.get("bom-ref").asString());
		assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(s.document().get("vulnerabilities").get(0)));
	}

	@Test
	void twoComponentsDifferingOnlyInTheCredentialCollapseAndTheirFindingsStayTwo() {
		String one = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fu1%3At1%40reg.example%2Fx.tgz";
		String two = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fu2%3At2%40reg.example%2Fx.tgz";
		JsonNode vex = doc(component("pkg:npm/x@1.0.0", one) + "," + component("pkg:npm/x@1.0.0", two),
				vuln(one) + "," + vuln(two));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertEquals(5, s.credentials());
		assertEquals(1, s.document().get("components").size());
		assertEquals(CLEAN_STRIPPED_PURL, s.document().get("components").get(0).get("bom-ref").asString());
		JsonNode vulns = s.document().get("vulnerabilities");
		assertEquals(2, vulns.size());
		assertEquals(vulns.get(0).get("id"), vulns.get(1).get("id"));
		assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(vulns.get(0)));
		assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(vulns.get(1)));
	}

	@Test
	void aCleanAndACredentialedScanOfOnePackageCollapseToTheFirst() {
		JsonNode cleanFirst = doc("{\"name\":\"first\",\"purl\":\"pkg:npm/x@1.0.0\",\"bom-ref\":" + quoted(CLEAN_STRIPPED_PURL) + "},"
				+ component("pkg:npm/x@1.0.0", CREDENTIAL_PURL), vuln(CLEAN_STRIPPED_PURL) + "," + vuln(CREDENTIAL_PURL));

		StrippedVex s = ReleaseVexService.stripCredentials(cleanFirst);

		assertEquals(1, s.document().get("components").size());
		assertEquals("first", s.document().get("components").get(0).get("name").asString());
		s.document().get("vulnerabilities").forEach(v -> assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(v)));
	}

	@Test
	void twoAffectsOfOneFindingCollapseKeepingTheFirstsVersions() {
		String one = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fu1%3At1%40reg.example%2Fx.tgz";
		String two = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2Fu2%3At2%40reg.example%2Fx.tgz";
		JsonNode vex = doc("", "{\"id\":\"CVE-1\",\"affects\":[{\"ref\":" + quoted(one) + ",\"versions\":[{\"version\":\"1\"}]},"
				+ "{\"ref\":" + quoted(two) + ",\"versions\":[{\"version\":\"2\"}]}]}");

		JsonNode affects = ReleaseVexService.stripCredentials(vex).document().get("vulnerabilities").get(0).get("affects");

		assertEquals(1, affects.size());
		assertEquals("1", affects.get(0).get("versions").get(0).get("version").asString());
	}

	@Test
	void aBomLinkToACredentialedPinnedRefIsDroppedAndItsPurlAffectStays() {
		String pinned = CREDENTIAL_PURL + "&package-id=abc";
		String bomLink = link(pinned);
		assertTrue(bomLink.contains("user%253Atok%2540"), bomLink);
		JsonNode vex = doc(component("pkg:npm/x@1.0.0", "pkg:npm/x@1.0.0"), vuln("pkg:npm/x@1.0.0", bomLink));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertEquals(0, s.credentials());
		assertEquals(1, s.bomLinksDropped());
		assertEquals(List.of("pkg:npm/x@1.0.0"), refs(s.document().get("vulnerabilities").get(0)));
		assertFalse(Utils.OM.writeValueAsString(s.document()).contains("tok"));
	}

	@Test
	void aBomLinkToAReKeyedCredentialedRefIsDropped() {
		JsonNode vex = doc("", vuln("pkg:npm/x@1.0.0", link("input-2#" + CREDENTIAL_PURL)));
		StrippedVex s = ReleaseVexService.stripCredentials(vex);
		assertEquals(1, s.bomLinksDropped());
		assertFalse(Utils.OM.writeValueAsString(s.document()).contains("tok"));
	}

	@Test
	void cleanBomLinksAndOtherRefsAreNeverTouched() {
		String syft = link("pkg:npm/x@1.0.0?package-id=abc");
		String plus = link("pkg:npm/x@1.0.0+build");
		String whole = BomLinkIndex.bomLink(SBOM_SERIAL, 3);
		JsonNode vex = doc("", vuln(syft, plus, whole, "release-ref"));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertSame(vex, s.document());
		assertEquals(List.of(syft, plus, whole, "release-ref"), refs(s.document().get("vulnerabilities").get(0)));
	}

	@Test
	void aPkgRefWithNoComponentIsStrippedOnItsOwnTerms() {
		StrippedVex s = ReleaseVexService.stripCredentials(doc("", vuln(CREDENTIAL_PURL)));
		assertEquals(1, s.credentials());
		assertEquals(List.of(CLEAN_STRIPPED_PURL), refs(s.document().get("vulnerabilities").get(0)));
	}

	@Test
	void theVulnerabilityUrlFieldsAreEdited() {
		JsonNode vex = doc("", "{\"id\":\"CVE-1\",\"source\":{\"url\":\"https://u:p@a.example\"},"
				+ "\"references\":[{\"id\":\"r\",\"source\":{\"url\":\"https://u:p@b.example\"}}],"
				+ "\"advisories\":[{\"url\":\"https://u:p@c.example\"}]}");
		StrippedVex s = ReleaseVexService.stripCredentials(vex);
		assertEquals(3, s.credentials());
		assertFalse(Utils.OM.writeValueAsString(s.document()).contains("u:p@"));
	}

	private static final String RAW_URL = "https://u:p@h.example/x";
	private static final String CLEAN_URL = "https://h.example/x";

	@Test
	void pass3EditsEveryFieldTheWalkDoesNotName() {
		JsonNode vex = doc("{\"name\":\"x\",\"supplier\":{\"url\":[" + quoted(RAW_URL) + "]},\"manufacturer\":{\"url\":["
				+ quoted(RAW_URL) + "]},\"licenses\":[{\"license\":{\"url\":" + quoted(RAW_URL) + "}}],\"swid\":{\"url\":"
				+ quoted(RAW_URL) + "},\"pedigree\":{\"commits\":[{\"url\":" + quoted(RAW_URL) + "}]},\"description\":"
				+ quoted("see " + RAW_URL + " for details") + "}",
				"{\"id\":\"CVE-1\",\"ratings\":[{\"source\":{\"url\":" + quoted(RAW_URL) + "}}]}");

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertEquals(7, s.credentials());
		JsonNode c = s.document().get("components").get(0);
		assertEquals(CLEAN_URL, c.get("supplier").get("url").get(0).asString());
		assertEquals(CLEAN_URL, c.get("manufacturer").get("url").get(0).asString());
		assertEquals(CLEAN_URL, c.get("licenses").get(0).get("license").get("url").asString());
		assertEquals(CLEAN_URL, c.get("swid").get("url").asString());
		assertEquals(CLEAN_URL, c.get("pedigree").get("commits").get(0).get("url").asString());
		assertEquals("see " + CLEAN_URL + " for details", c.get("description").asString());
		assertEquals(CLEAN_URL, s.document().get("vulnerabilities").get(0).get("ratings").get(0).get("source").get("url").asString());
	}

	private static StrippedVex propertyStripped(String value) {
		return ReleaseVexService.stripCredentials(doc("{\"name\":\"x\",\"properties\":[{\"name\":\"p\",\"value\":" + quoted(value) + "}]}", ""));
	}

	private static String propertyOf(StrippedVex s) {
		return s.document().get("components").get(0).get("properties").get(0).get("value").asString();
	}

	@Test
	void pass3CutsAnEncodedQualifierCredentialFromAPkgValue() {
		StrippedVex s = propertyStripped("pkg:generic/x@1?download_url=https%3A%2F%2Fu%3Ap%40h.example%2Fx");
		assertEquals("pkg:generic/x@1?download_url=https%3A%2F%2Fh.example%2Fx", propertyOf(s));
		assertEquals(1, s.credentials());
	}

	@Test
	void pass3CutsARawCredentialOutsideTheThreeQualifiersOfAPkgValue() {
		StrippedVex s = propertyStripped("pkg:generic/x@1?other=https://u:p@h/x");
		assertEquals("pkg:generic/x@1?other=https://h/x", propertyOf(s));
		assertEquals(1, s.credentials());
	}

	@Test
	void pass3CutsARawCredentialInTextAfterAPkgValue() {
		JsonNode vex = doc("{\"name\":\"x\",\"description\":\"pkg:generic/x@1 see https://u:p@h.example/x\"}", "");
		StrippedVex s = ReleaseVexService.stripCredentials(vex);
		assertEquals("pkg:generic/x@1 see https://h.example/x", s.document().get("components").get(0).get("description").asString());
		assertEquals(1, s.credentials());
	}

	@Test
	void pass3CountsAValueOnceHoweverManyTokensItHolds() {
		StrippedVex s = propertyStripped("https://u:p@a.example and https://u:p@b.example");
		assertEquals("https://a.example and https://b.example", propertyOf(s));
		assertEquals(1, s.credentials());
	}

	@Test
	void pass3LeavesToolReferencesAndNonCredentialsByteUnchanged() {
		String tool = "ssh://git@github.com/relizaio/rearm.git";
		JsonNode vex = Utils.OM.readTree("{\"metadata\":{\"tools\":{\"components\":[{\"name\":\"ReARM\",\"externalReferences\":"
				+ "[{\"type\":\"vcs\",\"url\":" + quoted(tool) + "}]}]}},\"components\":[{\"name\":\"a@b.example\",\"author\":"
				+ "\"mailto:a@b.example\"}]}");
		StrippedVex s = ReleaseVexService.stripCredentials(vex);
		assertSame(vex, s.document());
		assertEquals(0, s.credentials());
	}

	@Test
	void pass3LeavesEveryReferenceToTheRenameMap() {
		String raw = "pkg:npm/x@1.0.0?download_url=https://u:p@reg.example/x.tgz";
		String stripped = UrlCredentials.stripPurl(raw);
		JsonNode vex = doc(component(raw, raw), vuln(raw));

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		JsonNode c = s.document().get("components").get(0);
		assertEquals(stripped, c.get("purl").asString());
		assertEquals(stripped, c.get("bom-ref").asString());
		assertEquals(List.of(stripped), refs(s.document().get("vulnerabilities").get(0)));
		assertEquals(3, s.credentials(), "the purl, the bom-ref and the ref, each once");
	}

	@Test
	void pass3CountsNoReferenceListTwice() {
		JsonNode vex = Utils.OM.readTree("{\"components\":[" + component(CREDENTIAL_PURL, CREDENTIAL_PURL) + "],\"dependencies\":[{\"ref\":"
				+ quoted(CREDENTIAL_PURL) + ",\"dependsOn\":[" + quoted(CREDENTIAL_PURL) + "]}],\"compositions\":[{\"assemblies\":["
				+ quoted(CREDENTIAL_PURL) + "],\"dependencies\":[" + quoted(CREDENTIAL_PURL) + "]}]}");

		StrippedVex s = ReleaseVexService.stripCredentials(vex);

		assertFalse(Utils.OM.writeValueAsString(s.document()).contains("tok"));
		assertEquals(6, s.credentials());
	}

	@Test
	void nestedComponentsAndEveryReferenceSiteAreWalked() {
		JsonNode vex = Utils.OM.readTree("{\"components\":[{\"name\":\"p\",\"bom-ref\":\"p\",\"components\":["
				+ component("pkg:npm/x@1.0.0", CREDENTIAL_PURL) + "],\"pedigree\":{\"ancestors\":[{\"bom-ref\":"
				+ quoted(CREDENTIAL_PURL) + "}]},\"evidence\":{\"occurrences\":[{\"ref\":" + quoted(CREDENTIAL_PURL) + "}]}}],"
				+ "\"dependencies\":[{\"ref\":" + quoted(CREDENTIAL_PURL) + ",\"dependsOn\":[" + quoted(CREDENTIAL_PURL) + ","
				+ quoted(CLEAN_STRIPPED_PURL) + "]}],\"compositions\":[{\"assemblies\":[" + quoted(CREDENTIAL_PURL) + "],"
				+ "\"dependencies\":[" + quoted(CREDENTIAL_PURL) + "]}]}");

		JsonNode out = ReleaseVexService.stripCredentials(vex).document();

		assertFalse(Utils.OM.writeValueAsString(out).contains("tok"));
		assertEquals(1, out.get("dependencies").get(0).get("dependsOn").size());
	}

	@Test
	void aVexWithNothingToStripIsTheSameInstanceAndWarnsNothing() throws Exception {
		JsonNode vex = doc(component("pkg:npm/x@1.0.0", "pkg:npm/x@1.0.0"), vuln("pkg:npm/x@1.0.0"));
		assertSame(vex, ReleaseVexService.stripCredentials(vex).document());
		ensure(PIN);
		assertTrue(logs.at("WARN").isEmpty(), logs.lines.toString());
	}

	private static String credentialedVex(String credential) {
		String purl = "pkg:npm/x@1.0.0?download_url=https%3A%2F%2F" + credential + "%40reg.example%2Fx.tgz";
		return doc(component("pkg:npm/x@1.0.0", purl), vuln(purl)).toString();
	}

	@Test
	void theStripRunsBeforeTheDigestAndTheUpload() throws Exception {
		generates(credentialedVex("user%3Atok"));
		EnsureOutcome first = ensure(PIN);
		String sent = new String(uploadedBytes.getFirst(), StandardCharsets.UTF_8);
		assertFalse(sent.contains("tok"), sent);
		List<String> warns = logs.at("WARN");
		assertEquals(1, warns.size(), warns.toString());
		assertTrue(warns.getFirst().contains(": 2 credential(s) removed from purls, names, references and URL fields; 0 BOM-Link"),
				warns.getFirst());
		assertFalse(warns.getFirst().contains("tok"), warns.getFirst());

		generates(credentialedVex("other%3Asecret"));
		EnsureOutcome second = ensure(PIN);

		assertFalse(second.created());
		assertEquals(first.pin(), second.pin());
	}

	@Test
	void anUploadFailureKeepsTheHeadAndPropagates() throws Exception {
		when(synthetic.upload(any(UUID.class), any(ArtifactDto.class), any(Resource.class), isNull(), any()))
				.thenThrow(new RelizaException("the registry is down"));
		assertThrows(RelizaException.class, () -> ensure(PIN));
		assertTrue(headRows.isEmpty());
		verify(artifacts, never()).archiveArtifact(any(), eq(WU));
	}

	@Test
	void aHeadWhoseRowIsGoneIsAFailure() throws Exception {
		EnsureOutcome first = ensure(PIN);
		rows.remove(first.pin().artifact());
		assertThrows(RelizaException.class, () -> ensure(PIN));
	}

	@Test
	void theDocumentNamesTheVersionItIsStoredAs() throws Exception {
		ArgumentCaptor<Resource> file = ArgumentCaptor.forClass(Resource.class);
		ensure(PIN);
		verify(synthetic).upload(eq(RELEASE), any(), file.capture(), isNull(), eq(WU));
		assertEquals("pump-1.0.0-default-tea-vex.cdx.json", file.getValue().getFilename());
	}
}
