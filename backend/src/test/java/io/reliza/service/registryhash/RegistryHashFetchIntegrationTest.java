/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.RegistryHashState;
import tools.jackson.databind.JsonNode;

/**
 * FDAW-168 T-8 (built as FDAW-207): the drain over the test database, with a local {@link RegistryStub} as the
 * configured mirror of every ecosystem (architecture 3.3, 3.5; threat model 2, 6, 9 and 12). The rig is
 * {@link RegistryHashFetchTestBase}; the failure-streak pause and interrupts are in
 * {@link RegistryHashBreakerIntegrationTest}.
 */
class RegistryHashFetchIntegrationTest extends RegistryHashFetchTestBase {

	// ------------------------------------------------------------------ cases

	@Test
	void aOneTickFoundNotFoundMismatch() throws Exception {
		byte[] file = good(1);
		stub.on(doc(3), RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(3),
				RegistryStub.sri("sha512", "SHA-512", LookupTestBase.bytes(5)), null)))
				.on(tgz(3), RegistryStub.ok(LookupTestBase.bytes(64)));
		queue(1, 3);
		assertEquals(3, drain());

		Map<String, Object> found = row(1);
		assertEquals("FOUND", found.get("state"));
		assertEquals(1, found.get("attempts"));
		JsonNode data = Utils.OM.readTree((String) found.get("data"));
		assertEquals("SHA-256", data.get("hashes").get(0).get("alg").asText());
		assertEquals(RegistryStub.hex("SHA-256", file), data.get("hashes").get(0).get("content").asText());
		assertEquals("SHA-512", data.get("hashes").get(1).get("alg").asText());
		assertEquals(RegistryStub.hex("SHA-512", file), data.get("hashes").get(1).get("content").asText());
		assertEquals(2, data.get("hashes").size());
		assertEquals("npm", data.get("registry").asText());
		assertTrue(data.get("mirror").asBoolean());
		assertEquals(name(1) + "-1.0.0.tgz", data.get("file").asText());
		Instant fetchedAt = Instant.parse(data.get("fetchedAt").asText());
		assertTrue(Duration.between(fetchedAt, Instant.now()).abs().toMinutes() < 2);

		Map<String, Object> notFound = row(2);
		assertEquals("NOT_FOUND", notFound.get("state"));
		assertEquals(1, notFound.get("attempts"));
		Duration wait = Duration.between(Instant.now(), at(notFound.get("next_attempt_at")));
		assertTrue(wait.compareTo(Duration.ofDays(7).minusMinutes(5)) > 0 && wait.compareTo(Duration.ofDays(7)) <= 0,
				"7 days: " + wait);

		Map<String, Object> mismatch = row(3);
		assertEquals("MISMATCH", mismatch.get("state"));
		assertEquals("{}", mismatch.get("data"), "no hash is stored");

		stub.seen.clear();
		assertEquals(0, drain(), "nothing is due again");
		assertTrue(stub.paths().isEmpty());
	}

	@Test
	void bARedirectIsFailedAndItsTargetNeverAsked() {
		stub.on(doc(1), RegistryStub.status(302, Map.of("Location", stub.base() + "/npm/elsewhere")));
		queue(1, 1);
		assertEquals(1, drain());
		Map<String, Object> r = row(1);
		assertEquals("FAILED", r.get("state"));
		assertEquals(1, r.get("attempts"));
		Duration wait = Duration.between(Instant.now(), at(r.get("next_attempt_at")));
		assertTrue(wait.compareTo(Duration.ofMinutes(14)) > 0 && wait.compareTo(Duration.ofMinutes(15)) <= 0,
				"15 min x 2^0: " + wait);
		assertEquals(List.of(doc(1)), stub.paths());
	}

	@Test
	void cA429PausesTheRegistryAndLeavesItsOtherRowsDue() {
		stub.on(doc(1), RegistryStub.status(429, Map.of("Retry-After", "120")));
		good(2);
		good(3);
		queue(1, 3);
		assertEquals(1, drain());
		assertEquals("FAILED", state(1));
		assertTrue(fetcher.paused(Ecosystem.NPM));
		for (int i = 2; i <= 3; i++) {
			assertEquals("PENDING", state(i));
			assertEquals(Boolean.TRUE, row(i).get("due"));
		}
		assertEquals(List.of(doc(1)), stub.paths(), "no further request in that tick");
		assertEquals(0, drain(), "still paused on the next tick");
		assertEquals(List.of(doc(1)), stub.paths());
	}

	@Test
	void dTheRequestRateHolds() {
		cfg.setRequestsPerSecond(2);
		for (int i = 1; i <= 6; i++) good(i);
		queue(1, 6);
		assertEquals(6, drain());
		for (int i = 1; i <= 6; i++) assertEquals("FOUND", state(i));
		List<Long> times;
		synchronized (stub.seen) {
			times = stub.seen.stream().map(RegistryStub.Seen::atMillis).toList();
		}
		assertEquals(12, times.size());
		for (int i = 0; i + 2 < times.size(); i++) {
			assertTrue(times.get(i + 2) - times.get(i) >= 1000, "three requests within a second at " + i + ": " + times);
		}
	}

	@Test
	void eTheInstanceSwitchOffSendsNothing() throws Exception {
		good(1);
		queue(1, 1);
		cfg.setEnabled(false);
		int before = fetcher.drainsStarted();
		schedulingService.handOverRegistryHashDrain();
		Thread.sleep(500);
		assertEquals(before, fetcher.drainsStarted(), "no hand-over");
		assertEquals(0, drain());
		assertTrue(stub.paths().isEmpty());
		assertEquals("PENDING", state(1));
	}

	@Test
	void fOnlyTheLockHolderFetches() throws Exception {
		good(1);
		queue(1, 1);
		try (Connection other = dataSource.getConnection(); Statement st = other.createStatement()) {
			other.setAutoCommit(true);
			st.execute("SELECT pg_advisory_lock(59)");
			assertEquals(-1, drain(), "another holder: the drain ends");
			assertTrue(stub.paths().isEmpty());
			assertEquals("PENDING", state(1));
			st.execute("SELECT pg_advisory_unlock(59)");
		}
		assertEquals(1, drain());
		assertEquals("FOUND", state(1));
	}

	@Test
	void gTheTickBudgetEndsTheDrainAndTheNextContinues() {
		cfg.setTickBudget(Duration.ofSeconds(2));
		for (int i = 1; i <= 10; i++) {
			byte[] file = LookupTestBase.bytes(64);
			stub.on(doc(i), RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(i),
					RegistryStub.sri("sha512", "SHA-512", file), null)))
					.on(tgz(i), RegistryStub.delayed(1000, RegistryStub.ok(file)));
		}
		queue(1, 10);
		int first = drain();
		assertTrue(first >= 1 && first <= 3, "budget plus the row in flight: " + first);
		int pending = 0;
		for (int i = 1; i <= 10; i++) {
			if ("PENDING".equals(state(i))) {
				pending++;
				assertEquals(Boolean.TRUE, row(i).get("due"));
			}
		}
		assertEquals(10 - first, pending);
		int second = drain();
		assertTrue(second >= 1, "the lock was released and the next drain goes on: " + second);
		int found = 0;
		for (int i = 1; i <= 10; i++) if ("FOUND".equals(state(i))) found++;
		assertEquals(first + second, found);
	}

	@Test
	void hAStallAfterTheHeadersFailsThatRowAndTheDrainGoesOn() {
		cfg.setMetadataDeadline(Duration.ofSeconds(1));
		stub.on(doc(1), stub.stallAfter(new byte[0]));
		good(2);
		queue(1, 2);
		long t0 = System.nanoTime();
		assertEquals(2, drain());
		assertTrue(Duration.ofNanos(System.nanoTime() - t0).compareTo(Duration.ofSeconds(10)) < 0);
		Map<String, Object> r = row(1);
		assertEquals("FAILED", r.get("state"));
		assertEquals(1, r.get("attempts"));
		assertEquals("{}", r.get("data"));
		assertEquals("FOUND", state(2));
	}

	@Test
	void iTheDrainRunsOnItsOwnThreadOneAtATime() throws Exception {
		CountDownLatch hold = new CountDownLatch(1);
		CountDownLatch entered = new CountDownLatch(1);
		byte[] file = LookupTestBase.bytes(64);
		stub.on(doc(1), RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(1),
				RegistryStub.sri("sha512", "SHA-512", file), null)))
				.on(tgz(1), ex -> {
					entered.countDown();
					hold.await(20, TimeUnit.SECONDS);
					RegistryStub.ok(file).respond(ex);
				});
		queue(1, 1);
		int before = fetcher.drainsStarted();
		schedulingService.handOverRegistryHashDrain();
		assertTrue(entered.await(20, TimeUnit.SECONDS), "the drain reached the file");
		schedulingService.handOverRegistryHashDrain();
		hold.countDown();
		waitFor(() -> "FOUND".equals(state(1)), "the drain finished");
		Thread.sleep(300);
		assertEquals(before + 1, fetcher.drainsStarted(), "the second hand-over was discarded");
		assertNotNull(fetcher.lastDrainThread());
		assertTrue(fetcher.lastDrainThread().startsWith("registry-hashes-"), fetcher.lastDrainThread());
		waitFor(() -> -1 != drain(), "the executor's drain released the lock");
	}

	@Test
	void jAReturnedTarballOffTheBaseFailsWithNoRequestButTheVersionDocument() {
		byte[] file = LookupTestBase.bytes(10);
		String integrity = RegistryStub.sri("sha512", "SHA-512", file);
		List<String> tarballs = List.of("/npm/x/-/../../other/y.tgz", "/npm/x/-/%2e%2e/y.tgz",
				"/npm/x/-/..;/..;/other/y.tgz");
		for (int i = 1; i <= 3; i++) {
			stub.on(doc(i), RegistryStub.json(RegistryStub.npmVersion(stub.base() + tarballs.get(i - 1), integrity,
					null)));
		}
		queue(1, 3);
		assertEquals(3, drain());
		for (int i = 1; i <= 3; i++) {
			Map<String, Object> r = row(i);
			assertEquals("FAILED", r.get("state"), tarballs.get(i - 1));
			assertEquals(1, r.get("attempts"));
		}
		assertEquals(List.of(doc(1), doc(2), doc(3)), stub.paths());
		assertFalse(stub.paths().stream().anyMatch(p -> p.contains("other") || p.contains("y.tgz")));
	}

	@Test
	void aFailedRowIsNotDueAfterItsEighthAttemptNorANotFoundAfterItsThird() {
		queue(1, 2);
		jdbc.update("UPDATE rearm.registry_hashes SET state = ?, attempts = ? WHERE lookup_key = ?",
				RegistryHashState.FAILED.name(), RegistryHashState.FAILED_MAX_ATTEMPTS, key(1));
		jdbc.update("UPDATE rearm.registry_hashes SET state = ?, attempts = ? WHERE lookup_key = ?",
				RegistryHashState.NOT_FOUND.name(), RegistryHashState.NOT_FOUND_MAX_ATTEMPTS, key(2));
		assertEquals(0, drain());
		assertTrue(stub.paths().isEmpty());
		assertEquals(2, registryHashService.requeue(List.of(key(1), key(2))), "the lookup mutation's reset");
		assertEquals(0, row(1).get("attempts"));
		assertEquals(2, drain());
	}
}
