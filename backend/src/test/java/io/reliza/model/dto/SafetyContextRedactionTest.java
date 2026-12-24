/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;

/**
 * SAFE-4 SC7: {@link SafetyContextRedaction#redact} nulls exactly the source fields and keeps the
 * rest (u5, REQ-409), and every DTO field is classified in exactly one list (g9, REQ-410).
 */
class SafetyContextRedactionTest {

	private static List<Field> dtoFields() {
		List<Field> out = new ArrayList<>();
		for (Field f : SafetyContextEntryWebDto.class.getDeclaredFields()) {
			if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
			f.setAccessible(true);
			out.add(f);
		}
		return out;
	}

	/** A non-null value of the field's type that differs from the type's default. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static Object sample(Field f) {
		Class<?> t = f.getType();
		if (t == UUID.class) return UUID.randomUUID();
		if (t == String.class) return "v-" + f.getName();
		if (t == Integer.class || t == int.class) return 7;
		// sourceRedacted starts false, so that the redaction visibly sets it
		if (t == Boolean.class) return "sourceRedacted".equals(f.getName()) ? Boolean.FALSE : Boolean.TRUE;
		if (t == boolean.class) return true;
		if (t == RejectedOnOtherVersionWebDto.class) return new RejectedOnOtherVersionWebDto("3.2.0", "Class C", 0);
		if (t.isEnum()) {
			Object[] constants = t.getEnumConstants();
			return constants[constants.length - 1];
		}
		if (t == List.class) {
			Class<?> element = (Class<?>) ((ParameterizedType) f.getGenericType()).getActualTypeArguments()[0];
			List list = new ArrayList<>();
			list.add(element.isEnum() ? element.getEnumConstants()[0] : "x");
			return list;
		}
		throw new AssertionError("no sample for " + f.getName() + " of type " + t);
	}

	/** u5: every SOURCE_FIELD null, every KEPT field unchanged, sourceRedacted true. */
	@Test
	void redactNullsTheSourceFieldsAndKeepsTheRest() throws Exception {
		SafetyContextEntryWebDto dto = new SafetyContextEntryWebDto();
		Map<String, Object> before = new HashMap<>();
		for (Field f : dtoFields()) {
			Object v = sample(f);
			f.set(dto, v);
			before.put(f.getName(), v);
		}
		for (Field f : dtoFields()) {
			assertNotNull(f.get(dto), "fixture sets " + f.getName());
		}

		assertSame(dto, SafetyContextRedaction.redact(dto));

		for (Field f : dtoFields()) {
			String name = f.getName();
			if (SafetyContextRedaction.SOURCE_FIELDS.contains(name)) {
				assertNull(f.get(dto), name + " is a source field and must be null");
			} else if ("sourceRedacted".equals(name)) {
				assertEquals(Boolean.TRUE, f.get(dto));
			} else {
				assertEquals(before.get(name), f.get(dto), name + " is kept and must be unchanged");
			}
		}
	}

	/** The AC3 fields and the identifiers behind them are among the source fields (d9). */
	@Test
	void sourceFieldsCoverAc3AndTheIdentifiersBehindIt() {
		assertTrue(SafetyContextRedaction.SOURCE_FIELDS.containsAll(List.of("sourceReleaseVersion", "releaseUuid",
			"sourceArtifact", "sourceDeleted", "uploadedBy", "overrideActorName", "acceptedByName", "acceptComment",
			"docSerialNumber", "acceptedBy", "overrideActor", "docVersion", "sourceDocumentHash", "sourceAssertionHash",
			"lineageKey", "proposalUuid", "acceptedRecordUuid", "actedBy", "rejectReason", "uploadReleaseInventory")));
		assertTrue(SafetyContextRedaction.KEPT_FIELDS.containsAll(List.of("levelRaw", "levelNormalized", "levelRank",
			"schemeKey", "scope", "scopeUuid", "componentPurl", "comparedRecordUuid", "sourceRedacted")));
	}

	/**
	 * i26 (SAFE-8 architecture 3.9 item 3): SAFE-8's four entry fields are classified: the source
	 * component name and a rejection's batch and kind withheld, the source release state kept (the
	 * signal); redact leaves the state as it is.
	 */
	@Test
	void i26Safe8EntryFieldsAreClassified() {
		assertTrue(SafetyContextRedaction.SOURCE_FIELDS.containsAll(List.of("sourceComponentName", "rejectBatch",
			"rejectKind")));
		assertTrue(SafetyContextRedaction.KEPT_FIELDS.contains("sourceReleaseState"));
		SafetyContextEntryWebDto dto = new SafetyContextEntryWebDto();
		dto.setSourceComponentName("pump");
		dto.setRejectBatch(UUID.randomUUID());
		dto.setRejectKind(RejectKind.UPLOAD_UNDONE);
		dto.setSourceReleaseState(SourceReleaseState.AVAILABLE);
		SafetyContextRedaction.redact(dto);
		assertNull(dto.getSourceComponentName());
		assertNull(dto.getRejectBatch());
		assertNull(dto.getRejectKind());
		assertEquals(SourceReleaseState.AVAILABLE, dto.getSourceReleaseState());
	}

	/** SAFE-72 d6 (REQ-7209): the version hint is gated on its own, so a redacted entry keeps it. */
	@Test
	void safe72RejectedOnOtherVersionIsKept() {
		assertTrue(SafetyContextRedaction.KEPT_FIELDS.contains("rejectedOnOtherVersion"));
		SafetyContextEntryWebDto dto = new SafetyContextEntryWebDto();
		RejectedOnOtherVersionWebDto hint = new RejectedOnOtherVersionWebDto("3.2.0", "Class C", 1);
		dto.setRejectedOnOtherVersion(hint);
		SafetyContextRedaction.redact(dto);
		assertEquals(Boolean.TRUE, dto.getSourceRedacted());
		assertSame(hint, dto.getRejectedOnOtherVersion());
	}

	/** g9: every declared DTO field is in exactly one of SOURCE_FIELDS and KEPT_FIELDS, and nothing else is. */
	@Test
	void everyDtoFieldIsClassifiedExactlyOnce() {
		Set<String> fields = new HashSet<>();
		for (Field f : dtoFields()) fields.add(f.getName());
		for (String name : fields) {
			boolean source = SafetyContextRedaction.SOURCE_FIELDS.contains(name);
			boolean kept = SafetyContextRedaction.KEPT_FIELDS.contains(name);
			assertTrue(source || kept, name + " is in neither SOURCE_FIELDS nor KEPT_FIELDS: classify it");
			assertFalse(source && kept, name + " is in both lists");
		}
		List<String> all = new ArrayList<>(SafetyContextRedaction.SOURCE_FIELDS);
		all.addAll(SafetyContextRedaction.KEPT_FIELDS);
		assertEquals(all.size(), new HashSet<>(all).size(), "a name is listed twice");
		assertEquals(fields, new HashSet<>(all), "a listed name is not a field of the DTO");
	}
}
