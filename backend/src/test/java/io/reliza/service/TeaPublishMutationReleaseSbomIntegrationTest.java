/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.TeaProfileData.TeaProductComponents;
import io.reliza.model.TeaProfileData.TeaRawArtifacts;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;

/**
 * FDAW-85 row 4 (REQ-125): each of the four TEA publish mutations, run through its fetcher on the request
 * thread, stores a release SBOM version: the transaction guard of {@code ReleaseSbomService.ensureVersion}
 * does not fire on any of them.
 */
class TeaPublishMutationReleaseSbomIntegrationTest extends TeaPublicationIntegrationTestBase {

	int pinVersion(UUID release) {
		return releaseSbomService.latestPin(release, "default").orElseThrow().version();
	}

	static String outcome(Map<String, Object> result) {
		return (String) result.get("outcome");
	}

	@Test
	void everyTeaPublishMutationStoresAVersion() throws Exception {
		saveOrgProfile(TeaRawArtifacts.NONE, TeaProductComponents.PUBLISH_WITH_PRODUCT);

		World a = componentRelease("pkg:generic/fdaw85-user@1.0.0");
		assertEquals("PUBLISHED", outcome(data(asUser(admin(), PUBLISH, vars("r", a.release().toString())),
				"publishReleaseOnTea")));
		assertEquals(1, pinVersion(a.release()));
		mergedPurls.get(a.release()).add("pkg:generic/valve@2.0.0");
		assertEquals("REPUBLISHED", outcome(data(asUser(admin(), REPUBLISH, vars("r", a.release().toString())),
				"republishReleaseOnTea")));
		assertEquals(2, pinVersion(a.release()));

		World b = componentRelease("pkg:generic/fdaw85-key@1.0.0");
		ApiKey key = apiKeyService.createObjectApiKey(org.getUuid(), ApiTypeEnum.FREEFORM, org.getUuid(),
				UUID.randomUUID().toString(), "fdaw-85", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org.getUuid(),
				PermissionScope.COMPONENT, b.component(), PermissionType.READ_WRITE,
				Set.of(PermissionFunction.PUBLISH_EXTERNALLY), null)), WU);
		assertEquals("PUBLISHED", outcome(data(asKey(key, PUBLISH_PROG, vars("r", b.release().toString())),
				"publishReleaseOnTeaProgrammatic")));
		assertEquals(1, pinVersion(b.release()));
		mergedPurls.get(b.release()).add("pkg:generic/valve@2.0.0");
		assertEquals("REPUBLISHED", outcome(data(asKey(key, REPUBLISH_PROG, vars("r", b.release().toString())),
				"republishReleaseOnTeaProgrammatic")));
		assertEquals(2, pinVersion(b.release()));
	}
}
