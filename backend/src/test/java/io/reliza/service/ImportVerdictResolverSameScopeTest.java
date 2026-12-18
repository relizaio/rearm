/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.TrustAction;
import io.reliza.model.VulnAnalysisData;

/**
 * SAFE-1 REQ-106: an AUTO_ACCEPT never moves an existing analysis at the same scope and object to
 * the other suppression class, in either direction; the broader-scope guard still answers first.
 */
class ImportVerdictResolverSameScopeTest {

    /** FDAW-227 3.8: the 6b check of a call whose answer does not matter here. */
    static final ImportVerdictResolver.UncontrolledRiskCheck NO_SHADOW = () -> false;

    private final ImportVerdictResolver r = new ImportVerdictResolver();
    private final UUID componentA = UUID.randomUUID();

    @Test
    void selfNotAffectedOverSameScopeExploitableStages() {
        var v = r.resolveWithConflictCheck(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA, List.of(analysis(AnalysisScope.COMPONENT, componentA, AnalysisState.EXPLOITABLE)), NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), v.demotionReason());
    }

    @Test
    void selfExploitableOverSameScopeNotAffectedStages() {
        var v = r.resolveWithConflictCheck(IssuerClass.SELF, AnalysisState.EXPLOITABLE, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA, List.of(analysis(AnalysisScope.COMPONENT, componentA, AnalysisState.NOT_AFFECTED)), NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), v.demotionReason());
    }

    @Test
    void sameSuppressionClassOtherStateStaysAutoAccept() {
        var v = r.resolveWithConflictCheck(IssuerClass.SELF, AnalysisState.FALSE_POSITIVE, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA, List.of(analysis(AnalysisScope.COMPONENT, componentA, AnalysisState.NOT_AFFECTED)), NO_SHADOW);
        assertEquals(TrustAction.AUTO_ACCEPT, v.action());
        assertNull(v.demotionReason());
    }

    @Test
    void sameScopeOfAnotherObjectStaysAutoAccept() {
        var v = r.resolveWithConflictCheck(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA,
            List.of(analysis(AnalysisScope.COMPONENT, UUID.randomUUID(), AnalysisState.EXPLOITABLE)), NO_SHADOW);
        assertEquals(TrustAction.AUTO_ACCEPT, v.action());
        assertNull(v.demotionReason());
    }

    @Test
    void broaderConflictIsReportedFirst() {
        var v = r.resolveWithConflictCheck(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA, List.of(
                analysis(AnalysisScope.COMPONENT, componentA, AnalysisState.EXPLOITABLE),
                analysis(AnalysisScope.ORG, UUID.randomUUID(), AnalysisState.EXPLOITABLE)), NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.BROADER_SCOPE_CONFLICT.name(), v.demotionReason());
    }

    @Test
    void aStagedVerdictIsNotReDecided() {
        var v = r.resolveWithConflictCheck(IssuerClass.THIRD_PARTY, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT,
            AnalysisScope.COMPONENT, componentA, List.of(analysis(AnalysisScope.COMPONENT, componentA, AnalysisState.EXPLOITABLE)), NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertNull(v.demotionReason(), "the gate staged it; no conflict reason is added");
    }

    private static VulnAnalysisData analysis(AnalysisScope scope, UUID scopeUuid, AnalysisState state) {
        VulnAnalysisData d = mock(VulnAnalysisData.class);
        when(d.getScope()).thenReturn(scope);
        when(d.getScopeUuid()).thenReturn(scopeUuid);
        when(d.getAnalysisState()).thenReturn(state);
        return d;
    }
}
