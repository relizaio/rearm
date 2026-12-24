/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** FDAW-341: the registry ids are typed once, in Ecosystem. */
class EcosystemTest {

	/** Relative to the module directory (backend/), surefire's working directory: see BranchSavedHookTest:131. */
	private static final Path MAIN_SOURCES = Path.of("src/main/java");
	private static final String ECOSYSTEM = "io/reliza/service/registryhash/Ecosystem.java";
	/** Purl types, not registry ids: PurlType NPM("npm") and PYPI("pypi"). */
	private static final String PURL_TYPE = "io/reliza/common/PurlType.java";
	/** The PyPI JSON API path segment "pypi", not a registry id. */
	private static final String REGISTRY_URLS = "io/reliza/service/registryhash/RegistryUrls.java";
	/** Over 1300 main .java files; the floor only proves the walk read the tree. */
	private static final int MIN_FILES = 1000;
	private static final Pattern CASE_ON_ID = Pattern.compile("case\\s+\"(npm|pypi|maven-central)\"");

	@Test
	void ofRegistryRoundTripsEveryEcosystem() {
		for (Ecosystem e : Ecosystem.values()) {
			assertEquals(Optional.of(e), Ecosystem.ofRegistry(e.registry()), e.name());
		}
	}

	@Test
	void theIdsArePinned() {
		assertEquals("npm", Ecosystem.NPM.registry());
		assertEquals("pypi", Ecosystem.PYPI.registry());
		assertEquals("maven-central", Ecosystem.MAVEN.registry());
		assertEquals(3, Ecosystem.values().length);
	}

	@Test
	void ofRegistryIsAnExactMatch() {
		for (String s : new String[] { null, "", "NPM", "Maven-Central", "maven", "npm ", "maven-central/" }) {
			assertEquals(Optional.empty(), Ecosystem.ofRegistry(s), String.valueOf(s));
		}
	}

	@Test
	void theRegistryIdsAreTypedOnlyInEcosystem() throws IOException {
		// Positive control: the regex matches the line it is meant to catch, and not the enum switch.
		assertTrue(CASE_ON_ID.matcher("\t\t\tcase \"maven-central\" -> REGISTRY_MAVEN_CENTRAL;").find(),
				"sanity: the case regex matches a string case");
		assertFalse(CASE_ON_ID.matcher("\t\t\tcase MAVEN -> REGISTRY_MAVEN_CENTRAL;").find(),
				"sanity: the case regex leaves an enum case alone");

		Map<String, String> sources = new TreeMap<>();
		try (Stream<Path> walk = Files.walk(MAIN_SOURCES)) {
			for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
				String rel = MAIN_SOURCES.relativize(p).toString().replace(File.separatorChar, '/');
				sources.put(rel, Files.readString(p));
			}
		}
		// Positive control: the walk read the tree, and the files that matter.
		assertTrue(sources.size() >= MIN_FILES, "the scan read src/main/java: " + sources.size() + " files");
		assertTrue(sources.keySet().containsAll(Set.of(ECOSYSTEM, PURL_TYPE, REGISTRY_URLS)),
				"the scan read Ecosystem, PurlType and RegistryUrls");
		sources.forEach((f, text) -> assertFalse(text.isEmpty(), "sanity: " + f + " was read"));

		// Equalities, not exclusions: each proves the predicate matches where the id is typed today.
		assertEquals(Set.of(ECOSYSTEM), filesContaining(sources, "\"maven-central\""),
				"\"maven-central\" is typed only in Ecosystem; use Ecosystem.MAVEN.registry()");
		assertEquals(new TreeSet<>(Set.of(ECOSYSTEM, PURL_TYPE)), filesContaining(sources, "\"npm\""),
				"\"npm\" is typed only in Ecosystem and PurlType; use Ecosystem or PurlType");
		assertEquals(new TreeSet<>(Set.of(ECOSYSTEM, PURL_TYPE, REGISTRY_URLS)), filesContaining(sources, "\"pypi\""),
				"\"pypi\" is typed only in Ecosystem, PurlType and RegistryUrls; use Ecosystem or PurlType");

		List<String> caseHits = new ArrayList<>();
		sources.forEach((f, text) -> {
			String[] lines = text.split("\n", -1);
			for (int i = 0; i < lines.length; i++) {
				Matcher m = CASE_ON_ID.matcher(lines[i]);
				if (m.find()) caseHits.add(f + ":" + (i + 1) + ": " + m.group());
			}
		});
		assertTrue(caseHits.isEmpty(), "a registry id as a string case; switch on Ecosystem: " + caseHits);
	}

	private static Set<String> filesContaining(Map<String, String> sources, String literal) {
		return sources.entrySet().stream().filter(e -> e.getValue().contains(literal)).map(Map.Entry::getKey)
				.collect(Collectors.toCollection(TreeSet::new));
	}
}
