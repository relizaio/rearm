/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * FDAW-168 T-8, the per-registry failure streak and interrupts (built as FDAW-207, rounds 3 and 4; architecture 3.3
 * and 3.5, threat model 9). Each failure kind of the FDAW-207 notes-4 table that reaches the drain has a case here:
 * a FAILED caused by the registry's answer counts toward the 5-in-a-row pause, including a file URL or file name the
 * registry returned that ReARM refuses (T-5); ReARM refusing what it built from the key, or an error of ReARM's
 * before any answer, neither counts nor resets (T-4); an interrupt stops the drain and leaves the row in flight and
 * every row after it as they were (T-6).
 */
class RegistryHashBreakerIntegrationTest extends RegistryHashFetchTestBase {

	/** Package {@code i}'s version document names {@code tarball} (a path under the stub, or any text). */
	void tarball(int i, String tarball) {
		stub.on(doc(i), RegistryStub.json(RegistryStub.npmVersion(tarball,
				RegistryStub.sri("sha512", "SHA-512", LookupTestBase.bytes(10)), null)));
	}

	/** Package {@code i}'s version document names a tarball {@code RegistryUrls.check} refuses. */
	void refusedTarball(int i) {
		tarball(i, stub.base() + "/npm/x/-/../../other/y.tgz");
	}

	/** Package {@code i} answers 500. */
	void serverError(int i) {
		stub.on(doc(i), RegistryStub.status(500, Map.of()));
	}

	/** The npm lookup, except for the packages in {@code names}, which {@code odd} looks up instead. */
	void lookupFor(Set<String> names, RegistryLookup odd) {
		fetcher.lookups = e -> e == Ecosystem.NPM ? (key, ex) -> names.contains(key.name()) ? odd.lookUp(key, ex)
				: new NpmLookup().lookUp(key, ex) : RegistryLookup.of(e);
	}

	/** Runs one drain on a thread of its own; the result says what it returned and whether it ended interrupted. */
	record Interrupted(int written, boolean interruptStatus) {}

	Interrupted drainInterrupted(CountDownLatch interruptWhen) throws Exception {
		AtomicInteger written = new AtomicInteger(Integer.MIN_VALUE);
		AtomicBoolean status = new AtomicBoolean();
		Thread t = new Thread(() -> {
			written.set(schedulingService.drainRegistryHashes());
			status.set(Thread.currentThread().isInterrupted());
		}, "registry-hashes-test");
		t.start();
		assertTrue(interruptWhen.await(20, TimeUnit.SECONDS), "the drain reached the point to interrupt");
		t.interrupt();
		t.join(20_000);
		assertFalse(t.isAlive(), "the drain ended");
		return new Interrupted(written.get(), status.get());
	}

	void untouched(int from, int to) {
		for (int i = from; i <= to; i++) {
			Map<String, Object> r = row(i);
			assertEquals("PENDING", r.get("state"), "row " + i);
			assertEquals(0, r.get("attempts"), "row " + i);
			assertEquals(Boolean.TRUE, r.get("due"), "row " + i);
		}
	}

	// ------------------------------------------------------------------ registry failures count (T-5)

	/**
	 * T-5: a file URL or file name the registry returned that ReARM refuses is the registry failing. Five npm version
	 * documents in a row naming such a tarball (off the base, a path parameter, an encoded separator, not a URL, a
	 * file name over 255 characters) pause npm; the next row stays due with no request.
	 */
	@Test
	void aFiveRefusedReturnedTarballsPauseTheRegistry() {
		tarball(1, stub.base() + "/npm/x/-/../../other/y.tgz");
		tarball(2, stub.base() + "/npm/x/-/..;/..;/other/y.tgz");
		tarball(3, stub.base() + "/npm/x/-/a%2Fb.tgz");
		tarball(4, stub.base() + "/npm/x/-/not a url.tgz");
		tarball(5, stub.base() + "/npm/x/-/" + "a".repeat(300) + ".tgz");
		good(6);
		queue(1, 6);
		assertEquals(5, drain(), "the fifth refused answer pauses npm");
		for (int i = 1; i <= 5; i++) {
			assertEquals("FAILED", state(i), "row " + i);
			assertEquals(1, row(i).get("attempts"));
		}
		assertTrue(fetcher.paused(Ecosystem.NPM));
		untouched(6, 6);
		assertEquals(List.of(doc(1), doc(2), doc(3), doc(4), doc(5)), stub.paths(), "no tarball is ever asked for");
	}

	/** T-5, pypi: five JSON answers in a row whose {@code urls[].url} is off the files base pause pypi. */
	@Test
	void bFiveRefusedReturnedPypiUrlsPauseTheRegistry() {
		List<RegistryHashKey> keys = new ArrayList<>();
		for (int i = 1; i <= 6; i++) {
			String n = name(i);
			keys.add(RegistryHashKey.ofPurl("pkg:pypi/" + n + "@1.0", List.of(), RegistryHosts.defaults())
					.orElseThrow());
			byte[] file = LookupTestBase.bytes(16);
			stub.on("/pypi/pypi/" + n + "/1.0/json", RegistryStub.json("{\"urls\":[{\"filename\":\"" + n
					+ "-1.0.tar.gz\",\"url\":\"" + stub.base() + "/elsewhere/" + n + "-1.0.tar.gz\",\"digests\":"
					+ "{\"sha256\":\"" + RegistryStub.hex("SHA-256", file) + "\"}}]}"));
		}
		assertEquals(6, registryHashService.enqueue(keys));
		for (int i = 1; i <= 6; i++) {
			jdbc.update("UPDATE rearm.registry_hashes SET next_attempt_at = now() - make_interval(secs => ?)"
					+ " WHERE lookup_key = ?", 100 - i, keys.get(i - 1).lookupKey());
		}
		assertEquals(5, drain());
		assertTrue(fetcher.paused(Ecosystem.PYPI));
		assertEquals("PENDING", jdbc.queryForObject("SELECT state FROM rearm.registry_hashes WHERE lookup_key = ?",
				String.class, keys.get(5).lookupKey()));
		assertFalse(stub.paths().stream().anyMatch(p -> p.startsWith("/elsewhere/")));
	}

	/** 3.5: five registry failures in a row pause the registry, and a success between them resets the streak. */
	@Test
	void cASuccessResetsTheStreakAndFiveFailuresPause() {
		for (int i = 1; i <= 4; i++) serverError(i);
		good(5);
		for (int i = 6; i <= 10; i++) serverError(i);
		good(11);
		queue(1, 11);
		assertEquals(10, drain(), "four failures, a success, then five failures");
		assertEquals("FOUND", state(5));
		assertTrue(fetcher.paused(Ecosystem.NPM));
		untouched(11, 11);
	}

	// ------------------------------------------------------------------ ReARM's own refusals and errors (T-4)

	/**
	 * r3 T-4, kept: ReARM refusing what it built from the key (here a built URL refused before its request) neither
	 * counts nor resets. Six in a row leave npm unpaused; then four 500s, a built refusal and a fifth 500 pause it.
	 */
	@Test
	void dABuiltRefusalNeitherCountsNorResets() {
		Set<String> refused = Set.of(name(1), name(2), name(3), name(4), name(5), name(6), name(12));
		lookupFor(refused, (key, ex) -> {
			throw RegistryExchanges.Failed.refused("URL refused: built");
		});
		good(7);
		queue(1, 7);
		assertEquals(7, drain(), "no pause after six built refusals");
		for (int i = 1; i <= 6; i++) assertEquals("FAILED", state(i));
		assertEquals("FOUND", state(7));
		assertFalse(fetcher.paused(Ecosystem.NPM));

		for (int i = 8; i <= 11; i++) serverError(i);
		serverError(13);
		good(14);
		queue(8, 14);
		assertEquals(6, drain(), "the fifth registry failure pauses npm; the refusal did not reset the streak");
		for (int i = 8; i <= 13; i++) assertEquals("FAILED", state(i));
		assertTrue(fetcher.paused(Ecosystem.NPM));
		untouched(14, 14);
	}

	/**
	 * An error of ReARM's before any answer was received neither counts nor resets; the same error after an answer
	 * counts, like any answer ReARM cannot use.
	 */
	@Test
	void eAnErrorCountsOnlyAfterAnAnswer() {
		Set<String> before = Set.of(name(1), name(2), name(3), name(4), name(5), name(6));
		Set<String> after = Set.of(name(8), name(9), name(10), name(11), name(12));
		HashSet<String> odd = new HashSet<>(before);
		odd.addAll(after);
		lookupFor(odd, (key, ex) -> {
			if (after.contains(key.name())) {
				RegistryBase base = ex.bases().metadata(Ecosystem.NPM);
				ex.metadata(RegistryUrls.npmVersion(base, key), base, true);
			}
			throw new IllegalStateException("bug");
		});
		good(7);
		queue(1, 7);
		assertEquals(7, drain(), "errors before any answer never pause");
		for (int i = 1; i <= 6; i++) assertEquals("FAILED", state(i));
		assertEquals("FOUND", state(7));
		assertFalse(fetcher.paused(Ecosystem.NPM));

		good(13);
		queue(8, 13);
		assertEquals(5, drain(), "five errors after an answer pause npm");
		assertTrue(fetcher.paused(Ecosystem.NPM));
		untouched(13, 13);
	}

	// ------------------------------------------------------------------ interrupts (T-6)

	/**
	 * T-6: the drain thread interrupted during an exchange. The drain stops at once: the row in flight is left as it
	 * was (PENDING, attempts 0, due), no further row is taken or asked for, nothing counts toward the pause, the
	 * thread keeps its interrupt status and the advisory lock is released. The next drain finishes every row.
	 */
	@Test
	void fAnInterruptDuringAnExchangeStopsTheDrainAndLeavesTheRow() throws Exception {
		good(1);
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch hold = new CountDownLatch(1);
		byte[] file = LookupTestBase.bytes(64);
		String integrity = RegistryStub.sri("sha512", "SHA-512", file);
		stub.on(doc(2), ex -> {
			entered.countDown();
			hold.await(20, TimeUnit.SECONDS);
			RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(2), integrity, null)).respond(ex);
		}).on(tgz(2), RegistryStub.ok(file));
		for (int i = 3; i <= 12; i++) good(i);
		queue(1, 12);
		Interrupted r;
		try {
			r = drainInterrupted(entered);
		} finally {
			hold.countDown();
		}
		assertEquals(1, r.written(), "only the row finished before the interrupt was written");
		assertTrue(r.interruptStatus(), "the interrupt status is kept");
		assertEquals("FOUND", state(1));
		untouched(2, 12);
		assertFalse(fetcher.paused(Ecosystem.NPM));
		assertEquals(List.of(doc(1), tgz(1), doc(2)), stub.paths(), "no request after the interrupt");

		assertEquals(11, drain(), "the lock was released and the next drain finishes the rest");
		for (int i = 2; i <= 12; i++) assertEquals("FOUND", state(i), "row " + i);
		assertEquals(1, row(2).get("attempts"));
	}

	/** T-6: the drain thread interrupted while it waits for the request rate: the same, and no further request. */
	@Test
	void gAnInterruptDuringTheRateWaitStopsTheDrain() throws Exception {
		cfg.setRequestsPerSecond(1);
		for (int i = 1; i <= 6; i++) good(i);
		CountDownLatch askedForDoc = new CountDownLatch(1);
		byte[] file = LookupTestBase.bytes(64);
		String integrity = RegistryStub.sri("sha512", "SHA-512", file);
		stub.on(doc(1), ex -> {
			askedForDoc.countDown();
			RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(1), integrity, null)).respond(ex);
		}).on(tgz(1), RegistryStub.ok(file));
		queue(1, 6);
		Interrupted r = drainInterrupted(askedForDoc);
		assertEquals(0, r.written());
		assertTrue(r.interruptStatus());
		untouched(1, 6);
		assertFalse(fetcher.paused(Ecosystem.NPM));
		assertEquals(List.of(doc(1)), stub.paths(), "the tarball waited for the rate and was never asked for");
	}

	/** T-6: a drain that starts with the interrupt status set takes no row and sends nothing. */
	@Test
	void hADrainAlreadyInterruptedTakesNoRow() throws Exception {
		good(1);
		queue(1, 1);
		AtomicInteger written = new AtomicInteger(Integer.MIN_VALUE);
		AtomicBoolean status = new AtomicBoolean();
		Thread t = new Thread(() -> {
			Thread.currentThread().interrupt();
			written.set(schedulingService.drainRegistryHashes());
			status.set(Thread.currentThread().isInterrupted());
		});
		t.start();
		t.join(20_000);
		assertEquals(0, written.get());
		assertTrue(status.get());
		untouched(1, 1);
		assertTrue(stub.paths().isEmpty());
		assertEquals(1, drain(), "the lock was released");
	}
}
