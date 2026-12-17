/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentKind;

/** TPF-307: which kinds a component may be created with, and that a kind holding documents never changes. */
class ComponentKindRulesTest {

	private static final String BOARD_TEXT = "Boards set the BOARD_DOCUMENT kind";
	private static final String DOCUMENT_TEXT = "The DOCUMENT kind is set when a component is created";

	// T-2102: every pair of the four kinds, and no kind asked
	@Test
	void aKindThatHoldsDocumentsNeverChanges() {
		for (ComponentKind stored : ComponentKind.values()) {
			assertDoesNotThrow(() -> ComponentService.refuseKindChange(stored, null), stored + " -> null");
			for (ComponentKind asked : ComponentKind.values()) {
				String pair = stored + " -> " + asked;
				boolean passes = asked == stored || !(asked.holdsDocuments() || stored.holdsDocuments());
				if (passes) {
					assertDoesNotThrow(() -> ComponentService.refuseKindChange(stored, asked), pair);
					continue;
				}
				RelizaException e = assertThrows(RelizaException.class,
						() -> ComponentService.refuseKindChange(stored, asked), pair);
				String expected = ComponentKind.BOARD_DOCUMENT == stored || ComponentKind.BOARD_DOCUMENT == asked
						? BOARD_TEXT : DOCUMENT_TEXT;
				assertTrue(e.getMessage().startsWith(expected), pair + ": " + e.getMessage());
			}
		}
	}

	// T-2102: a component stored without a kind is GENERIC
	@Test
	void noStoredKindIsGeneric() {
		assertDoesNotThrow(() -> ComponentService.refuseKindChange(null, null));
		assertDoesNotThrow(() -> ComponentService.refuseKindChange(null, ComponentKind.GENERIC));
		assertDoesNotThrow(() -> ComponentService.refuseKindChange(null, ComponentKind.HELM));
		RelizaException doc = assertThrows(RelizaException.class,
				() -> ComponentService.refuseKindChange(null, ComponentKind.DOCUMENT));
		assertTrue(doc.getMessage().startsWith(DOCUMENT_TEXT), doc.getMessage());
		RelizaException board = assertThrows(RelizaException.class,
				() -> ComponentService.refuseKindChange(null, ComponentKind.BOARD_DOCUMENT));
		assertTrue(board.getMessage().startsWith(BOARD_TEXT), board.getMessage());
	}

	// T-2103: the create check refuses BOARD_DOCUMENT only; it fails if ever widened to DOCUMENT
	@Test
	void onlyBoardDocumentIsRefusedOnCreate() {
		RelizaException e = assertThrows(RelizaException.class,
				() -> ComponentService.refuseBoardDocumentKind(ComponentKind.BOARD_DOCUMENT));
		assertTrue(e.getMessage().startsWith(BOARD_TEXT), e.getMessage());
		for (ComponentKind k : new ComponentKind[] { ComponentKind.DOCUMENT, ComponentKind.GENERIC, ComponentKind.HELM, null }) {
			assertDoesNotThrow(() -> ComponentService.refuseBoardDocumentKind(k), String.valueOf(k));
		}
	}
}
