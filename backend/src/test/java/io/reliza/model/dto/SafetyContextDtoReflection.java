/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reflection helpers for SAFE-8's LEVEL_ONLY keep-list checks (REQ-802): fill every field of a
 * stored row with a non-default value, so a copied field would show, and assert that a DTO sets
 * nothing outside {@link SafetyContextEntryWebDto#LEVEL_ONLY_FIELDS}.
 */
public final class SafetyContextDtoReflection {

	private SafetyContextDtoReflection() {}

	/** Sets every non-static field of {@code target} and its superclasses to a non-default value; returns it. */
	public static <T> T fillEveryField(T target) {
		for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers())) continue;
				f.setAccessible(true);
				try {
					Object v = valueFor(f);
					if (v != null) f.set(target, v);
				} catch (IllegalAccessException e) {
					throw new IllegalStateException(f.getName(), e);
				}
			}
		}
		return target;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static Object valueFor(Field f) {
		Class<?> t = f.getType();
		if (t == String.class) return "x-" + f.getName();
		if (t == UUID.class) return UUID.randomUUID();
		if (t == Integer.class || t == int.class) return 7;
		if (t == Long.class || t == long.class) return 7L;
		if (t == Boolean.class || t == boolean.class) return true;
		if (t == Instant.class) return Instant.parse("2026-01-02T03:04:05Z");
		if (t.isEnum()) {
			Object[] values = t.getEnumConstants();
			return values[values.length - 1];
		}
		if (List.class.isAssignableFrom(t)) {
			List list = new ArrayList<>();
			if (f.getGenericType() instanceof ParameterizedType pt && pt.getActualTypeArguments()[0] instanceof Class<?> e
					&& e.isEnum()) {
				list.add(e.getEnumConstants()[0]);
			}
			return list;
		}
		if (Map.class.isAssignableFrom(t)) return new HashMap<>();
		return null;
	}

	/**
	 * Every declared non-static field of {@link SafetyContextEntryWebDto} not named in
	 * {@link SafetyContextEntryWebDto#LEVEL_ONLY_FIELDS} is null, or false for a primitive boolean.
	 */
	public static void assertOnlyKeepListSet(SafetyContextEntryWebDto dto) {
		for (Field f : declaredFields()) {
			if (SafetyContextEntryWebDto.LEVEL_ONLY_FIELDS.contains(f.getName())) continue;
			f.setAccessible(true);
			Object v;
			try {
				v = f.get(dto);
			} catch (IllegalAccessException e) {
				throw new IllegalStateException(f.getName(), e);
			}
			if (f.getType() == boolean.class) {
				assertEquals(Boolean.FALSE, v, "LEVEL_ONLY set field " + f.getName());
			} else {
				assertEquals(null, v, "LEVEL_ONLY set field " + f.getName());
			}
		}
	}

	/** {@link SafetyContextEntryWebDto#LEVEL_ONLY_FIELDS} names only declared fields. */
	public static void assertKeepListNamesDeclaredFields() {
		Set<String> declared = new HashSet<>();
		for (Field f : declaredFields()) declared.add(f.getName());
		for (String kept : SafetyContextEntryWebDto.LEVEL_ONLY_FIELDS) {
			assertTrue(declared.contains(kept), "LEVEL_ONLY_FIELDS names no field " + kept);
		}
	}

	private static List<Field> declaredFields() {
		List<Field> out = new ArrayList<>();
		for (Field f : SafetyContextEntryWebDto.class.getDeclaredFields()) {
			if (!Modifier.isStatic(f.getModifiers())) out.add(f);
		}
		return out;
	}
}
