/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.DeclaredSafetyClasses;
import io.reliza.service.ComponentService.SafetyClassWrite;
import io.reliza.service.ComponentService.WiringWrite;

/**
 * SAFE-61 (SAFE-58 4.1 w1-w2): the declared safety classes in {@code withStoredKeys}. CARRY writes the
 * locked row's list back over the caller's (absent stays absent); WRITE writes the caller's. The wiring
 * and TEA behaviour under both values (w3) is in {@code ComponentServiceWiringCarryTest}.
 */
class ComponentServiceWithStoredKeysTest {

	private static final String KEY = DeclaredSafetyClasses.RECORD_KEY;

	private static Map<String, Object> entry(String level) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("scheme", "IEC-62304");
		m.put("level", level);
		m.put("reason", "why " + level);
		m.put("declaredBy", "0b7c4f0e-6a37-4c1e-9d55-5f2e0c1d2a11");
		m.put("declaredAt", "2026-12-01T10:00:00Z");
		return m;
	}

	private static Map<String, Object> record(List<Map<String, Object>> classes) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", "pump");
		m.put("org", "2f1c0e2a-8d7b-4b1f-9a3e-1c2d3e4f5a6b");
		m.put("type", "COMPONENT");
		if (null != classes) m.put(KEY, classes);
		return m;
	}

	private static Optional<String> json(Map<String, Object> m) {
		return Optional.of(Utils.OM.writeValueAsString(m));
	}

	@Test
	void w1_carryKeepsTheStoredListAndWriteTheCallers() {
		List<Map<String, Object>> stored = List.of(entry("Class A"), entry("Class B"));
		List<Map<String, Object>> callers = List.of(entry("Class C"));
		for (WiringWrite wiring : WiringWrite.values()) {
			Map<String, Object> carried = ComponentService.withStoredKeys(record(callers), json(record(stored)), wiring,
				SafetyClassWrite.CARRY);
			assertEquals(stored, carried.get(KEY), "CARRY under " + wiring);
			Map<String, Object> written = ComponentService.withStoredKeys(record(callers), json(record(stored)), wiring,
				SafetyClassWrite.WRITE);
			assertEquals(callers, written.get(KEY), "WRITE under " + wiring);
		}
	}

	@Test
	void w2_carryRemovesTheKeyWhenTheStoredRowHasNone() {
		Map<String, Object> out = ComponentService.withStoredKeys(record(List.of(entry("Class C"))), json(record(null)),
			WiringWrite.CARRY, SafetyClassWrite.CARRY);
		assertFalse(out.containsKey(KEY));
		Map<String, Object> written = ComponentService.withStoredKeys(record(List.of(entry("Class C"))),
			json(record(null)), WiringWrite.CARRY, SafetyClassWrite.WRITE);
		assertTrue(written.containsKey(KEY), "WRITE keeps the caller's list");
	}

	@Test
	void w2_aRowThatIsGoneLeavesTheCallersList() {
		Map<String, Object> out = ComponentService.withStoredKeys(record(List.of(entry("Class C"))), Optional.empty(),
			WiringWrite.CARRY, SafetyClassWrite.CARRY);
		assertEquals(List.of(entry("Class C")), out.get(KEY));
	}
}
