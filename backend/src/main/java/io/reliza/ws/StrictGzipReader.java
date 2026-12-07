/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import io.reliza.ws.CompressedUploadException.Refusal;

/**
 * Inflates exactly one complete gzip member (RFC 1952) and nothing else, within a budget of unpacked bytes (task
 * TPF-281, decisions D12 and D13).
 *
 * <p>Accepted: the header (magic {@code 1f 8b}, method 8, reserved flag bits zero; the optional extra, name, comment
 * and header-CRC fields are parsed and skipped), one deflate stream, the 8-byte trailer whose CRC32 and size (modulo
 * 2^32) match what was inflated, and then the end of the source. Everything else is
 * {@link Refusal#INVALID_GZIP}: not gzip, truncated anywhere, a wrong checksum or size, any byte after the trailer, a
 * second member. Written on {@link Inflater} rather than {@code GZIPInputStream}, which reads concatenated members as
 * one stream and ignores what follows the last one.
 *
 * <p>The budget: the count of inflated bytes is checked after every inflate, and {@link Refusal#UNPACKED_SIZE_LIMIT}
 * is thrown as soon as it passes the budget, at which point the source is read no further. Output goes into the
 * caller's buffer (a fixed buffer in {@link #verify}); nothing is allocated in proportion to the output, and the size
 * field of the trailer never decides anything.
 *
 * <p>A refusal is a {@link Violation}, an {@link IOException}, so a reader of an {@link UnpackedUpload} sees an I/O
 * failure; {@link CompressedUploadResolver} turns it into the refusal's answer.
 */
final class StrictGzipReader extends InputStream {

	/** A source that is not one complete gzip member, or one that unpacks past the budget. */
	static final class Violation extends IOException {
		private static final long serialVersionUID = 1L;
		private final Refusal refusal;

		Violation(Refusal refusal) {
			super(refusal.name());
			this.refusal = refusal;
		}

		Refusal refusal() {
			return refusal;
		}
	}

	private static final int BUFFER_BYTES = 8192;
	private static final int ID1 = 0x1f;
	private static final int ID2 = 0x8b;
	private static final int METHOD_DEFLATE = 8;
	private static final int FHCRC = 0x02;
	private static final int FEXTRA = 0x04;
	private static final int FNAME = 0x08;
	private static final int FCOMMENT = 0x10;
	private static final int RESERVED_FLAGS = 0xe0;
	/** MTIME (4), XFL (1), OS (1). */
	private static final int FIXED_HEADER_TAIL_BYTES = 6;
	private static final int HEADER_CRC_BYTES = 2;
	private static final long UINT32_MASK = 0xffffffffL;

	private enum State { HEADER, BODY, DONE }

	private final InputStream source;
	private final long budget;
	private final byte[] in = new byte[BUFFER_BYTES];
	private final Inflater inflater = new Inflater(true);
	private final CRC32 crc = new CRC32();
	private int inPos;
	private int inLen;
	private long count;
	private State state = State.HEADER;
	private boolean closed;

	/**
	 * @param source the packed bytes; closed with this stream
	 * @param budget the most unpacked bytes accepted; one more is {@link Refusal#UNPACKED_SIZE_LIMIT}
	 */
	StrictGzipReader(InputStream source, long budget) {
		this.source = source;
		this.budget = budget;
	}

	/**
	 * Reads {@code source} to its end through a strict reader and returns the unpacked size. Throws a {@link Violation}
	 * for a source that is not one complete member or that unpacks past {@code budget}; closes {@code source}.
	 */
	static long verify(InputStream source, long budget) throws IOException {
		try (StrictGzipReader reader = new StrictGzipReader(source, budget)) {
			byte[] out = new byte[BUFFER_BYTES];
			while (reader.read(out, 0, out.length) != -1) {
				// the reader counts and checks; the bytes are dropped
			}
			return reader.count;
		}
	}

	@Override
	public int read() throws IOException {
		byte[] one = new byte[1];
		int n = read(one, 0, 1);
		return -1 == n ? -1 : one[0] & 0xff;
	}

	@Override
	public int read(byte[] b, int off, int len) throws IOException {
		Objects.checkFromIndexSize(off, len, b.length);
		if (closed) throw new IOException("Stream closed");
		if (0 == len) return 0;
		if (State.HEADER == state) {
			readHeader();
			state = State.BODY;
		}
		while (State.BODY == state) {
			if (inflater.finished()) {
				readTrailer();
				state = State.DONE;
				break;
			}
			if (inflater.needsInput()) {
				if (!fill()) throw new Violation(Refusal.INVALID_GZIP);
				inflater.setInput(in, inPos, inLen - inPos);
				inPos = inLen;
			}
			int n;
			try {
				n = inflater.inflate(b, off, len);
			} catch (DataFormatException e) {
				throw new Violation(Refusal.INVALID_GZIP);
			}
			if (n > 0) {
				count += n;
				if (count > budget) throw new Violation(Refusal.UNPACKED_SIZE_LIMIT);
				crc.update(b, off, n);
				return n;
			}
			// No output: the inflater wants more input or has finished; anything else would never progress.
			if (inflater.needsDictionary() || !(inflater.finished() || inflater.needsInput())) {
				throw new Violation(Refusal.INVALID_GZIP);
			}
		}
		return -1;
	}

	/** The count of bytes inflated so far. */
	long count() {
		return count;
	}

	@Override
	public void close() throws IOException {
		if (closed) return;
		closed = true;
		inflater.end();
		source.close();
	}

	private void readHeader() throws IOException {
		if (ID1 != next() || ID2 != next() || METHOD_DEFLATE != next()) throw new Violation(Refusal.INVALID_GZIP);
		int flags = next();
		if (0 != (flags & RESERVED_FLAGS)) throw new Violation(Refusal.INVALID_GZIP);
		skip(FIXED_HEADER_TAIL_BYTES);
		if (0 != (flags & FEXTRA)) {
			int extraLength = next() | (next() << 8);
			skip(extraLength);
		}
		if (0 != (flags & FNAME)) skipZeroTerminated();
		if (0 != (flags & FCOMMENT)) skipZeroTerminated();
		if (0 != (flags & FHCRC)) skip(HEADER_CRC_BYTES);
	}

	private void readTrailer() throws IOException {
		// what the inflater was given but did not consume is the start of the trailer
		inPos = inLen - inflater.getRemaining();
		long storedCrc = uint32();
		long storedSize = uint32();
		if (storedCrc != crc.getValue() || storedSize != (count & UINT32_MASK)) {
			throw new Violation(Refusal.INVALID_GZIP);
		}
		// then the end of the source: a second member or any trailing byte is refused
		if (inPos < inLen || fill()) throw new Violation(Refusal.INVALID_GZIP);
	}

	private long uint32() throws IOException {
		return (long) next() | ((long) next() << 8) | ((long) next() << 16) | ((long) next() << 24);
	}

	private void skip(int bytes) throws IOException {
		for (int i = 0; i < bytes; i++) next();
	}

	private void skipZeroTerminated() throws IOException {
		while (0 != next()) {
			// a header string, skipped
		}
	}

	/** The next byte of the source; the end of the source here is a truncated member. */
	private int next() throws IOException {
		if (inPos == inLen && !fill()) throw new Violation(Refusal.INVALID_GZIP);
		return in[inPos++] & 0xff;
	}

	/** Refills the input buffer when it is used up; false at the end of the source. */
	private boolean fill() throws IOException {
		if (inPos < inLen) return true;
		int n = source.read(in, 0, in.length);
		if (n <= 0) return false;
		inPos = 0;
		inLen = n;
		return true;
	}
}
