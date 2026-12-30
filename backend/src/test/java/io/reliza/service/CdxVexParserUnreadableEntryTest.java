/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.reliza.common.Utils;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.cyclonedx.model.vulnerability.Vulnerability;
import org.cyclonedx.parsers.JsonParser;
import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisState;
import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.CdxVexParseResult.SkippedEntry;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexParseResult;

/**
 * FDAW-244 section 4 T-1 to T-4 and T-6: a vulnerabilities[] entry the CycloneDX parser cannot read (an unknown or
 * non-string value in one of the library's six enum-typed fields, a non-object entry or analysis) is skipped with its
 * reason at its document index, and every other entry is still parsed. The fallback and the bounds are in
 * {@link CdxVexParserUnreadableFallbackTest}.
 */
class CdxVexParserUnreadableEntryTest {

    static final String P = "pkg:npm/a@1";
    static final String NA = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}";
    static final String STATE_TEXT = "analysis.state \"affected\" is not a CycloneDX analysis state (resolved, "
        + "resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected)";

    private final CdxVexParser p = new CdxVexParser();

    static String doc(String... entries) {
        return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"vulnerabilities\":["
            + String.join(",", entries) + "]}";
    }

    /** An entry with the id, the analysis JSON (or none when null) and extra members (each ending with a comma). */
    static String entry(String id, String analysis, String extra) {
        return "{\"id\":\"" + id + "\"," + extra + (analysis == null ? "" : "\"analysis\":" + analysis + ",")
            + "\"affects\":[{\"ref\":\"" + P + "\"}]}";
    }

    static String entry(String id, String analysis) {
        return entry(id, analysis, "");
    }

    static String valid(String id) {
        return entry(id, NA);
    }

    static String unknownState(String id) {
        return entry(id, "{\"state\":\"affected\"}");
    }

    private static List<Integer> indexes(CdxVexParseResult r) {
        return r.statements().stream().map(CdxVexStatement::statementIndex).toList();
    }

    /** A two-entry document whose entry 1 is refused with exactly {@code reason}; entry 0 is parsed. */
    private void assertRefused(String refusedEntry, String reason) {
        CdxVexParseResult r = p.parseRaw(doc(valid("CVE-0"), refusedEntry));
        assertNull(r.docError(), refusedEntry);
        assertEquals(List.of(0), indexes(r), refusedEntry);
        assertEquals("CVE-0", r.statements().get(0).vulnerabilityId());
        assertEquals(1, r.skipped().size(), refusedEntry + ": " + r.skipped());
        assertEquals(1, r.skipped().get(0).index(), refusedEntry);
        assertEquals(reason, r.skipped().get(0).unreadableReason(), refusedEntry);
        assertEquals(0, r.skippedNoAnalysis(), refusedEntry);
    }

    /** A two-entry document whose two entries are both parsed; the statement of entry 1. */
    private CdxVexStatement assertAccepted(String acceptedEntry) {
        CdxVexParseResult r = p.parseRaw(doc(valid("CVE-0"), acceptedEntry));
        assertNull(r.docError(), acceptedEntry);
        assertEquals(List.of(), r.skipped(), acceptedEntry);
        assertEquals(List.of(0, 1), indexes(r), acceptedEntry);
        return r.statements().get(1);
    }

    // ---- T-1 ------------------------------------------------------------------------------------

    @Test
    void anUnknownStateSkipsThatEntryAndTheOthersAreParsedAtTheirDocumentIndex() {
        String d = doc(valid("CVE-0"), unknownState("CVE-1"), valid("CVE-2"));
        CdxVexParseResult r = p.parseRaw(d);
        assertNull(r.docError());
        assertEquals(List.of(0, 2), indexes(r));
        assertEquals(List.of(new SkippedEntry(1, "CVE-1", STATE_TEXT)), r.skipped());
        assertEquals(0, r.skippedNoAnalysis());

        VexParseResult parsed = p.parse(d);
        assertEquals(2, parsed.entries().size());
        assertEquals(1, parsed.invalidStatements());
        assertEquals(List.of("vulnerabilities[1] CVE-1: " + STATE_TEXT + "; the entry was not imported"),
            parsed.errorMessages());
    }

    // ---- T-13 (round 5, tester T-1): a UTF-8 byte order mark in front -----------------------------

    /** The document's UTF-8 bytes with EF BB BF in front, decoded as every caller does, so the text starts with U+FEFF. */
    static String withByteOrderMark(String d) {
        byte[] body = d.getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[body.length + 3];
        bytes[0] = (byte) 0xEF;
        bytes[1] = (byte) 0xBB;
        bytes[2] = (byte) 0xBF;
        System.arraycopy(body, 0, bytes, 3, body.length);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void aByteOrderMarkInFrontStillSkipsOnlyTheUnreadableEntry() {
        String d = withByteOrderMark(doc(valid("CVE-0"), unknownState("CVE-1"), valid("CVE-2")));
        assertEquals('\uFEFF', d.charAt(0));
        CdxVexParseResult r = p.parseRaw(d);
        assertNull(r.docError());
        assertEquals(List.of(0, 2), indexes(r));
        assertEquals(List.of(new SkippedEntry(1, "CVE-1", STATE_TEXT)), r.skipped());
        assertEquals(0, r.skippedNoAnalysis());

        VexParseResult parsed = p.parse(d);
        assertEquals(2, parsed.entries().size());
        assertEquals(1, parsed.invalidStatements());
        assertEquals(List.of("vulnerabilities[1] CVE-1: " + STATE_TEXT + "; the entry was not imported"),
            parsed.errorMessages());
    }

    @Test
    void aByteOrderMarkInFrontOfAValidDocumentParsesAsWithoutIt() {
        String plain = doc(valid("CVE-0"), valid("CVE-1"), valid("CVE-2"));
        CdxVexParseResult withMark = p.parseRaw(withByteOrderMark(plain));
        CdxVexParseResult without = p.parseRaw(plain);
        assertNull(withMark.docError());
        assertEquals(List.of(), withMark.skipped());
        assertEquals(List.of(0, 1, 2), indexes(withMark));
        assertEquals(without.statements(), withMark.statements());
    }

    // ---- T-2 ------------------------------------------------------------------------------------

    @Test
    void anUnknownJustificationOrResponseInEveryShapeTheLibraryReadsIsRefused() {
        String unknownResponse = "analysis.response \"bogus\" is not a CycloneDX response";
        assertRefused(entry("CVE-1", "{\"state\":\"not_affected\",\"justification\":\"protected_by_magic\"}"),
            "analysis.justification \"protected_by_magic\" is not a CycloneDX justification");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":[\"bogus\"]}"), unknownResponse);
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":[1]}"),
            "analysis.response holds a value that is not a string");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":\"update\"}"),
            "analysis.response is not an array");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":\"bogus\"}"),
            "analysis.response is not an array");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":{\"response\":\"bogus\"}}"),
            unknownResponse);
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":{\"response\":[\"bogus\"]}}"),
            unknownResponse);
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":{\"response\":3}}"),
            "analysis.responses.response is not a string or an array");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":\"update\"}"),
            "analysis.responses is not a JSON object");
        assertRefused(entry("CVE-1", "{\"state\":\"exploitable\",\"justification\":3}"),
            "analysis.justification is not a string");
    }

    @Test
    void theResponseShapesTheLibraryReadsAreAcceptedAsToday() {
        assertEquals(List.of(),
            assertAccepted(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":null}")).responses());
        assertEquals(List.of(),
            assertAccepted(entry("CVE-1", "{\"state\":\"exploitable\",\"response\":[]}")).responses());
        assertEquals(List.of(AnalysisResponse.UPDATE), assertAccepted(
            entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":{\"response\":\"update\"}}")).responses());
        assertEquals(List.of(AnalysisResponse.UPDATE), assertAccepted(
            entry("CVE-1", "{\"state\":\"exploitable\",\"responses\":{\"response\":[\"update\"]}}")).responses());
        assertEquals(List.of(AnalysisResponse.UPDATE), assertAccepted(entry("CVE-1",
            "{\"state\":\"exploitable\",\"response\":[\"update\"],\"responses\":{\"response\":\"bogus\"}}"))
            .responses(), "the legacy key is not read when response is present, as the library does");
    }

    // ---- T-3 ------------------------------------------------------------------------------------

    @Test
    void aNonStringValueIsRefusedNeverReadByItsOrdinal() {
        assertRefused(entry("CVE-1", "{\"state\":2}"), "analysis.state is not a string");
        assertRefused(entry("CVE-1", "{\"state\":{\"x\":1}}"), "analysis.state is not a string");
        assertRefused(entry("CVE-1", "\"x\""), "analysis is not a JSON object");
        assertRefused("\"CVE-1\"", "the entry is not a JSON object");
        assertNull(p.parseRaw(doc(valid("CVE-0"), "\"CVE-1\"")).skipped().get(0).id(), "a string entry has no id");
    }

    @Test
    void theRatingAndVersionEnumsAreCheckedForTypeAndExactSpelling() {
        assertRefused(entry("CVE-1", NA, "\"ratings\":[{\"severity\":0}],"), "ratings: severity is not a string");
        assertRefused(entry("CVE-1", NA, "\"ratings\":[{\"method\":6,\"severity\":\"low\"}],"),
            "ratings: method is not a string");
        assertRefused("{\"id\":\"CVE-1\",\"analysis\":" + NA + ",\"affects\":[{\"ref\":\"" + P
            + "\",\"versions\":[{\"version\":\"1\",\"status\":0}]}]}", "affects: version status is not a string");
        assertRefused(entry("CVE-1", NA, "\"ratings\":[{\"severity\":\"catastrophic\"}],"),
            "ratings: severity \"catastrophic\" is not a CycloneDX severity (critical, high, medium, low, info, none, "
                + "unknown)");
        assertRefused(entry("CVE-1", NA, "\"ratings\":[{\"severity\":\"HIGH\"}],"),
            "ratings: severity \"HIGH\" is not a CycloneDX severity (critical, high, medium, low, info, none, unknown)");
        assertRefused(entry("CVE-1", NA, "\"ratings\":[{\"method\":\"OTHER\"}],"),
            "ratings: method \"OTHER\" is not a CycloneDX rating method (CVSSv2, CVSSv3, CVSSv31, CVSSv4, OWASP, SSVC, "
                + "other)");
        assertRefused("{\"id\":\"CVE-1\",\"analysis\":" + NA + ",\"affects\":[{\"ref\":\"" + P
            + "\",\"versions\":[{\"version\":\"1\",\"status\":\"bogus\"}]}]}",
            "affects: version status \"bogus\" is not a CycloneDX version status (affected, unaffected, unknown)");
        assertRefused(entry("CVE-1", NA, "\"ratings\":{\"rating\":{\"severity\":1}},"),
            "ratings: severity is not a string");
    }

    @Test
    void validRatingAndVersionValuesAreParsedAsToday() {
        assertEquals(VulnerabilitySeverity.HIGH, assertAccepted(
            entry("CVE-1", NA, "\"ratings\":[{\"severity\":\"high\",\"method\":\"CVSSv31\"}],")).severity());
        assertEquals(VulnerabilitySeverity.LOW, assertAccepted(
            entry("CVE-1", NA, "\"ratings\":[{\"severity\":\"low\",\"method\":\"other\"}],")).severity());
        assertNull(assertAccepted(entry("CVE-1", NA, "\"ratings\":[{\"severity\":null}],")).severity());
        assertAccepted("{\"id\":\"CVE-1\",\"analysis\":" + NA + ",\"affects\":[{\"ref\":\"" + P
            + "\",\"versions\":[{\"version\":\"1\",\"status\":\"unaffected\"}]}]}");
        assertAccepted(entry("CVE-1", NA, "\"ratings\":[{\"severity\":\"low\",\"justification\":\"0\"}],"));
    }

    // ---- T-4 ------------------------------------------------------------------------------------

    @Test
    void aNullOrAbsentStateIsAcceptedAndUpperCaseIsRefused() {
        assertNull(assertAccepted(entry("CVE-1", "{\"state\":null,\"detail\":\"d\"}")).state());
        assertNull(assertAccepted(entry("CVE-1", "{\"detail\":\"d\"}")).state());
        assertRefused(entry("CVE-1", "{\"state\":\"NOT_AFFECTED\"}"), "analysis.state \"NOT_AFFECTED\" is not a "
            + "CycloneDX analysis state (resolved, resolved_with_pedigree, exploitable, in_triage, false_positive, "
            + "not_affected)");
    }

    @Test
    void aLongValueWithAControlCharacterIsShownCutWithAQuestionMark() {
        String value = "\u0001" + "x".repeat(99);
        CdxVexParseResult r = p.parseRaw(doc(valid("CVE-0"),
            entry("CVE-1", "{\"state\":" + VexImportPreviewTest.json(value) + "}")));
        String shown = "?" + "x".repeat(63) + "...";
        assertEquals("analysis.state \"" + shown + "\" is not a CycloneDX analysis state (resolved, "
            + "resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected)",
            r.skipped().get(0).unreadableReason());
    }

    @Test
    void theIdAndTheValueInTheErrorLineCarryNoLineBreakOrFormatCharacter() {
        String id = "CVE-\n" + "\u202E" + "y".repeat(94);
        assertEquals(100, id.length());
        String d = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"vulnerabilities\":["
            + "{\"id\":" + VexImportPreviewTest.json(id) + ",\"analysis\":{\"state\":"
            + VexImportPreviewTest.json("bad\u202Estate") + "}}]}";
        List<String> errors = p.parse(d).errorMessages();
        assertEquals(1, errors.size());
        String line = errors.get(0);
        String shownId = "CVE-??" + "y".repeat(58) + "...";
        assertEquals("vulnerabilities[0] " + shownId + ": analysis.state \"bad?state\" is not a CycloneDX analysis "
            + "state (resolved, resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected); the entry "
            + "was not imported", line);
        assertFalse(line.contains("\u202E"));
        assertFalse(line.contains("\n"));
    }

    @Test
    void shownReplacesFormatCharactersAndCutsByCodePoint() {
        assertEquals("a?b?c?d", CdxVexParser.shown("a\u200Bb\uFEFFc\u202Ed", "-"));
        assertEquals("-", CdxVexParser.shown(null, "-"));
        String smile = new String(Character.toChars(0x1F600));
        String value = "a".repeat(63) + smile + "b".repeat(6);
        assertEquals(70, value.codePointCount(0, value.length()));
        assertEquals("a".repeat(63) + smile + "...", CdxVexParser.shown(value, "-"));
        String exactly = "a".repeat(63) + smile;
        assertEquals(exactly, CdxVexParser.shown(exactly, "-"), "64 code points are not cut");
    }

    // ---- T-6 ------------------------------------------------------------------------------------

    @Test
    void aValidDocumentParsesAsTheLibraryReadsItWithEveryIndexInOrder() throws Exception {
        String fixture = CdxVexParserReleaseImportTest.fixture("rearm-full.cdx.json");
        CdxVexParseResult r = p.parseRaw(fixture);
        assertNull(r.docError());
        List<Vulnerability> lib = new JsonParser()
            .parse(fixture.getBytes(StandardCharsets.UTF_8)).getVulnerabilities();
        assertEquals(lib.size(), r.statements().size() + r.skipped().size());
        assertTrue(r.skipped().stream().noneMatch(SkippedEntry::unreadable));
        int s = 0;
        for (int i = 0; i < lib.size(); i++) {
            if (lib.get(i).getAnalysis() == null) continue;
            CdxVexStatement st = r.statements().get(s++);
            assertEquals(i, st.statementIndex());
            assertEquals(Utils.CDX_OM.writeValueAsString(lib.get(i)), st.rawJson());
        }
    }

    @Test
    void theNoAnalysisMessageIsUnchanged() {
        VexParseResult parsed = p.parse(doc(valid("CVE-0"), entry("CVE-1", null)));
        assertEquals(1, parsed.invalidStatements());
        assertEquals(List.of("1 vulnerability entry skipped: no analysis block (a CycloneDX vulnerability without an "
            + "analysis section carries no exploitability statement to import)"), parsed.errorMessages());
    }

    @Test
    void aMixedDocumentKeepsEveryIndexTheDocumentsOwn() {
        String d = doc(unknownState("CVE-0"), entry("CVE-1", null), valid("CVE-2"));
        CdxVexParseResult r = p.parseRaw(d);
        assertEquals(1, r.skippedNoAnalysis());
        assertEquals(List.of(new SkippedEntry(0, "CVE-0", STATE_TEXT),
            new SkippedEntry(1, "CVE-1")), r.skipped());
        assertEquals(List.of(2), indexes(r));
        VexParseResult parsed = p.parse(d);
        assertEquals(2, parsed.invalidStatements());
        assertEquals(2, parsed.errorMessages().size());
        assertEquals("vulnerabilities[0] CVE-0: " + STATE_TEXT + "; the entry was not imported",
            parsed.errorMessages().get(1));
    }

    @Test
    void anEntryWithoutAnIdIsShownAsNoId() {
        VexParseResult parsed = p.parse(doc(valid("CVE-0"), "{\"analysis\":{\"state\":\"affected\"}}"));
        assertEquals("vulnerabilities[1] (no id): " + STATE_TEXT + "; the entry was not imported",
            parsed.errorMessages().get(0));
    }

    @Test
    void theStatementOfAKeptEntryIsTheSameWithOrWithoutARefusedNeighbour() {
        CdxVexStatement alone = p.parseRaw(doc(valid("CVE-2"))).statements().get(0);
        CdxVexStatement beside = p.parseRaw(doc(unknownState("CVE-1"), valid("CVE-2"))).statements().get(0);
        assertEquals(alone.rawJson(), beside.rawJson());
        assertEquals(AnalysisState.NOT_AFFECTED, beside.state());
        assertEquals(1, beside.statementIndex());
    }
}
