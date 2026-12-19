/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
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
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * SAFE-34 REQ-3407 and REQ-3408: where main's import plan meets SAFE-1's upload authority in
 * {@link VexImportService#dispatch}. An upload from a DELIVERABLE (binding class VENDOR) sends the
 * override SELF with no Finding Analysis write, so the override is IGNORED and the effective class
 * is VENDOR. One statement, three product purls, each matched to the same RELEASE target: one group
 * of three candidates, which the plan opens.
 */
class VexImportIgnoredOverridePlanTest {

    private static final String IGNORED_MESSAGE = "Issuer override SELF ignored: raising trust needs Finding "
        + "Analysis write at the RELEASE scope; the upload's own class VENDOR was used";

    private final UUID org = UUID.randomUUID();
    private final UUID release = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();

    private VexImportService svc;
    private VexStatementProposalService proposals;
    private ArgumentCaptor<VexStatementProposalData> created;
    private ReleaseData rd;

    @BeforeEach
    void setUp() throws Exception {
        svc = new VexImportService();
        svc.getOrganizationService = mock(GetOrganizationService.class);
        CdxVexParser parser = mock(CdxVexParser.class);
        CdxVexStatement stmt = new CdxVexStatement("CVE-2099-0003400", List.of(),
            List.of("pkg:npm/safe34-a@1.0.0", "pkg:npm/safe34-b@1.0.0", "pkg:npm/safe34-c@1.0.0"),
            AnalysisState.NOT_AFFECTED, null, null, null, null, List.of(), VulnerabilitySeverity.HIGH, "{}");
        when(parser.parse(any())).thenReturn(new VexParseResult(
            List.of(new VexParseEntry(stmt, List.of())), null, 0, List.of()));
        svc.cdxVexParser = parser;

        PurlScopeMatcher matcher = mock(PurlScopeMatcher.class);
        when(matcher.match(any(), any(), any(), any()))
            .thenReturn(List.of(new MatchCandidate(AnalysisScope.RELEASE, target)));
        svc.matcher = matcher;

        svc.vulnAnalysisService = mock(VulnAnalysisService.class);
        VulnerabilityRecordService records = mock(VulnerabilityRecordService.class);
        when(records.getByAlias(any(), any())).thenReturn(Optional.empty());
        svc.vulnerabilityRecordService = records;
        svc.proposalRepository = mock(VexStatementProposalRepository.class);
        SbomComponentService sbomComponentService = mock(SbomComponentService.class);
        when(sbomComponentService.releaseHasSbomComponents(any(), any())).thenReturn(true);
        svc.sbomComponentService = sbomComponentService;
        svc.verdictResolver = new ImportVerdictResolver();

        proposals = mock(VexStatementProposalService.class);
        created = ArgumentCaptor.forClass(VexStatementProposalData.class);
        when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
        svc.proposalService = proposals;

        rd = mock(ReleaseData.class);
        when(rd.getUuid()).thenReturn(release);
        when(rd.getOrg()).thenReturn(org);
    }

    private ImportSummary upload() throws Exception {
        ArtifactDto artDto = ArtifactDto.builder()
            .bomFormat(BomFormat.CYCLONEDX)
            .importScope(AnalysisScope.RELEASE)
            .importMode(ImportMode.AUTO_ACCEPT)
            .userIssuerClassOverride(IssuerClass.SELF)
            .displayIdentifier("safe34-ignored-override.json")
            .build();
        return svc.dispatch(UUID.randomUUID(), artDto, rd,
            new ImportOrigin(ArtifactBelongsTo.DELIVERABLE, IssuerClass.VENDOR),
            "{}".getBytes(), ImportAuthority.NONE, wu);
    }

    /** Arm a: the plan lets the document through; every statement uses the authority's class, VENDOR. */
    @Test
    void anIgnoredOverrideKeepsTheBindingClassWhenThePlanAccepts() throws Exception {
        ImportSummary summary = upload();

        assertEquals(ImportOverrideOutcome.IGNORED, summary.getOverrideOutcome());
        assertEquals(List.of(IGNORED_MESSAGE), summary.getErrorMessages());
        assertEquals(3, summary.getProposalsCreated());
        assertEquals(0, summary.getProposalsAutoAccepted());
        List<VexStatementProposalData> made = created.getAllValues();
        assertEquals(3, made.size());
        for (VexStatementProposalData p : made) {
            assertEquals(IssuerClass.VENDOR, p.getIssuerClass());
            assertNull(p.getDemotionReason());
        }
    }

    /** Arm b: the plan refuses the document; the ignored-override message stays first, nothing is written. */
    @Test
    void anIgnoredOverrideMessageComesBeforeTheBoundRefusal() throws Exception {
        ReflectionTestUtils.setField(svc, "maxProposals", 2L);

        ImportSummary summary = upload();

        assertEquals(ImportOverrideOutcome.IGNORED, summary.getOverrideOutcome());
        assertEquals(List.of(IGNORED_MESSAGE, VexImportService.BOUND_EXCEEDED_MESSAGE), summary.getErrorMessages());
        assertEquals(0, summary.getStatementsTotal());
        assertEquals(0, summary.getProposalsCreated());
        verify(proposals, never()).createProposal(any(), any());
    }
}
