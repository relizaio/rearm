/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.TeaGrantBasis;
import io.reliza.model.Organization;
import io.reliza.model.TeaProfile;
import io.reliza.model.TeaProfileData;
import io.reliza.model.TeaProfileData.TeaAutoPublish;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.TeaProfileService.TeaCaller;

/**
 * Task FDAW-36 (FDAW-25 row 9 (f), the fetcher half; REQ-5): publish at shipped through the user
 * GraphQL API against the test database. A holder of PUBLISH_EXTERNALLY on the component without
 * organization ADMIN reaches the service as SCOPE_PUBLISHER from both mutations; the stamp is never a
 * field; {@code autoPublishState} answers OFF, ARMED and NEEDS_CONFIRMATION.
 */
public class TeaProfileAutoPublishGraphqlIntegrationTest extends TeaProfileGraphqlIntegrationTestBase {

	private static final String SAVE_AP = "mutation($o: ID!, $s: TeaProfileScope!, $ob: ID, $p: TeaProfileInput!) {"
			+ " saveTeaProfile(org: $o, scope: $s, object: $ob, profile: $p) { uuid publishing autoPublish autoPublishState } }";
	private static final String PROFILE_AP = "query($o: ID!, $s: TeaProfileScope!, $ob: ID) {"
			+ " teaProfile(org: $o, scope: $s, object: $ob) { uuid autoPublish autoPublishState } }";
	private static final String VIEW_AP = "query($o: ID!, $s: TeaProfileScope!, $ob: ID) {"
			+ " teaProfileEditorView(org: $o, scope: $s, object: $ob) { stored { autoPublish autoPublishState }"
			+ " effective { profile { autoPublish autoPublishState } } parent { profile { autoPublish autoPublishState } } } }";

	@MockitoSpyBean private TeaProfileService teaProfileService;

	/** A component ADMIN who also holds PUBLISH_EXTERNALLY on it, and no organization ADMIN. */
	private UserData holder(Organization org, Component c) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Tea " + tag, "fdaw36-" + tag + "@tea.io", true, List.of(org.getUuid()),
				"fdaw36-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.COMPONENT, c.getUuid(),
				PermissionType.ADMIN, List.of(PermissionFunction.RESOURCE, PermissionFunction.PUBLISH_EXTERNALLY), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private Map<String, Object> saveAp(UserData u, Organization org, String scope, UUID object, Map<String, Object> p) {
		return ok(exec(u, SAVE_AP, "o", org.getUuid().toString(), "s", scope, "ob",
				null == object ? null : object.toString(), "p", p), "saveTeaProfile");
	}

	private TeaProfileData stored(Organization org, TeaProfileScope scope, UUID object) {
		return teaProfileService.getProfile(org.getUuid(), scope, object).orElseThrow();
	}

	@Test
	public void aHolderReachesTheServiceAsAPublisherFromSaveAndDelete() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		UserData h = holder(org, c);

		Map<String, Object> saved = saveAp(h, org, "COMPONENT", c.getUuid(),
				profile("mode", "OVERRIDE", "publishing", "ENABLED", "autoPublish", "AT_SHIPPED"));
		assertEquals("AT_SHIPPED", saved.get("autoPublish"));
		assertEquals("ARMED", saved.get("autoPublishState"));
		verify(teaProfileService).saveProfile(eq(org.getUuid()), eq(TeaProfileScope.COMPONENT), eq(c.getUuid()), any(),
				eq(TeaCaller.SCOPE_PUBLISHER), any());
		TeaProfileData row = stored(org, TeaProfileScope.COMPONENT, c.getUuid());
		assertNotNull(row.getAutoPublishStamp());
		assertEquals(TeaGrantBasis.PUBLISH_EXTERNALLY, row.getAutoPublishStamp().basis());
		assertEquals(h.getUuid(), row.getAutoPublishStamp().by());
		assertEquals(TeaAutoPublishAuthorization.hashOf(row), row.getAutoPublishStamp().hash());

		Object[] del = { "o", org.getUuid().toString(), "s", "COMPONENT", "ob", c.getUuid().toString() };
		assertEquals(Boolean.TRUE, ok(exec(h, DELETE, del), "deleteTeaProfile"));
		verify(teaProfileService).deleteProfile(eq(org.getUuid()), eq(TeaProfileScope.COMPONENT), eq(c.getUuid()),
				eq(TeaCaller.SCOPE_PUBLISHER), any());
	}

	@Test
	public void aScopeAdminWithoutTheRightIsRefusedAndAnOrgAdminIsStampedOrgAdmin() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Component c = component(org);
		UserData scopeAdmin = user(org, PermissionScope.COMPONENT, c.getUuid());
		failsWith(exec(scopeAdmin, SAVE_AP, "o", org.getUuid().toString(), "s", "COMPONENT", "ob", c.getUuid().toString(),
				"p", profile("mode", "OVERRIDE", "publishing", "ENABLED", "autoPublish", "AT_SHIPPED")),
				"needs the Publish Externally (TEA) permission on this component");
		verify(teaProfileService).saveProfile(eq(org.getUuid()), eq(TeaProfileScope.COMPONENT), eq(c.getUuid()), any(),
				eq(TeaCaller.SCOPE_ADMIN), any());

		UserData admin = admin(org);
		saveAp(admin, org, "ORGANIZATION", null, profile("publishing", "ENABLED", "autoPublish", "AT_SHIPPED"));
		assertEquals(TeaGrantBasis.ORG_ADMIN,
				stored(org, TeaProfileScope.ORGANIZATION, null).getAutoPublishStamp().basis());
	}

	@Test
	public void theStampIsNeverAField() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = admin(org);
		saveAp(admin, org, "ORGANIZATION", null, profile("publishing", "ENABLED", "autoPublish", "AT_SHIPPED"));
		assertNotNull(stored(org, TeaProfileScope.ORGANIZATION, null).getAutoPublishStamp());

		String o = org.getUuid().toString();
		failsWith(exec(admin, "query($o: ID!) { teaProfile(org: $o, scope: ORGANIZATION) { autoPublishStamp } }", "o", o),
				"autoPublishStamp");
		failsWith(exec(admin, "query($o: ID!) { teaProfileEditorView(org: $o, scope: ORGANIZATION)"
				+ " { stored { autoPublishStamp } } }", "o", o), "autoPublishStamp");
		failsWith(exec(admin, "query($o: ID!) { teaProfilesOfOrg(org: $o) { autoPublishStamp } }", "o", o),
				"autoPublishStamp");
		failsWith(exec(admin, SAVE_AP, "o", o, "s", "ORGANIZATION", "ob", null, "p",
				profile("publishing", "ENABLED", "autoPublish", "AT_SHIPPED", "autoPublishStamp", Map.of("hash", "x"))),
				"autoPublishStamp");

		Map<String, Object> read = ok(exec(admin, PROFILE_AP, "o", o, "s", "ORGANIZATION"), "teaProfile");
		assertFalse(read.containsKey("autoPublishStamp"));
		assertEquals("ARMED", read.get("autoPublishState"));
	}

	@Test
	public void autoPublishStateAnswersOffArmedAndNeedsConfirmation() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = admin(org);
		Component c = component(org);
		String o = org.getUuid().toString();

		Map<String, Object> off = saveAp(admin, org, "ORGANIZATION", null, profile("publishing", "ENABLED"));
		assertEquals("DISABLED", off.get("autoPublish"), "an input without autoPublish");
		assertEquals("OFF", off.get("autoPublishState"));

		saveAp(admin, org, "ORGANIZATION", null, profile("publishing", "ENABLED", "autoPublish", "AT_SHIPPED"));
		Map<String, Object> view = view(admin, org, "COMPONENT", c.getUuid());
		assertNull(view.get("stored"));
		Map<String, Object> apView = ok(exec(admin, VIEW_AP, "o", o, "s", "COMPONENT", "ob", c.getUuid().toString()),
				"teaProfileEditorView");
		assertEquals("ARMED", at(apView, "effective.profile.autoPublishState"));
		assertEquals("ARMED", at(apView, "parent.profile.autoPublishState"));

		// the record edited around the service: firing-shaped, the stamp no longer matches
		TeaProfile e = teaProfileRepository.findOrgProfile(org.getUuid()).orElseThrow();
		Map<String, Object> record = new LinkedHashMap<>(e.getRecordData());
		record.put("rawArtifacts", "ALL");
		e.setRecordData(record);
		teaProfileRepository.save(e);
		Map<String, Object> read = ok(exec(admin, PROFILE_AP, "o", o, "s", "ORGANIZATION"), "teaProfile");
		assertEquals("NEEDS_CONFIRMATION", read.get("autoPublishState"));
		assertEquals(TeaAutoPublish.AT_SHIPPED.name(), read.get("autoPublish"));
		List<Map<String, Object>> rows = ok(exec(admin, "query($o: ID!) { teaProfilesOfOrg(org: $o) { autoPublishState } }",
				"o", o), "teaProfilesOfOrg");
		assertEquals("NEEDS_CONFIRMATION", rows.get(0).get("autoPublishState"));

		// the defaults: AT_SHIPPED, publishing DISABLED, never fires
		Organization fresh = testInitializer.obtainOrganization();
		UserData freshAdmin = admin(fresh);
		Map<String, Object> defaults = ok(exec(freshAdmin, VIEW_AP, "o", fresh.getUuid().toString(), "s", "ORGANIZATION",
				"ob", null), "teaProfileEditorView");
		assertEquals("AT_SHIPPED", at(defaults, "effective.profile.autoPublish"));
		assertEquals("OFF", at(defaults, "effective.profile.autoPublishState"));
	}
}
