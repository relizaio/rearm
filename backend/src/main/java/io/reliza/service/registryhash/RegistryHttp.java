/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import lombok.extern.slf4j.Slf4j;

/**
 * The one HTTP client of the registry lookups (FDAW-168 3.5): no redirect is followed, a 10 s connect timeout, the
 * JVM's proxy settings, a fixed User-Agent. Every exchange is sent asynchronously and waited for against one total
 * deadline that covers the headers and the whole body; past it the exchange is cancelled (which closes the
 * connection) and the call ends with {@link Deadline}. Bodies are read by {@link CappedDigestingSubscriber}.
 */
@Slf4j
public class RegistryHttp {

	public static final String USER_AGENT = "ReARM-Registry-Hashes/1.0 (+https://reliza.io)";
	/** The metadata cap (3.5): 2 MiB. */
	public static final long METADATA_CAP = 2L * 1024 * 1024;

	/** An exchange's answer: its status, its Retry-After header if any, and the body as read. */
	public record Answer(int status, Optional<String> retryAfter, CappedDigestingSubscriber.Body body) {}

	/** The exchange's total deadline passed; it was cancelled. */
	public static final class Deadline extends Exception {
		private static final long serialVersionUID = 1L;
		Deadline(String message) { super(message); }
	}

	private final HttpClient client;

	public RegistryHttp() {
		this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
				.connectTimeout(Duration.ofSeconds(10)).proxy(ProxySelector.getDefault()).build());
	}

	RegistryHttp(HttpClient client) {
		this.client = client;
	}

	/** A metadata GET: the body kept up to {@link #METADATA_CAP}. */
	public Answer metadata(URI uri, Duration deadline) throws Deadline, IOException, InterruptedException {
		return send(uri, deadline, false, METADATA_CAP);
	}

	/** A file GET: the body digested up to {@code cap}. Any status other than 200 keeps no more than the metadata cap. */
	public Answer file(URI uri, Duration deadline, long cap) throws Deadline, IOException, InterruptedException {
		return send(uri, deadline, true, cap);
	}

	private Answer send(URI uri, Duration deadline, boolean file, long cap) throws Deadline, IOException,
			InterruptedException {
		long start = System.nanoTime();
		HttpRequest req = HttpRequest.newBuilder(uri).GET().timeout(deadline).header("User-Agent", USER_AGENT).build();
		CompletableFuture<HttpResponse<CappedDigestingSubscriber.Body>> future = client.sendAsync(req,
				info -> file && 200 == info.statusCode() ? CappedDigestingSubscriber.file(cap)
						: CappedDigestingSubscriber.metadata(METADATA_CAP));
		long remaining = deadline.toNanos() - (System.nanoTime() - start);
		try {
			HttpResponse<CappedDigestingSubscriber.Body> r = future.get(Math.max(1, remaining), TimeUnit.NANOSECONDS);
			return new Answer(r.statusCode(), r.headers().firstValue("Retry-After"), r.body());
		} catch (TimeoutException e) {
			future.cancel(true);
			throw new Deadline((file ? "fileDeadline " : "metadataDeadline ") + deadline);
		} catch (InterruptedException e) {
			// the exchange is cancelled and the interrupt passed on as is (FDAW-207 r4, T-6): the caller leaves the row
			future.cancel(true);
			throw e;
		} catch (ExecutionException e) {
			Throwable cause = null == e.getCause() ? e : e.getCause();
			if (cause instanceof HttpTimeoutException) {
				throw new Deadline((file ? "fileDeadline " : "metadataDeadline ") + deadline);
			}
			throw cause instanceof IOException io ? io : new IOException(cause.getMessage(), cause);
		}
	}
}
