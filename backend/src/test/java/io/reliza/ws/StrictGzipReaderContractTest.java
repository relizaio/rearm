/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.FCOMMENT;
import static io.reliza.ws.CompressedUploadTestSupport.FEXTRA;
import static io.reliza.ws.CompressedUploadTestSupport.FNAME;
import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static io.reliza.ws.CompressedUploadTestSupport.json;
import static io.reliza.ws.CompressedUploadTestSupport.member;
import static io.reliza.ws.CompressedUploadTestSupport.random;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Arrays;
import java.util.zip.Inflater;

import org.junit.jupiter.api.Test;

import io.reliza.ws.CompressedUploadException.Refusal;
import io.reliza.ws.CompressedUploadStreams.ChunkedSource;
import io.reliza.ws.CompressedUploadStreams.ClosingSource;
import io.reliza.ws.CompressedUploadStreams.ZeroAfterSource;
import io.reliza.ws.CompressedUploadTestSupport.CountingInputStream;

/**
 * TPF-282 mutation round: what the first round of {@link StrictGzipReaderTest} leaves open in {@link StrictGzipReader}.
 * Valid members are decoded under {@code assertDoesNotThrow} so that a reader that wrongly refuses fails by assertion.
 * Plain JUnit.
 */
class StrictGzipReaderContractTest {

	private static final long NO_LIMIT = Long.MAX_VALUE;

	private static byte[] unpack(InputStream source, long budget) throws IOException {
		try (StrictGzipReader reader = new StrictGzipReader(source, budget)) {
			byte[] out = reader.readAllBytes();
			assertEquals(out.length, reader.count(), "the count of the reader");
			return out;
		}
	}

	/** The member is read to its end in reads of 100 bytes; the end is then given again and again, never an error. */
	private static void assertUnpacks(String what, byte[] original, InputStream source) {
		byte[] out = assertDoesNotThrow(() -> {
			try (StrictGzipReader reader = new StrictGzipReader(source, NO_LIMIT)) {
				ByteArrayOutputStream all = new ByteArrayOutputStream();
				byte[] buffer = new byte[100];
				int n;
				while (-1 != (n = reader.read(buffer, 0, buffer.length))) all.write(buffer, 0, n);
				assertEquals(-1, reader.read(buffer, 0, buffer.length), what + ": the end again");
				assertEquals(-1, reader.read(buffer, 0, buffer.length), what + ": and again");
				assertEquals(all.size(), reader.count(), what + ": the count of the reader");
				return all.toByteArray();
			}
		}, what + ": a valid member is not refused");
		assertArrayEquals(original, out, what);
	}

	private static void assertInvalid(String what, byte[] packed, InputStream source) {
		StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class, () -> unpack(source, NO_LIMIT), what);
		assertEquals(Refusal.INVALID_GZIP, v.refusal(), what);
	}

	/** Every combination of the five header flags, each optional field at several lengths, whole and one byte at a time. */
	@Test
	void everyHeaderLayoutIsParsedWhole() {
		byte[] original = json(3000, 2821);
		int combinations = 0;
		for (int flags = 0; flags < 32; flags++) {
			int bits = flags;
			int[] extraLengths = 0 != (bits & FEXTRA) ? new int[] { 0, 3, 255, 256, 259, 700 } : new int[] { 0 };
			for (int extraLength : extraLengths) {
				byte[] extra = new byte[extraLength];
				Arrays.fill(extra, (byte) 0x8b);
				String name = 0 != (bits & FNAME) ? "n".repeat(1 + (extraLength % 7) * 40) : null;
				String comment = 0 != (bits & FCOMMENT) ? "c".repeat(1 + (extraLength % 5) * 50) : null;
				byte[] packed = member(bits, extra, name, comment, original);
				String what = "flags " + bits + ", extra " + extraLength;
				assertUnpacks(what + ", whole", original, new ByteArrayInputStream(packed));
				assertUnpacks(what + ", one byte at a time", original, ChunkedSource.ofChunks(packed, 1));
				combinations++;
			}
		}
		assertEquals(32 + 16 * 5, combinations, "every layout was tried");
	}

	/** The sizes around the buffer of 8192 bytes: the exact bytes back, and the budget may be reached but not passed. */
	@Test
	void sizesAroundTheBufferAndTheBudgetOnEachSide() {
		for (int size : new int[] { 0, 1, 2, 8191, 8192, 8193, 16384, 16385, 65536 }) {
			byte[] original = random(size, 2822L + size);
			byte[] packed = gzip(original);
			assertUnpacks("size " + size + ", whole", original, new ByteArrayInputStream(packed));
			assertUnpacks("size " + size + ", in chunks of 5000", original, ChunkedSource.ofChunks(packed, 5000));
			long counted = assertDoesNotThrow(() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), size),
					"size " + size + ": a budget equal to the size");
			assertEquals(size, counted, "size " + size + ": verify counts the unpacked bytes");
			byte[] streamed = assertDoesNotThrow(() -> unpack(new ByteArrayInputStream(packed), size),
					"size " + size + ": the stream with a budget equal to the size");
			assertArrayEquals(original, streamed, "size " + size + ": the stream with a budget equal to the size");
			assertDoesNotThrow(() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), size + 1L),
					"size " + size + ": a budget one above the size");
			if (size > 0) {
				StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
						() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), size - 1L), "size " + size);
				assertEquals(Refusal.UNPACKED_SIZE_LIMIT, v.refusal(), "size " + size + ": one above the budget");
				StrictGzipReader.Violation s = assertThrows(StrictGzipReader.Violation.class,
						() -> unpack(new ByteArrayInputStream(packed), size - 1L), "size " + size + " as a stream");
				assertEquals(Refusal.UNPACKED_SIZE_LIMIT, s.refusal(), "size " + size + ": the stream, one above the budget");
			}
		}
		StrictGzipReader.Violation zero = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(gzip(new byte[] { 'x' })), 0));
		assertEquals(Refusal.UNPACKED_SIZE_LIMIT, zero.refusal(), "one byte against a budget of zero");
	}

	/** The single-byte read gives unsigned values, and a read at an offset adds that offset's bytes to the checksum. */
	@Test
	void singleByteReadsAndReadsAtAnOffsetGiveTheOriginal() throws Exception {
		byte[] original = random(3000, 2823);
		byte[] packed = gzip(original);
		assertTrue(original[0] < 0 || original[1] < 0 || original[2] < 0 || original[3] < 0 || original[4] < 0,
				"the sample holds bytes of 0x80 and above");
		ByteArrayOutputStream single = new ByteArrayOutputStream();
		try (StrictGzipReader reader = new StrictGzipReader(new ByteArrayInputStream(packed), NO_LIMIT)) {
			int b;
			while (-1 != (b = assertDoesNotThrow(() -> reader.read(), "a single-byte read"))) {
				assertTrue(b >= 0 && b <= 255, "an unsigned value: " + b);
				single.write(b);
			}
		}
		assertArrayEquals(original, single.toByteArray(), "single-byte reads");

		ByteArrayOutputStream shifted = new ByteArrayOutputStream();
		try (StrictGzipReader reader = new StrictGzipReader(new ByteArrayInputStream(packed), NO_LIMIT)) {
			byte[] buffer = new byte[400];
			int n;
			while (-1 != (n = assertDoesNotThrow(() -> reader.read(buffer, 100, 250), "a read at an offset"))) {
				shifted.write(buffer, 100, n);
			}
		}
		assertArrayEquals(original, shifted.toByteArray(), "reads at an offset");
	}

	/** Bad arguments are refused before the source is touched; a read of no bytes reads nothing. */
	@Test
	void readArgumentsAreCheckedBeforeTheSourceIsRead() throws Exception {
		CountingInputStream source = new CountingInputStream(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 });
		try (StrictGzipReader reader = new StrictGzipReader(source, NO_LIMIT)) {
			byte[] b = new byte[10];
			assertThrows(IndexOutOfBoundsException.class, () -> reader.read(b, 5, 100), "length past the array");
			assertThrows(IndexOutOfBoundsException.class, () -> reader.read(b, -1, 1), "a negative offset");
			assertThrows(IndexOutOfBoundsException.class, () -> reader.read(b, 0, -1), "a negative length");
			assertEquals(0, source.count(), "nothing was read from the source");
			assertEquals(0, reader.read(b, 0, 0), "a read of no bytes gives no bytes");
			assertEquals(0, source.count(), "a read of no bytes reads nothing");
		}
	}

	/** After the end a read gives the end again, and a read never gives zero bytes when it was asked for some. */
	@Test
	void theEndIsStableAndNoReadGivesZeroBytes() throws Exception {
		byte[] empty = gzip(new byte[0]);
		try (StrictGzipReader reader = new StrictGzipReader(new ByteArrayInputStream(empty), NO_LIMIT)) {
			byte[] b = new byte[8];
			assertEquals(-1, assertDoesNotThrow(() -> reader.read(b, 0, 8)), "an empty member: the first read is the end");
			assertEquals(-1, assertDoesNotThrow(() -> reader.read(b, 0, 8)), "the end again");
			assertEquals(-1, assertDoesNotThrow(() -> reader.read()), "the end again, single byte");
		}
		byte[] original = json(20000, 2824);
		try (StrictGzipReader reader = new StrictGzipReader(new ByteArrayInputStream(gzip(original)), NO_LIMIT)) {
			byte[] b = new byte[64];
			int total = 0;
			int n;
			while (-1 != (n = assertDoesNotThrow(() -> reader.read(b, 0, b.length)))) {
				assertNotEquals(0, n, "a read of 64 bytes gave no bytes");
				total += n;
			}
			assertEquals(original.length, total, "all the bytes");
			assertEquals(-1, assertDoesNotThrow(() -> reader.read(b, 0, b.length)), "the end again");
			assertEquals(-1, assertDoesNotThrow(() -> reader.read(b, 0, b.length)), "and again");
		}
	}

	/** The source is closed once on every path, the reader is unusable after its close, and the inflater is ended. */
	@Test
	void theSourceIsClosedOnEveryPathAndTheReaderIsDoneAfterItsClose() throws Exception {
		byte[] original = json(5000, 2825);
		byte[] packed = gzip(original);

		ClosingSource ok = new ClosingSource(packed);
		assertEquals(original.length, StrictGzipReader.verify(ok, NO_LIMIT));
		assertEquals(1, ok.closed(), "verify of a valid member closes the source once");

		ClosingSource tooBig = new ClosingSource(packed);
		assertThrows(StrictGzipReader.Violation.class, () -> StrictGzipReader.verify(tooBig, 100));
		assertEquals(1, tooBig.closed(), "verify past the budget closes the source once");

		ClosingSource broken = new ClosingSource(Arrays.copyOf(packed, packed.length - 3));
		assertThrows(StrictGzipReader.Violation.class, () -> StrictGzipReader.verify(broken, NO_LIMIT));
		assertEquals(1, broken.closed(), "verify of a truncated member closes the source once");

		ClosingSource notGzip = new ClosingSource(new byte[] { 'p', 'l', 'a', 'i', 'n' });
		assertThrows(StrictGzipReader.Violation.class, () -> StrictGzipReader.verify(notGzip, NO_LIMIT));
		assertEquals(1, notGzip.closed(), "verify of a part that is not gzip closes the source once");

		ClosingSource streamed = new ClosingSource(packed);
		StrictGzipReader reader = new StrictGzipReader(streamed, NO_LIMIT);
		assertEquals(0, streamed.closed(), "nothing is closed before the close");
		assertEquals(5, reader.readNBytes(5).length);
		Field f = StrictGzipReader.class.getDeclaredField("inflater");
		f.setAccessible(true);
		Inflater inflater = (Inflater) f.get(reader);
		assertTrue(inflater.getBytesWritten() > 0, "the inflater works before the close");
		reader.close();
		reader.close();
		assertEquals(1, streamed.closed(), "a second close does not close the source again");
		assertThrows(IllegalStateException.class, inflater::getBytesRead, "the close ended the inflater");
		IOException afterClose = assertThrows(IOException.class, () -> reader.read(new byte[8], 0, 8), "a read after the close");
		assertEquals("Stream closed", afterClose.getMessage());
		assertThrows(IOException.class, () -> reader.read(), "a single-byte read after the close");
	}

	/** The pieces the source hands out do not matter: every split of a member is read, trailing bytes are found in any piece. */
	@Test
	void everySplitOfTheSourceGivesTheSameAnswer() {
		byte[] original = json(300, 2826);
		byte[] member = gzip(original);
		for (int split = 1; split < member.length; split++) {
			assertUnpacks("split at " + split, original, ChunkedSource.splitAt(member, split));
		}
		byte[] withByte = Arrays.copyOf(member, member.length + 1);
		byte[] withMember = new byte[member.length * 2];
		System.arraycopy(member, 0, withMember, 0, member.length);
		System.arraycopy(member, 0, withMember, member.length, member.length);
		for (int split = 1; split <= member.length + 1; split++) {
			assertInvalid("one byte after the trailer, split at " + split, withByte, ChunkedSource.splitAt(withByte, split));
		}
		for (int split = 1; split < withMember.length; split += 3) {
			assertInvalid("a second member, split at " + split, withMember, ChunkedSource.splitAt(withMember, split));
		}
		assertInvalid("a second member at the buffer boundary", withMember, ChunkedSource.splitAt(withMember, member.length));
		assertInvalid("trailing bytes, one at a time", withByte, ChunkedSource.ofChunks(withByte, 1));
		for (int cut = 1; cut < member.length; cut += 5) {
			byte[] truncated = Arrays.copyOf(member, cut);
			assertInvalid("truncated at " + cut + ", split in two", truncated, ChunkedSource.splitAt(truncated, Math.max(1, cut / 2)));
		}
	}

	/** Deflate data that is not valid deflate is INVALID_GZIP, whatever stops it. */
	@Test
	void corruptDeflateDataIsInvalidGzip() {
		byte[] header = { 0x1f, (byte) 0x8b, 8, 0, 0, 0, 0, 0, 0, (byte) 0xff };
		byte[] trailer = new byte[8];
		byte[][] bodies = { { 0x07, 0, 0, 0, 0 }, { 0x01, 0, 0, 0, 0 }, { 0x06, 0x00 }, { (byte) 0xff, (byte) 0xff, (byte) 0xff } };
		for (byte[] body : bodies) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			out.writeBytes(header);
			out.writeBytes(body);
			out.writeBytes(trailer);
			byte[] packed = out.toByteArray();
			String what = "deflate body " + Arrays.toString(body);
			StrictGzipReader.Violation v = assertThrows(StrictGzipReader.Violation.class,
					() -> StrictGzipReader.verify(new ByteArrayInputStream(packed), NO_LIMIT), what);
			assertEquals(Refusal.INVALID_GZIP, v.refusal(), what);
			assertInvalid(what + " as a stream", packed, new ByteArrayInputStream(packed));
		}
		byte[] valid = gzip(json(4000, 2827));
		byte[] flipped = valid.clone();
		flipped[20] ^= (byte) 0xff;
		flipped[21] ^= (byte) 0xff;
		assertInvalid("flipped bytes inside the deflate data", flipped, new ByteArrayInputStream(flipped));
	}

	/** A source that answers with zero bytes is a member that ends there, not a loop. */
	@Test
	void aSourceThatGivesZeroBytesIsATruncatedMember() {
		byte[] packed = gzip(json(30000, 2828));
		ZeroAfterSource source = new ZeroAfterSource(Arrays.copyOf(packed, packed.length / 2));
		try {
			StrictGzipReader.Violation v = assertTimeoutPreemptively(Duration.ofSeconds(10),
					() -> assertThrows(StrictGzipReader.Violation.class, () -> unpack(source, NO_LIMIT)));
			assertEquals(Refusal.INVALID_GZIP, v.refusal());
		} finally {
			source.stop();
		}
	}

	/** What a reader of an unpacked file sees as the I/O failure is the refusal's name and nothing else. */
	@Test
	void aViolationCarriesOnlyTheNameOfItsRefusal() {
		for (Refusal r : Refusal.values()) {
			StrictGzipReader.Violation v = new StrictGzipReader.Violation(r);
			assertEquals(r.name(), v.getMessage());
			assertEquals(r, v.refusal());
		}
		StrictGzipReader.Violation tooBig = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(gzip(json(500, 2829))), 10));
		assertEquals("UNPACKED_SIZE_LIMIT", tooBig.getMessage());
		StrictGzipReader.Violation notGzip = assertThrows(StrictGzipReader.Violation.class,
				() -> StrictGzipReader.verify(new ByteArrayInputStream(new byte[] { 1, 2, 3 }), 10));
		assertEquals("INVALID_GZIP", notGzip.getMessage());
	}
}
