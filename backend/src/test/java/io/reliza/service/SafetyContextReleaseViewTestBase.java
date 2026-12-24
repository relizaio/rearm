/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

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
import io.reliza.model.ParentRelease;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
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
import io.reliza.model.dto.SafetyContextRedaction;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Shared fixture of the SAFE-4b release view tests (architecture 3.11, 4.2): a real organization,
 * real components (PRODUCT and COMPONENT), releases with real parent releases, records written
 * through {@link SafetyContextService#saveRecord}, users with real grants, and each release's
 * inventory mocked per release uuid. Queries run through the DGS executor with a JWT context
 * installed on an empty SecurityContext.
 *
 * <p>{@link #world()} builds world W of architecture 3.11; {@link #pump()} the two-component
 * product of i1.
 */
@SpringBootTest(classes = {App.class})
abstract class SafetyContextReleaseViewTestBase {

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	static final String IEC = "IEC-62304";
	static final List<PermissionFunction> FAR = List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ);
	static final List<PermissionFunction> RESOURCE_ONLY = List.of(PermissionFunction.RESOURCE);

	static final String FW = "pkg:generic/acme/infusion-fw@1.0.0";
	static final String LIB = "pkg:generic/acme/shared-lib@1.0.0";
	static final String SHELL = "pkg:generic/acme/ui-shell@1.0.0";
	static final String ALARM = "pkg:generic/acme/alarm-engine@1.0.0";
	static final String VIEWER = "pkg:generic/acme/archive-viewer@1.0.0";

	/** Every entry field the view tests read, so a serialized response shows whatever leaked. */
	static final String ENTRY = "{ uuid kind org recordStatus scope scopeUuid componentPurl schemeKey assetRefId levelRaw "
		+ "levelNormalized levelRank overridesScope overridesLevel overridesRecordUuid carried shownForPurl "
		+ "componentMostConservative acceptedVia sourceRedacted "
		+ "appliesToRelease appliesToReleaseVersion appliesToComponent appliesToComponentName appliesToReleaseArchived "
		+ String.join(" ", SafetyContextRedaction.SOURCE_FIELDS) + " }";
	static final String VIEW = "query($o: ID!, $r: ID!, $l: Int) { getSafetyContextReleaseView(org: $o, release: $r, limit: $l) "
		+ "{ release productView totalRows constituentReleaseCount evaluatedReleaseCount hiddenReleaseCount hiddenLevelCount "
		+ "pendingInventoryReleaseCount notAnalysableInventoryReleaseCount complete incompleteReasons "
		+ "inventoryComponentCount undeclaredComponentCount selfComponentCount selfUndeclaredComponentCount releaseCreatedAt "
		+ "summary { schemeKey level levelRank releaseCount recordCount fromCarriedOnly unrankedLevels fromOwnEntryOnly } "
		+ "rows " + ENTRY + " } }";
	static final String RECORDS = "query($o: ID!, $r: ID!, $l: Int) { getSafetyContextRecordsByRelease(org: $o, release: $r, "
		+ "limit: $l) " + ENTRY + " }";

	@MockitoSpyBean UserService userService;
	// The same spies, under the same names, in every base with this mock set, so that their classes share one
	// Spring context (the cache key holds every bean override, field name included):
	// SafetyContextDataFetcherTestBase, SafetyContextImportAuthorityTestBase, SafetyContextReleaseViewTestBase.
	// An unstubbed spy runs the real bean.
	@MockitoSpyBean ArtifactService artifactService;
	@MockitoSpyBean SharedReleaseService sharedReleaseService;
	@MockitoBean SbomComponentService sbomComponentService;
	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired SafetyContextService safetyContextService;
	@Autowired SafetyContextReleaseViewService releaseViewService;
	@Autowired AuthorizationService authorizationService;
	@Autowired ComponentService componentService;
	@Autowired BranchService branchService;
	@Autowired OssReleaseService ossReleaseService;
	@Autowired ReleaseRepository releaseRepository;
	@Autowired LicenseStatus licenseStatus;

	private boolean wasSealed;
	private boolean wasLicensed;
	Organization org;
	/** The named user who accepted every record by hand. */
	User acceptor;

	@BeforeEach
	void operational() throws Exception {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
		org = testInitializer.obtainOrganization();
		acceptor = member();
	}

	@AfterEach
	void restore() {
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	// ---- fixture builders ---------------------------------------------------------------------

	UUID component(String name, ComponentType type) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name(name + "-" + UUID.randomUUID()).type(type)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
	}

	Branch branch(UUID component, String name) throws Exception {
		return branchService.findBranchByName(component, name, true, WU).orElseThrow();
	}

	/** A release of {@code component} on {@code branch} with {@code parents}, re-read light. */
	ReleaseData release(UUID component, Branch branch, String version, ReleaseStatus status, UUID... parents)
			throws Exception {
		List<ParentRelease> parentReleases = new ArrayList<>();
		for (UUID p : parents) parentReleases.add(ParentRelease.minimalParentReleaseFactory(p, null));
		UUID uuid = ossReleaseService.createRelease(ReleaseDto.builder().component(component).branch(branch.getUuid())
			.org(org.getUuid()).version(version).status(status).lifecycle(ReleaseLifecycle.ASSEMBLED)
			.parentReleases(parentReleases).build(), WU).getUuid();
		ReleaseData rd = sharedReleaseService.getReleaseDataLight(uuid, org.getUuid()).orElseThrow();
		assertEquals(status, rd.getStatus(), "fixture release status");
		return rd;
	}

	ReleaseData release(UUID component, String version, UUID... parents) throws Exception {
		return release(component, branch(component, "main"), version, ReleaseStatus.ACTIVE, parents);
	}

	/** Mocks the inventory of {@code rd}. */
	void inventory(ReleaseData rd, boolean reconcilePending, String... purls) {
		inventory(rd, reconcilePending, 0, purls);
	}

	/** Mocks the inventory of {@code rd} with {@code notAnalysable} BOM documents left unread (SAFE-36). */
	void inventory(ReleaseData rd, boolean reconcilePending, int notAnalysable, String... purls) {
		Map<UUID, String> inv = new LinkedHashMap<>();
		for (String p : purls) inv.put(UUID.randomUUID(), p);
		when(sbomComponentService.resolveReleaseComponentPurls(rd.getUuid()))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org.getUuid(), inv, Map.of(), reconcilePending,
				notAnalysable));
	}

	void inventory(ReleaseData rd, String... purls) {
		inventory(rd, false, purls);
	}

	/**
	 * Mocks the inventory of {@code rd} with one canonical artifact of its own, and
	 * {@link SbomComponentService#ownRootCanonicalPurls} for that artifact: {@code root}, or nothing when
	 * null (SAFE-69). Returns the artifact set.
	 */
	Set<UUID> inventoryWithRoot(ReleaseData rd, boolean reconcilePending, String root, String... purls) {
		Map<UUID, String> inv = new LinkedHashMap<>();
		for (String p : purls) inv.put(UUID.randomUUID(), p);
		Set<UUID> artifacts = Set.of(UUID.randomUUID());
		when(sbomComponentService.resolveReleaseComponentPurls(rd.getUuid()))
			.thenReturn(new SbomComponentService.ReleaseComponentPurls(org.getUuid(), inv, Map.of(), reconcilePending,
				0, artifacts));
		when(sbomComponentService.ownRootCanonicalPurls(org.getUuid(), artifacts))
			.thenReturn(root == null ? Set.of() : Set.of(root));
		return artifacts;
	}

	Set<UUID> inventoryWithRoot(ReleaseData rd, String root, String... purls) {
		return inventoryWithRoot(rd, false, root, purls);
	}

	/** An ACTIVE IEC-62304 record accepted by hand by {@link #acceptor}, uploaded on {@code on}. */
	SafetyContextRecordData record(AnalysisScope scope, UUID scopeUuid, ReleaseData on, String purl, String asset,
			String level, int rank) {
		return record(scope, scopeUuid, on, purl, asset, level, rank, d -> { });
	}

	/** {@link #record} with {@code before} applied to the data right before it is saved. */
	SafetyContextRecordData record(AnalysisScope scope, UUID scopeUuid, ReleaseData on, String purl, String asset,
			String level, int rank, Consumer<SafetyContextRecordData> before) {
		SafetyContextRecordData d = new SafetyContextRecordData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(org.getUuid());
		d.setScope(scope);
		d.setScopeUuid(scopeUuid);
		d.setComponentPurl(purl);
		d.setSchemeKey(IEC);
		d.setBlueprintRefId("bp-1");
		d.setAssetRefId(asset);
		d.setLevelRaw(level);
		d.setLevelNormalized(level);
		d.setLevelRank(rank);
		d.setLevelNote(LevelNote.OK);
		d.setReleaseUuid(on.getUuid());
		d.setReleaseComponent(on.getComponent());
		d.setSourceAssertionJson("{}");
		d.setSourceAssertionHash(UUID.randomUUID().toString());
		d.setDocSerialNumber("urn:uuid:" + UUID.randomUUID());
		d.setAcceptedVia(AcceptedVia.MANUAL);
		d.setAcceptedBy(acceptor.getUuid());
		d.setAcceptComment("reviewed");
		d.setAcceptedAt(Instant.now());
		d.setLevelChange(LevelChange.NEW);
		before.accept(d);
		return safetyContextService.saveRecord(d, WU);
	}

	/** World W of architecture 3.11. */
	final class World {
		UUID productP, compC1, compA2, compNp, compB3, compA5;
		Branch hotfix;
		ReleaseData p1, c1, c1h, a2, np1, b3, a5;
		UUID x4;
		SafetyContextRecordData orgB, rC, rH, rB3, rA5, rA2;

		/** Constituents in the order of 3.11: p1, b3, a5, c1, c1h, np1, a2. */
		List<ReleaseData> order() {
			return List.of(p1, b3, a5, c1, c1h, np1, a2);
		}
	}

	World world() throws Exception {
		World w = new World();
		w.productP = component("Infusion pump", ComponentType.PRODUCT);
		w.compC1 = component("Infusion firmware", ComponentType.COMPONENT);
		w.compA2 = component("UI shell", ComponentType.COMPONENT);
		w.compNp = component("Monitor module", ComponentType.PRODUCT);
		w.compB3 = component("Alarm engine", ComponentType.COMPONENT);
		w.compA5 = component("Archive viewer", ComponentType.COMPONENT);
		w.hotfix = branch(w.compC1, "hotfix");

		w.c1 = release(w.compC1, "1.0.0");
		w.c1h = release(w.compC1, w.hotfix, "1.0.1", ReleaseStatus.ACTIVE);
		w.a2 = release(w.compA2, "1.0.0");
		w.b3 = release(w.compB3, "1.0.0");
		w.a5 = release(w.compA5, branch(w.compA5, "main"), "1.0.0", ReleaseStatus.ARCHIVED);
		w.x4 = release(w.compA5, "0.9.0").getUuid();
		w.np1 = release(w.compNp, "1.0.0", w.b3.getUuid(), w.c1.getUuid(), w.c1h.getUuid());
		w.p1 = release(w.productP, "1.0.0", w.c1.getUuid(), w.a2.getUuid(), w.np1.getUuid(), w.x4, w.a5.getUuid());
		releaseRepository.deleteById(w.x4);
		assertTrue(sharedReleaseService.getReleaseDataLight(w.x4, org.getUuid()).isEmpty(), "x4 is deleted");

		inventory(w.c1, FW, LIB);
		inventory(w.c1h, FW, LIB);
		inventory(w.a2, SHELL, LIB);
		inventory(w.b3, ALARM);
		inventory(w.a5, VIEWER);
		inventory(w.np1, ALARM, FW, LIB);
		inventory(w.p1, FW, LIB, SHELL, ALARM, VIEWER);

		w.orgB = record(AnalysisScope.ORG, org.getUuid(), w.c1, LIB, "lib", "Class B", 1);
		w.rC = record(AnalysisScope.COMPONENT, w.compC1, w.c1, FW, "fw", "Class C", 2);
		w.rH = record(AnalysisScope.BRANCH, w.hotfix.getUuid(), w.c1h, FW, "fw", "Class C", 2);
		w.rB3 = record(AnalysisScope.COMPONENT, w.compB3, w.b3, ALARM, "alarm", "Class B", 1);
		w.rA5 = record(AnalysisScope.COMPONENT, w.compA5, w.a5, VIEWER, "viewer", "Class A", 0);
		w.rA2 = record(AnalysisScope.COMPONENT, w.compA2, w.a2, SHELL, "shell", "Class A", 0);
		return w;
	}

	/** The product of i1: p1 with c1 ("Firmware", Class C) and a2 ("Shell", Class A). */
	final class Pump {
		UUID product, firmware, shell;
		ReleaseData p1, c1, a2;
		SafetyContextRecordData rC, rA;
	}

	Pump pump() throws Exception {
		Pump p = new Pump();
		p.product = component("Pump", ComponentType.PRODUCT);
		p.firmware = component("Firmware", ComponentType.COMPONENT);
		p.shell = component("Shell", ComponentType.COMPONENT);
		p.c1 = release(p.firmware, "1.0.0");
		p.a2 = release(p.shell, "2.0.0");
		p.p1 = release(p.product, "3.0.0", p.c1.getUuid(), p.a2.getUuid());
		inventory(p.c1, FW);
		inventory(p.a2, SHELL);
		inventory(p.p1, FW, SHELL);
		p.rC = record(AnalysisScope.COMPONENT, p.firmware, p.c1, FW, "fw", "Class C", 2);
		p.rA = record(AnalysisScope.COMPONENT, p.shell, p.a2, SHELL, "shell", "Class A", 0);
		return p;
	}

	// ---- users --------------------------------------------------------------------------------

	/** A user of the org with no grant. */
	User member() throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		return userService.createUser("Safe4b " + tag, "safe4b-" + tag + "@safety-view.io", true,
			List.of(org.getUuid()), "safe4b-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
	}

	void grant(User u, PermissionScope scope, UUID object, PermissionType type, List<PermissionFunction> functions) {
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type, functions, null, WU);
	}

	void grant(User u, PermissionScope scope, UUID object, List<PermissionFunction> functions) {
		grant(u, scope, object, PermissionType.READ_ONLY, functions);
	}

	UserData reload(User u) {
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** A user with one READ_ONLY RESOURCE and FINDING_ANALYSIS_READ grant on (scope, object). */
	UserData user(PermissionScope scope, UUID object) throws Exception {
		User u = member();
		grant(u, scope, object, FAR);
		return reload(u);
	}

	UserData orgReader() throws Exception {
		return user(PermissionScope.ORGANIZATION, org.getUuid());
	}

	// ---- queries ------------------------------------------------------------------------------

	ExecutionResult as(UserData user, String query, ReleaseData release) {
		return as(user, query, release.getUuid());
	}

	ExecutionResult as(UserData user, String query, UUID release) {
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("o", org.getUuid().toString());
		vars.put("r", release.toString());
		vars.put("l", 500);
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe4b-safety-view").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		return dgsQueryExecutor.execute(query, vars);
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> data(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get(field);
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> list(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (List<Map<String, Object>>) ((Map<String, Object>) r.getData()).get(field);
	}

	Map<String, Object> view(UserData user, ReleaseData release) {
		return data(as(user, VIEW, release), "getSafetyContextReleaseView");
	}

	List<Map<String, Object>> records(UserData user, ReleaseData release) {
		return list(as(user, RECORDS, release), "getSafetyContextRecordsByRelease");
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> rows(Map<String, Object> view) {
		return (List<Map<String, Object>>) view.get("rows");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> summary(Map<String, Object> view, String scheme) {
		return ((List<Map<String, Object>>) view.get("summary")).stream().filter(s -> scheme.equals(s.get("schemeKey")))
			.findFirst().orElseThrow(() -> new AssertionError(view.get("summary")));
	}

	/** (appliesToRelease, uuid) of each row, in order. */
	static List<String> keys(List<Map<String, Object>> rows) {
		return rows.stream().map(m -> m.get("appliesToRelease") + "/" + m.get("uuid")).toList();
	}

	/**
	 * The rows the view must hold for the visible constituents {@code visible}, in their order:
	 * each constituent's own view ({@link SafetyContextService#appliedFor}) in {@code applied()}
	 * order, as (appliesToRelease, uuid).
	 */
	List<String> expected(List<ReleaseData> visible) {
		List<String> out = new ArrayList<>();
		for (ReleaseData n : visible) {
			for (var level : safetyContextService.appliedFor(org.getUuid(), n, false).levels()) {
				out.add(n.getUuid() + "/" + level.record().getUuid());
			}
		}
		return out;
	}

	static long count(List<Map<String, Object>> rows, ReleaseData n) {
		return rows.stream().filter(m -> n.getUuid().toString().equals(m.get("appliesToRelease"))).count();
	}

	static void assertCounts(Map<String, Object> view, int hiddenReleases, int hiddenLevels, boolean complete,
			List<String> reasons) {
		assertEquals(hiddenReleases, view.get("hiddenReleaseCount"), "hiddenReleaseCount");
		assertEquals(hiddenLevels, view.get("hiddenLevelCount"), "hiddenLevelCount");
		assertEquals(complete, view.get("complete"), "complete");
		assertEquals(reasons, view.get("incompleteReasons"), "incompleteReasons");
		// SAFE-36 v4: a view without the reason counts no release whose SBOM could not be analysed.
		if (!reasons.contains("INVENTORY_NOT_ANALYSABLE")) {
			assertEquals(0, view.get("notAnalysableInventoryReleaseCount"), "notAnalysableInventoryReleaseCount");
		}
	}

	static void assertSummary(Map<String, Object> view, String level, int releaseCount, int recordCount) {
		Map<String, Object> s = summary(view, IEC);
		assertEquals(level, s.get("level"), "summary level");
		assertEquals(releaseCount, s.get("releaseCount"), "summary releaseCount");
		assertEquals(recordCount, s.get("recordCount"), "summary recordCount");
	}
}
