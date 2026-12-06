/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.multipart.MultipartFile;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;

import io.reliza.common.CommonVariables;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Component;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.UserData;
import io.reliza.model.dto.ReleaseDto;

/**
 * TPF-282 mutation round: the backstop of decision D3 in {@code addArtifactManual}, the one reader that is not in a
 * service. The multipart resolver never lets a marker meet a file it did not unpack, so the datafetcher is called
 * directly, as a signed-in administrator, with the map such a request would have made if it had. Real services, the
 * context and the database of {@link CompressedUploadServerTestBase}.
 */
class CompressedUploadBackstopIntegrationTest extends CompressedUploadServerTestBase {

	private static final String NOT_UNPACKED = "fileCompression was set for a file this server did not unpack";
	private static final byte[] BOM = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":[]}"
			.getBytes(StandardCharsets.US_ASCII);

	@Autowired private ReleaseDatafetcher releaseDatafetcher;

	private UUID draftRelease(Fixture f) throws Exception {
		Component c = f.component();
		UUID branch = branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow().getUuid();
		return ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).org(f.org().getUuid())
				.branch(branch).version(nextVersion()).status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT).build(), WU)
				.getUuid();
	}

	/** Calls addArtifactManual for {@code release} as the administrator, with {@code artifact} as its artifact map. */
	private Object call(Fixture f, UUID release, Map<String, Object> artifact) throws Exception {
		UserData admin = admin(f.org());
		doReturn(Optional.of(admin)).when(userService).getUserDataByAuth(any());
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		Jwt jwt = Jwt.withTokenValue("tpf282").header("alg", "none").subject("tpf282-" + UUID.randomUUID())
				.issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
		context.setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_USER")));
		SecurityContextHolder.setContext(context);
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("release", release.toString());
		input.put("artifact", artifact);
		DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
		when(dfe.getArgument("artifactInput")).thenReturn(input);
		return releaseDatafetcher.addArtifactManual(dfe, null);
	}

	private static Map<String, Object> artifact(MultipartFile file, String marker) {
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("type", "BOM");
		a.put("displayIdentifier", "tpf282-backstop-" + UUID.randomUUID());
		a.put(CommonVariables.ARTIFACT_FILE_FIELD, file);
		if (null != marker) a.put(CommonVariables.FILE_COMPRESSION_FIELD, marker);
		return a;
	}

	@Test
	void addArtifactManualRefusesAMarkerBesideAFileThatWasNotUnpackedAndStoresNothing() throws Exception {
		Fixture f = fixture();
		UUID release = draftRelease(f);
		MultipartFile plain = new MockMultipartFile("0", "bom.json", "application/json", BOM);
		RelizaException refused = assertThrows(RelizaException.class, () -> call(f, release, artifact(plain, "GZIP")));
		assertEquals(NOT_UNPACKED, refused.getMessage());
		assertEquals(0, reads.size(), "nothing was handed to the store");
	}

	@Test
	void addArtifactManualTakesTheUnpackedFileAndTheMarkerLeavesNoTrace() throws Exception {
		Fixture f = fixture();
		UUID release = draftRelease(f);
		MultipartFile packed = new MockMultipartFile("0", "bom.json", "application/json", CompressedUploadTestSupport.gzip(BOM));
		MultipartFile view = UnpackedUploadTestAccess.view(packed, BOM.length);
		Map<String, Object> artifact = artifact(view, "GZIP");
		assertDoesNotThrow(() -> call(f, release, artifact), "an unpacked file under the marker");
		assertFalse(artifact.containsKey(CommonVariables.ARTIFACT_FILE_FIELD), "the file is taken out of the input map");
		assertFalse(artifact.containsKey(CommonVariables.FILE_COMPRESSION_FIELD), "and so is the marker");
		assertEquals(1, reads.size(), "one file reached the store");
		assertArrayEquals(BOM, reads.get(0).bytes(), "the original bytes");
		assertEquals("bom.json", reads.get(0).filename());
	}
}
