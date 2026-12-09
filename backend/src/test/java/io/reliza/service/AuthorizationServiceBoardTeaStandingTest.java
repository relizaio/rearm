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
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.TeaProfileService.TeaCaller;

/**
 * Task FDAW-57 (FDAW-36c; FDAW-25 row 32, F-21 item (4)): the board paths keep the two-argument
 * standing and never carry SCOPE_PUBLISHER. A holder of PUBLISH_EXTERNALLY at ORGANIZATION scope is a
 * SCOPE_PUBLISHER on a TEA profile object, and a SCOPE_ADMIN on a board's perspective consent; an
 * organization admin is ORG_ADMIN on both; no consent and no key answers SCOPE_ADMIN.
 */
class AuthorizationServiceBoardTeaStandingTest {

	private final UUID org = UUID.randomUUID();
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
		ReflectionTestUtils.setField(svc, "organizationService", organizationService);
		ReflectionTestUtils.setField(svc, "getOrganizationService", getOrganizationService);
		ud = UserData.userDataFactory("u", "u@example.com", List.of(org), null, OauthType.RELIZA_KEYCLOAK_OWN, true);
		ReflectionTestUtils.setField(ud, "uuid", UUID.randomUUID());
	}

	@Test
	void anOrganizationScopeHolderIsAScopeAdminOnTheBoardPath() {
		grants.setPermission(org, PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE,
				List.of(PermissionFunction.RESOURCE, PermissionFunction.PUBLISH_EXTERNALLY), null);
		assertEquals(TeaCaller.SCOPE_PUBLISHER, svc.teaCaller(ud, org, TeaProfileScope.ORGANIZATION, org));
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.perspectiveConsent(ud, org).teaCaller());
	}

	@Test
	void anOrganizationAdminIsOrgAdminOnTheBoardPath() {
		grants.setPermission(org, PermissionScope.ORGANIZATION, org, PermissionType.ADMIN, List.of(), null);
		assertEquals(TeaCaller.ORG_ADMIN, svc.perspectiveConsent(ud, org).teaCaller());
	}

	@Test
	void noConsentAndNoKeyAreScopeAdmins() throws RelizaException {
		assertEquals(TeaCaller.SCOPE_ADMIN, BoardPerspectiveService.PerspectiveConsent.NONE.teaCaller());
		assertEquals(TeaCaller.SCOPE_ADMIN, svc.perspectiveConsent((UserData) null, org).teaCaller());
		assertEquals(TeaCaller.SCOPE_ADMIN,
				svc.perspectiveConsent((io.reliza.common.CommonVariables.AuthHeaderParse) null, org).teaCaller());
	}
}
