/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import io.reliza.model.RegistryHashState;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * FDAW-168 T-3 rig (built as FDAW-207): a lookup over canned bodies served by a local {@link RegistryStub} as the
 * configured mirror, through the real HTTP client, with an open gate (no rate limit, no pause).
 */
abstract class LookupTestBase {

	RegistryStub stub;
	RegistryHashes cfg;

	@BeforeEach
	void startStub() throws Exception {
		stub = new RegistryStub();
		cfg = stub.config();
	}

	@AfterEach
	void stopStub() {
		stub.close();
	}

	RegistryExchanges exchanges() {
		return new RegistryExchanges(new RegistryHttp(), RegistryExchanges.OPEN, RegistryBases.of(cfg),
				cfg.getMetadataDeadline(), cfg.getFileDeadline(), cfg.getMaxFileBytes());
	}

	static RegistryHashKey key(String purl) {
		return RegistryHashKey.ofPurl(purl, List.of(), RegistryHosts.defaults()).orElseThrow();
	}

	/** The outcome of a lookup; an exchange's {@code Failed} reads as FAILED, as the drain records it. */
	LookupOutcome look(RegistryLookup lookup, String purl) {
		try {
			return lookup.lookUp(key(purl), exchanges());
		} catch (RegistryExchanges.Failed f) {
			return LookupOutcome.failed(f.getMessage());
		}
	}

	static byte[] bytes(int n) {
		byte[] b = new byte[n];
		ThreadLocalRandom.current().nextBytes(b);
		return b;
	}

	static void found(LookupOutcome o, byte[] file, String fileName) {
		org.junit.jupiter.api.Assertions.assertEquals(RegistryHashState.FOUND, o.state(), o.why());
		org.junit.jupiter.api.Assertions.assertEquals(List.of(
				new io.reliza.model.RegistryHashData.Hash("SHA-256", RegistryStub.hex("SHA-256", file)),
				new io.reliza.model.RegistryHashData.Hash("SHA-512", RegistryStub.hex("SHA-512", file))), o.hashes());
		org.junit.jupiter.api.Assertions.assertEquals(fileName, o.file());
	}

	static void state(RegistryHashState expected, LookupOutcome o) {
		org.junit.jupiter.api.Assertions.assertEquals(expected, o.state(), o.why());
		if (RegistryHashState.FOUND != expected) org.junit.jupiter.api.Assertions.assertNull(o.hashes());
	}

	Duration elapsedSince(long startNanos) {
		return Duration.ofNanos(System.nanoTime() - startNanos);
	}
}
