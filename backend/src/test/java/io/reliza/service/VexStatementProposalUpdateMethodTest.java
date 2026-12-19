/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.model.DiscoveryMethod;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VexStatementProposalDataAssessmentTest;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-5: a reviewer's Modify of a pending proposal sets its discovery method when one
 * is sent and keeps it when none is.
 */
class VexStatementProposalUpdateMethodTest {

    private VexStatementProposalData updated(DiscoveryMethod sent) throws Exception {
        VexStatementProposalRepository repo = mock(VexStatementProposalRepository.class);
        VexStatementProposalService svc = new VexStatementProposalService(repo);
        svc.auditService = mock(AuditService.class);
        VexStatementProposalData d = VexStatementProposalDataAssessmentTest.typed();
        VexStatementProposal e = new VexStatementProposal();
        e.setUuid(d.getUuid());
        e.setRecordData(d.toRecordData());
        when(repo.findByIdWriteLocked(d.getUuid())).thenReturn(Optional.of(e));
        when(repo.findById(any(UUID.class))).thenReturn(Optional.empty());
        when(repo.save(any(VexStatementProposal.class))).thenAnswer(inv -> inv.getArgument(0));
        VexStatementProposalData updates = VexStatementProposalDataAssessmentTest.typed();
        updates.setDiscoveryMethod(sent);
        updates.setAnalysisState(null);
        return svc.updateProposal(d.getUuid(), updates, WhoUpdated.getTestWhoUpdated());
    }

    @Test
    void aSentMethodIsSetAndNoneKeepsIt() throws Exception {
        assertEquals(DiscoveryMethod.SECURITY_TESTING, updated(DiscoveryMethod.SECURITY_TESTING).getDiscoveryMethod());
        assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, updated(null).getDiscoveryMethod());
    }
}
