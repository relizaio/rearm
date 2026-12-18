/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.SystemInfoService;
import io.reliza.service.UserService;

/**
 * FDAW-386 (gate g3): inactivateUser and reactivateUser check ADMIN of the stored default organization when it
 * exists, else a global admin; a stored default organization that no longer exists falls back to the global-admin
 * gate instead of throwing NullPointerException, and a refusal propagates before the user is written.
 */
@ExtendWith(MockitoExtension.class)
class AdminDataFetcherDefaultOrgGateTest {

	enum Op { INACTIVATE, REACTIVATE }

	private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-000000000386");

	@Mock private AuthorizationService authorizationService;
	@Mock private GetOrganizationService getOrganizationService;
	@Mock private UserService userService;
	@Mock private SystemInfoService systemInfoService;
	@InjectMocks private AdminDataFetcher fetcher;

	private final UUID target = UUID.randomUUID();
	private final UserData caller = mock(UserData.class);
	private final OrganizationData od = mock(OrganizationData.class);
	private final UserData result = mock(UserData.class);

	@BeforeEach
	void ownSecurityContext() {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(mock(JwtAuthenticationToken.class));
		SecurityContextHolder.setContext(ctx);
		when(userService.getUserDataByAuth(any())).thenReturn(Optional.of(caller));
	}

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	private UserData call(Op op) throws RelizaException {
		return switch (op) {
			case INACTIVATE -> fetcher.inactivateUser(target);
			case REACTIVATE -> fetcher.reactivateUser(target);
		};
	}

	private UserData serviceCall(Op op) {
		return switch (op) {
			case INACTIVATE -> userService.softDeleteUser(eq(target), any());
			case REACTIVATE -> userService.reactivateUser(eq(target), any());
		};
	}

	@ParameterizedTest
	@EnumSource(Op.class)
	void presentDefaultOrgChecksAdminOnIt(Op op) throws Exception {
		when(systemInfoService.getDefaultOrg()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(ORG)).thenReturn(Optional.of(od));
		when(serviceCall(op)).thenReturn(result);

		assertSame(result, call(op));
		verify(authorizationService, times(1)).isUserAuthorizedForObjectGraphQL(caller, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, ORG, List.of(od), CallType.ADMIN);
		verify(authorizationService, never()).authorize(any(), any());
	}

	@ParameterizedTest
	@EnumSource(Op.class)
	void presentDefaultOrgRefusalPropagates(Op op) throws Exception {
		when(systemInfoService.getDefaultOrg()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(ORG)).thenReturn(Optional.of(od));
		AccessDeniedException denied = new AccessDeniedException("Not authorized");
		doThrow(denied).when(authorizationService).isUserAuthorizedForObjectGraphQL(caller, PermissionFunction.RESOURCE,
				PermissionScope.ORGANIZATION, ORG, List.of(od), CallType.ADMIN);

		AccessDeniedException thrown = assertThrows(AccessDeniedException.class, () -> call(op));
		assertSame(denied, thrown);
		verify(userService, never());
		serviceCall(op);
		verify(authorizationService, never()).authorize(any(), any());
	}

	@ParameterizedTest
	@EnumSource(Op.class)
	void noDefaultOrgChecksGlobalAdmin(Op op) throws Exception {
		when(systemInfoService.getDefaultOrg()).thenReturn(null);
		when(serviceCall(op)).thenReturn(result);

		assertSame(result, call(op));
		verify(authorizationService, times(1)).authorize(caller, CallType.GLOBAL_ADMIN);
		verify(getOrganizationService, never()).getOrganizationData(any());
		verify(authorizationService, never()).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
	}

	@ParameterizedTest
	@EnumSource(Op.class)
	void missingDefaultOrgFallsBackToGlobalAdmin(Op op) throws Exception {
		when(systemInfoService.getDefaultOrg()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(ORG)).thenReturn(Optional.empty());
		when(serviceCall(op)).thenReturn(result);

		UserData returned = assertDoesNotThrow(() -> call(op));
		assertSame(result, returned);
		verify(authorizationService, times(1)).authorize(caller, CallType.GLOBAL_ADMIN);
		verify(authorizationService, never()).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
	}

	@ParameterizedTest
	@EnumSource(Op.class)
	void missingDefaultOrgRefusalPropagates(Op op) throws Exception {
		when(systemInfoService.getDefaultOrg()).thenReturn(ORG);
		when(getOrganizationService.getOrganizationData(ORG)).thenReturn(Optional.empty());
		AccessDeniedException denied = new AccessDeniedException("Not authorized");
		doThrow(denied).when(authorizationService).authorize(caller, CallType.GLOBAL_ADMIN);

		AccessDeniedException thrown = assertThrows(AccessDeniedException.class, () -> call(op));
		assertSame(denied, thrown);
		verify(userService, never());
		serviceCall(op);
	}
}
