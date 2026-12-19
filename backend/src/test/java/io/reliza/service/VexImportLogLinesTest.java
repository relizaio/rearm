/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.reliza.common.LogSafe;

/**
 * FDAW-232 T-11: {@link VexImportService#logLines}, the summary lines as the outcome log line writes them: at most 20,
 * each through {@link LogSafe#text}, then the count of the rest.
 */
class VexImportLogLinesTest {

    @Test
    void twentyFiveLinesGiveTwentyLogSafeEntriesAndACount() {
        String hostile = ("a\nb\rc\u202E" + "x".repeat(300)).substring(0, 300);
        List<String> lines = new ArrayList<>();
        lines.add(hostile);
        IntStream.range(1, 25).forEach(i -> lines.add("line" + i));

        String out = VexImportService.logLines(lines);

        assertTrue(out.chars().allMatch(c -> c >= 0x20 && c <= 0x7E), out);
        assertTrue(out.endsWith(" (+5 more)"), out);
        String expected = "[" + LogSafe.text(hostile) + ", "
            + String.join(", ", IntStream.range(1, 20).mapToObj(i -> "line" + i).toList()) + "] (+5 more)";
        assertEquals(expected, out);
        assertTrue(LogSafe.text(hostile).endsWith("..."));
        assertEquals(259, LogSafe.text(hostile).length());
        assertFalse(out.contains("line20"));
    }

    @Test
    void threePlainLinesHaveNoCount() {
        assertEquals("[a, b, c]", VexImportService.logLines(List.of("a", "b", "c")));
    }

    @Test
    void exactlyTwentyLinesHaveNoCount() {
        List<String> lines = IntStream.range(0, 20).mapToObj(i -> "l" + i).toList();
        String out = VexImportService.logLines(lines);
        assertFalse(out.contains("more)"), out);
        assertTrue(out.endsWith("l19]"), out);
    }
}
