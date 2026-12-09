/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.reliza.model.ImportOverrideOutcome;
import lombok.Data;

@Data
public class VexImportResult {
    private UUID sourceArtifact;
    private int statementsTotal;
    private int proposalsCreated;
    private int proposalsAutoAccepted;
    private int proposalsAutoRejected;
    // AUTO_ACCEPT statements whose VulnAnalysis write was deferred behind a
    // PENDING MitigationAttestation (conditional claims: environmental
    // justifications or workarounds). Subset of proposalsAutoAccepted.
    private int attestationsDeferred;
    private int proposalsDemoted;
    private int statementsErrored;
    private int statementsUnmatched;
    private List<UUID> createdProposalUuids = new LinkedList<>();
    private List<String> errorMessages = new LinkedList<>();
    /** Counter map: demotion reason -> number of proposals demoted with that reason. */
    private Map<String, Integer> demotionReasons = new LinkedHashMap<>();
    /** What the upload's issuer override did (SAFE-1 REQ-103); NONE when none was sent. */
    private ImportOverrideOutcome overrideOutcome = ImportOverrideOutcome.NONE;
    /**
     * True only when the import refused the whole document before writing anything, because the
     * statements it would open to the per-location dedupe exceed one of the import's limits
     * (VexImportService.BOUND_EXCEEDED_MESSAGE). Every count is then 0 and errorMessages holds
     * exactly that message, after the ignored-override message when an upload's issuer override was
     * IGNORED (SAFE-1 REQ-103).
     */
    private boolean boundExceeded;
}
