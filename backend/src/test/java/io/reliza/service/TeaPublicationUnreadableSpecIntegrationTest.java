/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.common.VcsType;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.TeaPublishRefusedException;
import io.reliza.exceptions.TeaPublishRefusedException.TeaPublishRefusal;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentKind;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.TeaPublicationData;
import io.reliza.model.TeaPublishedCollectionData;
import io.reliza.model.TeaPublishedCollectionData.TeaArtifactOrigin;
import io.reliza.model.TeaPublishedCollectionData.TeaPublishedEntry;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.SceDto;
import io.reliza.model.tea.TeaArtifactType;
import io.reliza.model.tea.TeaChecksumType;
import io.reliza.model.tea.publication.TeaChecksumDocument;
import io.reliza.service.TeaPublicationService.TeaActLane;
import io.reliza.service.TeaPublicationService.TeaAggregateLeftOut;
import io.reliza.service.TeaPublicationService.TeaAggregateLeftOutReason;
import io.reliza.service.TeaPublicationService.TeaChildOutcome;
import io.reliza.service.TeaPublicationService.TeaChildPublishResult;
import io.reliza.service.TeaPublicationService.TeaLeftOutRawFile;
import io.reliza.service.TeaPublicationService.TeaNoSbomPolicy;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.TeaPublicationService.TeaPublishOutcome;
import io.reliza.service.TeaPublicationService.TeaPublishRequest;
import io.reliza.service.TeaPublicationService.TeaPublishResult;
import io.reliza.service.TeaPublicationService.TeaRideAlongOutcome;
import io.reliza.service.TeaPublicationService.TeaRideAlongStatus;

/**
 * Task TPF-322 (design 3.5 to 3.7, 4.2; tests T-2817 to T-2825) against the test database: a BOM file of a spec
 * version the SBOM merge does not read (CycloneDX 2.0, temporary per design 3.12) is left out of every TEA aggregate,
 * a release whose only BOM files are left out answers as one without an SBOM, the raw-file rule is the one of 3.6, and
 * the preview's {@code aggregateLeftOut} says per file whether it rides along. In every test the mocked merge throws
 * when its id list holds the stored BOM id of a file the test expects to be left out (design 4.1), so a missing
 * filter fails the test rather than passing it.
 */
public class TeaPublicationUnreadableSpecIntegrationTest extends TeaPublicationIntegrationTestBase {

	private static final String LEFT_OUT_SUFFIX = "; left out because the merge does not read their spec version: ";

	@Autowired private JdbcTemplate jdbcTemplate;
	@Autowired private SourceCodeEntryService sourceCodeEntryService;
	@Autowired private VcsRepositoryService vcsRepositoryService;

	/** The stored BOM ids the merge must never be handed. */
	private final Set<UUID> leftOutBomIds = ConcurrentHashMap.newKeySet();

	@BeforeEach
	void mergeThrowsOnALeftOutFile() throws Exception {
		doAnswer(inv -> {
			List<UUID> ids = inv.getArgument(0);
			for (UUID id : ids) {
				if (leftOutBomIds.contains(id)) throw new RelizaException("the merge was handed a left-out file " + id);
			}
			return mergeAnswer.answer(inv);
		}).when(rebomService).mergeAndStoreBoms(anyList(), any(), any());
	}

	// ---------------------------------------------------------------- fixtures

	private TeaPublishResult publish(UUID release, TeaPublishMode mode, TeaNoSbomPolicy policy) throws Exception {
		return teaPublicationService.publish(new TeaPublishRequest(release, mode, null, WU, TeaActLane.INTERACTIVE,
				null, policy));
	}

	private static String name(String stem) {
		return stem + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

	/** A 1.6 SBOM of {@code o}: merged. */
	private UUID oneSix(Organization o) throws Exception {
		return seedBom(o, name("sbom") + ".cdx.json", SpecVersion.CYCLONEDX_1_6);
	}

	/** A CycloneDX 2.0 file of {@code o} that the test expects to be left out of every merge. */
	private UUID twoZero(Organization o, String displayIdentifier, boolean retained) throws Exception {
		UUID a = seedBom(o, displayIdentifier, SpecVersion.CYCLONEDX_2_0, retained);
		leftOutBomIds.add(storedBomId(a));
		return a;
	}

	private UUID twoZero(Organization o) throws Exception {
		return twoZero(o, name("document") + ".cdx.json", true);
	}

	private UUID storedBomId(UUID artifact) {
		return artifactService.getArtifactData(artifact).orElseThrow().getInternalBom().id();
	}

	private String displayOf(UUID artifact) {
		return artifactService.getArtifactData(artifact).orElseThrow().getDisplayIdentifier();
	}

	private UUID newComponent(Organization o, ComponentKind kind) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder().organization(o.getUuid())
				.name(name("tpf-322")).type(ComponentType.COMPONENT).kind(kind).versionSchema("semver")
				.featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
	}

	/**
	 * An ASSEMBLED release of {@code component} with {@code files} attached at release level, after a source code
	 * entry {@code sce} when one is given; the mocked merge answers {@code purl} for it when set.
	 */
	private UUID releaseOf(Organization o, UUID component, UUID sce, String purl, UUID... files) throws Exception {
		Branch branch = branchService.findBranchByName(component, "main", true, WU).get();
		String version = "1.0." + Math.abs(UUID.randomUUID().hashCode() % 100000);
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(component)
				.branch(branch.getUuid()).org(o.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.DRAFT).version(version).sourceCodeEntry(sce).build(), WU).getUuid();
		releasesByVersion.put(version, release);
		for (UUID f : files) releaseService.addArtifact(f, release, WU);
		if (null != purl) mergedPurls.put(release, List.of(purl));
		ossReleaseService.updateReleaseLifecycle(release, ReleaseLifecycle.ASSEMBLED, WU);
		return release;
	}

	private UUID releaseOf(Organization o, ComponentKind kind, String purl, UUID... files) throws Exception {
		return releaseOf(o, newComponent(o, kind), null, purl, files);
	}

	/** A source code entry of {@code o} whose artifacts are {@code files}, each of {@code component}. */
	private UUID sourceCodeEntry(Organization o, UUID component, UUID... files) throws Exception {
		UUID vcs = vcsRepositoryService.provisionVcsRepository(o.getUuid(),
				"github.com/example/" + name("tpf-322"), VcsType.GIT, WU);
		List<SCEArtifact> artifacts = Arrays.stream(files).map(f -> new SCEArtifact(f, component)).toList();
		Branch branch = branchService.findBranchByName(component, "main", true, WU).get();
		return sourceCodeEntryService.createSourceCodeEntry(SceDto.builder().branch(branch.getUuid()).vcs(vcs)
				.commit("3223223223223223223223223223223223223223").organizationUuid(o.getUuid())
				.artifacts(artifacts).build(), WU).getUuid();
	}

	private void appendForeignParent(UUID product, UUID foreignRelease) {
		// main refuses a foreign parent release at createRelease; the row is written as one stored before that check
		jdbcTemplate.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{parentReleases}', "
				+ "COALESCE(record_data->'parentReleases', '[]'::jsonb) || jsonb_build_array(jsonb_build_object("
				+ "'release', CAST(? AS text), 'deliverables', '[]'::jsonb))) WHERE uuid = CAST(? AS uuid)",
				foreignRelease.toString(), product.toString());
	}

	private static TeaChildPublishResult childOf(TeaPublishResult r, UUID release) {
		return r.children().stream().filter(c -> release.equals(c.release())).findFirst().orElseThrow();
	}

	private TeaPublishedCollectionData latest(UUID release) {
		TeaPublicationData head = teaPublicationService.getPublicationOfRelease(release).orElseThrow();
		return teaPublicationService.getLatestCollection(head.getUuid()).orElseThrow();
	}

	private List<TeaPublishedEntry> synthetic(UUID release) {
		return latest(release).getEntries().stream().filter(e -> TeaArtifactOrigin.SYNTHETIC == e.origin()).toList();
	}

	/** The artifacts of the release's latest collection published as raw files. */
	private Set<UUID> rawFiles(UUID release) {
		return latest(release).getEntries().stream().filter(e -> TeaArtifactOrigin.REAL == e.origin())
				.map(TeaPublishedEntry::artifact).collect(Collectors.toSet());
	}

	private static Map<UUID, TeaLeftOutRawFile> rawFileByArtifact(List<TeaAggregateLeftOut> rows) {
		Map<UUID, TeaLeftOutRawFile> m = new HashMap<>();
		rows.forEach(r -> m.put(r.artifact(), r.rawFile()));
		return m;
	}

	private static String sha256Of(String name) {
		return Utils.bytesToHexSha256(name.getBytes(StandardCharsets.UTF_8)).toLowerCase();
	}

	/** T-2818's product: S1 (a 1.6 SBOM) and D1 (a component of kind DOCUMENT holding one 2.0 file). */
	private record Docs(UUID s1, UUID s16, UUID d1Component, UUID d1, UUID d20, UUID product) {}

	private Docs productOfSoftwareAndDocument() throws Exception {
		UUID s16 = oneSix(org);
		UUID s1 = releaseOf(org, ComponentKind.GENERIC, "pkg:generic/s1@1.0.0", s16);
		UUID d20 = twoZero(org);
		UUID d1Component = newComponent(org, ComponentKind.DOCUMENT);
		UUID d1 = releaseOf(org, d1Component, null, null, d20);
		return new Docs(s1, s16, d1Component, d1, d20, product(List.of(s1, d1)));
	}

	// ---------------------------------------------------------------- T-2817

	@Test
	@DisplayName("T-2817")
	void aReleaseWithAOneSixSbomAndATwoZeroDocumentPublishesTheOneSixContent() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		UUID component = newComponent(org, ComponentKind.GENERIC);
		UUID s16 = oneSix(org);
		UUID d20 = twoZero(org);
		UUID release = releaseOf(org, component, null, "pkg:generic/one-six@1.0.0", s16, d20);

		List<TeaAggregateLeftOut> preview = teaPublicationService.aggregateLeftOut(release);

		assertEquals(1, preview.size(), preview.toString());
		TeaAggregateLeftOut row = preview.get(0);
		assertEquals(release, row.release());
		assertEquals(getComponentService.getComponentData(component).orElseThrow().getName(), row.componentName());
		assertEquals(stored(release).getVersion(), row.version());
		assertEquals(d20, row.artifact());
		assertEquals(displayOf(d20), row.displayIdentifier());
		assertEquals(SpecVersion.CYCLONEDX_2_0, row.specVersion());
		assertEquals(TeaAggregateLeftOutReason.SPEC_VERSION_NOT_MERGED, row.reason());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), row.profiles());
		assertEquals(TeaLeftOutRawFile.RAW_FILE, row.rawFile());
		assertEquals(List.of(), teaPublicationService.releasesWithoutSbom(release));

		TeaPublishResult r = publish(release, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(), r.withoutAggregate());
		assertEquals(List.of(storedBomId(s16)), mergeInputs.get(mergeInputs.size() - 1));
		assertEquals(1, synthetic(release).size(), latest(release).getEntries().toString());
		assertTrue(rawFiles(release).contains(d20), "the preview said RAW_FILE: " + rawFiles(release));
	}

	// ---------------------------------------------------------------- T-2818

	@Test
	@DisplayName("T-2818")
	void aProductPublishesTheSoftwareAggregateAndTheDocumentAmongTheRawFiles() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		Docs p = productOfSoftwareAndDocument();

		TeaPublishResult r = publish(p.product(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(), r.withoutAggregate());
		// The publication's own merges: an export's or a VEX's PLACEHOLDER merge of the product is not one (FDAW-34 3.15).
		List<MergeCall> productMerges = omitMergesOf(p.product());
		assertEquals(1, productMerges.size(), mergeCalls.toString());
		assertEquals(List.of(p.s1()), productMerges.get(0).ids().stream().map(mergeOfRelease::get).toList(),
				"the product's merge holds S1's merged id only");
		// T-3700 (TPF-351): every merge of the product, of either kind (the publication's own, a VEX's or an
		// export's), takes inputs of S1 only and none of the document release D1. No count of the calls.
		List<MergeCall> allProductMerges = mergesOf(p.product());
		assertFalse(allProductMerges.isEmpty(), mergeCalls.toString());
		for (MergeCall m : allProductMerges) {
			assertEquals(Set.of(p.s1()), m.ids().stream().map(mergeOfRelease::get).collect(Collectors.toSet()),
					"every merge of the product holds merged ids of S1 only: " + m);
		}
		assertEquals(1, synthetic(p.product()).size());

		TeaChildPublishResult s1 = childOf(r, p.s1());
		assertEquals(TeaChildOutcome.PUBLISHED, s1.outcome());
		assertEquals(List.of(), s1.withoutAggregate());
		assertEquals(1, synthetic(p.s1()).size(), latest(p.s1()).getEntries().toString());

		TeaChildPublishResult d1 = childOf(r, p.d1());
		assertEquals(TeaChildOutcome.PUBLISHED, d1.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), d1.withoutAggregate());
		List<TeaPublishedEntry> d1Entries = latest(p.d1()).getEntries();
		assertEquals(1, d1Entries.size(), d1Entries.toString());
		TeaPublishedEntry file = d1Entries.get(0);
		assertEquals(p.d20(), file.artifact());
		assertEquals(TeaArtifactOrigin.REAL, file.origin());
		assertEquals(TeaArtifactType.BOM, file.teaType());
		assertEquals(List.of(new TeaChecksumDocument(TeaChecksumType.SHA_256, sha256Of(displayOf(p.d20())))),
				file.checksums());
		assertTrue(r.children().stream().noneMatch(c -> TeaChildOutcome.REFUSED == c.outcome()), r.children().toString());
	}

	// ---------------------------------------------------------------- T-2819

	@Test
	@DisplayName("T-2819")
	void aReleaseWithOnlyTwoZeroFilesAnswersAsOneWithoutAnSbomUnderBothPolicies() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);

		// (i) the product of T-2818 under REFUSE
		Docs p = productOfSoftwareAndDocument();
		TeaPublishResult r = publish(p.product(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);
		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(r, p.s1()).outcome());
		TeaChildPublishResult d1 = childOf(r, p.d1());
		assertEquals(TeaChildOutcome.REFUSED, d1.outcome());
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, d1.refusal());
		assertTrue(d1.detail().startsWith("No SBOMs found: release"), d1.detail());
		assertTrue(d1.detail().endsWith(LEFT_OUT_SUFFIX + displayOf(p.d20()) + " (artifact " + p.d20()
				+ ", CYCLONEDX_2_0)"), d1.detail());

		// (ii) a release with only a 2.0 file, alone
		UUID d20 = twoZero(org);
		UUID d2 = releaseOf(org, ComponentKind.DOCUMENT, null, d20);
		TeaPublishRefusedException refused = assertThrows(TeaPublishRefusedException.class,
				() -> publish(d2, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE));
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, refused.reason());
		assertTrue(refused.getMessage().endsWith(LEFT_OUT_SUFFIX + displayOf(d20) + " (artifact " + d20
				+ ", CYCLONEDX_2_0)"), refused.getMessage());
		TeaPublishResult confirmed = publish(d2, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(TeaPublishOutcome.PUBLISHED, confirmed.outcome());
		assertEquals(List.of(SbomProfileData.DEFAULT_NAME), confirmed.withoutAggregate());

		// (iii) a release with no artifact gives the same outcomes as (ii)
		UUID bare = releaseOf(org, ComponentKind.GENERIC, null);
		TeaPublishRefusedException bareRefused = assertThrows(TeaPublishRefusedException.class,
				() -> publish(bare, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE));
		assertEquals(refused.reason(), bareRefused.reason());
		assertTrue(bareRefused.getMessage().startsWith("No SBOMs found: release"), bareRefused.getMessage());
		assertFalse(bareRefused.getMessage().contains(LEFT_OUT_SUFFIX), bareRefused.getMessage());
		TeaPublishResult bareConfirmed = publish(bare, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(confirmed.outcome(), bareConfirmed.outcome());
		assertEquals(confirmed.withoutAggregate(), bareConfirmed.withoutAggregate());
	}

	// ---------------------------------------------------------------- T-2820

	private record Mixed(UUID release, UUID s16, UUID d20, UUID notes) {}

	/** T-2820's release: a 1.6 SBOM, a 2.0 file and a RELEASE_NOTES file, all release-level. */
	private Mixed mixedRelease() throws Exception {
		UUID s16 = oneSix(org);
		UUID d20 = twoZero(org);
		String notesName = name("notes") + ".html";
		UUID notes = seedExternal(org, notesName, "https://files.example/notes/" + notesName, "ab".repeat(32));
		UUID release = releaseOf(org, ComponentKind.GENERIC, "pkg:generic/mixed@1.0.0", s16, d20, notes);
		return new Mixed(release, s16, d20, notes);
	}

	@Test
	@DisplayName("T-2820")
	void theRawFileRuleUnderEachSetting() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		Mixed m = mixedRelease();

		publish(m.release(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);
		assertEquals(1, synthetic(m.release()).size());
		assertEquals(Set.of(), rawFiles(m.release()), "NONE: the aggregate only");

		saveOrgProfile(TeaRawArtifacts.NON_BOM, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		publish(m.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE);
		assertEquals(1, synthetic(m.release()).size());
		assertEquals(Set.of(m.notes()), rawFiles(m.release()), "NON_BOM: the aggregate and the notes, no BOM file");

		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		publish(m.release(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.REFUSE);
		assertEquals(1, synthetic(m.release()).size());
		assertEquals(Set.of(m.s16(), m.d20(), m.notes()), rawFiles(m.release()),
				"ALL: the aggregate, the notes and both BOM files");
		for (List<UUID> in : mergeInputs) assertEquals(List.of(storedBomId(m.s16())), in);
	}

	// ---------------------------------------------------------------- T-2821

	@Test
	@DisplayName("T-2821")
	void thePreviewSaysWhetherTheFileIsPublished() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		Mixed m = mixedRelease();
		Map<TeaRawArtifacts, TeaLeftOutRawFile> expected = new LinkedHashMap<>();
		expected.put(TeaRawArtifacts.NONE, TeaLeftOutRawFile.NOT_PUBLISHED);
		expected.put(TeaRawArtifacts.NON_BOM, TeaLeftOutRawFile.NOT_PUBLISHED);
		expected.put(TeaRawArtifacts.ALL, TeaLeftOutRawFile.RAW_FILE);
		TeaPublishMode mode = TeaPublishMode.PUBLISH;
		for (Map.Entry<TeaRawArtifacts, TeaLeftOutRawFile> e : expected.entrySet()) {
			saveOrgProfile(e.getKey(), TeaProductComponents.PUBLISH_WITH_PRODUCT);

			List<TeaAggregateLeftOut> preview = teaPublicationService.aggregateLeftOut(m.release());
			assertEquals(1, preview.size(), e.getKey() + " " + preview);
			assertEquals(m.d20(), preview.get(0).artifact());
			assertEquals(e.getValue(), preview.get(0).rawFile(), e.getKey().name());

			publish(m.release(), mode, TeaNoSbomPolicy.REFUSE);
			mode = TeaPublishMode.REPUBLISH;
			assertEquals(TeaLeftOutRawFile.RAW_FILE == e.getValue(), rawFiles(m.release()).contains(m.d20()),
					e.getKey() + ": the act agrees with the preview " + rawFiles(m.release()));
		}
	}

	// ---------------------------------------------------------------- T-2822

	@Test
	@DisplayName("T-2822")
	void aCascadeChildUsesTheNarrowerSetting() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		Docs p = productOfSoftwareAndDocument();

		// the control: nothing narrows, so the same fixture delivers the file
		saveComponentProfile(p.d1Component(), TeaPublishing.ENABLED, TeaVisibility.PRIVATE, TeaRawArtifacts.ALL);
		assertEquals(Map.of(p.d20(), TeaLeftOutRawFile.RAW_FILE),
				rawFileByArtifact(teaPublicationService.aggregateLeftOut(p.product())));
		TeaPublishResult first = publish(p.product(), TeaPublishMode.PUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
		assertEquals(TeaChildOutcome.PUBLISHED, childOf(first, p.d1()).outcome());
		assertEquals(Set.of(p.d20()), rawFiles(p.d1()));

		// NON_BOM drops the file, a new version; NONE then publishes the same content, so D1 is unchanged
		Map<TeaRawArtifacts, TeaChildOutcome> narrowed = new LinkedHashMap<>();
		narrowed.put(TeaRawArtifacts.NON_BOM, TeaChildOutcome.REPUBLISHED);
		narrowed.put(TeaRawArtifacts.NONE, TeaChildOutcome.UNCHANGED);
		for (Map.Entry<TeaRawArtifacts, TeaChildOutcome> e : narrowed.entrySet()) {
			TeaRawArtifacts narrower = e.getKey();
			saveComponentProfile(p.d1Component(), TeaPublishing.ENABLED, TeaVisibility.PRIVATE, narrower);
			assertEquals(Map.of(p.d20(), TeaLeftOutRawFile.NOT_PUBLISHED),
					rawFileByArtifact(teaPublicationService.aggregateLeftOut(p.product())), narrower.name());
			TeaPublishResult r = publish(p.product(), TeaPublishMode.REPUBLISH, TeaNoSbomPolicy.PUBLISH_WITHOUT_AGGREGATE);
			assertEquals(e.getValue(), childOf(r, p.d1()).outcome(), narrower.name());
			assertEquals(Set.of(), rawFiles(p.d1()), narrower + ": D1 is published without the file");
		}
	}

	// ---------------------------------------------------------------- T-2823

	@Test
	@DisplayName("T-2823")
	void aFileThatCannotBeARawFileIsSaidNotPublished() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		UUID component = newComponent(org, ComponentKind.GENERIC);
		UUID s16 = oneSix(org);
		UUID noRawBytes = twoZero(org, name("document") + ".cdx.json", false);
		UUID onSce = twoZero(org);
		UUID sce = sourceCodeEntry(org, component, onSce);
		UUID release = releaseOf(org, component, sce, "pkg:generic/raw-rule@1.0.0", s16, noRawBytes);

		List<TeaAggregateLeftOut> preview = teaPublicationService.aggregateLeftOut(release);
		assertEquals(Map.of(noRawBytes, TeaLeftOutRawFile.NOT_PUBLISHED, onSce, TeaLeftOutRawFile.NOT_PUBLISHED),
				rawFileByArtifact(preview));

		TeaPublishResult r = publish(release, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE);

		assertEquals(TeaPublishOutcome.PUBLISHED, r.outcome());
		assertEquals(List.of(storedBomId(s16)), mergeInputs.get(mergeInputs.size() - 1));
		Map<UUID, TeaRideAlongStatus> rows = r.artifacts().stream()
				.collect(Collectors.toMap(TeaRideAlongOutcome::artifact, TeaRideAlongOutcome::status));
		assertEquals(TeaRideAlongStatus.SKIPPED_NO_RAW_BYTES, rows.get(noRawBytes), rows.toString());
		assertFalse(rows.containsKey(onSce), "a file of the source code entry is never a raw file: " + rows);
		assertEquals(Set.of(s16), rawFiles(release));
		assertEquals(1, synthetic(release).size());
	}

	// ---------------------------------------------------------------- T-2824

	@Test
	@DisplayName("T-2824")
	void aReleaseTheActDoesNotPublishIsSaidSo() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PRODUCT_ONLY);
		Docs p = productOfSoftwareAndDocument();

		List<TeaAggregateLeftOut> preview = teaPublicationService.aggregateLeftOut(p.product());

		assertEquals(1, preview.size(), preview.toString());
		assertEquals(p.d1(), preview.get(0).release());
		assertEquals(p.d20(), preview.get(0).artifact());
		assertEquals(TeaLeftOutRawFile.RELEASE_NOT_IN_THIS_PUBLISH, preview.get(0).rawFile());
	}

	// ---------------------------------------------------------------- T-2825

	@Test
	@DisplayName("T-2825")
	void aReleaseOfAnotherOrganizationIsNeverNamed() throws Exception {
		saveOrgProfile(TeaRawArtifacts.ALL, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		Organization other = testInitializer.obtainOrganization();
		String marker = "marker-" + UUID.randomUUID();
		UUID foreignFile = twoZero(other, marker + ".cdx.json", true);
		UUID foreign = releaseOf(other, ComponentKind.DOCUMENT, null, foreignFile);
		UUID ownFile = twoZero(org);
		UUID own = releaseOf(org, ComponentKind.DOCUMENT, null, ownFile);
		UUID product = product(List.of(own));
		appendForeignParent(product, foreign);
		assertTrue(stored(product).getParentReleases().stream().anyMatch(pr -> foreign.equals(pr.getRelease())),
				"the foreign release is pinned");

		List<TeaAggregateLeftOut> preview = teaPublicationService.aggregateLeftOut(product);
		assertEquals(List.of(ownFile), preview.stream().map(TeaAggregateLeftOut::artifact).toList(),
				"the same-organization child's file is named, the foreign one is not");
		assertTrue(preview.stream().noneMatch(row -> null != row.displayIdentifier()
				&& row.displayIdentifier().contains(marker)), preview.toString());

		TeaPublishRefusedException e = assertThrows(TeaPublishRefusedException.class,
				() -> publish(product, TeaPublishMode.PUBLISH, TeaNoSbomPolicy.REFUSE));
		assertEquals(TeaPublishRefusal.NO_SBOM_ARTIFACTS, e.reason());
		String message = e.getMessage();
		assertNotNull(message);
		assertTrue(message.contains(LEFT_OUT_SUFFIX), message);
		assertTrue(message.contains(displayOf(ownFile) + " (artifact " + ownFile + ", CYCLONEDX_2_0)"), message);
		assertFalse(message.contains(marker), "the foreign display identifier is never named");
		assertFalse(message.contains(foreignFile.toString()), "the foreign artifact is never named");
	}
}
