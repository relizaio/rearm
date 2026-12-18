/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;

import io.reliza.common.LogSafe;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportResult;

/**
 * FDAW-232 T-13: the REJECT log line of {@code applyVerdict} writes the statement's vulnerability id only through
 * {@link LogSafe#text}: no CR, LF or bidi override from the document reaches the log.
 */
class VexImportRejectLogTest {

    @Test
    void theRejectLineWritesTheIdLogSafe() throws Exception {
        String id = "CVE-2099-1\r\nFORGED \u202E" + "x".repeat(300);
        SupplierRigStatement s = new SupplierRigStatement(id);
        VexImportPipelineNoCredentialTest.SupplierRig rig = new VexImportPipelineNoCredentialTest.SupplierRig(s.stmt);

        VexImportResult result;
        List<LogEvent> hits;
        try (FaultLogCapture capture = new FaultLogCapture(VexImportService.class)) {
            result = rig.run(IssuerClass.VENDOR, ImportMode.REJECT);
            hits = capture.hits("VEX import REJECTed statement for");
        }

        assertEquals(1, result.getProposalsAutoRejected());
        verify(rig.proposals, never()).createProposal(any(), any());
        assertEquals(1, hits.size(), String.valueOf(hits));
        String line = hits.get(0).getMessage().getFormattedMessage();
        assertTrue(line.contains(LogSafe.text(id)), line);
        assertFalse(line.contains("\r"), line);
        assertFalse(line.contains("\n"), line);
        assertFalse(line.contains("\u202E"), line);
        assertFalse(line.contains(id), line);
    }

    /** One EXPLOITABLE statement on the rig's purl with the given id. */
    private record SupplierRigStatement(CdxVexStatement stmt) {
        SupplierRigStatement(String id) {
            this(new CdxVexStatement(id, List.of(), List.of("pkg:npm/fdaw232-pipeline@1.0.0"),
                AnalysisState.EXPLOITABLE, null, null, null, null, List.of(), VulnerabilitySeverity.HIGH, "{}"));
        }
    }
}
