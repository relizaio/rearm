/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.Utils;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.Release;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseVex;
import io.reliza.model.ReleaseVexVersion;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.SettingsScope;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.SbomProfileData.SbomInternalMetadata;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData.TeaVexArtifact;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.OASResponseDto;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.model.tea.TeaCollectionUpdateReasonType;
import io.reliza.repositories.ReleaseVexRepository;
import io.reliza.repositories.ReleaseVexVersionRepository;
import io.reliza.service.ArtifactAttachmentGuard.ArtifactHolders;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentOutcome;
import io.reliza.service.TeaPublicationService.TeaGeneratedDocumentStatus;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-34 rows 15 and 35: the living VEX against the test database, with the real generator, the real
 * analysis records and the real upload path. The rig answers the OCI push with the sha256 of the bytes it
 * received, which the TEA bases do not, so here the VEX succeeds; the findings are set on the release a
 * publish reads, through a spy that also makes a generation fail on request.
 */
class ReleaseVexIntegrationTest extends TeaPublicationIntegrationTestBase {

	private static final String X_CLEAN = "pkg:npm/x@1.0.0";
	private static final String X_RAW = X_CLEAN + "?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fx.tgz";
	private static final String X_STRIPPED = X_CLEAN + "?download_url=https%3A%2F%2Freg.example%2Fx.tgz";
	private static final String Y_RAW = "pkg:npm/y@2.0.0?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fy.tgz";
	private static final String Y_STRIPPED = "pkg:npm/y@2.0.0?download_url=https%3A%2F%2Freg.example%2Fy.tgz";
	private static final String Z_CLEAN = "pkg:npm/z@3.0.0";
	private static final String Z_SYFT = Z_CLEAN + "?download_url=https%3A%2F%2Fuser%3Atok%40reg.example%2Fz.tgz&package-id=abc";
	private static final Pattern CREDENTIAL = Pattern.compile("://[^/@\\s]+@");
	private static final String TOOL_VCS_REF = "ssh://git@github.com/relizaio/rearm.git";
	private static final String ANALYST_URL = "https://ci:tok@git.internal/fix";

	@MockitoSpyBean ReleaseService releaseServiceSpy;
	@MockitoSpyBean SharedArtifactService sharedArtifactSpy;
	@MockitoSpyBean SbomUpdateGuard sbomUpdateGuardSpy;
	@Autowired ArtifactAttachmentGuard artifactAttachmentGuard;
	@Autowired ReleaseVexRepository vexRepository;
	@Autowired ReleaseVexVersionRepository vexVersionRepository;
	@Autowired VulnAnalysisService vulnAnalysisService;
	@Autowired JdbcTemplate jdbc;

	/** Every pushed byte array, by its lowercase sha256. */
	private final Map<String, byte[]> retained = new ConcurrentHashMap<>();
	/** The findings each release's publish reads. */
	private final Map<UUID, List<VulnerabilityDto>> findings = new ConcurrentHashMap<>();
	/** The bom-ref the merged document gives a purl, as the merge of a version recorded before FDAW-6 did. */
	private final Map<String, String> bomRefs = new ConcurrentHashMap<>();
	/** The members the merged document adds to a purl's component. */
	private final Map<String, String> componentMembers = new ConcurrentHashMap<>();
	private volatile boolean generationFails;
	private final Capture logs = new Capture();
	private Level previousLevel;

	private static final class Capture extends AbstractAppender {
		final List<String> lines = new CopyOnWriteArrayList<>();

		Capture() {
			super("vex-it-capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY);
		}

		@Override
		public void append(LogEvent e) {
			lines.add(e.getLevel() + " " + e.getMessage().getFormattedMessage());
		}
	}

	private static Logger vexLogger() {
		return (Logger) LogManager.getLogger(ReleaseVexService.class);
	}

	@BeforeEach
	void aVexThatSucceeds() throws Exception {
		doAnswer(inv -> {
			byte[] bytes = inv.<Resource>getArgument(0).getContentAsByteArray();
			String sha = Utils.bytesToHexSha256(bytes);
			retained.put(sha, bytes);
			OASResponseDto push = new OASResponseDto();
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + sha);
			oci.setMediaType("application/json");
			oci.setSize(String.valueOf(bytes.length));
			push.setOciResponse(oci);
			push.setOciRepositoryName("downloadable-artifacts-test");
			push.setFileSHA256Digest(sha);
			return push;
		}).when(artifactService).uploadFileToConfiguredOci(any(), anyString(), any());
		doAnswer(inv -> {
			ArtifactData ad = inv.getArgument(0);
			String sha = TeaPublicationService.digestOf(ad, DigestScope.ORIGINAL_FILE).orElseThrow();
			return Mono.just(ResponseEntity.ok().body(retained.get(sha)));
		}).when(sharedArtifactSpy).downloadRawArtifact(any());
		doAnswer(inv -> {
			if (generationFails) throw new RelizaException("the scan is pending");
			ReleaseData rd = inv.getArgument(0);
			ReleaseMetricsDto metrics = new ReleaseMetricsDto();
			metrics.setVulnerabilityDetails(new ArrayList<>(findings.getOrDefault(rd.getUuid(), List.of())));
			rd.setMetrics(metrics);
			return inv.callRealMethod();
		}).when(releaseServiceSpy).generateCdxVex(any(), any(), any(), any(), any(), any(), any());
		doAnswer(inv -> {
			UUID id = inv.getArgument(0);
			if (uploaded.containsKey(id)) return uploaded.get(id).deepCopy();
			UUID release = mergeOfRelease.get(id);
			JsonNode doc = mergedDocument(release, null == release ? List.of() : mergedPurls.getOrDefault(release, List.of()));
			for (JsonNode c : doc.get("components")) {
				String ref = bomRefs.get(c.get("purl").asString());
				if (null != ref) ((ObjectNode) c).put("bom-ref", ref);
				String members = componentMembers.get(c.get("purl").asString());
				if (null != members) ((ObjectNode) c).setAll((ObjectNode) Utils.OM.readTree(members));
			}
			return doc;
		}).when(rebomService).findBomByIdJson(any(), any());
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		logs.start();
		vexLogger().addAppender(logs);
		previousLevel = vexLogger().getLevel();
		Configurator.setLevel(ReleaseVexService.class, Level.INFO);
	}

	@AfterEach
	void unhook() {
		vexLogger().removeAppender(logs);
		Configurator.setLevel(ReleaseVexService.class, previousLevel);
	}

	private static VulnerabilityDto finding(String purl, String id) {
		return new VulnerabilityDto(purl, id, VulnerabilitySeverity.HIGH, Set.of(), Set.of(), Set.of(), null, null, null,
				null, Set.of(), Set.of(), null, null, false);
	}

	private VulnAnalysisData analysis(UUID release, String purl, String id, AnalysisState state,
			AnalysisJustification justification, String details) throws RelizaException {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(id);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.RELEASE);
		dto.setScopeUuid(release);
		dto.setState(state);
		dto.setJustification(justification);
		dto.setDetails(details);
		return vulnAnalysisService.createVulnAnalysis(dto, WU);
	}

	/** An EXPLOITABLE finding with the action texts given; the response is optional. */
	private void exploitable(UUID release, String purl, String id, AnalysisResponse response, String recommendation,
			String workaround) throws RelizaException {
		CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
		dto.setOrg(org.getUuid());
		dto.setLocation(purl);
		dto.setLocationType(LocationType.PURL);
		dto.setFindingId(id);
		dto.setFindingType(FindingType.VULNERABILITY);
		dto.setScope(AnalysisScope.RELEASE);
		dto.setScopeUuid(release);
		dto.setState(AnalysisState.EXPLOITABLE);
		dto.setResponses(null == response ? null : List.of(response));
		dto.setRecommendation(recommendation);
		dto.setWorkaround(workaround);
		vulnAnalysisService.createVulnAnalysis(dto, WU);
	}

	private void changeState(VulnAnalysisData a, AnalysisState state) throws RelizaException {
		vulnAnalysisService.updateAnalysisState(a.getUuid(), state, null, "changed", null, null, null, null, null, WU);
	}

	/** The bytes of revision {@code revision} of the row, by the path TEA serves them. */
	private JsonNode served(UUID row, int revision) throws Exception {
		return Utils.OM.readTree(bytes(row, revision));
	}

	private byte[] bytes(UUID row, int revision) throws Exception {
		ArtifactData ad = artifactService.getArtifactDataByVersion(row, revision).orElseThrow();
		return sharedArtifactSpy.downloadRawArtifact(ad).block().getBody();
	}

	private static TeaPublishedEntry vexEntry(TeaPublishedCollectionData c) {
		return c.getEntries().stream().filter(e -> TeaArtifactType.VULNERABILITIES == e.teaType()).findFirst().orElseThrow();
	}

	private static TeaGeneratedDocumentStatus status(TeaPublishResult r) {
		assertEquals(1, r.documents().size(), r.documents().toString());
		TeaGeneratedDocumentOutcome o = r.documents().getFirst();
		assertEquals("default", o.profileName());
		return o.status();
	}

	private static String stateOf(JsonNode vex, String id) {
		for (JsonNode v : vex.get("vulnerabilities")) {
			if (id.equals(v.get("id").asString())) return v.get("analysis").get("state").asString();
		}
		return null;
	}

	// ------------------------------------------------------------------ row 15

	@Test
	void theLivingVexKeepsItsSerialAndEveryRevision() throws Exception {
		World w = componentRelease(X_CLEAN);
		UUID release = w.release();
		findings.put(release, List.of(finding(X_CLEAN, "CVE-2026-0001")));
		VulnAnalysisData a = analysis(release, X_CLEAN, "CVE-2026-0001", AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, null);

		// 1: the first publish
		TeaPublishResult first = publish(release, TeaPublishMode.PUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(first));
		TeaVexArtifact pin1 = first.publication().getVexArtifacts().getFirst();
		assertEquals(1, pin1.version());
		assertTrue(stored(release).getSyntheticArtifacts().contains(pin1.artifact()));
		assertEquals(pin1.sbomSerial(), first.publication().getAggregateArtifacts().getFirst().serial());
		ReleaseVex head = vexRepository.findByReleaseAndProfileName(release, "default").orElseThrow();
		assertEquals(pin1.serial(), head.getUuid());
		assertEquals("urn:uuid:" + pin1.serial(), served(pin1.artifact(), 1).get("serialNumber").asString());

		// 2: a changed claim
		changeState(a, AnalysisState.FALSE_POSITIVE);
		TeaPublishResult second = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(second));
		assertEquals(TeaPublishOutcome.REPUBLISHED, second.outcome());
		TeaVexArtifact pin2 = second.publication().getVexArtifacts().getFirst();
		assertEquals(pin1.serial(), pin2.serial());
		assertEquals(pin1.artifact(), pin2.artifact());
		assertEquals(2, pin2.version());
		assertEquals(2, second.collection().getVersion());
		assertEquals(TeaCollectionUpdateReasonType.VEX_UPDATED, second.collection().getUpdateReasonType());
		assertEquals("VEX default revised: revision 1 -> 2", second.collection().getUpdateReasonComment());
		ReleaseVexVersion v1 = vexVersionRepository.findVersion(pin1.serial(), 1).orElseThrow();
		ReleaseVexVersion v2 = vexVersionRepository.findVersion(pin1.serial(), 2).orElseThrow();
		assertEquals(v1.getSbomSerial(), v2.getSbomSerial());
		assertEquals(v1.getSbomVersion(), v2.getSbomVersion());
		assertEquals("not_affected", stateOf(served(pin1.artifact(), 1), "CVE-2026-0001"));
		assertEquals("false_positive", stateOf(served(pin1.artifact(), 2), "CVE-2026-0001"));

		// 3: nothing changed
		TeaPublishResult third = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaPublishOutcome.UNCHANGED, third.outcome());
		assertEquals(TeaGeneratedDocumentStatus.UNCHANGED, status(third));
		assertEquals(2, vexVersionRepository.maxVersion(pin1.serial()));

		// 4: a generation that fails keeps the entry
		generationFails = true;
		TeaPublishResult fourth = publish(release, TeaPublishMode.REPUBLISH);
		generationFails = false;
		assertEquals(TeaPublishOutcome.UNCHANGED, fourth.outcome());
		assertEquals(TeaGeneratedDocumentStatus.KEPT, status(fourth));
		assertEquals("the scan is pending", fourth.documents().getFirst().detail());
		assertEquals(2, fourth.collection().getVersion());
		assertEquals(2, vexEntry(fourth.collection()).revision());
		assertEquals(pin2, fourth.publication().getVexArtifacts().getFirst());
		assertNotNull(served(pin1.artifact(), 2));

		// 5: a row one ahead of the head: the next changed claim lands one above the row
		ArtifactData row = artifactService.getArtifactData(pin1.artifact()).orElseThrow();
		row.setVersion("3");
		sharedArtifactService.saveArtifact(sharedArtifactService.getArtifact(pin1.artifact()).orElseThrow(), row, WU);
		changeState(a, AnalysisState.NOT_AFFECTED);
		TeaPublishResult fifth = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(fifth));
		TeaVexArtifact pin4 = fifth.publication().getVexArtifacts().getFirst();
		assertEquals(4, pin4.version());
		assertTrue(vexVersionRepository.findVersion(pin1.serial(), 4).isPresent());
		assertTrue(vexVersionRepository.findVersion(pin1.serial(), 3).isEmpty());
		assertEquals(4, served(pin1.artifact(), 4).get("version").asInt());
		assertTrue(logs.lines.stream().anyMatch(l -> l.startsWith("WARN ")
				&& l.contains("artifact row at version 3 is ahead of the recorded latest 2")), logs.lines.toString());
	}

	@Test
	void aFirstGenerationThatFailsLeavesNoEntryAndARetryPublishesTheVex() throws Exception {
		UUID release = componentRelease(X_CLEAN).release();
		generationFails = true;
		TeaPublishResult first = publish(release, TeaPublishMode.PUBLISH);
		generationFails = false;
		assertEquals(TeaPublishOutcome.PUBLISHED, first.outcome());
		assertEquals(TeaGeneratedDocumentStatus.SKIPPED, status(first));
		assertEquals(1, first.collection().getEntries().size());
		assertTrue(first.publication().getVexArtifacts().isEmpty());

		TeaPublishResult second = publish(release, TeaPublishMode.REPUBLISH);

		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(second));
		assertEquals(TeaCollectionUpdateReasonType.VEX_UPDATED, second.collection().getUpdateReasonType());
		assertEquals(1, vexEntry(second.collection()).revision());
	}

	/**
	 * FDAW-38 row 19, the VEX half (REQ-8): with two SBOM profile names that both resolve, the user mutation's
	 * {@code documents} answers one VEX line per name, each PUBLISHED with no detail. ReARM CE publishes the
	 * {@code default} SBOM profile only (TeaProfileService.editionProfileNames), so on CE the one line is default.
	 */
	@Test
	@SuppressWarnings("unchecked")
	void theUserMutationAnswersOneVexLinePerProfileName() throws Exception {
		saveSbomProfile(SettingsScope.ORGANIZATION, null, "second", SbomDependencyDepth.FULL, SbomInternalMetadata.EXCLUDE);
		saveOrgProfileNaming(TeaVisibility.PRIVATE, TeaRawArtifacts.NONE, "default", "second");
		World w = componentRelease(X_CLEAN);
		String mutation = "mutation($r: ID!) { publishReleaseOnTea(release: $r) { outcome "
				+ "documents { kind profileName status detail } } }";

		Map<String, Object> r = data(asUser(admin(), mutation, vars("r", w.release().toString())), "publishReleaseOnTea");

		assertEquals("PUBLISHED", r.get("outcome"));
		List<Map<String, Object>> documents = (List<Map<String, Object>>) r.get("documents");
		List<Map<String, Object>> vex = documents.stream().filter(d -> "VEX".equals(d.get("kind"))).toList();
		List<String> expectedNames = LicensingConstants.isOssEdition() ? List.of("default") : List.of("default", "second");
		assertEquals(expectedNames, vex.stream().map(d -> d.get("profileName")).toList(),
				documents.toString());
		for (Map<String, Object> d : vex) {
			assertEquals("PUBLISHED", d.get("status"), d.toString());
			assertNull(d.get("detail"), d.toString());
		}
	}

	@Test
	void theTriggerRefusesEveryUpdateAndDelete() throws Exception {
		UUID release = componentRelease(X_CLEAN).release();
		UUID serial = publish(release, TeaPublishMode.PUBLISH).publication().getVexArtifacts().getFirst().serial();
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("UPDATE rearm.release_vex_versions SET sbom_version = 9 WHERE uuid = ?", serial));
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("DELETE FROM rearm.release_vex_versions WHERE uuid = ?", serial));
		assertEquals(1, vexVersionRepository.maxVersion(serial));
	}

	// ------------------------------------------------------------------ FDAW-69 row 1 (REQ-81)

	/**
	 * FDAW-69 row 1 (REQ-81): the engine's in-place update of the living VEX is stored whether or not anything
	 * lists the row, on the first attempt and on a retry after a failed upload; equal content uploads nothing;
	 * and rule B ({@link SbomUpdateGuard#refuseUnauthorizedUpdate}) is asked for the release SBOM of the act,
	 * never for the VEX. The unlisted row is built by hand ({@link #unlist}), the state an act leaves when it
	 * fails after {@code recordVersion} and before its commit (FDAW-69 ARCHITECTURE r2, 3.2 and 5 item 2).
	 */
	@Test
	void theLivingVexIsBumpedOnARowNothingListsWithoutAskingRuleB() throws Exception {
		World w = componentRelease(X_CLEAN);
		UUID release = w.release();
		findings.put(release, List.of(finding(X_CLEAN, "CVE-2026-0001")));
		VulnAnalysisData a = analysis(release, X_CLEAN, "CVE-2026-0001", AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_PRESENT, null);

		// (a) control: the guard is asked for the SBOM and not for the VEX
		TeaPublishResult first = publish(release, TeaPublishMode.PUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(first));
		TeaVexArtifact pin1 = first.publication().getVexArtifacts().getFirst();
		assertEquals(1, pin1.version());
		UUID row = pin1.artifact();
		UUID serial = pin1.serial();
		assertTrue(asked() >= 1, "the aggregate's upload asks rule B");
		long n = asked();

		// (b) the row is unlisted and has no holder
		unlist(release, row);
		assertFalse(stored(release).getSyntheticArtifacts().contains(row));
		ArtifactHolders holders = artifactAttachmentGuard.holdersOfArtifact(org.getUuid(), row);
		assertTrue(holders.components().isEmpty(), holders.toString());
		assertFalse(holders.unresolved());
		ReleaseVex head = vexRepository.findByReleaseAndProfileName(release, "default").orElseThrow();
		assertEquals(row, head.getArtifact());
		assertEquals(1, head.getLatestVersion());

		// (c) changed content on the unlisted row
		long p0 = pushes();
		changeState(a, AnalysisState.FALSE_POSITIVE);
		TeaPublishResult second = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(second), second.documents().toString());
		assertNull(second.documents().getFirst().detail());
		TeaVexArtifact pin2 = second.publication().getVexArtifacts().getFirst();
		assertEquals(row, pin2.artifact());
		assertEquals(serial, pin2.serial());
		assertEquals(2, pin2.version());
		assertEquals("2", artifactService.getArtifactData(row).orElseThrow().getVersion());
		assertEquals("false_positive", stateOf(served(row, 2), "CVE-2026-0001"));
		assertEquals("not_affected", stateOf(served(row, 1), "CVE-2026-0001"));
		assertTrue(vexVersionRepository.findVersion(serial, 1).isPresent());
		assertTrue(vexVersionRepository.findVersion(serial, 2).isPresent());
		assertTrue(pushes() > p0, "the counter sees the VEX's push");
		assertEquals(n, asked());
		assertTrue(stored(release).getSyntheticArtifacts().contains(row));

		// (d) a failed upload, then the retry, on the unlisted row
		unlist(release, row);
		changeState(a, AnalysisState.NOT_AFFECTED);
		AtomicReference<String> pushFailure = new AtomicReference<>("registry down");
		doAnswer(inv -> {
			String failure = pushFailure.getAndSet(null);
			if (null != failure) throw new RuntimeException(failure);
			return ociPush(inv);
		}).when(artifactService).uploadFileToConfiguredOci(any(), anyString(), any());
		TeaPublishResult failed = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.KEPT, status(failed));
		assertEquals(TeaPublicationService.DOCUMENT_FAULT_DETAIL, failed.documents().getFirst().detail());
		assertFalse(failed.documents().toString().contains("registry down"));
		assertEquals(2, vexRepository.findByReleaseAndProfileName(release, "default").orElseThrow().getLatestVersion());
		assertEquals(2, vexVersionRepository.maxVersion(serial));
		assertEquals("2", artifactService.getArtifactData(row).orElseThrow().getVersion());
		unlist(release, row);
		TeaPublishResult retried = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(retried), retried.documents().toString());
		TeaVexArtifact pin3 = retried.publication().getVexArtifacts().getFirst();
		assertEquals(row, pin3.artifact());
		assertEquals(3, pin3.version());
		assertEquals("3", artifactService.getArtifactData(row).orElseThrow().getVersion());
		assertEquals("not_affected", stateOf(served(row, 3), "CVE-2026-0001"));
		assertEquals(n, asked());

		// (e) unchanged content uploads nothing
		unlist(release, row);
		long p = pushes();
		TeaPublishResult unchanged = publish(release, TeaPublishMode.REPUBLISH);
		assertEquals(TeaGeneratedDocumentStatus.UNCHANGED, status(unchanged));
		assertEquals(3, vexVersionRepository.maxVersion(serial));
		assertEquals(p, pushes());
		assertEquals(n, asked());
	}

	/** Invocations of rule B recorded on the guard spy. */
	private long asked() {
		return mockingDetails(sbomUpdateGuardSpy).getInvocations().stream()
				.filter(i -> "refuseUnauthorizedUpdate".equals(i.getMethod().getName())).count();
	}

	/** OCI pushes recorded on the artifact service spy. */
	private long pushes() {
		return mockingDetails(artifactService).getInvocations().stream()
				.filter(i -> "uploadFileToConfiguredOci".equals(i.getMethod().getName())).count();
	}

	/** Removes the row from the stored release's synthetic list, saved as SyntheticArtifactService.bind saves. */
	private void unlist(UUID releaseUuid, UUID row) {
		Release release = sharedReleaseService.getRelease(releaseUuid).orElseThrow();
		ReleaseData rd = ReleaseData.dataFromRecord(release);
		assertTrue(rd.removeSyntheticArtifact(row), "every act binds the row again");
		ossReleaseService.saveRelease(release, rd, WU, false, AcollectionMode.SKIP);
	}

	/** The push the rig answers in {@link #aVexThatSucceeds}, for a test that re-stubs it. */
	private OASResponseDto ociPush(InvocationOnMock inv) throws Exception {
		byte[] bytes = inv.<Resource>getArgument(0).getContentAsByteArray();
		String sha = Utils.bytesToHexSha256(bytes);
		retained.put(sha, bytes);
		OASResponseDto push = new OASResponseDto();
		ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
		oci.setDigest("sha256:" + sha);
		oci.setMediaType("application/json");
		oci.setSize(String.valueOf(bytes.length));
		push.setOciResponse(oci);
		push.setOciRepositoryName("downloadable-artifacts-test");
		push.setFileSHA256Digest(sha);
		return push;
	}

	// ------------------------------------------------------------------ row 35

	@Test
	void theServedBytesCarryNoCredentialAndNoAnalystText() throws Exception {
		World w = componentRelease(X_CLEAN);
		UUID release = w.release();
		mergedPurls.get(release).add(Z_CLEAN);
		bomRefs.put(X_CLEAN, X_CLEAN);
		bomRefs.put(Z_CLEAN, Z_SYFT);
		componentMembers.put(X_CLEAN, "{\"supplier\":{\"name\":\"v\",\"url\":[\"https://user:tok@vendor.example\"]},"
				+ "\"licenses\":[{\"license\":{\"name\":\"l\",\"url\":\"https://user:tok@lic.example/l\"}}]}");
		findings.put(release, List.of(finding(X_RAW, "CVE-2026-0001"), finding(Y_RAW, "CVE-2026-0002"),
				finding(Z_CLEAN, "CVE-2026-0003"), finding(X_RAW, "CVE-2026-0004"), finding(Y_RAW, "CVE-2026-0005"),
				finding(Z_CLEAN, "CVE-2026-0006"), finding(X_RAW, "CVE-2026-0007"), finding(Y_RAW, "CVE-2026-0008")));
		analysis(release, X_RAW, "CVE-2026-0001", AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_PRESENT,
				"the analyst's note one");
		analysis(release, Y_RAW, "CVE-2026-0002", AnalysisState.NOT_AFFECTED, null, "the analyst's note two");
		analysis(release, Z_CLEAN, "CVE-2026-0003", AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_PRESENT,
				"the analyst's note three");
		analysis(release, Y_RAW, "CVE-2026-0005", AnalysisState.FALSE_POSITIVE, AnalysisJustification.CODE_NOT_REACHABLE, null);
		exploitable(release, X_RAW, "CVE-2026-0007", AnalysisResponse.UPDATE, ANALYST_URL, ANALYST_URL);
		exploitable(release, Y_RAW, "CVE-2026-0008", null, ANALYST_URL, null);

		TeaPublishResult r = publish(release, TeaPublishMode.PUBLISH);

		assertEquals(TeaGeneratedDocumentStatus.PUBLISHED, status(r));
		TeaVexArtifact pin = r.publication().getVexArtifacts().getFirst();
		String text = new String(bytes(pin.artifact(), 1), StandardCharsets.UTF_8);
		assertFalse(text.contains("user:tok"), text);
		assertFalse(text.contains("tok"), text);
		assertFalse(text.contains("analyst"), text);
		JsonNode vex = Utils.OM.readTree(text);
		assertEveryCredentialPatternMatchIsTheToolVcsRef(text, vex);

		Set<String> bomRefSet = new HashSet<>();
		for (JsonNode c : vex.get("components")) {
			String ref = c.get("bom-ref").asString();
			assertTrue(bomRefSet.add(ref), "bom-ref twice: " + ref);
		}
		assertTrue(bomRefSet.containsAll(List.of(X_STRIPPED, Y_STRIPPED, Z_CLEAN)), bomRefSet.toString());

		JsonNode x = byId(vex, "CVE-2026-0001");
		List<String> xRefs = refs(x);
		assertTrue(xRefs.contains(X_STRIPPED), xRefs.toString());
		assertTrue(xRefs.stream().anyMatch(ref -> ref.startsWith("urn:cdx:" + pin.sbomSerial() + "/" + pin.sbomVersion() + "#")
				&& ref.contains("x")), xRefs.toString());
		assertEquals("not_affected", x.get("analysis").get("state").asString());
		assertEquals("code_not_present", x.get("analysis").get("justification").asString());
		assertNull(x.get("analysis").get("detail"));

		JsonNode y = byId(vex, "CVE-2026-0002");
		assertEquals(List.of(Y_STRIPPED), refs(y));
		assertEquals("not_affected", y.get("analysis").get("state").asString());
		assertNull(y.get("analysis").get("justification"));
		assertNull(y.get("analysis").get("detail"));

		JsonNode z = byId(vex, "CVE-2026-0003");
		assertEquals(List.of(Z_CLEAN), refs(z));
		assertNull(z.get("analysis").get("detail"));

		assertNull(byId(vex, "CVE-2026-0004"), "an undecided finding stays out");
		assertNull(byId(vex, "CVE-2026-0006"), "an undecided finding stays out");
		assertEquals("false_positive", byId(vex, "CVE-2026-0005").get("analysis").get("state").asString());

		for (JsonNode v : vex.get("vulnerabilities")) {
			assertNull(v.get("recommendation"), v.toString());
			assertNull(v.get("workaround"), v.toString());
		}
		assertEquals("update", byId(vex, "CVE-2026-0007").get("analysis").get("response").get(0).asString());
		assertNull(byId(vex, "CVE-2026-0008").get("analysis").get("response"));
		JsonNode xComponent = componentOf(vex, X_STRIPPED);
		assertEquals("https://vendor.example", xComponent.get("supplier").get("url").get(0).asString());
		assertEquals("https://lic.example/l", xComponent.get("licenses").get(0).get("license").get("url").asString());

		assertTrue(logs.lines.stream().anyMatch(l -> l.startsWith("INFO ")
				&& l.contains(": 1 NOT_AFFECTED/FALSE_POSITIVE statement(s) carry neither")), logs.lines.toString());
		assertTrue(logs.lines.stream().anyMatch(l -> l.startsWith("INFO ")
				&& l.contains(": 1 EXPLOITABLE statement(s) carry no response")), logs.lines.toString());
		List<String> warns = logs.lines.stream().filter(l -> l.startsWith("WARN ") && l.contains("credential(s) removed")).toList();
		assertEquals(1, warns.size(), logs.lines.toString());
		assertTrue(warns.getFirst().contains("; 1 BOM-Link affect(s) dropped"), warns.getFirst());
		assertFalse(warns.getFirst().contains("tok"), warns.getFirst());
	}

	/**
	 * Row 35 (r3, Q-1): the pattern is wider than the S10 rule, so ReARM's own tool reference matches it. Every
	 * match must stand at that literal, and there are exactly as many matches as vcs references to it under
	 * metadata.tools.components. The literal is fixed here, so UrlCredentials is not its own oracle.
	 */
	private static void assertEveryCredentialPatternMatchIsTheToolVcsRef(String text, JsonNode vex) {
		int matches = 0;
		Matcher m = CREDENTIAL.matcher(text);
		while (m.find()) {
			int scheme = m.start() - "ssh".length();
			assertTrue(scheme >= 0 && text.startsWith(TOOL_VCS_REF, scheme), text.substring(m.start()));
			matches++;
		}
		int toolRefs = 0;
		for (JsonNode tool : vex.path("metadata").path("tools").path("components")) {
			for (JsonNode ref : tool.path("externalReferences")) {
				if ("vcs".equals(ref.path("type").asString()) && TOOL_VCS_REF.equals(ref.path("url").asString())) toolRefs++;
			}
		}
		assertEquals(toolRefs, matches, text);
	}

	private static JsonNode byId(JsonNode vex, String id) {
		for (JsonNode v : vex.get("vulnerabilities")) {
			if (id.equals(v.get("id").asString())) return v;
		}
		return null;
	}

	private static JsonNode componentOf(JsonNode vex, String bomRef) {
		for (JsonNode c : vex.get("components")) {
			if (bomRef.equals(c.get("bom-ref").asString())) return c;
		}
		throw new AssertionError("no component " + bomRef + " in " + vex);
	}

	private static List<String> refs(JsonNode vulnerability) {
		List<String> out = new ArrayList<>();
		vulnerability.get("affects").forEach(a -> out.add(a.get("ref").asString()));
		return out;
	}
}
