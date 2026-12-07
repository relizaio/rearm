/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.DeclaredSafetyClass;

/**
 * SAFE-61 (SAFE-58 4.1 j1-j3): the stored form of the declared safety classes through {@code Utils.OM}
 * (Jackson 3): an older row reads, an unknown property or scheme reads, an empty list is never written.
 */
class ComponentDataSafetyClassJsonTest {

	private static Map<String, Object> baseRecord() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", "pump-" + UUID.randomUUID());
		m.put("org", UUID.randomUUID().toString());
		m.put("type", "COMPONENT");
		return m;
	}

	@Test
	void j1_aRecordWithoutTheKeyReadsAsAnEmptyList() {
		ComponentData cd = Utils.OM.convertValue(baseRecord(), ComponentData.class);
		assertNotNull(cd.getDeclaredSafetyClasses());
		assertEquals(List.of(), cd.getDeclaredSafetyClasses());
	}

	@Test
	void j2_anUnknownPropertyAndAnUnknownSchemeRead() {
		UUID by = UUID.randomUUID();
		Map<String, Object> first = new LinkedHashMap<>();
		first.put("scheme", "IEC-62304");
		first.put("level", "Class C");
		first.put("reason", "RA-12");
		first.put("riskFileReference", "RA-12.pdf");
		first.put("declaredBy", by.toString());
		first.put("declaredAt", "2026-12-01T10:00:00Z");
		first.put("source", "x");
		Map<String, Object> second = new LinkedHashMap<>();
		second.put("scheme", "DO-178C");
		second.put("level", "DAL A");
		second.put("reason", "later scheme");
		second.put("declaredBy", by.toString());
		second.put("declaredAt", "2026-12-01T11:00:00.123Z");
		Map<String, Object> record = baseRecord();
		record.put("declaredSafetyClasses", List.of(first, second));
		ComponentData cd = Utils.OM.convertValue(record, ComponentData.class);
		assertEquals(List.of(
			new DeclaredSafetyClass("IEC-62304", "Class C", "RA-12", "RA-12.pdf", by, "2026-12-01T10:00:00Z"),
			new DeclaredSafetyClass("DO-178C", "DAL A", "later scheme", null, by, "2026-12-01T11:00:00.123Z")),
			cd.getDeclaredSafetyClasses());
	}

	@Test
	void j3_anEmptyOrNullListIsNotWrittenAndOneEntryHasSixProperties() {
		ComponentData cd = Utils.OM.convertValue(baseRecord(), ComponentData.class);
		cd.setDeclaredSafetyClasses(null);
		assertFalse(Utils.dataToRecord(cd).containsKey("declaredSafetyClasses"));
		cd.setDeclaredSafetyClasses(new ArrayList<>());
		assertFalse(Utils.dataToRecord(cd).containsKey("declaredSafetyClasses"));
		UUID by = UUID.randomUUID();
		cd.setDeclaredSafetyClasses(List.of(new DeclaredSafetyClass("IEC-62304", "Class B", "why", null, by,
			"2026-12-01T10:00:00Z")));
		Object written = Utils.dataToRecord(cd).get(DeclaredSafetyClasses.RECORD_KEY);
		List<?> list = (List<?>) written;
		assertEquals(1, list.size());
		Map<?, ?> entry = (Map<?, ?>) list.get(0);
		assertEquals(Set.of("scheme", "level", "reason", "riskFileReference", "declaredBy", "declaredAt"),
			entry.keySet());
		assertEquals("IEC-62304", entry.get("scheme"));
		assertEquals(by.toString(), String.valueOf(entry.get("declaredBy")));
	}

	@Test
	void j4_aNullElementIsSkippedByTheGetterNotThrown() {
		UUID by = UUID.randomUUID();
		DeclaredSafetyClass real = new DeclaredSafetyClass("IEC-62304", "Class B", "why", null, by,
			"2026-12-01T10:00:00Z");
		ComponentData cd = Utils.OM.convertValue(baseRecord(), ComponentData.class);
		List<DeclaredSafetyClass> withNull = new ArrayList<>();
		withNull.add(null);
		withNull.add(real);
		cd.setDeclaredSafetyClasses(withNull);
		assertEquals(List.of(real), cd.getDeclaredSafetyClasses());
	}
}
