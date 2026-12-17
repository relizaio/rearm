/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared rig of {@link SafetyContextImportAuthorityIntegrationTest} (SAFE-1 4.2 items 16 and 17):
 * real organizations, components, branches, releases, users and keys, so that
 * {@link ImportAuthorityService#forUser} and {@link ImportAuthorityService#forKey} resolve the
 * import's target as they do on an upload. Only the release inventory
 * ({@link SbomComponentService}) is mocked; the scope target resolver is the real one, bound to the
 * uploading release. The artifact service is spied so the mutation cases can stop the file upload
 * itself and hand back a stored SAFETY_CONTEXT artifact row; the user service is spied so the
 * manual mutation resolves the signed-in user.
 */
@SpringBootTest(classes = {App.class})
abstract class SafetyContextImportAuthorityTestBase {

	protected static final String PUMP = "pkg:generic/acme/acme-pump-firmware@3.2.0";
	protected static final String TLS = "pkg:maven/com.globex/globex-tls@1.4.2";
	protected static final String IP = "198.51.100.16";
	protected static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	/** Two assets, two levels: every staged or accepted case below counts two. */
	protected static final int LEVELS = 2;
	private static final AtomicInteger VERSION = new AtomicInteger();

	@Autowired protected SafetyContextImportService handler;
	@Autowired protected SafetyContextService safetyContextService;
	@Autowired protected ImportAuthorityService importAuthorityService;
	@Autowired protected ReleaseService releaseService;
	@Autowired protected ComponentService componentService;
	@Autowired protected BranchService branchService;
	@Autowired protected OssReleaseService ossReleaseService;
	@Autowired protected ApiKeyService apiKeyService;
	@Autowired protected TestInitializer testInitializer;
	@Autowired protected LicenseStatus licenseStatus;
	@MockitoBean protected SbomComponentService sbomComponentService;
	@MockitoSpyBean protected ArtifactService artifactService;
	@MockitoSpyBean protected UserService userService;
	// The same spies, under the same names, in every base with this mock set, so that their classes share one
	// Spring context (the cache key holds every bean override, field name included):
	// SafetyContextDataFetcherTestBase, SafetyContextImportAuthorityTestBase, SafetyContextReleaseViewTestBase.
	// An unstubbed spy runs the real bean.
	@MockitoSpyBean protected SharedReleaseService sharedReleaseService;

	private boolean wasSealed;
	private boolean wasLicensed;

	/** One component of the test's organization with its base branch and one release of it. */
	protected record World(UUID org, Component component, UUID branch, ReleaseData rd) {
		UUID release() {
			return rd.getUuid();
		}
	}

	@BeforeEach
	void cleanContextAndOperational() {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
		when(sbomComponentService.releaseHasSbomComponents(any(), any())).thenReturn(true);
	}

	@AfterEach
	void restore() {
		SecurityContextHolder.clearContext();
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	// ---------- fixtures ----------

	protected UUID newOrg() {
		return testInitializer.obtainOrganization().getUuid();
	}

	/** A new component of {@code org} and a release of its base branch, whose inventory has PUMP and TLS. */
	protected World world(UUID org) throws RelizaException {
		Component c = componentService.createComponent("safe1-sc-" + UUID.randomUUID(), org, ComponentType.COMPONENT,
				"semver", "Branch.Micro", null, WU);
		UUID branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid();
		return new World(org, c, branch, release(org, c, branch));
	}

	/** Another release of the world's component and branch, with the same inventory. */
	protected World anotherRelease(World w) throws RelizaException {
		return new World(w.org(), w.component(), w.branch(), release(w.org(), w.component(), w.branch()));
	}

	private ReleaseData release(UUID org, Component c, UUID branch) throws RelizaException {
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).org(org)
				.branch(branch).version("7.1." + VERSION.incrementAndGet()).status(ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.DRAFT).build(), WU).getUuid();
		Map<UUID, String> purls = new LinkedHashMap<>();
		purls.put(UUID.randomUUID(), PUMP);
		purls.put(UUID.randomUUID(), TLS);
		when(sbomComponentService.resolveReleaseComponentPurls(eq(release)))
				.thenReturn(new SbomComponentService.ReleaseComponentPurls(org, purls, Map.of(), false, 0));
		return sharedReleaseService.getReleaseData(release).orElseThrow();
	}

	/** A user of {@code org} holding {@code type} with {@code functions} on {@code object} and nothing else. */
	protected UserData user(UUID org, PermissionScope scope, UUID object, PermissionType type,
			PermissionFunction... functions) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Safe1 " + tag, "safe1-" + tag + "@safe.io", true, List.of(org),
				"safe1-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org, scope, object, type, List.of(functions), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** A component writer: COMPONENT READ_WRITE with RESOURCE and no Finding Analysis write. */
	protected UserData componentWriter(World w) throws RelizaException {
		return user(w.org(), PermissionScope.COMPONENT, w.component().getUuid(), PermissionType.READ_WRITE,
				PermissionFunction.RESOURCE);
	}

	/** A user with organization READ_WRITE and Finding Analysis write. */
	protected UserData orgFawUser(UUID org) throws RelizaException {
		return user(org, PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, PermissionFunction.RESOURCE,
				PermissionFunction.FINDING_ANALYSIS_WRITE);
	}

	protected static PermissionDto componentGrant(World w, PermissionFunction... functions) {
		return new PermissionDto(null, PermissionScope.COMPONENT, w.component().getUuid(), PermissionType.READ_WRITE,
				Set.of(functions), null);
	}

	protected ApiKey freeformKey(World w, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(w.org(), ApiTypeEnum.FREEFORM, w.org(),
				UUID.randomUUID().toString(), "safe1 free form key", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	/** A USER key of {@code owner} whose stored ceiling is {@code perms}. */
	protected ApiKey userKey(World w, UserData owner, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(owner.getUuid(), ApiTypeEnum.USER, w.org(),
				UUID.randomUUID().toString(), "safe1 user key", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	/** The component's legacy COMPONENT key. */
	protected ApiKey componentKey(World w) {
		return apiKeyService.getApiKey(apiKeyService.createObjectApiKey(w.component().getUuid(), ApiTypeEnum.COMPONENT,
				w.org(), null, "safe1 component key", WU).getUuid()).orElseThrow();
	}

	/** A stored SAFETY_CONTEXT artifact row of the world's org, as an upload leaves it. */
	protected UUID safetyArtifactRow(World w) throws RelizaException {
		return artifactService.createArtifact(ArtifactDto.builder().org(w.org()).type(ArtifactType.SAFETY_CONTEXT)
				.displayIdentifier("safe1-sc-" + UUID.randomUUID()).build(), WU).getUuid();
	}

	// ---------- authorities, as the upload entry points build them ----------

	protected ImportAuthority authorityOf(World w, UserData u) {
		return importAuthorityService.forUser(u, w.org());
	}

	protected ImportAuthority authorityOf(World w, ApiKey k) {
		return importAuthorityService.forKey(AuthHeaderParse.fromVerifiedKey(k, null, IP), w.org());
	}

	/** One principal of a case: its authority and the attribution its upload carries. */
	protected record Principal(String name, ImportAuthority authority, WhoUpdated wu) {}

	protected Principal principal(String name, World w, UserData u) {
		return new Principal(name, authorityOf(w, u), WhoUpdated.getWhoUpdated(u));
	}

	protected Principal principal(String name, World w, ApiKey k) {
		return new Principal(name, authorityOf(w, k), WhoUpdated.getApiWhoUpdated(k.getUuid(), IP));
	}

	// ---------- the document and the dispatch ----------

	/** A CycloneDX 2.0 safety document: the pump at IEC 62304 Class C, the TLS library at IEC 61508 SIL 2. */
	protected static String twoLevels() {
		return """
			{"specFormat":"CycloneDX","specVersion":"2.0","serialNumber":"urn:uuid:%s","version":1,
			 "definitions":{"components":[
			  {"refId":"comp-pump","type":"firmware","name":"comp-pump","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]},
			  {"refId":"comp-tls","type":"library","name":"comp-tls","identifiers":[{"identities":[{"scheme":"purl","value":"%s"}]}]}]},
			 "blueprints":[{"refId":"bp-1","name":"bp","modelTypes":["safety"],"assets":[
			  {"refId":"asset-pump","name":"asset-pump","componentRef":"comp-pump","classification":{"safetyIntegrityLevels":[{"scheme":"IEC-62304","level":"class-c"}]}},
			  {"refId":"asset-tls","name":"asset-tls","componentRef":"comp-tls","classification":{"safetyIntegrityLevels":[{"scheme":"IEC-61508","level":"SIL 2"}]}}]}]}"""
			.formatted(UUID.randomUUID(), PUMP, TLS);
	}

	/**
	 * {@link SafetyContextImportService#dispatch} as the upload paths call it: the origin from
	 * {@link ReleaseService#importOrigin} for {@code belongsTo} (null reads THIRD_PARTY), the
	 * authority of a real principal.
	 */
	protected ImportSummary dispatch(World w, AnalysisScope scope, ArtifactBelongsTo belongsTo, IssuerClass override,
			Principal p) throws RelizaException {
		ArtifactDto dto = ArtifactDto.builder().type(ArtifactType.SAFETY_CONTEXT).importScope(scope)
				.userIssuerClassOverride(override).build();
		ImportSummary s = handler.dispatch(UUID.randomUUID(), dto, w.rd(), releaseService.importOrigin(belongsTo, w.rd(), null),
				twoLevels().getBytes(StandardCharsets.UTF_8), p.authority(), p.wu());
		assertEquals(0, s.getStatementsErrored(), p.name() + " " + scope + ": " + s.getErrorMessages());
		return s;
	}

	protected ImportSummary dispatch(World w, AnalysisScope scope, Principal p) throws RelizaException {
		return dispatch(w, scope, ArtifactBelongsTo.RELEASE, null, p);
	}

	// ---------- reads and assertions ----------

	/** The proposals the uploads to the world's release made at {@code scope}. */
	protected List<SafetyContextProposalData> proposals(World w, AnalysisScope scope) {
		return safetyContextService.listProposalsForRelease(w.org(), w.release(), 100, 0).stream()
				.filter(p -> p.getScope() == scope).toList();
	}

	/**
	 * The ACTIVE records applying to the world's release, at any of its scopes (release, branch,
	 * component, org); levels carried from another package version (SAFE-2) are left out.
	 */
	protected List<SafetyContextRecordData> active(World w) {
		return safetyContextService.levelsForRelease(w.org(), w.release(), false, 100, 0).stream()
				.filter(l -> !l.carried()).map(SafetyContextTrustPolicy.AppliedLevel::record).toList();
	}

	protected static List<ImportSummary.ImportDemotionCount> noFaw(int count) {
		return List.of(new ImportSummary.ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, count));
	}

	/** Every level staged for want of Finding Analysis write at {@code scope}; nothing took effect. */
	protected void assertStagedForAuthority(ImportSummary s, World w, AnalysisScope scope, String who) {
		String at = who + " at " + scope;
		assertEquals(LEVELS, s.getProposalsCreated(), at + " created");
		assertEquals(0, s.getProposalsAutoAccepted(), at + " auto-accepted");
		assertEquals(noFaw(LEVELS), s.getDemotions(), at + " demotions");
		List<SafetyContextProposalData> ps = proposals(w, scope);
		assertEquals(LEVELS, ps.size(), at + " proposals");
		for (SafetyContextProposalData p : ps) {
			assertEquals(ProposalStatus.PENDING, p.getStatus(), at + " status");
			assertEquals(GateRule.NO_FINDING_ANALYSIS_WRITE, p.getGateRule(), at + " gate rule");
		}
		assertTrue(active(w).isEmpty(), at + ": no ACTIVE record");
	}

	/** Every level auto-accepted as SELF at {@code scope}, with nothing demoted. */
	protected void assertSelfAutoAccepted(ImportSummary s, World w, AnalysisScope scope, String who) {
		String at = who + " at " + scope;
		assertEquals(LEVELS, s.getProposalsAutoAccepted(), at + " auto-accepted: " + s.getErrorMessages());
		assertEquals(0, s.getProposalsCreated(), at + " created");
		assertTrue(s.getDemotions().isEmpty(), at + " demotions");
		List<SafetyContextRecordData> records = active(w).stream().filter(r -> r.getScope() == scope).toList();
		assertEquals(LEVELS, records.size(), at + " ACTIVE records");
		for (SafetyContextRecordData r : records) {
			assertEquals(AcceptedVia.AUTO_SELF, r.getAcceptedVia(), at + " accepted via");
			assertEquals(GateRule.SELF_AUTO, r.getGateRule(), at + " gate rule");
			assertEquals(IssuerClass.SELF, r.getIssuerClassEffective(), at + " issuer");
		}
		assertTrue(proposals(w, scope).stream().allMatch(p -> p.getStatus() == ProposalStatus.ACCEPTED),
				at + ": every proposal accepted");
	}

	protected static List<AnalysisScope> wideScopes() {
		return new ArrayList<>(List.of(AnalysisScope.COMPONENT, AnalysisScope.BRANCH, AnalysisScope.ORG));
	}
}
