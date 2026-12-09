/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactCanonicalMap;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.IssuerClass;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseArtifactIndex;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.SbomComponent;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.DeliverableDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ImportSummary.ImportDemotionCount;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ArtifactCanonicalMapRepository;
import io.reliza.repositories.ArtifactSbomComponentRepository;
import io.reliza.repositories.ReleaseArtifactIndexRepository;
import io.reliza.repositories.SbomComponentRepository;
import io.reliza.repositories.VulnAnalysisRepository;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ArtifactImportRegistry;
import io.reliza.service.ImportAuthorityService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.ArtifactService;
import io.reliza.service.DeliverableService;
import io.reliza.service.MitigationAttestationService;
import io.reliza.service.SbomComponentService;
import io.reliza.service.VariantService;
import io.reliza.service.VexStatementProposalService;
import io.reliza.service.VulnAnalysisService;

/**
 * Shared rig of the SAFE-1 VEX import authority tests (design architecture-2 section 4.2, items 8 to 14):
 * an organization with component A, whose release carries a stored CycloneDX BOM whose inventory covers
 * a PURL (the release also lists an inbound deliverable and its base variant ships an outbound one);
 * users, keys and grants built with random names; a CycloneDX VEX uploaded through the real
 * {@code addArtifactManual} (as a signed-in user) and {@code addArtifactProgrammatic} (as an API key)
 * resolvers, the upload itself stopped at {@link ArtifactService#uploadArtifact}, which writes a VEX
 * artifact row instead; and readers of the proposals, the analyses and the stored import summary.
 *
 * <p>The inventory is seeded as a reconcile would leave it (canonical map of the BOM to itself, its
 * components, the release index), so a reconcile the upload queues rebuilds the same index.
 */
abstract class VexImportAuthorityTestBase extends SbomScoreGraphqlTestBase {

	@MockitoSpyBean protected ArtifactService uploads;
	@Autowired protected ReleaseDatafetcher releaseDatafetcher;
	@Autowired protected VexStatementProposalDataFetcher proposalDataFetcher;
	@Autowired protected ApiKeyService apiKeyService;
	@Autowired protected DeliverableService deliverableService;
	@Autowired protected VariantService variantService;
	@Autowired protected VexStatementProposalService proposalService;
	@Autowired protected MitigationAttestationService mitigationAttestationService;
	@Autowired protected SbomComponentService sbomComponentService;
	@Autowired protected VulnAnalysisRepository vulnAnalysisRepository;
	@Autowired protected VulnAnalysisService vulnAnalysisService;
	@Autowired protected SbomComponentRepository sbomComponentRepository;
	@Autowired protected ArtifactSbomComponentRepository artifactSbomComponentRepository;
	@Autowired protected ReleaseArtifactIndexRepository releaseArtifactIndexRepository;
	@Autowired protected ArtifactCanonicalMapRepository artifactCanonicalMapRepository;
	@Autowired protected ApplicationContext applicationContext;
	@Autowired protected ArtifactImportRegistry importRegistry;
	@Autowired protected ImportAuthorityService importAuthorityService;
	@Autowired protected SharedReleaseService sharedReleaseService;

	/** The VEX artifact rows the uploads wrote, in upload order. */
	protected final List<UUID> uploaded = new ArrayList<>();

	@BeforeEach
	void vexUploadsWriteARow() throws Exception {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		uploaded.clear();
		Answer<UUID> writeARow = inv -> {
			ArtifactDto in = inv.getArgument(0);
			UUID row = artifactService.createArtifact(ArtifactDto.builder().org(in.getOrg()).type(ArtifactType.VEX)
					.bomFormat(BomFormat.CYCLONEDX).displayIdentifier("safe5-vex-" + UUID.randomUUID()).build(), WU)
					.getUuid();
			uploaded.add(row);
			return row;
		};
		doAnswer(writeARow).when(uploads).uploadArtifact(any(), any(), any(), any(), any());
		// addArtifactManual calls the overload with replacingOn (FDAW-5, C4a) since the main merge (SAFE-48)
		doAnswer(writeARow).when(uploads).uploadArtifact(any(), any(), any(), any(), any(), any());
	}

	// ---- world ---------------------------------------------------------------------------------

	/**
	 * Component A of {@code org}, its base branch, release {@code release} carrying BOM {@code bom}
	 * whose inventory holds {@code purl}, an inbound deliverable of the release and an outbound
	 * deliverable of its base variant.
	 */
	protected record World(Organization org, Component a, Branch branch, UUID release, UUID bom, UUID inbound,
			UUID outbound, String purl) {
		UUID orgUuid() { return org.getUuid(); }

		String location() { return Utils.minimizePurl(purl); }
	}

	protected World world() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component a = componentService.createComponent("safe5-a-" + UUID.randomUUID(), org.getUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		Branch branch = branchService.getBaseBranchOfComponent(a.getUuid()).orElseThrow();
		UUID bom = artifact(org.getUuid(), ArtifactType.BOM, BomFormat.CYCLONEDX, true);
		UUID inbound = deliverable(branch);
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(a.getUuid())
				.org(org.getUuid()).branch(branch.getUuid()).version("1.0." + ThreadLocalRandom.current().nextInt(1_000_000))
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.artifacts(new ArrayList<>(List.of(bom))).inboundDeliverables(new ArrayList<>(List.of(inbound)))
				.build(), WU).getUuid();
		UUID outbound = deliverable(branch);
		variantService.addOutboundDeliverables(List.of(outbound),
				variantService.getBaseVariantForRelease(release).getUuid(), WU);
		String purl = randomPurl();
		seedInventory(org.getUuid(), release, bom, purl);
		return new World(org, a, branch, release, bom, inbound, outbound, purl);
	}

	protected static String randomPurl() { return "pkg:npm/safe5-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0"; }

	private UUID deliverable(Branch branch) throws RelizaException {
		return deliverableService.createDeliverable(DeliverableDto.builder()
				.displayIdentifier("safe5-deliverable-" + UUID.randomUUID()).branch(branch.getUuid())
				.type(CdxType.FILE).build(), WU).getUuid();
	}

	/** A second component of the world's org whose release's inventory also holds {@code purl}. */
	protected UUID otherReleaseCarrying(World w, String purl) throws RelizaException {
		Component c = componentService.createComponent("safe5-b-" + UUID.randomUUID(), w.orgUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		UUID bom = artifact(w.orgUuid(), ArtifactType.BOM, BomFormat.CYCLONEDX, true);
		UUID release = release(w.org(), c, List.of(bom));
		seedInventory(w.orgUuid(), release, bom, purl);
		return release;
	}

	/** The inventory a reconcile of {@code release} leaves when {@code bom} declares {@code purl}. */
	protected void seedInventory(UUID org, UUID release, UUID bom, String purl) {
		if (artifactCanonicalMapRepository.findByArtifactUuid(bom).isEmpty()) {
			ArtifactCanonicalMap map = new ArtifactCanonicalMap();
			map.setOrg(org);
			map.setArtifactUuid(bom);
			map.setCanonicalArtifactUuid(bom);
			artifactCanonicalMapRepository.save(map);
		}
		UUID component = sbomComponentService.searchSbomComponentByPurl(purl, org);
		if (null == component) {
			SbomComponent sc = new SbomComponent();
			sc.setOrg(org);
			sc.setCanonicalPurl(Utils.canonicalizePurl(purl));
			Map<String, Object> rec = new HashMap<>();
			rec.put("name", purl);
			rec.put("version", "1.0.0");
			sc.setRecordData(rec);
			component = sbomComponentRepository.save(sc).getUuid();
		}
		ArtifactSbomComponent asc = new ArtifactSbomComponent();
		asc.setOrg(org);
		asc.setCanonicalArtifactUuid(bom);
		asc.setSbomComponentUuid(component);
		asc.setExactPurl(purl);
		asc.setParents(new ArrayList<>());
		artifactSbomComponentRepository.save(asc);
		if (releaseArtifactIndexRepository.findByOrgAndReleaseUuid(org, release).stream()
				.noneMatch(i -> bom.equals(i.getCanonicalArtifactUuid()))) {
			ReleaseArtifactIndex rai = new ReleaseArtifactIndex();
			rai.setOrg(org);
			rai.setReleaseUuid(release);
			rai.setCanonicalArtifactUuid(bom);
			releaseArtifactIndexRepository.save(rai);
		}
	}

	// ---- principals ----------------------------------------------------------------------------

	/** A member of the org whose organization grant is NONE plus, unless {@code scope} is null, one grant. */
	protected UserData user(World w, PermissionScope scope, UUID object, PermissionType type,
			PermissionFunction... functions) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Safe " + tag, "safe5-" + tag + "@safe.io", true, List.of(w.orgUuid()),
				"safe5-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), w.orgUuid(), PermissionScope.ORGANIZATION, w.orgUuid(),
				PermissionType.NONE, List.of(), null, WU);
		if (null != scope) {
			userService.setUserPermission(u.getUuid(), w.orgUuid(), scope, object, type, List.of(functions), null, WU);
		}
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	protected UserData orgFawUser(World w) throws RelizaException {
		return fawUser(w, PermissionScope.ORGANIZATION, w.orgUuid());
	}

	protected UserData componentFawUser(World w) throws RelizaException {
		return fawUser(w, PermissionScope.COMPONENT, w.a().getUuid());
	}

	protected UserData releaseFawUser(World w) throws RelizaException {
		return fawUser(w, PermissionScope.RELEASE, w.release());
	}

	private UserData fawUser(World w, PermissionScope scope, UUID object) throws RelizaException {
		return user(w, scope, object, PermissionType.READ_WRITE, PermissionFunction.RESOURCE,
				PermissionFunction.FINDING_ANALYSIS_WRITE);
	}

	/** A component writer: READ_WRITE on A, no Finding Analysis write. */
	protected UserData componentWriter(World w) throws RelizaException {
		return user(w, PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.READ_WRITE,
				PermissionFunction.RESOURCE);
	}

	protected static PermissionDto grant(PermissionScope scope, UUID object, PermissionFunction... functions) {
		return new PermissionDto(null, scope, object, PermissionType.READ_WRITE, Set.of(functions), null);
	}

	protected ApiKey freeformKey(World w, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(w.orgUuid(), ApiTypeEnum.FREEFORM, w.orgUuid(),
				UUID.randomUUID().toString(), "safe5 free form key", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	/** A USER key of {@code owner} whose stored ceiling is {@code perms}. */
	protected ApiKey userKey(World w, UserData owner, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(owner.getUuid(), ApiTypeEnum.USER, w.orgUuid(),
				UUID.randomUUID().toString(), "safe5 personal key", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	protected ApiKey componentKey(World w) {
		return apiKeyService.getApiKey(apiKeyService.createObjectApiKey(w.a().getUuid(), ApiTypeEnum.COMPONENT,
				w.orgUuid(), null, "safe5 component key", WU).getUuid()).orElseThrow();
	}

	// ---- the VEX document ----------------------------------------------------------------------

	/** One CycloneDX vulnerability: id, analysis state and justification (CDX spelling), rating or null. */
	protected record Stmt(String cve, String state, String justification, String severity) {}

	protected static String cve() { return "CVE-2099-" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000)); }

	protected static Stmt notAffected(String cve) { return new Stmt(cve, "not_affected", "code_not_reachable", "high"); }

	protected static Stmt exploitable(String cve) { return new Stmt(cve, "exploitable", null, "high"); }

	/** A CycloneDX VEX whose statements all name {@code purl}. */
	protected static String vex(String purl, Stmt... statements) {
		String vulns = List.of(statements).stream().map(s -> "{\"id\":\"" + s.cve() + "\""
				+ (null == s.severity() ? "" : ",\"ratings\":[{\"severity\":\"" + s.severity() + "\"}]")
				+ ",\"analysis\":{\"state\":\"" + s.state() + "\""
				+ (null == s.justification() ? "" : ",\"justification\":\"" + s.justification() + "\"") + "}"
				+ ",\"affects\":[{\"ref\":\"" + purl + "\"}]}").collect(Collectors.joining(","));
		return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":[" + vulns + "]}";
	}

	// ---- uploads -------------------------------------------------------------------------------

	protected void signIn(UserData user) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe-5-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
	}

	private static Map<String, Object> vexEntry(String doc, AnalysisScope scope, IssuerClass override) {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", ArtifactType.VEX.name());
		a.put("bomFormat", BomFormat.CYCLONEDX.name());
		a.put("displayIdentifier", "safe5-vex-" + UUID.randomUUID());
		if (null != scope) a.put("importScope", scope.name());
		if (null != override) a.put("userIssuerClassOverride", override.name());
		a.put("file", new MockMultipartFile("file", "vex.json", "application/json", doc.getBytes(StandardCharsets.UTF_8)));
		return a;
	}

	/** addArtifactManual as {@code user}, the VEX bound to the release; returns the VEX artifact. */
	protected UUID manualUpload(UserData user, World w, String doc, AnalysisScope scope, IssuerClass override)
			throws Exception { return manualUpload(user, w, doc, scope, override, ArtifactBelongsTo.RELEASE, null); }

	/** addArtifactManual as {@code user} with the binding given; returns the VEX artifact. */
	protected UUID manualUpload(UserData user, World w, String doc, AnalysisScope scope, IssuerClass override,
			ArtifactBelongsTo belongsTo, UUID deliverable) throws Exception {
		signIn(user);
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("release", w.release().toString());
		input.put("belongsTo", belongsTo.name());
		if (null != deliverable) input.put("deliverable", deliverable.toString());
		input.put("artifact", vexEntry(doc, scope, override));
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("artifactInput")).thenReturn(input);
		int before = uploaded.size();
		releaseDatafetcher.addArtifactManual(dfe, null);
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		assertEquals(before + 1, uploaded.size(), "one VEX artifact uploaded");
		return uploaded.get(uploaded.size() - 1);
	}

	/** addArtifactProgrammatic as {@code key}, the VEX in releaseArtifacts; returns the VEX artifact. */
	protected UUID progUpload(ApiKey key, World w, String doc, AnalysisScope scope, IssuerClass override)
			throws Exception { return progUpload(key, w, doc, scope, override, null); }

	/**
	 * addArtifactProgrammatic as {@code key}: the VEX in deliverableArtifacts for {@code deliverable}, or in
	 * releaseArtifacts when it is null; returns the VEX artifact.
	 */
	protected UUID progUpload(ApiKey key, World w, String doc, AnalysisScope scope, IssuerClass override,
			UUID deliverable) throws Exception {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.RELEASE_FIELD, w.release().toString());
		if (null == deliverable) {
			input.put("releaseArtifacts", new ArrayList<>(List.of(vexEntry(doc, scope, override))));
		} else {
			Map<String, Object> entry = new HashMap<>();
			entry.put("deliverable", deliverable.toString());
			entry.put("artifacts", new ArrayList<>(List.of(vexEntry(doc, scope, override))));
			input.put("deliverableArtifacts", new ArrayList<>(List.of(entry)));
		}
		int before = uploaded.size();
		releaseDatafetcher.addArtifactProg(env(key, input));
		assertEquals(before + 1, uploaded.size(), "one VEX artifact uploaded");
		return uploaded.get(uploaded.size() - 1);
	}

	/**
	 * The manual path's import step without the resolver's transaction: the release-bound VEX dispatched
	 * with the signed-in user's authority and origin, as addArtifactManual builds them. Used where the
	 * auto-accept recomputes the uploading release's metrics: the test build runs that @Async step inline,
	 * where it would wait on the release row the resolver's own transaction holds.
	 */
	protected UUID dispatchAsUser(UserData user, World w, String doc, AnalysisScope scope) throws Exception {
		UUID art = artifact(w.orgUuid(), ArtifactType.VEX, BomFormat.CYCLONEDX, false);
		ArtifactDto dto = ArtifactDto.builder().org(w.orgUuid()).type(ArtifactType.VEX).bomFormat(BomFormat.CYCLONEDX)
				.displayIdentifier("safe5-vex-" + UUID.randomUUID()).build();
		dto.setImportScope(scope);
		ReleaseData rd = sharedReleaseService.getReleaseData(w.release()).orElseThrow();
		importRegistry.dispatchAndRecord(art, dto, rd, releaseService.importOrigin(ArtifactBelongsTo.RELEASE, rd, null),
				doc.getBytes(StandardCharsets.UTF_8), importAuthorityService.forUser(user, w.orgUuid()),
				WhoUpdated.getWhoUpdated(user));
		return art;
	}

	/** A resolver environment carrying the principal the programmatic filter leaves for {@code key}. */
	private DgsDataFetchingEnvironment env(ApiKey key, Map<String, Object> input) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
				AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.55"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put("artifactInput", input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	/** acceptVexStatementProposal as {@code user}. */
	protected void acceptByHand(UserData user, UUID proposal, String comment) throws RelizaException {
		signIn(user);
		try {
			proposalDataFetcher.accept(proposal, comment);
		} finally {
			SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		}
	}

	// ---- readers -------------------------------------------------------------------------------

	protected List<VexStatementProposalData> proposals(UUID vexArtifact) { return proposalService.listForArtifact(vexArtifact); }

	/** The one proposal of {@code vexArtifact} for {@code cve}. */
	protected VexStatementProposalData proposal(UUID vexArtifact, String cve) {
		List<VexStatementProposalData> out = proposals(vexArtifact).stream()
				.filter(p -> cve.equals(p.getFindingId())).toList();
		assertEquals(1, out.size(), "proposals for " + cve + ": " + out);
		return out.get(0);
	}

	protected ImportSummary summary(UUID vexArtifact) {
		ImportSummary s = artifactService.getArtifactData(vexArtifact).orElseThrow().getVexImportSummary();
		assertTrue(null != s, "an import summary is stored on " + vexArtifact);
		return s;
	}

	protected static Map<ImportDemotionReason, Integer> demotions(ImportSummary s) {
		Map<ImportDemotionReason, Integer> out = new EnumMap<>(ImportDemotionReason.class);
		for (ImportDemotionCount c : s.getDemotions()) out.put(c.reason(), c.count());
		return out;
	}

	/** The analysis an accepted proposal wrote. */
	protected VulnAnalysisData analysisOf(VexStatementProposalData p) {
		return vulnAnalysisService.getVulnAnalysisData(p.getTargetVulnAnalysis()).orElseThrow();
	}

	/** Every analysis row of the org: uuid to revision and last update, to show nothing was written. */
	protected Map<UUID, String> analysisState(World w) {
		Map<UUID, String> out = new HashMap<>();
		for (VulnAnalysis va : vulnAnalysisRepository.findByOrg(w.orgUuid().toString())) {
			out.put(va.getUuid(), va.getRevision() + "@" + va.getLastUpdatedDate().toInstant());
		}
		return out;
	}

	/** Staged for the uploader's permission: PENDING, NO_FINDING_ANALYSIS_WRITE, no analysis, no attestation. */
	protected void assertStagedForPermission(VexStatementProposalData p, String what) {
		assertEquals(ProposalStatus.PENDING, p.getStatus(), what);
		assertTrue(null != p.getDemotionReason()
				&& p.getDemotionReason().contains(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE.name()),
				what + " demotionReason " + p.getDemotionReason());
		assertNull(p.getTargetVulnAnalysis(), what);
		assertNull(p.getMitigationAttestation(), what);
		assertTrue(mitigationAttestationService.findByProposal(p.getUuid()).isEmpty(), what + " attestation");
	}

	/** Accepted at upload: ACCEPTED with an analysis written, no demotion. */
	protected void assertAutoAccepted(VexStatementProposalData p, String what) {
		assertEquals(ProposalStatus.ACCEPTED, p.getStatus(), what + " demotionReason " + p.getDemotionReason());
		assertNull(p.getDemotionReason(), what);
		assertTrue(null != p.getTargetVulnAnalysis(), what + " analysis written");
	}
}
