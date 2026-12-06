/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import io.reliza.common.CommonVariables;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.OrganizationData;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.ReleaseData;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.ws.UnpackedUploadTestAccess;

/**
 * TPF-282 mutation round: the readers of an uploaded file take it through the backstop and leave the transfer marker
 * out of what they store (decision D3): the list upload, the import capture, and the data transfer object built from an
 * upload entry. Plain JUnit; the services are built without their repositories.
 */
class ArtifactUploadReadersTest {

	private static final String NOT_UNPACKED = "fileCompression was set for a file this server did not unpack";
	private static final byte[] DOC = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[]}".getBytes(StandardCharsets.US_ASCII);

	private static byte[] gzip(byte[] data) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
			gz.write(data);
		}
		return out.toByteArray();
	}

	private static Map<String, Object> entry(Object file, String marker) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("type", "VEX");
		m.put("displayIdentifier", "tpf282-readers");
		m.put(CommonVariables.ARTIFACT_FILE_FIELD, file);
		if (null != marker) m.put(CommonVariables.FILE_COMPRESSION_FIELD, marker);
		return m;
	}

	private static MultipartFile ordinary() {
		return new MockMultipartFile("0", "bom.json", "application/json", DOC);
	}

	private static MultipartFile view() throws Exception {
		return UnpackedUploadTestAccess.view(new MockMultipartFile("0", "bom.json", "application/json", gzip(DOC)), DOC.length);
	}

	@Test
	void theListUploadRefusesAMarkerBesideAFileThatWasNotUnpacked() throws Exception {
		ArtifactService service = new ArtifactService(null, null, "tpf282", "http://localhost");
		RelizaException e = assertThrows(RelizaException.class,
				() -> service.uploadListOfArtifacts(null, List.of(entry(ordinary(), "GZIP")), null, null, null));
		assertEquals(NOT_UNPACKED, e.getMessage());
	}

	@Test
	void theListUploadStoresTheOriginalFileAndLeavesTheFileAndTheMarkerOutOfTheDto() throws Exception {
		ArtifactService service = spy(new ArtifactService(null, null, "tpf282", "http://localhost"));
		UUID stored = UUID.randomUUID();
		doReturn(stored).when(service).uploadArtifact(any(ArtifactDto.class), any(Resource.class), any(RebomOptions.class), any(), any());
		OrganizationData org = mock(OrganizationData.class);
		UUID orgUuid = UUID.randomUUID();
		when(org.getOrg()).thenReturn(orgUuid);
		RebomOptions options = mock(RebomOptions.class);

		Map<String, Object> artMap = entry(view(), "GZIP");
		artMap.put("type", "BOM");
		List<UUID> ids = assertDoesNotThrow(() -> service.uploadListOfArtifacts(org, List.of(artMap), options, null, null));
		assertEquals(List.of(stored), ids);
		assertFalse(artMap.containsKey(CommonVariables.ARTIFACT_FILE_FIELD), "the file is taken out of the caller's map");

		ArgumentCaptor<ArtifactDto> dto = ArgumentCaptor.forClass(ArtifactDto.class);
		ArgumentCaptor<Resource> resource = ArgumentCaptor.forClass(Resource.class);
		verify(service).uploadArtifact(dto.capture(), resource.capture(), any(RebomOptions.class), any(), any());
		assertArrayEquals(DOC, resource.getValue().getContentAsByteArray(), "the file handed to the store is the original");
		assertEquals(orgUuid, dto.getValue().getOrg());
		assertEquals(ArtifactType.BOM, dto.getValue().getType());
	}

	/** The marker is not an input key of the data transfer object: the conversion would refuse it, so it is taken out. */
	@Test
	void theDtoOfAnEntryHasNeitherTheFileNorTheMarker() throws Exception {
		MultipartFile touched = mock(MultipartFile.class);
		ArtifactDto dto = assertDoesNotThrow(() -> ArtifactService.uploadDtoOf(entry(touched, "GZIP")), "the marker is dropped");
		assertEquals(ArtifactType.VEX, dto.getType());
		assertEquals("tpf282-readers", dto.getDisplayIdentifier());
		verifyNoInteractions(touched);
		assertNull(assertDoesNotThrow(() -> ArtifactService.uploadDtoOf(entry(null, "NONE"))).getArtifacts());
	}

	@Test
	void theImportCaptureReadsTheOriginalBytesOrRefusesAMarkerBesideAnUnpackedFile() throws Exception {
		ReleaseService service = new ReleaseService(null);
		ArtifactImportRegistry registry = mock(ArtifactImportRegistry.class);
		when(registry.isImportable(ArtifactType.VEX)).thenReturn(true);
		ReflectionTestUtils.setField(service, "importRegistry", registry);
		Method capture = ReleaseService.class.getDeclaredMethod("captureImportUploads", List.class, ReleaseData.class);
		capture.setAccessible(true);

		InvocationTargetException refused = assertThrows(InvocationTargetException.class,
				() -> capture.invoke(service, List.of(entry(ordinary(), "GZIP")), null));
		assertEquals(NOT_UNPACKED, assertInstanceOf(RelizaException.class, refused.getCause()).getMessage());

		List<?> captured = assertDoesNotThrow(() -> (List<?>) capture.invoke(service, List.of(entry(view(), "GZIP")), null));
		assertEquals(1, captured.size());
		Object upload = captured.get(0);
		byte[] bytes = (byte[]) ReflectionTestUtils.invokeMethod(upload, "content");
		assertArrayEquals(DOC, bytes, "the import is handed the original bytes");
		List<?> plain = assertDoesNotThrow(() -> (List<?>) capture.invoke(service, List.of(entry(ordinary(), null)), null));
		assertArrayEquals(DOC, (byte[]) ReflectionTestUtils.invokeMethod(plain.get(0), "content"));
	}
}
