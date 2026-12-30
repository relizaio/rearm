/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.reliza.service.registryhash.RegistryExchanges.Failed;

/**
 * FDAW-207 r4 (FDAW-168 3.3, 3.5): the kind of each FAILED a lookup or an exchange ends with, as the notes-4
 * failure-kind table lists them. What the registry returned and ReARM refuses (npm {@code dist.tarball}, pypi
 * {@code urls[].url}, the file name of either) is the registry failing (T-5); what ReARM built from the key and
 * refuses is a {@link Failed#refusal()} (T-4); an interrupt is {@link Failed#interrupted()} with the interrupt
 * status kept (T-6).
 */
class RegistryFailureKindTest extends LookupTestBase {

	static final String DOC = "/npm/foo/1.0.0";

	@AfterEach
	void clearInterrupt() {
		Thread.interrupted();
	}

	static void registry(Failed f) {
		assertFalse(f.refusal(), f.getMessage());
		assertFalse(f.interrupted(), f.getMessage());
	}

	Failed npmWithTarball(String tarball) {
		stub.on(DOC, RegistryStub.json(RegistryStub.npmVersion(tarball,
				RegistryStub.sri("sha512", "SHA-512", bytes(10)), null)));
		return assertThrows(Failed.class, () -> new NpmLookup().lookUp(key("pkg:npm/foo@1.0.0"), exchanges()));
	}

	@Test
	void aARefusedReturnedTarballIsTheRegistryFailing() {
		for (String t : List.of(stub.base() + "/npm/x/-/../../other/y.tgz", stub.base() + "/npm/x/-/..;/y.tgz",
				stub.base() + "/npm/x/-/a%2Fb.tgz", "https://elsewhere.example/x.tgz")) {
			Failed f = npmWithTarball(t);
			assertTrue(f.getMessage().startsWith("URL refused: "), f.getMessage());
			registry(f);
		}
		assertFalse(stub.paths().stream().anyMatch(p -> !DOC.equals(p)), "no tarball is asked for");
	}

	@Test
	void bAReturnedTarballThatIsNotAUrlIsTheRegistryFailing() {
		Failed f = npmWithTarball(stub.base() + "/npm/x/-/not a url.tgz");
		assertEquals("URL refused: not a URL (step 1)", f.getMessage());
		registry(f);
	}

	@Test
	void cAReturnedFileNameRefusedIsTheRegistryFailing() {
		Failed f = npmWithTarball(stub.base() + "/npm/x/-/" + "a".repeat(300) + ".tgz");
		assertEquals("file name refused", f.getMessage());
		registry(f);
		assertEquals(List.of(DOC), stub.paths());
	}

	@Test
	void dARefusedReturnedPypiUrlIsTheRegistryFailing() {
		byte[] file = bytes(16);
		stub.on("/pypi/pypi/foo/1.0/json", RegistryStub.json("{\"urls\":[{\"filename\":\"foo-1.0.tar.gz\",\"url\":\""
				+ stub.base() + "/elsewhere/foo-1.0.tar.gz\",\"digests\":{\"sha256\":\""
				+ RegistryStub.hex("SHA-256", file) + "\"}}]}"));
		Failed f = assertThrows(Failed.class, () -> new PypiLookup().lookUp(key("pkg:pypi/foo@1.0"), exchanges()));
		assertTrue(f.getMessage().startsWith("URL refused: "), f.getMessage());
		registry(f);
	}

	@Test
	void eTheSameUrlRefusedIsAReARMRefusalWhenBuiltAndTheRegistryFailingWhenReturned() {
		RegistryBase base = RegistryBases.of(cfg).metadata(Ecosystem.NPM);
		URI bad = URI.create(stub.base() + "/npm/x/../y");
		Failed built = assertThrows(Failed.class, () -> exchanges().metadata(bad, base, true));
		assertTrue(built.refusal());
		assertFalse(built.interrupted());
		Failed returned = assertThrows(Failed.class, () -> exchanges().file(bad, base, false));
		registry(returned);
		assertTrue(stub.paths().isEmpty());
	}

	@Test
	void gAnInterruptBeforeTheRequestSendsNothingAndKeepsTheStatus() {
		stub.on(DOC, RegistryStub.ok(bytes(4)));
		RegistryBase base = RegistryBases.of(cfg).metadata(Ecosystem.NPM);
		URI uri = RegistryUrls.npmVersion(base, key("pkg:npm/foo@1.0.0"));
		Thread.currentThread().interrupt();
		Failed f = assertThrows(Failed.class, () -> exchanges().metadata(uri, base, true));
		assertTrue(f.interrupted());
		assertFalse(f.refusal());
		assertTrue(Thread.interrupted(), "the interrupt status is kept");
		assertTrue(stub.paths().isEmpty());
	}

	@Test
	void hAnInterruptDuringTheRateWaitIsAnInterrupt() {
		RegistryExchanges.Gate interrupting = new RegistryExchanges.Gate() {
			@Override public void beforeRequest() throws InterruptedException { throw new InterruptedException(); }
			@Override public void pause(Duration d) {}
		};
		RegistryExchanges ex = new RegistryExchanges(new RegistryHttp(), interrupting, RegistryBases.of(cfg),
				cfg.getMetadataDeadline(), cfg.getFileDeadline(), cfg.getMaxFileBytes());
		RegistryBase base = ex.bases().metadata(Ecosystem.NPM);
		Failed f = assertThrows(Failed.class,
				() -> ex.metadata(RegistryUrls.npmVersion(base, key("pkg:npm/foo@1.0.0")), base, true));
		assertTrue(f.interrupted());
		assertTrue(Thread.interrupted(), "the interrupt status is set again");
		assertTrue(stub.paths().isEmpty());
		assertEquals(0, ex.answers());
	}

	@Test
	void iAnswersAreCountedPerLookup() throws Exception {
		stub.on(DOC, RegistryStub.status(404, Map.of()));
		RegistryExchanges ex = exchanges();
		RegistryBase base = ex.bases().metadata(Ecosystem.NPM);
		assertEquals(0, ex.answers());
		ex.metadata(RegistryUrls.npmVersion(base, key("pkg:npm/foo@1.0.0")), base, true);
		assertEquals(1, ex.answers());
	}
}
