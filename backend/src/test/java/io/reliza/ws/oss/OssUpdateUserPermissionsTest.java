/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.netflix.graphql.dgs.DgsQueryExecutor;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.service.LicenseStatus;
import io.reliza.service.UserService;
import io.reliza.ws.App;

/**
 * CE's updateUserPermissions (ws/oss/OssOrganizationDataFetcher): a left-out permissionType keeps the member's
 * organization-wide level, a null or incomplete permission element and an ORGANIZATION element whose object is not
 * the organization are refused by name before any write, and an organization uuid that names nothing answers like
 * one the caller cannot administer. A user who is not a member of the organization, and a grant on an object
 * the organization does not have, are refused BAD_REQUEST with the service's message. The rig (a spied UserService, the person signed in stubbed) is the one
 * PermissionTemplateTestBase uses, so the Spring context is shared.
 */
@SpringBootTest(classes = {App.class})
class OssUpdateUserPermissionsTest {

	private static final String BAD_REQUEST = "BAD_REQUEST";
	private static final String NOT_AUTHORIZED = "Not authorized";
	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();
	private static final String UPDATE = "mutation($o: ID!, $u: ID!, $t: PermissionType, $p: [PermissionInput]) "
			+ "{ updateUserPermissions(orgUuid: $o, userUuid: $u, permissionType: $t, permissions: $p) { uuid } }";

	@MockitoSpyBean UserService userService;
	@Autowired DgsQueryExecutor dgsQueryExecutor;
	@Autowired TestInitializer testInitializer;
	@Autowired LicenseStatus licenseStatus;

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

	// ---------- the rig ----------

	private UserData member(Organization org, PermissionType level) throws Exception {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("P " + tag, "p-" + tag + "@permissions.io", true, List.of(org.getUuid()),
				"p-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(), level, null, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private ExecutionResult update(UserData caller, UUID org, UUID user, PermissionType type, List<Object> permissions) {
		doReturn(Optional.of(caller)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("oss-permissions-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
		Map<String, Object> vars = new HashMap<>();
		vars.put("o", org.toString());
		vars.put("u", user.toString());
		vars.put("t", null == type ? null : type.name());
		vars.put("p", permissions);
		return dgsQueryExecutor.execute(UPDATE, vars);
	}

	private static Map<String, Object> el(Object... kv) {
		Map<String, Object> m = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	private static List<Object> list(Object... elements) {
		return new ArrayList<>(Arrays.asList(elements));
	}

	private Set<UserPermission> orgPerms(UUID user, UUID org) {
		return Set.copyOf(userService.getUserData(user).orElseThrow().getOrgPermissions(org));
	}

	private UserPermission orgWide(UUID user, UUID org) {
		return userService.getUserData(user).orElseThrow().getPermission(org, PermissionScope.ORGANIZATION, org).orElseThrow();
	}

	private static void noErrors(ExecutionResult r) {
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
	}

	/** One refusal with that message and type, no internal text and no uuid sent. */
	private static void refused(ExecutionResult r, String message, String errorType, UUID... sent) {
		assertEquals(1, r.getErrors().size(), "one refusal: " + r.getErrors());
		GraphQLError err = r.getErrors().get(0);
		assertEquals(message, err.getMessage());
		if (null != errorType) assertEquals(errorType, String.valueOf(err.getErrorType()));
		for (String internal : List.of("Internal server error", "Exception", "io.reliza")) {
			assertFalse(err.getMessage().contains(internal), err.getMessage());
		}
		for (UUID u : sent) assertFalse(err.getMessage().contains(u.toString()), err.getMessage());
	}

	// ---------- a left-out permissionType ----------

	@Test
	void withoutPermissionTypeAnOrganizationElementSetsTheLevelAndFunctions() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.NONE);
		ExecutionResult r = update(admin, org.getUuid(), m.getUuid(), null, list(el("scope", "ORGANIZATION", "type", "READ_ONLY",
				"object", org.getUuid().toString(), "functions", List.of("FINDING_ANALYSIS_READ"))));
		noErrors(r);
		Map<?, ?> data = r.getData();
		assertEquals(m.getUuid().toString(), ((Map<?, ?>) data.get("updateUserPermissions")).get("uuid"));
		UserPermission level = orgWide(m.getUuid(), org.getUuid());
		assertEquals(PermissionType.READ_ONLY, level.getType());
		assertEquals(Set.of(PermissionFunction.FINDING_ANALYSIS_READ), Set.copyOf(level.getFunctions()));
	}

	@Test
	void withoutPermissionTypeAnEmptyListKeepsTheLevel() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		noErrors(update(admin, org.getUuid(), m.getUuid(), null, list()));
		assertEquals(PermissionType.READ_ONLY, orgWide(m.getUuid(), org.getUuid()).getType());
	}

	@Test
	void withPermissionTypeTheLevelIsSetAsBefore() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.NONE);
		noErrors(update(admin, org.getUuid(), m.getUuid(), PermissionType.READ_ONLY, list()));
		assertEquals(PermissionType.READ_ONLY, orgWide(m.getUuid(), org.getUuid()).getType());
	}

	// ---------- incomplete elements ----------

	@Test
	void aNullElementIsRequired() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(m.getUuid(), org.getUuid());
		refused(update(admin, org.getUuid(), m.getUuid(), null, list((Object) null)), "permissions[0]: required", BAD_REQUEST,
				m.getUuid(), org.getUuid());
		assertEquals(before, orgPerms(m.getUuid(), org.getUuid()));
	}

	@Test
	void eachMissingFieldIsNamed() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(m.getUuid(), org.getUuid());
		String o = org.getUuid().toString();
		Map<String, Object> complete = el("scope", "ORGANIZATION", "type", "READ_ONLY", "object", o);
		refused(update(admin, org.getUuid(), m.getUuid(), null, list(complete, el("type", "READ_ONLY", "object", o))),
				"permissions[1].scope: required", BAD_REQUEST, m.getUuid(), org.getUuid());
		refused(update(admin, org.getUuid(), m.getUuid(), null, list(complete, el("scope", "ORGANIZATION", "object", o))),
				"permissions[1].type: required", BAD_REQUEST, m.getUuid(), org.getUuid());
		refused(update(admin, org.getUuid(), m.getUuid(), null, list(complete, el("scope", "ORGANIZATION", "type", "READ_ONLY"))),
				"permissions[1].object: required", BAD_REQUEST, m.getUuid(), org.getUuid());
		assertEquals(before, orgPerms(m.getUuid(), org.getUuid()));
	}

	@Test
	void anOrganizationElementOnAnotherObjectIsRefused() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Organization otherOrg = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(m.getUuid(), org.getUuid());
		for (UUID other : List.of(UUID.randomUUID(), otherOrg.getUuid())) {
			refused(update(admin, org.getUuid(), m.getUuid(), PermissionType.READ_ONLY, list(el("scope", "ORGANIZATION",
					"type", "ADMIN", "object", other.toString()))), "permissions[0].object: must be the organization", BAD_REQUEST,
					m.getUuid(), other, org.getUuid());
			assertEquals(before, orgPerms(m.getUuid(), org.getUuid()));
		}
	}

	// ---------- the authorization answers first ----------

	@Test
	void aCallerWhoIsNotAnAdminIsRefusedBeforeTheList() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData reader = member(org, PermissionType.READ_ONLY);
		UserData m = member(org, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(m.getUuid(), org.getUuid());
		refused(update(reader, org.getUuid(), m.getUuid(), null, list((Object) null)), NOT_AUTHORIZED, null);
		verify(userService, never()).setUserPermissions(any(), any(), any(), any(), any());
		assertEquals(before, orgPerms(m.getUuid(), org.getUuid()));
	}

	// ---------- the user and the grant objects ----------

	@Test
	void anUnknownUserAnswersLikeANonMember() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UUID nobody = UUID.randomUUID();
		refused(update(admin, org.getUuid(), nobody, PermissionType.READ_ONLY, list()), UserService.USER_NOT_IN_ORGANIZATION,
				BAD_REQUEST, nobody, org.getUuid());
	}

	@Test
	void aUserOfAnotherOrganizationGetsTheSameAnswer() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Organization otherOrg = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData b = member(otherOrg, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(b.getUuid(), otherOrg.getUuid());
		refused(update(admin, org.getUuid(), b.getUuid(), PermissionType.READ_ONLY, list()), UserService.USER_NOT_IN_ORGANIZATION,
				BAD_REQUEST, b.getUuid(), org.getUuid(), otherOrg.getUuid());
		assertEquals(before, orgPerms(b.getUuid(), otherOrg.getUuid()));
		assertTrue(orgPerms(b.getUuid(), org.getUuid()).isEmpty());
	}

	@Test
	void aGrantOnABoardTheOrganizationDoesNotHaveIsRefused() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		Set<UserPermission> before = orgPerms(m.getUuid(), org.getUuid());
		UUID noBoard = UUID.randomUUID();
		ExecutionResult r = update(admin, org.getUuid(), m.getUuid(), PermissionType.READ_ONLY,
				list(el("scope", "BOARD", "type", "READ_ONLY", "object", noBoard.toString())));
		assertEquals(1, r.getErrors().size(), "one refusal: " + r.getErrors());
		GraphQLError err = r.getErrors().get(0);
		assertEquals("A BOARD grant names " + noBoard + ", which is not a board of this organization", err.getMessage());
		assertEquals(BAD_REQUEST, String.valueOf(err.getErrorType()));
		verify(userService, never()).setUserPermissions(any(), any(), any(), any(), any());
		assertEquals(before, orgPerms(m.getUuid(), org.getUuid()));
	}

	@Test
	void anUnknownOrganizationAnswersLikeOneTheCallerCannotAdminister() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		Organization otherOrg = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		UserData m = member(org, PermissionType.READ_ONLY);
		UUID nothing = UUID.randomUUID();
		ExecutionResult unknown = update(admin, nothing, m.getUuid(), PermissionType.READ_ONLY, list());
		ExecutionResult notTheirs = update(admin, otherOrg.getUuid(), m.getUuid(), PermissionType.READ_ONLY, list());
		refused(unknown, NOT_AUTHORIZED, null, nothing, m.getUuid());
		refused(notTheirs, NOT_AUTHORIZED, null, otherOrg.getUuid(), m.getUuid());
		assertEquals(String.valueOf(notTheirs.getErrors().get(0).getErrorType()),
				String.valueOf(unknown.getErrors().get(0).getErrorType()));
		verify(userService, never()).setUserPermissions(any(), any(), any(), any(), any());
	}
}
