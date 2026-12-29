/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.cyclonedx.exception.ParseException;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Property;
import org.cyclonedx.model.vulnerability.Vulnerability;
import org.cyclonedx.parsers.JsonParser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import tools.jackson.core.JacksonException;

import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.SourceFormat;
import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.StatementRef;
import io.reliza.model.dto.StatementRef.RefKind;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import lombok.extern.slf4j.Slf4j;

/**
 * Parses an inbound CycloneDX VEX 1.x JSON document.
 * Resolves each vulnerability's {@code affects[].ref} against the document's own
 * {@code components[]} table to produce a PURL per (vuln, product) pair.
 * Maps the CDX library's enums to ReARM-internal enums (1:1, with
 * RESOLVED_WITH_PEDIGREE collapsed to RESOLVED).
 */
@Slf4j
@Service
public class CdxVexParser implements VexFormatParser {

    @Override public SourceFormat format() { return SourceFormat.CDX_VEX; }

    @Override
    public VexParseResult parse(String json) {
        CdxVexParseResult raw = parseRaw(json);
        if (raw.docError() != null) {
            return new VexParseResult(List.of(), raw.docError(), 0, List.of(raw.docError()));
        }
        List<VexParseEntry> entries = new ArrayList<>(raw.statements().size());
        for (int i = 0; i < raw.statements().size(); i++) {
            entries.add(new VexParseEntry(raw.statements().get(i),
                i < raw.translationNotes().size() ? raw.translationNotes().get(i) : List.of()));
        }
        // Report no-analysis entries as invalid statements so the import summary
        // reflects them ("N could not be processed") instead of a bare 0 total.
        List<String> errors = new ArrayList<>();
        if (raw.skippedNoAnalysis() > 0) {
            errors.add(raw.skippedNoAnalysis()
                + " vulnerability entr" + (raw.skippedNoAnalysis() == 1 ? "y" : "ies")
                + " skipped: no analysis block (a CycloneDX vulnerability without an analysis"
                + " section carries no exploitability statement to import)");
        }
        // FDAW-244 3.4: one line per refused entry, at most MAX_PARSE_ENTRY_LINES, then a count line.
        int refused = 0;
        for (CdxVexParseResult.SkippedEntry sk : raw.skipped()) {
            if (!sk.unreadable()) continue;
            refused++;
            if (refused <= MAX_PARSE_ENTRY_LINES) {
                errors.add("vulnerabilities[" + sk.index() + "] " + shown(sk.id(), NO_ID) + ": "
                    + sk.unreadableReason() + "; the entry was not imported");
            }
        }
        if (refused > MAX_PARSE_ENTRY_LINES) {
            errors.add((refused - MAX_PARSE_ENTRY_LINES) + " more entries were not imported");
        }
        return new VexParseResult(entries, null, raw.skipped().size(), List.copyOf(errors));
    }

    /** At most this many refused-entry lines in {@link #parse}'s error messages (FDAW-244 3.4, F-6). */
    static final int MAX_PARSE_ENTRY_LINES = 10;

    /** At most this many per-entry WARN lines per {@link #parseRaw} call (FDAW-244 3.3). */
    static final int MAX_ENTRY_LOG_LINES = 20;

    /** At most this many code points of a document value are shown in a reason or an error line (FDAW-244 3.3). */
    static final int MAX_SHOWN_CODE_POINTS = 64;

    /** At most this many code points of a library message that may quote the document are shown (FDAW-232 3.2.2). */
    static final int MAX_SHOWN_MESSAGE_CODE_POINTS = 256;

    /** The id shown for an entry without one. */
    static final String NO_ID = "(no id)";

    // FDAW-244 3.3: the reason texts. %s is a value already passed through shown().
    static final String NOT_AN_OBJECT = "the entry is not a JSON object";
    static final String ANALYSIS_NOT_AN_OBJECT = "analysis is not a JSON object";
    static final String UNKNOWN_STATE = "analysis.state \"%s\" is not a CycloneDX analysis state "
        + "(resolved, resolved_with_pedigree, exploitable, in_triage, false_positive, not_affected)";
    static final String STATE_NOT_A_STRING = "analysis.state is not a string";
    static final String UNKNOWN_JUSTIFICATION = "analysis.justification \"%s\" is not a CycloneDX justification";
    static final String JUSTIFICATION_NOT_A_STRING = "analysis.justification is not a string";
    static final String UNKNOWN_RESPONSE = "analysis.response \"%s\" is not a CycloneDX response";
    static final String RESPONSE_VALUE_NOT_A_STRING = "analysis.response holds a value that is not a string";
    static final String RESPONSE_NOT_AN_ARRAY = "analysis.response is not an array";
    static final String RESPONSES_NOT_AN_OBJECT = "analysis.responses is not a JSON object";
    static final String LEGACY_RESPONSE_NOT_STRING_OR_ARRAY = "analysis.responses.response is not a string or an array";
    static final String UNKNOWN_SEVERITY = "ratings: severity \"%s\" is not a CycloneDX severity "
        + "(critical, high, medium, low, info, none, unknown)";
    static final String SEVERITY_NOT_A_STRING = "ratings: severity is not a string";
    static final String UNKNOWN_METHOD = "ratings: method \"%s\" is not a CycloneDX rating method "
        + "(CVSSv2, CVSSv3, CVSSv31, CVSSv4, OWASP, SSVC, other)";
    static final String METHOD_NOT_A_STRING = "ratings: method is not a string";
    static final String UNKNOWN_VERSION_STATUS = "affects: version status \"%s\" is not a CycloneDX version status "
        + "(affected, unaffected, unknown)";
    static final String VERSION_STATUS_NOT_A_STRING = "affects: version status is not a string";
    static final String NOT_ACCEPTED_BY_LIBRARY = "the entry holds a value the CycloneDX parser does not accept "
        + "(outside the CycloneDX schema)";

    /** The document error when the entry-by-entry fallback would exceed its bound (FDAW-244 3.2 step 4). */
    static final String FALLBACK_TOO_MANY_ENTRIES = "the document has more than %d vulnerability entries and at least "
        + "one holds a value the CycloneDX parser does not accept; fix that entry or split the document";

    private static final Set<String> STATES = names(Vulnerability.Analysis.State.values(),
        Vulnerability.Analysis.State::getStateName);
    private static final Set<String> JUSTIFICATIONS = names(Vulnerability.Analysis.Justification.values(),
        Vulnerability.Analysis.Justification::getJustificationName);
    private static final Set<String> RESPONSES = names(Vulnerability.Analysis.Response.values(),
        Vulnerability.Analysis.Response::getResponseName);
    private static final Set<String> SEVERITIES = names(Vulnerability.Rating.Severity.values(),
        Vulnerability.Rating.Severity::getSeverityName);
    private static final Set<String> METHODS = names(Vulnerability.Rating.Method.values(),
        Vulnerability.Rating.Method::getMethodName);
    private static final Set<String> VERSION_STATUSES = names(Vulnerability.Version.Status.values(),
        Vulnerability.Version.Status::getStatusName);

    private static <E> Set<String> names(E[] values, Function<E, String> name) {
        Set<String> out = new HashSet<>();
        for (E e : values) out.add(name.apply(e));
        return Set.copyOf(out);
    }

    /**
     * The most entries the entry-by-entry fallback reads one by one (FDAW-244 3.2 step 4): the release import's own
     * row bound. Initialised so a parser built with {@code new} gets the default.
     */
    @Value(VexImportService.MAX_PROPOSALS_PROPERTY)
    private long maxFallbackEntries = VexImportService.DEFAULT_MAX_PROPOSALS;

    /** Test hook (FDAW-244 T-11). */
    void setMaxFallbackEntries(long maxFallbackEntries) {
        this.maxFallbackEntries = maxFallbackEntries;
    }

    public CdxVexParseResult parseRaw(String json) {
        // One parser per call (FDAW-244 3.2 step 3): its mapper and deserializer caches are built once and reused by
        // every one-entry parse of the fallback. A local, so no state crosses calls or threads.
        JsonParser parser = new JsonParser();
        byte[] original = json.getBytes(StandardCharsets.UTF_8);

        // Steps 1 and 2: read the tree and refuse the entries the library would drop the whole array for, or misread.
        // The tree is read from the same UTF-8 bytes the library parses (round 5): a String read refuses a leading
        // byte order mark (U+FEFF) that the byte read, like the library's, skips.
        JsonNode tree = readTreeOrNull(original);
        ArrayNode vulns = tree != null && tree.isObject() && tree.get("vulnerabilities") instanceof ArrayNode an
            ? an : null;
        List<Integer> keptIndex = null;
        List<JsonNode> keptEntries = null;
        List<CdxVexParseResult.SkippedEntry> refused = new ArrayList<>();
        byte[] toParse = original;
        if (vulns != null) {
            keptIndex = new ArrayList<>(vulns.size());
            keptEntries = new ArrayList<>(vulns.size());
            for (int i = 0; i < vulns.size(); i++) {
                JsonNode entry = vulns.get(i);
                String reason = unreadableReason(entry);
                if (reason != null) {
                    refused.add(new CdxVexParseResult.SkippedEntry(i, idOf(entry), reason));
                } else {
                    keptIndex.add(i);
                    keptEntries.add(entry);
                }
            }
            if (!refused.isEmpty()) {
                // Step 3: parse a copy without the refused entries. With none refused, the original text is parsed.
                ObjectNode copy = ((ObjectNode) tree).deepCopy();
                ArrayNode kept = copy.putArray("vulnerabilities");
                keptEntries.forEach(kept::add);
                try {
                    toParse = Utils.CDX_OM.writeValueAsBytes(copy);
                // Jackson 2 (CDX_OM); the imported JacksonException is Jackson 3
                } catch (com.fasterxml.jackson.core.JacksonException e) {
                    return new CdxVexParseResult(List.of(), docParseFailed(e), 0);
                }
            }
        }

        Bom bom;
        try {
            bom = parser.parse(toParse);
        } catch (ParseException e) {
            return new CdxVexParseResult(List.of(), docParseFailed(e), 0);
        }
        List<Vulnerability> read = bom.getVulnerabilities();

        // Step 4: the library still dropped the array (or lost entries): read the kept entries one by one, bounded.
        if (keptEntries != null && !keptEntries.isEmpty()
                && (read == null || read.size() != keptEntries.size())) {
            if (keptEntries.size() > maxFallbackEntries) {
                return new CdxVexParseResult(List.of(),
                    String.format(FALLBACK_TOO_MANY_ENTRIES, maxFallbackEntries), 0);
            }
            JsonNode specVersion = tree.get("specVersion");
            List<Vulnerability> oneByOne = new ArrayList<>(keptEntries.size());
            List<Integer> stillKept = new ArrayList<>(keptEntries.size());
            for (int k = 0; k < keptEntries.size(); k++) {
                Vulnerability v = parseOne(parser, specVersion, keptEntries.get(k));
                if (v == null) {
                    refused.add(new CdxVexParseResult.SkippedEntry(keptIndex.get(k), idOf(keptEntries.get(k)),
                        NOT_ACCEPTED_BY_LIBRARY));
                } else {
                    oneByOne.add(v);
                    stillKept.add(keptIndex.get(k));
                }
            }
            read = oneByOne;
            keptIndex = stillKept;
        }

        Map<String, String> bomRefToPurl = new HashMap<>();
        if (bom.getComponents() != null) {
            for (Component c : bom.getComponents()) {
                if (c.getBomRef() != null && c.getPurl() != null) {
                    bomRefToPurl.put(c.getBomRef(), c.getPurl());
                }
            }
        }
        String rootRef = bom.getMetadata() != null && bom.getMetadata().getComponent() != null
            ? bom.getMetadata().getComponent().getBomRef() : null;

        // Step 5: every index is the entry's position in the uploaded document.
        List<CdxVexStatement> statements = new LinkedList<>();
        List<List<String>> notes = new ArrayList<>();
        List<CdxVexParseResult.SkippedEntry> skipped = new ArrayList<>(refused);
        int skippedNoAnalysis = 0;
        if (read != null) {
            for (int i = 0; i < read.size(); i++) {
                Vulnerability v = read.get(i);
                int index = keptIndex != null && i < keptIndex.size() ? keptIndex.get(i) : i;
                if (v.getAnalysis() == null) {
                    skippedNoAnalysis++;
                    skipped.add(new CdxVexParseResult.SkippedEntry(index, v.getId()));
                    continue;
                }
                List<String> statementNotes = new ArrayList<>();
                statements.add(buildStatement(v, bomRefToPurl, rootRef, index, statementNotes));
                notes.add(List.copyOf(statementNotes));
            }
        }
        skipped.sort(Comparator.comparingInt(CdxVexParseResult.SkippedEntry::index));
        for (String line : entryLogLines(skipped)) {
            log.warn("{}", line);
        }
        return new CdxVexParseResult(statements, null, skippedNoAnalysis, List.copyOf(skipped), List.copyOf(notes));
    }

    private static JsonNode readTreeOrNull(byte[] json) {
        try {
            return Utils.CDX_OM.readTree(json);
        } catch (IOException | RuntimeException e) {
            // Left to the library, so the document error keeps its exact text.
            return null;
        }
    }

    /**
     * One kept entry parsed alone (FDAW-244 3.2 step 4), with the call's one parser; null when the library does not
     * give back exactly one vulnerability for it.
     */
    private static Vulnerability parseOne(JsonParser parser, JsonNode specVersion, JsonNode entry) {
        ObjectNode doc = Utils.CDX_OM.createObjectNode();
        doc.put("bomFormat", "CycloneDX");
        if (specVersion != null) doc.set("specVersion", specVersion);
        doc.putArray("vulnerabilities").add(entry);
        try {
            Bom one = parser.parse(Utils.CDX_OM.writeValueAsBytes(doc));
            List<Vulnerability> vs = one.getVulnerabilities();
            return vs != null && vs.size() == 1 ? vs.get(0) : null;
        // Jackson 2 (CDX_OM); the imported JacksonException is Jackson 3
        } catch (ParseException | com.fasterxml.jackson.core.JacksonException | RuntimeException e) {
            return null;
        }
    }

    /** The entry's id as text, the value the library would give; null when absent or not a plain value. */
    private static String idOf(JsonNode entry) {
        if (entry == null || !entry.isObject()) return null;
        JsonNode id = entry.get("id");
        return id != null && id.isValueNode() && !id.isNull() ? id.asText() : null;
    }

    /**
     * Why the library cannot read this vulnerabilities[] entry as written (FDAW-244 3.2 step 2), the first reason
     * found; null for an entry this check accepts. Checks the six enum-typed fields of the cyclonedx 12.0.1
     * vulnerability model for string type and exact spelling, so a JSON number is never read by its ordinal.
     */
    static String unreadableReason(JsonNode entry) {
        if (entry == null || !entry.isObject()) return NOT_AN_OBJECT;
        JsonNode analysis = entry.get("analysis");
        if (analysis != null && !analysis.isNull()) {
            if (!analysis.isObject()) return ANALYSIS_NOT_AN_OBJECT;
            String reason = enumReason(analysis.get("state"), STATES, STATE_NOT_A_STRING, UNKNOWN_STATE);
            if (reason == null) {
                reason = enumReason(analysis.get("justification"), JUSTIFICATIONS, JUSTIFICATION_NOT_A_STRING,
                    UNKNOWN_JUSTIFICATION);
            }
            if (reason == null) reason = responseReason(analysis);
            if (reason != null) return reason;
        }
        String reason = walk(entry.get("ratings"), Map.of(
            "severity", new EnumCheck(SEVERITIES, SEVERITY_NOT_A_STRING, UNKNOWN_SEVERITY),
            "method", new EnumCheck(METHODS, METHOD_NOT_A_STRING, UNKNOWN_METHOD)));
        if (reason != null) return reason;
        return walk(entry.get("affects"), Map.of(
            "status", new EnumCheck(VERSION_STATUSES, VERSION_STATUS_NOT_A_STRING, UNKNOWN_VERSION_STATUS)));
    }

    private record EnumCheck(Set<String> names, String notAString, String unknown) {}

    /** Absent or JSON null: accepted. Otherwise a string of one of the names, else the matching text. */
    private static String enumReason(JsonNode value, Set<String> names, String notAString, String unknown) {
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) return notAString;
        if (!names.contains(value.textValue())) return String.format(unknown, shown(value.textValue(), ""));
        return null;
    }

    /** The response in the shapes the library reads (FDAW-244 3.2 step 2, section 1). */
    private static String responseReason(JsonNode analysis) {
        if (analysis.has("response")) {
            JsonNode response = analysis.get("response");
            if (response.isNull()) return null;
            if (!response.isArray()) return RESPONSE_NOT_AN_ARRAY;
            return responseElementsReason(response);
        }
        JsonNode responses = analysis.get("responses");
        if (responses == null || responses.isNull()) return null;
        if (!responses.isObject()) return RESPONSES_NOT_AN_OBJECT;
        JsonNode legacy = responses.get("response");
        if (legacy == null || legacy.isNull()) return null;
        if (legacy.isTextual()) return enumReason(legacy, RESPONSES, RESPONSE_VALUE_NOT_A_STRING, UNKNOWN_RESPONSE);
        if (legacy.isArray()) return responseElementsReason(legacy);
        return LEGACY_RESPONSE_NOT_STRING_OR_ARRAY;
    }

    private static String responseElementsReason(JsonNode array) {
        for (JsonNode element : array) {
            if (!element.isTextual()) return RESPONSE_VALUE_NOT_A_STRING;
            String reason = enumReason(element, RESPONSES, RESPONSE_VALUE_NOT_A_STRING, UNKNOWN_RESPONSE);
            if (reason != null) return reason;
        }
        return null;
    }

    /**
     * Checks every object member under {@code node}, at any depth, whose name has a check (FDAW-244 3.2 step 2: the
     * {@code ratings} and {@code affects} subtrees, whatever shape the library reads them in); the first reason found.
     */
    private static String walk(JsonNode node, Map<String, EnumCheck> checks) {
        if (node == null) return null;
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> member : node.properties()) {
                EnumCheck check = checks.get(member.getKey());
                if (check != null) {
                    String reason = enumReason(member.getValue(), check.names(), check.notAString(), check.unknown());
                    if (reason != null) return reason;
                }
                String reason = walk(member.getValue(), checks);
                if (reason != null) return reason;
            }
        } else if (node.isArray()) {
            for (JsonNode element : node) {
                String reason = walk(element, checks);
                if (reason != null) return reason;
            }
        }
        return null;
    }

    /**
     * A document value as shown in a reason or an error line (FDAW-244 3.3): every ISO control and Unicode format
     * code point ({@code Character.FORMAT}: bidi overrides and isolates, zero-width characters) replaced by {@code ?},
     * cut to {@value #MAX_SHOWN_CODE_POINTS} code points without splitting a surrogate pair, with {@code ...} appended
     * when cut; {@code ifNull} for null.
     */
    static String shown(String value, String ifNull) {
        return shown(value, ifNull, MAX_SHOWN_CODE_POINTS);
    }

    /** {@link #shown(String, String)} with another cut, in code points (FDAW-232 3.2.2: a library message). */
    static String shown(String value, String ifNull, int maxCodePoints) {
        if (value == null) return ifNull;
        StringBuilder b = new StringBuilder(Math.min(value.length(), maxCodePoints * 2) + 3);
        int count = 0;
        int i = 0;
        while (i < value.length()) {
            if (count == maxCodePoints) {
                b.append("...");
                break;
            }
            int cp = value.codePointAt(i);
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT) b.append('?');
            else b.appendCodePoint(cp);
            count++;
            i += Character.charCount(cp);
        }
        return b.toString();
    }

    /**
     * The document parse error (FDAW-232 3.2.2), the one builder of it for both parsers: the library's message may
     * quote the document (an unrecognised token, an LF before the location), so it is shown, cut at
     * {@value #MAX_SHOWN_MESSAGE_CODE_POINTS} code points.
     */
    static String docParseFailed(Exception e) {
        return "doc parse failed: " + shown(e.getMessage(), "?", MAX_SHOWN_MESSAGE_CODE_POINTS);
    }

    /**
     * The per-entry WARN lines of one {@link #parseRaw} call (FDAW-244 3.3): at most {@value #MAX_ENTRY_LOG_LINES}
     * lines over refused and no-analysis entries together, in the order given, then one count line for the rest.
     * Every document-sourced argument goes through {@link LogSafe#text}.
     */
    static List<String> entryLogLines(List<CdxVexParseResult.SkippedEntry> skipped) {
        List<String> lines = new ArrayList<>(Math.min(skipped.size(), MAX_ENTRY_LOG_LINES) + 1);
        for (int i = 0; i < skipped.size() && i < MAX_ENTRY_LOG_LINES; i++) {
            CdxVexParseResult.SkippedEntry sk = skipped.get(i);
            lines.add(sk.unreadable()
                ? "CDX-VEX: vulnerabilities[" + sk.index() + "] " + LogSafe.text(sk.id()) + " skipped: "
                    + LogSafe.text(sk.unreadableReason())
                : "CDX-VEX: vulnerability " + LogSafe.text(sk.id()) + " has no analysis block, skipping");
        }
        if (skipped.size() > MAX_ENTRY_LOG_LINES) {
            lines.add("CDX-VEX: " + (skipped.size() - MAX_ENTRY_LOG_LINES)
                + " more vulnerability entries were skipped and not logged one by one");
        }
        return List.copyOf(lines);
    }

    /** The note a statement gets when its controls were not read (FDAW-211 / FDAW-175 3.3). */
    static final String CONTROLS_NOT_READ_NOTE = "Controls in the VEX were not read: ";

    /** The note a statement gets when its details do not end with ReARM's typed suffix for its stated values. */
    static final String DETAILS_KEPT_WHOLE_NOTE = "The details do not end with ReARM's assessment summary for the "
        + "discovery method, risk level and controls this entry states; they were kept whole (edited by hand)";

    private CdxVexStatement buildStatement(Vulnerability v, Map<String, String> bomRefToPurl, String rootRef,
                                           int statementIndex, List<String> notes) {
        List<String> aliases = new ArrayList<>();
        if (v.getReferences() != null) {
            for (Vulnerability.Reference ref : v.getReferences()) {
                if (ref.getId() != null) aliases.add(ref.getId());
            }
        }
        List<String> productPurls = new ArrayList<>();
        List<StatementRef> references = new ArrayList<>();
        if (v.getAffects() != null) {
            for (Vulnerability.Affect a : v.getAffects()) {
                String ref = a.getRef();
                if (ref == null) continue;
                if (ref.startsWith("pkg:") || ref.startsWith("cpe:")) {
                    productPurls.add(ref);
                } else {
                    String resolved = bomRefToPurl.get(ref);
                    if (resolved != null) productPurls.add(resolved);
                    else log.warn("CDX-VEX: bom-ref {} did not resolve to a PURL", LogSafe.text(ref));
                }
                references.add(referenceOf(ref, bomRefToPurl, rootRef));
            }
        }
        Vulnerability.Analysis a = v.getAnalysis();
        List<AnalysisResponse> responses = new ArrayList<>();
        if (a.getResponses() != null) {
            for (Vulnerability.Analysis.Response r : a.getResponses()) {
                if (r == null) {
                    // Unreachable since FDAW-244 3.2 step 2 refuses an unknown response; never read as a claim.
                    log.warn("CDX-VEX: vulnerability {} holds a response the library could not read; it was left out",
                        LogSafe.text(v.getId()));
                    continue;
                }
                responses.add(AnalysisResponse.valueOf(r.name()));
            }
        }
        // Utils.CDX_OM, never Utils.OM: this is a cyclonedx model type, and the
        // Jackson 3 mapper cannot apply the library's CustomDateSerializer. It
        // does not fail -- it silently writes epoch millis
        // ("published":1750000000000) where the spec requires ISO-8601
        // ("published":"2025-06-15T15:06:40Z"), because Utils.OM enables
        // WRITE_DATES_AS_TIMESTAMPS. That wrong shape was persisted as the VEX
        // statement's provenance record AND hashed as its dedup key.
        String stmtJson;
        try {
            stmtJson = Utils.CDX_OM.writeValueAsString(v);
        } catch (com.fasterxml.jackson.core.JacksonException e) {
            log.error("Failed to serialize VEX statement {} for provenance: {}", LogSafe.text(v.getId()),
                e.getMessage(), e);
            stmtJson = "{}";
        }
        VulnerabilitySeverity severity = severityOf(v);
        DiscoveryMethod statedMethod = singleEnumProperty(v, ReleaseService.ASSESSMENT_DISCOVERY_METHOD,
            DiscoveryMethod.class);
        RiskLevel statedRiskLevel = singleEnumProperty(v, ReleaseService.ASSESSMENT_RISK_LEVEL, RiskLevel.class);
        List<RiskControl> statedControls = statedControls(v, notes);
        String detailsWithoutSuffix = detailsWithoutSuffix(a.getDetail(), statedMethod, statedRiskLevel,
            statedControls, notes);
        return new CdxVexStatement(
            v.getId(), aliases, productPurls,
            mapState(a.getState()),
            mapJustification(a.getJustification()),
            a.getDetail(), v.getRecommendation(), v.getWorkaround(),
            responses, severity, stmtJson,
            statementIndex, List.copyOf(references), null,
            statedMethod, statedRiskLevel, statedControls, detailsWithoutSuffix);
    }

    /**
     * How one {@code affects[].ref} is read (FDAW-211 / FDAW-175 3.2a, F-12), the first rule that applies: the
     * document's own {@code metadata.component} bom-ref is ROOT whatever its spelling (ReARM's is a {@code pkg:} purl);
     * a {@code pkg:} ref is PURL; a {@code urn:cdx:} ref is BOM_LINK; a {@code cpe:} ref is OTHER; a bom-ref that
     * resolves through the components table is PURL with the resolved purl; any other is UNRESOLVED_BOM_REF.
     */
    static StatementRef referenceOf(String ref, Map<String, String> bomRefToPurl, String rootRef) {
        if (rootRef != null && rootRef.equals(ref)) return new StatementRef(ref, null, RefKind.ROOT);
        if (ref.startsWith("pkg:")) return new StatementRef(ref, null, RefKind.PURL);
        if (ref.startsWith("urn:cdx:")) return new StatementRef(ref, null, RefKind.BOM_LINK);
        if (ref.startsWith("cpe:")) return new StatementRef(ref, null, RefKind.OTHER);
        String resolved = bomRefToPurl.get(ref);
        if (resolved != null) return new StatementRef(resolved, null, RefKind.PURL);
        return new StatementRef(ref, null, RefKind.UNRESOLVED_BOM_REF);
    }

    /** The values of the vulnerability's properties of one name, in order; empty when none. */
    private static List<String> propertyValues(Vulnerability v, String name) {
        List<String> out = new ArrayList<>();
        if (v.getProperties() == null) return out;
        for (Property p : v.getProperties()) {
            if (p != null && name.equals(p.getName())) out.add(p.getValue());
        }
        return out;
    }

    /**
     * The value of the one property of that name when it is exactly one constant name of the enum (what
     * {@code ReleaseService.assessmentProperties} writes); absent, repeated or not a constant read null, no error.
     */
    static <E extends Enum<E>> E singleEnumProperty(Vulnerability v, String name, Class<E> type) {
        List<String> values = propertyValues(v, name);
        if (values.size() != 1 || values.get(0) == null) return null;
        for (E c : type.getEnumConstants()) {
            if (c.name().equals(values.get(0))) return c;
        }
        return null;
    }

    /**
     * Every {@code reliza:assessment:control} property in order, each {@code <RiskControlType name>: <description>}
     * split at the first {@code ": "}, checked as the finding dialog checks controls
     * ({@link AssessmentFields#validated}). A malformed value or a refusal reads null with a translation note; no such
     * property reads null.
     */
    static List<RiskControl> statedControls(Vulnerability v, List<String> notes) {
        List<String> values = propertyValues(v, ReleaseService.ASSESSMENT_CONTROL);
        if (values.isEmpty()) return null;
        List<RiskControl> controls = new ArrayList<>(values.size());
        for (String value : values) {
            int at = value == null ? -1 : value.indexOf(": ");
            if (at < 0) {
                notes.add(CONTROLS_NOT_READ_NOTE + "a control is not written as <type>: <description>");
                return null;
            }
            RiskControlType type = null;
            String typeName = value.substring(0, at);
            for (RiskControlType t : RiskControlType.values()) {
                if (t.name().equals(typeName)) type = t;
            }
            if (type == null) {
                notes.add(CONTROLS_NOT_READ_NOTE + "a control names a type ReARM does not know");
                return null;
            }
            controls.add(new RiskControl(type, value.substring(at + 2)));
        }
        try {
            return List.copyOf(new AssessmentFields(null, null, controls).validated().controls());
        } catch (IllegalArgumentException e) {
            notes.add(CONTROLS_NOT_READ_NOTE + e.getMessage());
            return null;
        }
    }

    /**
     * The detail with ReARM's typed suffix taken off (FDAW-211 / FDAW-175 3.3, F-4), for a statement that states at
     * least one of the three typed values: the suffix is rebuilt with
     * {@link ReleaseService#assessmentDetailSuffix}; a detail equal to it gives {@code ""}, one ending with
     * {@code " | " + suffix} gives the text before it; any other detail gives null and a translation note (kept whole,
     * edited by hand). Null when nothing is stated or the detail is blank.
     */
    static String detailsWithoutSuffix(String detail, DiscoveryMethod method, RiskLevel riskLevel,
                                       List<RiskControl> controls, List<String> notes) {
        if (method == null && riskLevel == null && controls == null) return null;
        if (detail == null || detail.isBlank()) return null;
        String suffix = ReleaseService.assessmentDetailSuffix(method, riskLevel, controls);
        if (suffix == null) return null;
        if (detail.equals(suffix)) return "";
        String separated = ReleaseService.ASSESSMENT_ITEM_SEPARATOR + suffix;
        if (detail.endsWith(separated)) return detail.substring(0, detail.length() - separated.length());
        notes.add(DETAILS_KEPT_WHOLE_NOTE);
        return null;
    }

    private AnalysisState mapState(Vulnerability.Analysis.State s) {
        if (s == null) return null;
        if (s == Vulnerability.Analysis.State.RESOLVED_WITH_PEDIGREE) return AnalysisState.RESOLVED;
        return AnalysisState.valueOf(s.name());
    }

    private AnalysisJustification mapJustification(Vulnerability.Analysis.Justification j) {
        if (j == null) return null;
        return AnalysisJustification.valueOf(j.name());
    }

    /**
     * The severity of a statement (FDAW-166 3.8): the severity of ReARM's own finding rating when the statement
     * carries one ({@link VulnerabilityRatings#isFindingRating}), so a ReARM VEX imported again keeps the severity it
     * was exported with; otherwise, or when that rating has no severity, the highest severity over all ratings.
     */
    private VulnerabilitySeverity severityOf(Vulnerability v) {
        if (v.getRatings() == null || v.getRatings().isEmpty()) return null;
        for (Vulnerability.Rating r : v.getRatings()) {
            if (!VulnerabilityRatings.isFindingRating(r)) continue;
            VulnerabilitySeverity own = mapSeverity(r.getSeverity());
            if (own != null) return own;
            break;
        }
        return highestSeverity(v);
    }

    private VulnerabilitySeverity highestSeverity(Vulnerability v) {
        if (v.getRatings() == null || v.getRatings().isEmpty()) return null;
        VulnerabilitySeverity best = null;
        for (Vulnerability.Rating r : v.getRatings()) {
            VulnerabilitySeverity mapped = mapSeverity(r.getSeverity());
            if (mapped == null) continue;
            if (best == null || severityRank(mapped) > severityRank(best)) best = mapped;
        }
        return best;
    }

    private VulnerabilitySeverity mapSeverity(Vulnerability.Rating.Severity s) {
        if (s == null) return null;
        return switch (s) {
            case CRITICAL -> VulnerabilitySeverity.CRITICAL;
            case HIGH -> VulnerabilitySeverity.HIGH;
            case MEDIUM -> VulnerabilitySeverity.MEDIUM;
            case LOW -> VulnerabilitySeverity.LOW;
            case INFO, NONE, UNKNOWN -> VulnerabilitySeverity.UNASSIGNED;
        };
    }

    private static int severityRank(VulnerabilitySeverity s) {
        return switch (s) {
            case CRITICAL -> 4;
            case HIGH -> 3;
            case MEDIUM -> 2;
            case LOW -> 1;
            case UNASSIGNED -> 0;
        };
    }
}
