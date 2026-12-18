/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * FDAW-168 T-2 (built as FDAW-207): the URLs the lookups build, literally, and {@link RegistryUrls#check} refusing
 * every URL that could reach another path or host (architecture 3.5, rounds 3 and 4; threat model 1 and 2). A
 * refusal is before any request, so nothing is sent: these cases never open a connection.
 */
class RegistryUrlsTest {

	static final RegistryBases DEFAULTS = RegistryBases.of(new RegistryHashes());
	static final RegistryBase NEXUS = base("https://nexus.local/repository/npm/");

	static RegistryBase base(String url) {
		return RegistryBase.parse("npmUrl", url, Ecosystem.NPM, RegistryHashes.DEFAULT_NPM_URL);
	}

	static RegistryHashKey key(String purl) {
		return RegistryHashKey.ofPurl(purl, List.of(), RegistryHosts.defaults()).orElseThrow();
	}

	static void accepted(URI u, RegistryBase b, boolean built) {
		assertEquals(Optional.empty(), RegistryUrls.check(u, b, built), u.toString());
	}

	static void refused(String u, RegistryBase b, boolean built) {
		assertTrue(RegistryUrls.check(u, b, built).isPresent(), u);
	}

	@Test
	void eachEcosystemsUrlLiterally() {
		URI npm = RegistryUrls.npmVersion(DEFAULTS.npm(), key("pkg:npm/left-pad@1.3.0"));
		assertEquals("https://registry.npmjs.org/left-pad/1.3.0", npm.toString());
		accepted(npm, DEFAULTS.npm(), true);
		URI scoped = RegistryUrls.npmVersion(DEFAULTS.npm(), key("pkg:npm/%40babel/core@7.24.0"));
		assertEquals("https://registry.npmjs.org/%40babel%2Fcore/7.24.0", scoped.toString());
		accepted(scoped, DEFAULTS.npm(), true);
		URI pypi = RegistryUrls.pypiJson(DEFAULTS.pypi(), key("pkg:pypi/Foo_Bar.baz@1.0"));
		assertEquals("https://pypi.org/pypi/foo-bar-baz/1.0/json", pypi.toString());
		accepted(pypi, DEFAULTS.pypi(), true);
		URI maven = RegistryUrls.mavenFile(DEFAULTS.maven(),
				key("pkg:maven/org.example/lib@1.0?classifier=sources&type=jar"));
		assertEquals("https://repo1.maven.org/maven2/org/example/lib/1.0/lib-1.0-sources.jar", maven.toString());
		accepted(maven, DEFAULTS.maven(), true);
		URI sha1 = RegistryUrls.mavenChecksum(maven, "sha1");
		assertEquals("https://repo1.maven.org/maven2/org/example/lib/1.0/lib-1.0-sources.jar.sha1", sha1.toString());
		accepted(sha1, DEFAULTS.maven(), true);
		URI war = RegistryUrls.mavenFile(DEFAULTS.maven(), key("pkg:maven/org.example/lib@1.0?type=war"));
		assertEquals("https://repo1.maven.org/maven2/org/example/lib/1.0/lib-1.0.war", war.toString());
	}

	@Test
	void aMirrorBaseKeepsItsPathWithOrWithoutTheTrailingSlash() {
		for (String b : List.of("https://nexus.local/repository/npm/", "https://nexus.local/repository/npm")) {
			URI u = RegistryUrls.npmVersion(base(b), key("pkg:npm/%40babel/core@7.24.0"));
			assertEquals("https://nexus.local/repository/npm/%40babel%2Fcore/7.24.0", u.toString());
			accepted(u, base(b), true);
		}
	}

	@Test
	void aReturnedUrlOffTheBaseIsRefused() {
		accepted(URI.create("https://nexus.local/repository/npm/x/-/x-1.0.0.tgz"), NEXUS, false);
		accepted(URI.create("https://nexus.local/repository/npm/@scope/name/-/name-1.0.0.tgz"), NEXUS, false);
		refused("https://other.local/repository/npm/x/-/x-1.0.0.tgz", NEXUS, false);
		refused("https://nexus.local:8443/repository/npm/x/-/x-1.0.0.tgz", NEXUS, false);
		refused("http://nexus.local/repository/npm/x/-/x-1.0.0.tgz", NEXUS, false);
		refused("https://nexus.local/other/x-1.0.0.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm-private/x.tgz", NEXUS, false);
		refused("https://user@nexus.local/repository/npm/x.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x.tgz?a=b", NEXUS, false);
		refused("https://nexus.local/repository/npm/x.tgz#f", NEXUS, false);
		refused("/repository/npm/x.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x\\y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x y.tgz", NEXUS, false);
	}

	@Test
	void round3DotAndEncodedSeparatorPathsAreRefused() {
		refused("https://nexus.local/repository/npm/x/-/../../y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/-/%2e%2e/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/-/%2E%2E/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x%2F..%2Fy.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x%5Cy.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x//y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/./x.tgz", NEXUS, false);
		refused("https://registry.npmjs.org/x/-/../../y", DEFAULTS.npm(), false);
		// no exception for a returned URL: the scope separator encoded is refused there
		refused("https://nexus.local/repository/npm/%40scope%2Fname/-/name-1.0.0.tgz", NEXUS, false);
		// a built URL from parts that bypass RegistryHashKey
		assertTrue(RegistryUrls.check(RegistryUrls.fromParts(NEXUS, List.of("x", "..", "y")), NEXUS, true).isPresent());
		assertTrue(RegistryUrls.check(RegistryUrls.fromParts(NEXUS, List.of(".", "y")), NEXUS, true).isPresent());
		assertTrue(RegistryUrls.check(RegistryUrls.fromParts(NEXUS, List.of("", "y")), NEXUS, true).isPresent());
		assertTrue(RegistryUrls.check(RegistryUrls.fromParts(NEXUS, List.of("a/../b", "y")), NEXUS, true).isPresent());
	}

	@Test
	void round4PathParametersAndDoubleEncodingAreRefused() {
		refused("https://nexus.local/repository/npm/x/..;/..;/other/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/..;y/z.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/%252e%252e/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/%252E%252E/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/%3B/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x/%3b/y.tgz", NEXUS, false);
		refused("https://nexus.local/repository/npm/x;y.tgz", NEXUS, true);
		// what URLEncoder writes for the grammars stays allowed
		URI plus = RegistryUrls.npmVersion(NEXUS, key("pkg:npm/x@1.0.0%2Bbuild.1"));
		assertEquals("https://nexus.local/repository/npm/x/1.0.0%2Bbuild.1", plus.toString());
		accepted(plus, NEXUS, true);
		URI bang = RegistryUrls.pypiJson(DEFAULTS.pypi(), key("pkg:pypi/foo@1!2.0"));
		assertEquals("https://pypi.org/pypi/foo/1%212.0/json", bang.toString());
		accepted(bang, DEFAULTS.pypi(), true);
	}

	/**
	 * FDAW-207 r2, T-2: the built npm scoped segment is the one step 2 exception, and only for a scope and a name that
	 * pass the 3.2 scoped-name grammar. A dot-only or dot-led scope or name, forced from parts that bypass
	 * {@link RegistryHashKey}, is refused against the default base and a mirror alike.
	 */
	@Test
	void r2AScopedSegmentWithADotOnlyScopeOrNameIsRefused() {
		for (RegistryBase b : List.of(DEFAULTS.npm(), NEXUS)) {
			for (String scoped : List.of("@../..", "@a/..", "@../x", "@./.", "@.a/x", "@a/.x", "@A/x")) {
				URI u = RegistryUrls.fromParts(b, List.of(scoped, "1.0.0"));
				assertTrue(RegistryUrls.check(u, b, true).isPresent(), u.toString());
			}
			accepted(RegistryUrls.fromParts(b, List.of("@babel/core", "7.24.0")), b, true);
			accepted(RegistryUrls.fromParts(b, List.of("@a~b/c.d_e-f", "1.0.0")), b, true);
			accepted(RegistryUrls.npmVersion(b, key("pkg:npm/%40babel/core@7.24.0")), b, true);
		}
		assertEquals("https://registry.npmjs.org/%40..%2F../1.0.0",
				RegistryUrls.fromParts(DEFAULTS.npm(), List.of("@../..", "1.0.0")).toString());
	}
}
