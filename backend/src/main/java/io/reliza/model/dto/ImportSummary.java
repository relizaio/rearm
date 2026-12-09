/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportOverrideOutcome;
import lombok.Data;

/**
 * Compact, durable outcome of an inbound artifact import (VEX today), returned by
 * every {@code ArtifactImportHandler}, persisted on the
 * {@code ArtifactData} that produced it and surfaced to the UI
 * (see the {@code Artifact.importSummary} GraphQL field, and its deprecated
 * alias {@code vexImportSummary}). Unlike {@link VexImportResult} -- VEX's
 * transient, per-dispatch working object that also carries the created proposal
 * UUIDs -- this holds only the counts a user needs to understand what happened,
 * so an upload that matched nothing shows "N statements, 0 matched" instead of a
 * silently empty tab. Formerly VexImportSummary.
 *
 * <p>{@code proposalsCreated} counts statements staged for review (PENDING);
 * {@code proposalsAutoAccepted} counts statements applied immediately. A
 * statement that matched no component in the release's SBOM inventory is
 * counted in {@code statementsUnmatched} and produces no proposal.
 *
 * <p>SAFE-1 REQ-108: {@code demotions} counts the statements staged instead of auto-accepted, per
 * reason (a statement staged by the uploader's permission counts in {@code proposalsCreated} and
 * under NO_FINDING_ANALYSIS_WRITE here); {@code overrideOutcome} says what the upload's issuer
 * override did. Both are absent on summaries stored before SAFE-1.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ImportSummary {
    private int statementsTotal;
    private int proposalsCreated;
    private int proposalsAutoAccepted;
    private int proposalsAutoRejected;
    // VEX only (0 for other types): subset of proposalsAutoAccepted whose analysis
    // write is deferred behind a PENDING MitigationAttestation (conditional claims).
    private int attestationsDeferred;
    private int statementsUnmatched;
    /**
     * SAFE-3 REQ-313: PENDING proposals the import stored with matchStatus SBOM_PENDING (waiting for
     * the release's SBOM reconcile; re-checked automatically when it completes). Disjoint from
     * statementsUnmatched; both are subsets of proposalsCreated.
     */
    private int statementsAwaitingReconcile;
    private int statementsErrored;
    // Re-imported statements identical to what is already stored (no new proposal or record).
    private int statementsUnchanged;
    // Capped at MAX_ERROR_MESSAGES so a pathological VEX can't bloat the artifact record.
    private List<String> errorMessages;
    // Statements staged instead of auto-accepted, per reason; empty when nothing was demoted.
    private List<ImportDemotionCount> demotions = new ArrayList<>();
    private ImportOverrideOutcome overrideOutcome = ImportOverrideOutcome.NONE;

    /** One demotion reason and how many statements it staged. */
    public record ImportDemotionCount(ImportDemotionReason reason, int count) {}

    public static final int MAX_ERROR_MESSAGES = 20;

    public static ImportSummary fromResult(VexImportResult r) {
        ImportSummary s = new ImportSummary();
        s.setStatementsTotal(r.getStatementsTotal());
        s.setProposalsCreated(r.getProposalsCreated());
        s.setProposalsAutoAccepted(r.getProposalsAutoAccepted());
        s.setProposalsAutoRejected(r.getProposalsAutoRejected());
        s.setAttestationsDeferred(r.getAttestationsDeferred());
        s.setStatementsUnmatched(r.getStatementsUnmatched());
        s.setStatementsErrored(r.getStatementsErrored());
        s.setDemotions(demotionCounts(r.getDemotionReasons()));
        s.setOverrideOutcome(r.getOverrideOutcome() != null ? r.getOverrideOutcome() : ImportOverrideOutcome.NONE);
        List<String> errors = r.getErrorMessages();
        if (errors != null && !errors.isEmpty()) {
            s.setErrorMessages(errors.size() > MAX_ERROR_MESSAGES
                ? List.copyOf(errors.subList(0, MAX_ERROR_MESSAGES))
                : List.copyOf(errors));
        }
        return s;
    }

    /**
     * Counts per reason from VEX's demotion map, whose keys are reasons joined with {@code ;}: each
     * key is split and its count added to every reason it names; unknown names are skipped. In the
     * enum's order.
     */
    static List<ImportDemotionCount> demotionCounts(Map<String, Integer> demotionReasons) {
        Map<ImportDemotionReason, Integer> counts = new EnumMap<>(ImportDemotionReason.class);
        if (demotionReasons != null) {
            demotionReasons.forEach((key, n) -> {
                if (key == null || n == null) return;
                for (String part : key.split(ImportDemotionReason.SEPARATOR)) {
                    ImportDemotionReason reason = ImportDemotionReason.parse(part);
                    if (reason != null) counts.merge(reason, n, Integer::sum);
                }
            });
        }
        List<ImportDemotionCount> out = new ArrayList<>();
        counts.forEach((reason, n) -> out.add(new ImportDemotionCount(reason, n)));
        return out;
    }
}
