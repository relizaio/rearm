/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * ReARM's own body subscriber for the registry lookups (FDAW-168 3.5): it requests one buffer at a time, counts the
 * bytes, and either digests them (a file: SHA-1, SHA-256, SHA-384 and SHA-512, nothing stored) or keeps them (a
 * metadata answer). Once the count passes the cap it cancels its subscription and completes as too large. No
 * blocking stream is read, so no read outlives the exchange's deadline.
 */
final class CappedDigestingSubscriber implements BodySubscriber<CappedDigestingSubscriber.Body> {

	/** Digest algorithm names, Java's. */
	static final List<String> FILE_ALGORITHMS = List.of("SHA-1", "SHA-256", "SHA-384", "SHA-512");

	/**
	 * What was read: {@code tooLarge} when the cap was passed (then nothing else is set); else the bytes (metadata)
	 * or the hex digests by Java algorithm name (a file), and the byte count.
	 */
	record Body(boolean tooLarge, byte[] bytes, Map<String, String> digests, long count) {}

	private final long cap;
	private final boolean digest;
	private final CompletableFuture<Body> result = new CompletableFuture<>();
	private final Map<String, MessageDigest> digests = new LinkedHashMap<>();
	private final ByteArrayOutputStream buffer;
	private Flow.Subscription subscription;
	private long count;

	private CappedDigestingSubscriber(long cap, boolean digest) {
		this.cap = cap;
		this.digest = digest;
		this.buffer = digest ? null : new ByteArrayOutputStream();
		if (digest) {
			try {
				for (String alg : FILE_ALGORITHMS) digests.put(alg, MessageDigest.getInstance(alg));
			} catch (NoSuchAlgorithmException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	/** Keeps the bytes of a metadata answer up to {@code cap}. */
	static CappedDigestingSubscriber metadata(long cap) {
		return new CappedDigestingSubscriber(cap, false);
	}

	/** Digests a file up to {@code cap}. */
	static CappedDigestingSubscriber file(long cap) {
		return new CappedDigestingSubscriber(cap, true);
	}

	@Override
	public CompletionStage<Body> getBody() {
		return result;
	}

	@Override
	public void onSubscribe(Flow.Subscription s) {
		this.subscription = s;
		s.request(1);
	}

	@Override
	public void onNext(List<ByteBuffer> items) {
		if (result.isDone()) return;
		for (ByteBuffer b : items) {
			int n = b.remaining();
			count += n;
			if (count > cap) {
				subscription.cancel();
				result.complete(new Body(true, null, null, count));
				return;
			}
			if (digest) {
				for (MessageDigest md : digests.values()) md.update(b.duplicate());
			} else {
				byte[] chunk = new byte[n];
				b.get(chunk);
				buffer.write(chunk, 0, n);
			}
		}
		subscription.request(1);
	}

	@Override
	public void onError(Throwable throwable) {
		result.completeExceptionally(throwable);
	}

	@Override
	public void onComplete() {
		if (result.isDone()) return;
		if (digest) {
			Map<String, String> hex = new LinkedHashMap<>();
			digests.forEach((alg, md) -> hex.put(alg, HexFormat.of().formatHex(md.digest())));
			result.complete(new Body(false, null, hex, count));
		} else {
			result.complete(new Body(false, buffer.toByteArray(), null, count));
		}
	}
}
