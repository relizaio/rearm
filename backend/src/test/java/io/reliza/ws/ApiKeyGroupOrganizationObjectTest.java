/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.ApiKeyGroupKind;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ApiKeyData;
import io.reliza.model.ApiKeyGroupData;
import io.reliza.model.Organization;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateApiKeyGroupDto;

/**
 * updateApiKeyGroup refuses an ORGANIZATION element whose objectId is not the group's organization (task FDAW-296,
 * architecture-4 section 3.7, cases 20-25): on INTERNAL and CUSTOMER groups, after the group's authorization and
 * before any write, while a null element is still skipped as before.
 */
public class ApiKeyGroupOrganizationObjectTest extends ApiKeyGroupTestBase {

	private static final String BAD_REQUEST = "BAD_REQUEST";
	private static final String REFUSED_1 = "apiKeyGroup.permissions[1].objectId: must be the organization";

	private static Map<String, Object> el(PermissionScope scope, UUID objectId, PermissionType type) {
		Map<String, Object> m = new HashMap<>();
		m.put("scope", scope.name());
		m.put("objectId", objectId.toString());
		m.put("type", type.name());
		return m;
	}

	/** The input as a HashMap and its list as an ArrayList, so a null element can be sent. */
	private static Map<String, Object> input(ApiKeyGroupData g, Object... permissions) {
		Map<String, Object> in = new HashMap<>();
		in.put("groupId", g.getUuid().toString());
		List<Object> l = new ArrayList<>();
		for (Object p : permissions) l.add(p);
		in.put("permissions", l);
		return in;
	}

	private Set<UserPermission> perms(ApiKeyGroupData g) {
		ApiKeyGroupData s = stored(g);
		return Set.copyOf(s.getOrgPermissions(s.getOrg()));
	}

	private Set<UserPermission> orgGrants(Set<UserPermission> ps) {
		return ps.stream().filter(p -> PermissionScope.ORGANIZATION == p.getScope()).collect(Collectors.toSet());
	}

	private <S> void refused(ExecutionResult r, String message, Supplier<S> state, S before, UUID... sent) {
		assertEquals(1, r.getErrors().size(), "one refusal: " + r.getErrors());
		GraphQLError err = r.getErrors().get(0);
		assertEquals(message, err.getMessage());
		assertEquals(BAD_REQUEST, String.valueOf(err.getErrorType()));
		assertTrue(null == err.getExtensions() || err.getExtensions().isEmpty(), String.valueOf(err.getExtensions()));
		for (String internal : List.of("Internal server error", "Exception", "io.reliza")) {
			assertFalse(err.getMessage().contains(internal), err.getMessage());
		}
		for (UUID u : sent) assertFalse(err.getMessage().contains(u.toString()), err.getMessage());
		assertEquals(before, state.get());
	}

	record Rig(Organization org, UserData admin, ApiKey key, ApiKeyGroupData group) {}

	/** An INTERNAL group with a FREEFORM member key and its org-wide READ_ONLY row; the admin signed in. */
	private Rig rig() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		ApiKey k = freeform(org, "fdaw296");
		ApiKeyGroupData g = newGroup(org);
		setMembers(g, k.getUuid());
		setPermissions(g, orgWide(org, PermissionType.READ_ONLY));
		signInAs(admin);
		return new Rig(org, admin, k, g);
	}

	// case 20
	@Test
	public void anInternalGroupRefusesAnOrganizationElementOnAnotherObject() throws RelizaException {
		Rig w = rig();
		UUID other = UUID.randomUUID();
		Set<UserPermission> before = perms(w.group());
		refused(gqlUpdate(input(w.group(), el(PermissionScope.ORGANIZATION, w.org().getUuid(), PermissionType.READ_ONLY),
				el(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN))), REFUSED_1, () -> perms(w.group()), before,
				other, w.org().getUuid(), w.group().getUuid());
		ApiKeyData akd = ApiKeyData.dataFromRecord(apiKeyService.getApiKey(w.key().getUuid()).orElseThrow());
		Set<UserPermission> effective = orgGrants(authorizationService.effectiveStoredKeyPermissions(w.key().getUuid(),
				ApiTypeEnum.FREEFORM, akd, w.org().getUuid()));
		assertEquals(1, effective.size(), effective.toString());
		UserPermission only = effective.iterator().next();
		assertEquals(w.org().getUuid(), only.getObject());
		assertEquals(PermissionType.READ_ONLY, only.getType());
	}

	// case 21
	@Test
	public void theIndexCountsANullElement() throws RelizaException {
		Rig w = rig();
		UUID other = UUID.randomUUID();
		Set<UserPermission> before = perms(w.group());
		refused(gqlUpdate(input(w.group(), null, el(PermissionScope.ORGANIZATION, other, PermissionType.ADMIN))), REFUSED_1,
				() -> perms(w.group()), before, other, w.org().getUuid());
	}

	// case 22: R-6, the null element is still skipped
	@Test
	public void aNullElementIsStillSkipped() throws RelizaException {
		Rig w = rig();
		ExecutionResult r = gqlUpdate(input(w.group(), null,
				el(PermissionScope.ORGANIZATION, w.org().getUuid(), PermissionType.READ_WRITE)));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Set<UserPermission> org = orgGrants(perms(w.group()));
		assertEquals(1, org.size(), org.toString());
		UserPermission only = org.iterator().next();
		assertEquals(w.org().getUuid(), only.getObject());
		assertEquals(PermissionType.READ_WRITE, only.getType());
	}

	// case 23
	@Test
	public void aCustomerGroupRefusesItToo() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = member(org, PermissionType.ADMIN);
		ApiKeyGroupData g = apiKeyGroupService.createApiKeyGroup(CreateApiKeyGroupDto.builder().name("akg-" + UUID.randomUUID())
				.org(org.getUuid()).kind(ApiKeyGroupKind.CUSTOMER).build(), WU);
		signInAs(admin);
		UUID other = UUID.randomUUID();
		Set<UserPermission> before = perms(g);
		refused(gqlUpdate(input(g, el(PermissionScope.ORGANIZATION, other, PermissionType.READ_ONLY))),
				"apiKeyGroup.permissions[0].objectId: must be the organization", () -> perms(g), before, other, org.getUuid());
	}

	// case 24: the authorization answers first
	@Test
	public void aCallerWhoIsNotAnAdminGetsNotAuthorized() throws RelizaException {
		Rig w = rig();
		Set<UserPermission> before = perms(w.group());
		signInAs(member(w.org(), PermissionType.READ_ONLY));
		ExecutionResult r = gqlUpdate(input(w.group(), el(PermissionScope.ORGANIZATION, w.org().getUuid(), PermissionType.READ_ONLY),
				el(PermissionScope.ORGANIZATION, UUID.randomUUID(), PermissionType.ADMIN)));
		assertEquals("Not authorized", onlyError(r));
		assertEquals(before, perms(w.group()));
	}

	// case 25
	@Test
	public void anUpdateWithoutPermissionsIsUnaffected() throws RelizaException {
		Rig w = rig();
		Set<UserPermission> before = perms(w.group());
		Map<String, Object> in = new HashMap<>();
		in.put("groupId", w.group().getUuid().toString());
		in.put("name", "renamed-" + UUID.randomUUID());
		ExecutionResult r = gqlUpdate(in);
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		assertEquals(before, perms(w.group()));
	}
}
