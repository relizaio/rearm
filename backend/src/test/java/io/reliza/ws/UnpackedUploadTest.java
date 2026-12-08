/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import io.reliza.common.CommonVariables;
import io.reliza.common.UploadCompression;
import io.reliza.exceptions.RelizaException;
import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadStreams.ClosingSource;

/**
 * TPF-282 mutation round: the view a reader gets of a marked part ({@link UnpackedUpload}), without the resolver: its
 * names and sizes, that every read inflates under the verified size (so a part that changed after the check cannot
 * give more), that every stream it opens is closed, and the backstop {@link UnpackedUpload#fileOf}. Plain JUnit.
 */
class UnpackedUploadTest {

	private static final String NOT_UNPACKED = "fileCompression was set for a file this server did not unpack";

	/** A part whose every opened stream is kept, so a test can say it was closed. */
	private static final class OpeningPart extends MockMultipartFile {
		private final List<ClosingSource> opened = new ArrayList<>();

		OpeningPart(byte[] packed) {
			super("0", "bom.cdx.json", "application/vnd.cyclonedx+json", packed);
		}

		@Override
		public InputStream getInputStream() throws IOException {
			ClosingSource s = new ClosingSource(getBytes());
			opened.add(s);
			return s;
		}
	}

	@Test
	void namesSizeAndEmptinessAreThePartsAndTheVerifiedCount() {
		byte[] doc = json(2000, 2861);
		MockMultipartFile part = new MockMultipartFile("fileName", "bom.cdx.json", "application/vnd.cyclonedx+json", gzip(doc));
		UnpackedUpload view = new UnpackedUpload(part, doc.length);
		assertEquals("fileName", view.getName());
		assertEquals("bom.cdx.json", view.getOriginalFilename());
		assertEquals("application/vnd.cyclonedx+json", view.getContentType());
		assertEquals(2000, view.getSize());
		assertFalse(view.isEmpty(), "2000 bytes");
		assertFalse(new UnpackedUpload(part, 1).isEmpty(), "one byte is not empty");
		assertFalse(new UnpackedUpload(part, 2).isEmpty(), "two bytes are not empty");
		assertTrue(new UnpackedUpload(part, 0).isEmpty(), "no bytes are empty");
		assertEquals(0, new UnpackedUpload(part, 0).getSize());
	}

	@Test
	void everyReadInflatesUnderTheVerifiedSizeAndClosesWhatItOpened() throws Exception {
		byte[] doc = json(2000, 2862);
		OpeningPart part = new OpeningPart(gzip(doc));
		UnpackedUpload view = new UnpackedUpload(part, doc.length);
		assertArrayEquals(doc, view.getBytes());
		try (InputStream in = view.getInputStream()) {
			assertArrayEquals(doc, in.readAllBytes());
		}
		assertArrayEquals(doc, view.getBytes(), "a third read");
		assertEquals(3, part.opened.size(), "each read opens the part again");
		assertNotSame(part.opened.get(0), part.opened.get(1));
		for (ClosingSource s : part.opened) assertEquals(1, s.closed(), "a stream opened by a read is closed with it");
	}

	/** The part is read again for every read; a part that unpacks to more than was verified is refused, at the byte. */
	@Test
	void aPartThatUnpacksToMoreThanWasVerifiedIsRefused() {
		byte[] longer = json(1001, 2863);
		OpeningPart part = new OpeningPart(gzip(longer));
		IOException tooBig = assertThrows(IOException.class, () -> new UnpackedUpload(part, 1000).getBytes(),
				"1001 bytes under a verified size of 1000");
		StrictGzipReader.Violation v = assertInstanceOf(StrictGzipReader.Violation.class, tooBig);
		assertEquals(Refusal.UNPACKED_SIZE_LIMIT, v.refusal());
		assertEquals(1, part.opened.get(0).closed(), "the stream is closed on the failure");
		assertThrows(IOException.class, () -> new UnpackedUpload(part, 500).getBytes(), "far under");
		assertArrayEquals(longer, assertDoesNotThrow(() -> new UnpackedUpload(part, 1001).getBytes()),
				"the verified size itself is read");
		assertThrows(IOException.class, () -> {
			try (InputStream in = new UnpackedUpload(part, 1000).getInputStream()) {
				in.readAllBytes();
			}
		}, "the stream form is held to the size too");
	}

	@Test
	void transferToWritesTheUnpackedBytesAndClosesThePart(@TempDir Path dir) throws Exception {
		byte[] doc = json(3000, 2864);
		OpeningPart part = new OpeningPart(gzip(doc));
		UnpackedUpload view = new UnpackedUpload(part, doc.length);
		Path target = dir.resolve("out.json");
		view.transferTo(target.toFile());
		assertArrayEquals(doc, Files.readAllBytes(target), "transferTo(File)");
		Path second = dir.resolve("second.json");
		view.transferTo(second);
		assertArrayEquals(doc, Files.readAllBytes(second), "transferTo(Path)");
		assertEquals(2, part.opened.size());
		for (ClosingSource s : part.opened) assertEquals(1, s.closed(), "closed");
		assertThrows(IOException.class, () -> new UnpackedUpload(part, 10).transferTo(dir.resolve("small.json").toFile()),
				"a part over its verified size is not written whole");
	}

	@Test
	void theBackstopHandsOutTheViewAndRefusesAnythingElseUnderTheMarker() throws Exception {
		byte[] doc = json(500, 2865);
		MockMultipartFile ordinary = new MockMultipartFile("0", "bom.json", "application/json", doc);
		UnpackedUpload view = new UnpackedUpload(new MockMultipartFile("0", "bom.json", "application/json", gzip(doc)), doc.length);
		String[] unmarked = { null, "NONE", "none", "gzip", " GZIP", "GZIP ", "ZSTD", "" };
		for (String marker : unmarked) {
			assertSame(ordinary, assertDoesNotThrow(() -> UnpackedUpload.fileOf(map(ordinary, marker)), "marker " + marker),
					"a file under the marker " + marker + " is the file");
			assertSame(view, assertDoesNotThrow(() -> UnpackedUpload.fileOf(map(view, marker)), "marker " + marker));
			assertNull(assertDoesNotThrow(() -> UnpackedUpload.fileOf(map(null, marker)), "marker " + marker),
					"no file, marker " + marker);
		}
		assertSame(view, assertDoesNotThrow(() -> UnpackedUpload.fileOf(map(view, "GZIP")), "a view under GZIP"));
		assertSame(view, assertDoesNotThrow(() -> UnpackedUpload.fileOf(map(view, UploadCompression.GZIP)),
				"a view under the enum GZIP"));
		for (Object marker : new Object[] { "GZIP", UploadCompression.GZIP }) {
			assertEquals(NOT_UNPACKED, assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(map(ordinary, marker))).getMessage());
			assertEquals(NOT_UNPACKED, assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(map(null, marker))).getMessage());
			assertEquals(NOT_UNPACKED, assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(map("not a file", marker))).getMessage());
		}
		assertNull(assertDoesNotThrow(() -> UnpackedUpload.fileOf(map("not a file", null))), "a value that is not a file");
		Map<String, Object> otherKey = new LinkedHashMap<>();
		otherKey.put(CommonVariables.FILE_NAME_FIELD, ordinary);
		otherKey.put(CommonVariables.FILE_COMPRESSION_FIELD, "GZIP");
		assertEquals(NOT_UNPACKED, assertThrows(RelizaException.class, () -> UnpackedUpload.fileOf(otherKey)).getMessage(),
				"the file is read from the key file, not from another");
	}

	private static Map<String, Object> map(Object file, Object marker) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put(CommonVariables.ARTIFACT_FILE_FIELD, file);
		m.put(CommonVariables.FILE_COMPRESSION_FIELD, marker);
		return m;
	}

	/** The part given as MultipartFile only: the view does not rely on the mock's own type. */
	@Test
	void theViewIsAMultipartFileOverAnyPart() throws Exception {
		byte[] doc = json(100, 2866);
		MultipartFile any = new MockMultipartFile("p", "a.json", null, gzip(doc));
		UnpackedUpload view = new UnpackedUpload(any, doc.length);
		assertNull(view.getContentType(), "the part's content type, absent here");
		assertArrayEquals(doc, view.getResource().getContentAsByteArray());
	}
}
