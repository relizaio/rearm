/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportedFrom;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * FDAW-211 r3 T-5b (change 1, "never sends"), with FDAW-218's update plan: accepting a VEX proposal sends no
 * residual risk conclusion and no update plan, on the create (the ImportedFrom overload) and on the update (the
 * three-argument {@link AssessmentFields}, through the ImportedFrom overload), and passes the proposal's discovery
 * method, risk level and controls.
 */
class VexStatementProposalNeverSendsConclusionTest {

    private static final List<RiskControl> CONTROLS = List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation"));

    private VexStatementProposalRepository repo;
    private VulnAnalysisService vulnService;
    private VexStatementProposalService svc;

    @BeforeEach
    void setUp() {
        repo = mock(VexStatementProposalRepository.class);
        vulnService = mock(VulnAnalysisService.class);
        svc = new VexStatementProposalService(repo);
        svc.getOrganizationService = mock(GetOrganizationService.class);
        svc.auditService = mock(AuditService.class);
        svc.vulnAnalysisService = vulnService;
        svc.conditionalPredicate = new ConditionalMitigationPredicate();
        svc.attestationService = mock(MitigationAttestationService.class);
        when(repo.save(any(VexStatementProposal.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private VexStatementProposalData pending() {
        VexStatementProposalData d = VexStatementProposalData.createVexStatementProposalData(
            UUID.randomUUID(), UUID.randomUUID(), SourceFormat.CDX_VEX, "h1", "{}",
            AnalysisScope.RELEASE, UUID.randomUUID(), "pkg:npm/x", "pkg:npm/x@1.0.0", LocationType.PURL,
            "CVE-2026-1", List.of(), FindingType.VULNERABILITY,
            AnalysisState.EXPLOITABLE, null, "Reachable", VulnerabilitySeverity.HIGH,
            List.of(), null, null, List.of(), IssuerClass.SELF, ImportMode.AUTO_ACCEPT, null,
            DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.MEDIUM, CONTROLS);
        VexStatementProposal e = new VexStatementProposal();
        e.setUuid(d.getUuid());
        e.setRecordData(d.toRecordData());
        when(repo.findByIdWriteLocked(d.getUuid())).thenReturn(Optional.of(e));
        return d;
    }

    @Test
    void aCreateSendsNoConclusionAndRecordsWhereItCameFrom() throws RelizaException {
        VexStatementProposalData d = pending();
        when(vulnService.findByOrgAndLocationAndFindingIdAndScopeAndType(any(), any(), any(), any(), any(), any()))
            .thenReturn(Optional.empty());
        VulnAnalysisData created = mock(VulnAnalysisData.class);
        when(created.getUuid()).thenReturn(UUID.randomUUID());
        when(vulnService.createVulnAnalysis(any(CreateVulnAnalysisDto.class), any(WhoUpdated.class),
            any(ImportedFrom.class))).thenReturn(created);

        svc.accept(d.getUuid(), WhoUpdated.getTestWhoUpdated());

        ArgumentCaptor<CreateVulnAnalysisDto> dto = ArgumentCaptor.forClass(CreateVulnAnalysisDto.class);
        verify(vulnService).createVulnAnalysis(dto.capture(), any(WhoUpdated.class),
            eq(new ImportedFrom(d.getUuid(), d.getSourceArtifact())));
        assertNull(dto.getValue().getResidualRiskAcceptability());
        assertNull(dto.getValue().getResidualRiskRationale());
        assertNull(dto.getValue().getRiskFileReference());
        assertNull(dto.getValue().getPatchDisposition());
        assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, dto.getValue().getDiscoveryMethod());
        assertEquals(RiskLevel.MEDIUM, dto.getValue().getRiskLevel());
        assertEquals(CONTROLS, dto.getValue().getControls());
        verify(vulnService, never()).createVulnAnalysis(any(), any());
    }

    @Test
    void anUpdateSendsTheThreeTypedFieldsOnly() throws RelizaException {
        VexStatementProposalData d = pending();
        VulnAnalysisData stored = mock(VulnAnalysisData.class);
        UUID storedUuid = UUID.randomUUID();
        when(stored.getUuid()).thenReturn(storedUuid);
        when(vulnService.findByOrgAndLocationAndFindingIdAndScopeAndType(any(), any(), any(), any(), any(), any()))
            .thenReturn(Optional.of(stored));
        when(vulnService.updateAnalysisState(any(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(AssessmentFields.class), any(ImportedFrom.class), any())).thenReturn(stored);

        svc.accept(d.getUuid(), WhoUpdated.getTestWhoUpdated());

        ArgumentCaptor<AssessmentFields> sent = ArgumentCaptor.forClass(AssessmentFields.class);
        verify(vulnService).updateAnalysisState(eq(storedUuid), eq(AnalysisState.EXPLOITABLE),
            eq((AnalysisJustification) null), eq("Reachable"), any(), eq(VulnerabilitySeverity.HIGH), any(), any(), any(),
            sent.capture(), eq(new ImportedFrom(d.getUuid(), d.getSourceArtifact())), any());
        assertEquals(new AssessmentFields(DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.MEDIUM, CONTROLS),
            sent.getValue());
        assertNull(sent.getValue().residualRiskAcceptability());
        assertNull(sent.getValue().residualRiskRationale());
        assertNull(sent.getValue().riskFileReference());
        assertNull(sent.getValue().patchDisposition());
        verify(vulnService, never()).updateAnalysisState(any(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(AssessmentFields.class), any());
    }
}
