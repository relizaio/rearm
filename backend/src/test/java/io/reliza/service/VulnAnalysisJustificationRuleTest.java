/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisState;
import io.reliza.model.OrganizationData;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-7b: the organization setting {@code justificationMandatory} in one place, used by
 * the finding dialog's create and update and by the release VEX import's refusal (b).
 */
class VulnAnalysisJustificationRuleTest {

    private static OrganizationData org(Boolean mandatory) {
        OrganizationData.Settings s = new OrganizationData.Settings();
        s.setJustificationMandatory(mandatory);
        OrganizationData od = mock(OrganizationData.class);
        when(od.getSettingsWithDefaults()).thenReturn(s);
        return od;
    }

    @Test
    void notAffectedWithoutAJustificationIsRefusedWhenTheSettingIsOn() {
        assertEquals("Justification is required by organization settings for NOT_AFFECTED findings",
            VulnAnalysisService.justificationRequiredProblem(org(true), AnalysisState.NOT_AFFECTED, null, null));
    }

    @Test
    void anyJustificationAnotherStateOrTheSettingOffPasses() {
        AnalysisJustification j = AnalysisJustification.CODE_NOT_REACHABLE;
        assertNull(VulnAnalysisService.justificationRequiredProblem(org(true), AnalysisState.NOT_AFFECTED, j, null));
        assertNull(VulnAnalysisService.justificationRequiredProblem(org(true), AnalysisState.NOT_AFFECTED, null, j));
        assertNull(VulnAnalysisService.justificationRequiredProblem(org(true), AnalysisState.EXPLOITABLE, null, null));
        assertNull(VulnAnalysisService.justificationRequiredProblem(org(false), AnalysisState.NOT_AFFECTED, null, null));
        assertNull(VulnAnalysisService.justificationRequiredProblem(null, AnalysisState.NOT_AFFECTED, null, null));
    }

    @Test
    void theFindingDialogsCreateAndUpdateCallIt() throws Exception {
        String src = Files.readString(Path.of("src/main/java/io/reliza/ws/VulnAnalysisDataFetcher.java"));
        int calls = src.split("VulnAnalysisService\\.justificationRequiredProblem\\(", -1).length - 1;
        assertEquals(2, calls, "create and update");
        assertTrue(!src.contains("\"Justification is required by organization settings"), "no second copy of the text");
    }
}
