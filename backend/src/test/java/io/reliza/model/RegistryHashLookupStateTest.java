/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import io.reliza.service.registryhash.RegistryHashTexts;

/** FDAW-340: the read-side lookup state, its detail sentences, and no state name as a Java string literal. */
class RegistryHashLookupStateTest {

	/**
	 * The detail wire text of each state, byte for byte as RegistryHashTexts.detail returned it before FDAW-340
	 * (rearm-saas 512c467ec, RegistryHashTexts.java:28-40, the + continuations joined).
	 */
	private static final Map<RegistryHashLookupState, String> DETAIL = new EnumMap<>(Map.of(
			RegistryHashLookupState.OFF,
			"Package registry lookups are off for this organization or not available on this installation",
			RegistryHashLookupState.NOT_APPLICABLE,
			"Not looked up: the component is not an npm, PyPI or Maven package from the public registry, or a skip"
					+ " pattern of the organization matches it",
			RegistryHashLookupState.NOT_REQUESTED, "Not looked up yet",
			RegistryHashLookupState.PENDING, "Waiting to be looked up in the package registry",
			RegistryHashLookupState.FOUND, "Found in the package registry; rebuild the draft to add it to the SBOM",
			RegistryHashLookupState.NOT_FOUND, "The package registry does not serve this name and version",
			RegistryHashLookupState.AMBIGUOUS,
			"The registry publishes several files for this version and the SBOM does not say which one was used",
			RegistryHashLookupState.TOO_LARGE, "The registry's answer or file is larger than the lookup reads",
			RegistryHashLookupState.MISMATCH,
			"The file the registry served did not match the digest it publishes; the hash is not used",
			RegistryHashLookupState.FAILED, "The lookup did not complete; it is tried again later"));

	/** Relative to the module directory (backend/), surefire's working directory: see BranchSavedHookTest:131. */
	private static final Path REGISTRY_HASH_SOURCES = Path.of("src/main/java/io/reliza/service/registryhash");
	private static final Path JUSTIFICATION_FETCHER =
			Path.of("src/main/java/io/reliza/ws/ReleaseSbomJustificationDataFetcher.java");
	/** A whole double-quoted Java string equal to a state name. */
	private static final Pattern STATE_LITERAL = Pattern.compile(
			"\"(NOT_APPLICABLE|OFF|NOT_REQUESTED|PENDING|FOUND|NOT_FOUND|AMBIGUOUS|TOO_LARGE|MISMATCH|FAILED)\"");

	@Test
	void everyStoredStateMapsToTheSameName() {
		for (RegistryHashState s : RegistryHashState.values()) {
			assertEquals(s.name(), RegistryHashLookupState.of(s).name(), s.name());
		}
	}

	@Test
	void readSideIsStoredPlusThreeDerived() {
		Set<String> expected = new TreeSet<>(Set.of("NOT_APPLICABLE", "OFF", "NOT_REQUESTED"));
		Arrays.stream(RegistryHashState.values()).map(Enum::name).forEach(expected::add);
		Set<String> actual = Arrays.stream(RegistryHashLookupState.values()).map(Enum::name)
				.collect(Collectors.toCollection(TreeSet::new));
		assertEquals(expected, actual);
		assertEquals(10, RegistryHashLookupState.values().length);
	}

	@Test
	void everyStateHasItsDetail() {
		assertEquals(EnumSet.allOf(RegistryHashLookupState.class), DETAIL.keySet(), "the table names every state");
		for (RegistryHashLookupState s : RegistryHashLookupState.values()) {
			assertEquals(DETAIL.get(s), RegistryHashTexts.detail(s), s.name());
		}
		Set<String> served = Arrays.stream(RegistryHashLookupState.values()).map(RegistryHashTexts::detail)
				.collect(Collectors.toSet());
		assertEquals(RegistryHashLookupState.values().length, served.size(), "the sentences are pairwise distinct");
	}

	@Test
	void noStateLiteralsInTheRegistryHashJava() throws IOException {
		List<Path> files;
		try (Stream<Path> listed = Files.list(REGISTRY_HASH_SOURCES)) {
			files = listed.filter(p -> p.toString().endsWith(".java")).sorted()
					.collect(Collectors.toCollection(ArrayList::new));
		}
		files.add(JUSTIFICATION_FETCHER);
		Set<String> names = files.stream().map(p -> p.getFileName().toString()).collect(Collectors.toSet());
		assertTrue(files.size() >= 19, "the scan read the registryhash package and the fetcher: " + names);
		assertTrue(names.containsAll(Set.of("RegistryHashService.java", "RegistryHashTexts.java",
				"RegistryHashFetcher.java", "ReleaseSbomJustificationDataFetcher.java")),
				"the scan read the files that held the literals: " + names);
		List<String> hits = new ArrayList<>();
		for (Path f : files) {
			List<String> lines = Files.readAllLines(f);
			assertTrue(!lines.isEmpty(), "sanity: " + f + " was read");
			for (int i = 0; i < lines.size(); i++) {
				Matcher m = STATE_LITERAL.matcher(lines.get(i));
				while (m.find()) {
					hits.add(f + ":" + (i + 1) + ": " + m.group());
				}
			}
		}
		assertTrue(hits.isEmpty(), "state names as Java string literals; use RegistryHashLookupState: " + hits);
	}
}
