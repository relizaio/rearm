/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * FDAW-168 T-7 (built as FDAW-207): the startup check of the registry hash properties (architecture 3.9, threat 3):
 * an invalid URL or duration fails the start with a message naming the property. {@code RegistryHashService} runs
 * {@link RegistryBases#of} at startup, so the defaults are what every installation starts with.
 */
class RelizaConfigPropsRegistryHashTest {

	static void fails(String property, Consumer<RegistryHashes> change) {
		RegistryHashes c = new RegistryHashes();
		change.accept(c);
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> RegistryBases.of(c));
		assertTrue(e.getMessage().startsWith("relizaprops.registryHashes." + property + " "), e.getMessage());
	}

	@Test
	void theDefaultsPass() {
		RegistryBases b = RegistryBases.of(new RegistryHashes());
		assertEquals("/maven2/", b.maven().pathPrefix());
		assertEquals("/", b.npm().pathPrefix());
		for (Ecosystem e : Ecosystem.values()) assertFalse(b.mirror(e), e.name());
		assertFalse(new RegistryHashes().isEnabled(), "off by default");
	}

	@Test
	void aMirrorPasses() {
		RegistryHashes c = new RegistryHashes();
		c.setNpmUrl("https://nexus.local/repository/npm/");
		c.setMavenUrl("http://nexus.local:8081/repository/maven-central");
		RegistryBases b = RegistryBases.of(c);
		assertTrue(b.mirror(Ecosystem.NPM));
		assertTrue(b.mirror(Ecosystem.MAVEN));
		assertFalse(b.mirror(Ecosystem.PYPI));
	}

	@Test
	void anInvalidUrlFailsNamingTheProperty() {
		for (String bad : List.of("https://user:pw@nexus.local/npm", "https://nexus.local/npm?x=1",
				"https://nexus.local/npm#f", "ftp://nexus.local/npm", "http://registry.npmjs.org", "nexus.local/npm",
				"", "https://nexus.local/a/../npm", "https://nexus.local/a/%2e/npm", "https://nexus.local/a//npm",
				"https://nexus.local/a/./npm", "https://nexus.local/a%2Fb", "https://nexus.local/a%5Cb",
				// round 4, F-8
				"https://nexus.local/a;b/npm", "https://nexus.local/a/..;/npm", "https://nexus.local/a%25b/npm",
				"https://nexus.local/a%3Bb")) {
			fails("npmUrl", c -> c.setNpmUrl(bad));
		}
		fails("pypiUrl", c -> c.setPypiUrl("http://pypi.org"));
		fails("pypiFilesUrl", c -> c.setPypiFilesUrl("https://files.local/a/../b"));
		fails("mavenUrl", c -> c.setMavenUrl("https://nexus.local/maven;x"));
	}

	@Test
	void aDurationOrNumberOutOfRangeFailsNamingTheProperty() {
		fails("metadataDeadline", c -> c.setMetadataDeadline(Duration.ZERO));
		fails("fileDeadline", c -> c.setFileDeadline(Duration.ofMinutes(31)));
		fails("tickBudget", c -> c.setTickBudget(Duration.ofSeconds(-1)));
		fails("fetchDelay", c -> c.setFetchDelay(null));
		fails("maxFileBytes", c -> c.setMaxFileBytes(0));
		fails("requestsPerSecond", c -> c.setRequestsPerSecond(0));
		fails("batchSize", c -> c.setBatchSize(-1));
	}
}
