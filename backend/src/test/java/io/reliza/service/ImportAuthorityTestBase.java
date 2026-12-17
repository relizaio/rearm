/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared fixture of the SAFE-1 import authority tests (design 4.2 items 7, 18, 18a), in the style of
 * {@code SbomWriteAuthorityServiceTest}'s {@code World}: an organization of its own with components A
 * and B, a release r1 of A and one of B, persisted for real (the authority resolves its targets from
 * the database), and helpers for users, grants and keys with random names. One Spring context for
 * every class over it.
 */
@SpringBootTest(classes = {App.class})
public abstract class ImportAuthorityTestBase {

	protected static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	protected static final String IP = "198.51.100.115";
	protected static final Set<PermissionFunction> FAW = Set.of(PermissionFunction.RESOURCE,
			PermissionFunction.FINDING_ANALYSIS_WRITE);
	protected static final Set<PermissionFunction> NO_FAW = Set.of(PermissionFunction.RESOURCE);

	// The same six spies, under the same names, as ImportAuthorityTestBase, InventoryReconcileRequestTestBase,
	// ReleaseTriggerVdr{ArtifactAppend,Disclosure,SnapshotIdentity}Test and BranchBulkArchive{Service,Gaps}Test, so
	// that these classes share one Spring context: its cache key holds every bean override, field name included. An
	// unstubbed spy runs the real bean.
	@MockitoSpyBean protected UserService userService;
	@MockitoSpyBean protected FederatedTrustRuleService federatedTrustRuleService;
	@MockitoSpyBean protected ArtifactService artifactService;
	@MockitoSpyBean protected ReleaseService releaseService;
	@Autowired protected TestInitializer testInitializer;
	@Autowired protected ComponentService componentService;
	@MockitoSpyBean protected BranchService branchService;
	@Autowired protected OssReleaseService ossReleaseService;
	@Autowired protected ApiKeyService apiKeyService;
	@Autowired protected ImportAuthorityService importAuthorityService;
	@Autowired protected AuthorizationService authorizationService;
	@Autowired protected LicenseStatus licenseStatus;
	@Autowired protected JdbcTemplate jdbcTemplate;
	@Autowired protected VexStatementProposalService proposalService;
	@Autowired protected VexStatementProposalRepository proposalRepository;

	private boolean wasSealed;
	private boolean wasLicensed;

	@BeforeEach
	void operationalAndClean() {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
		SecurityContextHolder.clearContext();
	}

	/** An organization of the test's own: components A and B, release r1 of A, release rB of B. */
	protected record World(Organization org, Component a, Component b, UUID r1, UUID rB, UUID branchA) {}

	protected World world() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component a = component(org);
		Component b = component(org);
		UUID branchA = branchService.getBaseBranchOfComponent(a.getUuid()).orElseThrow().getUuid();
		return new World(org, a, b, release(org, a), release(org, b), branchA);
	}

	protected Component component(Organization org) throws RelizaException {
		return componentService.createComponent("safe1-" + UUID.randomUUID(), org.getUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
	}

	protected UUID release(Organization org, Component c) throws RelizaException {
		UUID branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid();
		return ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).org(org.getUuid())
				.branch(branch).version("1.0." + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1000000))
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.artifacts(new ArrayList<>()).build(), WU).getUuid();
	}

	/** A member of {@code org} holding one grant: {@code type} on {@code object} at {@code scope} with {@code functions}. */
	protected UserData member(Organization org, PermissionScope scope, UUID object, PermissionType type,
			Set<PermissionFunction> functions) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Safe1 " + tag, "safe1-" + tag + "@import-authority.io", true,
				List.of(org.getUuid()), "safe1-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type, functions, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	protected UserData orgAdmin(Organization org) throws RelizaException {
		return member(org, PermissionScope.ORGANIZATION, org.getUuid(), PermissionType.ADMIN, NO_FAW);
	}

	protected UserData reload(UserData u) {
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	protected static PermissionDto grant(PermissionScope scope, UUID object, PermissionType type,
			Set<PermissionFunction> functions) {
		return new PermissionDto(null, scope, object, type, functions, null);
	}

	/** A FREEFORM key of {@code org} with {@code orgType} on the organization (null for none) and {@code perms}. */
	protected ApiKey freeform(Organization org, PermissionType orgType, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "safe1 free form", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), orgType, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	/** A USER key of {@code owner} in {@code org} whose ceiling is {@code perms}. */
	protected ApiKey userKey(Organization org, UserData owner, PermissionDto... perms) throws RelizaException {
		ApiKey k = apiKeyService.createObjectApiKey(owner.getUuid(), ApiTypeEnum.USER, org.getUuid(),
				UUID.randomUUID().toString(), "safe1 personal", WU);
		apiKeyService.setPermissionsOnApiKey(k.getUuid(), null, List.of(perms), WU);
		return apiKeyService.getApiKey(k.getUuid()).orElseThrow();
	}

	protected ApiKey componentKey(Organization org, Component c) {
		return apiKeyService.getApiKey(apiKeyService.createObjectApiKey(c.getUuid(), ApiTypeEnum.COMPONENT,
				org.getUuid(), null, "safe1 component key", WU).getUuid()).orElseThrow();
	}

	protected ApiKey orgRwKey(Organization org) {
		return apiKeyService.getApiKey(apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.ORGANIZATION_RW,
				org.getUuid(), null, "safe1 org rw key", WU).getUuid()).orElseThrow();
	}

	/** The principal verifyProgrammaticKey returns for {@code key}. */
	protected static AuthHeaderParse principal(ApiKey key) {
		return AuthHeaderParse.fromVerifiedKey(key, 1, IP);
	}

	protected ImportAuthority forUser(World w, UserData u) {
		return importAuthorityService.forUser(u, w.org().getUuid());
	}

	protected ImportAuthority forKey(World w, ApiKey key) {
		return importAuthorityService.forKey(principal(key), w.org().getUuid());
	}

	// ---- VEX proposals ---------------------------------------------------------------------------

	/** The three SAFE-1 REQ-115 keys, absent on rows written before SAFE-1. */
	protected static final List<String> REQ_115_KEYS = List.of("acceptedVia", "acceptedByKind", "acceptedByCredential");

	/** A proposal of {@code org} at {@code scope}, with a severity set and a finding id of its own, not saved. */
	protected static VexStatementProposalData proposalData(UUID org, AnalysisScope scope, UUID scopeUuid,
			AnalysisState state, AnalysisJustification justification) {
		String purl = "pkg:maven/safe1/lib-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0";
		return VexStatementProposalData.createVexStatementProposalData(org, UUID.randomUUID(), SourceFormat.CDX_VEX,
				"h-" + UUID.randomUUID(), "{}", scope, scopeUuid, purl, purl, LocationType.PURL,
				"CVE-2026-" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100000000L), List.of(),
				FindingType.VULNERABILITY, state, justification, "safe1 details", VulnerabilitySeverity.MEDIUM,
				List.of(), null, null, List.of(), null, null, null);
	}

	/** A PENDING proposal created the real way (createProposal), severity set. */
	protected VexStatementProposalData pending(UUID org, AnalysisScope scope, UUID scopeUuid, AnalysisState state,
			AnalysisJustification justification) throws RelizaException {
		return proposalService.createProposal(proposalData(org, scope, scopeUuid, state, justification), WU);
	}

	/**
	 * A proposal row as saveProposal stored it before SAFE-1: no REQ-115 keys, {@code createdType} and
	 * {@code lastUpdatedBy} from {@code wu}, {@code actedBy} the {@code wu} user when accepted.
	 */
	protected UUID seedOld(VexStatementProposalData d, ProposalStatus status, WhoUpdated wu) {
		d.setStatus(status);
		if (status == ProposalStatus.ACCEPTED) {
			d.setActedAt(ZonedDateTime.now());
			d.setActedBy(wu.getLastUpdatedBy());
		}
		Map<String, Object> record = d.toRecordData();
		REQ_115_KEYS.forEach(record::remove);
		WhoUpdated.injectWhoUpdatedIntoMap(record, wu);
		VexStatementProposal e = new VexStatementProposal();
		e.setUuid(d.getUuid());
		e.setRecordData(record);
		proposalRepository.save(e);
		return d.getUuid();
	}

	protected static WhoUpdated manual(UserData u) {
		return WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, u.getUuid(), IP);
	}

	protected static WhoUpdated api(UUID userOrKey) {
		return WhoUpdated.getWhoUpdated(ProgrammaticType.API, userOrKey, IP);
	}

	/** One record key of a stored proposal as text, read from the table itself. */
	protected String storedKey(UUID proposal, String key) {
		return jdbcTemplate.queryForObject("SELECT record_data->>? FROM rearm.vex_statement_proposals WHERE uuid = ?",
				String.class, key, proposal);
	}

	/** Whether the stored record of {@code proposal} carries {@code key} at all. */
	protected boolean storedHasKey(UUID proposal, String key) {
		return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
				"SELECT jsonb_exists(record_data, ?) FROM rearm.vex_statement_proposals WHERE uuid = ?", Boolean.class, key, proposal));
	}
}
