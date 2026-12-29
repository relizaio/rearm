/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.AuthorizationStatus;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.OrganizationData;
import io.reliza.model.User;
import io.reliza.model.UserData;

/**
 * FDAW-363 architecture 3.5 and 4.3 (cases 10-15): the authorization outcomes for an account whose record holds no
 * usable address. AuthorizationService is unchanged; what moves is the value UserData.isPrimaryEmailVerified() gives,
 * or that it gives instead of throwing a NullPointerException. One grant (a no-address global administrator at the
 * GLOBAL_ADMIN gates and the org-wide READ arm) and one denial (the legacy blank row is no longer verified).
 */
class AuthorizationServiceNoAddressTest {

	private final UUID org = UUID.randomUUID();
	private AuthorizationService svc;

	@BeforeEach
	void wire() {
		svc = new AuthorizationService();
		OrganizationService organizationService = mock(OrganizationService.class);
		GetOrganizationService getOrganizationService = mock(GetOrganizationService.class);
		OrganizationData od = new OrganizationData();
		od.setUuid(org);
		lenient().when(getOrganizationService.getOrganizationData(org)).thenReturn(Optional.of(od));
		ReflectionTestUtils.setField(svc, "organizationService", organizationService);
		ReflectionTestUtils.setField(svc, "getOrganizationService", getOrganizationService);
	}

	// the record builders of UserDataEmailTest (io.reliza.model), copied: UserData's visibility is not widened
	private static Map<String, Object> address(String email, boolean primary) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put(CommonVariables.EMAIL_FIELD, email);
		m.put(CommonVariables.IS_PRIMARY_FIELD, primary);
		m.put(CommonVariables.IS_VERIFIED_FIELD, true);
		m.put(CommonVariables.ORGANIZATION_FIELD, new ArrayList<String>());
		return m;
	}

	private static UserData user(String email, List<Map<String, Object>> allEmails) {
		Map<String, Object> rec = new LinkedHashMap<>();
		rec.put(CommonVariables.NAME_FIELD, "Writer One");
		rec.put(CommonVariables.EMAIL_FIELD, email);
		rec.put(CommonVariables.ALL_EMAILS_FIELD, allEmails);
		rec.put(CommonVariables.ORGANIZATION_FIELD, new ArrayList<String>());
		User u = new User();
		u.setUuid(UUID.randomUUID());
		u.setRecordData(rec);
		return UserData.dataFromRecord(u);
	}

	private static UserData nullEntry() {
		return user(null, List.of(address(null, true)));
	}

	private static UserData globalAdmin(UserData ud) {
		ReflectionTestUtils.setField(ud, "globalAdmin", true);
		return ud;
	}

	private static UserData accepted(UserData ud) {
		ReflectionTestUtils.setField(ud, "oauthId", "sub");
		ud.setPoliciesAccepted(true);
		return ud;
	}

	// 4.3 case 10
	@Test
	void nullEntryGlobalAdminPassesTheGlobalAdminGate() {
		UserData legacy = globalAdmin(nullEntry());
		assertDoesNotThrow(() -> svc.authorize(legacy, CallType.GLOBAL_ADMIN));
		UserData fresh = globalAdmin(UserData.userDataFactory("n", null, List.of(), "sub",
				OauthType.RELIZA_KEYCLOAK_OWN, true));
		assertDoesNotThrow(() -> svc.authorize(fresh, CallType.GLOBAL_ADMIN));
	}

	// 4.3 case 11
	@Test
	void nullEntryNonAdminIsRefusedNotErrored() {
		UserData ud = nullEntry();
		assertThrows(AccessDeniedException.class, () -> svc.authorize(ud, CallType.GLOBAL_ADMIN));
		assertThrows(AccessDeniedException.class, () -> svc.authorize(ud, CallType.INIT));
	}

	// 4.3 case 12
	@Test
	void noAddressGlobalAdminIsRefusedAtInit() {
		UserData ud = globalAdmin(nullEntry());
		assertThrows(AccessDeniedException.class, () -> svc.authorize(ud, CallType.INIT));
	}

	// 4.3 case 13
	@Test
	void nullEntryAcceptedGlobalAdminPassesOrgWideRead() {
		assertEquals(AuthorizationStatus.AUTHORIZED,
				svc.isUserAuthorizedOrgWide(globalAdmin(accepted(nullEntry())), org, CallType.READ));
		assertEquals(AuthorizationStatus.FORBIDDEN,
				svc.isUserAuthorizedOrgWide(accepted(nullEntry()), org, CallType.READ));
	}

	// 4.3 case 14 (F-2, the one denial): a verified blank entry proves no address
	@Test
	void blankRowIsNoLongerVerified() {
		UserData ud = accepted(user("", List.of(address("", true))));
		assertThrows(AccessDeniedException.class, () -> svc.authorize(ud, CallType.INIT));
		assertEquals(AuthorizationStatus.FORBIDDEN, svc.isUserAuthorizedOrgWide(ud, org, CallType.INIT));
		UserData admin = globalAdmin(accepted(user("", List.of(address("", true)))));
		assertDoesNotThrow(() -> svc.authorize(admin, CallType.GLOBAL_ADMIN));
		assertEquals(AuthorizationStatus.AUTHORIZED, svc.isUserAuthorizedOrgWide(admin, org, CallType.READ));
	}

	// 4.3 case 15 (control): passes before and after FDAW-363
	@Test
	void verifiedAddressIsUnchanged() {
		UserData ud = accepted(user("a@example.com", List.of(address("a@example.com", true))));
		assertDoesNotThrow(() -> svc.authorize(ud, CallType.INIT));
		assertEquals(AuthorizationStatus.AUTHORIZED, svc.isUserAuthorizedOrgWide(ud, org, CallType.INIT));
		assertThrows(AccessDeniedException.class, () -> svc.authorize(ud, CallType.GLOBAL_ADMIN));
	}
}
