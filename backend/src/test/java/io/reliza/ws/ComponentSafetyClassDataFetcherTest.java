/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.DeclaredSafetyClasses;
import io.reliza.model.DeclaredSafetyScheme;
import io.reliza.model.Organization;
import io.reliza.model.ParentRelease;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.service.GetComponentService;

/**
 * SAFE-61 (SAFE-58 4.1 f1-f5): the safety class fields through the DGS executor with real grants: who may
 * declare and read, the uniform "Not authorized", the JWT-only rule, the RELEASE-vs-COMPONENT boundary of
 * both reads, the release query answering its own component's list only, the declaring user's name, and an
 * input refusal's exact text. Only r2's inventory is mocked by the base, so Safety tab reads use r2.
 */
class ComponentSafetyClassDataFetcherTest extends SafetyContextDataFetcherTestBase {

	static final String NOT_AUTHORIZED = "Not authorized";
	private static final String FIELDS = "{ component canDeclare current { scheme level reason riskFileReference "
		+ "declaredBy declaredByName declaredAt } history { scheme level reason riskFileReference declaredBy "
		+ "declaredByName declaredAt } }";
	static final String READ = "query($c: ID!) { componentSafetyClasses(component: $c) " + FIELDS + " }";
	static final String READ_RELEASE = "query($r: ID!) { componentSafetyClassesOfRelease(release: $r) " + FIELDS
		+ " }";
	static final String DECLARE = "mutation($c: ID!, $d: SafetyClassDeclarationInput!) { "
		+ "declareComponentSafetyClass(component: $c, declaration: $d) " + FIELDS + " }";
	private static final String SAFETY_VIEW = "query($o: ID!, $r: ID!) { getSafetyContextReleaseView(org: $o, "
		+ "release: $r) { release } }";

	@Autowired GetComponentService getComponentService;

	// ---- fixture helpers -----------------------------------------------------------------------

	private UserData withGrant(PermissionScope scope, UUID object, PermissionType type) throws Exception {
		User u = member();
		userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type,
			List.of(PermissionFunction.RESOURCE), null, WU);
		return reload(u);
	}

	private UserData writer() throws Exception {
		return withGrant(PermissionScope.COMPONENT, component, PermissionType.READ_WRITE);
	}

	private UserData reader() throws Exception {
		return withGrant(PermissionScope.COMPONENT, component, PermissionType.READ_ONLY);
	}

	private UserData orgAdmin() throws Exception {
		User u = member();
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
			PermissionType.ADMIN, List.of(), null, WU);
		return reload(u);
	}

	/** An administrator of a second organization, not a member of the fixture's. */
	private UserData otherOrgAdmin() throws Exception {
		Organization other = testInitializer.obtainOrganization();
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Safe61 other " + tag, "safe61-" + tag + "@other-org.io", true,
			List.of(other.getUuid()), "safe61-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), other.getUuid(), PermissionScope.ORGANIZATION, other.getUuid(),
			PermissionType.ADMIN, List.of(), null, WU);
		return reload(u);
	}

	static Map<String, Object> declaration(String scheme, String level, String reason, String reference) {
		Map<String, Object> d = new LinkedHashMap<>();
		d.put("scheme", scheme);
		d.put("level", level);
		d.put("reason", reason);
		d.put("riskFileReference", reference);
		return d;
	}

	private ExecutionResult declare(UserData u, UUID target, Map<String, Object> d) {
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("c", target.toString());
		vars.put("d", d);
		return as(u, DECLARE, vars);
	}

	private ExecutionResult read(UserData u, UUID target) {
		return as(u, READ, Map.of("c", target.toString()));
	}

	private ExecutionResult readRelease(UserData u, UUID release) {
		return as(u, READ_RELEASE, Map.of("r", release.toString()));
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> answer(ExecutionResult r, String field) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		return (Map<String, Object>) ((Map<String, Object>) r.getData()).get(field);
	}

	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> list(Map<String, Object> answer, String key) {
		return (List<Map<String, Object>>) answer.get(key);
	}

	/** Exactly one error, "Not authorized", and no data for the field. */
	@SuppressWarnings("unchecked")
	static void assertNotAuthorized(ExecutionResult r, String field, String who) {
		List<GraphQLError> errors = r.getErrors();
		assertEquals(1, errors.size(), who + ": " + errors);
		assertEquals(NOT_AUTHORIZED, errors.get(0).getMessage(), who);
		Map<String, Object> data = (Map<String, Object>) r.getData();
		assertTrue(data == null || data.get(field) == null, who + ": " + data);
	}

	private List<?> stored(UUID uuid) {
		return getComponentService.getComponentData(uuid).orElseThrow().getDeclaredSafetyClasses();
	}

	private int revision(UUID uuid) {
		return getComponentService.getComponent(uuid).orElseThrow().getRevision();
	}

	private void storeOne(UUID target, String reason) throws Exception {
		componentService.declareSafetyClass(target, DeclaredSafetyClasses.validated(DeclaredSafetyScheme.IEC_62304, "B",
			reason, null), UUID.randomUUID(), WU);
	}

	// ---- f1 ------------------------------------------------------------------------------------

	@Test
	void f1_whoMayDeclare() throws Exception {
		UserData writer = writer();
		Map<String, Object> wrote = answer(declare(writer, component,
			declaration("IEC_62304", "C", "RA-12 section 4", null)), "declareComponentSafetyClass");
		List<Map<String, Object>> current = list(wrote, "current");
		assertEquals(1, current.size());
		assertEquals("IEC-62304", current.get(0).get("scheme"));
		assertEquals("Class C", current.get(0).get("level"));
		assertEquals(writer.getUuid().toString(), current.get(0).get("declaredBy"));
		assertEquals(Boolean.TRUE, wrote.get("canDeclare"));
		assertEquals(1, stored(component).size());

		int rev = revision(component);
		List<?> before = stored(component);
		Map<String, UserData> refused = new LinkedHashMap<>();
		refused.put("component-scope READ holder", reader());
		refused.put("member with no grant", reload(member()));
		refused.put("user of another organization", otherOrgAdmin());
		for (Map.Entry<String, UserData> e : refused.entrySet()) {
			assertNotAuthorized(declare(e.getValue(), component, declaration("IEC_62304", "B", "refused", null)),
				"declareComponentSafetyClass", e.getKey());
			assertEquals(before, stored(component), e.getKey());
			assertEquals(rev, revision(component), e.getKey());
		}
		assertNotAuthorized(declare(writer, UUID.randomUUID(), declaration("IEC_62304", "B", "refused", null)),
			"declareComponentSafetyClass", "unknown component uuid");
		assertEquals(rev, revision(component));

		Map<String, Object> admin = answer(declare(orgAdmin(), component,
			declaration("ISO_26262", "asil-b", "HARA v3", null)), "declareComponentSafetyClass");
		assertEquals(List.of("Class C", "ASIL B"), list(admin, "current").stream().map(m -> m.get("level")).toList());
		assertEquals(2, stored(component).size());
	}

	@Test
	void f1_aNonJwtCallerIsRefusedByTheFetchersRule() throws Exception {
		UserData writer = writer();
		answer(declare(writer, component, declaration("IEC_62304", "C", "under a JWT", null)),
			"declareComponentSafetyClass");
		int rev = revision(component);
		List<?> before = stored(component);

		TestingAuthenticationToken token = new TestingAuthenticationToken("u", "p", "ROLE_USER");
		assertTrue(new AuthenticationTrustResolverImpl().isAuthenticated(token), "passes isAuthenticated()");
		doReturn(Optional.of(writer)).when(userService).getUserDataByAuth(any());
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(token);
		SecurityContextHolder.setContext(ctx);
		Map<String, Object> vars = new LinkedHashMap<>();
		vars.put("c", component.toString());
		vars.put("d", declaration("IEC_62304", "B", "not a JWT", null));
		ExecutionResult r = dgsQueryExecutor.execute(DECLARE, vars);
		assertNotAuthorized(r, "declareComponentSafetyClass", "non-JWT");
		assertEquals(before, stored(component));
		assertEquals(rev, revision(component));
		ExecutionResult readNonJwt = dgsQueryExecutor.execute(READ, Map.of("c", component.toString()));
		assertNotAuthorized(readNonJwt, "componentSafetyClasses", "non-JWT read");
	}

	// ---- f2 ------------------------------------------------------------------------------------

	@Test
	void f2_whoMayRead() throws Exception {
		storeOne(component, "stored before the reads");
		Map<String, Object> asReader = answer(read(reader(), component), "componentSafetyClasses");
		assertEquals(Boolean.FALSE, asReader.get("canDeclare"));
		assertEquals(1, list(asReader, "current").size());
		assertEquals(1, list(asReader, "history").size());
		assertEquals(component.toString(), asReader.get("component"));

		UserData writer = writer();
		assertEquals(Boolean.TRUE, answer(read(writer, component), "componentSafetyClasses").get("canDeclare"));

		// the implicit-RESOURCE rule: a component-scope grant of any function list reads (positive control)
		User far = member();
		grant(far, PermissionScope.COMPONENT, component, List.of(PermissionFunction.FINDING_ANALYSIS_READ));
		UserData farHolder = reload(far);
		for (Map<String, Object> a : List.of(answer(read(farHolder, component), "componentSafetyClasses"),
				answer(readRelease(farHolder, r2), "componentSafetyClassesOfRelease"))) {
			assertEquals(Boolean.FALSE, a.get("canDeclare"));
			assertEquals("stored before the reads", list(a, "current").get(0).get("reason"));
		}

		// a Safety tab reader of r2 with no grant on the component
		User tabReader = member();
		grant(tabReader, PermissionScope.RELEASE, r2, List.of(PermissionFunction.FINDING_ANALYSIS_READ));
		assertSafetyTabReaderRefused(reload(tabReader), "RELEASE-scope reader");

		// the same RELEASE grant plus ORGANIZATION ESSENTIAL_READ [RESOURCE]
		User essential = member();
		grant(essential, PermissionScope.RELEASE, r2, List.of(PermissionFunction.FINDING_ANALYSIS_READ));
		userService.setUserPermission(essential.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
			PermissionType.ESSENTIAL_READ, List.of(PermissionFunction.RESOURCE), null, WU);
		assertSafetyTabReaderRefused(reload(essential), "ESSENTIAL_READ plus RELEASE-scope reader");

		Map<String, UserData> refused = new LinkedHashMap<>();
		refused.put("member with no grant", reload(member()));
		refused.put("user of another organization", otherOrgAdmin());
		for (Map.Entry<String, UserData> e : refused.entrySet()) {
			assertNotAuthorized(read(e.getValue(), component), "componentSafetyClasses", e.getKey());
			assertNotAuthorized(readRelease(e.getValue(), r2), "componentSafetyClassesOfRelease", e.getKey());
		}
		assertNotAuthorized(read(writer, UUID.randomUUID()), "componentSafetyClasses", "unknown component");
		assertNotAuthorized(readRelease(writer, UUID.randomUUID()), "componentSafetyClassesOfRelease",
			"unknown release");

		componentService.archiveComponent(component, WU);
		assertEquals(Boolean.FALSE, answer(read(writer, component), "componentSafetyClasses").get("canDeclare"),
			"archived");
	}

	private void assertSafetyTabReaderRefused(UserData u, String who) {
		ExecutionResult view = as(u, SAFETY_VIEW);
		assertTrue(view.getErrors().isEmpty(), who + " reads the Safety tab: " + view.getErrors());
		assertEquals(r2.toString(), answer(view, "getSafetyContextReleaseView").get("release"), who);
		assertNotAuthorized(read(u, component), "componentSafetyClasses", who);
		assertNotAuthorized(readRelease(u, r2), "componentSafetyClassesOfRelease", who);
	}

	// ---- f3 ------------------------------------------------------------------------------------

	private UUID newComponent(String name, ComponentType type) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name(name + "-" + UUID.randomUUID()).type(type)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
	}

	@Test
	void f3_theReleaseQueryAnswersItsOwnComponentsListOnly() throws Exception {
		UUID c2 = newComponent("safe61-c2", ComponentType.COMPONENT);
		storeOne(c2, "C2 SECRET REASON");
		UUID product = newComponent("safe61-product", ComponentType.PRODUCT);
		Branch pMain = branchService.findBranchByName(product, "main", true, WU).orElseThrow();
		List<ParentRelease> parents = new ArrayList<>(List.of(ParentRelease.minimalParentReleaseFactory(r1, null)));
		UUID p = ossReleaseService.createRelease(ReleaseDto.builder().component(product).branch(pMain.getUuid())
			.org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
			.version("1.0.0").parentReleases(parents).build(), WU).getUuid();
		storeOne(product, "product reason");
		storeOne(component, "component reason");

		UserData admin = orgAdmin();
		ExecutionResult forP = readRelease(admin, p);
		Map<String, Object> pAnswer = answer(forP, "componentSafetyClassesOfRelease");
		assertEquals(product.toString(), pAnswer.get("component"));
		assertEquals(List.of("product reason"), list(pAnswer, "history").stream().map(m -> m.get("reason")).toList());
		ExecutionResult forR1 = readRelease(admin, r1);
		Map<String, Object> r1Answer = answer(forR1, "componentSafetyClassesOfRelease");
		assertEquals(component.toString(), r1Answer.get("component"));
		assertEquals(List.of("component reason"), list(r1Answer, "history").stream().map(m -> m.get("reason")).toList());
		assertFalse(String.valueOf((Object) forP.getData()).contains("C2 SECRET REASON"));
		assertFalse(String.valueOf((Object) forR1.getData()).contains("C2 SECRET REASON"));

		UserData componentReader = reader();
		answer(readRelease(componentReader, r1), "componentSafetyClassesOfRelease");
		assertNotAuthorized(readRelease(componentReader, p), "componentSafetyClassesOfRelease",
			"component reader on the product release");
	}

	// ---- f4, f5 --------------------------------------------------------------------------------

	@Test
	void f4_declaredByNameIsTheDeclaringUsersNameOrNull() throws Exception {
		UserData writer = writer();
		answer(declare(writer, component, declaration("IEC_62304", "C", "named", null)), "declareComponentSafetyClass");
		storeOne(component, "unknown user");
		Map<String, Object> a = answer(read(writer, component), "componentSafetyClasses");
		List<Map<String, Object>> history = list(a, "history");
		assertEquals("unknown user", history.get(0).get("reason"));
		assertNull(history.get(0).get("declaredByName"));
		assertEquals("named", history.get(1).get("reason"));
		assertEquals(writer.getName(), history.get(1).get("declaredByName"));
		assertTrue(String.valueOf(history.get(1).get("declaredAt")).endsWith("Z"));
	}

	@Test
	void f5_anInputRefusalHasItsExactTextAndStoresNothing() throws Exception {
		UserData writer = writer();
		int rev = revision(component);
		ExecutionResult r = declare(writer, component, declaration("IEC_62304", "C", "", null));
		assertEquals(1, r.getErrors().size(), r.getErrors().toString());
		assertEquals("reason is required", r.getErrors().get(0).getMessage());
		assertEquals(List.of(), stored(component));
		assertEquals(rev, revision(component));
	}
}
