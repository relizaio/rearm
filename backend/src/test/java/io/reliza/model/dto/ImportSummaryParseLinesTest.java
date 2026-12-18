/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.service.CdxVexParser;

/**
 * FDAW-244 section 4 T-12 (F-6): the stored import summary keeps the CycloneDX parser's count line and the processing
 * errors after it. The result is built in {@code dispatch}'s order: the issuer-override line at index 0, the parser's
 * error lines (at most 12), then one line per statement that failed in processing.
 */
class ImportSummaryParseLinesTest {

    private static final String NA = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}";

    /** 30 unknown-state entries (indexes 0 to 29), one no-analysis entry (30) and one valid entry (31). */
    static String thirtyRefusedOneNoAnalysisOneValid() {
        StringBuilder b = new StringBuilder("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,"
            + "\"vulnerabilities\":[");
        for (int i = 0; i < 30; i++) {
            b.append("{\"id\":\"CVE-").append(i).append("\",\"analysis\":{\"state\":\"affected\"},")
                .append("\"affects\":[{\"ref\":\"pkg:npm/a@1\"}]},");
        }
        b.append("{\"id\":\"CVE-30\",\"affects\":[{\"ref\":\"pkg:npm/a@1\"}]},");
        b.append("{\"id\":\"CVE-31\",\"analysis\":").append(NA).append(",\"affects\":[{\"ref\":\"pkg:npm/a@1\"}]}]}");
        return b.toString();
    }

    @Test
    void theCountLineAndSevenProcessingErrorsAreKept() {
        List<String> parseLines = new CdxVexParser().parse(thirtyRefusedOneNoAnalysisOneValid()).errorMessages();
        assertEquals(12, parseLines.size());
        assertEquals("20 more entries were not imported", parseLines.get(11));

        VexImportResult r = new VexImportResult();
        r.getErrorMessages().add("Issuer override SELF ignored: raising trust needs Finding Analysis write at the "
            + "COMPONENT scope; the upload's own class VENDOR was used");
        r.getErrorMessages().addAll(parseLines);
        List<String> processing = new ArrayList<>();
        for (int n = 1; n <= 8; n++) processing.add("CVE-P-" + n + ": boom");
        r.getErrorMessages().addAll(processing);

        ImportSummary s = ImportSummary.fromResult(r);
        assertEquals(ImportSummary.MAX_ERROR_MESSAGES, s.getErrorMessages().size());
        List<String> expected = new ArrayList<>(r.getErrorMessages().subList(0, 13));
        expected.addAll(processing.subList(0, 7));
        assertEquals(expected, s.getErrorMessages());
        assertEquals("20 more entries were not imported", s.getErrorMessages().get(12));
        assertFalse(s.getErrorMessages().contains("CVE-P-8: boom"), "the eighth processing error is the one cut");
    }
}
