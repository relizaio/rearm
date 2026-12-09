/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockMultipartHttpServletRequest;
import org.springframework.mock.web.MockPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.MultipartResolver;

import io.reliza.common.CommonVariables;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.ws.CompressedUploadResolverTestAccess;
import io.reliza.ws.ProgrammaticAuthenticationFilter;
import io.reliza.ws.UnpackedUpload;
import jakarta.servlet.http.HttpServletRequest;

/**
 * TPF-281 architecture section 4, row T-1470 (b): the backstop at the readers (decision D3). A map that says
 * {@code fileCompression: GZIP} and holds a file the resolver did not unpack is refused where the file is taken, by
 * {@link UnpackedUpload#fileOf} and by {@link ArtifactService#validateUploadInput}; {@link ArtifactService#uploadDtoOf}
 * drops the marker beside the file. Plain JUnit: the service is built without its repositories, which these methods
 * do not touch.
 */
class ArtifactUploadBackstopTest {

	private static final String NOT_UNPACKED = "fileCompression was set for a file this server did not unpack";
	private static final byte[] DOC = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\"}".getBytes(StandardCharsets.US_ASCII);

	private final ArtifactService artifactService = new ArtifactService(null, null, "tpf281", "http://localhost");

	private static Map<String, Object> artifactMap(Object file, Object marker) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("type", "BOM");
		m.put("displayIdentifier", "tpf281-backstop");
		m.put(CommonVariables.ARTIFACT_FILE_FIELD, file);
		if (null != marker) m.put(CommonVariables.FILE_COMPRESSION_FIELD, marker);
		return m;
	}

	/** An UnpackedUpload made the only way there is: by the resolver, over a valid marked request. */
	private static MultipartFile unpacked() throws IOException {
		ByteArrayOutputStream packed = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(packed)) {
			gz.write(DOC);
		}
		MockMultipartHttpServletRequest prepared = new MockMultipartHttpServletRequest();
		prepared.addPart(new MockPart("operations", ("{\"query\":\"mutation { __typename }\",\"variables\":{\"a\":"
				+ "{\"file\":null,\"fileCompression\":\"GZIP\"}}}").getBytes(StandardCharsets.UTF_8)));
		prepared.addPart(new MockPart("map", "{\"0\":[\"variables.a.file\"]}".getBytes(StandardCharsets.UTF_8)));
		prepared.addFile(new MockMultipartFile("0", "bom.json", "application/json", packed.toByteArray()));
		MultipartResolver delegate = new MultipartResolver() {
			@Override
			public boolean isMultipart(HttpServletRequest request) {
				return true;
			}

			@Override
			public MultipartHttpServletRequest resolveMultipart(HttpServletRequest request) {
				return prepared;
			}

			@Override
			public void cleanupMultipart(MultipartHttpServletRequest request) {
				// nothing stored
			}
		};
		MockHttpServletRequest raw = new MockHttpServletRequest();
		raw.setAttribute(ProgrammaticAuthenticationFilter.PRINCIPAL_ATTRIBUTE, "a verified key");
		return CompressedUploadResolverTestAccess.resolver(delegate, 1024 * 1024).resolveMultipart(raw).getFile("0");
	}

	@Test
	void aMarkerBesideAFileThatWasNotUnpackedIsRefusedWhereTheFileIsTaken() throws Exception {
		MockMultipartFile ordinary = new MockMultipartFile("0", "bom.json", "application/json", DOC);
		MultipartFile view = unpacked();
		assertEquals(UnpackedUpload.class, view.getClass(), "the resolver's view");

		RelizaException e = assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(artifactMap(ordinary, "GZIP")));
		assertEquals(NOT_UNPACKED, e.getMessage());
		RelizaException absent = assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(artifactMap(null, "GZIP")));
		assertEquals(NOT_UNPACKED, absent.getMessage(), "a marker with no file at all");
		assertSame(view, UnpackedUpload.fileOf(artifactMap(view, "GZIP")), "the view, marked");
		assertSame(ordinary, UnpackedUpload.fileOf(artifactMap(ordinary, null)), "no marker");
		assertSame(ordinary, UnpackedUpload.fileOf(artifactMap(ordinary, "NONE")), "the marker NONE");
		assertNull(UnpackedUpload.fileOf(artifactMap(null, null)), "no file, no marker");

		RelizaException v = assertThrows(RelizaException.class,
				() -> artifactService.validateUploadInput(artifactMap(ordinary, "GZIP")));
		assertEquals(NOT_UNPACKED, v.getMessage(), "validateUploadInput");
		artifactService.validateUploadInput(artifactMap(view, "GZIP"));
		artifactService.validateUploadInput(artifactMap(ordinary, null));
	}

	@Test
	void theDtoOfAnUploadEntryIgnoresTheMarker() {
		MockMultipartFile ordinary = new MockMultipartFile("0", "bom.json", "application/json", DOC);
		ArtifactDto marked = ArtifactService.uploadDtoOf(artifactMap(ordinary, "GZIP"));
		ArtifactDto plain = ArtifactService.uploadDtoOf(artifactMap(ordinary, null));
		assertEquals(Utils.OM.writeValueAsString(plain), Utils.OM.writeValueAsString(marked));
	}
}
