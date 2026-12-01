/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.model.SbomProfileData;
import io.reliza.model.SbomProfileData.SbomComponentScope;
import io.reliza.model.SbomProfileData.SbomExcludedScope;
import io.reliza.model.SbomProfileData.SbomLocalPaths;
import io.reliza.model.SbomProfileData.SbomOptionalDependencies;
import io.reliza.model.SbomProfileData.SbomPersonalData;
import io.reliza.repositories.SbomProfileRepository;

/**
 * FDAW-19 rows 14 and 15 (REQ-6, FDAW-45 architecture 3.3): the SBOM profiles migration over rows seeded raw in
 * the shapes stored before it. B5's unedited organisation fda row is retired; a row differing from that shape in
 * any one clause of the retirement predicate is kept with its revision and its differing field, and gains the
 * new keys where absent; a FOLLOW row gains none; a row this release wrote is unchanged; a second run changes
 * nothing. The file is found by its suffix, so a renumber touches the file name only.
 */
public class SbomProfilesMigrationTest extends TeaProfileGraphqlIntegrationTestBase {

	private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
	private static final String SUFFIX = "__sbom_profiles_fda_builtin_and_component_scope.sql";
	/**
	 * The description B5's setup save wrote (FdaDocumentStrings.FDA_PROFILE_DESCRIPTION); this shared suite keeps
	 * its own copy, which the Pro companion SbomProfilesMigrationDescriptionTest compares with the constant.
	 */
	public static final String B5_DESCRIPTION = "FDA premarket package: the default recipe with support metadata (phase 1)";
	private static final List<String> NEW_KEYS = List.of("componentScope", "excludedScope", "personalData", "localPaths");

	@Autowired JdbcTemplate jdbc;
	@Autowired SbomProfileRepository sbomProfileRepository;

	static String migrationFile() throws IOException {
		try (Stream<Path> files = Files.list(MIGRATIONS)) {
			List<String> names = files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(SUFFIX)).toList();
			assertEquals(1, names.size(), names.toString());
			return names.get(0);
		}
	}

	/** The migration's text, read from the classpath. */
	public static String migrationSql() throws IOException {
		return new String(new ClassPathResource("db/migration/" + migrationFile()).getInputStream().readAllBytes(),
				StandardCharsets.UTF_8);
	}

	private void runMigration() throws IOException {
		jdbc.execute(migrationSql());
	}

	/** B5's shape (what MedicalDeviceSetupService.fdaProfile wrote in phase 1): no componentScope, no knob keys. */
	private static Map<String, Object> b5Shape() {
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("description", B5_DESCRIPTION);
		r.put("mode", null);
		r.put("followedPerspective", null);
		r.put("dependencyDepth", "FULL");
		r.put("optionalDependencies", "INCLUDE");
		r.put("structure", "FLAT");
		r.put("sources", List.of("DELIVERABLE", "RELEASE", "SOURCE_CODE"));
		r.put("excludedCoverage", List.of("DEV", "TEST"));
		r.put("supportMetadata", "INCLUDE");
		r.put("internalMetadata", "EXCLUDE");
		r.put("vulnerabilityDocuments", "NONE");
		return r;
	}

	private static Map<String, Object> b5ShapeWith(Consumer<Map<String, Object>> change) {
		Map<String, Object> r = b5Shape();
		change.accept(r);
		return r;
	}

	/** A row inserted raw in its own organisation: the key columns, revision and the record as given. */
	private UUID seed(String scope, UUID object, String name, int revision, Map<String, Object> fields) throws Exception {
		UUID uuid = UUID.randomUUID();
		UUID org = UUID.randomUUID();
		Map<String, Object> record = new LinkedHashMap<>();
		record.put("uuid", uuid.toString());
		record.put("org", org.toString());
		record.put("scope", scope);
		record.put("object", null == object ? null : object.toString());
		record.put("name", name);
		record.putAll(fields);
		jdbc.update("INSERT INTO rearm.sbom_profiles (uuid, org, scope, object, name, revision, record_data) VALUES "
				+ "(?, ?, ?, ?, ?, ?, ?::jsonb)", uuid, org, scope, object, name, revision,
				Utils.OM.writeValueAsString(record));
		return uuid;
	}

	private UUID seedOrg(String name, Map<String, Object> fields) throws Exception {
		return seed("ORGANIZATION", null, name, 2, fields);
	}

	private boolean exists(UUID uuid) {
		return 1 == jdbc.queryForObject("SELECT count(*) FROM rearm.sbom_profiles WHERE uuid = ?", Integer.class, uuid);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> record(UUID uuid) throws Exception {
		return Utils.OM.readValue(jdbc.queryForObject("SELECT record_data::text FROM rearm.sbom_profiles WHERE uuid = ?",
				String.class, uuid), Map.class);
	}

	private int revision(UUID uuid) {
		return jdbc.queryForObject("SELECT revision FROM rearm.sbom_profiles WHERE uuid = ?", Integer.class, uuid);
	}

	private SbomProfileData data(UUID uuid) {
		return SbomProfileData.dataFromRecord(sbomProfileRepository.findById(uuid).orElseThrow());
	}

	/**
	 * A kept recipe row: present, its revision as seeded, every seeded key as seeded, and the new keys added where
	 * they were absent (componentScope by step 2's mapping, the three knobs EXCLUDE).
	 */
	private void assertKeptWithTheNewKeys(UUID uuid, Map<String, Object> before, int seededRevision) throws Exception {
		assertTrue(exists(uuid), "kept: " + before);
		assertEquals(seededRevision, revision(uuid), "the revision is untouched");
		Map<String, Object> after = record(uuid);
		Map<String, Object> want = new LinkedHashMap<>(before);
		if (null == before.get("componentScope")) {
			want.put("componentScope", "EXCLUDE".equals(before.get("optionalDependencies")) ? "RUNTIME_ONLY" : "ALL");
		}
		for (String k : List.of("excludedScope", "personalData", "localPaths")) {
			if (null == before.get(k)) want.put(k, "EXCLUDE");
		}
		assertEquals(want, after, "only the absent new keys are added");
	}

	@Test
	void theB5RowIsRetiredEditedRowsAreKeptAndEveryRecipeRowGainsTheNewKeys() throws Exception {
		UUID a = seedOrg("fda", b5Shape());
		UUID b = seedOrg("fda", b5ShapeWith(r -> r.put("description", "our own fda recipe")));
		UUID c = seedOrg("fda", b5ShapeWith(r -> r.put("excludedCoverage", List.of("DEV"))));
		UUID d = seedOrg("fda", b5ShapeWith(r -> r.put("supportMetadata", "EXCLUDE")));
		UUID e = seed("PERSPECTIVE", UUID.randomUUID(), "fda", 2, b5Shape());
		UUID f = seedOrg("default", b5ShapeWith(r -> {
			r.put("description", null);
			r.put("optionalDependencies", "EXCLUDE");
			r.put("supportMetadata", "EXCLUDE");
		}));
		Map<String, Object> followFields = new LinkedHashMap<>();
		followFields.put("mode", "FOLLOW_PERSPECTIVE");
		followFields.put("followedPerspective", UUID.randomUUID().toString());
		for (String k : List.of("description", "dependencyDepth", "optionalDependencies", "structure", "sources",
				"excludedCoverage", "supportMetadata", "internalMetadata", "vulnerabilityDocuments")) {
			followFields.put(k, null);
		}
		UUID g = seed("COMPONENT", UUID.randomUUID(), "default", 2, followFields);
		// (h) a row this release wrote: both component keys and the three knobs present
		Map<String, Object> thisRelease = b5ShapeWith(r -> {
			r.put("description", "written by this release");
			r.put("componentScope", "ALL");
			r.put("excludedScope", "EXCLUDE");
			r.put("personalData", "INCLUDE");
			r.put("localPaths", "EXCLUDE");
		});
		UUID h = seedOrg("fda", thisRelease);
		Map<UUID, Map<String, Object>> before = new LinkedHashMap<>();
		for (UUID u : List.of(b, c, d, e, f, g, h)) before.put(u, record(u));

		runMigration();

		assertFalse(exists(a), "(a) B5's unedited row is retired");
		for (UUID u : List.of(b, c, d, e)) {
			assertKeptWithTheNewKeys(u, before.get(u), 2);
			assertEquals("INCLUDE", record(u).get("optionalDependencies"), "the old key is kept");
			assertEquals("ALL", record(u).get("componentScope"));
		}
		assertKeptWithTheNewKeys(f, before.get(f), 2);
		assertEquals("RUNTIME_ONLY", record(f).get("componentScope"), "(f) EXCLUDE maps to RUNTIME_ONLY");
		assertEquals("EXCLUDE", record(f).get("optionalDependencies"));
		assertEquals(before.get(g), record(g), "(g) a FOLLOW row carries no recipe key");
		for (String k : NEW_KEYS) assertFalse(record(g).containsKey(k), "(g) " + k);
		assertEquals(before.get(h), record(h), "(h) unchanged");
		assertEquals(2, revision(h));

		SbomProfileData fd = data(f);
		assertEquals(SbomComponentScope.RUNTIME_ONLY, fd.getComponentScope());
		assertEquals(SbomOptionalDependencies.EXCLUDE, fd.getOptionalDependencies());
		assertEquals(SbomExcludedScope.EXCLUDE, fd.getExcludedScope());
		assertEquals(SbomPersonalData.EXCLUDE, fd.getPersonalData());
		assertEquals(SbomLocalPaths.EXCLUDE, fd.getLocalPaths());
		assertEquals(SbomComponentScope.ALL, data(b).getComponentScope());
		assertEquals("our own fda recipe", data(b).getDescription());
		assertNull(data(g).getComponentScope());
		assertNull(data(g).getExcludedScope());
		assertEquals(SbomPersonalData.INCLUDE, data(h).getPersonalData());

		// rerunnable: a second run changes nothing
		Map<UUID, Map<String, Object>> once = new LinkedHashMap<>();
		for (UUID u : before.keySet()) once.put(u, record(u));
		runMigration();
		for (UUID u : before.keySet()) {
			assertEquals(once.get(u), record(u));
			assertEquals(2, revision(u));
		}
	}

	/** Row 15: equality is by fields, not revision. */
	@Test
	void revisionIsNotComparedAndOneCharacterOfDescriptionKeepsTheRow() throws Exception {
		UUID editedBack = seed("ORGANIZATION", null, "fda", 3, b5Shape());
		Map<String, Object> oneOff = b5ShapeWith(r -> r.put("description", B5_DESCRIPTION.replace("(phase 1)",
				"(phase 1).")));
		UUID kept = seedOrg("fda", oneOff);
		Map<String, Object> before = record(kept);
		runMigration();
		assertFalse(exists(editedBack), "revision 3 with B5's fields is retired");
		assertKeptWithTheNewKeys(kept, before, 2);
	}

	/** FDAW-45 architecture 3.3's table: each entry fails exactly the clause it pins. */
	static Stream<Arguments> oneClauseOff() {
		return Stream.of(
				Arguments.of("i1", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("dependencyDepth", "TOP_LEVEL_ONLY")),
				Arguments.of("i2", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("optionalDependencies", "EXCLUDE")),
				Arguments.of("i3", "ORGANIZATION", false, "fda", (Consumer<Map<String, Object>>) r -> {
					r.put("componentScope", "RUNTIME_ONLY");
					r.put("excludedScope", "EXCLUDE");
					r.put("personalData", "EXCLUDE");
					r.put("localPaths", "EXCLUDE");
				}),
				Arguments.of("i4", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("structure", "HIERARCHICAL")),
				Arguments.of("i5", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("sources", List.of("DELIVERABLE", "RELEASE"))),
				Arguments.of("i6", "ORGANIZATION", false, "fda", (Consumer<Map<String, Object>>) r -> r.put("sources",
						List.of("DELIVERABLE", "RELEASE", "SOURCE_CODE", "RELEASE"))),
				Arguments.of("i7", "ORGANIZATION", false, "fda", (Consumer<Map<String, Object>>) r -> r
						.put("excludedCoverage", List.of("DEV", "TEST", "BUILD_TIME"))),
				Arguments.of("i8", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("internalMetadata", "INCLUDE")),
				Arguments.of("i9", "ORGANIZATION", false, "fda", knobs("INCLUDE", "EXCLUDE", "EXCLUDE")),
				Arguments.of("i10", "ORGANIZATION", false, "fda", knobs("EXCLUDE", "INCLUDE", "EXCLUDE")),
				Arguments.of("i11", "ORGANIZATION", false, "fda", knobs("EXCLUDE", "EXCLUDE", "INCLUDE")),
				Arguments.of("i12", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.remove("vulnerabilityDocuments")),
				Arguments.of("i13", "ORGANIZATION", true, "fda", (Consumer<Map<String, Object>>) r -> {}),
				Arguments.of("i14", "PERSPECTIVE", false, "fda", (Consumer<Map<String, Object>>) r -> {}),
				Arguments.of("i15", "ORGANIZATION", false, "default", (Consumer<Map<String, Object>>) r -> {}),
				Arguments.of("i16", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("sources", List.of("DELIVERABLE", "RELEASE", "RELEASE"))),
				Arguments.of("i17", "ORGANIZATION", false, "fda",
						(Consumer<Map<String, Object>>) r -> r.put("excludedCoverage", List.of("DEV", "BUILD_TIME"))));
	}

	private static Consumer<Map<String, Object>> knobs(String excludedScope, String personalData, String localPaths) {
		return r -> {
			r.put("componentScope", "ALL");
			r.put("excludedScope", excludedScope);
			r.put("personalData", personalData);
			r.put("localPaths", localPaths);
		};
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("oneClauseOff")
	void aRowOffByOneClauseIsKept(String entry, String scope, boolean withObject, String name,
			Consumer<Map<String, Object>> change) throws Exception {
		UUID control = seedOrg("fda", b5Shape());
		UUID row = seed(scope, withObject ? UUID.randomUUID() : null, name, 2, b5ShapeWith(change));
		Map<String, Object> before = record(row);

		runMigration();

		assertFalse(exists(control), entry + ": the B5 row in the same run is retired");
		assertKeptWithTheNewKeys(row, before, 2);
		Map<String, Object> once = record(row);
		runMigration();
		assertEquals(once, record(row), entry + ": the second run changes nothing");
		assertEquals(2, revision(row));
	}

	/**
	 * Step 2 writes each new key where it alone is absent: a recipe row that carries three of the four (the present
	 * ones not at their defaults) gains exactly the missing one, and the present ones are untouched.
	 */
	@ParameterizedTest(name = "{0} absent")
	@MethodSource("newKeys")
	void aRowMissingOneNewKeyGainsThatKeyAlone(String missing) throws Exception {
		UUID row = seedOrg("default", b5ShapeWith(r -> {
			r.put("description", "three of the four new keys");
			r.put("optionalDependencies", "EXCLUDE");
			r.put("componentScope", "RUNTIME_ONLY");
			r.put("excludedScope", "INCLUDE");
			r.put("personalData", "INCLUDE");
			r.put("localPaths", "INCLUDE");
			r.remove(missing);
		}));
		Map<String, Object> before = record(row);

		runMigration();

		assertKeptWithTheNewKeys(row, before, 2);
		assertEquals("componentScope".equals(missing) ? "RUNTIME_ONLY" : "EXCLUDE", record(row).get(missing));
		Map<String, Object> once = record(row);
		runMigration();
		assertEquals(once, record(row), missing + ": the second run changes nothing");
	}

	static Stream<String> newKeys() {
		return NEW_KEYS.stream();
	}
}
