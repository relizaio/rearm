/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.Component;
import io.reliza.model.ComponentData;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData.IssuingAgency;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ComponentDto;
import io.reliza.repositories.ComponentRepository;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ComponentService.DeviceAnswersWrite;

/**
 * FDAW-163 (merge gate M5), architecture 4 tests 7-12: the GUDID default strings of a component
 * ({@code medicalProfile.gudidDefaults.brandName, companyName, gmdnCode}) are bounded by
 * {@code SupportTextBounds.boundedGudidDefaults} in {@code ComponentService} on every create and update route,
 * before any write: one class of tests per acceptance path (createComponent as a user, createComponentProgrammatic
 * with an organization key, updateComponent as a user), and the setup save's service route
 * ({@code updateDeviceAnswersIfChanged}). A refusal names the field, never the value.
 */
class ComponentMedicalProfileBoundsIntegrationTest extends SbomScoreGraphqlTestBase {

	private static final String TOO_LONG = "brandName is longer than 512 characters";
	private static final String CONTROL = "companyName holds a control character";
	private static final String MAX = "g".repeat(512);

	private static final String CREATE_COMPONENT = "mutation($c: CreateComponentInput!) { createComponent(component: $c)"
			+ " { uuid } }";
	private static final String UPDATE_COMPONENT = "mutation($c: UpdateComponentInput!) { updateComponent(component: $c)"
			+ " { uuid } }";

	@Autowired private ApiKeyService apiKeyService;
	@Autowired private ComponentDataFetcher componentDataFetcher;
	@Autowired private ComponentRepository componentRepository;
	@Autowired private ApplicationContext applicationContext;

	// ---- fixture -------------------------------------------------------------------------------

	private UserData orgAdmin(Organization org) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Gudid " + tag, "fdaw163-" + tag + "@gudid.io", true, List.of(org.getUuid()),
				"fdaw163-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				PermissionType.ADMIN, List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private Component component(Organization org) throws RelizaException {
		return componentService.createComponent("fdaw163-" + UUID.randomUUID(), org.getUuid(), ComponentType.COMPONENT,
				"semver", "Branch.Micro", null, WU);
	}

	private static Map<String, Object> gudid(String brandName, String companyName, String gmdnCode) {
		Map<String, Object> g = new HashMap<>();
		g.put("brandName", brandName);
		g.put("companyName", companyName);
		g.put("gmdnCode", gmdnCode);
		return g;
	}

	private static Map<String, Object> profile(Map<String, Object> gudidDefaults) {
		Map<String, Object> p = new HashMap<>();
		p.put("issuingAgency", "GS1");
		p.put("udiBearing", true);
		p.put("gudidDefaults", gudidDefaults);
		return p;
	}

	private static Map<String, Object> createInput(Organization org, String name, Map<String, Object> gudidDefaults) {
		Map<String, Object> input = new HashMap<>();
		input.put("org", org.getUuid().toString());
		input.put("name", name);
		input.put("type", "COMPONENT");
		input.put("versionSchema", "semver");
		input.put("featureBranchVersioning", "Branch.Micro");
		input.put("medicalProfile", profile(gudidDefaults));
		return input;
	}

	private static Map<String, Object> vars(Object... pairs) {
		Map<String, Object> vars = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) vars.put((String) pairs[i], pairs[i + 1]);
		return vars;
	}

	private static void refusedWith(ExecutionResult r, String message) {
		assertFalse(r.getErrors().isEmpty(), "expected a refusal");
		assertEquals(message, r.getErrors().get(0).getMessage(), r.getErrors().toString());
	}

	@SuppressWarnings("unchecked")
	private static UUID createdUuid(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return UUID.fromString((String) ((Map<String, Object>) ((Map<String, Object>) r.getData()).get(field)).get("uuid"));
	}

	private boolean anyNamed(Organization org, String name) {
		return componentService.listComponentDataByOrganization(org.getUuid(), ComponentType.COMPONENT).stream()
				.anyMatch(cd -> name.equals(cd.getName()));
	}

	private ComponentData stored(UUID component) {
		return ComponentData.dataFromRecord(componentRepository.findById(component).orElseThrow());
	}

	private int revisionOf(UUID component) {
		return componentRepository.findById(component).orElseThrow().getRevision();
	}

	/** Test 10's read back: the strings stripped, the blank null, the other profile fields as sent. */
	private void assertValidStored(UUID component) {
		ComponentData.MedicalProfile mp = stored(component).getMedicalProfile();
		assertEquals("Acme Pump", mp.getGudidDefaults().getBrandName());
		assertNull(mp.getGudidDefaults().getCompanyName());
		assertEquals(MAX, mp.getGudidDefaults().getGmdnCode());
		assertEquals(IssuingAgency.GS1, mp.getIssuingAgency());
		assertTrue(mp.isUdiBearing());
	}

	private DgsDataFetchingEnvironment asKey(ApiKey key, String argument, Map<String, Object> input) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", ProgrammaticGraphQlConfig.PATH);
		request.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE,
				AuthHeaderParse.fromVerifiedKey(key, 1, "198.51.100.63"));
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, "Bearer verified-by-the-filter");
		GraphQLContext.Builder context = GraphQLContext.newContext();
		new DgsContext(null, new DgsWebMvcRequestData(Map.of(), headers, new ServletWebRequest(request))).accept(context);
		Map<String, Object> arguments = new HashMap<>();
		arguments.put(argument, input);
		return new DgsDataFetchingEnvironment(DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(context.build()).arguments(arguments).build(), applicationContext);
	}

	// ---- createComponent (user) ----------------------------------------------------------------

	@Test
	void createComponentRefusesAnOverlongOrControlGudidStringAndCreatesNothing() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = orgAdmin(org);
		String name = "fdaw163-user-" + UUID.randomUUID();

		refusedWith(as(admin, CREATE_COMPONENT, vars("c", createInput(org, name, gudid("b".repeat(513), null, null)))),
				TOO_LONG);
		refusedWith(as(admin, CREATE_COMPONENT, vars("c", createInput(org, name, gudid(null, "Acme\u0007Corp", null)))),
				CONTROL);

		assertFalse(anyNamed(org, name));
	}

	@Test
	void createComponentStoresValidGudidStringsStripped() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UUID created = createdUuid(as(orgAdmin(org), CREATE_COMPONENT, vars("c", createInput(org,
				"fdaw163-user-" + UUID.randomUUID(), gudid("  Acme Pump  ", "  ", MAX)))), "createComponent");
		assertValidStored(created);
	}

	// ---- createComponentProgrammatic (organization key) ----------------------------------------

	@Test
	void createComponentProgrammaticRefusesAnOverlongOrControlGudidStringAndCreatesNothing() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		ApiKey orgKey = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.ORGANIZATION_RW, org.getUuid(), null,
				"fdaw163 organization key", WU);
		String name = "fdaw163-prog-" + UUID.randomUUID();

		Exception e = assertThrows(Exception.class, () -> componentDataFetcher.createComponentProgrammatic(
				asKey(orgKey, "component", createInput(org, name, gudid("b".repeat(513), null, null)))));
		assertEquals(TOO_LONG, e.getMessage());
		e = assertThrows(Exception.class, () -> componentDataFetcher.createComponentProgrammatic(
				asKey(orgKey, "component", createInput(org, name, gudid(null, "Acme\u0007Corp", null)))));
		assertEquals(CONTROL, e.getMessage());

		assertFalse(anyNamed(org, name));
	}

	@Test
	void createComponentProgrammaticStoresValidGudidStringsStripped() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		ApiKey orgKey = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.ORGANIZATION_RW, org.getUuid(), null,
				"fdaw163 organization key", WU);
		ComponentDto created = componentDataFetcher.createComponentProgrammatic(asKey(orgKey, "component",
				createInput(org, "fdaw163-prog-" + UUID.randomUUID(), gudid("  Acme Pump  ", "  ", MAX))));
		assertValidStored(created.getUuid());
	}

	// ---- updateComponent (user) ----------------------------------------------------------------

	private ExecutionResult updateComponent(UserData user, Component c, Map<String, Object> gudidDefaults) {
		Map<String, Object> input = new HashMap<>();
		input.put("uuid", c.getUuid().toString());
		input.put("name", stored(c.getUuid()).getName());
		input.put("medicalProfile", profile(gudidDefaults));
		return as(user, UPDATE_COMPONENT, vars("c", input));
	}

	@Test
	void updateComponentRefusesAnOverlongOrControlGudidStringAndWritesNothing() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = orgAdmin(org);
		Component c = component(org);
		createdUuid(updateComponent(admin, c, gudid("Acme", "Acme Corp", "12345")), "updateComponent");
		int revision = revisionOf(c.getUuid());
		ComponentData.MedicalProfile before = stored(c.getUuid()).getMedicalProfile();

		refusedWith(updateComponent(admin, c, gudid("b".repeat(513), null, null)), TOO_LONG);
		refusedWith(updateComponent(admin, c, gudid(null, "Acme\u0007Corp", null)), CONTROL);

		assertEquals(revision, revisionOf(c.getUuid()));
		assertEquals(before, stored(c.getUuid()).getMedicalProfile());
	}

	@Test
	void updateComponentStoresValidGudidStringsStripped() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		createdUuid(updateComponent(orgAdmin(org), c, gudid("  Acme Pump  ", "  ", MAX)), "updateComponent");
		assertValidStored(c.getUuid());
	}

	// ---- updateDeviceAnswersIfChanged (the setup save's service route) -------------------------

	private static ComponentDto deviceAnswers(UUID component, String brandName) {
		ComponentData.GudidDefaults g = new ComponentData.GudidDefaults();
		g.setBrandName(brandName);
		ComponentData.MedicalProfile mp = new ComponentData.MedicalProfile();
		mp.setIssuingAgency(IssuingAgency.GS1);
		mp.setUdiBearing(true);
		mp.setGudidDefaults(g);
		return ComponentDto.builder().uuid(component).medicalProfile(mp).build();
	}

	@Test
	void updateDeviceAnswersComparesTheStrippedStringsAndWritesNothingWhenEqual() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		componentService.updateComponent(deviceAnswers(c.getUuid(), "Acme"), WU);
		int revision = revisionOf(c.getUuid());

		DeviceAnswersWrite w = componentService.updateDeviceAnswersIfChanged(deviceAnswers(c.getUuid(), " Acme "), WU);

		assertFalse(w.written());
		assertEquals(revision, revisionOf(c.getUuid()));
		assertEquals("Acme", stored(c.getUuid()).getMedicalProfile().getGudidDefaults().getBrandName());
	}

	@Test
	void updateDeviceAnswersRefusesAnOverlongGudidStringBeforeAnyWrite() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		componentService.updateComponent(deviceAnswers(c.getUuid(), "Acme"), WU);
		int revision = revisionOf(c.getUuid());

		RelizaException e = assertThrows(RelizaException.class, () -> componentService.updateDeviceAnswersIfChanged(
				deviceAnswers(c.getUuid(), "b".repeat(513)), WU));

		assertEquals(TOO_LONG, e.getMessage());
		assertEquals(revision, revisionOf(c.getUuid()));
		assertEquals("Acme", stored(c.getUuid()).getMedicalProfile().getGudidDefaults().getBrandName());
	}
}
