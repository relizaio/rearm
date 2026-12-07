/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.FCOMMENT;
import static io.reliza.ws.CompressedUploadTestSupport.FEXTRA;
import static io.reliza.ws.CompressedUploadTestSupport.FHCRC;
import static io.reliza.ws.CompressedUploadTestSupport.FNAME;
import static io.reliza.ws.CompressedUploadTestSupport.FTEXT;
import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.gzipOfZeros;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.member;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadTestSupport.CountingInputStream;

/**
 * TPF-281 architecture section 4, rows T-1457 to T-1459: what {@link StrictGzipReader} accepts as one complete gzip
 * member (decision D13) and how it stops at the budget (decision D12). Plain JUnit.
 */
class StrictGzipReaderTest {

	private static final long NO_LIMIT = Long.MAX_VALUE;
	private static final byte[] TEXT = json(300 * 1024, 1457);

	/** Reads the member through the reader, returning the bytes; the reader's own count must match. */
	private static byte[] unpack(byte[] packed) throws IOException {
		try (StrictGzipReader reader = new StrictGzipReader(new ByteArrayInputStream(packed), NO_LIMIT)) {
			byte[] out = reader.readAllBytes();
			assertEquals(out.length, reader.count(), "the reader's count");
			return out;
		}
	}

	private static void assertRefused(Refusal expected, byte[] packed, String what) {
		StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), NO_LIMIT), what);
		assertEquals(expected, v.refusal(), what);
		StrictGzipReader.Violation streamed = assertThrows(StrictGzipReader.Violation.class, () -> unpack(packed),
				what + " (read as a stream)");
		assertEquals(expected, streamed.refusal(), what + " (read as a stream)");
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] p : parts) out.writeBytes(p);
		return out.toByteArray();
	}

	/** T-1457: valid single members give back the exact original bytes and their count. */
	@Test
	void aValidSingleMemberGivesTheOriginalBytesAndTheirCount() throws Exception {
		Map<String, byte[]> originals = new LinkedHashMap<>();
		originals.put("an empty file", new byte[0]);
		originals.put("one byte", new byte[] { 'x' });
		originals.put("300 KB of JSON text", TEXT);
		for (Map.Entry<String, byte[]> e : originals.entrySet()) {
			byte[] original = e.getValue();
			Map<String, byte[]> members = new LinkedHashMap<>();
			members.put("java.util.zip", gzip(original));
			members.put("no optional field", member(0, null, null, null, original));
			members.put("FTEXT set", member(FTEXT, null, null, null, original));
			members.put("extra", member(FEXTRA, new byte[] { 'R', 'A', 3, 0, 1, 2, 3 }, null, null, original));
			members.put("name", member(FNAME, null, "bom.json", null, original));
			members.put("comment", member(FCOMMENT, null, null, "a comment", original));
			members.put("header CRC", member(FHCRC, null, null, null, original));
			members.put("all of them", member(FTEXT | FEXTRA | FNAME | FCOMMENT | FHCRC, new byte[300], "bom.json",
					"a comment", original));
			for (Map.Entry<String, byte[]> m : members.entrySet()) {
				String what = e.getKey() + ", " + m.getKey();
				assertArrayEquals(original, unpack(m.getValue()), what);
				assertEquals(original.length, StrictGzipReader.verify(new ByteArrayInputStream(m.getValue()), NO_LIMIT),
						what + ": verify counts the unpacked bytes");
			}
		}
	}

	/** A budget equal to the unpacked size is accepted: the cap may be reached, not passed. */
	@Test
	void aBudgetEqualToTheUnpackedSizeIsAccepted() throws Exception {
		assertEquals(TEXT.length, StrictGzipReader.verify(new ByteArrayInputStream(gzip(TEXT)), TEXT.length));
		StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(gzip(TEXT)), TEXT.length - 1L));
		assertEquals(Refusal.UNPACKED_SIZE_LIMIT, v.refusal());
	}

	/** T-1458: everything that is not exactly one complete member is INVALID_GZIP, never a count. */
	@Test
	void everythingButOneCompleteMemberIsInvalidGzip() throws Exception {
		byte[] valid = gzip(TEXT);
		byte[] small = member(FNAME | FCOMMENT, null, "bom.json", "a comment", "{\"a\":1}".getBytes(StandardCharsets.US_ASCII));
		int headerEnd = 10 + "bom.json".length() + 1 + "a comment".length() + 1;

		assertRefused(Refusal.INVALID_GZIP, "{\"bomFormat\":\"CycloneDX\"}".getBytes(StandardCharsets.US_ASCII), "plain JSON text");
		assertRefused(Refusal.INVALID_GZIP, zip(), "a zip file");
		assertRefused(Refusal.INVALID_GZIP, new byte[0], "an empty part");
		assertRefused(Refusal.INVALID_GZIP, new byte[] { 0x1f }, "one byte");

		byte[] otherMethod = valid.clone();
		otherMethod[2] = 7;
		assertRefused(Refusal.INVALID_GZIP, otherMethod, "a method other than 8");
		for (int bit = 5; bit <= 7; bit++) {
			byte[] reserved = valid.clone();
			reserved[3] = (byte) (reserved[3] | (1 << bit));
			assertRefused(Refusal.INVALID_GZIP, reserved, "reserved flag bit " + bit);
		}

		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(small, 5), "cut inside the fixed header");
		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(small, 14), "cut inside the name field");
		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(small, headerEnd - 1), "cut inside the comment field");
		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(valid, valid.length / 2), "cut inside the deflate data");
		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(valid, valid.length - 8), "cut before the trailer");
		assertRefused(Refusal.INVALID_GZIP, Arrays.copyOf(valid, valid.length - 3), "cut inside the trailer");

		byte[] wrongCrc = valid.clone();
		wrongCrc[valid.length - 8] ^= 0x01;
		assertRefused(Refusal.INVALID_GZIP, wrongCrc, "a wrong CRC32");
		byte[] wrongSize = valid.clone();
		wrongSize[valid.length - 4] ^= 0x01;
		assertRefused(Refusal.INVALID_GZIP, wrongSize, "a wrong size field");

		assertRefused(Refusal.INVALID_GZIP, concat(valid, new byte[] { 0 }), "one byte after the trailer");
		assertRefused(Refusal.INVALID_GZIP, concat(valid, gzip("{}".getBytes(StandardCharsets.US_ASCII))),
				"two valid members one after the other");
		assertRefused(Refusal.INVALID_GZIP, concat(gzip(new byte[0]), gzip(new byte[0])), "two empty members");
	}

	/**
	 * T-1459: 256 MB of zero bytes packed by streaming (about 250 KB), read with a budget of 1 MB through a counting
	 * source: UNPACKED_SIZE_LIMIT, and fewer than half of the packed bytes were read when it was thrown.
	 */
	@Test
	void aGzipBombStopsAtTheBudgetWithoutReadingTheRestOfThePart() throws Exception {
		byte[] bomb = gzipOfZeros(256L * 1024 * 1024);
		assertTrue(bomb.length < 400 * 1024, "the bomb is small on the wire: " + bomb.length);
		CountingInputStream source = new CountingInputStream(bomb);
		StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(source, 1024L * 1024));
		assertEquals(Refusal.UNPACKED_SIZE_LIMIT, v.refusal());
		assertTrue(source.count() < bomb.length / 2, "read " + source.count() + " of " + bomb.length + " packed bytes");

		CountingInputStream streamed = new CountingInputStream(bomb);
		try (StrictGzipReader reader = new StrictGzipReader(streamed, 1024L * 1024)) {
			byte[] buffer = new byte[8192];
			StrictGzipReader.Violation sv = assertThrows(StrictGzipReader.Violation.class, () -> {
				while (reader.read(buffer, 0, buffer.length) != -1) {
					// keep reading
				}
			});
			assertEquals(Refusal.UNPACKED_SIZE_LIMIT, sv.refusal());
			assertTrue(reader.count() <= 1024L * 1024 + buffer.length, "inflated " + reader.count());
		}
		assertTrue(streamed.count() < bomb.length / 2, "read " + streamed.count() + " of " + bomb.length + " packed bytes");
	}

	private static byte[] zip() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ZipOutputStream z = new ZipOutputStream(out)) {
			z.putNextEntry(new ZipEntry("bom.json"));
			z.write(TEXT);
			z.closeEntry();
		}
		return out.toByteArray();
	}
}
