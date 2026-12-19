/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * FDAW-219 T-1: {@link ConclusionWithdrawal#validatedReason}, the free-text rule of a withdrawal reason (3.5).
 */
class ConclusionWithdrawalTest {

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "   ", "\t\n  "})
	void aMissingOrBlankReasonIsRefusedWithTheRequiredText(String reason) {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> ConclusionWithdrawal.validatedReason(reason));
		assertEquals("A reason is required to withdraw a residual risk conclusion.", e.getMessage());
	}

	@Test
	void theBoundIs2048CharactersAfterStripping() {
		String max = "r".repeat(2048);
		assertEquals(max, ConclusionWithdrawal.validatedReason(max));
		assertEquals(max, ConclusionWithdrawal.validatedReason("  " + max + "\n "));
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> ConclusionWithdrawal.validatedReason("r".repeat(2049)));
		assertEquals("withdrawal reason is longer than 2048 characters", e.getMessage());
		assertEquals(AssessmentFields.MAX_RESIDUAL_RISK_RATIONALE_LENGTH, ConclusionWithdrawal.MAX_REASON_LENGTH);
	}

	@Test
	void surroundingBlanksAreStripped() {
		assertEquals("wrong scope", ConclusionWithdrawal.validatedReason("  wrong scope \n"));
	}

	@Test
	void tabLineFeedAndCarriageReturnAreAllowed() {
		String multiLine = "Recorded at the wrong scope.\r\n\tIt belongs to the release record.";
		assertEquals(multiLine, ConclusionWithdrawal.validatedReason(multiLine));
	}

	@ParameterizedTest
	@ValueSource(strings = {"wrong\u0000scope", "wrong\u0007scope", "wrong \u202Eepocs", "wrong\uDB40\uDC41scope"})
	void aControlOrFormatCharacterIsRefused(String reason) {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> ConclusionWithdrawal.validatedReason(reason));
		assertEquals("withdrawal reason holds a control character", e.getMessage());
	}

	@Test
	void aUrlCredentialIsRefused() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> ConclusionWithdrawal.validatedReason("see https://user:pw@host/x"));
		assertEquals("withdrawal reason holds a URL credential", e.getMessage());
	}

	@Test
	void aPlainUrlIsAccepted() {
		assertEquals("see https://host/x", ConclusionWithdrawal.validatedReason("see https://host/x"));
	}
}
