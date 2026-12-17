/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.CommonVariables.ProgrammaticType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportMode;
import io.reliza.model.Organization;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.SafetyContextImportTestBase.Asset;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;
import tools.jackson.core.type.TypeReference;

/**
 * Shared world of the SAFE-8 reviewer-decision tests (decision context, bulk reject, undo): real
 * organizations, components, releases and users with real grants; the release inventory and the
 * import's scope targets are mocked. Uploads run through the real import handler; GraphQL calls run
 * through the DGS executor with a JWT context installed on an empty SecurityContext.
 */
@SpringBootTest(classes = {App.class})
abstract class SafetyContextReviewTestBase {

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	static final String PUMP = "pkg:generic/acme/acme-pump-firmware@3.2.0";
	static final String PUMP_NEXT = "pkg:generic/acme/acme-pump-firmware@3.3.0";
	static final String TLS = "pkg:maven/com.globex/globex-tls@1.4.2";
	static final List<PermissionFunction> READ = List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
	static final List<PermissionFunction> READ_WRITE = List.of(PermissionFunction.RESOURCE,
		PermissionFunction.FINDING_ANALYSIS_READ, PermissionFunction.FINDING_ANALYSIS_WRITE);

	static final String BULK = """
		mutation($o: ID!, $s: SafetyContextRejectSelection!, $r: String!) {
		  rejectSafetyContextProposals(org: $o, selection: $s, reason: $r) {
		    rejected alreadyDecided notPermitted notFound restored batch rows { uuid outcome status } } }""";

	@MockitoSpyBean UserService userService;
	@MockitoSpyBean AuditService auditService;
	// The same spies, under the same names, in every base with this mock set, so that their classes share one
	// Spring context (the cache key holds every bean override, field name included):
	// SafetyContextImportTestBase, SafetyContextReviewTestBase.
	// An unstubbed spy runs the real bean.
	@MockitoSpyBean SharedReleaseService sharedReleaseService;
	@MockitoBean SbomComponentService sbomComponentService;
	@MockitoBean ScopeTargetResolver scopeTargetResolver;
	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired SafetyContextService service;
	@Autowired SafetyContextImportService handler;
	@Autowired SafetyContextImportWriter writer;
	@Autowired ComponentService componentService;
	@Autowired BranchService branchService;
	@Autowired OssReleaseService ossReleaseService;
	@Autowired AuthorizationService authorizationService;
	@Autowired LicenseStatus licenseStatus;
	@Autowired JdbcTemplate jdbc;

	private boolean wasSealed;
	private boolean wasLicensed;

	@BeforeEach
	void operational() {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	/** One organization with one component and its main branch. */
	final class World {
		final Organization org;
		final UUID orgUuid;
		final UUID component;
		final Branch main;

		World() throws Exception {
			org = testInitializer.obtainOrganization();
			orgUuid = org.getUuid();
			component = component(orgUuid);
			main = branchService.findBranchByName(component, "main", true, WU).get();
		}

		/** Another component of this org, with a main branch. */
		UUID component(UUID ofOrg) throws Exception {
			return componentService.createComponent(CreateComponentDto.builder()
				.organization(ofOrg).name("safe8-" + UUID.randomUUID()).type(ComponentType.COMPONENT)
				.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		}

		/** A release of {@link #component} whose inventory holds {@code purls}. */
		ReleaseData release(String version, String... purls) throws Exception {
			return release(component, main, version, purls);
		}

		ReleaseData release(UUID ofComponent, Branch onBranch, String version, String... purls) throws Exception {
			UUID r = ossReleaseService.createRelease(ReleaseDto.builder().component(ofComponent).branch(onBranch.getUuid())
				.org(orgUuid).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
				.version(version).build(), WU).getUuid();
			Map<UUID, String> inventory = new LinkedHashMap<>();
			for (String purl : purls) inventory.put(UUID.randomUUID(), purl);
			when(sbomComponentService.releaseHasSbomComponents(r, orgUuid)).thenReturn(true);
			when(sbomComponentService.resolveReleaseComponentPurls(r))
				.thenReturn(new SbomComponentService.ReleaseComponentPurls(orgUuid, inventory, Map.of(), false, 0));
			return sharedReleaseService.getReleaseData(r, orgUuid).orElseThrow();
		}

		/** The main branch of another component of this org. */
		Branch mainOf(UUID ofComponent) throws Exception {
			return branchService.findBranchByName(ofComponent, "main", true, WU).get();
		}

		/** A user of this org with no grant. */
		User member() throws Exception {
			String tag = UUID.randomUUID().toString().substring(0, 8);
			return userService.createUser("Safe8 " + tag, "safe8-" + tag + "@safety-context.io", true,
				List.of(orgUuid), "safe8-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		}

		/** A grant on (scope, object): READ_WRITE when {@code functions} include FINDING_ANALYSIS_WRITE. */
		void grant(User u, PermissionScope scope, UUID object, List<PermissionFunction> functions) {
			PermissionType type = functions.contains(PermissionFunction.FINDING_ANALYSIS_WRITE)
				? PermissionType.READ_WRITE : PermissionType.READ_ONLY;
			userService.setUserPermission(u.getUuid(), orgUuid, scope, object, type, functions, null, WU);
		}

		/** A user of this org with one grant on (scope, object). */
		UserData user(PermissionScope scope, UUID object, List<PermissionFunction> functions) throws Exception {
			User u = member();
			grant(u, scope, object, functions);
			return reload(u);
		}

		/** A user with read and write at ORGANIZATION scope. */
		UserData orgWriter() throws Exception {
			return user(PermissionScope.ORGANIZATION, orgUuid, READ_WRITE);
		}

		/**
		 * Uploads {@code json} on {@code on} as {@code wu}, staging at each of {@code targets} (scope
		 * and target uuid). {@code authority} decides whether levels may take effect.
		 */
		ImportSummary upload(ReleaseData on, String json, ImportAuthority authority, WhoUpdated wu,
				MatchCandidate... targets) throws Exception {
			return upload(on, json, authority, null, wu, targets);
		}

		/** As {@link #upload(ReleaseData, String, ImportAuthority, WhoUpdated, MatchCandidate...)} with an import mode (null: the default). */
		ImportSummary upload(ReleaseData on, String json, ImportAuthority authority, ImportMode mode, WhoUpdated wu,
				MatchCandidate... targets) throws Exception {
			when(scopeTargetResolver.targets(eq(orgUuid), any(), any(), eq(on.getUuid()))).thenReturn(List.of(targets));
			ArtifactDto dto = ArtifactDto.builder().importScope(targets[0].scope()).importMode(mode).build();
			ImportSummary s = handler.dispatch(UUID.randomUUID(), dto, on, ImportOrigin.of(ArtifactBelongsTo.RELEASE, on,
				null, Set.of()), json.getBytes(StandardCharsets.UTF_8), authority, wu);
			assertEquals(s.getStatementsTotal(), s.getProposalsCreated() + s.getProposalsAutoAccepted()
				+ s.getProposalsAutoRejected() + s.getStatementsUnchanged() + s.getStatementsErrored(), "summary invariant");
			return s;
		}

		/** Uploads at COMPONENT scope of {@link #component} with no Finding Analysis write: every level stages. */
		ImportSummary stageUpload(ReleaseData on, String json, WhoUpdated wu) throws Exception {
			return upload(on, json, ImportAuthority.NONE, wu, new MatchCandidate(AnalysisScope.COMPONENT, on.getComponent()));
		}

		/** A PENDING proposal stored directly at (scope, scopeUuid), uploaded on {@code release}. */
		SafetyContextProposalData pending(AnalysisScope scope, UUID scopeUuid, UUID release) {
			SafetyContextProposalData d = new SafetyContextProposalData();
			d.setUuid(UUID.randomUUID());
			d.setOrg(orgUuid);
			d.setScope(scope);
			d.setScopeUuid(scopeUuid);
			d.setComponentPurl("pkg:generic/acme/fw-" + UUID.randomUUID().toString().substring(0, 8) + "@1.0.0");
			d.setSchemeKey("IEC-62304");
			d.setBlueprintRefId("bp-1");
			d.setAssetRefId("asset-" + UUID.randomUUID());
			d.setLevelRaw("Class B");
			d.setLevelNormalized("Class B");
			d.setLevelRank(2);
			d.setLevelNote(LevelNote.OK);
			d.setReleaseUuid(release);
			d.setLineageKey("lineage-" + UUID.randomUUID());
			d.setSourceAssertionHash(UUID.randomUUID().toString());
			d.setSourceAssertionJson("{}");
			d.setSourceArtifact(UUID.randomUUID());
			d.setSourceDocumentHash(UUID.randomUUID().toString());
			d.setStatus(ProposalStatus.PENDING);
			return service.saveProposal(d, WU);
		}
	}

	UserData reload(User u) {
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** {@code user} answering true to isGlobalAdmin (no global admin row is written). */
	static UserData asAdmin(UserData user) {
		UserData admin = spy(user);
		doReturn(true).when(admin).isGlobalAdmin();
		return admin;
	}

	/** A MANUAL WhoUpdated of a fresh uploader uuid (one uploader, one lineage per binding). */
	static WhoUpdated uploader() {
		return WhoUpdated.getWhoUpdated(ProgrammaticType.MANUAL, UUID.randomUUID(), "127.0.0.1");
	}

	ExecutionResult as(UserData user, String query, Map<String, Object> vars) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe8-safety-context").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		return dgsQueryExecutor.execute(query, vars);
	}

	/** Multi-select bulk reject of {@code uuids} in {@code org}. */
	ExecutionResult rejectSelected(UserData user, UUID org, String reason, UUID... uuids) {
		List<String> ids = new ArrayList<>();
		for (UUID u : uuids) ids.add(u.toString());
		return as(user, BULK, Map.of("o", org.toString(), "s", Map.of("proposals", ids), "r", reason));
	}

	/** Document-mode bulk reject (the undo of that upload). */
	ExecutionResult rejectDocument(UserData user, UUID org, UUID artifact, String hash, String reason) {
		return as(user, BULK, Map.of("o", org.toString(),
			"s", Map.of("sourceArtifact", artifact.toString(), "sourceDocumentHash", hash), "r", reason));
	}

	/** The successful result of a bulk reject call. */
	@SuppressWarnings("unchecked")
	static Map<String, Object> result(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get("rejectSafetyContextProposals");
	}

	/** uuid to outcome of a bulk reject result. */
	@SuppressWarnings("unchecked")
	static Map<UUID, String> outcomes(Map<String, Object> result) {
		Map<UUID, String> out = new HashMap<>();
		for (Map<String, Object> row : (List<Map<String, Object>>) result.get("rows")) {
			assertTrue(out.put(UUID.fromString((String) row.get("uuid")), (String) row.get("outcome")) == null,
				"one row per uuid: " + result);
		}
		return out;
	}

	/** The five counts, in the order rejected, alreadyDecided, notPermitted, notFound, restored. */
	static List<Integer> counts(Map<String, Object> result) {
		return List.of((Integer) result.get("rejected"), (Integer) result.get("alreadyDecided"),
			(Integer) result.get("notPermitted"), (Integer) result.get("notFound"), (Integer) result.get("restored"));
	}

	SafetyContextProposalData stored(UUID proposal) {
		return service.getProposal(proposal).orElseThrow();
	}

	int revision(UUID proposal) {
		return jdbc.queryForObject("SELECT revision FROM rearm.safety_context_proposals WHERE uuid = ?", Integer.class,
			proposal);
	}

	/** The stored record_data of a proposal, key by key. */
	Map<String, Object> recordData(UUID proposal) {
		String json = jdbc.queryForObject("SELECT record_data::text FROM rearm.safety_context_proposals WHERE uuid = ?",
			String.class, proposal);
		return Utils.OM.readValue(json, new TypeReference<Map<String, Object>>() {});
	}

	int auditRows(UUID entity) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.audit WHERE entity_uuid = ?", Integer.class, entity);
	}

	/** The record_data of the newest audit row of {@code entity}. */
	Map<String, Object> newestAudit(UUID entity) {
		String json = jdbc.queryForObject("SELECT revision_record_data::text FROM rearm.audit WHERE entity_uuid = ? "
			+ "ORDER BY revision DESC LIMIT 1", String.class, entity);
		return Utils.OM.readValue(json, new TypeReference<Map<String, Object>>() {});
	}

	/** Every proposal stored on {@code release}, any status. */
	List<SafetyContextProposalData> proposalsOn(UUID org, UUID release) {
		return service.listProposalsForRelease(org, release, 500, 0);
	}

	long pendingOn(UUID org, UUID release) {
		return service.countPending(org, release);
	}

	static String doc(List<Asset> assets) {
		return SafetyContextImportTestBase.doc(assets);
	}

	/** One IEC 62304 asset on {@code purl}. */
	static Asset asset(String refId, String purl, String level) {
		return new Asset(refId, "comp-" + refId, purl, "IEC-62304", level);
	}
}
