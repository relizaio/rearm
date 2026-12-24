/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

import io.reliza.model.RegistryHashState;

/**
 * FDAW-168 T-3, npm (built as FDAW-207): FOUND only when every digest the version document publishes equals the
 * served tarball's; MISMATCH, FAILED, NOT_FOUND and TOO_LARGE as architecture 3.5 says; and (round 2, F-3) a peer
 * that stalls after its headers ends FAILED within the deadline plus 1 s, with the connection closed.
 */
class NpmLookupTest extends LookupTestBase {

	static final String PURL = "pkg:npm/left-pad@1.3.0";
	static final String DOC = "/npm/left-pad/1.3.0";
	static final String TGZ = "/npm/left-pad/-/left-pad-1.3.0.tgz";

	String tarball() {
		return stub.base() + TGZ;
	}

	@Test
	void aFoundWithTwoIntegrityEntries() {
		byte[] file = bytes(4096);
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), RegistryStub.sri("sha512", "SHA-512", file)
				+ " " + RegistryStub.sri("sha256", "SHA-256", file), null))).on(TGZ, RegistryStub.ok(file));
		found(look(new NpmLookup(), PURL), file, "left-pad-1.3.0.tgz");
		assertEquals(List.of(DOC, TGZ), stub.paths());
	}

	@Test
	void aFoundWithOnlyShasum() {
		byte[] file = bytes(1000);
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), null, RegistryStub.hex("SHA-1", file))))
				.on(TGZ, RegistryStub.ok(file));
		found(look(new NpmLookup(), PURL), file, "left-pad-1.3.0.tgz");
	}

	@Test
	void aScopedPackageIsRequestedEncodedAndItsTarballUnencoded() {
		byte[] file = bytes(100);
		String tgz = "/npm/@babel/core/-/core-7.24.0.tgz";
		stub.on("/npm/%40babel%2Fcore/7.24.0", RegistryStub.json(RegistryStub.npmVersion(stub.base() + tgz,
				RegistryStub.sri("sha512", "SHA-512", file), RegistryStub.hex("SHA-1", file))))
				.on(tgz, RegistryStub.ok(file));
		found(look(new NpmLookup(), "pkg:npm/%40babel/core@7.24.0"), file, "core-7.24.0.tgz");
	}

	@Test
	void bMismatchWhenOnePublishedDigestDiffers() {
		byte[] file = bytes(500);
		byte[] other = bytes(500);
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), RegistryStub.sri("sha512", "SHA-512", file)
				+ " " + RegistryStub.sri("sha256", "SHA-256", other), null))).on(TGZ, RegistryStub.ok(file));
		state(RegistryHashState.MISMATCH, look(new NpmLookup(), PURL));
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), RegistryStub.sri("sha512", "SHA-512", file),
				RegistryStub.hex("SHA-1", other))));
		state(RegistryHashState.MISMATCH, look(new NpmLookup(), PURL));
	}

	@Test
	void cNothingPublishedIsFailed() {
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), null, null))).on(TGZ, RegistryStub.ok(bytes(1)));
		state(RegistryHashState.FAILED, look(new NpmLookup(), PURL));
		assertEquals(List.of(DOC), stub.paths(), "no tarball request");
		stub.on(DOC, RegistryStub.json("not json"));
		state(RegistryHashState.FAILED, look(new NpmLookup(), PURL));
	}

	@Test
	void eA404IsNotFound() {
		state(RegistryHashState.NOT_FOUND, look(new NpmLookup(), PURL));
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), null, RegistryStub.hex("SHA-1", bytes(1)))));
		state(RegistryHashState.NOT_FOUND, look(new NpmLookup(), PURL));
	}

	@Test
	void aRedirectOrAServerErrorIsFailed() {
		stub.on(DOC, RegistryStub.status(302, Map.of("Location", stub.base() + "/elsewhere")));
		state(RegistryHashState.FAILED, look(new NpmLookup(), PURL));
		stub.on(DOC, RegistryStub.status(500, Map.of()));
		state(RegistryHashState.FAILED, look(new NpmLookup(), PURL));
		assertFalse(stub.paths().contains("/elsewhere"));
	}

	@Test
	void fMetadataOverTwoMebibytesAndAFileOverTheCapAreTooLarge() {
		stub.on(DOC, stub.huge(64L * 1024 * 1024));
		state(RegistryHashState.TOO_LARGE, look(new NpmLookup(), PURL));
		waitFor(() -> stub.sawClose.get(), "the metadata answer was cut off at the cap");

		stub.sawClose.set(false);
		byte[] small = bytes(10);
		cfg.setMaxFileBytes(1024);
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), RegistryStub.sri("sha512", "SHA-512", small),
				null))).on(TGZ, stub.huge(64L * 1024 * 1024));
		state(RegistryHashState.TOO_LARGE, look(new NpmLookup(), PURL));
		waitFor(() -> stub.sawClose.get(), "the file was cut off at the cap");
	}

	@Test
	void gAMetadataAnswerThatStallsAfterItsHeadersEndsWithinTheDeadline() {
		cfg.setMetadataDeadline(Duration.ofSeconds(1));
		cfg.setFileDeadline(Duration.ofSeconds(2));
		stub.on(DOC, stub.stallAfter(new byte[0]));
		long t0 = System.nanoTime();
		LookupOutcome o = look(new NpmLookup(), PURL);
		Duration took = elapsedSince(t0);
		state(RegistryHashState.FAILED, o);
		assertTrue(o.why().contains("metadataDeadline"), o.why());
		assertTrue(took.compareTo(Duration.ofSeconds(2)) < 0, "took " + took);
		stub.release.countDown();
		waitFor(() -> stub.sawClose.get(), "the stub sees the connection closed");
	}

	@Test
	void gAFileThatStallsAfterOneKibibyteEndsWithinTheDeadline() {
		cfg.setMetadataDeadline(Duration.ofSeconds(1));
		cfg.setFileDeadline(Duration.ofSeconds(2));
		byte[] file = bytes(1024);
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball(), RegistryStub.sri("sha512", "SHA-512", file),
				null))).on(TGZ, stub.stallAfter(file));
		long t0 = System.nanoTime();
		LookupOutcome o = look(new NpmLookup(), PURL);
		Duration took = elapsedSince(t0);
		state(RegistryHashState.FAILED, o);
		assertTrue(o.why().contains("fileDeadline"), o.why());
		assertTrue(took.compareTo(Duration.ofSeconds(3)) < 0, "took " + took);
		stub.release.countDown();
		waitFor(() -> stub.sawClose.get(), "the stub sees the connection closed");
	}

	@Test
	void jAReturnedTarballOffTheBaseIsNeverRequested() {
		byte[] file = bytes(10);
		String integrity = RegistryStub.sri("sha512", "SHA-512", file);
		for (String t : List.of(stub.base() + "/npm/x/-/../../other/y.tgz", stub.base() + "/npm/x/-/%2e%2e/y.tgz",
				stub.base() + "/npm/x/-/..;/..;/other/y.tgz", "http://localhost:1/npm/x.tgz",
				stub.base() + "/other/x.tgz")) {
			stub.seen.clear();
			stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(t, integrity, null)));
			state(RegistryHashState.FAILED, look(new NpmLookup(), PURL));
			assertEquals(List.of(DOC), stub.paths(), t);
		}
	}

	static void waitFor(BooleanSupplier cond, String what) {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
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
