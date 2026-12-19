/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData.ComponentKind;

/** TPF-307: the predicate every scanning gate asks, and the kind names the sweep statement is bound with. */
class ComponentKindPolicyTest {

	// T-2100
	@Test
	void aKindIsScannedExactlyWhenItHoldsNoDocuments() {
		for (ComponentKind k : ComponentKind.values()) {
			assertEquals(!k.holdsDocuments(), ComponentKindPolicy.isScannable(k), k.name());
		}
		// compared as names, so a fifth kind fails here until someone decides which side it is on
		Set<String> holding = Arrays.stream(ComponentKind.values()).filter(ComponentKind::holdsDocuments)
				.map(ComponentKind::name).collect(Collectors.toSet());
		assertEquals(Set.of("DOCUMENT", "BOARD_DOCUMENT"), holding);
		assertTrue(ComponentKindPolicy.isScannable((ComponentKind) null));
		assertEquals(ComponentKind.DOCUMENT, ComponentKindPolicy.kindOf("DOCUMENT"));
	}

	// T-2101
	@Test
	void theNotScannedNamesAreTheKindsThatAreNotScanned() {
		Set<String> names = Set.of(ComponentKindPolicy.notScannedKindNames());
		Set<String> expected = Arrays.stream(ComponentKind.values()).filter(k -> !ComponentKindPolicy.isScannable(k))
				.map(ComponentKind::name).collect(Collectors.toSet());
		assertEquals(expected, names);
		assertEquals(Set.of("DOCUMENT", "BOARD_DOCUMENT"), names);
		assertEquals(names.size(), ComponentKindPolicy.notScannedKindNames().length);
	}
}
