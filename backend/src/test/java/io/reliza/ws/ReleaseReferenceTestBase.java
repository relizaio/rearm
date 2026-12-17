/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Branch;
import io.reliza.model.BranchData;
import io.reliza.model.BranchData.BranchType;
import io.reliza.model.BranchData.ChildComponent;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.BranchDto;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.LicenseStatus;
import io.reliza.service.ReleaseReferenceService;
import io.reliza.service.UserService;
import io.reliza.service.oss.OssReleaseService;
import io.reliza.ws.oss.TestInitializer;

/**
 * The shared rig of the release reference GraphQL tests (TPF-306, design section 4): an organization with a
 * document component D (a SPECIFICATION identifier) and a product P with semver releases, real grants by
 * COMPONENT permissions (never an organization grant), the mutations through the executor with only who is signed
 * in stubbed, and row reads by JDBC. Each test installs its own security context.
 */
@SpringBootTest(classes = {App.class})
abstract class ReleaseReferenceTestBase {

	static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	static final String LINK_FIELDS = "uuid org type status note createdDate createdBy archivedDate archivedBy"
			+ " source { uuid version lifecycle createdDate }"
			+ " sourceKind sourceBranch { uuid name type status } minLifecycle"
			+ " sourceComponent { uuid name type status documentIdentifiers { idType idValue } }"
			+ " targetComponent { uuid name type status documentIdentifiers { idType idValue } }"
			+ " targetMode targetRelease { uuid version lifecycle createdDate } targetRange rangeExtent"
			+ " scope { state tested total noOrder releases { uuid } }"
			+ " supersession supersededBy { uuid version lifecycle createdDate }";
	static final String CREATE = "mutation($i: ReleaseReferenceInput!) { createReleaseReference(input: $i) { "
			+ LINK_FIELDS + " } }";
	static final String ARCHIVE = "mutation($u: ID!) { archiveReleaseReference(uuid: $u) { " + LINK_FIELDS + " } }";

	static final String NOT_AUTHORIZED = "Not authorized";

	@MockitoSpyBean UserService userService;
	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired ComponentService componentService;
	@Autowired BranchService branchService;
	@Autowired OssReleaseService ossReleaseService;
	@Autowired ReleaseReferenceService releaseReferenceService;
	@Autowired LicenseStatus licenseStatus;
	@Autowired JdbcTemplate jdbc;

	private boolean wasSealed;
	private boolean wasLicensed;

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

	// ---------- the world ----------

	/**
	 * One organization; document component D with release d1; product P with releases 1.0.0, 1.5.0 and 2.0.0; a
	 * writer W with READ_WRITE on D and on P (two COMPONENT grants, no organization grant).
	 */
	record World(UUID org, UUID d, UUID d1, UUID p, UUID p100, UUID p150, UUID p200, UserData w) {}

	World world() throws RelizaException {
		UUID org = testInitializer.obtainOrganization().getUuid();
		UUID d = documentComponent(org, RearmIdentifierType.SPECIFICATION);
		UUID d1 = release(org, d, "1.0.0");
		UUID p = product(org);
		UUID p100 = release(org, p, "1.0.0");
		UUID p150 = release(org, p, "1.5.0");
		UUID p200 = release(org, p, "2.0.0");
		UserData w = user(org, Map.of(d, PermissionType.READ_WRITE, p, PermissionType.READ_WRITE));
		return new World(org, d, d1, p, p100, p150, p200, w);
	}

	static String suffix() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

	/** A component carrying one identifier of {@code type} (a SPECIFICATION one names a real specification). */
	UUID documentComponent(UUID org, RearmIdentifierType type) throws RelizaException {
		String value = RearmIdentifierType.SPECIFICATION == type ? RearmSpecificationType.ARCHITECTURE.name()
				: "tpf306-" + suffix();
		return componentService.createComponent(CreateComponentDto.builder()
				.name("tpf306-doc-" + suffix())
				.organization(org)
				.type(ComponentType.COMPONENT)
				.versionSchema("semver")
				.featureBranchVersioning("Branch.Micro")
				.identifiers(List.of(new RearmIdentifier(type, value)))
				.build(), WU).getUuid();
	}

	/** A component without identifiers. */
	UUID plainComponent(UUID org) throws RelizaException {
		return componentService.createComponent("tpf306-comp-" + suffix(), org, ComponentType.COMPONENT, "semver",
				"Branch.Micro", null, WU).getUuid();
	}

	/** A product whose version schema is semver. */
	UUID product(UUID org) throws RelizaException {
		return componentService.createComponent("tpf306-prod-" + suffix(), org, ComponentType.PRODUCT, "semver",
				"Branch.Micro", null, WU).getUuid();
	}

	/** A release of {@code component} on its base branch with a chosen version. */
	UUID release(UUID org, UUID component, String version) throws RelizaException {
		Branch base = branchService.getBaseBranchOfComponent(component).orElseThrow();
		return ossReleaseService.createRelease(ReleaseDto.builder()
				.component(component).branch(base.getUuid()).org(org)
				.version(version).status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.build(), WU).getUuid();
	}

	/** The base branch (or base feature set) of {@code component}. */
	UUID baseBranch(UUID component) {
		return branchService.getBaseBranchOfComponent(component).orElseThrow().getUuid();
	}

	/** A feature branch of {@code component}: a branch that can be archived, which the base one cannot. */
	UUID featureBranch(UUID component) throws RelizaException {
		return branchService.createBranch("tpf352-" + suffix(), component, BranchType.FEATURE, WU).getUuid();
	}

	/** A release of {@code component} on {@code branch} with a chosen version. */
	UUID releaseOn(UUID org, UUID component, UUID branch, String version) throws RelizaException {
		return ossReleaseService.createRelease(ReleaseDto.builder()
				.component(component).branch(branch).org(org)
				.version(version).status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.build(), WU).getUuid();
	}

	/** Adds {@code component} to the base feature set of {@code product}. */
	void bundle(UUID product, UUID component) throws RelizaException {
		Branch base = branchService.getBaseBranchOfComponent(product).orElseThrow();
		BranchData bd = BranchData.branchDataFromDbRecord(base);
		List<ChildComponent> deps = null != bd.getDependencies() ? new LinkedList<>(bd.getDependencies())
				: new LinkedList<>();
		deps.add(ChildComponent.builder().uuid(component)
				.branch(branchService.getBaseBranchOfComponent(component).map(Branch::getUuid).orElse(null))
				.status(StatusEnum.IGNORED).build());
		branchService.updateBranch(BranchDto.builder().uuid(bd.getUuid()).dependencies(deps).build(), WU);
	}

	/** A member of {@code org} with exactly these COMPONENT grants, and no organization grant. */
	UserData user(UUID org, Map<UUID, PermissionType> grants) throws RelizaException {
		String tag = suffix();
		User u = userService.createUser("TPF306 " + tag, "tpf306-" + tag + "@release-references.io", true,
				List.of(org), "tpf306-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		for (Map.Entry<UUID, PermissionType> g : grants.entrySet()) {
			userService.setUserPermission(u.getUuid(), org, PermissionScope.COMPONENT, g.getKey(), g.getValue(),
					List.of(PermissionFunction.RESOURCE), null, WU);
		}
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** Signs {@code u} in with a JWT in a context of its own. */
	void signInAs(UserData u) {
		doReturn(Optional.of(u)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("tpf-306-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
	}

	// ---------- calls ----------

	static Map<String, Object> pin(UUID sourceRelease, String type, UUID targetComponent, UUID targetRelease) {
		Map<String, Object> in = new LinkedHashMap<>();
		in.put("sourceRelease", sourceRelease.toString());
		in.put("type", type);
		in.put("targetComponent", targetComponent.toString());
		in.put("targetRelease", targetRelease.toString());
		return in;
	}

	static Map<String, Object> range(UUID sourceRelease, UUID targetComponent, String range) {
		Map<String, Object> in = new LinkedHashMap<>();
		in.put("sourceRelease", sourceRelease.toString());
		in.put("type", "DESCRIBES");
		in.put("targetComponent", targetComponent.toString());
		in.put("targetRange", range);
		return in;
	}

	/** The input of a branch pin (TPF-352): a DESCRIBES link from a branch, without a lifecycle. */
	static Map<String, Object> branchPin(UUID sourceBranch, UUID targetComponent, UUID targetRelease) {
		Map<String, Object> in = new LinkedHashMap<>();
		in.put("sourceBranch", sourceBranch.toString());
		in.put("type", "DESCRIBES");
		in.put("targetComponent", targetComponent.toString());
		in.put("targetRelease", targetRelease.toString());
		return in;
	}

	/** The input of a branch range (TPF-352), without a lifecycle. */
	static Map<String, Object> branchRange(UUID sourceBranch, UUID targetComponent, String range) {
		Map<String, Object> in = new LinkedHashMap<>();
		in.put("sourceBranch", sourceBranch.toString());
		in.put("type", "DESCRIBES");
		in.put("targetComponent", targetComponent.toString());
		in.put("targetRange", range);
		return in;
	}

	/** A service input from a branch (TPF-352). */
	static ReleaseReferenceInput branchInput(UUID sourceBranch, ReleaseReferenceMinLifecycle minLifecycle,
			ReleaseReferenceType type, UUID targetComponent, UUID targetRelease, String range, String note,
			UUID replaces) {
		return new ReleaseReferenceInput(null, sourceBranch, minLifecycle, type, targetComponent, targetRelease, range,
				note, replaces);
	}

	static Map<String, Object> with(Map<String, Object> in, String key, Object value) {
		Map<String, Object> out = new LinkedHashMap<>(in);
		out.put(key, value);
		return out;
	}

	ExecutionResult create(Map<String, Object> input) {
		Map<String, Object> vars = new HashMap<>();
		vars.put("i", input);
		return dgsQueryExecutor.execute(CREATE, vars);
	}

	ExecutionResult archive(UUID uuid) {
		return dgsQueryExecutor.execute(ARCHIVE, Map.of("u", uuid.toString()));
	}

	/** The answer of a call that must succeed. */
	@SuppressWarnings("unchecked")
	static Map<String, Object> data(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> answer = (Map<String, Object>) ((Map<String, Object>) r.getData()).get(field);
		assertTrue(null != answer, "an answer for " + field);
		return answer;
	}

	static UUID uuidOf(Map<String, Object> link) {
		return UUID.fromString((String) link.get("uuid"));
	}

	/** The message of the single error of a refused call. */
	static String onlyError(ExecutionResult r) {
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		return r.getErrors().get(0).getMessage();
	}

	/** The typed refusal of a refused create or archive; nothing else is allowed beside it. */
	static GraphQLError refusal(ExecutionResult r) {
		List<GraphQLError> refusals = r.getErrors().stream()
				.filter(e -> null != e.getExtensions() && "RELEASE_REFERENCE_REFUSED".equals(e.getExtensions().get("code")))
				.toList();
		assertEquals(1, refusals.size(), r.getErrors().toString());
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		return refusals.get(0);
	}

	static String reason(ExecutionResult r) {
		return (String) refusal(r).getExtensions().get("reason");
	}

	// ---------- rows ----------

	int rowsOfOrg(UUID org) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'org' = ?",
				Integer.class, org.toString());
	}

	Map<String, Object> row(UUID link) {
		return jdbc.queryForMap("SELECT revision, last_updated_date, record_data::text AS record"
				+ " FROM rearm.release_references WHERE uuid = ?", link);
	}

	String status(UUID link) {
		return jdbc.queryForObject("SELECT record_data->>'status' FROM rearm.release_references WHERE uuid = ?",
				String.class, link);
	}

	int revision(UUID link) {
		return jdbc.queryForObject("SELECT revision FROM rearm.release_references WHERE uuid = ?", Integer.class, link);
	}

	int auditRows(UUID entity) {
		return jdbc.queryForObject("SELECT count(*) FROM rearm.audit WHERE entity_uuid = ?", Integer.class, entity);
	}

	/** The {@code status} kept in each audit row of a link, oldest first. */
	List<String> auditedStatuses(UUID entity) {
		return jdbc.queryForList("SELECT revision_record_data->>'status' FROM rearm.audit WHERE entity_uuid = ?"
				+ " ORDER BY revision", String.class, entity);
	}

	/** What a link must not change on a branch: its revision, last update and record. */
	Map<String, Object> branchState(UUID branch) {
		return jdbc.queryForMap("SELECT revision, last_updated_date, record_data::text AS record"
				+ " FROM rearm.branches WHERE uuid = ?", branch);
	}

	/** One row written by JDBC, past every rule of the service; answers its uuid. */
	UUID insert(UUID org, String type, String status, UUID sourceRelease, UUID sourceComponent, UUID targetComponent,
			UUID targetRelease, String range) {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) VALUES (?, jsonb_strip_nulls("
				+ "jsonb_build_object('org', ?::text, 'type', ?::text, 'status', ?::text, 'sourceRelease', ?::text,"
				+ " 'sourceComponent', ?::text, 'targetComponent', ?::text, 'targetRelease', ?::text,"
				+ " 'targetRange', ?::text)))",
				uuid, org.toString(), type, status, sourceRelease.toString(), sourceComponent.toString(),
				targetComponent.toString(), null == targetRelease ? null : targetRelease.toString(), range);
		return uuid;
	}

	/** One live or archived branch link (lifecycle ASSEMBLED) written by JDBC, past every rule; answers its uuid. */
	UUID insertBranchLink(UUID org, String status, UUID sourceBranch, UUID sourceComponent, UUID targetComponent,
			UUID targetRelease, String range) {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) VALUES (?, jsonb_strip_nulls("
				+ "jsonb_build_object('org', ?::text, 'type', 'DESCRIBES', 'status', ?::text, 'sourceBranch', ?::text,"
				+ " 'minLifecycle', 'ASSEMBLED', 'sourceComponent', ?::text, 'targetComponent', ?::text,"
				+ " 'targetRelease', ?::text, 'targetRange', ?::text)))",
				uuid, org.toString(), status, sourceBranch.toString(), sourceComponent.toString(),
				targetComponent.toString(), null == targetRelease ? null : targetRelease.toString(), range);
		return uuid;
	}

	/**
	 * Seeds {@code n} live branch links of {@code sourceBranch} by JDBC: pins to random releases of random
	 * components, or with {@code range} ranges over random components.
	 */
	void seedBranch(int n, UUID org, UUID sourceBranch, UUID sourceComponent, String range) {
		String target = null != range ? "'targetRange', '" + range + "'" : "'targetRelease', gen_random_uuid()::text";
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(),"
				+ " jsonb_build_object('org', '" + org + "', 'type', 'DESCRIBES', 'status', 'ACTIVE',"
				+ " 'sourceBranch', '" + sourceBranch + "', 'minLifecycle', 'ASSEMBLED',"
				+ " 'sourceComponent', '" + sourceComponent + "', 'targetComponent', gen_random_uuid()::text, "
				+ target + ") FROM generate_series(1, ?)", n);
	}

	/** What a link must not change on a release: its revision, last update and update events. */
	Map<String, Object> releaseState(UUID release) {
		return jdbc.queryForMap("SELECT revision, last_updated_date, update_events::text AS events,"
				+ " record_data::text AS record FROM rearm.releases WHERE uuid = ?", release);
	}

	/**
	 * Seeds {@code n} live rows by JDBC, each with a fresh random uuid where {@code null} is passed for a key that
	 * must vary. {@code targetRelease} null with {@code range} null makes pins to random releases.
	 */
	void seed(int n, UUID org, String type, UUID sourceRelease, UUID sourceComponent, UUID targetComponent,
			UUID targetRelease, String range) {
		String src = null == sourceRelease ? "gen_random_uuid()::text" : "'" + sourceRelease + "'";
		String tc = null == targetComponent ? "gen_random_uuid()::text" : "'" + targetComponent + "'";
		String target = null != range ? "'targetRange', '" + range + "'"
				: "'targetRelease', " + (null == targetRelease ? "gen_random_uuid()::text" : "'" + targetRelease + "'");
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) SELECT gen_random_uuid(),"
				+ " jsonb_build_object('org', '" + org + "', 'type', '" + type + "', 'status', 'ACTIVE',"
				+ " 'sourceRelease', " + src + ", 'sourceComponent', '" + sourceComponent + "',"
				+ " 'targetComponent', " + tc + ", " + target + ") FROM generate_series(1, ?)", n);
	}
}
