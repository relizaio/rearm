/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

import io.reliza.model.dto.OpenVexStatement;
import io.reliza.model.dto.VexParseResult;
import io.reliza.model.dto.OpenVexValidationResult;

class OpenVexStatementValidatorTest {

    private final OpenVexStatementValidator v = new OpenVexStatementValidator();

    private OpenVexStatement stmt(String status, String just, String impact, String action) {
        return new OpenVexStatement("CVE-2024-1", List.of("pkg:maven/x/y@1"), status, just, impact, action);
    }

    @Test
    void unknownStatusRejected() {
        assertFalse(v.validate(stmt("garbage", null, null, null)).valid());
    }

    /** FDAW-232 T-12: 80 code points, U+202E third, LF tenth. */
    private static final String HOSTILE_STATUS = "no\u202Et_affe\nc" + "z".repeat(69);

    private static final String HOSTILE_JUSTIFICATION = "comp\u200Bonent\r" + "q".repeat(69);

    /** FDAW-232 T-12 (a): an unknown status is shown, not echoed. */
    @Test
    void anUnknownStatusIsShownNotEchoed() {
        assertEquals(80, HOSTILE_STATUS.codePointCount(0, HOSTILE_STATUS.length()));
        OpenVexValidationResult r = v.validate(stmt(HOSTILE_STATUS, null, null, null));
        assertFalse(r.valid());
        assertEquals(1, r.errors().size());
        String m = r.errors().get(0);
        String rendered = CdxVexParser.shown(HOSTILE_STATUS, "null");
        assertTrue(m.endsWith(" (was: " + rendered + ")"), m);
        assertTrue(rendered.endsWith("..."), rendered);
        assertFalse(m.contains("\u202E"));
        assertFalse(m.contains("\n"));
        assertFalse(m.contains(HOSTILE_STATUS));
    }

    /** FDAW-232 T-12 (b): null and short printable values read as before. */
    @Test
    void nullAndPlainStatusesReadAsBefore() {
        assertTrue(v.validate(stmt(null, null, null, null)).errors().get(0).endsWith("(was: null)"));
        assertTrue(v.validate(stmt("garbage", null, null, null)).errors().get(0).endsWith("(was: garbage)"));
    }

    /** FDAW-232 T-12 (c): an unknown justification is shown, not echoed; a known one still validates. */
    @Test
    void anUnknownJustificationIsShownNotEchoed() {
        OpenVexValidationResult r = v.validate(stmt("not_affected", HOSTILE_JUSTIFICATION, null, null));
        assertFalse(r.valid());
        String m = r.errors().get(0);
        assertEquals("justification not a known enum: " + CdxVexParser.shown(HOSTILE_JUSTIFICATION, "null"), m);
        assertFalse(m.contains("\u200B"));
        assertFalse(m.contains("\r"));
        assertTrue(v.validate(stmt("not_affected", "component_not_present", null, null)).valid());
    }

    /** FDAW-232 T-12 (d): the parser hands the rendered line on, as the upload summary stores it. */
    @Test
    void theParserCarriesTheRenderedLine() {
        String doc = "{\"statements\":[{\"vulnerability\":{\"name\":\"CVE-2024-1\"},"
            + "\"products\":[{\"@id\":\"pkg:maven/x/y@1\"}],\"status\":\""
            + HOSTILE_STATUS.replace("\n", "\\n") + "\"}]}";
        VexParseResult r = new OpenVexParser(new OpenVexStatementValidator()).parse(doc);
        assertEquals(1, r.invalidStatements());
        assertTrue(r.errorMessages().stream()
            .anyMatch(e -> e.endsWith(" (was: " + CdxVexParser.shown(HOSTILE_STATUS, "null") + ")")), r.errorMessages().toString());
    }

    @Test
    void notAffectedRequiresJustificationOrImpact() {
        assertFalse(v.validate(stmt("not_affected", null, null, null)).valid());
        assertTrue(v.validate(stmt("not_affected", "vulnerable_code_not_present", null, null)).valid());
        assertTrue(v.validate(stmt("not_affected", null, "explained", null)).valid());
    }

    @Test
    void notAffectedForbidsActionStatement() {
        assertFalse(v.validate(stmt("not_affected", "vulnerable_code_not_present", null, "do something")).valid());
    }

    @Test
    void affectedRequiresActionStatement() {
        assertFalse(v.validate(stmt("affected", null, null, null)).valid());
        assertTrue(v.validate(stmt("affected", null, null, "upgrade")).valid());
    }

    @Test
    void affectedForbidsJustificationAndImpact() {
        assertFalse(v.validate(stmt("affected", "vulnerable_code_not_present", null, "upgrade")).valid());
        assertFalse(v.validate(stmt("affected", null, "impact text", "upgrade")).valid());
    }

    @Test
    void fixedForbidsAllOptionalFields() {
        assertTrue(v.validate(stmt("fixed", null, null, null)).valid());
        assertFalse(v.validate(stmt("fixed", "vulnerable_code_not_present", null, null)).valid());
        assertFalse(v.validate(stmt("fixed", null, "impact", null)).valid());
        assertFalse(v.validate(stmt("fixed", null, null, "action")).valid());
    }

    @Test
    void underInvestigationForbidsAllOptionalFields() {
        assertTrue(v.validate(stmt("under_investigation", null, null, null)).valid());
        assertFalse(v.validate(stmt("under_investigation", "vulnerable_code_not_present", null, null)).valid());
    }

    @Test
    void unknownJustificationRejected() {
        assertFalse(v.validate(stmt("not_affected", "made_up_value", null, null)).valid());
    }
}
