/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Sources of the TPF-282 mutation tests of the unpack step: a source that hands its bytes out in the pieces the test
 * chooses, one that counts how often it was closed, and one that answers every read with zero bytes.
 */
final class CompressedUploadStreams {

	private CompressedUploadStreams() {}

	/** Hands out {@code bytes} in reads of at most {@code first} bytes, then of at most {@code rest} bytes. */
	static final class ChunkedSource extends InputStream {
		private final ByteArrayInputStream in;
		private int next;
		private final int rest;
		private int closed;

		ChunkedSource(byte[] bytes, int first, int rest) {
			this.in = new ByteArrayInputStream(bytes);
			this.next = first;
			this.rest = rest;
		}

		/** A source whose first read ends at {@code split} and whose second read gives everything left. */
		static ChunkedSource splitAt(byte[] bytes, int split) {
			return new ChunkedSource(bytes, split, Integer.MAX_VALUE);
		}

		/** A source that gives {@code chunk} bytes at a time. */
		static ChunkedSource ofChunks(byte[] bytes, int chunk) {
			return new ChunkedSource(bytes, chunk, chunk);
		}

		@Override
		public int read() throws IOException {
			byte[] one = new byte[1];
			int n = read(one, 0, 1);
			return -1 == n ? -1 : one[0] & 0xff;
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			int n = in.read(b, off, Math.min(len, next));
			next = rest;
			return n;
		}

		@Override
		public void close() throws IOException {
			closed++;
			in.close();
		}

		int closed() {
			return closed;
		}
	}

	/** Gives its bytes whole and counts the closes and the bytes read. */
	static final class ClosingSource extends InputStream {
		private final ByteArrayInputStream in;
		private int closed;
		private long read;

		ClosingSource(byte[] bytes) {
			this.in = new ByteArrayInputStream(bytes);
		}

		@Override
		public int read() throws IOException {
			int b = in.read();
			if (b >= 0) read++;
			return b;
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			int n = in.read(b, off, len);
			if (n > 0) read += n;
			return n;
		}

		@Override
		public void close() throws IOException {
			closed++;
			in.close();
		}

		int closed() {
			return closed;
		}

		long bytesRead() {
			return read;
		}
	}

	/** Gives {@code head} whole, then answers every read with zero bytes until {@link #stop()}, then with the end. */
	static final class ZeroAfterSource extends InputStream {
		private final ByteArrayInputStream in;
		private volatile boolean stopped;

		ZeroAfterSource(byte[] head) {
			this.in = new ByteArrayInputStream(head);
		}

		@Override
		public int read() throws IOException {
			return in.read();
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			if (in.available() > 0) return in.read(b, off, len);
			return stopped ? -1 : 0;
		}

		void stop() {
			stopped = true;
		}
	}
}
