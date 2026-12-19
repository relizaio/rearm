/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.Artifact;
import io.reliza.model.ArtifactData;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.dto.ImportSummary.ImportDemotionCount;

/** SAFE-1 REQ-108: the summary counts demotions per reason and carries the override outcome. */
class ImportSummaryTest {

    @Test
    void demotionReasonsAreSplitAndCountedPerReason() {
        VexImportResult r = new VexImportResult();
        Map<String, Integer> reasons = new LinkedHashMap<>();
        reasons.put("BROADER_SCOPE_CONFLICT;SEVERITY_MISSING", 2);
        reasons.put("NO_FINDING_ANALYSIS_WRITE", 3);
        r.setDemotionReasons(reasons);
        r.setOverrideOutcome(ImportOverrideOutcome.IGNORED);

        ImportSummary s = ImportSummary.fromResult(r);

        assertEquals(List.of(
            new ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 3),
            new ImportDemotionCount(ImportDemotionReason.BROADER_SCOPE_CONFLICT, 2),
            new ImportDemotionCount(ImportDemotionReason.SEVERITY_MISSING, 2)), s.getDemotions());
        assertEquals(ImportOverrideOutcome.IGNORED, s.getOverrideOutcome());
    }

    /** FDAW-232 T-2: the new reason is counted beside an old one; a map of old names reads as before. */
    @Test
    void justificationRequiredIsCountedAndOldNamesReadUnchanged() {
        Map<String, Integer> reasons = new LinkedHashMap<>();
        reasons.put("NO_FINDING_ANALYSIS_WRITE;JUSTIFICATION_REQUIRED", 2);
        reasons.put("SEVERITY_MISSING", 1);
        assertEquals(List.of(
            new ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 2),
            new ImportDemotionCount(ImportDemotionReason.SEVERITY_MISSING, 1),
            new ImportDemotionCount(ImportDemotionReason.JUSTIFICATION_REQUIRED, 2)),
            ImportSummary.demotionCounts(reasons));

        Map<String, Integer> old = new LinkedHashMap<>();
        old.put("NO_FINDING_ANALYSIS_WRITE", 2);
        old.put("SEVERITY_MISSING", 1);
        assertEquals(List.of(
            new ImportDemotionCount(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, 2),
            new ImportDemotionCount(ImportDemotionReason.SEVERITY_MISSING, 1)),
            ImportSummary.demotionCounts(old));
    }

    @Test
    void unknownReasonsAreSkippedAndNothingDemotedIsEmpty() {
        VexImportResult r = new VexImportResult();
        r.setDemotionReasons(new LinkedHashMap<>(Map.of("FROM_A_NEWER_BUILD", 4)));
        ImportSummary s = ImportSummary.fromResult(r);
        assertTrue(s.getDemotions().isEmpty());
        assertEquals(ImportOverrideOutcome.NONE, s.getOverrideOutcome());

        assertTrue(ImportSummary.fromResult(new VexImportResult()).getDemotions().isEmpty());
    }

    @Test
    void aSummaryStoredBeforeTheFieldsReadsThemAsDefaults() {
        ImportSummary old = Utils.OM.convertValue(Map.of("statementsTotal", 2, "proposalsCreated", 2),
            ImportSummary.class);
        assertTrue(old.getDemotions().isEmpty());
        assertEquals(ImportOverrideOutcome.NONE, old.getOverrideOutcome());
    }

    @Test
    void theStoredShapeRoundTrips() {
        ImportSummary s = new ImportSummary();
        s.setDemotions(List.of(new ImportDemotionCount(ImportDemotionReason.SAME_SCOPE_CONFLICT, 1)));
        s.setOverrideOutcome(ImportOverrideOutcome.RAISED);
        ImportSummary back = Utils.OM.convertValue(Utils.OM.convertValue(s, Map.class), ImportSummary.class);
        assertEquals(s.getDemotions(), back.getDemotions());
        assertEquals(ImportOverrideOutcome.RAISED, back.getOverrideOutcome());
    }

    /** SAFE-3 REQ-313 (g3): statementsAwaitingReconcile defaults to 0 and survives the artifact round trip. */
    @Test
    void awaitingReconcileDefaultsToZeroAndSurvivesTheArtifactRoundTrip() {
        assertEquals(0, new ImportSummary().getStatementsAwaitingReconcile());
        ImportSummary old = Utils.OM.convertValue(Map.of("statementsTotal", 2, "proposalsCreated", 2),
            ImportSummary.class);
        assertEquals(0, old.getStatementsAwaitingReconcile());

        ImportSummary s = new ImportSummary();
        s.setProposalsCreated(3);
        s.setStatementsAwaitingReconcile(2);
        s.setStatementsUnmatched(1);
        ArtifactData ad = new ArtifactData();
        ad.setVexImportSummary(s);
        Artifact a = new Artifact();
        a.setRecordData(Utils.dataToRecord(ad));
        ImportSummary back = ArtifactData.dataFromRecord(a).getVexImportSummary();
        assertEquals(2, back.getStatementsAwaitingReconcile());
        assertEquals(1, back.getStatementsUnmatched());
    }
}
