/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.service.SchedulingService;
import io.reliza.ws.App;
import io.reliza.ws.RelizaConfigProps;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * Shared rig of the drain integration classes (FDAW-168 T-8, built as FDAW-207): the test database, with a local
 * {@link RegistryStub} as the configured mirror of every ecosystem. The configuration is swapped on the one
 * {@link RelizaConfigProps} bean for each case and put back after, so these classes share the plain {@code App}
 * context. Rows due from earlier runs are parked first so a drain takes only this case's rows.
 */
@SpringBootTest(classes = {App.class})
abstract class RegistryHashFetchTestBase {

	@Autowired RelizaConfigProps relizaConfigProps;
	@Autowired RegistryHashService registryHashService;
	@Autowired RegistryHashFetcher fetcher;
	@Autowired SchedulingService schedulingService;
	@Autowired JdbcTemplate jdbc;
	@Autowired DataSource dataSource;

	RegistryStub stub;
	RegistryHashes saved;
	RegistryHashes cfg;
	final String run = "f207" + UUID.randomUUID().toString().substring(0, 6);

	@BeforeEach
	void setUp() throws Exception {
		stub = new RegistryStub();
		saved = relizaConfigProps.getRegistryHashes();
		cfg = stub.config();
		cfg.setRequestsPerSecond(50);
		relizaConfigProps.setRegistryHashes(cfg);
		fetcher.resetGates();
		jdbc.update("UPDATE rearm.registry_hashes SET next_attempt_at = now() + interval '30 days'"
				+ " WHERE next_attempt_at <= now() + interval '1 day' AND state IN ('PENDING', 'NOT_FOUND', 'FAILED')");
	}

	@AfterEach
	void tearDown() {
		relizaConfigProps.setRegistryHashes(saved);
		fetcher.resetGates();
		stub.close();
	}

	// ------------------------------------------------------------------ helpers

	String name(int i) {
		return run + "-" + i;
	}

	String doc(int i) {
		return "/npm/" + name(i) + "/1.0.0";
	}

	String tgz(int i) {
		return "/npm/" + name(i) + "/-/" + name(i) + "-1.0.0.tgz";
	}

	String key(int i) {
		return "npm:" + name(i) + "@1.0.0";
	}

	/** Rows for packages {@code from} to {@code to}, due oldest first in that order. */
	void queue(int from, int to) {
		List<RegistryHashKey> keys = new ArrayList<>();
		for (int i = from; i <= to; i++) {
			keys.add(RegistryHashKey.ofPurl("pkg:npm/" + name(i) + "@1.0.0", List.of(), RegistryHosts.defaults())
					.orElseThrow());
		}
		assertEquals(keys.size(), registryHashService.enqueue(keys));
		for (int i = from; i <= to; i++) {
			jdbc.update("UPDATE rearm.registry_hashes SET next_attempt_at = now() - make_interval(secs => ?)"
					+ " WHERE lookup_key = ?", 100 - i, key(i));
		}
	}

	/** Package {@code i} served well: its version document and tarball, every digest matching. */
	byte[] good(int i) {
		byte[] file = LookupTestBase.bytes(512);
		stub.on(doc(i), RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz(i),
				RegistryStub.sri("sha512", "SHA-512", file), RegistryStub.hex("SHA-1", file))))
				.on(tgz(i), RegistryStub.ok(file));
		return file;
	}

	Map<String, Object> row(int i) {
		return jdbc.queryForMap("SELECT state, attempts, next_attempt_at, record_data::text AS data,"
				+ " next_attempt_at <= now() AS due FROM rearm.registry_hashes WHERE lookup_key = ?", key(i));
	}

	String state(int i) {
		return (String) row(i).get("state");
	}

	int drain() {
		return schedulingService.drainRegistryHashes();
	}

	static Instant at(Object timestamptz) {
		if (timestamptz instanceof Timestamp t) return t.toInstant();
		if (timestamptz instanceof OffsetDateTime o) return o.toInstant();
		throw new AssertionError(String.valueOf(timestamptz));
	}

	static void waitFor(BooleanSupplier cond, String what) {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (!cond.getAsBoolean()) {
			if (System.nanoTime() > end) throw new AssertionError(what);
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				throw new AssertionError(e);
			}
		}
	}

}
