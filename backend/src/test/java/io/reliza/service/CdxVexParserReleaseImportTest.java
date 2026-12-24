/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.reliza.model.AnalysisResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.StatementRef;
import io.reliza.model.dto.StatementRef.RefKind;
import io.reliza.model.dto.VexParseResult;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-1: what the CycloneDX parser reads for the release VEX import, the typed
 * assessment properties, the references each statement carries, the skipped entries and ReARM's own details suffix.
 */
class CdxVexParserReleaseImportTest {

    private final CdxVexParser p = new CdxVexParser();

    static String fixture(String name) {
        try (InputStream in = CdxVexParserReleaseImportTest.class.getResourceAsStream("/vex-release-import/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String prop(String name, String value) {
        return "{\"name\":\"" + name + "\",\"value\":\"" + value + "\"}";
    }

    /** One vulnerability: id, the analysis JSON, its affects refs and its properties. */
    private static String vuln(String id, String analysis, List<String> refs, String... props) {
        StringBuilder b = new StringBuilder("{\"id\":\"" + id + "\"");
        if (analysis != null) b.append(",\"analysis\":").append(analysis);
        b.append(",\"affects\":[");
        for (int i = 0; i < refs.size(); i++) b.append(i == 0 ? "" : ",").append("{\"ref\":\"").append(refs.get(i)).append("\"}");
        b.append("]");
        if (props.length > 0) b.append(",\"properties\":[").append(String.join(",", props)).append("]");
        return b.append("}").toString();
    }

    private static String doc(String metadata, String components, String... vulns) {
        return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1"
            + (metadata == null ? "" : ",\"metadata\":" + metadata)
            + (components == null ? "" : ",\"components\":" + components)
            + ",\"vulnerabilities\":[" + String.join(",", vulns) + "]}";
    }

    private static final String NA = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}";
    private static final String P = "pkg:npm/a@1.0.0";

    private CdxVexStatement one(String... props) {
        CdxVexParseResult r = p.parseRaw(doc(null, null, vuln("CVE-1", NA, List.of(P), props)));
        assertEquals(1, r.statements().size());
        return r.statements().get(0);
    }

    private List<String> notesOf(String... props) {
        return p.parseRaw(doc(null, null, vuln("CVE-1", NA, List.of(P), props))).translationNotes().get(0);
    }

    // ---- discovery method and risk level -------------------------------------------------------

    @Test
    void theDiscoveryMethodIsReadWhenExactlyOneKnownValueIsStated() {
        String name = ReleaseService.ASSESSMENT_DISCOVERY_METHOD;
        assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, one(prop(name, "SUPPLIER_NOTIFICATION")).statedDiscoveryMethod());
        assertNull(one().statedDiscoveryMethod());
        assertNull(one(prop(name, "bogus")).statedDiscoveryMethod());
        assertTrue(notesOf(prop(name, "bogus")).isEmpty(), "no error for an unknown value");
        assertNull(one(prop(name, "SUPPLIER_NOTIFICATION"), prop(name, "SBOM_ANALYSIS")).statedDiscoveryMethod());
    }

    @Test
    void theRiskLevelIsReadWhenExactlyOneKnownValueIsStated() {
        String name = ReleaseService.ASSESSMENT_RISK_LEVEL;
        assertEquals(RiskLevel.LOW, one(prop(name, "LOW")).statedRiskLevel());
        assertNull(one().statedRiskLevel());
        assertNull(one(prop(name, "bogus")).statedRiskLevel());
        assertTrue(notesOf(prop(name, "bogus")).isEmpty());
        assertNull(one(prop(name, "LOW"), prop(name, "HIGH")).statedRiskLevel());
    }

    // ---- controls ------------------------------------------------------------------------------

    @Test
    void twoControlsAreReadInOrder() {
        String name = ReleaseService.ASSESSMENT_CONTROL;
        CdxVexStatement s = one(prop(name, "COMPENSATING: Network segmentation"),
            prop(name, "LABELING: Stated in the instructions: section 4"));
        assertEquals(List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"),
            new RiskControl(RiskControlType.LABELING, "Stated in the instructions: section 4")), s.statedControls());
        assertNull(one().statedControls());
    }

    @Test
    void aMalformedUnknownOrOverLongControlListIsNotReadAndSaysSo() {
        String name = ReleaseService.ASSESSMENT_CONTROL;
        String[] noSeparator = { prop(name, "COMPENSATING Network segmentation") };
        assertNull(one(noSeparator).statedControls());
        assertTrue(notesOf(noSeparator).get(0).startsWith(CdxVexParser.CONTROLS_NOT_READ_NOTE), notesOf(noSeparator).toString());
        String[] unknown = { prop(name, "MAGIC: Network segmentation") };
        assertNull(one(unknown).statedControls());
        assertTrue(notesOf(unknown).get(0).startsWith(CdxVexParser.CONTROLS_NOT_READ_NOTE));
        String[] eleven = new String[11];
        for (int i = 0; i < 11; i++) eleven[i] = prop(name, "COMPENSATING: Control " + i);
        assertNull(one(eleven).statedControls());
        assertTrue(notesOf(eleven).get(0).startsWith(CdxVexParser.CONTROLS_NOT_READ_NOTE), notesOf(eleven).toString());
    }

    // ---- references ----------------------------------------------------------------------------

    @Test
    void eachAffectsRefIsReadAsOneReference() {
        String metadata = "{\"component\":{\"type\":\"application\",\"name\":\"device\",\"bom-ref\":\"device-root\"}}";
        String components = "[{\"type\":\"library\",\"name\":\"b\",\"bom-ref\":\"comp-b\",\"purl\":\"pkg:npm/b@2.0.0\"}]";
        List<String> refs = List.of(P, "urn:cdx:3e671687-395b-41f5-a30f-a58921a69b79/1#pkg:npm/c@1.0.0", "device-root",
            "comp-b", "comp-unknown", "cpe:2.3:a:acme:widget:1.0:*:*:*:*:*:*:*");
        CdxVexStatement s = p.parseRaw(doc(metadata, components, vuln("CVE-1", NA, refs))).statements().get(0);
        assertEquals(List.of(new StatementRef(P, null, RefKind.PURL),
            new StatementRef(refs.get(1), null, RefKind.BOM_LINK),
            new StatementRef("device-root", null, RefKind.ROOT),
            new StatementRef("pkg:npm/b@2.0.0", null, RefKind.PURL),
            new StatementRef("comp-unknown", null, RefKind.UNRESOLVED_BOM_REF),
            new StatementRef(refs.get(5), null, RefKind.OTHER)), s.references());
        // productPurls as before this task: pkg: and cpe: refs as written, resolved bom-refs as their purl.
        assertEquals(List.of(P, "pkg:npm/b@2.0.0", refs.get(5)), s.productPurls());
    }

    @Test
    void aRootBomRefThatIsAPurlIsTheRootNotAPackage() {
        String root = "pkg:generic/acme/device@3.1.0";
        String metadata = "{\"component\":{\"type\":\"application\",\"name\":\"device\",\"bom-ref\":\"" + root + "\"}}";
        CdxVexStatement s = p.parseRaw(doc(metadata, null, vuln("CVE-1", NA, List.of(root, P)))).statements().get(0);
        assertEquals(List.of(new StatementRef(root, null, RefKind.ROOT), new StatementRef(P, null, RefKind.PURL)),
            s.references());
        assertEquals(List.of(root, P), s.productPurls(), "productPurls unchanged");
    }

    // ---- skipped entries and positions ---------------------------------------------------------

    @Test
    void entriesWithoutAnAnalysisAreListedAndCountedInThePositions() {
        String d = doc(null, null, vuln("CVE-0", null, List.of(P)), vuln("CVE-1", NA, List.of(P)),
            vuln("CVE-2", null, List.of(P)), vuln("CVE-3", NA, List.of(P)));
        CdxVexParseResult r = p.parseRaw(d);
        assertEquals(List.of(new CdxVexParseResult.SkippedEntry(0, "CVE-0"), new CdxVexParseResult.SkippedEntry(2, "CVE-2")),
            r.skipped());
        assertEquals(List.of(1, 3), r.statements().stream().map(CdxVexStatement::statementIndex).toList());
        VexParseResult agg = p.parse(d);
        assertEquals(List.of("2 vulnerability entries skipped: no analysis block (a CycloneDX vulnerability without an"
            + " analysis section carries no exploitability statement to import)"), agg.errorMessages());
    }

    @Test
    void theStatementTextAndItsHashDoNotCarryTheNewComponents() throws Exception {
        CdxVexStatement s = one(prop(ReleaseService.ASSESSMENT_RISK_LEVEL, "LOW"));
        assertEquals("{\"id\":\"CVE-1\",\"analysis\":{\"state\":\"not_affected\",\"justification\":"
            + "\"code_not_reachable\"},\"affects\":[{\"ref\":\"pkg:npm/a@1.0.0\"}],\"properties\":[{\"name\":"
            + "\"reliza:assessment:riskLevel\",\"value\":\"LOW\"}]}", s.rawJson());
        String serialized = Utils.OM.writeValueAsString(s);
        for (String key : List.of("statementIndex", "references", "statedAt", "statedDiscoveryMethod",
                "statedRiskLevel", "statedControls", "detailsWithoutSuffix")) {
            assertFalse(serialized.contains("\"" + key + "\""), key + " in " + serialized);
        }
    }

    // ---- ReARM's details suffix (F-4) ----------------------------------------------------------

    /** rearm-full.cdx.json is an export made before FDAW-400 (risk level and controls on a not-affected statement); import still reads them. */
    @Test
    void theTypedEntryOfReArmsOwnVexGivesBackTheDetailsItWasExportedFrom() {
        CdxVexParseResult r = p.parseRaw(fixture("rearm-full.cdx.json"));
        CdxVexStatement typed = r.statements().stream().filter(s -> "CVE-2026-41001".equals(s.vulnerabilityId()))
            .findFirst().orElseThrow();
        assertEquals("The parser is never called with input from the network. Only the build reads it.",
            typed.detailsWithoutSuffix());
        assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, typed.statedDiscoveryMethod());
        assertEquals(RiskLevel.LOW, typed.statedRiskLevel());
        assertEquals(3, typed.statedControls().size());
        assertEquals(RiskControlType.PLANNED_UPDATE, typed.statedControls().get(2).type());
        CdxVexStatement plain = r.statements().stream().filter(s -> "CVE-2026-41002".equals(s.vulnerabilityId()))
            .findFirst().orElseThrow();
        assertNull(plain.detailsWithoutSuffix(), "no typed property");
    }

    // ---- FDAW-249 T-4 (ARCHITECTURE R-1): the retired FDAW-221 part B marker is ignored like any unknown property ----

    @Test
    void aRetiredDerivedUpdateMarkerIsIgnored() {
        // written as a literal: the constant was removed with FDAW-221 part B
        String json = doc(null, null, vuln("CVE-1", "{\"state\":\"exploitable\",\"response\":[\"update\"]}", List.of(P),
            prop("reliza:assessment:responseFromPlannedUpdate", "true")));
        // (a) parseRaw: the release import
        CdxVexParseResult raw = p.parseRaw(json);
        assertEquals(List.of(AnalysisResponse.UPDATE), raw.statements().get(0).responses());
        for (String note : raw.translationNotes().get(0)) {
            assertFalse(note.toLowerCase().contains("response"), note);
        }
        // (b) parse: the artifact upload and the supplier importer
        VexParseResult parsed = p.parse(json);
        assertEquals(1, parsed.entries().size());
        assertEquals(List.of(AnalysisResponse.UPDATE), parsed.entries().get(0).statement().responses());
        for (String note : parsed.entries().get(0).translationNotes()) {
            assertFalse(note.toLowerCase().contains("response"), note);
        }
        assertEquals(0, parsed.invalidStatements());
    }

    private static final String SUFFIX = "Discovery method: Supplier notification | Risk level: Low"
        + " | Control (Compensating): Network segmentation";

    private static String[] typedProps() {
        return new String[] { prop(ReleaseService.ASSESSMENT_DISCOVERY_METHOD, "SUPPLIER_NOTIFICATION"),
            prop(ReleaseService.ASSESSMENT_RISK_LEVEL, "LOW"),
            prop(ReleaseService.ASSESSMENT_CONTROL, "COMPENSATING: Network segmentation") };
    }

    private CdxVexParseResult withDetail(String detail, String... props) {
        String analysis = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":\""
            + detail + "\"}";
        return p.parseRaw(doc(null, null, vuln("CVE-1", analysis, List.of(P), props)));
    }

    @Test
    void aDetailThatIsOnlyTheSuffixGivesEmptyDetails() {
        assertEquals(SUFFIX, ReleaseService.assessmentDetailSuffix(DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.LOW,
            List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"))));
        assertEquals("", withDetail(SUFFIX, typedProps()).statements().get(0).detailsWithoutSuffix());
        assertEquals("Mine", withDetail("Mine | " + SUFFIX, typedProps()).statements().get(0).detailsWithoutSuffix());
    }

    @Test
    void aHandEditedSuffixKeepsTheDetailsWholeWithANote() {
        CdxVexParseResult r = withDetail("Mine | " + SUFFIX.replace("Network segmentation", "Firewall"), typedProps());
        assertNull(r.statements().get(0).detailsWithoutSuffix());
        assertTrue(r.translationNotes().get(0).contains(CdxVexParser.DETAILS_KEPT_WHOLE_NOTE), r.translationNotes().toString());
    }

    /**
     * FDAW-218 carry-over, FDAW-221 T-3 (a): a ReARM VEX exported before FDAW-221 prints an older planned-update item
     * (before FDAW-218, or FDAW-218's interim), so its suffix no longer matches the one rebuilt now; the details are kept
     * whole with the edited-by-hand note. The control property is still read by its enum name.
     */
    @Test
    void theOldPlannedUpdateLabelIsKeptWholeWithTheNote() {
        String props[] = { prop(ReleaseService.ASSESSMENT_CONTROL, "PLANNED_UPDATE: Parser update in 2.5.0") };
        String current = "Mine | Planned update (not yet in place): Parser update in 2.5.0";
        assertEquals("Mine", withDetail(current, props).statements().get(0).detailsWithoutSuffix());
        for (String older : List.of("Mine | Control (Planned update): Parser update in 2.5.0",
                "Mine | Control (Planned update (not yet in place)): Parser update in 2.5.0")) {
            CdxVexParseResult old = withDetail(older, props);
            assertNull(old.statements().get(0).detailsWithoutSuffix(), older);
            assertTrue(old.translationNotes().get(0).contains(CdxVexParser.DETAILS_KEPT_WHOLE_NOTE), older);
            List<String> controls = new ArrayList<>();
            old.statements().get(0).statedControls().forEach(c -> controls.add(c.type().name()));
            assertEquals(List.of("PLANNED_UPDATE"), controls, "the property is read by the enum name");
        }
    }
}
