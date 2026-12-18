/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.InvalidInputException;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Component;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Link;
import io.reliza.model.Organization;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.service.ArtifactService;
import io.reliza.service.SharedReleaseService;

/**
 * FDAW-241 (REQ-375, REQ-376): addArtifactManual with a file and no storage named stores the file in
 * ReARM, as the programmatic lane does, instead of answering Internal server error; an external artifact
 * without links is refused by name. Called through the real resolver as a signed-in writer, the
 * database real, the upload itself stopped at {@link ArtifactService#uploadArtifact} with its dto
 * captured (the rig of {@link AddArtifactManualRebomOptionsIntegrationTest}).
 */
class AddArtifactManualStorageDefaultIntegrationTest extends SbomScoreGraphqlTestBase {

	/** A key left out of the artifact input. */
	private static final Object ABSENT = new Object();
	private static final String NO_LINKS = "External Artifacts must specify at least one Download Link";

	// FDAW-312: the ArtifactService spy is the base's uploads (main #1329 declares it there, same name and type).
	@Autowired private ReleaseDatafetcher releaseDatafetcher;
	@Autowired private SharedReleaseService sharedReleaseService;

	private Organization org;
	private UUID release;
	private UserData writer;
	private UUID stored;

	@BeforeEach
	void releaseAndWriter() throws Exception {
		org = testInitializer.obtainOrganization();
		Component c = componentService.createComponent("fdaw241-" + UUID.randomUUID(), org.getUuid(),
				ComponentType.COMPONENT, "semver", "Branch.Micro", null, WU);
		release = release(org, c, List.of());
		String tag = UUID.randomUUID().toString().substring(0, 8);
		User u = userService.createUser("Storage " + tag, "fdaw241-" + tag + "@storage.io", true, List.of(org.getUuid()),
				"fdaw241-" + UUID.randomUUID(), OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				PermissionType.READ_WRITE, List.of(PermissionFunction.RESOURCE), null, WU);
		writer = userService.getUserData(u.getUuid()).orElseThrow();
		// a real artifact row the stubbed upload returns, so the resolver's attach step runs as after an upload
		stored = artifact(org.getUuid(), ArtifactType.OTHER, null, false);
		// a new version keeps the row it names; a new artifact is the stored row
		doAnswer(inv -> {
			UUID named = ((ArtifactDto) inv.getArgument(0)).getUuid();
			return null != named ? named : stored;
		}).when(uploads).uploadArtifact(any(), any(), any(), any(), any(), any());
	}

	private static Map<String, Object> link() {
		Map<String, Object> l = new LinkedHashMap<>();
		l.put("uri", "https://example.com/fdaw241/doc.txt");
		return l;
	}

	/** The artifact input; {@link #ABSENT} leaves the key out. */
	private static Map<String, Object> input(Object storedIn, Object downloadLinks, boolean withFile) {
		Map<String, Object> artifact = new LinkedHashMap<>();
		artifact.put("type", ArtifactType.OTHER.name());
		artifact.put("displayIdentifier", "fdaw241-" + UUID.randomUUID());
		if (ABSENT != storedIn) artifact.put("storedIn", storedIn);
		if (ABSENT != downloadLinks) artifact.put("downloadLinks", downloadLinks);
		if (withFile) {
			artifact.put("file", new MockMultipartFile("file", "doc.txt", "text/plain",
					"fdaw-241\n".getBytes(StandardCharsets.UTF_8)));
		}
		return artifact;
	}

	/** Calls addArtifactManual as the writer, with the spy's earlier calls forgotten. */
	private void call(Map<String, Object> artifact, UUID artifactUuid) throws Exception {
		doReturn(Optional.of(writer)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("fdaw-241-test").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);

		Map<String, Object> input = new LinkedHashMap<>();
		input.put("release", release.toString());
		input.put("artifact", artifact);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("artifactInput")).thenReturn(input);
		clearInvocations(uploads);

		releaseDatafetcher.addArtifactManual(dfe, artifactUuid);
	}

	/** The dto the one upload of the last call received. */
	private ArtifactDto uploaded() throws Exception {
		ArgumentCaptor<ArtifactDto> sent = ArgumentCaptor.forClass(ArtifactDto.class);
		verify(uploads).uploadArtifact(sent.capture(), any(), any(), any(), any(), any());
		return sent.getValue();
	}

	private List<UUID> releaseArtifacts() {
		return new ArrayList<>(sharedReleaseService.getReleaseData(release).orElseThrow().getArtifacts());
	}

	// ------------------------------------------------------------------ row 4

	@Test
	void aFileWithNoStorageNamedIsUploadedAsStoredInReArm() throws Exception {
		List<String> got = new ArrayList<>();
		for (Object storedIn : new Object[] { ABSENT, null, "" }) {
			call(input(storedIn, ABSENT, true), null);
			ArtifactDto dto = uploaded();
			got.add((ABSENT == storedIn ? "absent" : "'" + storedIn + "'") + ": " + dto.getStoredIn());
		}
		assertEquals(List.of("absent: REARM", "'null': REARM", "'': REARM"), got);
		assertTrue(releaseArtifacts().contains(stored), "the release lists the returned artifact");
	}

	@Test
	void anExternalFileWithALinkIsStillUploadedAsExternal() throws Exception {
		call(input(StoredIn.EXTERNALLY.name(), List.of(link()), true), null);

		assertEquals(StoredIn.EXTERNALLY, uploaded().getStoredIn());
	}

	// ------------------------------------------------------------------ row 5

	@Test
	void aNewVersionOfAnExternalRowWithNoStorageNamedIsStoredInReArm() throws Exception {
		Link l = new Link();
		l.setUri("https://example.com/fdaw241/old.txt");
		UUID external = artifactService.createArtifact(ArtifactDto.builder().org(org.getUuid()).type(ArtifactType.OTHER)
				.displayIdentifier("fdaw241-external-" + UUID.randomUUID()).storedIn(StoredIn.EXTERNALLY)
				.downloadLinks(List.of(l)).build(), WU).getUuid();
		releaseService.addArtifact(external, release, WU);

		call(input(ABSENT, ABSENT, true), external);

		ArtifactDto dto = uploaded();
		assertEquals(StoredIn.REARM, dto.getStoredIn());
		assertEquals(external, dto.getUuid());
	}

	// ------------------------------------------------------------------ row 6

	@Test
	void aBlankStorageWithAFileIsStillRefusedByInputConversion() throws Exception {
		List<UUID> before = releaseArtifacts();

		InvalidInputException e = assertThrows(InvalidInputException.class, () -> call(input(" ", ABSENT, true), null));

		assertEquals("artifactInput.artifact.storedIn: must be one of REARM, EXTERNALLY", e.getMessage());
		verify(uploads, never()).uploadArtifact(any(), any(), any(), any(), any(), any());
		assertEquals(before, releaseArtifacts());
	}

	// ------------------------------------------------------------------ row 7

	@Test
	void anExternalArtifactWithoutLinksIsRefusedByNameWithOrWithoutAFile() throws Exception {
		List<UUID> before = releaseArtifacts();
		List<String> got = new ArrayList<>();
		for (Object links : new Object[] { ABSENT, null }) {
			for (boolean withFile : List.of(false, true)) {
				String cell = (ABSENT == links ? "absent" : "null") + (withFile ? "/file: " : "/no file: ");
				try {
					call(input(StoredIn.EXTERNALLY.name(), links, withFile), null);
					got.add(cell + "written");
				} catch (Throwable t) {
					got.add(cell + t.getClass().getSimpleName() + ": " + t.getMessage());
				}
				verify(uploads, never()).uploadArtifact(any(), any(), any(), any(), any(), any());
				verify(uploads, never()).createArtifact(any(), any());
			}
		}
		String refusal = RelizaException.class.getSimpleName() + ": " + NO_LINKS;
		assertEquals(List.of("absent/no file: " + refusal, "absent/file: " + refusal,
				"null/no file: " + refusal, "null/file: " + refusal), got);
		assertEquals(before, releaseArtifacts());
	}

	// ------------------------------------------------------------------ row 8

	@Test
	void aLinkWithoutAFileAndNoStorageIsWrittenWithNoStorageAsToday() throws Exception {
		List<UUID> before = releaseArtifacts();

		call(input(ABSENT, List.of(link()), false), null);

		verify(uploads, never()).uploadArtifact(any(), any(), any(), any(), any(), any());
		verify(uploads).createArtifact(any(), any());
		List<UUID> after = releaseArtifacts();
		after.removeAll(before);
		assertEquals(1, after.size());
		assertNull(artifactService.getArtifactData(after.get(0)).orElseThrow().getStoredIn());
		assertTrue(before.stream().noneMatch(after::contains));
	}
}
