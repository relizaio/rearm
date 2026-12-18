/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.AnalysisScope;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.ArtifactService;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.LicenseStatus;
import io.reliza.service.SafetyContextService;
import io.reliza.service.SbomComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared fixture of the SafetyContextDataFetcher GraphQL tests: a real organization, one component
 * with releases r1 (1.0.0) and r2 (1.0.1) on main, users created with real grants, rows written
 * through SafetyContextService, and r2's inventory mocked. Queries run through the DGS executor with
 * a JWT context installed on an empty SecurityContext.
 */
@SpringBootTest(classes = {App.class})
abstract class SafetyContextDataFetcherTestBase {

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	static final String PUMP = "pkg:generic/acme/pump@1.0.0";
	static final String PUMP_NEXT = "pkg:generic/acme/pump@1.1.0";
	static final String TLS = "pkg:generic/acme/tls@1.0.0";
	static final String TLS_NEXT = "pkg:generic/acme/tls@2.0.0";

	@MockitoSpyBean UserService userService;
	@MockitoSpyBean SharedReleaseService sharedReleaseService;
	// The same spies, under the same names, in every base with this mock set, so that their classes share one
	// Spring context (the cache key holds every bean override, field name included):
	// SafetyContextDataFetcherTestBase, SafetyContextImportAuthorityTestBase, SafetyContextReleaseViewTestBase.
	// An unstubbed spy runs the real bean.
	@MockitoSpyBean ArtifactService artifactService;
	@MockitoBean SbomComponentService sbomComponentService;
	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired SafetyContextService safetyContextService;
	@Autowired ComponentService componentService;
	@Autowired BranchService branchService;
	@Autowired OssReleaseService ossReleaseService;
	@Autowired LicenseStatus licenseStatus;

	private boolean wasSealed;
	private boolean wasLicensed;
	Organization org;
	UUID component;
	UUID r1;
	UUID r2;

	@BeforeEach
	void operational() throws Exception {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
		org = testInitializer.obtainOrganization();
		component = componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name("safe2-" + UUID.randomUUID()).type(ComponentType.COMPONENT)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		Branch main = branchService.findBranchByName(component, "main", true, WU).get();
		r1 = release(main, "1.0.0");
		r2 = release(main, "1.0.1");
		Map<UUID, String> inventory = new LinkedHashMap<>();
		inventory.put(UUID.randomUUID(), PUMP_NEXT);
		inventory.put(UUID.randomUUID(), TLS_NEXT);
		when(sbomComponentService.resolveReleaseComponentPurls(r2))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org.getUuid(), inventory, Map.of(), false, 0));
	}

	@AfterEach
	void restore() {
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	UUID release(Branch b, String version) throws Exception {
		return ossReleaseService.createRelease(ReleaseDto.builder().component(component).branch(b.getUuid())
			.org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
			.version(version).build(), WU).getUuid();
	}

	/** A user of the org with no grant. */
	User member() throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		return userService.createUser("Safe2 " + tag, "safe2-" + tag + "@safety-context.io", true,
			List.of(org.getUuid()), "safe2-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
	}

	/** Adds a READ_ONLY grant with {@code functions} on (scope, object). */
	void grant(User u, PermissionScope scope, UUID object, List<PermissionFunction> functions) {
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, PermissionType.READ_ONLY,
			functions, null, WU);
	}

	UserData reload(User u) {
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** A user with one READ_ONLY RESOURCE and FINDING_ANALYSIS_READ grant on (scope, object). */
	UserData user(PermissionScope scope, UUID object) throws Exception {
		User u = member();
		grant(u, scope, object, List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ));
		return reload(u);
	}

	<T extends SafetyContextData> T fill(T d, AnalysisScope scope, UUID scopeUuid, UUID releaseUuid, String purl,
			String asset, String level, int rank) {
		d.setUuid(UUID.randomUUID());
		d.setOrg(org.getUuid());
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setComponentPurl(purl);
		d.setSchemeKey("IEC-62304");
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId(asset);
		d.setLevelRaw(level);
		d.setLevelNormalized(level);
		d.setLevelRank(rank);
		d.setLevelNote(LevelNote.OK);
		d.setReleaseUuid(releaseUuid);
		d.setReleaseComponent(component);
		d.setSourceAssertionJson("{}");
		d.setSourceAssertionHash(UUID.randomUUID().toString());
		return d;
	}

	SafetyContextRecordData record(AnalysisScope scope, UUID scopeUuid, UUID releaseUuid, String purl, String asset,
			String level, int rank, UUID compared, ComparedWith comparedWith) {
		SafetyContextRecordData d = fill(new SafetyContextRecordData(), scope, scopeUuid, releaseUuid, purl, asset, level, rank);
		d.setAcceptedVia(AcceptedVia.AUTO_SELF);
		d.setAcceptedAt(Instant.now());
		d.setComparedRecordUuid(compared);
		d.setComparedWith(comparedWith);
		d.setLevelChange(comparedWith == null ? LevelChange.NEW : LevelChange.UPGRADE);
		return safetyContextService.saveRecord(d, WU);
	}

	ExecutionResult as(UserData user, String query) {
		return as(user, query, Map.of("o", org.getUuid().toString(), "r", r2.toString()));
	}

	ExecutionResult as(UserData user, String query, Map<String, Object> vars) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe2-safety-context").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		return dgsQueryExecutor.execute(query, vars);
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> rows(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (List<Map<String, Object>>) ((Map<String, Object>) r.getData()).get(field);
	}

	static Map<String, Object> byUuid(List<Map<String, Object>> rows, UUID uuid, Boolean carried) {
		return rows.stream().filter(m -> uuid.toString().equals(m.get("uuid"))
			&& (carried == null || carried.equals(m.get("carried")))).findFirst().orElseThrow(() -> new AssertionError(rows));
	}
}
