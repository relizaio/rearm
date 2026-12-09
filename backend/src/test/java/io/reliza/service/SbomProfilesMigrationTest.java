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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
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
 * FDAW-19 row 14 (REQ-6, FDAW-45 architecture 3.3): V107 over SBOM profile rows seeded raw in the shapes stored before
 * it. Every row that carries a recipe keeps its fields and revision and gains the four new keys; a FOLLOW row gains none;
 * a row this release wrote is unchanged; a second run changes nothing. The name {@code fda} belongs to the built-in
 * profile: a stored one is renamed, with every setting and published artifact that names it.
 */
class SbomProfilesMigrationTest extends TeaProfileGraphqlIntegrationTestBase {

	private static final List<String> NEW_KEYS = List.of("componentScope", "excludedScope", "personalData", "localPaths");

	@Autowired JdbcTemplate jdbc;
	@Autowired SbomProfileRepository sbomProfileRepository;

	private static String migrationSql() throws IOException {
		return new String(new ClassPathResource("db/migration/V107__fda_workflow.sql").getInputStream().readAllBytes(),
				StandardCharsets.UTF_8);
	}

	private void runMigration() throws IOException {
		jdbc.execute(migrationSql());
	}

	/** A recipe as stored before V107: no componentScope, no knob keys. */
	private static Map<String, Object> oldShape() {
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("description", "an FDA recipe");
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

	private static Map<String, Object> oldShapeWith(Consumer<Map<String, Object>> change) {
		Map<String, Object> r = oldShape();
		change.accept(r);
		return r;
	}

	/** A row inserted raw in its own organisation: the key columns, revision and the record as given. */
	private UUID seed(String scope, UUID object, String name, int revision, Map<String, Object> fields) throws Exception {
		return seed(UUID.randomUUID(), scope, object, name, revision, fields);
	}

	private UUID seed(UUID org, String scope, UUID object, String name, int revision, Map<String, Object> fields)
			throws Exception {
		UUID uuid = UUID.randomUUID();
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
	 * A kept recipe row: present, its revision as seeded, every seeded key as seeded (the name by {@link #renamed}),
	 * and the new keys added where they were absent (componentScope by step 2's mapping, the three knobs EXCLUDE).
	 */
	private void assertKeptWithTheNewKeys(UUID uuid, Map<String, Object> before, int seededRevision) throws Exception {
		assertTrue(exists(uuid), "kept: " + before);
		assertEquals(seededRevision, revision(uuid), "the revision is untouched");
		Map<String, Object> after = record(uuid);
		Map<String, Object> want = renamed(before);
		if (null == before.get("componentScope")) {
			want.put("componentScope", "EXCLUDE".equals(before.get("optionalDependencies")) ? "RUNTIME_ONLY" : "ALL");
		}
		for (String k : List.of("excludedScope", "personalData", "localPaths")) {
			if (null == before.get(k)) want.put(k, "EXCLUDE");
		}
		assertEquals(want, after, "only the absent new keys are added");
	}

	/** The record with the name of a stored {@code fda} in an organization that has no {@code fda-custom}. */
	private static Map<String, Object> renamed(Map<String, Object> before) {
		Map<String, Object> want = new LinkedHashMap<>(before);
		want.replace("name", "fda", "fda-custom");
		return want;
	}

	private static Map<String, Object> followShape() {
		Map<String, Object> r = new LinkedHashMap<>(oldShape());
		r.replaceAll((k, v) -> null);
		r.put("mode", "FOLLOW_PERSPECTIVE");
		r.put("followedPerspective", UUID.randomUUID().toString());
		return r;
	}

	private UUID seedPackageSettings(UUID org, String scope, UUID object, String profile) throws Exception {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.package_settings (uuid, org, scope, object, kind, revision, record_data) VALUES "
				+ "(?, ?, ?, ?, 'FDA_PREMARKET', 3, ?::jsonb)", uuid, org, scope, object, Utils.OM.writeValueAsString(
						Map.of("uuid", uuid.toString(), "org", org.toString(), "scope", scope, "kind", "FDA_PREMARKET",
								"state", "ENABLED", "sbomProfile", profile)));
		return uuid;
	}

	private UUID seedTeaProfile(UUID org, List<String> profiles) throws Exception {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.tea_profiles (uuid, org, scope, revision, record_data) VALUES "
				+ "(?, ?, 'ORGANIZATION', 3, ?::jsonb)", uuid, org, Utils.OM.writeValueAsString(
						Map.of("uuid", uuid.toString(), "org", org.toString(), "scope", "ORGANIZATION", "profiles", profiles)));
		return uuid;
	}

	private static Map<String, Object> tag(String key, String value, String removable) {
		return Map.of("key", key, "value", value, "removable", removable);
	}

	private UUID seedArtifact(UUID org, List<Map<String, Object>> tags) throws Exception {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.artifacts (uuid, revision, record_data) VALUES (?, 3, ?::jsonb)", uuid,
				Utils.OM.writeValueAsString(Map.of("uuid", uuid.toString(), "org", org.toString(), "tags", tags)));
		return uuid;
	}

	/** Every row of the four tables that belongs to {@code org}: its text with the revision and the update time. */
	private List<String> rowsOf(UUID org) {
		String o = org.toString();
		return jdbc.queryForList("SELECT to_jsonb(t)::text FROM rearm.sbom_profiles t WHERE org::text = ?"
				+ " UNION ALL SELECT to_jsonb(t)::text FROM rearm.package_settings t WHERE org::text = ?"
				+ " UNION ALL SELECT to_jsonb(t)::text FROM rearm.tea_profiles t WHERE org::text = ?"
				+ " UNION ALL SELECT to_jsonb(t)::text FROM rearm.artifacts t WHERE record_data->>'org' = ? ORDER BY 1",
				String.class, o, o, o, o);
	}

	private String text(String sql, UUID uuid) {
		return jdbc.queryForObject(sql, String.class, uuid);
	}

	private void assertProfileName(String name, UUID uuid) throws Exception {
		assertEquals(name, text("SELECT name FROM rearm.sbom_profiles WHERE uuid = ?", uuid));
		assertEquals(name, record(uuid).get("name"));
		assertEquals(2, revision(uuid), "the revision is untouched");
	}

	@Test
	void aStoredFdaIsRenamedWithEverythingThatNamesIt() throws Exception {
		UUID org = UUID.randomUUID();
		UUID orgRow = seed(org, "ORGANIZATION", null, "fda", 2, oldShape());
		UUID perspectiveRow = seed(org, "PERSPECTIVE", UUID.randomUUID(), "fda", 2, oldShape());
		UUID componentRow = seed(org, "COMPONENT", UUID.randomUUID(), "fda", 2, oldShapeWith(r -> r.put("mode", "OVERRIDE")));
		UUID followRow = seed(org, "COMPONENT", UUID.randomUUID(), "fda", 2, followShape());
		UUID taken = seed(org, "ORGANIZATION", null, "fda-custom", 2, oldShape());
		UUID settings = seedPackageSettings(org, "ORGANIZATION", null, "fda");
		UUID otherSettings = seedPackageSettings(org, "COMPONENT", UUID.randomUUID(), "default");
		UUID tea = seedTeaProfile(org, List.of("default", "fda"));
		UUID artifact = seedArtifact(org, List.of(tag("teaProfileName", "fda", "NO"), tag("note", "fda", "YES")));
		// the second organization means the built-in: it names fda and stores none
		UUID builtInOrg = UUID.randomUUID();
		seedPackageSettings(builtInOrg, "ORGANIZATION", null, "fda");
		seedTeaProfile(builtInOrg, List.of("default", "fda"));
		seedArtifact(builtInOrg, List.of(tag("teaProfileName", "fda", "NO")));
		List<String> builtInBefore = rowsOf(builtInOrg);

		runMigration();

		for (UUID u : List.of(orgRow, perspectiveRow, componentRow, followRow)) assertProfileName("fda-custom-2", u);
		assertProfileName("fda-custom", taken);
		assertEquals("fda-custom-2", text("SELECT record_data->>'sbomProfile' FROM rearm.package_settings WHERE uuid = ?",
				settings));
		assertEquals("default", text("SELECT record_data->>'sbomProfile' FROM rearm.package_settings WHERE uuid = ?",
				otherSettings));
		assertEquals("[\"default\", \"fda-custom-2\"]", text("SELECT (record_data->'profiles')::text FROM rearm.tea_profiles"
				+ " WHERE uuid = ?", tea));
		assertEquals(Utils.OM.valueToTree(List.of(tag("teaProfileName", "fda-custom-2", "NO"), tag("note", "fda", "YES"))),
				Utils.OM.readTree(text("SELECT (record_data->'tags')::text FROM rearm.artifacts WHERE uuid = ?", artifact)));
		for (String t : List.of("package_settings", "tea_profiles")) {
			assertEquals(List.of(3), jdbc.queryForList("SELECT DISTINCT revision FROM rearm." + t + " WHERE org = ?",
					Integer.class, org), t + ": the revisions are untouched");
		}
		assertEquals("3", text("SELECT revision::text FROM rearm.artifacts WHERE uuid = ?", artifact));
		assertEquals(builtInBefore, rowsOf(builtInOrg), "an organization without an fda row is unchanged");

		List<String> once = rowsOf(org);
		runMigration();
		assertEquals(once, rowsOf(org), "a second run changes nothing");
		assertEquals(builtInBefore, rowsOf(builtInOrg));
	}

	@Test
	void aNameThatOnlyAnArtifactOrASettingUsesIsNotFree() throws Exception {
		UUID published = UUID.randomUUID();
		UUID a = seed(published, "ORGANIZATION", null, "fda", 2, oldShape());
		seedArtifact(published, List.of(tag("teaProfileName", "fda-custom", "NO")));
		UUID named = UUID.randomUUID();
		UUID b = seed(named, "ORGANIZATION", null, "fda", 2, oldShape());
		seedPackageSettings(named, "ORGANIZATION", null, "fda-custom");
		UUID listed = UUID.randomUUID();
		UUID c = seed(listed, "ORGANIZATION", null, "fda", 2, oldShape());
		seedTeaProfile(listed, List.of("fda-custom"));

		runMigration();

		for (UUID u : List.of(a, b, c)) assertProfileName("fda-custom-2", u);
	}

	@Test
	void everyRecipeRowIsKeptAndGainsTheNewKeys() throws Exception {
		UUID a = seedOrg("fda", oldShape());
		UUID b = seedOrg("fda", oldShapeWith(r -> r.put("description", "our own fda recipe")));
		UUID c = seedOrg("fda", oldShapeWith(r -> r.put("excludedCoverage", List.of("DEV"))));
		UUID d = seedOrg("fda", oldShapeWith(r -> r.put("supportMetadata", "EXCLUDE")));
		UUID e = seed("PERSPECTIVE", UUID.randomUUID(), "fda", 2, oldShape());
		UUID f = seedOrg("default", oldShapeWith(r -> {
			r.put("description", null);
			r.put("optionalDependencies", "EXCLUDE");
			r.put("supportMetadata", "EXCLUDE");
		}));
		UUID g = seed("COMPONENT", UUID.randomUUID(), "default", 2, followShape());
		// (h) a row this release wrote: both component keys and the three knobs present
		Map<String, Object> thisRelease = oldShapeWith(r -> {
			r.put("description", "written by this release");
			r.put("componentScope", "ALL");
			r.put("excludedScope", "EXCLUDE");
			r.put("personalData", "INCLUDE");
			r.put("localPaths", "EXCLUDE");
		});
		UUID h = seedOrg("fda", thisRelease);
		Map<UUID, Map<String, Object>> before = new LinkedHashMap<>();
		for (UUID u : List.of(a, b, c, d, e, f, g, h)) before.put(u, record(u));

		runMigration();

		for (UUID u : List.of(a, b, c, d, e)) {
			assertKeptWithTheNewKeys(u, before.get(u), 2);
			assertEquals("INCLUDE", record(u).get("optionalDependencies"), "the old key is kept");
			assertEquals("ALL", record(u).get("componentScope"));
		}
		assertKeptWithTheNewKeys(f, before.get(f), 2);
		assertEquals("RUNTIME_ONLY", record(f).get("componentScope"), "(f) EXCLUDE maps to RUNTIME_ONLY");
		assertEquals("EXCLUDE", record(f).get("optionalDependencies"));
		assertEquals(before.get(g), record(g), "(g) a FOLLOW row carries no recipe key");
		for (String k : NEW_KEYS) assertFalse(record(g).containsKey(k), "(g) " + k);
		assertEquals(renamed(before.get(h)), record(h), "(h) unchanged but for the name");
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
}
