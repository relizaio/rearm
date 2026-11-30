/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.oss.LicensingConstants;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * Task FDAW-57 (FDAW-36c; FDAW-25 3.3a and row 32, REQ-16) through the user GraphQL API on the test
 * database: the dry-runs carry {@code autoPublishStarts} and {@code autoPublishStartsFor}, and the
 * removal and membership mutations refuse a start to a component admin without PUBLISH_EXTERNALLY with
 * the service's text, while a holder of the right on the component passes. The organization row is
 * ENABLED and not publishing at shipped; perspective Q's row fires (saved by an org admin).
 */
public class TeaProfileAutoPublishTransitionGraphqlIntegrationTest extends TeaProfileGraphqlIntegrationTestBase {

	private static final String EXPOSURE = "query($o: ID!, $s: TeaProfileScope!, $ob: ID) {"
			+ " teaProfileExposureChange(org: $o, scope: $s, object: $ob) { path autoPublishStarts"
			+ " autoPublishStartsFor { component name afterSource afterSourceObject } } }";
	private static final String MEMBERSHIP = "query($c: ID!, $p: [ID!]!) {"
			+ " teaMembershipExposureChange(componentUuid: $c, perspectiveUuids: $p) { path autoPublishStarts"
			+ " autoPublishStartsFor { name } } }";
	private static final String SET = "mutation($c: ID!, $p: [ID!]!) {"
			+ " setPerspectivesOnComponent(componentUuid: $c, perspectiveUuids: $p) { uuid } }";

	/** Every case needs a perspective, and perspectives are ReARM Pro: on CE the class is skipped. */
	@BeforeEach
	void perspectivesArePro() {
		assumeFalse(LicensingConstants.isOssEdition(), "perspectives are ReARM Pro");
	}

	/** A component ADMIN, with PUBLISH_EXTERNALLY on it when {@code holder}, and no organization ADMIN. */
	private UserData componentAdmin(Organization org, Component c, boolean holder) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Tea " + tag, "fdaw57-" + tag + "@tea.io", true, List.of(org.getUuid()),
				"fdaw57-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		List<PermissionFunction> fns = holder ? List.of(PermissionFunction.RESOURCE, PermissionFunction.PUBLISH_EXTERNALLY)
				: List.of(PermissionFunction.RESOURCE);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.COMPONENT, c.getUuid(),
				PermissionType.ADMIN, fns, null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	private static String name(Component c) {
		return io.reliza.model.ComponentData.dataFromRecord(c).getName();
	}

	private record World(Organization org, UserData admin, UUID q) {}

	private World world() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UserData admin = admin(org);
		ok(save(admin, org, "ORGANIZATION", null, profile("publishing", "ENABLED")), "saveTeaProfile");
		UUID q = perspective(admin, org, "fdaw57-q");
		ok(save(admin, org, "PERSPECTIVE", q, profile("publishing", "ENABLED", "autoPublish", "AT_SHIPPED")),
				"saveTeaProfile");
		return new World(org, admin, q);
	}

	@Test
	public void aMembershipStartIsDryRunAndRefusedToAComponentAdminWithoutTheRight() throws RelizaException {
		World w = world();
		Component c = component(w.org());
		String cu = c.getUuid().toString();
		Map<String, Object> dry = ok(exec(w.admin(), MEMBERSHIP, "c", cu, "p", List.of(w.q().toString())),
				"teaMembershipExposureChange");
		assertEquals(Boolean.TRUE, dry.get("autoPublishStarts"));
		assertEquals(List.of(), dry.get("autoPublishStartsFor"));
		assertEquals("NONE", dry.get("path"));

		failsWith(exec(componentAdmin(w.org(), c, false), SET, "c", cu, "p", List.of(w.q().toString())),
				"Only a holder of Publish Externally (TEA) on component " + name(c) + " or an organization admin can"
						+ " change its perspectives: with them, it publishes at shipped through the TEA profile of perspective");
		ok(exec(componentAdmin(w.org(), c, true), SET, "c", cu, "p", List.of(w.q().toString())),
				"setPerspectivesOnComponent");
		Map<String, Object> after = ok(exec(w.admin(), MEMBERSHIP, "c", cu, "p", List.of(w.q().toString())),
				"teaMembershipExposureChange");
		assertEquals(Boolean.FALSE, after.get("autoPublishStarts"), "already firing: nothing starts");
	}

	@Test
	public void aRemovalStartIsDryRunAndRefusedToAComponentAdminWithoutTheRight() throws RelizaException {
		World w = world();
		Component c = component(w.org());
		ok(save(w.admin(), w.org(), "COMPONENT", c.getUuid(), profile("mode", "OVERRIDE", "publishing", "ENABLED")),
				"saveTeaProfile");
		perspectivesOf(w.admin(), c, w.q());
		Map<String, Object> dry = ok(exec(w.admin(), EXPOSURE, "o", w.org().getUuid().toString(), "s", "COMPONENT",
				"ob", c.getUuid().toString()), "teaProfileExposureChange");
		assertEquals(Boolean.TRUE, dry.get("autoPublishStarts"));
		assertEquals(List.of(), dry.get("autoPublishStartsFor"));

		failsWith(delete(componentAdmin(w.org(), c, false), w.org(), "COMPONENT", c.getUuid()),
				"Removing the TEA profile of component " + name(c) + " needs the Publish Externally (TEA) permission"
						+ " or an organization admin: without it, its releases publish at shipped through the TEA profile of"
						+ " perspective");
		assertEquals(Boolean.TRUE, ok(delete(componentAdmin(w.org(), c, true), w.org(), "COMPONENT", c.getUuid()),
				"deleteTeaProfile"));
	}

	@Test
	public void aPerspectiveRowRemovalListsTheMembersThatStart() throws RelizaException {
		World w = world();
		// P's row does not fire; its two members have no row of their own; without it they resolve to Q
		UUID p = perspective(w.admin(), w.org(), "fdaw57-p");
		ok(save(w.admin(), w.org(), "PERSPECTIVE", p, profile("publishing", "ENABLED")), "saveTeaProfile");
		Component m1 = component(w.org());
		Component m2 = component(w.org());
		perspectivesOf(w.admin(), m1, p, w.q());
		perspectivesOf(w.admin(), m2, p, w.q());
		Map<String, Object> dry = ok(exec(w.admin(), EXPOSURE, "o", w.org().getUuid().toString(), "s", "PERSPECTIVE",
				"ob", p.toString()), "teaProfileExposureChange");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> starting = (List<Map<String, Object>>) dry.get("autoPublishStartsFor");
		List<String> expected = java.util.stream.Stream.of(name(m1), name(m2))
				.sorted(TeaProfileResolver.NAME_ORDER).toList();
		assertEquals(expected, starting.stream().map(s -> (String) s.get("name")).toList());
		assertEquals("PERSPECTIVE", starting.get(0).get("afterSource"));
		assertEquals(w.q().toString(), starting.get(0).get("afterSourceObject"));
	}
}
