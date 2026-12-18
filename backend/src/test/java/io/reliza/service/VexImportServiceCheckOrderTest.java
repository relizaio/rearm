/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * SAFE-1 3.5 / REQ-102 x REQ-106: on {@link VexImportService#dispatch}, the same-scope conflict
 * guard (REQ-106, decided inside {@link ImportVerdictResolver#resolveWithConflictCheck}) is
 * decided before the uploading credential's Finding-Analysis-write check (REQ-102). Once the
 * same-scope guard has already staged a statement, NO_FINDING_ANALYSIS_WRITE must not also be
 * recorded -- the demotion reason stays exactly SAME_SCOPE_CONFLICT. A mutant that moves the
 * REQ-102 check so it fires regardless of the already-decided action (i.e. ahead of / independent
 * of the same-scope check) appends NO_FINDING_ANALYSIS_WRITE on top and fails this test.
 */
class VexImportServiceCheckOrderTest {

    @Test
    void sameScopeConflictReasonIsNotJoinedWithNoFindingAnalysisWrite() throws Exception {
        UUID org = UUID.randomUUID();
        UUID release = UUID.randomUUID();
        UUID component = UUID.randomUUID();
        String purl = "pkg:npm/safe5-order@1.0.0";
        WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();

        VexImportService svc = new VexImportService();
        svc.getOrganizationService = mock(GetOrganizationService.class);
        CdxVexParser parser = mock(CdxVexParser.class);
        // SELF + NOT_AFFECTED: gate x mode is AUTO_ACCEPT, so the only reasons that can appear
        // come from the conflict guard and/or the credential check.
        CdxVexStatement stmt = new CdxVexStatement("CVE-2099-0000200", List.of(), List.of(purl),
                AnalysisState.NOT_AFFECTED, null, null, null, null, List.of(), VulnerabilitySeverity.HIGH, "{}");
        when(parser.parse(any())).thenReturn(new VexParseResult(
                List.of(new VexParseEntry(stmt, List.of())), null, 0, List.of()));
        svc.cdxVexParser = parser;

        PurlReleaseResolver purlResolver = mock(PurlReleaseResolver.class);
        when(purlResolver.resolve(org, purl)).thenReturn(Set.of(release));
        SharedReleaseService srs = mock(SharedReleaseService.class);
        ReleaseData rd = mock(ReleaseData.class);
        when(rd.getUuid()).thenReturn(release);
        when(rd.getOrg()).thenReturn(org);
        when(rd.getComponent()).thenReturn(component);
        when(srs.getReleaseDataLight(release, org)).thenReturn(Optional.of(rd));
        PurlScopeMatcher matcher = new PurlScopeMatcher();
        matcher.purlReleaseResolver = purlResolver;
        matcher.scopeTargetResolver = new ScopeTargetResolver();
        matcher.scopeTargetResolver.sharedReleaseService = srs;
        svc.matcher = matcher;

        // Existing COMPONENT row at the same object, opposite suppression class: SAME_SCOPE_CONFLICT.
        VulnAnalysisData existing = mock(VulnAnalysisData.class);
        when(existing.getScope()).thenReturn(AnalysisScope.COMPONENT);
        when(existing.getScopeUuid()).thenReturn(component);
        when(existing.getAnalysisState()).thenReturn(AnalysisState.EXPLOITABLE);
        VulnAnalysisService vulnAnalysisService = mock(VulnAnalysisService.class);
        when(vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(any(), any(), any(), any()))
            .thenReturn(List.of(existing));
        svc.vulnAnalysisService = vulnAnalysisService;
        svc.proposalRepository = mock(VexStatementProposalRepository.class);
        VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
        when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
        svc.vulnerabilityRecordService = records;
        svc.verdictResolver = new ImportVerdictResolver();
        SbomComponentService sbomComponentService = mock(SbomComponentService.class);
        when(sbomComponentService.releaseHasSbomComponents(any(), any())).thenReturn(true);
        svc.sbomComponentService = sbomComponentService;

        VexStatementProposalService proposals = mock(VexStatementProposalService.class);
        ArgumentCaptor<VexStatementProposalData> created = ArgumentCaptor.forClass(VexStatementProposalData.class);
        when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
        svc.proposalService = proposals;

        ArtifactDto artDto = ArtifactDto.builder()
            .bomFormat(BomFormat.CYCLONEDX)
            .importScope(AnalysisScope.COMPONENT)
            .importMode(ImportMode.AUTO_ACCEPT)
            .displayIdentifier("order-test.json")
            .build();

        // No Finding Analysis write at the target: ImportAuthority.NONE holds nothing anywhere.
        ImportSummary summary = svc.dispatch(UUID.randomUUID(), artDto, rd,
            new ImportOrigin(ArtifactBelongsTo.RELEASE, IssuerClass.SELF),
            "{}".getBytes(), ImportAuthority.NONE, wu);

        assertEquals(1, summary.getProposalsCreated());
        VexStatementProposalData candidate = created.getValue();
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), candidate.getDemotionReason(),
            "the same-scope guard decides first; NO_FINDING_ANALYSIS_WRITE must not also be appended "
            + "once the statement is already staged");
    }
}
