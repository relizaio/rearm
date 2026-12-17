/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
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
 * Release references, the table (TPF-306, design 3.2; tests T-2020 to T-2022): the two CHECK constraints and the two
 * partial unique indexes, by JDBC inserts that pass no rule of the service.
 */
@SpringBootTest(classes = {App.class})
class ReleaseReferenceStorageTest {

	@Autowired JdbcTemplate jdbc;

	private static Map<String, Object> live(UUID source, String type, UUID targetComponent) {
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("org", UUID.randomUUID().toString());
		r.put("type", type);
		r.put("status", "ACTIVE");
		r.put("sourceRelease", source.toString());
		r.put("sourceComponent", UUID.randomUUID().toString());
		r.put("targetComponent", targetComponent.toString());
		return r;
	}

	private static Map<String, Object> with(Map<String, Object> r, String key, Object value) {
		Map<String, Object> out = new LinkedHashMap<>(r);
		if (null == value) out.remove(key);
		else out.put(key, value);
		return out;
	}

	private void insert(Map<String, Object> record) {
		jdbc.update("INSERT INTO rearm.release_references (uuid, record_data) VALUES (?, ?::jsonb)", UUID.randomUUID(),
				Utils.OM.writeValueAsString(record));
	}

	private void refused(Map<String, Object> record, String constraint) {
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class, () -> insert(record),
				record.toString());
		assertTrue(String.valueOf(e.getMessage()).contains(constraint), e.getMessage());
	}

	@Test
	void t2020_theTwoChecks() {
		Map<String, Object> base = live(UUID.randomUUID(), "DESCRIBES", UUID.randomUUID());
		refused(with(with(base, "targetRelease", UUID.randomUUID().toString()), "targetRange", "vers:semver/*"),
				"release_references_one_target");
		refused(base, "release_references_one_target");
		refused(with(with(base, "targetRelease", UUID.randomUUID().toString()), "sourceComponent", null),
				"release_references_required_keys");
		insert(with(base, "targetRelease", UUID.randomUUID().toString()));
	}

	@Test
	void t2021_oneLivePinPerSourceTypeAndTargetRelease() {
		UUID source = UUID.randomUUID();
		Map<String, Object> pin = with(live(source, "DESCRIBES", UUID.randomUUID()), "targetRelease",
				UUID.randomUUID().toString());
		insert(pin);
		refused(pin, "release_references_live_pin_key");
		insert(with(pin, "type", "DERIVED_FROM"));

		Map<String, Object> archivedFirst = with(live(UUID.randomUUID(), "DESCRIBES", UUID.randomUUID()),
				"targetRelease", UUID.randomUUID().toString());
		insert(with(archivedFirst, "status", "ARCHIVED"));
		insert(archivedFirst);
		insert(with(archivedFirst, "status", "ARCHIVED"));
	}

	@Test
	void t2022_oneLiveRangePerSourceTypeAndTargetComponent() {
		UUID source = UUID.randomUUID();
		UUID target = UUID.randomUUID();
		Map<String, Object> range = with(live(source, "DESCRIBES", target), "targetRange", "vers:semver/>=1.0.0");
		insert(range);
		refused(with(range, "targetRange", "vers:semver/>=1.0.0|<2.0.0"), "release_references_live_range_key");
		insert(with(live(source, "DESCRIBES", target), "targetRelease", UUID.randomUUID().toString()));
	}
}
