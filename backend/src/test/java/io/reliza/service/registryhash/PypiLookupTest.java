/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.RegistryHashState;

/**
 * FDAW-168 T-3, PyPI (built as FDAW-207): one file or the {@code file_name} one is downloaded from the files base and
 * its SHA-256 must equal {@code digests.sha256}; several files and no qualifier is AMBIGUOUS with no file request.
 */
class PypiLookupTest extends LookupTestBase {

	static final String JSON = "/pypi/pypi/foo/1.0/json";

	String entry(String filename, byte[] file) {
		return "{\"filename\":\"" + filename + "\",\"url\":\"" + stub.base() + "/files/ab/" + filename
				+ "\",\"digests\":{\"md5\":\"00\",\"sha256\":\"" + RegistryStub.hex("SHA-256", file) + "\"}}";
	}

	@Test
	void aTheOnlyFileIsFound() {
		byte[] file = bytes(2048);
		stub.on(JSON, RegistryStub.json("{\"urls\":[" + entry("foo-1.0.tar.gz", file) + "]}"))
				.on("/files/ab/foo-1.0.tar.gz", RegistryStub.ok(file));
		found(look(new PypiLookup(), "pkg:pypi/foo@1.0"), file, "foo-1.0.tar.gz");
	}

	@Test
	void bADifferentFileIsAMismatch() {
		byte[] file = bytes(2048);
		stub.on(JSON, RegistryStub.json("{\"urls\":[" + entry("foo-1.0.tar.gz", file) + "]}"))
				.on("/files/ab/foo-1.0.tar.gz", RegistryStub.ok(bytes(2048)));
		state(RegistryHashState.MISMATCH, look(new PypiLookup(), "pkg:pypi/foo@1.0"));
	}

	@Test
	void cNoSha256IsFailed() {
		stub.on(JSON, RegistryStub.json("{\"urls\":[{\"filename\":\"foo-1.0.tar.gz\",\"url\":\"" + stub.base()
				+ "/files/ab/foo-1.0.tar.gz\",\"digests\":{\"md5\":\"00\"}}]}"));
		state(RegistryHashState.FAILED, look(new PypiLookup(), "pkg:pypi/foo@1.0"));
		assertEquals(List.of(JSON), stub.paths());
	}

	@Test
	void dThreeFilesAndNoQualifierAreAmbiguousAndTheQualifierPicksOne() {
		byte[] whl = bytes(100);
		String urls = "{\"urls\":[" + entry("foo-1.0.tar.gz", bytes(10)) + "," + entry("foo-1.0-py3-none-any.whl", whl)
				+ "," + entry("foo-1.0.zip", bytes(10)) + "]}";
		stub.on(JSON, RegistryStub.json(urls)).on("/files/ab/foo-1.0-py3-none-any.whl", RegistryStub.ok(whl));
		LookupOutcome o = look(new PypiLookup(), "pkg:pypi/foo@1.0");
		state(RegistryHashState.AMBIGUOUS, o);
		assertEquals(3, o.fileCount());
		assertEquals(List.of(JSON), stub.paths(), "no request for files");

		found(look(new PypiLookup(), "pkg:pypi/foo@1.0?file_name=foo-1.0-py3-none-any.whl"), whl,
				"foo-1.0-py3-none-any.whl");
		state(RegistryHashState.NOT_FOUND, look(new PypiLookup(), "pkg:pypi/foo@1.0?file_name=foo-1.0-cp312.whl"));
	}

	@Test
	void eA404IsNotFound() {
		state(RegistryHashState.NOT_FOUND, look(new PypiLookup(), "pkg:pypi/foo@1.0"));
	}

	@Test
	void aFileUrlOutsideTheFilesBaseIsRefused() {
		byte[] file = bytes(10);
		stub.on(JSON, RegistryStub.json("{\"urls\":[{\"filename\":\"foo-1.0.tar.gz\",\"url\":\"" + stub.base()
				+ "/pypi/foo-1.0.tar.gz\",\"digests\":{\"sha256\":\"" + RegistryStub.hex("SHA-256", file) + "\"}}]}"));
		state(RegistryHashState.FAILED, look(new PypiLookup(), "pkg:pypi/foo@1.0"));
		assertEquals(List.of(JSON), stub.paths());
	}
}
