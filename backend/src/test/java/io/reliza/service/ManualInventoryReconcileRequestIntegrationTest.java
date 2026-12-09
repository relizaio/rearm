/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.ws.ReleaseDatafetcher;

/**
 * SAFE-3 q9 (REQ-319 (c), (d), REQ-320, REQ-321): every branch of addArtifactManual that changes an
 * inventory commits the reconcile request with the mutation, through the real resolver bean as a
 * signed-in component writer. The upload step is answered by the real persistArtifact with the
 * dto the store would hand it (an internalBom and a fresh REARM digest), so no store is called;
 * the asynchronous merged-SBOM routine does nothing, so only the mutation's own transaction can
 * set a marker. A release R3 of the same organization that holds none of the objects is never marked.
 */
class ManualInventoryReconcileRequestIntegrationTest extends InventoryReconcileRequestTestBase {

	@Autowired private ReleaseDatafetcher releaseDatafetcher;
	@Autowired private LicenseStatus licenseStatus;

	/** The REARM digest the next stubbed upload stores (set per call by {@link #upload}). */
	private String nextDigest;
	/** Whether the stubbed upload keeps the dto's uuid (an in-place version) or mints a new row. */
	private boolean keepUuid;
	private boolean wasSealed;
	private boolean wasLicensed;

	/** The test database is sealed and unlicensed; the resolver's authorization refuses both first. */
	@BeforeEach
	void operational() {
		wasSealed = licenseStatus.isSystemSealed();
		wasLicensed = licenseStatus.isLicenseValid();
		licenseStatus.setSystemSealed(false);
		licenseStatus.setLicenseValid(true);
	}

	@AfterEach
	void restore() {
		licenseStatus.setSystemSealed(wasSealed);
		licenseStatus.setLicenseValid(wasLicensed);
	}

	/** R with its base variant's outbound deliverable d and its entry e; R3 holds nothing of them. */
	private record Rig(Comp c, UUID r, UUID d, UUID e, UUID r3, UserData writer) {}

	private Rig rig() throws RelizaException {
		UUID org = org();
		Comp c = component(org, ComponentType.COMPONENT);
		UUID e = sce(c);
		UUID r = release(c, b -> b.sourceCodeEntry(e));
		UUID d = deliverable(c);
		addOutbound(r, d);
		UUID r3 = release(component(org, ComponentType.COMPONENT));
		clearMarkers(r, r3);
		return new Rig(c, r, d, e, r3, writerOf(c));
	}

	@Test
	void aBomReplacedOnTheReleaseMarksIt() throws RelizaException {
		Rig g = rig();
		UUID first = upload(g, g.r(), null, targets());
		assertMarked(g.r(), "the attach marks the release (existing request)");
		clearMarkers(g.r());

		UUID second = upload(g, g.r(), first, targets());
		assertNotEquals(first, second, "fixture: a replacement row");
		assertMarked(g.r(), "the replacement marks the release");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");
	}

	@Test
	void aBomAttachedToTheReleasesDeliverableThenReplacedMarksTheRelease() throws RelizaException {
		Rig g = rig();
		Map<String, String> toDeliverable = targets("belongsTo", ArtifactBelongsTo.DELIVERABLE.name(),
				"deliverable", g.d().toString());
		UUID first = upload(g, g.r(), null, toDeliverable);
		assertMarked(g.r(), "the deliverable attach commits the release's marker with the mutation");
		clearMarkers(g.r());

		upload(g, g.r(), first, toDeliverable);
		assertMarked(g.r(), "the deliverable replace commits the release's marker with the mutation");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");
	}

	@Test
	void aBomAttachedToTheReleasesEntryThenReplacedMarksTheRelease() throws RelizaException {
		Rig g = rig();
		Map<String, String> toSce = targets("belongsTo", ArtifactBelongsTo.SCE.name(), "sce", g.e().toString());
		UUID first = upload(g, g.r(), null, toSce);
		assertMarked(g.r(), "the entry attach commits the release's marker with the mutation");
		clearMarkers(g.r());

		upload(g, g.r(), first, toSce);
		assertMarked(g.r(), "the entry replace commits the release's marker with the mutation");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");
	}

	@Test
	void aNewVersionInPlaceOfABomOnTheReleaseMarksItAndTheSameDigestMarksNothing() throws RelizaException {
		Rig g = rig();
		UUID bom = upload(g, g.r(), null, targets());
		clearMarkers(g.r());

		keepUuid = true;
		assertEquals(bom, upload(g, g.r(), bom, targets()),
				"fixture: the version is stored in place");
		assertMarked(g.r(), "a new REARM digest in place marks the release");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");

		clearMarkers(g.r());
		uploadSameDigest(g, g.r(), bom, targets());
		assertNotMarked(g.r(), "a re-save with the same REARM digest marks nothing");
	}

	@Test
	void aNewVersionInPlaceOnASharedDeliverableMarksEveryHolder() throws RelizaException {
		Rig g = rig();
		UUID r2 = release(g.c(), b -> b.inboundDeliverables(List.of(g.d())));
		Map<String, String> toDeliverable = targets("belongsTo", ArtifactBelongsTo.DELIVERABLE.name(),
				"deliverable", g.d().toString());
		UUID bom = upload(g, g.r(), null, toDeliverable);
		clearMarkers(g.r(), r2);

		keepUuid = true;
		upload(g, g.r(), bom, toDeliverable);
		assertMarked(g.r(), "the release listing the deliverable as outbound is marked");
		assertMarked(r2, "the release listing the deliverable as inbound is marked");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");
	}

	@Test
	void aNewVersionInPlaceOnASharedEntryMarksEveryHolder() throws RelizaException {
		Rig g = rig();
		UUID r2 = release(g.c(), b -> b.sourceCodeEntry(g.e()));
		Map<String, String> toSce = targets("belongsTo", ArtifactBelongsTo.SCE.name(), "sce", g.e().toString());
		UUID bom = upload(g, g.r(), null, toSce);
		clearMarkers(g.r(), r2);

		keepUuid = true;
		upload(g, g.r(), bom, toSce);
		assertMarked(g.r(), "a release on the entry is marked");
		assertMarked(r2, "the other release of the component on the entry is marked");
		assertNotMarked(g.r3(), "a release holding none of it is not marked");
	}

	// ----- helpers -----

	/** One addArtifactManual call with a BOM file, its upload storing a fresh REARM digest; returns the stored artifact. */
	private UUID upload(Rig g, UUID release, UUID artifactUuid, Map<String, String> targets) throws RelizaException {
		nextDigest = newDigest();
		return call(g, release, artifactUuid, targets);
	}

	private void uploadSameDigest(Rig g, UUID release, UUID artifactUuid, Map<String, String> targets)
			throws RelizaException {
		call(g, release, artifactUuid, targets);
	}

	private UUID call(Rig g, UUID release, UUID artifactUuid, Map<String, String> targets) throws RelizaException {
		UUID[] stored = new UUID[1];
		doAnswer(inv -> {
			ArtifactDto dto = inv.getArgument(0);
			WhoUpdated wu = inv.getArgument(4);
			if (!keepUuid) dto.setUuid(null);
			dressAsStoredBom(dto, nextDigest);
			stored[0] = ((ArtifactService) inv.getMock()).persistArtifact(dto, wu).getUuid();
			return stored[0];
			// addArtifactManual calls the overload with replacingOn (FDAW-5, C4a) since the main merge (SAFE-48)
		}).when(artifactService).uploadArtifact(any(), any(), any(), any(), any(), any());
		addAs(g.writer(), release, artifactUuid, targets, bomFile());
		return stored[0];
	}

	private UserData writerOf(Comp c) throws RelizaException {
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("SAFE-3 " + tag, "safe3v-" + tag + "@inventory.io", true, List.of(c.org()),
				"safe3v-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), c.org(), PermissionScope.COMPONENT, c.component(),
				PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE), null, WU);
		return userService.getUserData(u.getUuid()).orElseThrow();
	}

	/** Calls addArtifactManual through the bean as {@code user} (the ReleaseDatafetcherAddArtifactManual rig). */
	private void addAs(UserData user, UUID release, UUID artifactUuid, Map<String, String> targets,
			Map<String, Object> artifact) throws RelizaException {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe3v-inventory-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);

		Map<String, Object> input = new LinkedHashMap<>();
		input.put("release", release.toString());
		input.putAll(targets);
		input.put("artifact", artifact);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("artifactInput")).thenReturn(input);
		releaseDatafetcher.addArtifactManual(dfe, artifactUuid);
	}

	private static Map<String, String> targets(String... kv) {
		Map<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
		return m;
	}

	private static Map<String, Object> bomFile() {
		Map<String, Object> artifact = new LinkedHashMap<>();
		artifact.put("type", ArtifactType.BOM.name());
		artifact.put("displayIdentifier", "safe3v-upload-" + UUID.randomUUID());
		artifact.put("file", new MockMultipartFile("file", "safe3v.cdx.json", "application/json",
				"{\"bomFormat\":\"CycloneDX\"}".getBytes(StandardCharsets.UTF_8)));
		return artifact;
	}
}
