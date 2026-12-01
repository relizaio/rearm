/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.TeaProfileService.TeaCaller;

/**
 * Task FDAW-36 (FDAW-25 row 9 (f), 3.3): the caller's standing on a TEA profile object. ORG_ADMIN for
 * an organization admin, SCOPE_PUBLISHER for a holder of PUBLISH_EXTERNALLY at WRITE on the object
 * (PERSPECTIVE and ORGANIZATION: at ORGANIZATION scope), SCOPE_ADMIN otherwise; the two-argument form
 * answers no right. The grants are a real {@code Permissions} behind a mocked organization service.
 */
class AuthorizationServiceTeaCallerTest {

	private final UUID org = UUID.randomUUID();
	private final UUID component = UUID.randomUUID();
	private final UUID otherComponent = UUID.randomUUID();
	private final UUID perspective = UUID.randomUUID();
	private final UUID foreignOrg = UUID.randomUUID();
	private final UUID foreignComponent = UUID.randomUUID();
	private UserPermission.Permissions foreignGrants;
	private AuthorizationService svc;
	private UserPermission.Permissions grants;
	private UserData ud;

	@BeforeEach
	void wire() {
		svc = new AuthorizationService();
		OrganizationService organizationService = mock(OrganizationService.class);
		GetOrganizationService getOrganizationService = mock(GetOrganizationService.class);
		OrganizationData od = new OrganizationData();
		od.setUuid(org);
		lenient().when(getOrganizationService.getOrganizationData(org)).thenReturn(Optional.of(od));
		grants = new UserPermission.Permissions();
		lenient().when(organizationService.obtainCombinedUserOrgPermissions(any(), eq(org))).thenReturn(grants);
		foreignGrants = new UserPermission.Permissions();
		lenient().when(organizationService.obtainCombinedUserOrgPermissions(any(), eq(foreignOrg)))
				.thenReturn(foreignGrants);
		ReflectionTestUtils.setField(svc, "organizationService", organizationService);
		ReflectionTestUtils.setField(svc, "getOrganizationService", getOrganizationService);
		ReflectionTestUtils.setField(svc, "getComponentService", new GetComponentService(null) {
			@Override public Optional<ComponentData> getComponentData(UUID uuid) {
				if (!component.equals(uuid) && !otherComponent.equals(uuid) && !foreignComponent.equals(uuid)) {
					return Optional.empty();
				}
				ComponentData cd = new ComponentData();
				cd.setUuid(uuid);
				cd.setOrg(foreignComponent.equals(uuid) ? foreignOrg : org);
				return Optional.of(cd);
			}
			@Override public List<ComponentData> listComponentsByProduct(UUID productUuid) {
				return List.of();
			}
		});
		ud = UserData.userDataFactory("u", "u@example.com", List.of(org), null, OauthType.RELIZA_KEYCLOAK_OWN, true);
		ReflectionTestUtils.setField(ud, "uuid", UUID.randomUUID());
	}

	private void grant(PermissionScope scope, UUID object, PermissionType type, PermissionFunction... functions) {
		grants.setPermission(org, scope, object, type, List.of(functions), null);
	}

	private TeaCaller callerOn(TeaProfileScope scope, UUID object) {
		return svc.teaCaller(ud, org, scope, object);
	}

	@Test
	void anOrganizationAdminIsOrgAdminEverywhere() {
		grant(PermissionScope.ORGANIZATION, org, PermissionType.ADMIN);
		assertEquals(TeaCaller.ORG_ADMIN, callerOn(TeaProfileScope.COMPONENT, component));
		assertEquals(TeaCaller.ORG_ADMIN, callerOn(TeaProfileScope.PERSPECTIVE, perspective));
		assertEquals(TeaCaller.ORG_ADMIN, callerOn(TeaProfileScope.ORGANIZATION, null));
		assertEquals(TeaCaller.ORG_ADMIN, svc.teaCaller(ud, org));
	}

	@Test
	void aComponentHolderIsAPublisherOnThatComponentOnly() {
		grant(PermissionScope.COMPONENT, component, PermissionType.ADMIN, PermissionFunction.RESOURCE,
				PermissionFunction.PUBLISH_EXTERNALLY);
		assertEquals(TeaCaller.SCOPE_PUBLISHER, callerOn(TeaProfileScope.COMPONENT, component));
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, otherComponent),
				"a grant on another component is no right on this one");
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.PERSPECTIVE, perspective),
				"a perspective row needs the right at organization scope");
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.ORGANIZATION, null));
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.teaCaller(ud, org), "the two-argument form answers no right");
	}

	@Test
	void anOrganizationScopeHolderIsAPublisherOnEveryObject() {
		grant(PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, PermissionFunction.RESOURCE,
				PermissionFunction.PUBLISH_EXTERNALLY);
		assertEquals(TeaCaller.SCOPE_PUBLISHER, callerOn(TeaProfileScope.COMPONENT, component));
		assertEquals(TeaCaller.SCOPE_PUBLISHER, callerOn(TeaProfileScope.PERSPECTIVE, perspective));
		assertEquals(TeaCaller.SCOPE_PUBLISHER, callerOn(TeaProfileScope.ORGANIZATION, null));
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.teaCaller(ud, org));
	}

	@Test
	void aReadOnlyHoldingIsAScopeAdmin() {
		grant(PermissionScope.COMPONENT, component, PermissionType.READ_ONLY, PermissionFunction.PUBLISH_EXTERNALLY);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, component), "WRITE is required");
	}

	@Test
	void aComponentAdminWithoutTheFunctionIsAScopeAdmin() {
		grant(PermissionScope.COMPONENT, component, PermissionType.ADMIN, PermissionFunction.RESOURCE);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, component));
	}

	@Test
	void anUnknownObjectNoUserOrNoOrgIsAScopeAdmin() {
		grant(PermissionScope.COMPONENT, component, PermissionType.ADMIN, PermissionFunction.PUBLISH_EXTERNALLY);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, UUID.randomUUID()));
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, null));
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.teaCaller(null, org, TeaProfileScope.COMPONENT, component));
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.teaCaller(ud, null, TeaProfileScope.COMPONENT, component));
	}

	@Test
	void aComponentOfAnotherOrganizationIsAScopeAdminForAHolderOnIt() {
		// mutation (FDAW-55): the component must belong to the org the mutation names
		foreignGrants.setPermission(foreignOrg, PermissionScope.COMPONENT, foreignComponent, PermissionType.ADMIN,
				List.of(PermissionFunction.RESOURCE, PermissionFunction.PUBLISH_EXTERNALLY), null);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.COMPONENT, foreignComponent));
	}

	@Test
	void anOrganizationScopeHoldingNeedsTheFunctionAtWrite() {
		// mutation (FDAW-55): the organization-scope branch checks PUBLISH_EXTERNALLY and WRITE as the component one does
		grant(PermissionScope.ORGANIZATION, org, PermissionType.READ_ONLY, PermissionFunction.RESOURCE,
				PermissionFunction.PUBLISH_EXTERNALLY);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.ORGANIZATION, null), "WRITE is required");
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.PERSPECTIVE, perspective), "WRITE is required");
		grant(PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, PermissionFunction.RESOURCE);
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.ORGANIZATION, null), "the function is required");
		assertEquals(TeaCaller.SCOPE_ADMIN, callerOn(TeaProfileScope.PERSPECTIVE, perspective),
				"the function is required");
	}

	@Test
	void aGlobalAdminIsOrgAdmin() {
		ReflectionTestUtils.setField(ud, "globalAdmin", true);
		assertEquals(TeaCaller.ORG_ADMIN, callerOn(TeaProfileScope.COMPONENT, component));
	}
}
