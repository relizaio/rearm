/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.RelizaObject;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.service.AuthorizationService;

/**
 * FDAW-344 architecture 4(a): UnknownObjectRefusal.requireReadableRelease, the one readable-release rule. A present
 * release with an organization goes to the RELEASE READ authorization with the passed function; a missing one, or one
 * without an organization for anyone but a global administrator, is refused after the system check like a forbidden
 * one, and only a global administrator reads Release not found.
 */
class UnknownObjectRefusalReleaseTest {

	private static final String SEALED = "System is sealed. Please unseal the system first.";

	private final AuthorizationService authz = mock(AuthorizationService.class);
	private final UserData member = mock(UserData.class);
	private final UserData admin = mock(UserData.class);
	private final ReleaseData rd = mock(ReleaseData.class);
	private final UUID uuid = UUID.randomUUID();

	@BeforeEach
	void wire() {
		when(admin.isGlobalAdmin()).thenReturn(true);
		when(rd.getUuid()).thenReturn(uuid);
		when(rd.getOrg()).thenReturn(UUID.randomUUID());
	}

	private void sealed() throws RelizaException {
		doThrow(new RelizaException(SEALED)).when(authz).validateSystemOperational(any());
	}

	private void verifyAuthorized(UserData caller, PermissionFunction fn) throws RelizaException {
		verify(authz, times(1)).isUserAuthorizedForObjectGraphQL(caller, fn, PermissionScope.RELEASE, uuid,
				List.<RelizaObject>of(rd), CallType.READ);
	}

	private void verifyNotAuthorized() throws RelizaException {
		verify(authz, never()).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
	}

	@Test
	void aReadableReleaseIsReturnedWithThePassedFunctionAndNoSystemCheckOfItsOwn() throws Exception {
		for (PermissionFunction fn : List.of(PermissionFunction.RESOURCE, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionFunction.ARTIFACT_DOWNLOAD)) {
			AuthorizationService a = mock(AuthorizationService.class);
			assertSame(rd, UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, a, fn));
			verify(a, times(1)).isUserAuthorizedForObjectGraphQL(member, fn, PermissionScope.RELEASE, uuid,
					List.<RelizaObject>of(rd), CallType.READ);
			verify(a, never()).validateSystemOperational(any());
		}
	}

	@Test
	void theAuthorizationsRefusalPassesThroughUnwrapped() throws Exception {
		AccessDeniedException x = new AccessDeniedException("x");
		doThrow(x).when(authz).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
		AccessDeniedException thrown = assertThrows(AccessDeniedException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, authz,
						PermissionFunction.RESOURCE));
		assertSame(x, thrown);
		assertEquals("x", thrown.getMessage());
	}

	@Test
	void aGlobalAdministratorReadsAPresentRelease() throws Exception {
		assertSame(rd, UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), admin, authz,
				PermissionFunction.RESOURCE));
		verifyAuthorized(admin, PermissionFunction.RESOURCE);
	}

	@Test
	void anArchivedReleaseIsReadable() throws Exception {
		when(rd.getStatus()).thenReturn(ReleaseStatus.ARCHIVED);
		assertSame(rd, UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, authz,
				PermissionFunction.RESOURCE));
		verifyAuthorized(member, PermissionFunction.RESOURCE);
	}

	@Test
	void aCancelledOrRejectedReleaseIsReadable() throws Exception {
		for (ReleaseLifecycle lifecycle : List.of(ReleaseLifecycle.CANCELLED, ReleaseLifecycle.REJECTED)) {
			AuthorizationService a = mock(AuthorizationService.class);
			when(rd.getLifecycle()).thenReturn(lifecycle);
			assertSame(rd, UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, a,
					PermissionFunction.RESOURCE), lifecycle.name());
		}
	}

	@Test
	void aMissingReleaseIsRefusedToAMemberLikeAForbiddenOneAfterTheSystemCheck() throws Exception {
		for (Optional<ReleaseData> found : Arrays.<Optional<ReleaseData>>asList(Optional.empty(), null)) {
			AuthorizationService a = mock(AuthorizationService.class);
			AccessDeniedException e = assertThrows(AccessDeniedException.class,
					() -> UnknownObjectRefusal.requireReadableRelease(found, member, a, PermissionFunction.RESOURCE));
			assertEquals("Release not found", e.getMessage());
			verify(a, never()).isUserAuthorizedForObjectGraphQL(any(), any(), any(), any(), any(), any());
			verify(a, times(1)).validateSystemOperational(CallType.READ);
		}
	}

	@Test
	void aMissingReleaseReadsReleaseNotFoundForAGlobalAdministrator() throws Exception {
		RelizaException e = assertThrows(RelizaException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.empty(), admin, authz,
						PermissionFunction.RESOURCE));
		assertEquals(UnknownObjectRefusal.RELEASE_NOT_FOUND, e.getMessage());
		assertEquals("Release not found", e.getMessage());
		verifyNotAuthorized();
	}

	@Test
	void aReleaseWithoutAnOrganizationIsRefusedToAMemberBeforeTheAuthorization() throws Exception {
		when(rd.getOrg()).thenReturn(null);
		AccessDeniedException e = assertThrows(AccessDeniedException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, authz,
						PermissionFunction.RESOURCE));
		assertEquals("Release not found", e.getMessage());
		verifyNotAuthorized();
		verify(authz, times(1)).validateSystemOperational(CallType.READ);
	}

	@Test
	void aReleaseWithoutAnOrganizationGoesToTheAuthorizationForAGlobalAdministrator() throws Exception {
		when(rd.getOrg()).thenReturn(null);
		assertSame(rd, UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), admin, authz,
				PermissionFunction.RESOURCE));
		verifyAuthorized(admin, PermissionFunction.RESOURCE);
	}

	@Test
	void aSealedSystemAnswersWithItsOwnRefusalForAReleaseWithoutAnOrganization() throws Exception {
		when(rd.getOrg()).thenReturn(null);
		sealed();
		RelizaException e = assertThrows(RelizaException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.of(rd), member, authz,
						PermissionFunction.RESOURCE));
		assertEquals(SEALED, e.getMessage());
		verifyNotAuthorized();
	}

	@Test
	void aSealedSystemAnswersWithItsOwnRefusalForAMissingReleaseBeforeTheAdminCheck() throws Exception {
		sealed();
		RelizaException e = assertThrows(RelizaException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.empty(), member, authz,
						PermissionFunction.RESOURCE));
		assertEquals(SEALED, e.getMessage());
		verifyNotAuthorized();
		verify(member, never()).isGlobalAdmin();
	}

	@Test
	void aSealedSystemAnswersAGlobalAdministratorWithItsOwnRefusalNotReleaseNotFound() throws Exception {
		sealed();
		RelizaException e = assertThrows(RelizaException.class,
				() -> UnknownObjectRefusal.requireReadableRelease(Optional.empty(), admin, authz,
						PermissionFunction.RESOURCE));
		assertEquals(SEALED, e.getMessage());
		verifyNotAuthorized();
	}
}
