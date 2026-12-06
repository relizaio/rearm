/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;

import io.reliza.ws.CompressedUploadException.Refusal;

/**
 * TPF-282 mutation round: the size field of the trailer holds the unpacked size modulo 2^32 (RFC 1952), so a member
 * whose unpacked size passes 2^31 or 2^32 is checked against the low 32 bits. The members are zeros, packed by
 * streaming (a few MB on the wire); the reader reads them with an unbounded budget, as the resolver does for a cap that
 * large. Plain JUnit.
 */
class StrictGzipReaderSizeFieldTest {

	/** A gzip member of {@code zeros} zero bytes at the fastest level, written by streaming. */
	private static byte[] gzipOfZeros(long zeros) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(out, 64 * 1024) {
			{
				def.setLevel(Deflater.BEST_SPEED);
			}
		}) {
			byte[] chunk = new byte[1 << 20];
			for (long written = 0; written < zeros; written += chunk.length) {
				gz.write(chunk, 0, (int) Math.min(chunk.length, zeros - written));
			}
		}
		return out.toByteArray();
	}

	private static void assertAccepted(long size) throws IOException {
		byte[] packed = gzipOfZeros(size);
		long counted = assertDoesNotThrow(() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), Long.MAX_VALUE),
				size + " unpacked bytes: the size field is the size modulo 2^32");
		assertEquals(size, counted, size + " unpacked bytes are counted whole");
		byte[] wrong = packed.clone();
		wrong[wrong.length - 4] ^= 0x01;
		StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(wrong), Long.MAX_VALUE), size + ": a wrong size field");
		assertEquals(Refusal.INVALID_GZIP, v.refusal(), size + ": a wrong size field");
	}

	@Test
	void aMemberOfMoreThanTwoToThe31BytesIsChecked() throws Exception {
		assertAccepted((1L << 31) + 1);
	}

	@Test
	void aMemberOfMoreThanTwoToThe32BytesIsCheckedModuloTwoToThe32() throws Exception {
		assertAccepted((1L << 32) + 5);
	}
}
