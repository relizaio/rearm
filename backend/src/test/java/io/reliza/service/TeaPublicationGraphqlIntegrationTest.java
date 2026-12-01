/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * FDAW-38 row 19, the children half (REQ-8, FDAW-25 3.7): {@code TeaPublishPreview.children} over GraphQL, under
 * the preview's own RESOURCE READ on the release, for a user and for a FREEFORM key.
 */
public class TeaPublicationGraphqlIntegrationTest extends TeaPublicationIntegrationTestBase {

	private static final String CHILDREN = "{ cascades cascadeChildren children { release componentName version "
			+ "outcome refusal detail ownRow } }";
	private static final String VIEW_CHILDREN = "query($r: ID!) { releaseTeaPublicationView(release: $r) " + CHILDREN
			+ " }";
	private static final String VIEW_CHILDREN_PROG = "query($r: ID!) { releaseTeaPublicationViewProgrammatic(release: $r) "
			+ CHILDREN + " }";
	private static final String TEA_PROFILE = "query($o: ID!, $c: ID) { teaProfile(org: $o, scope: COMPONENT, "
			+ "object: $c) { uuid } }";

	@Test
	@SuppressWarnings("unchecked")
	void theChildrenAreReadUnderTheReleasesReadByUsersAndKeys() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);
		World open = componentRelease("pkg:generic/open@1.0.0");
		World closed = componentRelease("pkg:generic/closed@1.0.0");
		saveComponentProfile(closed.component(), TeaPublishing.DISABLED, TeaVisibility.PRIVATE, TeaRawArtifacts.NONE);
		UUID product = product(List.of(open.release(), closed.release()));
		UUID productComponent = stored(product).getComponent();
		UserData admin = admin();
		Map<String, Object> v = vars("r", product.toString());
		String ownRow = (String) ((Map<String, Object>) data(asUser(admin, TEA_PROFILE,
				vars("o", org.getUuid().toString(), "c", closed.component().toString())), "teaProfile")).get("uuid");

		Map<String, Object> view = data(asUser(admin, VIEW_CHILDREN, v), "releaseTeaPublicationView");
		assertEquals(Boolean.TRUE, view.get("cascades"));
		assertEquals(2, view.get("cascadeChildren"));
		List<Map<String, Object>> children = (List<Map<String, Object>>) view.get("children");
		assertEquals(2, children.size());
		assertEquals(open.release().toString(), children.get(0).get("release"));
		assertEquals("WILL_PUBLISH", children.get(0).get("outcome"));
		assertNull(children.get(0).get("refusal"));
		assertNull(children.get(0).get("detail"));
		assertNull(children.get(0).get("ownRow"));
		assertEquals(closed.release().toString(), children.get(1).get("release"));
		assertEquals("REFUSED", children.get(1).get("outcome"));
		assertEquals("PUBLISHING_DISABLED", children.get(1).get("refusal"));
		assertEquals(ownRow, children.get(1).get("ownRow"));

		// a user whose only grant is COMPONENT READ_ONLY on the product reads the same list
		UserData reader = member(PermissionType.NONE);
		userService.setUserPermission(reader.getUuid(), org.getUuid(), PermissionScope.COMPONENT, productComponent,
				PermissionType.READ_ONLY, List.of(), null, WU);
		reader = userService.getUserData(reader.getUuid()).orElseThrow();
		assertEquals(children, ((Map<String, Object>) data(asUser(reader, VIEW_CHILDREN, v),
				"releaseTeaPublicationView")).get("children"));

		// a user with no read on the release: the authorization error, no data
		ExecutionResult refused = asUser(member(PermissionType.NONE), VIEW_CHILDREN, v);
		assertFalse(refused.getErrors().isEmpty());
		assertNull(refused.getData(), String.valueOf((Object) refused.getData()));

		// a FREEFORM key whose only grant is COMPONENT READ_ONLY on the product reads the same list
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "fdaw-38", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, productComponent, PermissionType.READ_ONLY, Set.of(), null)), WU);
		assertEquals(children, ((Map<String, Object>) data(asKey(key, VIEW_CHILDREN_PROG, v),
				"releaseTeaPublicationViewProgrammatic")).get("children"));

		// a key without it: "Not authorized"
		ApiKey stranger = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "fdaw-38", WU);
		apiKeyService.setPermissionsOnApiKey(stranger.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, open.component(), PermissionType.READ_ONLY, Set.of(), null)), WU);
		ExecutionResult keyRefused = asKey(stranger, VIEW_CHILDREN_PROG, v);
		// the refusal is the first error; the only other one is the non-null root's null-bubbling error
		assertEquals("Not authorized", keyRefused.getErrors().get(0).getMessage(), keyRefused.getErrors().toString());
		assertTrue(keyRefused.getErrors().stream().skip(1).allMatch(e -> e.getMessage().contains("non null type")),
				keyRefused.getErrors().toString());

		// a component release answers no line
		Map<String, Object> component = data(asUser(admin, VIEW_CHILDREN, vars("r", open.release().toString())),
				"releaseTeaPublicationView");
		assertTrue(((List<?>) component.get("children")).isEmpty());
	}
}
