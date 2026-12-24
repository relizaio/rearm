/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.CdxType;
import io.reliza.common.VcsType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.Link;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.DeliverableDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseDto.ReleaseDtoBuilder;
import io.reliza.model.dto.SceDto;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared rig of the SAFE-3 inventory reconcile request tests (REQ-319 to REQ-321, q9-q12, q14):
 * real services and database, the asynchronous merged-SBOM routine stubbed out so that only a
 * request made in the writer's own transaction can set the marker, and helpers that build an
 * organization's components, releases, deliverables, source code entries and BOM artifacts with
 * every marker dropped once the fixture is built. All subclasses declare the same spy beans, so
 * they share one Spring context.
 */
@SpringBootTest(classes = {App.class})
abstract class InventoryReconcileRequestTestBase {

	protected static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final String MARKER_SQL =
			"select flow_control->>'sbomReconcileRequestedAt' from rearm.releases where uuid = ?";

	// The same six spies, under the same names, as ImportAuthorityTestBase, InventoryReconcileRequestTestBase,
	// ReleaseTriggerVdr{ArtifactAppend,Disclosure,SnapshotIdentity}Test and BranchBulkArchive{Service,Gaps}Test, so
	// that these classes share one Spring context: its cache key holds every bean override, field name included. An
	// unstubbed spy runs the real bean.
	@MockitoSpyBean protected UserService userService;
	@MockitoSpyBean protected ArtifactService artifactService;
	@MockitoSpyBean protected ReleaseService releaseService;
	@MockitoSpyBean protected FederatedTrustRuleService federatedTrustRuleService;
	@Autowired protected TestInitializer testInitializer;
	@Autowired protected ComponentService componentService;
	@MockitoSpyBean protected BranchService branchService;
	@Autowired protected VcsRepositoryService vcsRepositoryService;
	@Autowired protected SourceCodeEntryService sourceCodeEntryService;
	@Autowired protected GetSourceCodeEntryService getSourceCodeEntryService;
	@Autowired protected DeliverableService deliverableService;
	@Autowired protected GetDeliverableService getDeliverableService;
	@Autowired protected OssReleaseService ossReleaseService;
	@Autowired protected SharedReleaseService sharedReleaseService;
	@Autowired protected SharedArtifactService sharedArtifactService;
	@Autowired protected VariantService variantService;
	@Autowired protected ReleaseRepository releaseRepository;
	@Autowired protected JdbcTemplate jdbcTemplate;
	@Autowired protected PlatformTransactionManager transactionManager;
	/** FDAW-380: the pool of the after-commit auto-integrate hop; classes sharing this context queue hops on it. */
	@Autowired protected @Qualifier("autoIntegrateExecutor") TaskExecutor autoIntegratePool;

	@BeforeEach
	void routineOff() {
		// FDAW-380: an ImportAuthority or ReleaseTriggerVdr class sharing this context may leave a hop in the releaseService spy
		AutoIntegrateQuiescence.await(autoIntegratePool, Duration.ofSeconds(60), "the previous class in this context");
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		doNothing().when(releaseService).reconcileMergedSbomRoutine(any(), any());
	}

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	// ----- markers -----

	protected String marker(UUID release) {
		return jdbcTemplate.queryForObject(MARKER_SQL, String.class, release);
	}

	protected void assertMarked(UUID release, String why) {
		assertNotNull(marker(release), why);
	}

	protected void assertNotMarked(UUID release, String why) {
		assertNull(marker(release), why);
	}

	/** Drops every marker of the releases (slice Q's dropSbomReconcileMarker) and checks they read clear. */
	protected void clearMarkers(UUID... releases) {
		for (UUID r : releases) {
			releaseRepository.dropSbomReconcileMarker(r);
			assertNull(marker(r), "fixture: marker of " + r + " reads clear before the step");
		}
	}

	// ----- fixtures -----

	protected UUID org() {
		return testInitializer.obtainOrganization().getUuid();
	}

	protected record Comp(UUID org, UUID component, UUID branch) {}

	protected Comp component(UUID org, ComponentType type) throws RelizaException {
		UUID component = componentService.createComponent("safe3v_" + UUID.randomUUID(), org, type, "semver",
				"Branch.Micro", null, WU).getUuid();
		UUID branch = branchService.getBaseBranchOfComponent(component).orElseThrow().getUuid();
		return new Comp(org, component, branch);
	}

	/** A component whose base branch links a fresh VCS repository at {@code uri}, for entries made by commit. */
	protected Comp componentWithVcs(UUID org, String uri) throws RelizaException {
		UUID vcs = vcsRepositoryService.createVcsRepository("safe3v-" + UUID.randomUUID(), org, uri, VcsType.GIT, WU)
				.getUuid();
		UUID component = componentService.createComponent("safe3v_" + UUID.randomUUID(), org,
				ComponentType.COMPONENT, "semver", "Branch.Micro", vcs, WU).getUuid();
		UUID branch = branchService.getBaseBranchOfComponent(component).orElseThrow().getUuid();
		return new Comp(org, component, branch);
	}

	/**
	 * The build path's entry write (populateSourceCodeEntryByVcsAndCommit): creates the entry for the
	 * commit, or merges {@code artifacts} into the one that exists. Returns the entry.
	 */
	protected UUID populate(Comp c, String uri, String commit, List<SCEArtifact> artifacts) throws RelizaException {
		SceDto dto = SceDto.builder().branch(c.branch()).organizationUuid(c.org()).commit(commit)
				.vcsBranch("main").uri(uri).type(VcsType.GIT).artifacts(new ArrayList<>(artifacts)).build();
		return sourceCodeEntryService.populateSourceCodeEntryByVcsAndCommit(dto, true, WU).orElseThrow().getUuid();
	}

	/** A DRAFT release of c built by {@code extra}; its marker is not dropped here. */
	protected UUID newRelease(Comp c, Consumer<ReleaseDtoBuilder> extra) throws RelizaException {
		ReleaseDtoBuilder b = ReleaseDto.builder().component(c.component()).org(c.org()).branch(c.branch())
				.version("1." + Math.abs(UUID.randomUUID().getMostSignificantBits() % 100000) + ".0")
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT);
		extra.accept(b);
		return ossReleaseService.createRelease(b.build(), WU).getUuid();
	}

	/** A DRAFT release of c built by {@code extra}, with its marker dropped. */
	protected UUID release(Comp c, Consumer<ReleaseDtoBuilder> extra) throws RelizaException {
		UUID r = newRelease(c, extra);
		clearMarkers(r);
		return r;
	}

	protected UUID release(Comp c) throws RelizaException {
		return release(c, b -> {});
	}

	protected UUID deliverable(Comp c) throws RelizaException {
		return deliverableService.createDeliverable(DeliverableDto.builder()
				.displayIdentifier("safe3v-deliverable-" + UUID.randomUUID()).branch(c.branch())
				.type(CdxType.FILE).build(), WU).getUuid();
	}

	protected void addOutbound(UUID release, UUID deliverable) {
		variantService.addOutboundDeliverables(List.of(deliverable),
				variantService.getBaseVariantForRelease(release).getUuid(), WU);
	}

	protected UUID sce(Comp c) throws RelizaException {
		UUID vcs = vcsRepositoryService.provisionVcsRepository(c.org(),
				"github.com/example/safe3v-" + UUID.randomUUID(), VcsType.GIT, WU);
		return sourceCodeEntryService.createSourceCodeEntry(SceDto.builder()
				.branch(c.branch()).vcs(vcs).organizationUuid(c.org()).commit(randomCommit()).build(), WU).getUuid();
	}

	protected static String randomCommit() {
		return UUID.randomUUID().toString().replace("-", "") + "33333333";
	}

	/** An externally stored artifact of a non-BOM type: the createArtifact path, no store needed. */
	protected UUID otherArtifact(UUID org) throws RelizaException {
		Link link = new Link();
		link.setUri("https://example.com/safe3v/" + UUID.randomUUID());
		return artifactService.createArtifact(ArtifactDto.builder().org(org).type(ArtifactType.OTHER)
				.displayIdentifier("safe3v-other-" + UUID.randomUUID()).storedIn(StoredIn.EXTERNALLY)
				.downloadLinks(List.of(link)).build(), WU).getUuid();
	}

	/** A fresh REARM digest value. */
	protected static String newDigest() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}

	/**
	 * The dto an upload of a BOM hands persistArtifact once the store answered: type BOM, an
	 * internalBom that is not SYNTHETIC and a REARM digest record.
	 */
	protected static ArtifactDto bomDto(UUID org, UUID uuid, String rearmDigest) {
		ArtifactDto dto = ArtifactDto.builder().org(org).type(ArtifactType.BOM)
				.displayIdentifier("safe3v-bom-" + UUID.randomUUID()).storedIn(StoredIn.REARM).build();
		dto.setUuid(uuid);
		dressAsStoredBom(dto, rearmDigest);
		return dto;
	}

	/** Sets on dto what the store sets on an uploaded BOM: an internalBom and a REARM digest record. */
	protected static void dressAsStoredBom(ArtifactDto dto, String rearmDigest) {
		dto.setStoredIn(StoredIn.REARM);
		dto.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		dto.setDigestRecords(Set.of(new DigestRecord(DigestAlgorithm.SHA_256, rearmDigest, DigestScope.REARM)));
	}

	/** The spied bean itself, whose package-private persistArtifact the tests call. */
	protected ArtifactService artifactTarget() {
		return AopTestUtils.getUltimateTargetObject(artifactService);
	}

	/** A stored BOM artifact (written through the real persistArtifact) with the given REARM digest. */
	protected UUID bomArtifact(UUID org, String rearmDigest) {
		return inTx(() -> artifactTarget().persistArtifact(bomDto(org, null, rearmDigest), WU).getUuid());
	}

	protected interface TxBody<T> {
		T run() throws Exception;
	}

	protected <T> T inTx(TxBody<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			try {
				return body.run();
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}
}
