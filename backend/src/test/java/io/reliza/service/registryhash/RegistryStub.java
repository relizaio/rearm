/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * FDAW-207 tests: a local registry on 127.0.0.1 that serves as the configured mirror of all three ecosystems
 * ({@code /npm}, {@code /pypi}, {@code /files}, {@code /maven2}). Each path answers what a test puts in
 * {@link #on}; an unknown path answers 404. Every request's raw path and arrival time is recorded.
 */
public final class RegistryStub implements AutoCloseable {

	/** One request as the stub saw it. */
	public record Seen(String rawPath, long atMillis) {}

	/** What a path answers. */
	@FunctionalInterface
	public interface Responder {
		void respond(HttpExchange ex) throws Exception;
	}

	private final HttpServer server;
	private final ExecutorService pool = Executors.newCachedThreadPool();
	private final Map<String, Responder> routes = new ConcurrentHashMap<>();
	public final List<Seen> seen = Collections.synchronizedList(new ArrayList<>());
	/** Set when a stalled answer found its connection closed by the client. */
	public final AtomicBoolean sawClose = new AtomicBoolean();
	/** Opened by a test to let a stalled answer go on (then it tries to write and sees the close). */
	public volatile CountDownLatch release = new CountDownLatch(1);

	public RegistryStub() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(pool);
		server.createContext("/", ex -> {
			String raw = ex.getRequestURI().getRawPath();
			seen.add(new Seen(raw, System.currentTimeMillis()));
			Responder r = routes.get(raw);
			try {
				if (null == r) {
					ex.sendResponseHeaders(404, -1);
				} else {
					r.respond(ex);
				}
			} catch (Exception e) {
				// a closed connection while answering: what the stall tests look for
			} finally {
				ex.close();
			}
		});
		server.start();
	}

	public String base() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	/** The configuration that points every ecosystem at this stub, the feature on. */
	public RegistryHashes config() {
		RegistryHashes c = new RegistryHashes();
		c.setEnabled(true);
		c.setNpmUrl(base() + "/npm");
		c.setPypiUrl(base() + "/pypi");
		c.setPypiFilesUrl(base() + "/files");
		c.setMavenUrl(base() + "/maven2");
		return c;
	}

	public RegistryStub on(String rawPath, Responder r) {
		routes.put(rawPath, r);
		return this;
	}

	public List<String> paths() {
		synchronized (seen) {
			return seen.stream().map(Seen::rawPath).toList();
		}
	}

	@Override
	public void close() {
		release.countDown();
		server.stop(0);
		pool.shutdownNow();
	}

	// ------------------------------------------------------------------ answers

	public static Responder ok(byte[] body) {
		return ex -> {
			ex.sendResponseHeaders(200, body.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(body);
			}
		};
	}

	public static Responder json(String body) {
		return ok(body.getBytes(StandardCharsets.UTF_8));
	}

	public static Responder status(int status, Map<String, String> headers) {
		return ex -> {
			headers.forEach((k, v) -> ex.getResponseHeaders().add(k, v));
			ex.sendResponseHeaders(status, -1);
		};
	}

	/** An answer that waits {@code delayMillis} before it sends anything. */
	public static Responder delayed(long delayMillis, Responder then) {
		return ex -> {
			Thread.sleep(delayMillis);
			then.respond(ex);
		};
	}

	/**
	 * Headers and {@code prefix} bytes, then a stall until {@link #release} opens (at most 20 s); then it keeps
	 * writing until the write fails, which sets {@link #sawClose}.
	 */
	public Responder stallAfter(byte[] prefix) {
		return ex -> {
			ex.sendResponseHeaders(200, 0);
			OutputStream os = ex.getResponseBody();
			os.write(prefix);
			os.flush();
			release.await(20, TimeUnit.SECONDS);
			try {
				for (int i = 0; i < 2000; i++) {
					os.write(new byte[1024]);
					os.flush();
					Thread.sleep(5);
				}
			} catch (IOException closed) {
				sawClose.set(true);
				throw closed;
			}
		};
	}

	/** {@code total} bytes in 64 KiB chunks; {@link #sawClose} set when the client stops reading and closes. */
	public Responder huge(long total) {
		return ex -> {
			ex.sendResponseHeaders(200, 0);
			OutputStream os = ex.getResponseBody();
			byte[] chunk = new byte[65536];
			try {
				for (long sent = 0; sent < total; sent += chunk.length) {
					os.write(chunk);
				}
				os.flush();
			} catch (IOException closed) {
				sawClose.set(true);
				throw closed;
			}
		};
	}

	// ------------------------------------------------------------------ digests

	public static String hex(String alg, byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance(alg).digest(bytes));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	public static String sri(String sriAlg, String javaAlg, byte[] bytes) {
		try {
			return sriAlg + "-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance(javaAlg).digest(bytes));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** An npm version document whose tarball is {@code tarball}, with {@code integrity} and {@code shasum} as given (null leaves one out). */
	public static String npmVersion(String tarball, String integrity, String shasum) {
		StringBuilder sb = new StringBuilder("{\"name\":\"x\",\"dist\":{\"tarball\":\"").append(tarball).append('"');
		if (null != integrity) sb.append(",\"integrity\":\"").append(integrity).append('"');
		if (null != shasum) sb.append(",\"shasum\":\"").append(shasum).append('"');
		return sb.append("}}").toString();
	}
}
