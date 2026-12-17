/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.ws.App;

/**
 * Release references, the table of V112 read from the real schema (TPF-306, design 3.2; mutation round): the
 * columns, the two CHECKs, the two partial unique indexes and the four other indexes as the database holds them,
 * no foreign key, and the inserts that each CHECK key and each key column of the unique indexes must refuse or
 * accept. The inspection answers for the migration text itself; the inserts answer for what the indexes do.
 * TPF-352 (V114; T-4500 to T-4502): a row starts at exactly one of a release and a branch, a branch row is a
 * DESCRIBES link with a lifecycle, and two more live indexes keep one live link per branch key.
 */
@SpringBootTest(classes = {App.class})
class ReleaseReferenceTableShapeTest {

	private static final String TABLE = "rearm.release_references";

	@Autowired JdbcTemplate jdbc;

	/** A definition without the cast text, spaces and parentheses, so that the version of the server does not matter. */
	private static String norm(String definition) {
		return definition.replace("::text", "").replaceAll("[()\\s]", "");
	}

	private Map<String, String> indexes() {
		Map<String, String> out = new LinkedHashMap<>();
		jdbc.query("SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'rearm'"
				+ " AND tablename = 'release_references' ORDER BY indexname",
				rs -> { out.put(rs.getString(1), norm(rs.getString(2))); });
		return out;
	}

	@Test
	void theColumnsAreThoseOfV112() {
		List<Map<String, Object>> columns = jdbc.queryForList("SELECT column_name, data_type, is_nullable,"
				+ " column_default FROM information_schema.columns WHERE table_schema = 'rearm'"
				+ " AND table_name = 'release_references' ORDER BY ordinal_position");
		assertEquals(6, columns.size(), columns.toString());
		String[][] expected = {
				{"uuid", "uuid", "NO", null},
				{"revision", "integer", "NO", "0"},
				{"schema_version", "integer", "NO", "0"},
				{"created_date", "timestamp with time zone", "NO", "now()"},
				{"last_updated_date", "timestamp with time zone", "NO", "now()"},
				{"record_data", "jsonb", "NO", null}};
		for (int i = 0; i < expected.length; i++) {
			assertEquals(expected[i][0], columns.get(i).get("column_name"), "column " + i);
			assertEquals(expected[i][1], columns.get(i).get("data_type"), expected[i][0]);
			assertEquals(expected[i][2], columns.get(i).get("is_nullable"), expected[i][0]);
			assertEquals(expected[i][3], columns.get(i).get("column_default"), expected[i][0]);
		}
	}

	@Test
	void theConstraintsAreThePrimaryKeyAndFourChecksAndNoForeignKey() {
		Map<String, String> constraints = new LinkedHashMap<>();
		// contype n: PostgreSQL 18 lists each NOT NULL as a constraint; nullability is a column property here.
		jdbc.query("SELECT conname, contype::text || ':' || pg_get_constraintdef(oid) FROM pg_constraint"
				+ " WHERE conrelid = 'rearm.release_references'::regclass AND contype <> 'n' ORDER BY conname",
				rs -> { constraints.put(rs.getString(1), norm(rs.getString(2))); });
		assertEquals(List.of("release_references_branch_source", "release_references_one_source",
				"release_references_one_target", "release_references_pkey", "release_references_required_keys"),
				List.copyOf(constraints.keySet()), constraints.toString());
		assertEquals("c:CHECKrecord_data->>'sourceRelease'ISNULL<>record_data->>'sourceBranch'ISNULL",
				constraints.get("release_references_one_source"));
		assertEquals("c:CHECKrecord_data->>'sourceBranch'ISNULLANDrecord_data->>'minLifecycle'ISNULL"
				+ "ORrecord_data->>'sourceBranch'ISNOTNULLANDrecord_data->>'minLifecycle'ISNOTNULL"
				+ "ANDrecord_data->>'type'='DESCRIBES'", constraints.get("release_references_branch_source"));
		assertEquals("c:CHECKrecord_data->>'targetRelease'ISNULL<>record_data->>'targetRange'ISNULL",
				constraints.get("release_references_one_target"));
		assertEquals("p:PRIMARYKEYuuid", constraints.get("release_references_pkey"));
		assertEquals("c:CHECKrecord_data->>'org'ISNOTNULLANDrecord_data->>'type'ISNOTNULL"
				+ "ANDrecord_data->>'status'ISNOTNULL"
				+ "ANDrecord_data->>'sourceComponent'ISNOTNULLANDrecord_data->>'targetComponent'ISNOTNULL",
				constraints.get("release_references_required_keys"));
		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype = 'f'"
				+ " AND (conrelid = 'rearm.release_references'::regclass OR confrelid = 'rearm.release_references'::regclass)",
				Integer.class), "no foreign key, to or from the table");
	}

	@Test
	void theNineIndexesAndThePrimaryKeyAreThoseOfV112AndV114() {
		String head = "ONrearm.release_referencesUSINGbtree";
		String live = "WHERErecord_data->>'status'='ACTIVE'AND";
		String ofBranch = "ANDrecord_data->>'sourceBranch'ISNOTNULL";
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("release_references_live_branch_pin_key", "CREATEUNIQUEINDEXrelease_references_live_branch_pin_key"
				+ head + "record_data->>'sourceBranch',record_data->>'type',record_data->>'targetRelease'"
				+ live + "record_data->>'targetRelease'ISNOTNULL" + ofBranch);
		expected.put("release_references_live_branch_range_key",
				"CREATEUNIQUEINDEXrelease_references_live_branch_range_key" + head
						+ "record_data->>'sourceBranch',record_data->>'type',record_data->>'targetComponent'"
						+ live + "record_data->>'targetRange'ISNOTNULL" + ofBranch);
		expected.put("release_references_live_pin_key", "CREATEUNIQUEINDEXrelease_references_live_pin_key" + head
				+ "record_data->>'sourceRelease',record_data->>'type',record_data->>'targetRelease'"
				+ live + "record_data->>'targetRelease'ISNOTNULL");
		expected.put("release_references_live_range_key", "CREATEUNIQUEINDEXrelease_references_live_range_key" + head
				+ "record_data->>'sourceRelease',record_data->>'type',record_data->>'targetComponent'"
				+ live + "record_data->>'targetRange'ISNOTNULL");
		expected.put("release_references_pkey", "CREATEUNIQUEINDEXrelease_references_pkey" + head + "uuid");
		expected.put("release_references_source_branch_idx", "CREATEINDEXrelease_references_source_branch_idx" + head
				+ "record_data->>'sourceBranch',record_data->>'status',created_dateDESC"
				+ "WHERErecord_data->>'sourceBranch'ISNOTNULL");
		expected.put("release_references_source_idx", "CREATEINDEXrelease_references_source_idx" + head
				+ "record_data->>'sourceRelease',record_data->>'status',created_dateDESC");
		expected.put("release_references_target_component_idx", "CREATEINDEXrelease_references_target_component_idx"
				+ head + "record_data->>'targetComponent',record_data->>'type',created_dateDESC"
				+ "WHERErecord_data->>'status'='ACTIVE'");
		expected.put("release_references_target_range_idx", "CREATEINDEXrelease_references_target_range_idx" + head
				+ "record_data->>'targetComponent',record_data->>'type'" + live + "record_data->>'targetRange'ISNOTNULL");
		expected.put("release_references_target_release_idx", "CREATEINDEXrelease_references_target_release_idx" + head
				+ "record_data->>'targetRelease',record_data->>'type'" + live + "record_data->>'targetRelease'ISNOTNULL");
		assertEquals(expected, indexes());
	}

	private static Map<String, Object> live(String type) {
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("org", UUID.randomUUID().toString());
		r.put("type", type);
		r.put("status", "ACTIVE");
		r.put("sourceRelease", UUID.randomUUID().toString());
		r.put("sourceComponent", UUID.randomUUID().toString());
		r.put("targetComponent", UUID.randomUUID().toString());
		r.put("targetRelease", UUID.randomUUID().toString());
		return r;
	}

	private static Map<String, Object> with(Map<String, Object> r, String key, Object value) {
		Map<String, Object> out = new LinkedHashMap<>(r);
		if (null == value) out.remove(key);
		else out.put(key, value);
		return out;
	}

	private void insert(Map<String, Object> record) {
		jdbc.update("INSERT INTO " + TABLE + " (uuid, record_data) VALUES (?, ?::jsonb)", UUID.randomUUID(),
				Utils.OM.writeValueAsString(record));
	}

	private void refused(Map<String, Object> record, String constraint) {
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class, () -> insert(record),
				record.toString());
		assertTrue(String.valueOf(e.getMessage()).contains(constraint), e.getMessage());
	}

	/** A live branch pin: a branch source with a lifecycle and no source release. */
	private static Map<String, Object> branchPin() {
		return with(with(with(live("DESCRIBES"), "sourceRelease", null), "sourceBranch", UUID.randomUUID().toString()),
				"minLifecycle", "ASSEMBLED");
	}

	@Test
	void eachOfTheFiveRequiredKeysIsRequired() {
		Map<String, Object> pin = live("DESCRIBES");
		insert(pin);
		for (String key : List.of("org", "type", "status", "sourceComponent", "targetComponent")) {
			refused(with(live("DESCRIBES"), key, null), "release_references_required_keys");
			refused(with(branchPin(), key, null), "release_references_required_keys");
		}
		// a row shaped as V112 wrote it: a source release and neither new key
		insert(live("DERIVED_FROM"));
		insert(branchPin());
		// the keys of a pin and of a range, the note and the people are not required
		insert(with(with(live("DERIVED_FROM"), "targetRelease", null), "targetRange", "vers:semver/*"));
		insert(with(with(live("DESCRIBES"), "note", "n"), "createdBy", UUID.randomUUID().toString()));
	}

	@Test
	void aRowStartsAtExactlyOneSourceAndABranchRowIsADescribesLinkWithALifecycle() {
		Map<String, Object> both = with(live("DESCRIBES"), "sourceBranch", UUID.randomUUID().toString());
		refused(with(both, "minLifecycle", "ASSEMBLED"), "release_references_one_source");
		refused(with(live("DESCRIBES"), "sourceRelease", null), "release_references_one_source");
		refused(with(branchPin(), "type", "DERIVED_FROM"), "release_references_branch_source");
		refused(with(branchPin(), "minLifecycle", null), "release_references_branch_source");
		refused(with(live("DESCRIBES"), "minLifecycle", "ASSEMBLED"), "release_references_branch_source");
		refused(with(live("DERIVED_FROM"), "minLifecycle", "DRAFT"), "release_references_branch_source");
		// the check reads that a lifecycle is there; which one is for the enum and the schema (D2)
		insert(with(branchPin(), "minLifecycle", "GENERAL_AVAILABILITY"));
	}

	@Test
	void theBranchIndexesKeepOneLiveLinkPerBranchKeyAndNeverMeetAReleaseLink() {
		Map<String, Object> pin = branchPin();
		insert(pin);
		refused(with(pin, "note", "same key"), "release_references_live_branch_pin_key");
		refused(with(pin, "minLifecycle", "DRAFT"), "release_references_live_branch_pin_key");
		refused(with(with(pin, "sourceComponent", UUID.randomUUID().toString()), "org", UUID.randomUUID().toString()),
				"release_references_live_branch_pin_key");
		insert(with(pin, "sourceBranch", UUID.randomUUID().toString()));
		insert(with(pin, "targetRelease", UUID.randomUUID().toString()));
		insert(with(pin, "status", "ARCHIVED"));
		insert(with(pin, "status", "ARCHIVED"));

		Map<String, Object> range = with(with(branchPin(), "targetRelease", null), "targetRange", "vers:semver/*");
		insert(range);
		refused(with(range, "targetRange", "vers:semver/>=1.0.0"), "release_references_live_branch_range_key");
		refused(with(range, "minLifecycle", "GENERAL_AVAILABILITY"), "release_references_live_branch_range_key");
		refused(with(with(range, "targetRange", "vers:semver/<2.0.0"), "minLifecycle", "DRAFT"),
				"release_references_live_branch_range_key");
		insert(with(range, "sourceBranch", UUID.randomUUID().toString()));
		insert(with(range, "targetComponent", UUID.randomUUID().toString()));
		insert(with(range, "status", "ARCHIVED"));
		insert(with(range, "status", "ARCHIVED"));

		// a live release link and a live branch link to one target are both accepted, as pins and as ranges
		Map<String, Object> releasePin = with(live("DESCRIBES"), "targetRelease", pin.get("targetRelease"));
		insert(releasePin);
		insert(with(with(releasePin, "targetRelease", null), "targetRange", "vers:semver/*"));
		Map<String, Object> releaseRange = with(with(with(live("DESCRIBES"), "targetRelease", null), "targetRange",
				"vers:semver/*"), "targetComponent", range.get("targetComponent"));
		insert(releaseRange);
	}

	@Test
	void aRowCarriesOneTargetOnlyWhateverItsText() {
		Map<String, Object> both = with(live("DESCRIBES"), "targetRange", "");
		refused(both, "release_references_one_target");
		Map<String, Object> neither = with(live("DESCRIBES"), "targetRelease", null);
		refused(neither, "release_references_one_target");
		refused(with(neither, "targetRange", null), "release_references_one_target");
		insert(with(neither, "targetRange", ""));
	}

	@Test
	void theLiveIndexesTakeEachKeyColumnAndOnlyLiveRowsOfTheirTarget() {
		Map<String, Object> pin = live("DESCRIBES");
		insert(pin);
		refused(with(pin, "note", "same key"), "release_references_live_pin_key");
		refused(with(with(pin, "sourceComponent", UUID.randomUUID().toString()), "org", UUID.randomUUID().toString()),
				"release_references_live_pin_key");
		insert(with(pin, "sourceRelease", UUID.randomUUID().toString()));
		insert(with(pin, "type", "DERIVED_FROM"));
		insert(with(pin, "targetRelease", UUID.randomUUID().toString()));
		insert(with(pin, "status", "ARCHIVED"));
		insert(with(pin, "status", "ARCHIVED"));

		Map<String, Object> range = with(with(live("DESCRIBES"), "targetRelease", null), "targetRange", "vers:semver/*");
		insert(range);
		refused(with(range, "targetRange", "vers:semver/>=1.0.0"), "release_references_live_range_key");
		insert(with(range, "sourceRelease", UUID.randomUUID().toString()));
		insert(with(range, "type", "DERIVED_FROM"));
		insert(with(range, "targetComponent", UUID.randomUUID().toString()));
		insert(with(range, "status", "ARCHIVED"));
		insert(with(range, "status", "ARCHIVED"));
	}

	@Test
	void aPinAndARangeNeverHoldEachOthersKey() {
		Map<String, Object> pin = live("DESCRIBES");
		Map<String, Object> sibling = with(pin, "targetRelease", UUID.randomUUID().toString());
		insert(pin);
		insert(sibling);
		Map<String, Object> range = with(with(pin, "targetRelease", null), "targetRange", "vers:semver/*");
		insert(range);
		insert(with(range, "sourceRelease", UUID.randomUUID().toString()));
		Map<String, Object> otherRange = with(range, "targetComponent", UUID.randomUUID().toString());
		insert(otherRange);
		insert(with(otherRange, "type", "DERIVED_FROM"));
		// a third pin of the same source, type and target component, on a release of its own
		insert(with(sibling, "targetRelease", UUID.randomUUID().toString()));
	}

	@Test
	void anInsertWithTheTwoCoreColumnsGetsTheDefaults() {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO " + TABLE + " (uuid, record_data) VALUES (?, ?::jsonb)", uuid,
				Utils.OM.writeValueAsString(live("DESCRIBES")));
		Map<String, Object> row = jdbc.queryForMap("SELECT revision, schema_version, created_date, last_updated_date,"
				+ " now() AS now FROM " + TABLE + " WHERE uuid = ?", uuid);
		assertEquals(0, row.get("revision"));
		assertEquals(0, row.get("schema_version"));
		assertNotNull(row.get("created_date"));
		assertNotNull(row.get("last_updated_date"));
		long now = ((Timestamp) row.get("now")).getTime();
		assertTrue(Math.abs(now - ((Timestamp) row.get("created_date")).getTime()) < 60_000, "created now");
		assertTrue(Math.abs(now - ((Timestamp) row.get("last_updated_date")).getTime()) < 60_000, "updated now");
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("INSERT INTO " + TABLE + " (uuid, record_data) VALUES (?, ?::jsonb)", uuid,
						Utils.OM.writeValueAsString(live("DESCRIBES"))), "the uuid is the primary key");
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("INSERT INTO " + TABLE + " (uuid, record_data) VALUES (?, NULL)", UUID.randomUUID()),
				"the record is required");
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("INSERT INTO " + TABLE + " (uuid, record_data) VALUES (NULL, ?::jsonb)",
						Utils.OM.writeValueAsString(live("DESCRIBES"))), "the uuid is required");
	}
}
