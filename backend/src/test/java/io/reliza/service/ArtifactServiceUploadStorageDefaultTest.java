/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.Link;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;

/**
 * FDAW-241 (REQ-375): an upload that names no storage is stored in ReARM. The shared default rule
 * ({@link ArtifactService#defaultUploadStorage}), the programmatic lane that already applied it
 * ({@link ArtifactService#uploadDtoOf}), and the service guard that refuses a dto with no storage by
 * name, after the FDAW-97 refusal. Spied {@link ArtifactService} as
 * {@link ArtifactServiceDirectStorageTagTest} builds it; no Spring context, no datasource.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ArtifactServiceUploadStorageDefaultTest {

	private static final String NO_STORAGE = "An uploaded artifact must name its storage: storedIn REARM or EXTERNALLY.";
	private static final String STORAGE_CHANGE = "A new version of an artifact stored in ReARM must also be stored in ReARM; "
			+ "add the external link as a new artifact.";

	private ArtifactService artifactService;

	@BeforeEach
	void setUp() throws Exception {
		artifactService = spy(new ArtifactService(null, null, "reliza", "http://localhost"));
		ReflectionTestUtils.setField(artifactService, "sbomUpdateGuard", mock(SbomUpdateGuard.class));
		ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
		oci.setDigest("sha256:" + "e".repeat(64));
		oci.setSize("17");
		oci.setMediaType("application/json");
		OASResponseDto push = new OASResponseDto();
		push.setOciResponse(oci);
		push.setOciRepositoryName("downloadable-artifacts-2026-12");
		doReturn(push).when(artifactService).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
		doAnswer(inv -> {
			Artifact a = new Artifact();
			a.setUuid(((ArtifactDto) inv.getArgument(0)).getUuid());
			return a;
		}).when(artifactService).persistArtifact(any(), any());
	}

	private static Map<String, Object> input(boolean withKey, Object storedIn) {
		Map<String, Object> m = new HashMap<>();
		m.put("type", "OTHER");
		m.put("displayIdentifier", "doc");
		if (withKey) m.put("storedIn", storedIn);
		return m;
	}

	// ------------------------------------------------------------------ row 1: the shared rule

	@Test
	void defaultUploadStorageFillsOnlyAbsentNullOrEmpty() {
		List<Map<String, Object>> maps = List.of(input(false, null), input(true, null), input(true, ""),
				input(true, "REARM"), input(true, "EXTERNALLY"), input(true, " "));
		List<Object> got = new ArrayList<>();
		for (Map<String, Object> m : maps) {
			ArtifactService.defaultUploadStorage(m);
			got.add(m.get("storedIn"));
			assertEquals("OTHER", m.get("type"));
			assertEquals("doc", m.get("displayIdentifier"));
			assertEquals(3, m.size());
		}
		assertEquals(List.of("REARM", "REARM", "REARM", "REARM", "EXTERNALLY", " "), got);
	}

	// ------------------------------------------------------------------ row 2: uploadDtoOf unchanged

	@Test
	void uploadDtoOfStillDefaultsToReArmOnACopy() {
		Map<String, Object> absent = input(false, null);
		Map<String, Object> external = input(true, "EXTERNALLY");
		Map<String, Object> absentBefore = new HashMap<>(absent);
		Map<String, Object> externalBefore = new HashMap<>(external);

		assertEquals(StoredIn.REARM, ArtifactService.uploadDtoOf(absent).getStoredIn());
		assertEquals(StoredIn.EXTERNALLY, ArtifactService.uploadDtoOf(external).getStoredIn());
		assertEquals(absentBefore, absent, "the input map is not modified");
		assertEquals(externalBefore, external, "the input map is not modified");
	}

	// ------------------------------------------------------------------ row 3: the service guard

	private static ArtifactData row(UUID uuid, StoredIn storedIn, boolean internalBom) {
		ArtifactData ad = new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setType(ArtifactType.OTHER);
		ad.setStoredIn(storedIn);
		ad.setVersion("1");
		if (internalBom) ad.setInternalBom(new InternalBom(UUID.randomUUID(), ArtifactBelongsTo.RELEASE));
		return ad;
	}

	private UUID existing(ArtifactData ad) {
		doReturn(Optional.of(ad)).when(artifactService).getArtifactData(ad.getUuid());
		return ad.getUuid();
	}

	private String uploadWithNoStorage(UUID uuid) {
		Link link = new Link();
		link.setUri("https://example.com/doc.json");
		ArtifactDto dto = ArtifactDto.builder()
				.uuid(uuid)
				.org(UUID.randomUUID())
				.type(ArtifactType.OTHER)
				.displayIdentifier("doc")
				.storedIn(null)
				.downloadLinks(List.of(link))
				.digestRecords(new LinkedHashSet<>())
				.build();
		Resource file = new ByteArrayResource("{\"document\":\"C\"}\n".getBytes(StandardCharsets.UTF_8)) {
			@Override public String getFilename() { return "doc.json"; }
		};
		try {
			artifactService.uploadArtifact(dto, file, new RebomOptions(), SbomWriteAuthority.NO_PRINCIPAL, null);
			return "written";
		} catch (Throwable t) {
			return t.getClass().getName() + ": " + t.getMessage();
		}
	}

	@Test
	void anUploadWithNoStorageIsRefusedByNameAfterTheStorageChangeRefusal() throws Exception {
		String refusal = RelizaException.class.getName() + ": ";
		List<String> got = List.of(
				"new: " + uploadWithNoStorage(null),
				"external row: " + uploadWithNoStorage(existing(row(UUID.randomUUID(), StoredIn.EXTERNALLY, false))),
				"stored row: " + uploadWithNoStorage(existing(row(UUID.randomUUID(), StoredIn.REARM, false))));

		assertEquals(List.of(
				"new: " + refusal + NO_STORAGE,
				"external row: " + refusal + NO_STORAGE,
				"stored row: " + refusal + STORAGE_CHANGE), got);
		assertEquals(NO_STORAGE, ArtifactService.UPLOAD_WITHOUT_STORAGE_REFUSAL);
		verify(artifactService, never()).uploadFileToConfiguredOci(any(Resource.class), any(), any());
		verify(artifactService, never()).persistArtifact(any(), any());
	}
}
