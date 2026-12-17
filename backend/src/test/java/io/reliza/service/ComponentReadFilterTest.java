/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The read filter of release references (TPF-306, design 3.5): null from {@code readableComponentUuids} is every
 * component, an empty set is none, and the convention stays inside the filter.
 */
class ComponentReadFilterTest {

	@Test
	void nullIsEveryComponentAndTheStatementNeedsNoFilter() {
		ComponentReadFilter f = ComponentReadFilter.of(null);
		assertSame(ComponentReadFilter.all(), f);
		assertTrue(f.isAll());
		assertTrue(f.covers(UUID.randomUUID()));
		assertTrue(f.covers(null), "without a filter a row with a missing end reaches the dangling-row rule");
		assertArrayEquals(new String[0], f.readableTexts());
	}

	@Test
	void anEmptySetIsNoComponent() {
		ComponentReadFilter f = ComponentReadFilter.of(Set.of());
		assertFalse(f.isAll());
		assertFalse(f.covers(UUID.randomUUID()));
		assertFalse(f.covers(null));
		assertArrayEquals(new String[0], f.readableTexts());
	}

	@Test
	void aSetCoversItsMembersOnlyAndIsCopied() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		Set<UUID> readable = new HashSet<>(Set.of(a));
		readable.add(null);
		ComponentReadFilter f = ComponentReadFilter.of(readable);
		readable.add(b);
		assertFalse(f.isAll());
		assertTrue(f.covers(a));
		assertFalse(f.covers(b), "a later change of the caller's set does not reach the filter");
		assertFalse(f.covers(null));
		assertEquals(Set.of(a.toString()), Set.copyOf(Arrays.asList(f.readableTexts())));
	}

	@Test
	void theCopyOfASetCannotBeChangedAndEveryMemberIsOneText() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		ComponentReadFilter f = ComponentReadFilter.of(new HashSet<>(Set.of(a, b, c)));
		@SuppressWarnings("unchecked")
		Set<UUID> held = (Set<UUID>) ReflectionTestUtils.getField(f, "readable");
		assertThrows(UnsupportedOperationException.class, () -> held.add(UUID.randomUUID()));
		assertThrows(UnsupportedOperationException.class, () -> held.remove(a));
		assertEquals(Set.of(a.toString(), b.toString(), c.toString()), Set.copyOf(Arrays.asList(f.readableTexts())));
		assertEquals(3, f.readableTexts().length);
	}

	@Test
	void aSetWithANullMemberIsReadWithoutFailureAndNeverCoversNull() {
		UUID a = UUID.randomUUID();
		Set<UUID> readable = new HashSet<>(Set.of(a));
		readable.add(null);
		ComponentReadFilter f = assertDoesNotThrow(() -> ComponentReadFilter.of(readable));
		assertTrue(f.covers(a));
		assertFalse(assertDoesNotThrow(() -> f.covers(null)), "a set never covers a missing component");
		assertEquals(1, f.readableTexts().length);
	}

	@Test
	void aVeryLargeSetCoversItsMembersOnlyAndNeverEveryComponent() {
		Set<UUID> readable = new HashSet<>();
		for (int i = 0; i < 100001; i++) readable.add(new UUID(0L, i));
		ComponentReadFilter f = ComponentReadFilter.of(readable);
		assertFalse(f.isAll());
		assertTrue(f.covers(new UUID(0L, 7L)));
		assertTrue(f.covers(new UUID(0L, 100000L)));
		assertFalse(f.covers(new UUID(1L, 0L)), "a component outside a large set is not covered");
		assertFalse(f.covers(null));
		assertEquals(100001, f.readableTexts().length);
	}
}
