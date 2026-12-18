/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.RegistryHashState;

/**
 * FDAW-168 T-3, Maven (built as FDAW-207): the file, then {@code .sha1} (required), {@code .sha256} and
 * {@code .sha512} (a 404 ignored); every checksum fetched must equal the file's digest.
 */
class MavenLookupTest extends LookupTestBase {

	static final String PURL = "pkg:maven/org.example/lib@1.0";
	static final String JAR = "/maven2/org/example/lib/1.0/lib-1.0.jar";

	static RegistryStub.Responder sum(String hex) {
		return RegistryStub.ok((hex + "  lib-1.0.jar\n").getBytes(StandardCharsets.US_ASCII));
	}

	@Test
	void aFoundWithSha1Only() {
		byte[] file = bytes(3000);
		stub.on(JAR, RegistryStub.ok(file)).on(JAR + ".sha1", sum(RegistryStub.hex("SHA-1", file)));
		found(look(new MavenLookup(), PURL), file, "lib-1.0.jar");
		assertEquals(List.of(JAR, JAR + ".sha1", JAR + ".sha256", JAR + ".sha512"), stub.paths());
	}

	@Test
	void aFoundWithSha1AndSha512() {
		byte[] file = bytes(3000);
		stub.on(JAR, RegistryStub.ok(file)).on(JAR + ".sha1", sum(RegistryStub.hex("SHA-1", file)))
				.on(JAR + ".sha512", sum(RegistryStub.hex("SHA-512", file)));
		found(look(new MavenLookup(), PURL), file, "lib-1.0.jar");
	}

	@Test
	void aClassifierAndTypeNameTheFile() {
		byte[] file = bytes(30);
		String war = "/maven2/org/example/lib/1.0/lib-1.0-web.war";
		stub.on(war, RegistryStub.ok(file)).on(war + ".sha1", sum(RegistryStub.hex("SHA-1", file)));
		found(look(new MavenLookup(), PURL + "?classifier=web&type=war"), file, "lib-1.0-web.war");
	}

	@Test
	void bMismatchWhenAnyChecksumDiffers() {
		byte[] file = bytes(3000);
		stub.on(JAR, RegistryStub.ok(file)).on(JAR + ".sha1", sum(RegistryStub.hex("SHA-1", file)))
				.on(JAR + ".sha512", sum(RegistryStub.hex("SHA-512", bytes(3))));
		state(RegistryHashState.MISMATCH, look(new MavenLookup(), PURL));
	}

	@Test
	void cASha1404IsFailedAndAnUnreadableChecksumToo() {
		stub.on(JAR, RegistryStub.ok(bytes(10)));
		state(RegistryHashState.FAILED, look(new MavenLookup(), PURL));
		stub.on(JAR + ".sha1", sum("xyz"));
		state(RegistryHashState.FAILED, look(new MavenLookup(), PURL));
	}

	@Test
	void eA404IsNotFound() {
		state(RegistryHashState.NOT_FOUND, look(new MavenLookup(), PURL));
		assertEquals(List.of(JAR), stub.paths());
	}

	@Test
	void fAFileOverTheCapIsTooLarge() {
		cfg.setMaxFileBytes(100);
		stub.on(JAR, RegistryStub.ok(bytes(5000)));
		state(RegistryHashState.TOO_LARGE, look(new MavenLookup(), PURL));
	}

	/**
	 * FDAW-207 r2, T-3: a maven version with {@code +} (3.2 allows it) is built as {@code %2B} and looked up; the file
	 * name stored is the decoded {@code lib-1.0+b.jar}, not FAILED before any request.
	 */
	@Test
	void gAPlusVersionIsLookedUpAndItsFileNameDecoded() {
		byte[] file = bytes(300);
		String jar = "/maven2/org/example/lib/1.0%2Bb/lib-1.0%2Bb.jar";
		stub.on(jar, RegistryStub.ok(file)).on(jar + ".sha1", sum(RegistryStub.hex("SHA-1", file)));
		found(look(new MavenLookup(), "pkg:maven/org.example/lib@1.0%2Bb"), file, "lib-1.0+b.jar");
		assertEquals(List.of(jar, jar + ".sha1", jar + ".sha256", jar + ".sha512"), stub.paths());
	}

	/**
	 * FDAW-207 r3, T-4: should a key ever reach the lookup with a file name over 255 characters (3.2 now gives no such
	 * key, see {@code RegistryHashKeyTest.jAKeyWhoseFileNameWouldPass255CharactersGetsNone}), it is refused before any
	 * request, and the refusal is ReARM's own rule, not the registry failing, so the drain does not count it toward
	 * the registry's 5-in-a-row pause.
	 */
	@Test
	void hAnOverLongFileNameIsARefusalWithNoRequest() {
		RegistryHashKey k = new RegistryHashKey(Ecosystem.MAVEN, "org.example", "a".repeat(200), "1." + "0".repeat(126),
				null);
		RegistryExchanges.Failed f = assertThrows(RegistryExchanges.Failed.class,
				() -> new MavenLookup().lookUp(k, exchanges()));
		assertEquals("file name refused", f.getMessage());
		assertTrue(f.refusal());
		assertTrue(stub.paths().isEmpty());
	}
}
