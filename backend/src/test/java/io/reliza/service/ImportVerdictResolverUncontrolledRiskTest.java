/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.TrustAction;
import io.reliza.model.VulnAnalysisData;

/**
 * FDAW-227 T-19 (3.8 step 6): an import never clears an uncontrolled risk on its own. 6a stages a statement that is
 * not exploitable over an uncontrolled record at its own scope and object with UNCONTROLLED_RISK_CONFLICT; 6b stages
 * with PERSON_DECISION_REQUIRED when the caller's check answers true. The check runs at most once, only after steps 1
 * to 5 and 6a let the statement through, and never for an exploitable statement.
 */
class ImportVerdictResolverUncontrolledRiskTest {

    private final ImportVerdictResolver r = new ImportVerdictResolver();
    private final UUID release = UUID.randomUUID();

    /** A check answering {@code answer} that counts its calls. */
    static final class Counting implements ImportVerdictResolver.UncontrolledRiskCheck {
        final AtomicInteger calls = new AtomicInteger();
        final boolean answer;

        Counting(boolean answer) {
            this.answer = answer;
        }

        @Override
        public boolean wouldHide() {
            calls.incrementAndGet();
            return answer;
        }
    }

    private static VulnAnalysisData analysis(AnalysisScope scope, UUID scopeUuid, AnalysisState state,
            ResidualRiskAcceptability acceptability) {
        VulnAnalysisData d = mock(VulnAnalysisData.class);
        when(d.getScope()).thenReturn(scope);
        when(d.getScopeUuid()).thenReturn(scopeUuid);
        when(d.getAnalysisState()).thenReturn(state);
        when(d.getResidualRiskAcceptability()).thenReturn(acceptability);
        return d;
    }

    private VulnAnalysisData uncontrolledHere() {
        return analysis(AnalysisScope.RELEASE, release, AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE);
    }

    private ImportVerdictResolver.Verdict at(IssuerClass issuer, AnalysisState state, ImportMode mode,
            List<VulnAnalysisData> rows, ImportVerdictResolver.UncontrolledRiskCheck check) {
        return r.resolveWithConflictCheck(issuer, state, mode, AnalysisScope.RELEASE, release, rows, check);
    }

    // 6a

    @Test
    void inTriageOverTheUncontrolledRecordAtItsOwnScopeStagesWithoutTheCheck() {
        for (IssuerClass issuer : new IssuerClass[] { IssuerClass.VENDOR, null, IssuerClass.SELF }) {
            Counting check = new Counting(true);
            var v = at(issuer, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()), check);
            assertEquals(TrustAction.STAGE, v.action(), String.valueOf(issuer));
            assertEquals(ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT.name(), v.demotionReason());
            assertEquals(0, check.calls.get(), "6a holds, 6b is not called");
        }
    }

    @Test
    void aThirdPartyStatementIsStagedByTheTrustGateFirst() {
        Counting check = new Counting(true);
        var v = at(IssuerClass.THIRD_PARTY, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()),
                check);
        assertEquals(TrustAction.STAGE, v.action());
        assertNull(v.demotionReason());
        assertEquals(0, check.calls.get());
    }

    @Test
    void anAcceptableOrUnconcludedExploitableRecordIsNoUncontrolledRisk() {
        for (ResidualRiskAcceptability a : new ResidualRiskAcceptability[] { ResidualRiskAcceptability.ACCEPTABLE, null }) {
            var v = at(IssuerClass.VENDOR, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT,
                    List.of(analysis(AnalysisScope.RELEASE, release, AnalysisState.EXPLOITABLE, a)),
                    ImportVerdictResolverSameScopeTest.NO_SHADOW);
            assertEquals(TrustAction.AUTO_ACCEPT, v.action(), String.valueOf(a));
            assertNull(v.demotionReason());
        }
    }

    @Test
    void anOrgStatementOverTheUncontrolledOrgRecordStages() {
        UUID org = UUID.randomUUID();
        var v = r.resolveWithConflictCheck(IssuerClass.VENDOR, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT,
                AnalysisScope.ORG, org, List.of(analysis(AnalysisScope.ORG, org, AnalysisState.EXPLOITABLE,
                        ResidualRiskAcceptability.NOT_ACCEPTABLE)), ImportVerdictResolverSameScopeTest.NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT.name(), v.demotionReason());
    }

    @Test
    void aNullStateOverTheUncontrolledRecordStages() {
        var v = at(IssuerClass.SELF, null, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()),
                ImportVerdictResolverSameScopeTest.NO_SHADOW);
        assertEquals(TrustAction.STAGE, v.action());
        assertNull(v.demotionReason(), "the trust gate stages a null state first");
    }

    // 6b

    @Test
    void inTriageWithNoRowAtItsSlotStagesWhenTheCheckSaysSo() {
        Counting yes = new Counting(true);
        var v = at(IssuerClass.VENDOR, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT, List.of(), yes);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), v.demotionReason());
        assertEquals(1, yes.calls.get());
        Counting no = new Counting(false);
        v = at(IssuerClass.VENDOR, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT,
                List.of(analysis(AnalysisScope.RELEASE, UUID.randomUUID(), AnalysisState.EXPLOITABLE,
                        ResidualRiskAcceptability.NOT_ACCEPTABLE)), no);
        assertEquals(TrustAction.AUTO_ACCEPT, v.action(), "the check, not the row of another release, decides");
        assertNull(v.demotionReason());
        assertEquals(1, no.calls.get());
    }

    @Test
    void notAffectedUnderABroaderUncontrolledRecordIsStep4s() {
        Counting check = new Counting(true);
        var v = at(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT, List.of(analysis(
                AnalysisScope.ORG, UUID.randomUUID(), AnalysisState.EXPLOITABLE, ResidualRiskAcceptability.NOT_ACCEPTABLE)),
                check);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.BROADER_SCOPE_CONFLICT.name(), v.demotionReason());
        assertEquals(0, check.calls.get());
    }

    @Test
    void notAffectedWithNoRowStagesWhenTheCheckSaysSo() {
        Counting check = new Counting(true);
        var v = at(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT, List.of(), check);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), v.demotionReason());
        assertEquals(1, check.calls.get());
    }

    @Test
    void sixAWinsOverSixB() {
        Counting check = new Counting(true);
        var v = at(IssuerClass.SELF, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()), check);
        assertEquals(ImportDemotionReason.UNCONTROLLED_RISK_CONFLICT.name(), v.demotionReason());
        assertEquals(0, check.calls.get());
    }

    // never called

    /** FDAW-250 round 1 (T-2): 6a does not hold for EXPLOITABLE, 6b asks the check (the service's gate decides). */
    @Test
    void anExploitableStatementSkips6aAndAsksTheCheck() {
        Counting check = new Counting(false);
        var v = at(IssuerClass.SELF, AnalysisState.EXPLOITABLE, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()),
                check);
        assertEquals(TrustAction.AUTO_ACCEPT, v.action());
        assertNull(v.demotionReason());
        assertEquals(1, check.calls.get());
    }

    /** FDAW-250 round 1 (T-2), the tester's probe r3 verdict: exploitable with no row at its slot reaches 6b. */
    @Test
    void anExploitableStatementWithNoRowAtItsSlotStagesWhenTheCheckSaysSo() {
        for (IssuerClass issuer : new IssuerClass[] { IssuerClass.SELF, IssuerClass.VENDOR }) {
            Counting yes = new Counting(true);
            var staged = at(issuer, AnalysisState.EXPLOITABLE, ImportMode.AUTO_ACCEPT, List.of(), yes);
            assertEquals(TrustAction.STAGE, staged.action(), issuer.name());
            assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), staged.demotionReason(), issuer.name());
            assertEquals(1, yes.calls.get(), issuer.name());

            Counting no = new Counting(false);
            var accepted = at(issuer, AnalysisState.EXPLOITABLE, ImportMode.AUTO_ACCEPT, List.of(), no);
            assertEquals(TrustAction.AUTO_ACCEPT, accepted.action(), issuer.name());
            assertNull(accepted.demotionReason(), issuer.name());
            assertEquals(1, no.calls.get(), issuer.name());
        }
    }

    @Test
    void notAffectedOverTheRecordIsStep5s() {
        Counting check = new Counting(true);
        var v = at(IssuerClass.SELF, AnalysisState.NOT_AFFECTED, ImportMode.AUTO_ACCEPT, List.of(uncontrolledHere()),
                check);
        assertEquals(TrustAction.STAGE, v.action());
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), v.demotionReason());
        assertEquals(0, check.calls.get());
    }

    @Test
    void stageOrRejectModeKeepsItsVerdictUnchecked() {
        for (ImportMode mode : new ImportMode[] { ImportMode.STAGE, ImportMode.REJECT }) {
            Counting check = new Counting(true);
            var v = at(IssuerClass.SELF, AnalysisState.IN_TRIAGE, mode, List.of(uncontrolledHere()), check);
            assertEquals(ImportMode.STAGE == mode ? TrustAction.STAGE : TrustAction.REJECT, v.action());
            assertNull(v.demotionReason());
            assertEquals(0, check.calls.get());
        }
    }

    @Test
    void aNullCheckThrows() {
        assertThrows(NullPointerException.class,
                () -> at(IssuerClass.SELF, AnalysisState.IN_TRIAGE, ImportMode.AUTO_ACCEPT, List.of(), null));
    }
}
