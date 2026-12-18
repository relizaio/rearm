/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisState;
import io.reliza.model.SourceFormat;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.OpenVexParseResult;
import io.reliza.model.dto.OpenVexParseResult.InvalidStatement;
import io.reliza.model.dto.OpenVexStatement;
import io.reliza.model.dto.StatementRef;
import io.reliza.model.dto.OpenVexValidationResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;

/**
 * Parses an OpenVEX 0.2.0 JSON document and translates each valid statement into the
 * canonical CDX-VEX shape. Per-statement validation uses {@link OpenVexStatementValidator}.
 * Vocabulary expansion uses {@link OpenVexInverseMapper}; lossy translations produce
 * a translation note that flows onto the resulting proposal so reviewers can see the
 * default and override.
 */
@Service
public class OpenVexParser implements VexFormatParser {

    @Autowired OpenVexInverseMapper inverseMapper;

    private final OpenVexStatementValidator validator;

    public OpenVexParser(OpenVexStatementValidator validator) {
        this.validator = validator;
    }

    @Override public SourceFormat format() { return SourceFormat.OPENVEX; }

    @Override
    public VexParseResult parse(String json) {
        OpenVexParseResult raw = parseRaw(json);
        if (raw.docError() != null) {
            return new VexParseResult(List.of(), raw.docError(), 0, List.of(raw.docError()));
        }
        List<String> errors = new ArrayList<>();
        for (InvalidStatement inv : raw.invalid()) errors.addAll(inv.errors());
        List<VexParseEntry> entries = new ArrayList<>(raw.valid().size());
        for (OpenVexStatement stmt : raw.valid()) entries.add(toCanonicalEntry(stmt));
        return new VexParseResult(entries, null, raw.invalid().size(), errors);
    }

    public OpenVexParseResult parseRaw(String json) {
        JsonNode root;
        try {
            root = Utils.OM.readTree(json);
        } catch (RuntimeException e) {
            return new OpenVexParseResult(List.of(), List.of(), CdxVexParser.docParseFailed(e));
        }

        JsonNode statements = root.path("statements");
        if (!statements.isArray()) {
            return new OpenVexParseResult(List.of(), List.of(), "missing or non-array `statements`");
        }

        ZonedDateTime documentTimestamp = timestampOf(root.path("timestamp"));
        List<OpenVexStatement> valid = new ArrayList<>();
        List<InvalidStatement> invalid = new ArrayList<>();
        int index = 0;
        for (JsonNode s : statements) {
            OpenVexStatement stmt = readStatement(s, index, documentTimestamp);
            OpenVexValidationResult vr = validator.validate(stmt);
            if (vr.valid()) {
                valid.add(stmt);
            } else {
                invalid.add(new InvalidStatement(stmt, vr.errors(), index));
            }
            index++;
        }
        return new OpenVexParseResult(valid, invalid, null);
    }

    private OpenVexStatement readStatement(JsonNode s, int index, ZonedDateTime documentTimestamp) {
        String vuln = s.path("vulnerability").path("name").asText(null);
        List<String> products = new ArrayList<>();
        List<StatementRef> references = new ArrayList<>();
        for (JsonNode p : s.path("products")) {
            String id = p.path("@id").asText(null);
            if (id != null) products.add(id);
            String productId = productIdOf(p);
            JsonNode subcomponents = p.path("subcomponents");
            if (subcomponents.isArray() && !subcomponents.isEmpty()) {
                // OpenVEX 0.2.0: the statement is about each subcomponent within this product.
                for (JsonNode sub : subcomponents) {
                    String subId = productIdOf(sub);
                    if (subId != null) {
                        references.add(new StatementRef(subId, productId, StatementRef.kindByPrefix(subId)));
                    }
                }
            } else if (productId != null) {
                references.add(new StatementRef(productId, null, StatementRef.kindByPrefix(productId)));
            }
        }
        List<String> aliases = new ArrayList<>();
        for (JsonNode a : s.path("vulnerability").path("aliases")) {
            if (a.isString() && !a.asText().isBlank()) aliases.add(a.asText());
        }
        ZonedDateTime statedAt = timestampOf(s.path("timestamp"));
        return new OpenVexStatement(
            vuln,
            products,
            s.path("status").asText(null),
            s.path("justification").asText(null),
            s.path("impact_statement").asText(null),
            s.path("action_statement").asText(null),
            index,
            List.copyOf(references),
            List.copyOf(aliases),
            statedAt != null ? statedAt : documentTimestamp
        );
    }

    /**
     * A product's (or subcomponent's) id (FDAW-211 / FDAW-175 3.2a): its {@code @id}, or its
     * {@code identifiers.purl} when the {@code @id} is absent or not a {@code pkg:} purl; null when it has neither.
     */
    static String productIdOf(JsonNode product) {
        String id = product.path("@id").asText(null);
        if (id != null && id.startsWith("pkg:")) return id;
        String purl = product.path("identifiers").path("purl").asText(null);
        if (purl != null && !purl.isBlank()) return purl;
        return id;
    }

    /** An ISO-8601 timestamp, or null when absent or not parseable. */
    static ZonedDateTime timestampOf(JsonNode node) {
        if (node == null || !node.isString()) return null;
        try {
            return ZonedDateTime.parse(node.asText());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    VexParseEntry toCanonicalEntry(OpenVexStatement stmt) {
        AnalysisState state = inverseMapper.toState(stmt.status());
        AnalysisJustification just = inverseMapper.toJustification(stmt.justification());
        List<String> notes = new ArrayList<>();
        if (stmt.justification() != null && just != null) {
            notes.add("OpenVEX justification '" + stmt.justification() + "' expanded to CDX "
                + just.name() + " (default; reviewer can override)");
        }
        CdxVexStatement cdx = new CdxVexStatement(
            stmt.vulnerability(),
            stmt.aliases() != null ? stmt.aliases() : List.of(),
            stmt.products(),
            state,
            just,
            stmt.impactStatement(),
            stmt.actionStatement(),
            null,
            List.of(),
            null,
            jsonOfStatement(stmt),
            stmt.index(),
            stmt.references() != null ? stmt.references() : List.of(),
            stmt.statedAt(),
            null, null, null, null);
        return new VexParseEntry(cdx, notes);
    }

    private String jsonOfStatement(OpenVexStatement s) {
        try {
            return Utils.OM.writeValueAsString(s);
        } catch (Exception e) {
            return "{}";
        }
    }
}
