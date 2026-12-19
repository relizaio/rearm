/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.util.List;

/**
 * Raw CDX-VEX parse output. {@code skippedNoAnalysis} counts vulnerabilities[]
 * entries dropped because they carry no analysis block (a CycloneDX
 * vulnerability without analysis is a plain vulnerability report, not a VEX
 * statement) -- surfaced so an upload that yields zero statements can tell the
 * user why instead of reporting a bare "0 statements". {@code skipped} lists the
 * same entries with their index and id (FDAW-211 / FDAW-175 3.2 step 2), together with the entries the parser
 * refused as unreadable (FDAW-244 3.4), both kinds in document order; and {@code translationNotes} holds each
 * statement's notes, by statement, in order. Every index is the entry's 0-based position in the uploaded document.
 */
public record CdxVexParseResult(List<CdxVexStatement> statements, String docError, int skippedNoAnalysis,
        List<SkippedEntry> skipped, List<List<String>> translationNotes) {

    /**
     * One vulnerabilities[] entry that was not read as a statement: its 0-based index in the document, its id, and
     * {@code unreadableReason}, null for an entry without an analysis block, otherwise why the parser refused the
     * entry (FDAW-244 3.3).
     */
    public record SkippedEntry(int index, String id, String unreadableReason) {

        /** An entry without an analysis block. */
        public SkippedEntry(int index, String id) {
            this(index, id, null);
        }

        /** True for an entry the parser refused (as opposed to one without an analysis block). */
        public boolean unreadable() {
            return unreadableReason != null;
        }
    }

    public CdxVexParseResult(List<CdxVexStatement> statements, String docError, int skippedNoAnalysis) {
        this(statements, docError, skippedNoAnalysis, List.of(), List.of());
    }
}
