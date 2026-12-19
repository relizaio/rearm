/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * FDAW-232 T-1: {@link VexImportService#freeTextProblem}, the free-text rule of the upload and supplier pipeline and of
 * the accept (FDAW-175 3.2 step 7 (c)): 20 000 characters per field, no control or invisible formatting character,
 * refuse in the order details, recommendation, workaround, length before characters, never echo the text.
 */
class VexImportServiceFreeTextTest {

    private static final String DETAILS_TOO_LONG = "The VEX details is longer than 20000 characters";
    private static final String RECOMMENDATION_CHARS =
        "The VEX recommendation holds a control or invisible formatting character";
    private static final String WORKAROUND_CHARS = "The VEX workaround holds a control or invisible formatting character";

    @Test
    void nullEmptyAndPlainTextsPass() {
        assertNull(VexImportService.freeTextProblem(null, null, null));
        assertNull(VexImportService.freeTextProblem("", "", ""));
        assertNull(VexImportService.freeTextProblem("Not reachable", "Upgrade to 2.0", "Turn the feature off"));
    }

    @Test
    void exactly20000CharactersPassAnd20001AreRefused() {
        assertNull(VexImportService.freeTextProblem("a".repeat(20_000), null, null));
        assertEquals(DETAILS_TOO_LONG, VexImportService.freeTextProblem("a".repeat(20_001), null, null));
    }

    @Test
    void aBidiOverrideInRecommendationIsRefused() {
        assertEquals(RECOMMENDATION_CHARS, VexImportService.freeTextProblem(null, "upgrade \u202E now", null));
    }

    @Test
    void aZeroWidthSpaceInWorkaroundIsRefused() {
        assertEquals(WORKAROUND_CHARS, VexImportService.freeTextProblem(null, null, "turn\u200Boff"));
    }

    @Test
    void tabAndLineBreaksPass() {
        assertNull(VexImportService.freeTextProblem("a\tb\nc\r\nd", "x\ty", "p\rq"));
    }

    @Test
    void theFirstFieldInOrderWins() {
        assertEquals(DETAILS_TOO_LONG,
            VexImportService.freeTextProblem("a".repeat(20_001), "bad \u202E", "bad \u200B"));
    }

    @Test
    void lengthIsCheckedBeforeCharacters() {
        assertEquals(DETAILS_TOO_LONG,
            VexImportService.freeTextProblem("\u202E" + "a".repeat(20_001), null, null));
    }

    @Test
    void noMessageEchoesTheText() {
        String recommendation = "Q\u202EZ";
        String m = VexImportService.freeTextProblem(null, recommendation, null);
        assertFalse(m.contains("\u202E"));
        assertFalse(m.contains("Q"));
        assertFalse(m.contains("Z"));
        String workaround = "J\u200BK";
        String w = VexImportService.freeTextProblem(null, null, workaround);
        assertFalse(w.contains("\u200B"));
        assertFalse(w.contains("J"));
        assertFalse(w.contains("K"));
        String long1 = "#".repeat(20_001);
        assertFalse(VexImportService.freeTextProblem(long1, null, null).contains("#"));
    }
}
