/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.service.SupportBomInjector;
import io.reliza.ws.RelizaConfigProps.RegistryHashes;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-168 T-1 (built as FDAW-207): which nodes get a registry lookup key, and which key (architecture 3.2), against
 * the public defaults plus a configured npm mirror {@code npm.mirror.example} (threat model 1 and 7).
 */
class RegistryHashKeyTest {

	static final RegistryHosts HOSTS;
	static {
		RegistryHashes c = new RegistryHashes();
		c.setNpmUrl("https://npm.mirror.example/repository/npm");
		HOSTS = RegistryHosts.of(RegistryBases.of(c));
	}

	static Optional<String> key(String purl) {
		return key(purl, List.of());
	}

	static Optional<String> key(String purl, List<String> skip) {
		return RegistryHashKey.ofPurl(purl, skip, HOSTS).map(RegistryHashKey::lookupKey);
	}

	static ObjectNode node(String purl) {
		return Utils.OM.createObjectNode().put("type", "library").put("name", "n").put("purl", purl);
	}

	@Test
	void aKeysOfNpmPurls() {
		assertEquals(Optional.of("npm:left-pad@1.3.0"), key("pkg:npm/left-pad@1.3.0"));
		assertEquals(Optional.of("npm:@babel/core@7.24.0"), key("pkg:npm/%40babel/core@7.24.0"));
		assertEquals(Optional.of("npm:left-pad@1.3.0"),
				RegistryHashKey.of(node("pkg:npm/left-pad@1.3.0"), List.of(), HOSTS).map(RegistryHashKey::lookupKey));
	}

	@Test
	void bAHashedNodeTheRootAndAnOwnEntryGetNone() {
		ObjectNode hashed = node("pkg:npm/left-pad@1.3.0");
		hashed.putArray("hashes").addObject().put("alg", "SHA-256").put("content", "00".repeat(32));
		assertTrue(RegistryHashKey.of(hashed, List.of(), HOSTS).isEmpty());
		ObjectNode self = node("pkg:npm/left-pad@1.3.0");
		self.putArray("properties").addObject().put("name", SupportBomInjector.PROP_SELF).put("value", "true");
		assertTrue(RegistryHashKey.of(self, List.of(), HOSTS).isEmpty());
		ObjectNode emptyHashes = node("pkg:npm/left-pad@1.3.0");
		emptyHashes.putArray("hashes");
		assertTrue(RegistryHashKey.of(emptyHashes, List.of(), HOSTS).isPresent(), "an empty hashes array is hashless");

		ObjectNode bom = Utils.OM.createObjectNode();
		ObjectNode root = bom.putObject("metadata").putObject("component");
		root.put("type", "application").put("name", "root").put("purl", "pkg:npm/root-app@1.0.0");
		root.putArray("components").add(node("pkg:npm/child@1.0.0"));
		bom.putArray("components").add(node("pkg:npm/left-pad@1.3.0")).add(hashed).add(self)
				.add(node("pkg:npm/left-pad@1.3.0"));
		assertEquals(List.of("npm:left-pad@1.3.0", "npm:child@1.0.0"),
				RegistryHashKey.keysOf(bom, List.of(), HOSTS).stream().map(RegistryHashKey::lookupKey).toList(),
				"the root is never looked up; its children are; distinct, in document order");
	}

	@Test
	void cOtherTypesAndUnparseablePurlsGetNone() {
		assertTrue(key("pkg:cargo/serde@1.0.0").isEmpty());
		assertTrue(key("pkg:generic/x@1.0.0").isEmpty());
		assertTrue(key("not a purl").isEmpty());
		assertTrue(key("pkg:npm").isEmpty());
		ObjectNode noPurl = Utils.OM.createObjectNode().put("name", "x");
		assertTrue(RegistryHashKey.of(noPurl, List.of(), HOSTS).isEmpty());
	}

	@Test
	void dASkipPatternDropsCaseInsensitive() {
		assertTrue(key("pkg:npm/%40acme/x@1.0.0", List.of("@ACME/")).isEmpty());
		assertTrue(key("pkg:npm/%40acme/x@1.0.0", List.of("%40ACME")).isEmpty());
		assertEquals(Optional.of("npm:left-pad@1.3.0"), key("pkg:npm/left-pad@1.3.0", List.of("@ACME/")));
	}

	@Test
	void eQualifiersNamingAnotherSourceDrop() {
		assertTrue(key("pkg:npm/x@1.0.0?repository_url=https://npm.acme.internal").isEmpty());
		assertEquals(Optional.of("npm:x@1.0.0"), key("pkg:npm/x@1.0.0?repository_url=https://registry.npmjs.org"));
		assertEquals(Optional.of("npm:x@1.0.0"), key("pkg:npm/x@1.0.0?repository_url=https://npm.mirror.example/x"),
				"the configured npm base's host");
		assertTrue(key("pkg:npm/x@1.0.0?download_url=https://example.com/x-1.0.0.tgz").isEmpty());
		assertEquals(Optional.of("npm:x@1.0.0"),
				key("pkg:npm/x@1.0.0?download_url=https://registry.npmjs.org/x/-/x-1.0.0.tgz"));
		assertTrue(key("pkg:npm/x@1.0.0?download_url=not%20a%20url").isEmpty());
		assertTrue(key("pkg:npm/x@1.0.0?download_url=ftp://registry.npmjs.org/x.tgz").isEmpty());
		assertTrue(key("pkg:npm/x@1.0.0?vcs_url=git%2Bhttps://github.com/a/x").isEmpty());

		assertEquals(Optional.of("pypi:x@1.0"), key("pkg:pypi/x@1.0?repository_url=https://pypi.org/simple"));
		assertEquals(Optional.of("pypi:x@1.0"),
				key("pkg:pypi/x@1.0?download_url=https://files.pythonhosted.org/packages/x-1.0.tar.gz"));
		assertTrue(key("pkg:pypi/x@1.0?repository_url=https://pypi.acme.internal").isEmpty());
		assertTrue(key("pkg:pypi/x@1.0?download_url=https://example.com/x-1.0.tar.gz").isEmpty());
		assertTrue(key("pkg:pypi/x@1.0?vcs_url=git%2Bhttps://github.com/a/x").isEmpty());

		assertEquals(Optional.of("maven:org.example/lib@1.0"),
				key("pkg:maven/org.example/lib@1.0?repository_url=https://repo1.maven.org/maven2"));
		assertEquals(Optional.of("maven:org.example/lib@1.0"),
				key("pkg:maven/org.example/lib@1.0?download_url=https://repo.maven.apache.org/maven2/x.jar"));
		assertTrue(key("pkg:maven/org.example/lib@1.0?repository_url=https://nexus.acme.internal").isEmpty());
		assertTrue(key("pkg:maven/org.example/lib@1.0?download_url=https://example.com/lib.jar").isEmpty());
		assertTrue(key("pkg:maven/org.example/lib@1.0?vcs_url=git%2Bhttps://github.com/a/x").isEmpty());
	}

	@Test
	void fCaseIsKeptAndRefusedPartsGetNone() {
		assertEquals(Optional.of("npm:JSONStream@1.3.5"), key("pkg:npm/JSONStream@1.3.5"));
		assertEquals(Optional.of("npm:jsonstream@1.3.5"), key("pkg:npm/jsonstream@1.3.5"));
		for (String refused : List.of("pkg:npm/..%2Fx@1.0.0", "pkg:npm/a%2Fb%2Fc@1.0.0", "pkg:npm/a%20b@1.0.0",
				"pkg:npm/%40Acme/x@1.0.0", "pkg:npm/" + "a".repeat(215) + "@1.0.0", "pkg:npm/x@%5E1.0.0",
				"pkg:npm/x@1.0.0%20%7C%7C%202", "pkg:pypi/a%2Fb@1.0", "pkg:maven/a%2F..%2Fb/x@1.0",
				"pkg:maven/a/x@1.0-SNAPSHOT", "pkg:maven/a/x@1.0?classifier=a%3Fb", "pkg:maven/a/x@1.0?type=exe",
				"pkg:pypi/x@1.0?file_name=a%2Fx-1.0.tar.gz",
				// round 3, F-6: no part may be empty or dots only, no groupId segment empty
				"pkg:npm/x@..", "pkg:npm/x@.", "pkg:maven/a/..@1.0", "pkg:maven/a/x@.", "pkg:maven/a..b/x@1.0",
				"pkg:maven/.a/x@1.0", "pkg:maven/a./x@1.0", "pkg:pypi/x@..", "pkg:maven/a/x@1.0?classifier=..",
				"pkg:npm/x@1.x", "pkg:npm/x@*")) {
			assertTrue(key(refused).isEmpty(), refused);
		}
		assertEquals(Optional.of("npm:" + "a".repeat(214) + "@1.0.0"), key("pkg:npm/" + "a".repeat(214) + "@1.0.0"));
	}

	@Test
	void gPypiNamesAreNormalized() {
		assertEquals(Optional.of("pypi:foo-bar-baz@1.0"), key("pkg:pypi/Foo_Bar.baz@1.0"));
		assertEquals(Optional.of("pypi:foo@1.0#foo-1.0-py3-none-any.whl"),
				key("pkg:pypi/foo@1.0?file_name=foo-1.0-py3-none-any.whl"));
		assertTrue(key("pkg:pypi/foo@1.0?file_name=foo-1.0.exe").isEmpty());
	}

	@Test
	void hMavenClassifierAndTypeSetTheSelector() {
		assertEquals(Optional.of("maven:org.example/lib@1.0#sources.jar"),
				key("pkg:maven/org.example/lib@1.0?classifier=sources&type=jar"));
		assertEquals(Optional.of("maven:org.example/lib@1.0#.war"), key("pkg:maven/org.example/lib@1.0?type=war"));
		assertEquals(Optional.of("maven:org.example/lib@1.0"), key("pkg:maven/org.example/lib@1.0?type=jar"));
	}

	@Test
	void aStoredKeyParsesBackToTheSameKeyOnly() {
		for (String purl : List.of("pkg:npm/left-pad@1.3.0", "pkg:npm/%40babel/core@7.24.0",
				"pkg:pypi/foo@1.0?file_name=foo-1.0.tar.gz", "pkg:maven/org.example/lib@1.0?classifier=sources",
				"pkg:maven/org.example/lib@1.0?type=war", "pkg:npm/x@1.0.0%2Bbuild.1")) {
			RegistryHashKey k = RegistryHashKey.ofPurl(purl, List.of(), HOSTS).orElseThrow(() -> new AssertionError(purl));
			assertEquals(Optional.of(k), RegistryHashKey.parse(k.lookupKey()), purl);
		}
		for (String bad : List.of("npm:../x@1", "npm:x@..", "maven:a..b/x@1", "pypi:A@1", "npm:x", "cargo:x@1",
				"NPM:x@1.0.0", "maven:a/x@1#exe")) {
			assertTrue(RegistryHashKey.parse(bad).isEmpty(), bad);
		}
	}

	/**
	 * FDAW-207 r2, T-1: only an exact npm version is keyed (3.2 rule 5, "and not a range"). A partial version is an
	 * X-range, a dist-tag resolves to whatever version it points at today, and {@code v1.3.0} is only a loose form, so
	 * each gives none, and a stored key holding one does not parse back.
	 */
	@Test
	void iOnlyAnExactNpmVersionIsKeyed() {
		for (String v : List.of("latest", "next", "beta", "1", "1.3", "v1.3.0", "V1.3.0", "01.0.0", "1.01.0",
				"1.0.0.0", "1.0.0-", "1.0.0+", "1.0.0-01", "1.0.0-a..b", "1.0", "1.3.x", "1.0.0-beta+")) {
			assertTrue(key("pkg:npm/left-pad@" + v).isEmpty(), v);
			assertTrue(key("pkg:npm/%40babel/core@" + v).isEmpty(), v);
			assertTrue(RegistryHashKey.parse("npm:left-pad@" + v).isEmpty(), v);
		}
		for (String v : List.of("0.0.0", "1.3.0", "10.20.30", "1.0.0-beta.1", "1.0.0-0", "1.0.0-rc.1-x",
				"1.0.0+build.1", "1.0.0-alpha.1+exp.sha.5114f85", "1.0.0-0a")) {
			assertEquals(Optional.of("npm:left-pad@" + v), key("pkg:npm/left-pad@" + v.replace("+", "%2B")), v);
		}
	}

	/**
	 * FDAW-207 r3, T-4: a key whose file can never be stored (3.5, at most 255 characters) is no key (3.2 rule 5,
	 * NOT_APPLICABLE) rather than a row that ends FAILED: the maven file {@code artifactId-version[-classifier].ext}
	 * built from parts 3.2 lets through (artifactId 200, version 128, classifier 64), and the npm tarball
	 * {@code name-version.tgz}. Exactly 255 is still keyed, and a stored key over the bound does not parse back.
	 */
	@Test
	void jAKeyWhoseFileNameWouldPass255CharactersGetsNone() {
		String v128 = "1." + "0".repeat(126);
		assertTrue(key("pkg:maven/org.example/" + "a".repeat(200) + "@" + v128).isEmpty(), "200 + 128");
		assertTrue(key("pkg:maven/org.example/" + "a".repeat(120) + "@" + v128 + "?classifier=" + "c".repeat(64))
				.isEmpty(), "120 + 128 + classifier 64");
		assertTrue(key("pkg:maven/org.example/" + "a".repeat(123) + "@" + v128).isEmpty(), "256: a-v.jar");
		assertTrue(key("pkg:maven/org.example/" + "a".repeat(10) + "@" + v128 + "?classifier=" + "c".repeat(64)
				+ "&type=war").isPresent(), "10 + 128 + 64 is 208");
		String at255 = "maven:org.example/" + "a".repeat(122) + "@" + v128;
		assertEquals(Optional.of(at255), key("pkg:maven/org.example/" + "a".repeat(122) + "@" + v128), "255 is keyed");
		assertEquals(255, RegistryHashKey.parse(at255).orElseThrow().mavenFileName().length());
		assertTrue(RegistryHashKey.parse("maven:org.example/" + "a".repeat(200) + "@" + v128).isEmpty());
		assertTrue(RegistryHashKey.parse("maven:org.example/" + "a".repeat(120) + "@" + v128 + "#" + "c".repeat(64)
				+ ".jar").isEmpty());

		String v50 = "1.0.0-" + "a".repeat(44);
		assertEquals(Optional.of("npm:" + "n".repeat(200) + "@" + v50), key("pkg:npm/" + "n".repeat(200) + "@" + v50),
				"200-50.tgz is 255");
		assertTrue(key("pkg:npm/" + "n".repeat(200) + "@" + v50 + "a").isEmpty(), "256");
		assertTrue(key("pkg:npm/" + "n".repeat(214) + "@1.0.0-" + "a".repeat(122)).isEmpty(), "214 + 128");
		assertEquals(Optional.of("npm:@s/" + "n".repeat(200) + "@" + v50),
				key("pkg:npm/%40s/" + "n".repeat(200) + "@" + v50), "the scope is not part of the tarball name");
		assertTrue(key("pkg:npm/%40s/" + "n".repeat(200) + "@" + v50 + "a").isEmpty());
		assertTrue(RegistryHashKey.parse("npm:" + "n".repeat(200) + "@" + v50 + "a").isEmpty());
	}
}
