/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.CdxVexParserUnreadableEntryTest.doc;
import static io.reliza.service.CdxVexParserUnreadableEntryTest.entry;
import static io.reliza.service.CdxVexParserUnreadableEntryTest.unknownState;
import static io.reliza.service.CdxVexParserUnreadableEntryTest.valid;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.CdxVexParseResult.SkippedEntry;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.VexParseResult;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * FDAW-244 section 4 T-5 and T-11: an entry the library still refuses after the enum checks is isolated by parsing
 * the kept entries one by one (3.2 step 4), within the bound {@code relizaprops.vexImport.maxProposals}; the
 * refused-entry error lines and the per-entry log lines are capped, with a count line for the rest.
 */
class CdxVexParserUnreadableFallbackTest {

    static final String GENERIC = "the entry holds a value the CycloneDX parser does not accept (outside the CycloneDX "
        + "schema)";
    static final String BAD_SCORE = "\"ratings\":[{\"score\":\"abc\"}],";

    private final CdxVexParser p = new CdxVexParser();

    private static String badScore(String id) {
        return entry(id, CdxVexParserUnreadableEntryTest.NA, BAD_SCORE);
    }

    private static List<Integer> indexes(CdxVexParseResult r) {
        return r.statements().stream().map(CdxVexStatement::statementIndex).toList();
    }

    // ---- T-5 ------------------------------------------------------------------------------------

    private static String withComponents(String... entries) {
        return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":[{\"bom-ref\":"
            + "\"comp-b\",\"type\":\"library\",\"name\":\"b\",\"purl\":\"pkg:npm/b@2.0.0\"}],\"vulnerabilities\":["
            + String.join(",", entries) + "]}";
    }

    private static final String VIA_BOM_REF = "{\"id\":\"CVE-2\",\"analysis\":" + CdxVexParserUnreadableEntryTest.NA
        + ",\"affects\":[{\"ref\":\"comp-b\"}]}";

    @Test
    void anEntryTheLibraryStillRefusesIsIsolatedAndTheComponentsTableSurvives() {
        CdxVexParseResult r = p.parseRaw(withComponents(valid("CVE-0"), badScore("CVE-1"), VIA_BOM_REF));
        assertNull(r.docError());
        assertEquals(List.of(0, 2), indexes(r));
        assertEquals(List.of(new SkippedEntry(1, "CVE-1", GENERIC)), r.skipped());
        assertEquals(List.of("pkg:npm/b@2.0.0"), r.statements().get(1).productPurls(),
            "the bom-ref resolves through the whole document's components");
    }

    @Test
    void aNoAnalysisEntryAfterAFallbackRefusedEntryKeepsItsDocumentIndex() {
        CdxVexParseResult r = p.parseRaw(withComponents(valid("CVE-0"), badScore("CVE-1"), VIA_BOM_REF,
            entry("CVE-3", null)));
        assertEquals(List.of(0, 2), indexes(r));
        assertEquals(List.of(new SkippedEntry(1, "CVE-1", GENERIC), new SkippedEntry(3, "CVE-3")), r.skipped());
        assertEquals(1, r.skippedNoAnalysis());
    }

    @Test
    void stepTwoAndTheFallbackTogetherKeepDocumentOrder() {
        CdxVexParseResult r = p.parseRaw(doc(badScore("CVE-0"), unknownState("CVE-1"), valid("CVE-2")));
        assertEquals(List.of(2), indexes(r));
        assertEquals(List.of(0, 1), r.skipped().stream().map(SkippedEntry::index).toList());
        assertEquals(GENERIC, r.skipped().get(0).unreadableReason());
    }

    // ---- T-11: the fallback bound -------------------------------------------------------------------

    @Test
    void aboveTheBoundTheFallbackGivesTheDocumentError() {
        p.setMaxFallbackEntries(3);
        String d = doc(valid("CVE-0"), badScore("CVE-1"), valid("CVE-2"), valid("CVE-3"));
        CdxVexParseResult r = p.parseRaw(d);
        String error = "the document has more than 3 vulnerability entries and at least one holds a value the "
            + "CycloneDX parser does not accept; fix that entry or split the document";
        assertEquals(error, r.docError());
        assertEquals(List.of(), r.statements());
        assertEquals(List.of(), r.skipped());
        assertEquals(List.of(error), p.parse(d).errorMessages());
    }

    @Test
    void atTheBoundTheFallbackRuns() {
        p.setMaxFallbackEntries(3);
        CdxVexParseResult r = p.parseRaw(doc(valid("CVE-0"), badScore("CVE-1"), valid("CVE-2")));
        assertNull(r.docError());
        assertEquals(List.of(0, 2), indexes(r));
        assertEquals(List.of(new SkippedEntry(1, "CVE-1", GENERIC)), r.skipped());
    }

    @Test
    void theBoundAppliesOnlyWhenTheFallbackIsNeeded() {
        p.setMaxFallbackEntries(3);
        CdxVexParseResult r = p.parseRaw(doc(valid("CVE-0"), valid("CVE-1"), valid("CVE-2"), valid("CVE-3")));
        assertNull(r.docError());
        assertEquals(List.of(0, 1, 2, 3), indexes(r));
        CdxVexParseResult refusedInStepTwo = p.parseRaw(doc(valid("CVE-0"), unknownState("CVE-1"), valid("CVE-2"),
            valid("CVE-3"), valid("CVE-4")));
        assertNull(refusedInStepTwo.docError(), "step 2 refusals need no fallback");
        assertEquals(List.of(0, 2, 3, 4), indexes(refusedInStepTwo));
    }

    @Test
    void theDefaultBoundIsTheReleaseImportsRowBound() {
        assertEquals(VexImportService.DEFAULT_MAX_PROPOSALS, ReflectionTestUtils.getField(new CdxVexParser(),
            "maxFallbackEntries"));
    }

    // ---- T-11: the line caps ----------------------------------------------------------------------

    /** {@code refused} unknown-state entries (indexes 0 to refused - 1) then one valid entry. */
    private static String refused(int refused) {
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < refused; i++) entries.add(unknownState("CVE-" + i));
        entries.add(valid("CVE-" + refused));
        return doc(entries.toArray(String[]::new));
    }

    private static String line(int index) {
        return "vulnerabilities[" + index + "] CVE-" + index + ": " + CdxVexParserUnreadableEntryTest.STATE_TEXT
            + "; the entry was not imported";
    }

    @Test
    void thirtyRefusedEntriesGiveTenLinesAndACountLine() {
        VexParseResult parsed = p.parse(refused(30));
        assertEquals(1, parsed.entries().size());
        assertEquals(30, parsed.invalidStatements());
        assertEquals(30, p.parseRaw(refused(30)).skipped().size());
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 10; i++) expected.add(line(i));
        expected.add("20 more entries were not imported");
        assertEquals(expected, parsed.errorMessages());
    }

    @Test
    void tenRefusedEntriesGiveNoCountLineAndElevenGiveOne() {
        List<String> ten = p.parse(refused(10)).errorMessages();
        assertEquals(10, ten.size());
        assertEquals(line(9), ten.get(9));
        List<String> eleven = p.parse(refused(11)).errorMessages();
        assertEquals(11, eleven.size());
        assertEquals(line(9), eleven.get(9));
        assertEquals("1 more entries were not imported", eleven.get(10));
    }

    @Test
    void theLogLinesAreCappedAtTwentyOverBothKinds() {
        List<SkippedEntry> skipped = p.parseRaw(refused(30)).skipped();
        List<String> lines = CdxVexParser.entryLogLines(skipped);
        assertEquals(21, lines.size());
        for (int i = 0; i < 20; i++) {
            assertEquals("CDX-VEX: vulnerabilities[" + i + "] CVE-" + i + " skipped: "
                + CdxVexParserUnreadableEntryTest.STATE_TEXT, lines.get(i));
        }
        assertEquals("CDX-VEX: 10 more vulnerability entries were skipped and not logged one by one", lines.get(20));

        List<SkippedEntry> mixed = new ArrayList<>();
        for (int i = 0; i < 15; i++) mixed.add(new SkippedEntry(i, "CVE-" + i, "r"));
        for (int i = 15; i < 25; i++) mixed.add(new SkippedEntry(i, "CVE-" + i));
        List<String> mixedLines = CdxVexParser.entryLogLines(mixed);
        assertEquals(21, mixedLines.size());
        assertEquals("CDX-VEX: vulnerability CVE-15 has no analysis block, skipping", mixedLines.get(15));
        assertEquals("CDX-VEX: 5 more vulnerability entries were skipped and not logged one by one", mixedLines.get(20));
    }

    @Test
    void theLogLinesCarryNoDocumentCharacterOutsidePrintableAscii() {
        List<String> lines = CdxVexParser.entryLogLines(List.of(new SkippedEntry(0, "a\nb\u202Ec", "x\u0007"),
            new SkippedEntry(1, null)));
        assertEquals(List.of("CDX-VEX: vulnerabilities[0] a?b?c skipped: x?",
            "CDX-VEX: vulnerability - has no analysis block, skipping"), lines);
    }
}
