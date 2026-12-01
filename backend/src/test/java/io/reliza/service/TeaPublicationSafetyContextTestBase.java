/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportMode;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.tea.TeaChecksumType;
import io.reliza.model.tea.publication.TeaChecksumDocument;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongOutcome;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;
import reactor.core.publisher.Mono;

/**
 * SAFE-4 architecture 4.4 (SAFE-20): the TEA review state of SAFETY_CONTEXT ride-alongs on the publication rig of
 * {@link TeaPublicationIntegrationTestBase}, profile rawArtifacts NON_BOM. Every level is written by a real import:
 * the SAFETY_CONTEXT row is stored in ReARM with an ORIGINAL_FILE SHA-256 of its bytes, attached to the release, and
 * {@link ArtifactImportRegistry#dispatchAndRecord} runs on those bytes so the summary is saved as in production.
 * The spied {@link SharedArtifactService} answers each such row's download with its registered bytes; the spied
 * {@link SbomComponentService} answers each release's inventory; decisions go through
 * {@link SafetyContextService#accept} and {@link SafetyContextService#reject}. The release, branch, component and
 * scope targets are real rows. Every release also carries an external RELEASE_NOTES row, the non-safety artifact
 * every case checks is still published.
 */
abstract class TeaPublicationSafetyContextTestBase extends TeaPublicationIntegrationTestBase {

	static final String IEC = "IEC-62304";
	static final String OTHER_URL = "https://files.example/safe-20/notes.html";

	@MockitoSpyBean SharedArtifactService sharedArtifactSpy;
	@MockitoSpyBean SbomComponentService sbomComponentSpy;
	@MockitoSpyBean SafetyContextService safetyContextSpy;
	@Autowired ArtifactImportRegistry artifactImportRegistry;

	/** The uploader: one actor, so two uploads on one release are one lineage. */
	final WhoUpdated uploader = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
	final WhoUpdated reviewer = WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");

	/** What the spied download answers per artifact; absent, the real download runs. */
	final Map<UUID, Answer<Mono<ResponseEntity<byte[]>>>> downloads = new ConcurrentHashMap<>();

	/** A credential holding Finding Analysis write at every target (as SafetyContextImportTestBase.HOLDS_FAW). */
	static final ImportAuthority HOLDS_FAW = new ImportAuthority() {
		@Override
		public boolean holdsFindingAnalysisWrite(ImportTarget target) {
			return true;
		}

		@Override
		public ImportCredential credential() {
			return ImportCredential.NONE;
		}

		@Override
		public String describe() {
			return "TEST:HOLDS_FAW";
		}
	};

	@BeforeEach
	void safetyRig() throws Exception {
		doAnswer(inv -> {
			ArtifactData ad = inv.getArgument(0);
			Answer<Mono<ResponseEntity<byte[]>>> a = null == ad ? null : downloads.get(ad.getUuid());
			return null == a ? inv.callRealMethod() : a.answer(inv);
		}).when(sharedArtifactSpy).downloadArtifact(any(ArtifactData.class));
		saveOrgProfile(TeaRawArtifacts.NON_BOM, TeaProductComponents.PUBLISH_WITH_PRODUCT);
	}

	/** Moves the case to a fresh organization with the same TEA profile. */
	void freshOrg() throws Exception {
		org = testInitializer.obtainOrganization();
		saveOrgProfile(TeaRawArtifacts.NON_BOM, TeaProductComponents.PUBLISH_WITH_PRODUCT);
	}

	/** A purl unique to the case, so no level of another case can apply. */
	static String purl(String name, String version) {
		return "pkg:generic/safe20-" + UUID.randomUUID().toString().substring(0, 8) + "/" + name + "@" + version;
	}

	// ---------------------------------------------------------------- releases

	/** A release, its inventory (component uuid to purl) and its non-safety ride-along. */
	record Rel(World w, Map<UUID, String> inventory, UUID other) {
		UUID release() {
			return w.release();
		}

		/** The inventory component whose purl is {@code purl}. */
		UUID componentOf(String purl) {
			return inventory.entrySet().stream().filter(e -> purl.equals(e.getValue())).map(Map.Entry::getKey)
					.findFirst().orElseThrow();
		}
	}

	/** An ASSEMBLED release of a new component whose inventory holds {@code purls}, each a component of its own. */
	Rel rel(String... purls) throws Exception {
		return rel(false, inventoryOf(purls));
	}

	static Map<UUID, String> inventoryOf(String... purls) {
		Map<UUID, String> inv = new LinkedHashMap<>();
		for (String p : purls) inv.put(UUID.randomUUID(), p);
		return inv;
	}

	Rel rel(boolean reconcilePending, Map<UUID, String> inventory) throws Exception {
		World w = componentRelease(inventory.values().iterator().next());
		return withInventory(w, reconcilePending, inventory);
	}

	/** Another ASSEMBLED release of {@code of}'s component, on its branch, whose inventory holds {@code purls}. */
	Rel sibling(Rel of, String... purls) throws Exception {
		String version = "1.1." + Math.abs(UUID.randomUUID().hashCode() % 100000);
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(of.w().component())
				.branch(of.w().branch()).org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.DRAFT).version(version).build(), WU).getUuid();
		releasesByVersion.put(version, release);
		UUID bom = seedBom("safe-20-" + version + ".cdx.json");
		releaseService.addArtifact(bom, release, WU);
		mergedPurls.put(release, new ArrayList<>(List.of(purls[0])));
		ossReleaseService.updateReleaseLifecycle(release, ReleaseLifecycle.ASSEMBLED, WU);
		return withInventory(new World(of.w().component(), of.w().branch(), release, bom), false, inventoryOf(purls));
	}

	private Rel withInventory(World w, boolean reconcilePending, Map<UUID, String> inventory) throws Exception {
		doReturn(true).when(sbomComponentSpy).releaseHasSbomComponents(eq(w.release()), any());
		doReturn(new SbomComponentService.ReleaseComponentPurls(org.getUuid(), inventory, Map.of(), reconcilePending, 0))
				.when(sbomComponentSpy).resolveReleaseComponentPurls(w.release());
		UUID other = seedExternal(org, "notes-" + UUID.randomUUID().toString().substring(0, 8) + ".html", OTHER_URL,
				"ef".repeat(32));
		releaseService.addArtifact(other, w.release(), WU);
		return new Rel(w, inventory, other);
	}

	// ---------------------------------------------------------------- documents

	/** One asset: refId, component refId, purl, scheme (predefined name, or "custom:name"), level. */
	record Asset(String refId, String componentRef, String purl, String scheme, String level) {}

	/** A CycloneDX 2.0 safety document (the builder of SafetyContextImportTestBase.doc). */
	static byte[] doc(List<Asset> assets) {
		Map<String, String> components = new LinkedHashMap<>();
		for (Asset a : assets) if (a.componentRef() != null && a.purl() != null) components.put(a.componentRef(), a.purl());
		String comps = components.entrySet().stream().map(e -> """
			{"refId":"%s","type":"firmware","name":"%s","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}"""
			.formatted(e.getKey(), e.getKey(), e.getValue())).collect(Collectors.joining(","));
		String assetJson = assets.stream().map(a -> {
			String scheme = a.scheme().startsWith("custom:")
				? "{\"name\":\"" + a.scheme().substring(7) + "\",\"description\":\"d\"}"
				: "\"" + a.scheme() + "\"";
			String ref = a.componentRef() == null ? "" : ",\"componentRef\":\"" + a.componentRef() + "\"";
			return """
				{"refId":"%s","name":"%s"%s,"classification":{"safetyIntegrityLevels":[{"scheme":%s,"level":"%s"}]}}"""
				.formatted(a.refId(), a.refId(), ref, scheme, a.level());
		}).collect(Collectors.joining(","));
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:5d1c7a3e-2b4f-4c6a-9e8d-1f2a3b4c5d6e",
			 "version":1,"definitions":{"components":[%s]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[%s]}]}"""
			.formatted(comps, assetJson).getBytes(StandardCharsets.UTF_8);
	}

	/** One IEC 62304 asset {@code asset-1} for {@code purl} at {@code level}. */
	static byte[] level(String purl, String level) {
		return doc(List.of(new Asset("asset-1", "comp-1", purl, IEC, level)));
	}

	static String sha256(byte[] bytes) {
		return Utils.bytesToHexSha256(bytes);
	}

	// ---------------------------------------------------------------- artifacts and imports

	/**
	 * A SAFETY_CONTEXT row stored in ReARM (version 1, the download tags) whose ORIGINAL_FILE SHA-256 is that of
	 * {@code bytes}, attached to {@code r}; its download answers {@code bytes}.
	 */
	UUID stored(Rel r, byte[] bytes) throws Exception {
		UUID uuid = storeVersion(null, "1", List.of(new DigestRecord(DigestAlgorithm.SHA_256, sha256(bytes),
				DigestScope.ORIGINAL_FILE)));
		serve(uuid, bytes);
		releaseService.addArtifact(uuid, r.release(), WU);
		return uuid;
	}

	/** A new in-place version {@code version} of {@code artifact} with {@code bytes} (its digest and download). */
	void newVersion(UUID artifact, String version, byte[] bytes) throws Exception {
		storeVersion(artifact, version, List.of(new DigestRecord(DigestAlgorithm.SHA_256, sha256(bytes),
				DigestScope.ORIGINAL_FILE)));
		serve(artifact, bytes);
	}

	/** Stores (or re-stores in place, when {@code uuid} is set) a SAFETY_CONTEXT row with {@code digests}. */
	UUID storeVersion(UUID uuid, String version, List<DigestRecord> digests) throws Exception {
		String name = "safety-" + UUID.randomUUID().toString().substring(0, 8) + ".cdx.json";
		Artifact a = artifactService.persistArtifact(ArtifactDto.builder().uuid(null == uuid ? UUID.randomUUID() : uuid)
				.org(org.getUuid()).type(ArtifactType.SAFETY_CONTEXT).displayIdentifier(name).storedIn(StoredIn.REARM)
				.version(version).build(), WU);
		ArtifactData ad = ArtifactData.dataFromRecord(sharedArtifactService.getArtifact(a.getUuid()).orElseThrow());
		ad.setStoredIn(StoredIn.REARM);
		ad.setTags(new ArrayList<>(List.of(new TagRecord(CommonVariables.DOWNLOADABLE_ARTIFACT, "true", Removable.YES),
				new TagRecord(CommonVariables.TAG_FIELD, name, Removable.YES),
				new TagRecord(CommonVariables.MEDIA_TYPE_FIELD, "application/json", Removable.YES),
				new TagRecord(CommonVariables.FILE_NAME_FIELD, name, Removable.YES))));
		ad.setDigestRecords(new LinkedHashSet<>(digests));
		sharedArtifactService.saveArtifact(sharedArtifactService.getArtifact(a.getUuid()).orElseThrow(), ad, WU);
		return a.getUuid();
	}

	/** The spied download of {@code artifact} answers {@code bytes}. */
	void serve(UUID artifact, byte[] bytes) {
		downloads.put(artifact, inv -> Mono.just(ResponseEntity.ok(bytes)));
	}

	/** Stores {@code bytes} on {@code r} and imports them with {@code mode} at COMPONENT scope as the uploader. */
	UUID upload(Rel r, byte[] bytes, ImportMode mode) throws Exception {
		UUID a = stored(r, bytes);
		runImport(a, r, bytes, mode, AnalysisScope.COMPONENT);
		return a;
	}

	/** Runs the import of {@code artifact} on {@code r} with {@code bytes} and returns the saved summary. */
	ImportSummary runImport(UUID artifact, Rel r, byte[] bytes, ImportMode mode, AnalysisScope scope) throws Exception {
		ReleaseData rd = sharedReleaseService.getReleaseData(r.release()).orElseThrow();
		ArtifactDto dto = ArtifactDto.builder().type(ArtifactType.SAFETY_CONTEXT).importMode(mode).importScope(scope)
				.build();
		artifactImportRegistry.dispatchAndRecord(artifact, dto, rd, ImportOrigin.of(ArtifactBelongsTo.RELEASE, rd, null,
				Set.of()), bytes, HOLDS_FAW, uploader);
		return summaryOf(artifact);
	}

	ImportSummary summaryOf(UUID artifact) {
		ImportSummary s = artifactService.getArtifactData(artifact).orElseThrow().getImportSummary();
		assertNotNull(s, "no import summary saved on " + artifact);
		return s;
	}

	/** The proposals whose source artifact is {@code artifact}. */
	List<SafetyContextProposalData> proposalsOf(UUID artifact) {
		return safetyContextSpy.listProposalsForArtifact(org.getUuid(), artifact, 100, 0);
	}

	/** The one proposal of {@code artifact}. */
	SafetyContextProposalData proposalOf(UUID artifact) {
		List<SafetyContextProposalData> ps = proposalsOf(artifact);
		assertEquals(1, ps.size(), ps.toString());
		return ps.get(0);
	}

	/** Accepts the one PENDING proposal of {@code artifact} (with a chosen component when set). */
	void accept(UUID artifact, UUID component) throws Exception {
		safetyContextSpy.accept(proposalOf(artifact).getUuid(), component, "reviewed for SAFE-20", reviewer);
	}

	void reject(UUID artifact) throws Exception {
		safetyContextSpy.reject(proposalOf(artifact).getUuid(), "not this level", reviewer);
	}

	// ---------------------------------------------------------------- publish and asserts

	TeaPublishResult publish(Rel r) throws Exception {
		return publish(r.release(), TeaPublishMode.PUBLISH_OR_REPUBLISH);
	}

	static TeaRideAlongOutcome outcomeOf(TeaPublishResult res, UUID artifact) {
		List<TeaRideAlongOutcome> rows = res.artifacts().stream().filter(o -> artifact.equals(o.artifact())).toList();
		assertEquals(1, rows.size(), res.artifacts().toString());
		return rows.get(0);
	}

	static List<TeaPublishedEntry> entriesOf(TeaPublishResult res, UUID artifact) {
		assertNotNull(res.collection(), "no collection");
		return res.collection().getEntries().stream().filter(e -> artifact.equals(e.artifact())).toList();
	}

	/** {@code artifact} is skipped with {@code detail} and has no TEA entry; the other artifact is published. */
	static void assertSkipped(TeaPublishResult res, Rel r, UUID artifact, String detail) {
		TeaRideAlongOutcome o = outcomeOf(res, artifact);
		assertEquals(TeaRideAlongStatus.SKIPPED_SAFETY_NOT_ACCEPTED, o.status(), o.toString());
		assertEquals(detail, o.detail());
		assertTrue(entriesOf(res, artifact).isEmpty(), "a skipped document has a TEA entry");
		assertOtherPublished(res, r);
	}

	/**
	 * {@code artifact} is PUBLISHED and its TEA entry advertises exactly the ORIGINAL_FILE SHA-256 of
	 * {@code bytes}; the other artifact is published.
	 */
	static void assertPublished(TeaPublishResult res, Rel r, UUID artifact, byte[] bytes) {
		TeaRideAlongOutcome o = outcomeOf(res, artifact);
		assertEquals(TeaRideAlongStatus.PUBLISHED, o.status(), o.toString());
		assertNull(o.detail());
		List<TeaPublishedEntry> entries = entriesOf(res, artifact);
		assertEquals(1, entries.size(), "TEA entries of " + artifact);
		assertEquals(List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256, sha256(bytes))), entries.get(0).checksums());
		assertOtherPublished(res, r);
	}

	static void assertOtherPublished(TeaPublishResult res, Rel r) {
		assertEquals(TeaRideAlongStatus.PUBLISHED, outcomeOf(res, r.other()).status());
		assertFalse(entriesOf(res, r.other()).isEmpty(), "the release's other artifact has no TEA entry");
	}

	/** The detail of 3.10.2 step 8, spelled out here so the test pins the text. */
	static String notInEffect(int n, int m) {
		return n + " of " + m + " safety levels in the document are not in effect for this release; "
				+ "see its Safety Context tab";
	}

	static final String NO_SUMMARY = "no import summary";
	static final String IMPORT_ERRORS = "the import reported errors";
	static final String CONTENT_UNREADABLE = "the document content could not be read";
	static final String CHECKSUM_MISMATCH = "the published checksum does not match the document content";
	static final String NOT_READABLE = "the document is not readable";
	static final String NOT_IMPORTABLE = "the document has levels ReARM could not import";
	static final String READ_CAP = "the release has too many levels to verify";
}
