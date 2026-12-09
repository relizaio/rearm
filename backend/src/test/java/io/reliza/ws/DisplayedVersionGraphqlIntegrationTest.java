/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import graphql.ExecutionResult;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.ApiKeyService;
import io.reliza.service.SharedReleaseService;

/**
 * FDAW-74 rows 6 and 18 (3.2, REQ-90, REQ-95, REQ-109): the displayed version through the user mutations, with
 * their gates, and through the programmatic creates (new, rebuild, PENDING completion, batch), each refusal with
 * its control. The enum sync is {@link DeclaredLicenseSchemaEnumSyncTest}, unchanged.
 */
class DisplayedVersionGraphqlIntegrationTest extends SbomScoreGraphqlTestBase {

	static final String V1 = "GV-2.4.1 (Build 118)";
	static final String V2 = "GV-2.4.2";
	static final String CRED = "fw https://u:p@h.example/x";
	static final String TOK = "fw https://h.example/x?token=abc";
	static final String OVER = "9".repeat(129);
	static final String TOO_LONG = "The displayed version is longer than 128 characters";
	static final String CREDENTIAL = "The displayed version holds a URL with a user name and password, or a "
			+ "token or signature in its query: enter the version without it";

	private static final String UPDATE_RELEASE = "mutation($r: ReleaseInput!) { updateRelease(release: $r) {"
			+ " uuid displayedVersion updateEvents { rus rua oldValue newValue } } }";
	private static final String UPDATE_TAGS_META = "mutation($r: ReleaseInput!) { updateReleaseTagsMeta(release: $r) {"
			+ " uuid notes displayedVersion } }";
	private static final String RELEASE = "query($r: ID!) { release(releaseUuid: $r) { displayedVersion } }";

	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private ApiKeyService apiKeyService;
	@Autowired private ReleaseDatafetcher releaseDatafetcher;
	@Autowired private ApplicationContext applicationContext;

	private record Ev(ReleaseUpdateAction rua, String oldValue, String newValue) {}

	// ---- fixture -------------------------------------------------------------------------------

	private UserData orgMember(Organization org, PermissionType type) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Displayed " + tag, "fdaw74-" + tag + "@score.io", true, List.of(org.getUuid()),
				"fdaw74-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(), type,
				List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private Component component(Organization org) throws RelizaException {
		return componentService.createComponent("fdaw74-" + UUID.randomUUID(), org.getUuid(), ComponentType.COMPONENT,
				"semver", "Branch.Micro", null, WU);
	}

	private static Map<String, Object> vars(Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) vars.put((String) pairs[i], pairs[i + 1]);
		return vars;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> object(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get(field);
	}

	private static void refused(ExecutionResult r) {
		assertFalse(r.getErrors().isEmpty(), "expected a refusal");
		String m = r.getErrors().get(0).getMessage();
		assertTrue(m.contains("Not authorized") || m.contains("Access Denied") || m.toLowerCase().contains("forbidden"),
				r.getErrors().toString());
	}

	private ExecutionResult update(UserData user, Organization org, UUID release, String value) {
		Map<String, Object> input = new HashMap<>();
		input.put("uuid", release.toString());
		input.put("org", org.getUuid().toString());
		input.put("displayedVersion", value);
		return as(user, UPDATE_RELEASE, vars("r", input));
	}

	private String stored(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow().getDisplayedVersion();
	}

	private List<Ev> events(UUID release) {
		return sharedReleaseService.getReleaseData(release).orElseThrow().getUpdateEvents().stream()
				.filter(e -> e.rus() == ReleaseUpdateScope.DISPLAYED_VERSION)
				.map(e -> new Ev(e.rua(), e.oldValue(), e.newValue())).toList();
	}

	// ---- row 6: the user mutations -------------------------------------------------------------

	@Test
	@SuppressWarnings("unchecked")
	void theUserMutationsWriteBehindTheirGatesAndRefuseWithTheSentence() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Organization other = testInitializer.obtainOrganization();
		UUID release = release(org, component(org), List.of());
		UserData writer = orgMember(org, PermissionType.READ_WRITE);
		UserData reader = orgMember(org, PermissionType.READ_ONLY);
		UserData outsider = orgMember(other, PermissionType.ADMIN);

		// (a)
		Map<String, Object> answer = object(update(writer, org, release, V1), "updateRelease");
		assertEquals(V1, answer.get("displayedVersion"));
		List<Map<String, Object>> rows = ((List<Map<String, Object>>) answer.get("updateEvents")).stream()
				.filter(e -> "DISPLAYED_VERSION".equals(e.get("rus"))).toList();
		Map<String, Object> added = new HashMap<>();
		added.put("rus", "DISPLAYED_VERSION");
		added.put("rua", "ADDED");
		added.put("oldValue", null);
		added.put("newValue", V1);
		assertEquals(List.of(added), rows);
		assertEquals(V1, object(as(reader, RELEASE, vars("r", release.toString())), "release").get("displayedVersion"));

		// (b) read-only, (c) another organization
		refused(update(reader, org, release, V2));
		assertEquals(V1, stored(release));
		assertEquals(1, events(release).size());
		refused(update(outsider, other, release, V2));
		assertEquals(V1, stored(release));

		// (d)
		assertEquals(TOO_LONG, errorMessage(update(writer, org, release, OVER)));
		assertEquals(V1, stored(release));

		// (e) the control of b, c, d and f
		object(update(writer, org, release, V2), "updateRelease");
		assertEquals(V2, stored(release));
		List<Ev> afterE = events(release);

		// (f)
		ExecutionResult cred = update(writer, org, release, CRED);
		assertEquals(CREDENTIAL, errorMessage(cred));
		assertFalse(Utils.OM.writeValueAsString(cred.toSpecification()).contains("h.example"));
		assertEquals(V2, stored(release));
		assertEquals(afterE, events(release));

		// (g) updateReleaseTagsMeta does not write the field
		Map<String, Object> input = new HashMap<>();
		input.put("uuid", release.toString());
		input.put("org", org.getUuid().toString());
		input.put("notes", "n-74");
		input.put("displayedVersion", V1);
		Map<String, Object> tags = object(as(writer, UPDATE_TAGS_META, vars("r", input)), "updateReleaseTagsMeta");
		assertEquals("n-74", tags.get("notes"));
		assertEquals(V2, tags.get("displayedVersion"));
		assertEquals(afterE, events(release));
	}

	// ---- row 18: the programmatic creates -------------------------------------------------------

	private DgsDataFetchingEnvironment asKey(ApiKey key, String argument, Object input) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
				AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.74"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put(argument, input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	private record Keyed(Organization org, Component c, UUID branch, ApiKey key) {}

	private Keyed keyed() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		ApiKey key = apiKeyService.createObjectApiKey(c.getUuid(), ApiTypeEnum.COMPONENT, org.getUuid(), null,
				"fdaw74 component key", WU);
		return new Keyed(org, c, branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid(), key);
	}

	private static Map<String, Object> input(Keyed k, String version, Object... pairs) {
		Map<String, Object> input = new HashMap<>();
		input.put(CommonVariables.COMPONENT_FIELD, k.c().getUuid().toString());
		input.put(CommonVariables.BRANCH_FIELD, k.branch().toString());
		input.put(CommonVariables.VERSION_FIELD, version);
		input.put(CommonVariables.LIFECYCLE_FIELD, ReleaseLifecycle.DRAFT.name());
		for (int i = 0; i < pairs.length; i += 2) input.put((String) pairs[i], pairs[i + 1]);
		return input;
	}

	private ReleaseData prog(Keyed k, Map<String, Object> input) throws Exception {
		return releaseDatafetcher.addReleaseProgrammatic(asKey(k.key(), "release", input));
	}

	private String progRefusal(Keyed k, Map<String, Object> input) {
		return String.valueOf(assertThrows(Exception.class, () -> prog(k, input)).getMessage());
	}

	private ReleaseData of(Keyed k, String version) {
		return sharedReleaseService.listReleaseDataOfBranch(k.branch()).stream()
				.filter(rd -> version.equals(rd.getVersion())).findFirst().orElse(null);
	}

	private UUID pending(Keyed k, String version) throws RelizaException {
		return ossReleaseService.createRelease(ReleaseDto.builder().component(k.c().getUuid()).org(k.org().getUuid())
				.branch(k.branch()).version(version).status(ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.PENDING).build(), WU).getUuid();
	}

	@Test
	void aToC_theProgrammaticCreateNormalizesRefusesAndOmits() throws Exception {
		Keyed k = keyed();
		ReleaseData a = prog(k, input(k, "74.18.1", "displayedVersion", "  GV-2.4.2 "));
		assertEquals(V2, stored(a.getUuid()));
		assertEquals(List.of(), events(a.getUuid()));

		String b = progRefusal(k, input(k, "74.18.2", "displayedVersion", OVER));
		assertTrue(b.contains(TOO_LONG), b);
		assertNull(of(k, "74.18.2"));

		ReleaseData c = prog(k, input(k, "74.18.3"));
		assertNull(stored(c.getUuid()));
	}

	@Test
	void d_thePendingCompletionAndTheRebuildSetClearAndKeep() throws Exception {
		Keyed k = keyed();
		UUID release = pending(k, "74.18.4");
		prog(k, input(k, "74.18.4", "displayedVersion", V1));
		assertEquals(V1, stored(release));
		assertEquals(List.of(new Ev(ReleaseUpdateAction.ADDED, null, V1)), events(release));

		prog(k, input(k, "74.18.4", "rebuildRelease", true, "displayedVersion", ""));
		assertNull(stored(release));
		assertEquals(List.of(new Ev(ReleaseUpdateAction.ADDED, null, V1), new Ev(ReleaseUpdateAction.REMOVED, V1, null)),
				events(release));

		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(release).displayedVersion(V2).build(), WU);
		prog(k, input(k, "74.18.4", "rebuildRelease", true));
		assertEquals(V2, stored(release), "omitted leaves it");
	}

	@Test
	void eToH_aCredentialIsRefusedOnEveryProgrammaticPath() throws Exception {
		Keyed k = keyed();
		// (e) a new version
		String e = progRefusal(k, input(k, "74.18.5", "displayedVersion", TOK));
		assertTrue(e.contains(CREDENTIAL), e);
		assertFalse(e.contains("h.example"), e);
		assertNull(of(k, "74.18.5"));

		// (f) a rebuild
		ReleaseData w = prog(k, input(k, "74.18.6", "displayedVersion", V1));
		ReleaseData before = sharedReleaseService.getReleaseData(w.getUuid()).orElseThrow();
		String f = progRefusal(k, input(k, "74.18.6", "rebuildRelease", true, "displayedVersion", CRED));
		assertTrue(f.contains(CREDENTIAL), f);
		ReleaseData after = sharedReleaseService.getReleaseData(w.getUuid()).orElseThrow();
		assertEquals(V1, after.getDisplayedVersion());
		assertEquals(List.of(), events(w.getUuid()));
		assertEquals(before.getLifecycle(), after.getLifecycle());
		assertEquals(before.getArtifacts(), after.getArtifacts());

		// (g) a PENDING completion
		UUID x = pending(k, "74.18.7");
		String g = progRefusal(k, input(k, "74.18.7", "displayedVersion", CRED));
		assertTrue(g.contains(CREDENTIAL), g);
		assertEquals(ReleaseLifecycle.PENDING, sharedReleaseService.getReleaseData(x).orElseThrow().getLifecycle());
		assertNull(stored(x));

		// (h) the batch mutation
		String h = String.valueOf(assertThrows(Exception.class, () -> releaseDatafetcher.addReleasesProgrammatic(
				asKey(k.key(), "releases", new ArrayList<>(List.of(input(k, "74.18.8", "displayedVersion", CRED))))))
				.getMessage());
		assertTrue(h.contains(CREDENTIAL), h);
		assertNull(of(k, "74.18.8"));
		releaseDatafetcher.addReleasesProgrammatic(
				asKey(k.key(), "releases", new ArrayList<>(List.of(input(k, "74.18.9", "displayedVersion", V2)))));
		assertEquals(V2, of(k, "74.18.9").getDisplayedVersion());
	}
}
