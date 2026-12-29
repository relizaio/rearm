/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static io.reliza.service.CdxVexParserUnreadableEntryTest.STATE_TEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.reliza.model.AnalysisScope;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.OrganizationData;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatched;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedReason;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * FDAW-244 section 4 T-7: the release VEX import preview ({@code matchRelease}) lists an entry the CycloneDX parser
 * refused as {@code INVALID_STATEMENT} with its reason, counts it in the total, keeps a no-analysis entry
 * {@code NO_ANALYSIS}, and plans the readable entries' rows at their document index. The rig is the one of
 * {@link VexImportPreviewTest}, cut to what these cases read.
 */
class VexImportPreviewUnreadableEntryTest {

    private static final UUID ORG = UUID.randomUUID();
    private static final String P = CdxVexParserUnreadableEntryTest.P;

    private VexImportService svc;
    private ReleaseData rd;
    private final List<ResolvedFinding> lines = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        svc = new VexImportService();
        svc.cdxVexParser = new CdxVexParser();
        OpenVexParser openVexParser = new OpenVexParser(new OpenVexStatementValidator());
        openVexParser.inverseMapper = new OpenVexInverseMapper();
        svc.openVexParser = openVexParser;
        svc.verdictResolver = new ImportVerdictResolver();
        svc.conditionalPredicate = new ConditionalMitigationPredicate();
        FindingAssessmentResolver resolver = mock(FindingAssessmentResolver.class);
        svc.findingAssessmentResolver = resolver;
        VulnAnalysisService vulnAnalysisService = mock(VulnAnalysisService.class);
        svc.vulnAnalysisService = vulnAnalysisService;
        svc.vulnerabilityRecordService = mock(VulnerabilityRecordService.class);
        svc.proposalService = mock(VexStatementProposalService.class);
        svc.artifactService = mock(ArtifactService.class);
        svc.matcher = mock(PurlScopeMatcher.class);
        svc.proposalRepository = mock(VexStatementProposalRepository.class);
        svc.sharedReleaseService = mock(SharedReleaseService.class);
        svc.releaseService = mock(ReleaseService.class);
        svc.getComponentService = mock(GetComponentService.class);
        GetOrganizationService orgs = mock(GetOrganizationService.class);
        svc.getOrganizationService = orgs;
        OrganizationData.Settings settings = new OrganizationData.Settings();
        OrganizationData od = mock(OrganizationData.class);
        when(od.getSettingsWithDefaults()).thenAnswer(inv -> settings);
        when(orgs.getOrganizationData(ORG)).thenReturn(Optional.of(od));

        rd = mock(ReleaseData.class);
        when(rd.getUuid()).thenReturn(UUID.randomUUID());
        when(rd.getOrg()).thenReturn(ORG);
        when(rd.getBranch()).thenReturn(UUID.randomUUID());
        when(rd.getComponent()).thenReturn(UUID.randomUUID());
        when(rd.getIdentifiers()).thenReturn(List.of(new RearmIdentifier(RearmIdentifierType.PURL,
            "pkg:generic/acme/device@3.1.0")));
        when(resolver.resolve(eq(rd), any())).thenAnswer(inv -> List.copyOf(lines));
        when(resolver.candidatesByKey(rd)).thenAnswer(inv -> Map.of());
        when(resolver.sourceCandidates(eq(rd), any())).thenAnswer(inv -> Map.of());
        when(vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(eq(ORG), any(), any(),
            eq(FindingType.VULNERABILITY))).thenReturn(List.of());
    }

    private void finding(String id) {
        VulnerabilityDto f = new VulnerabilityDto(P, id, VulnerabilitySeverity.HIGH, new LinkedHashSet<>(),
            new LinkedHashSet<>(), Set.of(), null, null, null, null, null, null, null, null, null);
        lines.add(new ResolvedFinding(f, null, List.of(), null, null, null));
    }

    private ReleaseVexImportPreview preview(String doc) throws Exception {
        return preview(doc.getBytes(StandardCharsets.UTF_8));
    }

    private ReleaseVexImportPreview preview(byte[] file) throws Exception {
        return svc.preview(rd, file, AnalysisScope.RELEASE, null, DiscoveryMethod.SBOM_ANALYSIS);
    }

    private static Map<Integer, ReleaseVexImportUnmatched> byIndex(ReleaseVexImportPreview p) {
        Map<Integer, ReleaseVexImportUnmatched> out = new HashMap<>();
        p.unmatched().forEach(u -> out.put(u.statementIndex(), u));
        return out;
    }

    @Test
    void anUnknownStateEntryIsAnInvalidStatementWithItsReasonAndTheOthersPlanTheirRows() throws Exception {
        finding("CVE-0");
        finding("CVE-2");
        ReleaseVexImportPreview p = preview(CdxVexParserUnreadableEntryTest.doc(
            CdxVexParserUnreadableEntryTest.valid("CVE-0"), CdxVexParserUnreadableEntryTest.unknownState("CVE-1"),
            CdxVexParserUnreadableEntryTest.valid("CVE-2")));
        assertEquals(3, p.statementsTotal());
        assertEquals(1, p.unmatched().size(), "unmatched " + p.unmatched());
        ReleaseVexImportUnmatched u = p.unmatched().get(0);
        assertEquals(1, u.statementIndex());
        assertEquals("CVE-1", u.findingId());
        assertEquals(ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, u.reason());
        assertEquals(STATE_TEXT, u.message());
        assertEquals(List.of(), u.references());
        assertEquals(List.of(0, 2), p.rows().stream().map(ReleaseVexImportRow::statementIndex).sorted().toList());
        assertEquals(List.of("CVE-0", "CVE-2"), p.rows().stream().map(ReleaseVexImportRow::findingId).sorted().toList());
    }

    @Test
    void aMixedDocumentShowsEachUnmatchedRowAtItsDocumentIndex() throws Exception {
        finding("CVE-2");
        ReleaseVexImportPreview p = preview(CdxVexParserUnreadableEntryTest.doc(
            CdxVexParserUnreadableEntryTest.unknownState("CVE-0"), CdxVexParserUnreadableEntryTest.entry("CVE-1", null),
            CdxVexParserUnreadableEntryTest.valid("CVE-2")));
        assertEquals(3, p.statementsTotal());
        Map<Integer, ReleaseVexImportUnmatched> u = byIndex(p);
        assertEquals(ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, u.get(0).reason());
        assertEquals(STATE_TEXT, u.get(0).message());
        assertEquals(ReleaseVexImportUnmatchedReason.NO_ANALYSIS, u.get(1).reason());
        assertNull(u.get(1).message());
        assertEquals(List.of(2), p.rows().stream().map(ReleaseVexImportRow::statementIndex).toList());
    }

    /** T-13 (round 5, tester T-1): the file's bytes start with the UTF-8 byte order mark EF BB BF. */
    @Test
    void aByteOrderMarkInFrontStillShowsTheUnknownStateEntryAndPlansTheOthers() throws Exception {
        finding("CVE-0");
        finding("CVE-2");
        byte[] body = CdxVexParserUnreadableEntryTest.doc(
            CdxVexParserUnreadableEntryTest.valid("CVE-0"), CdxVexParserUnreadableEntryTest.unknownState("CVE-1"),
            CdxVexParserUnreadableEntryTest.valid("CVE-2")).getBytes(StandardCharsets.UTF_8);
        byte[] file = new byte[body.length + 3];
        file[0] = (byte) 0xEF;
        file[1] = (byte) 0xBB;
        file[2] = (byte) 0xBF;
        System.arraycopy(body, 0, file, 3, body.length);
        ReleaseVexImportPreview p = preview(file);
        assertEquals(3, p.statementsTotal());
        assertEquals(1, p.unmatched().size(), "unmatched " + p.unmatched());
        ReleaseVexImportUnmatched u = p.unmatched().get(0);
        assertEquals(1, u.statementIndex());
        assertEquals("CVE-1", u.findingId());
        assertEquals(ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, u.reason());
        assertEquals(STATE_TEXT, u.message());
        assertEquals(List.of(0, 2), p.rows().stream().map(ReleaseVexImportRow::statementIndex).sorted().toList());
        assertEquals(List.of("CVE-0", "CVE-2"), p.rows().stream().map(ReleaseVexImportRow::findingId).sorted().toList());
    }
}
