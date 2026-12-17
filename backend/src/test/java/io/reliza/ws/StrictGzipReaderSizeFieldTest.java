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
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import org.junit.jupiter.api.Test;

import io.reliza.ws.CompressedUploadException.Refusal;

/**
 * TPF-282 mutation round: the size field of the trailer holds the unpacked size modulo 2^32 (RFC 1952), so a member
 * whose unpacked size passes 2^31 or 2^32 is checked against the low 32 bits. The members are zeros (a few MB on the
 * wire); the reader reads them with an unbounded budget, as the resolver does for a cap that large. Plain JUnit.
 */
class StrictGzipReaderSizeFieldTest {

	private static final int SEGMENT_ZEROS = 1 << 20;

	/**
	 * A gzip member of {@code zeros} zero bytes. Deflating gigabytes of zeros took most of this class's time, so the
	 * member is assembled instead: one segment of {@link #SEGMENT_ZEROS} zeros deflated with a full flush (byte
	 * aligned, the window reset, so the segment decodes the same wherever it stands) repeated, then the remainder in a
	 * final block, between the gzip header and a trailer of the real CRC32 and size modulo 2^32. The reader still
	 * inflates every byte, which is what the test is about.
	 */
	private static byte[] gzipOfZeros(long zeros) throws IOException {
		byte[] segment = deflate(SEGMENT_ZEROS, Deflater.FULL_FLUSH);
		byte[] last = deflate((int) (zeros % SEGMENT_ZEROS), Deflater.NO_FLUSH);
		long segments = zeros / SEGMENT_ZEROS;
		CRC32 crc = new CRC32();
		byte[] chunk = new byte[SEGMENT_ZEROS];
		for (long i = 0; i < segments; i++) crc.update(chunk);
		crc.update(chunk, 0, (int) (zeros % SEGMENT_ZEROS));

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(new byte[] { 0x1f, (byte) 0x8b, 8, 0, 0, 0, 0, 0, 0, (byte) 0xff });
		for (long i = 0; i < segments; i++) out.write(segment);
		out.write(last);
		writeIntLe(out, crc.getValue());
		writeIntLe(out, zeros);
		return out.toByteArray();
	}

	/** Raw deflate of {@code zeros} zeros; {@code NO_FLUSH} means the final block. */
	private static byte[] deflate(int zeros, int flush) {
		Deflater d = new Deflater(Deflater.BEST_SPEED, true);
		try {
			d.setInput(new byte[zeros]);
			if (Deflater.NO_FLUSH == flush) d.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[64 * 1024];
			while (true) {
				int n = d.deflate(buf, 0, buf.length, flush);
				out.write(buf, 0, n);
				if (Deflater.NO_FLUSH == flush ? d.finished() : (n < buf.length && d.needsInput())) break;
			}
			return out.toByteArray();
		} finally {
			d.end();
		}
	}

	private static void writeIntLe(ByteArrayOutputStream out, long value) {
		for (int i = 0; i < 4; i++) out.write((int) (value >>> (8 * i)) & 0xff);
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
