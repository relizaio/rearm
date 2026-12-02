/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.web.context.request.ServletWebRequest;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CdxType;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.VcsType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.DeliverableDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.SceDto;
import io.reliza.model.Link.ContentEnum;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VulnAnalysisRepository;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ArtifactService;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentLockService;
import io.reliza.service.ComponentService;
import io.reliza.service.DeliverableService;
import io.reliza.service.GetDeliverableService;
import io.reliza.service.GetSourceCodeEntryService;
import io.reliza.service.LicenseStatus;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SourceCodeEntryService;
import io.reliza.service.UserService;
import io.reliza.service.VariantService;
import io.reliza.service.VcsRepositoryService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared fixture of the programmatic write binding tests (addArtifactProgrammatic and
 * addOutboundDeliverablesProgrammatic): tenants with one component, release, variant, deliverable,
 * source code entry and keys of each accepted kind; callers that carry a key as the principal the
 * programmatic filter leaves on the request, or as the CLI's Basic header; and a snapshot of
 * everything a refused call could have written. Each test creates its own tenants with random
 * names. The security context is installed empty before each test.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public abstract class ProgrammaticArtifactOrgBindingTestBase {

	protected static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	protected static final String IP = "198.51.100.10";
	protected static final String RELEASE_NOT_FOUND = CommonVariables.PROGRAMMATIC_RELEASE_NOT_FOUND_MESSAGE;
	protected static final String VARIANT_NOT_FOUND = CommonVariables.PROGRAMMATIC_VARIANT_NOT_FOUND_MESSAGE;
	protected static final String COMPONENT_NOT_FOUND = CommonVariables.PROGRAMMATIC_COMPONENT_NOT_FOUND_MESSAGE;
	protected static final String DELIVERABLE_NOT_FOUND = "Deliverable not found in this organization: ";
	protected static final String SCE_NOT_FOUND = "Source code entry not found in this organization: ";

	@Autowired protected TestInitializer testInitializer;
	@Autowired protected ReleaseDatafetcher releaseDatafetcher;
	@Autowired protected DeliverableDataFetcher deliverableDataFetcher;
	@Autowired protected ComponentService componentService;
	@Autowired protected BranchService branchService;
	@Autowired protected VcsRepositoryService vcsRepositoryService;
	@Autowired protected SourceCodeEntryService sourceCodeEntryService;
	@Autowired protected GetSourceCodeEntryService getSourceCodeEntryService;
	@Autowired protected DeliverableService deliverableService;
	@Autowired protected GetDeliverableService getDeliverableService;
	@Autowired protected OssReleaseService ossReleaseService;
	@Autowired protected SharedReleaseService sharedReleaseService;
	@Autowired protected VariantService variantService;
	@Autowired protected ArtifactService artifactService;
	@Autowired protected ApiKeyService apiKeyService;
	@Autowired protected VulnAnalysisRepository vulnAnalysisRepository;
	@Autowired protected VexStatementProposalRepository vexStatementProposalRepository;
	@Autowired protected UserService userService;
	@Autowired protected ComponentLockService componentLockService;
	@Autowired protected LicenseStatus licenseStatus;
	@Autowired protected ApplicationContext applicationContext;
	@Autowired protected JdbcTemplate jdbcTemplate;

	private boolean wasSealed;
	private boolean wasLicensed;

	/** The test database is sealed and unlicensed; the authorization under test refuses both first. */
	@BeforeEach
	void operational() {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		SecurityContextHolder.clearContext();
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	/**
	 * An org with one component and, on its base branch, a release whose source code entry is
	 * {@code sce} and whose base variant ships {@code deliverable}.
	 */
	protected record Tenant(UUID org, Component component, Branch branch, UUID release, UUID variant,
			UUID deliverable, UUID sce, ApiKey componentKey, ApiKey orgKey, ApiKey freeformKey,
			String componentSecret, String orgSecret, String freeformSecret) {}

	protected Tenant tenant() throws RelizaException {
		return tenantIn(testInitializer.obtainOrganization().getUuid());
	}

	protected Tenant tenantIn(UUID org) throws RelizaException {
		Component component = componentService.createComponent("bind_" + UUID.randomUUID(), org,
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch branch = branchService.getBaseBranchOfComponent(component.getUuid()).orElseThrow();
		UUID vcs = vcsRepositoryService.provisionVcsRepository(org,
				"github.com/example/bind-" + UUID.randomUUID(), VcsType.GIT, WU);
		UUID sce = sourceCodeEntryService.createSourceCodeEntry(SceDto.builder()
				.branch(branch.getUuid()).vcs(vcs).organizationUuid(org)
				.commit(UUID.randomUUID().toString().replace("-", "") + "cccccccc").build(), WU).getUuid();
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(component.getUuid()).org(org)
				.branch(branch.getUuid()).version("1.0.0").sourceCodeEntry(sce)
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT).build(), WU).getUuid();
		UUID variant = variantService.getBaseVariantForRelease(release).getUuid();
		UUID deliverable = deliverableService.createDeliverable(DeliverableDto.builder()
				.displayIdentifier("bind-deliverable-" + UUID.randomUUID()).branch(branch.getUuid())
				.type(CdxType.FILE).build(), WU).getUuid();
		variantService.addOutboundDeliverables(List.of(deliverable), variant, WU);
		ApiKey componentKey = apiKeyService.createObjectApiKey(component.getUuid(), ApiTypeEnum.COMPONENT, org,
				null, "binding test component key", WU);
		ApiKey orgKey = apiKeyService.createObjectApiKey(org, ApiTypeEnum.ORGANIZATION_RW, org,
				null, "binding test org key", WU);
		ApiKey freeformKey = apiKeyService.createObjectApiKey(org, ApiTypeEnum.FREEFORM, org,
				UUID.randomUUID().toString(), "binding test freeform key", WU);
		apiKeyService.setPermissionsOnApiKey(freeformKey.getUuid(), null, List.of(new PermissionDto(org,
				PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, Set.of(PermissionFunction.RESOURCE),
				null)), WU);
		// secrets for the CLI's Basic-header path (same key rows)
		String componentSecret = apiKeyService.setObjectApiKey(component.getUuid(), ApiTypeEnum.COMPONENT, org,
				null, "binding test component key", false, WU);
		String orgSecret = apiKeyService.setObjectApiKey(org, ApiTypeEnum.ORGANIZATION_RW, org,
				null, "binding test org key", false, WU);
		String freeformSecret = apiKeyService.addApiKeySecret(freeformKey.getUuid(), null, WU);
		return new Tenant(org, component, branch, release, variant, deliverable, sce, componentKey, orgKey, freeformKey,
				componentSecret, orgSecret, freeformSecret);
	}

	protected DgsDataFetchingEnvironment as(ApiKey key, String argument, Map<String, Object> input) {
		return asPrincipal(AuthHeaderParse.fromVerifiedKey(key, 1, IP), argument, input);
	}

	/** {@link #as} with the principal the programmatic filter would leave passed in as it is. */
	protected DgsDataFetchingEnvironment asPrincipal(AuthHeaderParse principal, String argument,
			Map<String, Object> input) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, principal);
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put(argument, input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	/** The CLI's path: a Basic header the resolver verifies itself (no principal left by the filter). */
	protected DgsDataFetchingEnvironment basic(String apiKeyId, String secret, String argument, Map<String, Object> input) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
				.encodeToString((apiKeyId + ":" + secret).getBytes(StandardCharsets.UTF_8)));
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put(argument, input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	protected DgsDataFetchingEnvironment basicComponent(Tenant t, String argument, Map<String, Object> input) {
		return basic(ApiTypeEnum.COMPONENT.name() + "__" + t.component().getUuid(), t.componentSecret(), argument, input);
	}

	protected DgsDataFetchingEnvironment basicOrg(Tenant t, String argument, Map<String, Object> input) {
		return basic(ApiTypeEnum.ORGANIZATION_RW.name() + "__" + t.org(), t.orgSecret(), argument, input);
	}

	protected DgsDataFetchingEnvironment basicFreeform(Tenant t, String argument, Map<String, Object> input) {
		return basic(ApiTypeEnum.FREEFORM.name() + "__" + t.org() + "__ord__" + t.freeformKey().getKeyOrder(),
				t.freeformSecret(), argument, input);
	}

	/** An externally stored document: persisted without the artifact store, so the accepted path runs here. */
	protected static Map<String, Object> externalArtifact() {
		String name = "bind-doc-" + UUID.randomUUID();
		Map<String, Object> link = new HashMap<>();
		link.put("uri", "https://example.com/" + name);
		link.put("content", ContentEnum.OCTET_STREAM.name());
		Map<String, Object> a = new HashMap<>();
		a.put("type", ArtifactType.USER_DOCUMENT.name());
		a.put("displayIdentifier", name);
		a.put("storedIn", StoredIn.EXTERNALLY.name());
		a.put("downloadLinks", new ArrayList<>(List.of(link)));
		a.put("file", new MockMultipartFile("file", name + ".txt", "text/plain", "doc".getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	/** An org-scoped NOT_AFFECTED VEX statement of the caller's own issuing, the auto-accept shape. */
	protected static Map<String, Object> vexArtifact() {
		String vex = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,"
				+ "\"vulnerabilities\":[{\"id\":\"CVE-2024-0001\",\"analysis\":{\"state\":\"not_affected\","
				+ "\"justification\":\"code_not_reachable\"},\"affects\":[{\"ref\":\"pkg:npm/left-pad@1.3.0\"}]}]}";
		Map<String, Object> a = new HashMap<>();
		a.put("type", ArtifactType.VEX.name());
		a.put("displayIdentifier", "bind-vex-" + UUID.randomUUID());
		a.put("vexScope", AnalysisScope.ORG.name());
		a.put("userIssuerClassOverride", IssuerClass.SELF.name());
		a.put("file", new MockMultipartFile("file", "vex.json", "application/json", vex.getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	protected static Map<String, Object> artifactInput(UUID release, UUID component) {
		Map<String, Object> input = new HashMap<>();
		if (null != release) input.put(CommonVariables.RELEASE_FIELD, release.toString());
		if (null != component) input.put(CommonVariables.COMPONENT_FIELD, component.toString());
		return input;
	}

	protected static List<Map<String, Object>> targeted(String field, UUID target, Map<String, Object> artifact) {
		Map<String, Object> entry = new HashMap<>();
		entry.put(field, target.toString());
		entry.put("artifacts", new ArrayList<>(List.of(artifact)));
		return new ArrayList<>(List.of(entry));
	}

	protected static Map<String, Object> deliverablesInput(UUID release, UUID variant) {
		Map<String, Object> deliverable = new HashMap<>();
		deliverable.put("displayIdentifier", "bind-outbound-" + UUID.randomUUID());
		deliverable.put("type", CdxType.FILE.name());
		Map<String, Object> input = new HashMap<>();
		if (null != release) input.put(CommonVariables.RELEASE_FIELD, release.toString());
		if (null != variant) input.put("variant", variant.toString());
		input.put("deliverables", new ArrayList<>(List.of(deliverable)));
		return input;
	}

	/** Everything a refused call could have written into either org. */
	protected record Snapshot(List<UUID> releaseArtifacts, List<UUID> deliverableArtifacts, int sceArtifacts,
			Set<UUID> outbound, int releaseRevision, int artifactRowsA, int artifactRowsB, int deliverableRowsA,
			int deliverableRowsB, int analysesB, int proposalsB) {}

	protected Snapshot snapshot(Tenant a, Tenant b, UUID release, UUID deliverable, UUID sce, UUID variant) {
		ReleaseData rd = sharedReleaseService.getReleaseData(release).orElseThrow();
		return new Snapshot(List.copyOf(rd.getArtifacts()),
				List.copyOf(getDeliverableService.getDeliverableData(deliverable).orElseThrow().getArtifacts()),
				getSourceCodeEntryService.getSourceCodeEntryData(sce).orElseThrow().getArtifacts().size(),
				Set.copyOf(variantService.getVariantData(variant).orElseThrow().getOutboundDeliverables()),
				sharedReleaseService.getRelease(release).orElseThrow().getRevision(),
				artifactService.listArtifactsByOrg(a.org()).size(), artifactService.listArtifactsByOrg(b.org()).size(),
				getDeliverableService.listDeliverablesByOrg(a.org()).size(),
				getDeliverableService.listDeliverablesByOrg(b.org()).size(),
				vulnAnalysisRepository.findByOrg(b.org().toString()).size(),
				vexStatementProposalRepository.findByOrg(b.org().toString()).size());
	}

	protected Snapshot victim(Tenant a, Tenant b) {
		return snapshot(a, b, b.release(), b.deliverable(), b.sce(), b.variant());
	}

	/** {@link #victim} without the caller's own org counts, for tests whose accepted calls write there. */
	protected Snapshot victimSide(Tenant a, Tenant b) {
		Snapshot v = victim(a, b);
		return new Snapshot(v.releaseArtifacts(), v.deliverableArtifacts(), v.sceArtifacts(), v.outbound(),
				v.releaseRevision(), 0, v.artifactRowsB(), 0, v.deliverableRowsB(), v.analysesB(), v.proposalsB());
	}

	protected UUID releaseOn(Tenant t, String version) throws RelizaException {
		return ossReleaseService.createRelease(ReleaseDto.builder().component(t.component().getUuid()).org(t.org())
				.branch(t.branch().getUuid()).version(version).status(ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.DRAFT).build(), WU).getUuid();
	}

	/** A FREEFORM key that may write only {@code component}. */
	protected ApiKey narrowFreeformKey(UUID org, UUID component) throws RelizaException {
		ApiKey key = apiKeyService.createObjectApiKey(org, ApiTypeEnum.FREEFORM, org, UUID.randomUUID().toString(),
				"binding test narrow key", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org,
				PermissionScope.COMPONENT, component, PermissionType.READ_WRITE, Set.of(PermissionFunction.RESOURCE),
				null)), WU);
		return key;
	}
}
