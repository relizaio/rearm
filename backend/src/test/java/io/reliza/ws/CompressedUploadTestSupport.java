/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.springframework.mock.web.MockMultipartFile;

/**
 * Builders shared by the TPF-281 tests of the unpack step: gzip members with chosen header fields, generated JSON text
 * of an exact size, and files and streams that count how they were read.
 */
final class CompressedUploadTestSupport {

	static final int FTEXT = 0x01;
	static final int FHCRC = 0x02;
	static final int FEXTRA = 0x04;
	static final int FNAME = 0x08;
	static final int FCOMMENT = 0x10;

	private CompressedUploadTestSupport() {}

	/** {@code data} as one gzip member, as java.util.zip writes it (no optional header field). */
	static byte[] gzip(byte[] data) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
				gz.write(data);
			}
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** One member with the given flags and optional header fields, the deflate data, and a correct trailer. */
	static byte[] member(int flags, byte[] extra, String name, String comment, byte[] data) {
		ByteArrayOutputStream header = new ByteArrayOutputStream();
		header.writeBytes(new byte[] { 0x1f, (byte) 0x8b, 8, (byte) flags, 0, 0, 0, 0, 0, (byte) 0xff });
		if (0 != (flags & FEXTRA)) {
			header.write(extra.length & 0xff);
			header.write((extra.length >> 8) & 0xff);
			header.writeBytes(extra);
		}
		if (0 != (flags & FNAME)) {
			header.writeBytes(name.getBytes(StandardCharsets.ISO_8859_1));
			header.write(0);
		}
		if (0 != (flags & FCOMMENT)) {
			header.writeBytes(comment.getBytes(StandardCharsets.ISO_8859_1));
			header.write(0);
		}
		if (0 != (flags & FHCRC)) {
			CRC32 crc = new CRC32();
			crc.update(header.toByteArray());
			long v = crc.getValue();
			header.write((int) (v & 0xff));
			header.write((int) ((v >> 8) & 0xff));
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(header.toByteArray());
		out.writeBytes(deflate(data));
		CRC32 crc = new CRC32();
		crc.update(data);
		writeUint32(out, crc.getValue());
		writeUint32(out, data.length);
		return out.toByteArray();
	}

	/** Raw deflate data (no zlib or gzip framing). */
	static byte[] deflate(byte[] data) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
			try (DeflaterOutputStream d = new DeflaterOutputStream(out, deflater)) {
				d.write(data);
			} finally {
				deflater.end();
			}
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	static void writeUint32(ByteArrayOutputStream out, long v) {
		for (int i = 0; i < 4; i++) out.write((int) ((v >> (8 * i)) & 0xff));
	}

	/** A gzip member of {@code zeros} zero bytes, written by streaming (never holding the unpacked bytes). */
	static byte[] gzipOfZeros(long zeros) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (GZIPOutputStream gz = new GZIPOutputStream(out, 64 * 1024)) {
				byte[] chunk = new byte[64 * 1024];
				for (long written = 0; written < zeros; written += chunk.length) {
					gz.write(chunk, 0, (int) Math.min(chunk.length, zeros - written));
				}
			}
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Valid JSON text of exactly {@code bytes} bytes (at least 16): an array of small component objects, padded with
	 * spaces. Deterministic for a given size and seed.
	 */
	static byte[] json(int bytes, long seed) {
		Random random = new Random(seed);
		StringBuilder sb = new StringBuilder("[");
		int i = 0;
		while (true) {
			String item = (i > 0 ? "," : "") + "{\"name\":\"lib-" + i + "\",\"version\":\"" + random.nextInt(100) + "."
					+ random.nextInt(100) + "\"}";
			if (sb.length() + item.length() + 1 > bytes) break;
			sb.append(item);
			i++;
		}
		while (sb.length() < bytes - 1) sb.append(' ');
		sb.append(']');
		return sb.toString().getBytes(StandardCharsets.US_ASCII);
	}

	/** {@code bytes} bytes of seeded random data: incompressible, so its gzip is slightly larger than itself. */
	static byte[] random(int bytes, long seed) {
		byte[] b = new byte[bytes];
		new Random(seed).nextBytes(b);
		return b;
	}

	/** A source that counts the bytes read from it. */
	static final class CountingInputStream extends FilterInputStream {
		private long read;

		CountingInputStream(InputStream in) {
			super(in);
		}

		CountingInputStream(byte[] bytes) {
			this(new ByteArrayInputStream(bytes));
		}

		@Override
		public int read() throws IOException {
			int b = super.read();
			if (b >= 0) read++;
			return b;
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			int n = super.read(b, off, len);
			if (n > 0) read += n;
			return n;
		}

		long count() {
			return read;
		}
	}

	/** A file part that counts how often its content was opened and how many bytes were read from it. */
	static final class TrackedFile extends MockMultipartFile {
		private final AtomicInteger opened = new AtomicInteger();
		private long bytesRead;

		TrackedFile(String name, String originalFilename, String contentType, byte[] content) {
			super(name, originalFilename, contentType, content);
		}

		@Override
		public InputStream getInputStream() throws IOException {
			opened.incrementAndGet();
			return new FilterInputStream(super.getInputStream()) {
				@Override
				public int read() throws IOException {
					int b = super.read();
					if (b >= 0) bytesRead++;
					return b;
				}

				@Override
				public int read(byte[] b, int off, int len) throws IOException {
					int n = super.read(b, off, len);
					if (n > 0) bytesRead += n;
					return n;
				}
			};
		}

		@Override
		public byte[] getBytes() throws IOException {
			opened.incrementAndGet();
			return super.getBytes();
		}

		@Override
		public void transferTo(File dest) throws IOException {
			opened.incrementAndGet();
			super.transferTo(dest);
		}

		int opened() {
			return opened.get();
		}

		long bytesRead() {
			return bytesRead;
		}
	}

	/** Copies a stream fully, for tests that read a view more than once. */
	static byte[] readAll(InputStream in) throws IOException {
		try (in) {
			return in.readAllBytes();
		}
	}
}
