/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceFormat;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VexStatementProposalRepository.StatementTargetCount;

/**
 * Pins the severity-resolution chain contract: parser -> existing FindingAnalysis rows ->
 * canonical vulnerability_records -> null. See ai-plans/vex_imports/10_severity_resolution.md.
 */
class VexImportServiceTest {

    private VexImportService svc;
    private VulnerabilityRecordService recordService;

    @BeforeEach
    void setUp() {
        svc = new VexImportService();
        svc.getOrganizationService = mock(GetOrganizationService.class);
        recordService = mock(VulnerabilityRecordService.class);
        svc.vulnerabilityRecordService = recordService;
        svc.proposalRepository = mock(VexStatementProposalRepository.class);
    }

    @Test
    void parserSeverityWinsAndShortCircuits() {
        VulnerabilitySeverity out = svc.resolveSeverity(
            UUID.randomUUID(), VulnerabilitySeverity.HIGH, "CVE-1", List.of());
        assertEquals(VulnerabilitySeverity.HIGH, out);
        // Short-circuit: vulnerability_records must not be hit when statement carries severity.
        verify(recordService, never()).getByAlias(any(), any());
    }

    @Test
    void fallsBackToExistingFindingAnalysisAtNarrowestScope() {
        // RELEASE row should be preferred over BRANCH row when both carry severity.
        VulnAnalysisData branchRow = mock(VulnAnalysisData.class);
        when(branchRow.getScope()).thenReturn(AnalysisScope.BRANCH);
        when(branchRow.getSeverity()).thenReturn(VulnerabilitySeverity.LOW);
        VulnAnalysisData releaseRow = mock(VulnAnalysisData.class);
        when(releaseRow.getScope()).thenReturn(AnalysisScope.RELEASE);
        when(releaseRow.getSeverity()).thenReturn(VulnerabilitySeverity.CRITICAL);

        VulnerabilitySeverity out = svc.resolveSeverity(
            UUID.randomUUID(), null, "CVE-1", List.of(branchRow, releaseRow));
        assertEquals(VulnerabilitySeverity.CRITICAL, out);
        // No need to consult the canonical record when an analysis row already covers it.
        verify(recordService, never()).getByAlias(any(), any());
    }

    @Test
    void skipsAnalysisRowsWithNullSeverity() {
        // An ORG-scoped row exists but has no severity; a narrower BRANCH row does. Picks the BRANCH.
        VulnAnalysisData orgRow = mock(VulnAnalysisData.class);
        when(orgRow.getScope()).thenReturn(AnalysisScope.ORG);
        when(orgRow.getSeverity()).thenReturn(null);
        VulnAnalysisData branchRow = mock(VulnAnalysisData.class);
        when(branchRow.getScope()).thenReturn(AnalysisScope.BRANCH);
        when(branchRow.getSeverity()).thenReturn(VulnerabilitySeverity.MEDIUM);

        VulnerabilitySeverity out = svc.resolveSeverity(
            UUID.randomUUID(), null, "CVE-1", List.of(orgRow, branchRow));
        assertEquals(VulnerabilitySeverity.MEDIUM, out);
    }

    @Test
    void fallsBackToCanonicalVulnerabilityRecord() {
        UUID org = UUID.randomUUID();
        VulnerabilityRecordData rec = mock(VulnerabilityRecordData.class);
        when(rec.getSeverity()).thenReturn(VulnerabilitySeverity.HIGH);
        when(recordService.getByAlias(org, "CVE-1")).thenReturn(Optional.of(rec));

        VulnerabilitySeverity out = svc.resolveSeverity(org, null, "CVE-1", List.of());
        assertEquals(VulnerabilitySeverity.HIGH, out);
    }

    @Test
    void canonicalRecordSeverityNullPassesThroughAsNull() {
        UUID org = UUID.randomUUID();
        VulnerabilityRecordData rec = mock(VulnerabilityRecordData.class);
        when(rec.getSeverity()).thenReturn(null);
        when(recordService.getByAlias(org, "CVE-1")).thenReturn(Optional.of(rec));

        assertNull(svc.resolveSeverity(org, null, "CVE-1", List.of()));
    }

    @Test
    void chainExhaustionReturnsNull() {
        UUID org = UUID.randomUUID();
        when(recordService.getByAlias(org, "CVE-1")).thenReturn(Optional.empty());
        assertNull(svc.resolveSeverity(org, null, "CVE-1", List.of()));
    }

    // T-343: the plan in front of the statement loop, with the matcher, the proposal service and
    // the repository as doubles.

    private static final UUID TARGET = UUID.randomUUID();

    /** A NOT_AFFECTED statement with a rating that names {@code references} purls. */
    private static CdxVexStatement statementOf(String id, int references) {
        List<String> purls = new ArrayList<>(references);
        for (int i = 0; i < references; i++) purls.add("pkg:npm/t343-" + id + "-" + i + "@1.0.0");
        return new CdxVexStatement(id, List.of(), purls, AnalysisState.NOT_AFFECTED, null, null, null, null,
            List.of(), VulnerabilitySeverity.HIGH, "{\"id\":\"" + id + "\"}");
    }

    /** Wires {@code svc} for a STAGE import of {@code statements}, every reference matched to TARGET. */
    private PlanDoubles planDoubles(CdxVexStatement... statements) throws RelizaException {
        CdxVexParser parser = mock(CdxVexParser.class);
        List<VexParseEntry> entries = new ArrayList<>();
        for (CdxVexStatement st : statements) entries.add(new VexParseEntry(st, List.of()));
        when(parser.parse(any())).thenReturn(new VexParseResult(entries, null, 0, List.of()));
        svc.cdxVexParser = parser;
        PurlScopeMatcher matcher = mock(PurlScopeMatcher.class);
        when(matcher.match(any(), any(), any(), any()))
            .thenReturn(List.of(new MatchCandidate(AnalysisScope.RELEASE, TARGET)));
        svc.matcher = matcher;
        svc.verdictResolver = new ImportVerdictResolver();
        svc.vulnAnalysisService = mock(VulnAnalysisService.class);
        VexStatementProposalService proposals = mock(VexStatementProposalService.class);
        when(proposals.createProposal(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        svc.proposalService = proposals;
        return new PlanDoubles(matcher, proposals, svc.proposalRepository);
    }

    private record PlanDoubles(PurlScopeMatcher matcher, VexStatementProposalService proposals,
                               VexStatementProposalRepository repository) {}

    private static VexImportInput stageInput() {
        VexImportInput input = new VexImportInput();
        input.setOrg(UUID.randomUUID());
        input.setSourceArtifact(UUID.randomUUID());
        input.setContent("{}");
        input.setFormat(SourceFormat.CDX_VEX);
        input.setIssuerClass(IssuerClass.SELF);
        input.setVexScope(AnalysisScope.RELEASE);
        input.setVexImportMode(ImportMode.STAGE);
        return input;
    }

    private static void assertRefused(VexImportResult result) {
        assertTrue(result.isBoundExceeded());
        assertEquals(0, result.getStatementsTotal());
        assertEquals(0, result.getProposalsCreated());
        assertEquals(0, result.getProposalsAutoAccepted());
        assertEquals(0, result.getProposalsAutoRejected());
        assertEquals(0, result.getAttestationsDeferred());
        assertEquals(0, result.getProposalsDemoted());
        assertEquals(0, result.getStatementsErrored());
        assertEquals(0, result.getStatementsUnmatched());
        assertTrue(result.getCreatedProposalUuids().isEmpty());
        assertEquals(List.of(VexImportService.BOUND_EXCEEDED_MESSAGE), result.getErrorMessages());
    }

    /** T-343 arm 1: the plan stops at the first candidate over a limit and reads nothing more. */
    @Test
    void thePlanStopsAtTheFirstCandidateOverALimit() throws Exception {
        PlanDoubles d = planDoubles(statementOf("CVE-T343-1", 1000));
        ReflectionTestUtils.setField(svc, "maxProposals", 10L);

        VexImportResult result = svc.importPipeline(stageInput(), null);

        assertRefused(result);
        verify(d.matcher(), atMost(11)).match(any(), any(), any(), any());
        verify(d.proposals(), never()).createProposal(any(), any());
        verify(d.repository(), never()).countByStatementAndTarget(any(), any(), any());
    }

    /** T-343 arm 2: a read sum that overflows refuses, even with the read limit at Long.MAX_VALUE. */
    @Test
    void aSumThatOverflowsRefuses() throws Exception {
        CdxVexStatement st = statementOf("CVE-T343-2", 3);
        PlanDoubles d = planDoubles(st);
        StatementTargetCount stored = mock(StatementTargetCount.class);
        when(stored.getSourceStatementHash()).thenReturn(Utils.sha256Hex(st.rawJson()));
        when(stored.getScope()).thenReturn(AnalysisScope.RELEASE.name());
        when(stored.getScopeUuid()).thenReturn(TARGET.toString());
        when(stored.getN()).thenReturn(4_000_000_000_000_000_000L);
        when(d.repository().countByStatementAndTarget(any(), any(), any())).thenReturn(List.of(stored));
        ReflectionTestUtils.setField(svc, "maxDedupeReadChars", Long.MAX_VALUE);

        VexImportResult result = svc.importPipeline(stageInput(), null);

        assertRefused(result);
        verify(d.proposals(), never()).createProposal(any(), any());
    }

    /** T-343 arm 3: a document the plan lets through is matched once; the loop does not match again. */
    @Test
    void theWriteLoopDoesNotMatchASecondTime() throws Exception {
        PlanDoubles d = planDoubles(statementOf("CVE-T343-3a", 2), statementOf("CVE-T343-3b", 2));

        VexImportResult result = svc.importPipeline(stageInput(), null);

        assertFalse(result.isBoundExceeded());
        assertEquals(4, result.getProposalsCreated());
        verify(d.matcher(), times(4)).match(any(), any(), any(), any());
        verify(d.proposals(), times(4)).createProposal(any(), any());
    }

    /** T-343 arm 4: a service built without the container has the default limits. */
    @Test
    void theLimitsDefaultWithoutTheContainer() {
        VexImportService plain = new VexImportService();
        assertEquals(5_000L, ReflectionTestUtils.getField(plain, "maxProposals"));
        assertEquals(16_000_000L, ReflectionTestUtils.getField(plain, "maxProposalChars"));
        assertEquals(16_000_000_000L, ReflectionTestUtils.getField(plain, "maxDedupeReadChars"));
    }

    /**
     * Release-bound COMPONENT import where the PURL also appears in another component's
     * release: exactly one proposal, on the uploading release's component.
     */
    @Test
    void releaseBoundComponentImportTargetsOnlyUploadingComponent() throws Exception {
        UUID org = UUID.randomUUID();
        UUID boundRelease = UUID.randomUUID();
        UUID otherRelease = UUID.randomUUID();
        UUID componentA = UUID.randomUUID();
        UUID componentB = UUID.randomUUID();
        String purl = "pkg:npm/foo@1.2.3";

        CdxVexParser parser = mock(CdxVexParser.class);
        CdxVexStatement stmt = new CdxVexStatement("CVE-2026-0001", List.of(), List.of(purl),
            AnalysisState.NOT_AFFECTED, null, null, null, null, List.of(),
            VulnerabilitySeverity.HIGH, "{}");
        when(parser.parse(any())).thenReturn(new VexParseResult(
            List.of(new VexParseEntry(stmt, List.of())), null, 0, List.of()));
        svc.cdxVexParser = parser;

        PurlReleaseResolver purlResolver = mock(PurlReleaseResolver.class);
        when(purlResolver.resolve(org, purl)).thenReturn(Set.of(boundRelease, otherRelease));
        SharedReleaseService srs = mock(SharedReleaseService.class);
        ReleaseData boundRd = mock(ReleaseData.class);
        when(boundRd.getComponent()).thenReturn(componentA);
        ReleaseData otherRd = mock(ReleaseData.class);
        when(otherRd.getComponent()).thenReturn(componentB);
        when(srs.getReleaseDataLight(boundRelease, org)).thenReturn(Optional.of(boundRd));
        when(srs.getReleaseDataLight(otherRelease, org)).thenReturn(Optional.of(otherRd));
        PurlScopeMatcher matcher = new PurlScopeMatcher();
        matcher.purlReleaseResolver = purlResolver;
        matcher.scopeTargetResolver = new ScopeTargetResolver();
        matcher.scopeTargetResolver.sharedReleaseService = srs;
        svc.matcher = matcher;

        svc.vulnAnalysisService = mock(VulnAnalysisService.class);
        svc.verdictResolver = new ImportVerdictResolver();
        VexStatementProposalService proposals = mock(VexStatementProposalService.class);
        ArgumentCaptor<VexStatementProposalData> created =
            ArgumentCaptor.forClass(VexStatementProposalData.class);
        when(proposals.createProposal(created.capture(), any())).thenAnswer(inv -> inv.getArgument(0));
        svc.proposalService = proposals;

        VexImportInput input = new VexImportInput();
        input.setOrg(org);
        input.setSourceArtifact(UUID.randomUUID());
        input.setContent("{}");
        input.setFormat(SourceFormat.CDX_VEX);
        input.setIssuerClass(IssuerClass.VENDOR);
        input.setRestrictToRelease(boundRelease);
        input.setVexScope(AnalysisScope.COMPONENT);
        input.setVexImportMode(ImportMode.STAGE);

        VexImportResult result = svc.importPipeline(input, null);

        assertEquals(1, result.getProposalsCreated());
        assertEquals(1, created.getAllValues().size());
        assertEquals(AnalysisScope.COMPONENT, created.getValue().getScope());
        assertEquals(componentA, created.getValue().getScopeUuid());
    }

    private static <T> T any() { return org.mockito.ArgumentMatchers.any(); }
}
