/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CdxType;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.common.VcsType;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomUpdateNotPermittedException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.DeliverableDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.SceDto;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ArtifactService;
import io.reliza.service.DeliverableService;
import io.reliza.service.GetSourceCodeEntryService;
import io.reliza.service.ImportAuthority;
import io.reliza.service.ImportAuthorityService;
import io.reliza.service.ImportTarget;
import io.reliza.service.SafetyContextService;
import io.reliza.service.SbomComponentService;
import io.reliza.service.SbomComponentService.ReleaseComponentPurls;
import io.reliza.service.SourceCodeEntryService;
import io.reliza.service.VariantService;
import io.reliza.service.VcsRepositoryService;

/**
 * SAFE-3 REQ-301, REQ-319 (q5, q8): in an addArtifactProgrammatic call that attaches a BOM in any
 * part, the SAFETY_CONTEXT imports run after the last part, once every part has committed its
 * attach and the release's reconcile marker, so their levels wait (SBOM_PENDING) instead of
 * matching the previous inventory; without a BOM they still import inside their part.
 *
 * <p>The real {@code addArtifactProg} runs as a component key (as
 * {@code UploadSupplierNameWiringIntegrationTest} does). The upload stops at
 * {@link ArtifactService#uploadArtifact}, which records an artifact row of the input's type. The
 * inventory is the real {@code resolveReleaseComponentPurls} with its components replaced by the
 * pump, so the real committed marker decides {@code reconcilePending}. The merged-SBOM routine does
 * nothing, so only the parts' own requests can set the marker. The key's import authority is the
 * real one (credential and all) except that it holds Finding Analysis write everywhere, so a level
 * that matched would auto-accept and a waiting one visibly does not. Each case uses a fresh release
 * whose marker is cleared before the call.
 */
class ProgrammaticSafetyUploadTimingIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final AtomicInteger VERSION = new AtomicInteger(300);
	private static final String COMMIT = "b94a8fe5ccb19ba61c4c0873d391e987982fbbd3";
	private static final String SBOM = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":[]}";
	private static final String PUMP = "pkg:generic/acme/pump@1.0.0";
	private static final String TLS = "pkg:generic/acme/tls@1.0.0";
	/** A SELF pump level the inventory has and a TLS level it lacks. */
	private static final String SAFETY_DOC = """
		{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:7e2c1a3e-2b4f-4c6a-9e8d-1f2a3b4c5d70",
		 "version":1,"definitions":{"components":[
		  {"refId":"comp-pump","type":"firmware","name":"comp-pump","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]},
		  {"refId":"comp-tls","type":"firmware","name":"comp-tls","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
		 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[
		  {"refId":"asset-pump","name":"asset-pump","componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[{"scheme":"IEC-62304","level":"C"}]}},
		  {"refId":"asset-tls","name":"asset-tls","componentRef":"comp-tls","classification":{"safetyIntegrityLevels":[{"scheme":"IEC-62304","level":"B"}]}}]}]}"""
		.formatted(PUMP, TLS);

	@MockitoSpyBean private ArtifactService uploads;
	@MockitoSpyBean private SbomComponentService sbomComponentService;
	@MockitoSpyBean private ImportAuthorityService importAuthorityService;
	@Autowired private ReleaseDatafetcher releaseDatafetcher;
	@Autowired private DeliverableService deliverableService;
	@Autowired private GetSourceCodeEntryService getSourceCodeEntryService;
	@Autowired private SourceCodeEntryService sourceCodeEntryService;
	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private VariantService variantService;
	@Autowired private ApiKeyService apiKeyService;
	@Autowired private SafetyContextService safetyContextService;
	@Autowired private ApplicationContext applicationContext;

	private Organization org;
	private final UUID pumpComponent = UUID.randomUUID();
	/** (f): the upload stub refuses the SCE part's artifacts. */
	private boolean refuseSce;

	@BeforeEach
	void stubs() throws Exception {
		org = testInitializer.obtainOrganization();
		doAnswer(inv -> {
			ArtifactDto dto = inv.getArgument(0);
			RebomOptions options = inv.getArgument(2);
			if (ArtifactBelongsTo.SCE == options.belongsTo() && refuseSce) {
				throw new SbomUpdateNotPermittedException("refused for the test", "urn:uuid:test", 1);
			}
			return artifact(dto.getOrg(), dto.getType(), BomFormat.CYCLONEDX, ArtifactType.BOM == dto.getType());
		}).when(uploads).uploadArtifact(any(), any(), any(), any(), any());
		doReturn(true).when(sbomComponentService).releaseHasSbomComponents(any(), any());
		doAnswer(inv -> {
			ReleaseComponentPurls real = (ReleaseComponentPurls) inv.callRealMethod();
			return new ReleaseComponentPurls(real.org(), Map.of(pumpComponent, PUMP), real.latestByComponent(),
				real.reconcilePending(), 0);
		}).when(sbomComponentService).resolveReleaseComponentPurls(any());
		doNothing().when(releaseService).reconcileMergedSbomRoutine(any(), any());
		doAnswer(inv -> withFindingAnalysisWrite((ImportAuthority) inv.callRealMethod()))
			.when(importAuthorityService).forKey(any(), any());
		refuseSce = false;
	}

	private static ImportAuthority withFindingAnalysisWrite(ImportAuthority real) {
		return new ImportAuthority() {
			@Override
			public boolean holdsFindingAnalysisWrite(ImportTarget target) {
				return true;
			}

			@Override
			public ImportCredential credential() {
				return real.credential();
			}

			@Override
			public String describe() {
				return real.describe();
			}
		};
	}

	// ---- fixture -------------------------------------------------------------------------------

	/** A release of a new component built from an SCE, its base variant shipping a deliverable; marker cleared. */
	private record Shipped(Component component, UUID release, UUID deliverable, UUID sce) {}

	private Shipped shipped() throws RelizaException {
		Component c = componentService.createComponent("safe3-q5-" + UUID.randomUUID(), org.getUuid(),
			ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
		UUID vcs = vcsRepositoryService.provisionVcsRepository(org.getUuid(),
			"github.com/example/safe3-q5-" + UUID.randomUUID(), VcsType.GIT, WU);
		UUID sce = sourceCodeEntryService.createSourceCodeEntry(SceDto.builder().branch(branch.getUuid()).vcs(vcs)
			.commit(COMMIT).organizationUuid(org.getUuid()).build(), WU).getUuid();
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).org(org.getUuid())
			.branch(branch.getUuid()).version("33.5." + VERSION.incrementAndGet())
			.sourceCodeEntry(sce).status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT).build(), WU)
			.getUuid();
		UUID deliverable = deliverableService.createDeliverable(DeliverableDto.builder()
			.displayIdentifier("safe3-q5-" + UUID.randomUUID()).branch(branch.getUuid())
			.type(CdxType.CONTAINER).build(), WU).getUuid();
		variantService.addOutboundDeliverables(List.of(deliverable),
			variantService.getBaseVariantForRelease(release).getUuid(), WU);
		jdbcTemplate.update("UPDATE rearm.releases SET flow_control = flow_control - 'sbomReconcileRequestedAt'"
			+ " - 'sbomReconcilePassStartedAt' - 'sbomReconcileRequestedAgain' WHERE uuid = ?", release);
		assertNull(marker(release), "each case starts on a release whose marker is clear");
		return new Shipped(c, release, deliverable, sce);
	}

	private String marker(UUID release) {
		return jdbcTemplate.queryForObject("SELECT flow_control->>'sbomReconcileRequestedAt' FROM rearm.releases"
			+ " WHERE uuid = ?", String.class, release);
	}

	private static Map<String, Object> bom() {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", ArtifactType.BOM.name());
		a.put("bomFormat", BomFormat.CYCLONEDX.name());
		a.put("displayIdentifier", "safe3-q5-sbom-" + UUID.randomUUID());
		a.put("file", new MockMultipartFile("file", "bom.json", "application/json", SBOM.getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	private static Map<String, Object> safety() {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", ArtifactType.SAFETY_CONTEXT.name());
		a.put("displayIdentifier", "safe3-q5-safety-" + UUID.randomUUID());
		a.put("file", new MockMultipartFile("file", "safety.json", "application/json",
			SAFETY_DOC.getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	@SafeVarargs
	private static List<Map<String, Object>> list(Map<String, Object>... artifacts) {
		return new ArrayList<>(List.of(artifacts));
	}

	private static List<Map<String, Object>> targeted(String field, UUID target, List<Map<String, Object>> artifacts) {
		Map<String, Object> entry = new HashMap<>();
		entry.put(field, target.toString());
		entry.put("artifacts", artifacts);
		return new ArrayList<>(List.of(entry));
	}

	/** One addArtifactProgrammatic call as a component key of {@code s}'s component; null parts are left out. */
	private void call(Shipped s, List<Map<String, Object>> release, List<Map<String, Object>> deliverable,
			List<Map<String, Object>> sce) throws Exception {
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.RELEASE_FIELD, s.release().toString());
		if (release != null) input.put("releaseArtifacts", release);
		if (deliverable != null) input.put("deliverableArtifacts", targeted("deliverable", s.deliverable(), deliverable));
		if (sce != null) input.put("sceArtifacts", targeted("sce", s.sce(), sce));
		releaseDatafetcher.addArtifactProg(asComponentKey(s.component(), input));
	}

	private DgsDataFetchingEnvironment asComponentKey(Component c, Map<String, Object> input) throws RelizaException {
		ApiKey key = apiKeyService.createObjectApiKey(c.getUuid(), ApiTypeEnum.COMPONENT, org.getUuid(), null,
			"safe3 q5 component key", WU);
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
			AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.33"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put("artifactInput", input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
			.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	private List<SafetyContextProposalData> rows(Shipped s) {
		return safetyContextService.listProposalsForRelease(org.getUuid(), s.release(), 100, 0);
	}

	private long activeRecords(Shipped s) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM rearm.safety_context_records WHERE"
			+ " record_data->>'releaseUuid' = ? AND record_data->>'status' = 'ACTIVE'", Long.class, s.release().toString());
	}

	private ImportSummary summaryOf(UUID artifact) {
		return artifactService.getArtifactData(artifact).orElseThrow().getVexImportSummary();
	}

	/** (a)-(d), (f): every stored row waits, nothing auto-accepted, and the summary says so. */
	private void assertEveryLevelWaits(Shipped s) {
		List<SafetyContextProposalData> rows = rows(s);
		assertEquals(2, rows.size(), "the pump and the TLS level");
		for (SafetyContextProposalData p : rows) {
			assertEquals(ProposalStatus.PENDING, p.getStatus());
			assertEquals(MatchStatus.SBOM_PENDING, p.getMatchStatus(), "not matched against the previous inventory");
			assertNull(p.getSbomComponentUuid());
			assertEquals("Waiting for the release's SBOM to finish processing", p.getStatusReason());
		}
		assertEquals(0, activeRecords(s), "no level took effect against the previous inventory");
		ImportSummary summary = summaryOf(rows.get(0).getSourceArtifact());
		assertNotNull(summary, "the deferred import saved its summary");
		assertEquals(2, summary.getStatementsAwaitingReconcile());
		assertEquals(0, summary.getStatementsUnmatched());
		assertEquals(2, summary.getProposalsCreated());
		assertTrue(summary.getErrorMessages().contains("2 levels are waiting for the release's SBOM to finish processing; "
			+ "they are re-checked automatically when it completes"), String.valueOf(summary.getErrorMessages()));
	}

	@Test
	void safetyInTheReleasePartAndBomInTheDeliverablePartWaits() throws Exception {
		Shipped s = shipped();
		call(s, list(safety()), list(bom()), null);
		assertEveryLevelWaits(s);
	}

	@Test
	void safetyInTheReleasePartAndBomInTheScePartWaits() throws Exception {
		Shipped s = shipped();
		call(s, list(safety()), null, list(bom()));
		assertEveryLevelWaits(s);
	}

	@Test
	void safetyInTheDeliverablePartAndBomInTheScePartWaits() throws Exception {
		Shipped s = shipped();
		call(s, null, list(safety()), list(bom()));
		assertEveryLevelWaits(s);
	}

	@Test
	void safetyAndBomInTheReleasePartWaits() throws Exception {
		Shipped s = shipped();
		call(s, list(safety(), bom()), null, null);
		assertEveryLevelWaits(s);
	}

	/** (e): no BOM in the call: dispatched inside its part, the marker not committed yet, as before. */
	@Test
	void safetyWithoutABomInTheCallImportsInsideItsPart() throws Exception {
		Shipped s = shipped();
		call(s, list(safety()), null, null);
		List<SafetyContextProposalData> rows = rows(s);
		SafetyContextProposalData pump = rows.stream().filter(p -> p.getComponentPurl().contains("pump")).findFirst()
			.orElseThrow(() -> new AssertionError(rows));
		SafetyContextProposalData tls = rows.stream().filter(p -> p.getComponentPurl().contains("tls")).findFirst()
			.orElseThrow(() -> new AssertionError(rows));
		assertEquals(MatchStatus.MATCHED, pump.getMatchStatus());
		assertEquals(pumpComponent, pump.getSbomComponentUuid());
		assertEquals(ProposalStatus.ACCEPTED, pump.getStatus(), "SELF level with Finding Analysis write auto-accepts");
		assertEquals(MatchStatus.UNMATCHED, tls.getMatchStatus());
		assertEquals(1, activeRecords(s));
		ImportSummary summary = summaryOf(pump.getSourceArtifact());
		assertEquals(0, summary.getStatementsAwaitingReconcile());
		assertEquals(1, summary.getStatementsUnmatched());
		// REQ-308: the uploading credential and its authority at the target are recorded on every row.
		for (SafetyContextProposalData p : rows) {
			assertEquals(ImportPrincipal.COMPONENT_KEY, p.getUploadCredentialKind());
			assertNotNull(p.getUploadCredential());
			assertEquals(ImportAuthorityCheck.YES, p.getUploadFawAtTarget());
		}
	}

	/** (f): a refused later part rolls back alone; the release part's deferred import still runs. */
	@Test
	void aRefusedScePartStillImportsTheCommittedReleasePart() throws Exception {
		Shipped s = shipped();
		refuseSce = true;
		assertThrows(SbomUpdateNotPermittedException.class, () -> call(s, list(safety()), list(bom()), list(bom())));
		assertEveryLevelWaits(s);
		assertTrue(getSourceCodeEntryService.getSourceCodeEntryData(s.sce()).orElseThrow().getArtifacts().isEmpty(),
			"no artifact of the refused part is attached");
	}

	/** q8: a BOM attached through a deliverable or an SCE commits the release's marker with its part. */
	@Test
	void aBomInTheDeliverableOrScePartAloneCommitsTheMarker() throws Exception {
		Shipped viaDeliverable = shipped();
		call(viaDeliverable, null, list(bom()), null);
		assertNotNull(marker(viaDeliverable.release()), "deliverable part");

		Shipped viaSce = shipped();
		call(viaSce, null, null, list(bom()));
		assertNotNull(marker(viaSce.release()), "SCE part");
	}
}
