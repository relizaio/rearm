/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.OpenVexParseResult;
import io.reliza.model.dto.OpenVexStatement;
import io.reliza.model.dto.StatementRef;
import io.reliza.model.dto.StatementRef.RefKind;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-1b (F-3): the references, aliases and timestamps the OpenVEX parser reads for the
 * release VEX import, on the hand-written {@code vexctl-subcomponents.openvex.json} and ReARM's own
 * {@code rearm.openvex.json}.
 */
class OpenVexParserReleaseImportTest {

    private final OpenVexParser p = new OpenVexParser(new OpenVexStatementValidator());

    {
        p.inverseMapper = new OpenVexInverseMapper();
    }

    private static final String IMAGE = "pkg:oci/fixture-image@sha256%3A0d1c3f6a5b2e4d7c8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c0d1e"
        + "?repository_url=registry.example.com/images";

    private List<CdxVexStatement> statements(String name) {
        OpenVexParseResult r = p.parseRaw(CdxVexParserReleaseImportTest.fixture(name));
        assertNull(r.docError());
        assertTrue(r.invalid().isEmpty(), "invalid " + r.invalid());
        return r.valid().stream().map(s -> p.toCanonicalEntry(s).statement()).toList();
    }

    @Test
    void subcomponentsAreTheReferencesWithTheImageAsTheirTopProduct() {
        CdxVexStatement s = statements("vexctl-subcomponents.openvex.json").get(0);
        assertEquals(List.of(new StatementRef("pkg:npm/fixture-left-pad@1.3.0", IMAGE, RefKind.PURL),
            new StatementRef("pkg:npm/fixture-minimist@1.2.5", IMAGE, RefKind.PURL)), s.references());
        assertEquals(List.of("GHSA-aaaa-bbbb-cccc"), s.aliasIds());
        assertEquals(0, s.statementIndex());
    }

    @Test
    void aUrlProductGivesItsIdentifiersPurl() {
        CdxVexStatement s = statements("vexctl-subcomponents.openvex.json").get(1);
        assertEquals(List.of(new StatementRef("pkg:maven/com.example/fixture-parser@4.0.2", null, RefKind.PURL)),
            s.references());
    }

    @Test
    void statedAtIsTheStatementsTimestampElseTheDocuments() {
        List<CdxVexStatement> s = statements("vexctl-subcomponents.openvex.json");
        assertEquals(ZonedDateTime.parse("2026-10-02T09:00:00Z").toInstant(), s.get(0).statedAt().toInstant());
        assertEquals(ZonedDateTime.parse("2026-10-01T08:00:00Z").toInstant(), s.get(1).statedAt().toInstant());
        assertEquals(ZonedDateTime.parse("2026-10-05T12:00:00Z").toInstant(), s.get(2).statedAt().toInstant());
        assertEquals(List.of(0, 1, 2, 3), s.stream().map(CdxVexStatement::statementIndex).toList());
    }

    @Test
    void anUnparseableTimestampIsNull() {
        String doc = "{\"@context\":\"https://openvex.dev/ns/v0.2.0\",\"@id\":\"x\",\"author\":\"a\","
            + "\"timestamp\":\"yesterday\",\"version\":1,\"statements\":[{\"vulnerability\":{\"name\":\"CVE-1\"},"
            + "\"timestamp\":\"not a time\",\"products\":[{\"@id\":\"pkg:npm/a@1.0.0\"}],\"status\":\"fixed\"}]}";
        OpenVexParseResult r = p.parseRaw(doc);
        assertNull(p.toCanonicalEntry(r.valid().get(0)).statement().statedAt());
    }

    @Test
    void reArmsOwnOpenVexNamesTheReleaseOnce() {
        for (CdxVexStatement s : statements("rearm.openvex.json")) {
            assertEquals(List.of(new StatementRef("pkg:generic/acme/fixture-device@3.1.0", null, RefKind.PURL)),
                s.references(), s.vulnerabilityId());
        }
    }

    @Test
    void theStatementTextIsTheSameAsBeforeForAStatementWithoutTheNewFields() throws Exception {
        String doc = "{\"@context\":\"https://openvex.dev/ns/v0.2.0\",\"@id\":\"x\",\"author\":\"a\","
            + "\"timestamp\":\"2026-10-01T08:00:00Z\",\"version\":1,\"statements\":[{\"vulnerability\":{\"name\":"
            + "\"CVE-1\"},\"products\":[{\"@id\":\"pkg:npm/a@1.0.0\"}],\"status\":\"not_affected\","
            + "\"justification\":\"component_not_present\"}]}";
        OpenVexStatement parsed = p.parseRaw(doc).valid().get(0);
        String raw = p.toCanonicalEntry(parsed).statement().rawJson();
        OpenVexStatement before = new OpenVexStatement(parsed.vulnerability(), parsed.products(), parsed.status(),
            parsed.justification(), parsed.impactStatement(), parsed.actionStatement());
        assertEquals(Utils.OM.writeValueAsString(before), raw);
        for (String key : List.of("index", "references", "aliases", "statedAt")) {
            assertFalse(raw.contains("\"" + key + "\""), key + " in " + raw);
        }
        assertEquals(Utils.sha256Hex(Utils.OM.writeValueAsString(before)), Utils.sha256Hex(raw));
    }
}
