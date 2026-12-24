/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.reliza.model.AssessmentCompleteness;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentFields;
import io.reliza.model.AssessmentGap;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.OrganizationData;
import io.reliza.model.PatchDisposition;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.SourceFormat;
import io.reliza.model.TrustAction;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasType;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportChange;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportMethodSource;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRefReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportSeveritySource;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatched;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedRef;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.service.FindingAssessmentResolver.Candidates;

/**
 * FDAW-211 / FDAW-175 r4 section 4 T-2, with FDAW-211 r3's (d) additions: the release VEX import's preview, with the
 * release's findings from a stubbed {@link FindingAssessmentResolver} and the stored records from a stubbed
 * {@link VulnAnalysisService}. The preview writes nothing.
 */
class VexImportPreviewTest {

    private static final UUID ORG = UUID.randomUUID();
    private static final UUID RELEASE = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID COMPONENT = UUID.randomUUID();
    private static final String SID = "pkg:generic/acme/device@3.1.0";
    private static final String P = "pkg:npm/widget@1.2.3";
    private static final String Q = "pkg:npm/other@2.0.0";

    private VexImportService svc;
    private FindingAssessmentResolver resolver;
    private VulnAnalysisService vulnAnalysisService;
    private VulnerabilityRecordService recordService;
    private VexStatementProposalService proposalService;
    private ArtifactService artifactService;
    private PurlScopeMatcher matcher;
    private VexStatementProposalRepository proposalRepository;
    private SharedReleaseService sharedReleaseService;
    private OrganizationData.Settings settings;
    private ReleaseData rd;

    private final List<ResolvedFinding> lines = new ArrayList<>();
    private final Map<String, Candidates> self = new HashMap<>();
    private final Map<UUID, Map<String, Candidates>> bySource = new HashMap<>();
    private final Map<String, List<VulnAnalysisData>> stored = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        svc = new VexImportService();
        svc.cdxVexParser = new CdxVexParser();
        OpenVexParser openVexParser = new OpenVexParser(new OpenVexStatementValidator());
        openVexParser.inverseMapper = new OpenVexInverseMapper();
        svc.openVexParser = openVexParser;
        svc.verdictResolver = new ImportVerdictResolver();
        svc.conditionalPredicate = new ConditionalMitigationPredicate();
        resolver = mock(FindingAssessmentResolver.class);
        svc.findingAssessmentResolver = resolver;
        vulnAnalysisService = mock(VulnAnalysisService.class);
        svc.vulnAnalysisService = vulnAnalysisService;
        recordService = mock(VulnerabilityRecordService.class);
        svc.vulnerabilityRecordService = recordService;
        proposalService = mock(VexStatementProposalService.class);
        svc.proposalService = proposalService;
        artifactService = mock(ArtifactService.class);
        svc.artifactService = artifactService;
        matcher = mock(PurlScopeMatcher.class);
        svc.matcher = matcher;
        proposalRepository = mock(VexStatementProposalRepository.class);
        svc.proposalRepository = proposalRepository;
        sharedReleaseService = mock(SharedReleaseService.class);
        svc.sharedReleaseService = sharedReleaseService;
        svc.releaseService = mock(ReleaseService.class);
        svc.getComponentService = mock(GetComponentService.class);
        GetOrganizationService orgs = mock(GetOrganizationService.class);
        svc.getOrganizationService = orgs;
        settings = new OrganizationData.Settings();
        OrganizationData od = mock(OrganizationData.class);
        when(od.getSettingsWithDefaults()).thenAnswer(inv -> settings);
        when(orgs.getOrganizationData(ORG)).thenReturn(Optional.of(od));

        rd = release(RELEASE, SID);
        when(resolver.resolve(eq(rd), any())).thenAnswer(inv -> List.copyOf(lines));
        when(resolver.candidatesByKey(rd)).thenAnswer(inv -> Map.copyOf(self));
        when(resolver.sourceCandidates(eq(rd), any())).thenAnswer(inv -> Map.copyOf(bySource));
        when(vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(eq(ORG), any(), any(),
                eq(FindingType.VULNERABILITY)))
            .thenAnswer(inv -> stored.getOrDefault(inv.getArgument(1) + "|" + inv.getArgument(2), List.of()));
    }

    private static ReleaseData release(UUID uuid, String sid) {
        ReleaseData r = mock(ReleaseData.class);
        when(r.getUuid()).thenReturn(uuid);
        when(r.getOrg()).thenReturn(ORG);
        when(r.getBranch()).thenReturn(BRANCH);
        when(r.getComponent()).thenReturn(COMPONENT);
        when(r.getIdentifiers()).thenReturn(List.of(new RearmIdentifier(RearmIdentifierType.PURL, sid)));
        return r;
    }

    // ---- findings and records ------------------------------------------------------------------

    private static VulnerabilityDto finding(String purl, String id, VulnerabilitySeverity severity, Boolean kev,
            String... aliases) {
        Set<VulnerabilityAliasDto> as = new LinkedHashSet<>();
        for (String a : aliases) as.add(new VulnerabilityAliasDto(VulnerabilityAliasType.CVE, a));
        return new VulnerabilityDto(purl, id, severity, as, new LinkedHashSet<>(), Set.of(), null, null, null, null,
            null, null, null, null, kev);
    }

    private VulnerabilityDto line(String purl, String id) {
        return line(finding(purl, id, VulnerabilitySeverity.HIGH, null), null, List.of());
    }

    private VulnerabilityDto line(VulnerabilityDto f, VulnAnalysisData record, List<FindingSourceDto> sources) {
        VulnAnalysisData.AnalysisHistory entry = record == null ? null
            : record.getAnalysisHistory().get(record.getAnalysisHistory().size() - 1);
        lines.add(new ResolvedFinding(f, null, sources, record, entry, record == null ? null : record.getAnalysisState()));
        return f;
    }

    /** A stored record at the scope given, of the finding's key, with its own fields filled by {@code fill}. */
    private VulnAnalysisData record(AnalysisScope scope, UUID scopeUuid, String purl, String id, AnalysisState state,
            AnalysisJustification justification, String details, VulnerabilitySeverity severity,
            AssessmentFields assessment) {
        VulnAnalysisData v = VulnAnalysisData.createVulnAnalysisData(ORG, Utils.minimizePurl(purl), purl,
            LocationType.PURL, id, null, FindingType.VULNERABILITY, scope, scopeUuid, null, null, null, state,
            justification, details, List.of(), null, null, assessment, WhoUpdated.getTestWhoUpdated());
        v.getAnalysisHistory().get(0).setSeverity(severity);
        v.setSeverity(severity);
        stored.computeIfAbsent(Utils.minimizePurl(purl) + "|" + id, k -> new ArrayList<>()).add(v);
        return v;
    }

    private VulnAnalysisData record(AnalysisScope scope, UUID scopeUuid, String purl, String id, AnalysisState state) {
        return record(scope, scopeUuid, purl, id, state, null, null, VulnerabilitySeverity.HIGH, AssessmentFields.NONE);
    }

    private void own(String purl, String id, VulnAnalysisData narrow, VulnAnalysisData org) {
        self.put(ReleaseService.computeAnalysisKey(purl, id), new Candidates(narrow, org));
    }

    // ---- documents -----------------------------------------------------------------------------

    static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static String prop(String name, String value) {
        return "{\"name\":\"" + name + "\",\"value\":\"" + value + "\"}";
    }

    /** One CycloneDX entry: id, analysis JSON, rating or null, extra members (each ending with a comma), refs. */
    private static String cdx(String id, String analysis, String rating, String extra, String... refs) {
        String affects = List.of(refs).stream().map(r -> "{\"ref\":\"" + r + "\"}").collect(Collectors.joining(","));
        return "{\"id\":\"" + id + "\"," + (rating == null ? "" : "\"ratings\":[{\"severity\":\"" + rating + "\"}],")
            + extra + "\"analysis\":" + analysis + ",\"affects\":[" + affects + "]}";
    }

    private static String cdxDoc(String metadata, String... entries) {
        return "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1"
            + (metadata == null ? "" : ",\"metadata\":" + metadata)
            + ",\"vulnerabilities\":[" + String.join(",", entries) + "]}";
    }

    private static final String NA = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}";
    private static final String EX = "{\"state\":\"exploitable\"}";

    private static String openVex(String... statements) {
        return "{\"@context\":\"https://openvex.dev/ns/v0.2.0\",\"@id\":\"https://example.com/vex\",\"author\":\"a\","
            + "\"timestamp\":\"2026-10-01T00:00:00Z\",\"version\":1,\"statements\":[" + String.join(",", statements)
            + "]}";
    }

    private static String ovStatement(String id, String product, String status, String timestamp, String extra) {
        return "{\"vulnerability\":{\"name\":\"" + id + "\"}," + (timestamp == null ? "" : "\"timestamp\":\""
            + timestamp + "\",") + "\"products\":[{\"@id\":\"" + product + "\"}],\"status\":\"" + status + "\""
            + extra + "}";
    }

    private ReleaseVexImportPreview preview(String doc) throws RelizaException {
        return preview(doc, AnalysisScope.RELEASE, null, DiscoveryMethod.SBOM_ANALYSIS);
    }

    private ReleaseVexImportPreview preview(String doc, AnalysisScope scope, IssuerClass issuer, DiscoveryMethod method)
            throws RelizaException {
        return svc.preview(rd, doc.getBytes(StandardCharsets.UTF_8), scope, issuer, method);
    }

    private static ReleaseVexImportRow row(ReleaseVexImportPreview p, String id) {
        List<ReleaseVexImportRow> out = p.rows().stream().filter(r -> id.equals(r.findingId())).toList();
        assertEquals(1, out.size(), "rows of " + id + ": " + p.rows());
        return out.get(0);
    }

    private static List<ReleaseVexImportRefReason> reasons(ReleaseVexImportUnmatched u) {
        return u.references().stream().map(ReleaseVexImportUnmatchedRef::reason).toList();
    }

    // ---- (a) and (b): matching -----------------------------------------------------------------

    @Test
    void aStatementMatchesByIdByFindingAliasAndByStatementAlias() throws Exception {
        line(P, "CVE-2026-1");
        line(finding(P, "GHSA-aaaa-bbbb-cccc", VulnerabilitySeverity.HIGH, null, "CVE-2026-2"), null, List.of());
        line(P, "CVE-2026-3");
        line(Q, "CVE-2026-4");
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P), cdx("CVE-2026-2", NA, "high", "", P),
            cdx("OSV-3", NA, "high", "\"references\":[{\"id\":\"CVE-2026-3\",\"source\":{\"name\":\"NVD\"}}],", P));
        ReleaseVexImportPreview p = preview(doc);
        assertEquals(3, p.rows().size(), "rows " + p.rows());
        assertEquals("CVE-2026-2", row(p, "GHSA-aaaa-bbbb-cccc").statementFindingId());
        assertEquals("OSV-3", row(p, "CVE-2026-3").statementFindingId());
        for (ReleaseVexImportRow r : p.rows()) {
            assertEquals(ReleaseService.computeAnalysisKey(r.findingPurl(), r.findingId()), r.findingKey());
        }
        // An OpenVEX vulnerability.aliases entry that is the finding id.
        String ov = openVex("{\"vulnerability\":{\"name\":\"OSV-4\",\"aliases\":[\"CVE-2026-4\"]},\"products\":[{\"@id\":\""
            + Q + "\"}],\"status\":\"fixed\"}");
        assertEquals("OSV-4", row(preview(ov), "CVE-2026-4").statementFindingId());
    }

    @Test
    void thePurlIdentityMatchesQualifiersButNotAnotherVersion() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P + "?type=jar"),
            cdx("CVE-2026-2", NA, "high", "", "pkg:npm/widget@1.2.4"));
        ReleaseVexImportPreview p = preview(doc);
        assertEquals(List.of("CVE-2026-1"), p.rows().stream().map(ReleaseVexImportRow::findingId).toList());
        assertEquals(List.of(ReleaseVexImportRefReason.NO_MATCHING_FINDING), reasons(p.unmatched().get(0)));
        assertFalse(p.unmatched().get(0).references().get(0).packageHasOtherFindings());
    }

    // ---- (c): unmatched statements -------------------------------------------------------------

    @Test
    void anInvalidOpenVexStatementIsUnmatchedWithTheValidatorsMessage() throws Exception {
        line(P, "CVE-2026-1");
        ReleaseVexImportPreview p = preview(openVex(ovStatement("CVE-2026-1", P, "affected", null, "")));
        assertEquals(1, p.unmatched().size());
        assertEquals(ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, p.unmatched().get(0).reason());
        assertEquals("affected requires action_statement", p.unmatched().get(0).message());
    }

    @Test
    void eachReferenceOutcomeIsListed() throws Exception {
        line(P, "CVE-2026-1");
        UUID source = UUID.randomUUID();
        ReleaseData sourceRd = release(source, "pkg:generic/acme/sensor@5.0.0");
        when(sharedReleaseService.getReleaseData(source, ORG)).thenReturn(Optional.of(sourceRd));
        line(finding(Q, "CVE-2026-9", VulnerabilitySeverity.HIGH, null), null,
            List.of(new FindingSourceDto(null, source, null)));
        String metadata = "{\"component\":{\"type\":\"application\",\"name\":\"device\",\"bom-ref\":\"" + SID + "\"}}";
        String doc = cdxDoc(metadata,
            "{\"id\":\"CVE-2026-0\",\"affects\":[{\"ref\":\"" + P + "\"}]}",
            cdx("CVE-2026-1", NA, "high", "", "cpe:2.3:a:acme:widget:1.2.3:*:*:*:*:*:*:*"),
            cdx("CVE-2026-1", NA, "high", "", "pkg:npm/minimist"),
            cdx("CVE-2026-2", NA, "high", "", P),
            cdx("CVE-2026-1", NA, "high", "", "pkg:npm/unknown@1.0.0"),
            cdx("CVE-2026-1", NA, "high", "", "urn:cdx:3e671687-395b-41f5-a30f-a58921a69b79/1#" + P),
            cdx("CVE-2026-1", NA, "high", "", SID),
            cdx("CVE-2026-1", NA, "high", "", "pkg:generic/acme/device@3.0.0"),
            cdx("CVE-2026-1", NA, "high", "", "pkg:generic/acme/sensor@5.0.0"),
            cdx("CVE-2026-1", NA, "high", ""),
            cdx("CVE-2026-1", NA, "high", "", P, "urn:cdx:3e671687-395b-41f5-a30f-a58921a69b79/1#" + P));
        ReleaseVexImportPreview p = preview(doc);
        Map<Integer, ReleaseVexImportUnmatched> byIndex = new HashMap<>();
        p.unmatched().forEach(u -> byIndex.put(u.statementIndex(), u));
        assertEquals(ReleaseVexImportUnmatchedReason.NO_ANALYSIS, byIndex.get(0).reason());
        assertEquals(List.of(ReleaseVexImportRefReason.NO_PRODUCT_PURL), reasons(byIndex.get(1)));
        assertEquals(List.of(ReleaseVexImportRefReason.PRODUCT_WITHOUT_VERSION), reasons(byIndex.get(2)));
        assertEquals(List.of(ReleaseVexImportRefReason.NO_MATCHING_FINDING), reasons(byIndex.get(3)));
        assertTrue(byIndex.get(3).references().get(0).packageHasOtherFindings());
        assertEquals(List.of(ReleaseVexImportRefReason.NO_MATCHING_FINDING), reasons(byIndex.get(4)));
        assertFalse(byIndex.get(4).references().get(0).packageHasOtherFindings());
        assertEquals(List.of(ReleaseVexImportRefReason.BOM_LINK), reasons(byIndex.get(5)));
        assertEquals(List.of(ReleaseVexImportRefReason.RELEASE_ITSELF), reasons(byIndex.get(6)), "root bom-ref, a purl");
        assertEquals(List.of(ReleaseVexImportRefReason.OTHER_RELEASE), reasons(byIndex.get(7)));
        assertEquals(List.of(ReleaseVexImportRefReason.OTHER_RELEASE), reasons(byIndex.get(8)), "a source release");
        assertEquals(List.of(ReleaseVexImportRefReason.NO_REFERENCE), reasons(byIndex.get(9)));
        for (int i = 1; i <= 9; i++) {
            assertEquals(ReleaseVexImportUnmatchedReason.NO_REFERENCE_MATCHED, byIndex.get(i).reason(), "" + i);
        }
        assertNull(byIndex.get(10), "the purl ref gave a row, the BOM-Link ref is not listed");
        assertEquals(List.of(10), p.rows().stream().map(ReleaseVexImportRow::statementIndex).toList());
        // The release's own sid purl, not as the document root.
        ReleaseVexImportPreview own = preview(cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", SID)));
        assertEquals(List.of(ReleaseVexImportRefReason.RELEASE_ITSELF), reasons(own.unmatched().get(0)));
    }

    @Test
    void theDocumentRootIsTheReleaseItself() throws Exception {
        line(P, "CVE-2026-1");
        String metadata = "{\"component\":{\"type\":\"application\",\"name\":\"device\",\"bom-ref\":\"root-1\"}}";
        ReleaseVexImportPreview p = preview(cdxDoc(metadata, cdx("CVE-2026-1", NA, "high", "", "root-1")));
        assertEquals(List.of(ReleaseVexImportRefReason.RELEASE_ITSELF), reasons(p.unmatched().get(0)));
    }

    // ---- (d): verdicts -------------------------------------------------------------------------

    @Test
    void verdictsFollowTheIssuerAndTheSeverityChain() throws Exception {
        line(P, "CVE-2026-1");
        line(finding(P, "CVE-2026-2", null, null), null, List.of());
        line(P, "CVE-2026-3");
        line(finding(P, "CVE-2026-4", VulnerabilitySeverity.UNASSIGNED, null), null, List.of());
        VulnerabilityRecordData rec = mock(VulnerabilityRecordData.class);
        when(rec.getSeverity()).thenReturn(VulnerabilitySeverity.LOW);
        when(recordService.getByAlias(ORG, "CVE-2026-4")).thenReturn(Optional.of(rec));
        line(P, "CVE-2026-5");
        line(P, "CVE-2026-6");
        record(AnalysisScope.ORG, ORG, P, "CVE-2026-5", AnalysisState.EXPLOITABLE);
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P), cdx("CVE-2026-2", NA, null, "", P),
            cdx("CVE-2026-3", NA, null, "", P), cdx("CVE-2026-4", NA, null, "", P),
            cdx("CVE-2026-5", NA, "high", "", P),
            cdx("CVE-2026-6", "{\"state\":\"not_affected\",\"justification\":\"protected_at_perimeter\"}", "low", "", P));
        ReleaseVexImportPreview p = preview(doc);
        ReleaseVexImportRow r1 = row(p, "CVE-2026-1");
        assertEquals(TrustAction.AUTO_ACCEPT, r1.verdict());
        assertNull(r1.demotionReason());
        assertEquals(ReleaseVexImportSeveritySource.STATEMENT, r1.severityFrom());
        ReleaseVexImportRow r2 = row(p, "CVE-2026-2");
        assertEquals(TrustAction.STAGE, r2.verdict());
        assertEquals(ImportDemotionReason.SEVERITY_MISSING.name(), r2.demotionReason());
        assertEquals(ReleaseVexImportSeveritySource.NONE, r2.severityFrom());
        ReleaseVexImportRow r3 = row(p, "CVE-2026-3");
        assertEquals(VulnerabilitySeverity.HIGH, r3.severity());
        assertEquals(ReleaseVexImportSeveritySource.FINDING, r3.severityFrom());
        assertEquals(TrustAction.AUTO_ACCEPT, r3.verdict());
        ReleaseVexImportRow r4 = row(p, "CVE-2026-4");
        assertEquals(VulnerabilitySeverity.LOW, r4.severity());
        assertEquals(ReleaseVexImportSeveritySource.RECORD, r4.severityFrom());
        ReleaseVexImportRow r5 = row(p, "CVE-2026-5");
        assertEquals(TrustAction.STAGE, r5.verdict());
        assertEquals(ImportDemotionReason.BROADER_SCOPE_CONFLICT.name(), r5.demotionReason());
        assertTrue(row(p, "CVE-2026-6").needsAttestation());
        assertFalse(r1.needsAttestation());
        assertEquals(ReleaseVexImportSeveritySource.STATEMENT, row(p, "CVE-2026-6").severityFrom());

        ReleaseVexImportPreview third = preview(doc, AnalysisScope.RELEASE, IssuerClass.THIRD_PARTY, null);
        assertEquals(TrustAction.STAGE, row(third, "CVE-2026-1").verdict());
        assertNull(row(third, "CVE-2026-1").demotionReason());
        for (ReleaseVexImportPreview any : List.of(p, third)) {
            for (ReleaseVexImportRow r : any.rows()) {
                assertNotEquals(TrustAction.REJECT, r.verdict());
                assertFalse(String.valueOf(r.demotionReason()).contains(ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE.name()));
            }
        }
    }

    @Test
    void theChainStopsAtTheFirstDemotionAndAVendorNotAffectedStagesWithoutOne() throws Exception {
        line(finding(P, "CVE-2026-1", null, null), null, List.of());
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.EXPLOITABLE, null, null, null,
            AssessmentFields.NONE);
        line(P, "CVE-2026-2");
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, null, "", P), cdx("CVE-2026-2", NA, "high", "", P));
        ReleaseVexImportPreview p = preview(doc);
        assertEquals(TrustAction.STAGE, row(p, "CVE-2026-1").verdict());
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), row(p, "CVE-2026-1").demotionReason());
        ReleaseVexImportPreview vendor = preview(doc, AnalysisScope.RELEASE, IssuerClass.VENDOR, null);
        assertEquals(TrustAction.STAGE, row(vendor, "CVE-2026-2").verdict());
        assertNull(row(vendor, "CVE-2026-2").demotionReason());
    }

    @Test
    void sameScopeAndSeverityChangeDemotions() throws Exception {
        line(P, "CVE-2026-1");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.NOT_AFFECTED);
        line(P, "CVE-2026-2");
        record(AnalysisScope.BRANCH, BRANCH, P, "CVE-2026-2", AnalysisState.NOT_AFFECTED);
        line(P, "CVE-2026-3");
        line(P, "CVE-2026-4");
        String doc = cdxDoc(null, cdx("CVE-2026-1", EX, "high", "", P), cdx("CVE-2026-2", EX, "high", "", P));
        ReleaseVexImportPreview p = preview(doc);
        assertEquals(TrustAction.STAGE, row(p, "CVE-2026-1").verdict());
        assertEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), row(p, "CVE-2026-1").demotionReason());
        assertNotEquals(ImportDemotionReason.SAME_SCOPE_CONFLICT.name(), row(p, "CVE-2026-2").demotionReason(),
            "a BRANCH record is not at the import's scope");

        String vendorDoc = cdxDoc(null, cdx("CVE-2026-3", EX, "low", "", P), cdx("CVE-2026-4", EX, "high", "", P));
        ReleaseVexImportPreview v = preview(vendorDoc, AnalysisScope.RELEASE, IssuerClass.VENDOR, null);
        assertEquals(TrustAction.STAGE, row(v, "CVE-2026-3").verdict());
        assertEquals(ImportDemotionReason.SEVERITY_CHANGE.name(), row(v, "CVE-2026-3").demotionReason());
        assertEquals(TrustAction.AUTO_ACCEPT, row(v, "CVE-2026-4").verdict(), "equal to the finding's own severity");
        assertNull(row(v, "CVE-2026-4").demotionReason());
    }

    /**
     * FDAW-227 T-25 (3.8 6b, round 6 F-8): a stored ORG record EXPLOITABLE with NOT_ACCEPTABLE and two in_triage
     * statements of its key: the winner stages with PERSON_DECISION_REQUIRED, and the winner and the superseded row
     * share the one walk of their matchRelease.
     */
    @Test
    void theWinnerAndTheSupersededRowShareOneUncontrolledRiskWalk() throws Exception {
        line(P, "CVE-2026-1");
        VulnAnalysisData org = record(AnalysisScope.ORG, ORG, P, "CVE-2026-1", AnalysisState.EXPLOITABLE);
        org.setResidualRiskAcceptability(ResidualRiskAcceptability.NOT_ACCEPTABLE);
        own(P, "CVE-2026-1", null, org);
        when(resolver.wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        String it = "{\"state\":\"in_triage\"}";
        String doc = cdxDoc(null, cdx("CVE-2026-1", it, "high", "", P), cdx("CVE-2026-1", it, "high", "\"detail\":\"x\",", P));
        ReleaseVexImportPreview p = preview(doc, AnalysisScope.RELEASE, IssuerClass.SELF, null);
        List<ReleaseVexImportRow> rows = p.rows().stream().filter(r -> "CVE-2026-1".equals(r.findingId())).toList();
        ReleaseVexImportRow winner = rows.stream().filter(r -> r.supersededBy() == null).findFirst().orElseThrow();
        assertEquals(TrustAction.STAGE, winner.verdict());
        assertEquals(ImportDemotionReason.PERSON_DECISION_REQUIRED.name(), winner.demotionReason());
        verify(resolver, times(1)).wouldHideUncontrolledRisk(any(), any(), any(), any(), any(), any(), any());
    }

    // ---- (e): gaps -----------------------------------------------------------------------------

    @Test
    void gapsAreThoseOfTheEntryTheRowWouldWrite() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        line(finding(P, "CVE-2026-3", VulnerabilitySeverity.HIGH, true), null, List.of());
        line(finding(P, "CVE-2026-4", VulnerabilitySeverity.HIGH, true), null, List.of());
        line(P, "CVE-2026-5");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-5", AnalysisState.IN_TRIAGE, null, null,
            VulnerabilitySeverity.HIGH, new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, RiskLevel.LOW,
                List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation"))));
        String suffix = ReleaseService.assessmentDetailSuffix(DiscoveryMethod.SUPPLIER_NOTIFICATION, null, null);
        String doc = cdxDoc(null, cdx("CVE-2026-1", "{\"state\":\"exploitable\",\"detail\":\"Reachable\"}", "high", "", P),
            cdx("CVE-2026-2", "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":\"x\"}",
                "high", "", P),
            cdx("CVE-2026-3", "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\"}", "high", "", P),
            cdx("CVE-2026-4", "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":"
                + json(suffix) + "}", "high",
                "\"properties\":[" + prop(ReleaseService.ASSESSMENT_DISCOVERY_METHOD, "SUPPLIER_NOTIFICATION") + "],", P),
            cdx("CVE-2026-5", "{\"state\":\"exploitable\",\"detail\":\"Reachable\",\"response\":[\"update\"]}", "high",
                "", P));
        ReleaseVexImportPreview p = preview(doc);
        List<AssessmentGap> g1 = row(p, "CVE-2026-1").gaps();
        assertTrue(g1.containsAll(List.of(AssessmentGap.RISK_LEVEL, AssessmentGap.CONTROLS,
            AssessmentGap.RESIDUAL_RISK_ACCEPTABILITY, AssessmentGap.RESIDUAL_RISK_RATIONALE, AssessmentGap.RESPONSE)),
            "gaps " + g1);
        assertFalse(g1.contains(AssessmentGap.DISCOVERY_METHOD));
        assertEquals(List.of(), row(p, "CVE-2026-2").gaps());
        assertTrue(row(p, "CVE-2026-3").gaps().contains(AssessmentGap.EXPLANATION), "KEV without details");
        assertTrue(row(p, "CVE-2026-4").gaps().contains(AssessmentGap.EXPLANATION), "KEV, details only the suffix");
        assertTrue(row(p, "CVE-2026-4").detailsSuffixRemoved());
        List<AssessmentGap> g5 = row(p, "CVE-2026-5").gaps();
        assertEquals(ReleaseVexImportChange.CHANGES, row(p, "CVE-2026-5").change());
        assertFalse(g5.contains(AssessmentGap.RISK_LEVEL), "kept from the record: " + g5);
        assertFalse(g5.contains(AssessmentGap.CONTROLS), "kept from the record: " + g5);

        ReleaseVexImportPreview noMethod = preview(doc, AnalysisScope.RELEASE, null, null);
        assertTrue(row(noMethod, "CVE-2026-2").gaps().contains(AssessmentGap.DISCOVERY_METHOD));
    }

    /**
     * FDAW-223 T-9: an exploitable statement onto a record concluded Acceptable without an update plan previews the
     * UPDATE_PLAN gap (the import never sends a plan, so the record's conclusion is kept without one); with a plan
     * stored the row has no gap.
     */
    @Test
    void anExploitableStatementOntoAnAcceptableRecordWithoutAPlanListsTheUpdatePlanGap() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        List<RiskControl> segmentation = List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation"));
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.EXPLOITABLE, null, "Reachable",
            VulnerabilitySeverity.HIGH, new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, RiskLevel.LOW,
                segmentation, ResidualRiskAcceptability.ACCEPTABLE, "Reachable only from the service port.", null));
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-2", AnalysisState.EXPLOITABLE, null, "Reachable",
            VulnerabilitySeverity.HIGH, new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, RiskLevel.LOW,
                segmentation, ResidualRiskAcceptability.ACCEPTABLE, "Reachable only from the service port.", null,
                PatchDisposition.REGULAR_CYCLE));
        String ex = "{\"state\":\"exploitable\",\"detail\":\"Reachable\",\"response\":[\"update\"]}";
        ReleaseVexImportPreview p = preview(cdxDoc(null, cdx("CVE-2026-1", ex, "high", "", P),
            cdx("CVE-2026-2", ex, "high", "", P)));
        assertEquals(List.of(AssessmentGap.UPDATE_PLAN), row(p, "CVE-2026-1").gaps());
        assertEquals(List.of(), row(p, "CVE-2026-2").gaps());
    }

    // ---- FDAW-220 T-17: the re-confirm gap over the stored history -----------------------------

    private static final AssessmentFields CONCLUDED = new AssessmentFields(null, null, null,
        ResidualRiskAcceptability.ACCEPTABLE, "Reachable only from the service port, which the device closes.", null);

    /** The stamp keys removed from the record and from every entry, as a record stored before FDAW-220 reads. */
    private static void unstamped(VulnAnalysisData v) {
        v.setConcludedBy(null);
        v.setConcludedAt(null);
        for (VulnAnalysisData.AnalysisHistory e : v.getAnalysisHistory()) {
            e.setConcludedBy(null);
            e.setConcludedAt(null);
        }
    }

    @Test
    void anImportThatMakesACarriedConclusionExploitableAgainShowsTheReconfirmGap() throws Exception {
        // (a) NOT_AFFECTED carrying an ACCEPTABLE conclusion (stamped), then an exploitable statement; (f) with a
        // superseded statement for the same finding before it
        line(P, "CVE-2026-1");
        VulnAnalysisData na = record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE, null, VulnerabilitySeverity.HIGH, CONCLUDED);
        assertNotNull(na.getConcludedAt());
        String stamp = na.getConcludedAt();
        // (b) EXPLOITABLE with ACCEPTABLE, stamped while exploitable: staying exploitable
        line(P, "CVE-2026-2");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-2", AnalysisState.EXPLOITABLE, null, "r",
            VulnerabilitySeverity.HIGH, CONCLUDED);
        // (c) no record at the target: a create
        line(P, "CVE-2026-3");
        // (d) legacy: (a) with no stamp anywhere, derived on read
        line(P, "CVE-2026-4");
        VulnAnalysisData legacy = record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-4", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE, null, VulnerabilitySeverity.HIGH, CONCLUDED);
        unstamped(legacy);

        String doc = cdxDoc(null, cdx("CVE-2026-1", EX, "high", "", P), cdx("CVE-2026-1", EX, "high", "", P),
            cdx("CVE-2026-2", EX, "high", "", P), cdx("CVE-2026-3", EX, "high", "", P),
            cdx("CVE-2026-4", EX, "high", "", P));
        ReleaseVexImportPreview p = preview(doc);

        List<ReleaseVexImportRow> a = p.rows().stream().filter(r -> "CVE-2026-1".equals(r.findingId())).toList();
        assertEquals(2, a.size());
        ReleaseVexImportRow winner = a.get(1);
        assertNull(winner.supersededBy());
        assertTrue(winner.gaps().containsAll(List.of(AssessmentGap.RISK_LEVEL, AssessmentGap.CONTROLS,
            AssessmentGap.CONCLUSION_NOT_RECONFIRMED)), "gaps " + winner.gaps());
        assertEquals(AssessmentGap.CONCLUSION_NOT_RECONFIRMED, winner.gaps().get(winner.gaps().size() - 1));
        assertEquals(Integer.valueOf(1), a.get(0).supersededBy());
        assertEquals(List.of(), a.get(0).gaps(), "(f) a superseded row has no gaps");
        // the stored record is unchanged
        assertEquals(1, na.getAnalysisHistory().size());
        assertEquals(stamp, na.getConcludedAt());
        assertEquals(stamp, na.getAnalysisHistory().get(0).getConcludedAt());

        assertFalse(row(p, "CVE-2026-2").gaps().contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
            "(b) " + row(p, "CVE-2026-2").gaps());
        assertFalse(row(p, "CVE-2026-3").gaps().contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
            "(c) " + row(p, "CVE-2026-3").gaps());
        assertTrue(row(p, "CVE-2026-4").gaps().contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED),
            "(d) " + row(p, "CVE-2026-4").gaps());
        assertEquals(1, legacy.getAnalysisHistory().size());
        assertNull(legacy.getConcludedAt());
    }

    @Test
    void aShadowingRecordWithACarriedConclusionShowsTheReconfirmGap() throws Exception {
        // (e) the finding answered by a RELEASE record whose own history is the carried round trip: EXPLOITABLE with
        // the conclusion, NOT_AFFECTED, EXPLOITABLE without sending it; the import targets BRANCH
        VulnAnalysisData releaseRecord = record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1",
            AnalysisState.EXPLOITABLE, null, "r", VulnerabilitySeverity.HIGH,
            new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, RiskLevel.LOW,
                List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation")),
                ResidualRiskAcceptability.ACCEPTABLE, "Reachable only from the service port.", null));
        releaseRecord.addAnalysisHistoryEntry(AnalysisState.NOT_AFFECTED, AnalysisJustification.CODE_NOT_REACHABLE,
            "r", VulnerabilitySeverity.HIGH, WhoUpdated.getTestWhoUpdated());
        releaseRecord.addAnalysisHistoryEntry(AnalysisState.EXPLOITABLE, null, "r", VulnerabilitySeverity.HIGH,
            WhoUpdated.getTestWhoUpdated());
        own(P, "CVE-2026-1", releaseRecord, null);
        line(finding(P, "CVE-2026-1", VulnerabilitySeverity.HIGH, null), releaseRecord, List.of());
        ReleaseVexImportRow r = row(preview(cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P)), AnalysisScope.BRANCH,
            null, null), "CVE-2026-1");
        assertEquals(AnalysisScope.RELEASE, r.shadowedBy());
        assertTrue(r.gaps().contains(AssessmentGap.CONCLUSION_NOT_RECONFIRMED), "gaps " + r.gaps());
        assertEquals(3, releaseRecord.getAnalysisHistory().size());
    }

    // ---- (f): discovery method, risk level, controls -------------------------------------------

    @Test
    void theTypedFieldsComeFromASelfStatementOnly() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        String suffix = ReleaseService.assessmentDetailSuffix(DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.LOW,
            List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation")));
        String typed = "\"properties\":[" + prop(ReleaseService.ASSESSMENT_DISCOVERY_METHOD, "SUPPLIER_NOTIFICATION")
            + "," + prop(ReleaseService.ASSESSMENT_RISK_LEVEL, "LOW") + ","
            + prop(ReleaseService.ASSESSMENT_CONTROL, "COMPENSATING: Segmentation") + "],";
        String doc = cdxDoc(null,
            cdx("CVE-2026-1", "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":"
                + json("Mine | " + suffix) + "}", "high", typed, P),
            cdx("CVE-2026-2", NA, "high", "", P));
        ReleaseVexImportPreview selfP = preview(doc, AnalysisScope.RELEASE, null, DiscoveryMethod.SBOM_ANALYSIS);
        ReleaseVexImportRow s1 = row(selfP, "CVE-2026-1");
        assertEquals(DiscoveryMethod.SUPPLIER_NOTIFICATION, s1.discoveryMethod());
        assertEquals(ReleaseVexImportMethodSource.STATEMENT, s1.discoveryMethodFrom());
        assertEquals(RiskLevel.LOW, s1.riskLevel());
        assertEquals(List.of(new RiskControl(RiskControlType.COMPENSATING, "Segmentation")), s1.controls());
        assertEquals("Mine", s1.details());
        assertEquals(ReleaseVexImportMethodSource.IMPORT, row(selfP, "CVE-2026-2").discoveryMethodFrom());

        ReleaseVexImportPreview vendor = preview(doc, AnalysisScope.RELEASE, IssuerClass.VENDOR,
            DiscoveryMethod.SBOM_ANALYSIS);
        ReleaseVexImportRow v1 = row(vendor, "CVE-2026-1");
        assertEquals(DiscoveryMethod.SBOM_ANALYSIS, v1.discoveryMethod());
        assertEquals(ReleaseVexImportMethodSource.IMPORT, v1.discoveryMethodFrom());
        assertNull(v1.riskLevel());
        assertNull(v1.controls());
        assertEquals("Mine | " + suffix, v1.details(), "kept whole");
        assertFalse(v1.detailsSuffixRemoved());

        ReleaseVexImportPreview none = preview(doc, AnalysisScope.RELEASE, IssuerClass.VENDOR, null);
        assertNull(row(none, "CVE-2026-1").discoveryMethod());
        assertEquals(ReleaseVexImportMethodSource.NONE, row(none, "CVE-2026-1").discoveryMethodFrom());
    }

    // ---- (g): change ---------------------------------------------------------------------------

    @Test
    void theChangeComparesWithTheRecordAtTheTargetScope() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        line(P, "CVE-2026-3");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-2", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE, "  Same\n text ", VulnerabilitySeverity.HIGH, AssessmentFields.NONE);
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-3", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE, "Other text", VulnerabilitySeverity.HIGH, AssessmentFields.NONE);
        String analysis = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":\"Same text\"}";
        String doc = cdxDoc(null, cdx("CVE-2026-1", analysis, "high", "", P), cdx("CVE-2026-2", analysis, "high", "", P),
            cdx("CVE-2026-3", analysis, "high", "", P));
        ReleaseVexImportPreview p = preview(doc, AnalysisScope.RELEASE, null, null);
        assertEquals(ReleaseVexImportChange.NEW, row(p, "CVE-2026-1").change());
        assertEquals(ReleaseVexImportChange.SAME, row(p, "CVE-2026-2").change());
        assertEquals(ReleaseVexImportChange.CHANGES, row(p, "CVE-2026-3").change());
        assertEquals(ReleaseVexImportChange.NEW, row(preview(doc, AnalysisScope.BRANCH, null, null), "CVE-2026-2").change(),
            "no record at the BRANCH target");
    }

    @Test
    void reArmsOwnTypedEntryIsTheSameAsTheRecordItWasExportedFrom() throws Exception {
        String purl = "pkg:npm/fixture-widget@2.4.1";
        line(purl, "CVE-2026-41001");
        record(AnalysisScope.RELEASE, RELEASE, purl, "CVE-2026-41001", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE,
            "The parser is never called with input from the network.\nOnly the build reads it.",
            VulnerabilitySeverity.HIGH, new AssessmentFields(DiscoveryMethod.SUPPLIER_NOTIFICATION, RiskLevel.LOW,
                List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"),
                    new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use"),
                    new RiskControl(RiskControlType.PLANNED_UPDATE, "Parser update in 2.5.0"))));
        ReleaseVexImportPreview p = preview(CdxVexParserReleaseImportTest.fixture("rearm-full.cdx.json"),
            AnalysisScope.RELEASE, null, null);
        assertEquals(ReleaseVexImportChange.SAME, row(p, "CVE-2026-41001").change(), "row " + row(p, "CVE-2026-41001"));
    }

    // ---- (h): refusal --------------------------------------------------------------------------

    @Test
    void theFrameworkThenTheJustificationSettingRefuse() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        line(P, "CVE-2026-3");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-3", AnalysisState.NOT_AFFECTED,
            AnalysisJustification.CODE_NOT_REACHABLE, null, VulnerabilitySeverity.HIGH, AssessmentFields.NONE);
        when(vulnAnalysisService.vexConstraintProblem(eq(ORG), eq(AnalysisState.EXPLOITABLE), any(), any(), any(), any(),
            any())).thenReturn("EXPLOITABLE analysis requires an action statement");
        String bare = "{\"state\":\"not_affected\"}";
        String doc = cdxDoc(null, cdx("CVE-2026-1", EX, "high", "", P), cdx("CVE-2026-2", bare, "high", "", P),
            cdx("CVE-2026-3", bare, "high", "", P));
        assertEquals("EXPLOITABLE analysis requires an action statement", row(preview(doc), "CVE-2026-1").refusal());
        assertNull(row(preview(doc), "CVE-2026-2").refusal(), "setting off");
        settings.setJustificationMandatory(true);
        ReleaseVexImportPreview on = preview(doc);
        assertEquals(VulnAnalysisService.JUSTIFICATION_REQUIRED_MESSAGE, row(on, "CVE-2026-2").refusal());
        assertNull(row(on, "CVE-2026-3").refusal(), "CHANGES over a record that has a justification");
    }

    private ReleaseVexImportRow textRow(String field, String text) throws Exception {
        lines.clear();
        line(P, "CVE-2026-1");
        String member = switch (field) {
            case "details" -> "";
            case "recommendation" -> "\"recommendation\":" + json(text) + ",";
            default -> "\"workaround\":" + json(text) + ",";
        };
        String analysis = "details".equals(field)
            ? "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":" + json(text) + "}"
            : NA;
        return row(preview(cdxDoc(null, cdx("CVE-2026-1", analysis, "high", member, P))), "CVE-2026-1");
    }

    private static String fieldOf(ReleaseVexImportRow r, String field) {
        return switch (field) {
            case "details" -> r.details();
            case "recommendation" -> r.recommendation();
            default -> r.workaround();
        };
    }

    @Test
    void aFreeTextWithAControlOrInvisibleCharacterIsRefusedAndLeftOut() throws Exception {
        List<String> bad = List.of("\u202E", "\u0007", "\u0085", "\u007F", "\uDB40\uDC01");
        for (String field : List.of("details", "recommendation", "workaround")) {
            for (String c : bad) {
                String text = "Safe" + c + "text";
                ReleaseVexImportRow r = textRow(field, text);
                assertEquals("The VEX " + field + " holds a control or invisible formatting character", r.refusal(),
                    field + " U+" + Integer.toHexString(text.codePointAt(4)));
                assertFalse(r.refusal().contains(text));
                assertNull(fieldOf(r, field), field);
            }
            ReleaseVexImportRow ok = textRow(field, "Line one\tand\r\nline two\n");
            assertNull(ok.refusal(), field);
            assertEquals("Line one\tand\r\nline two\n", fieldOf(ok, field));
            ReleaseVexImportRow tooLong = textRow(field, "a".repeat(VexImportService.MAX_STATEMENT_TEXT_CHARS + 1));
            assertEquals("The VEX " + field + " is longer than " + VexImportService.MAX_STATEMENT_TEXT_CHARS
                + " characters", tooLong.refusal());
            assertNull(textRow(field, "a".repeat(VexImportService.MAX_STATEMENT_TEXT_CHARS)).refusal(), field);
        }
    }

    @Test
    void theFrameworkAndTheSettingComeBeforeTheTextCheckAndTheSuffixIsCheckedAfterItsRemoval() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        line(P, "CVE-2026-3");
        settings.setJustificationMandatory(true);
        when(vulnAnalysisService.vexConstraintProblem(eq(ORG), eq(AnalysisState.EXPLOITABLE), any(), any(), any(), any(),
            any())).thenReturn("framework");
        String suffix = ReleaseService.assessmentDetailSuffix(DiscoveryMethod.SUPPLIER_NOTIFICATION, null, null);
        String typed = "\"properties\":[" + prop(ReleaseService.ASSESSMENT_DISCOVERY_METHOD, "SUPPLIER_NOTIFICATION")
            + "],";
        String doc = cdxDoc(null,
            cdx("CVE-2026-1", "{\"state\":\"exploitable\",\"detail\":" + json("x\u202E") + "}", "high", "", P),
            cdx("CVE-2026-2", "{\"state\":\"not_affected\",\"detail\":" + json("x\u202E") + "}", "high", "", P),
            cdx("CVE-2026-3", "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":"
                + json("a".repeat(VexImportService.MAX_STATEMENT_TEXT_CHARS) + " | " + suffix) + "}", "high", typed, P));
        ReleaseVexImportPreview p = preview(doc);
        assertEquals("framework", row(p, "CVE-2026-1").refusal());
        assertEquals(VulnAnalysisService.JUSTIFICATION_REQUIRED_MESSAGE, row(p, "CVE-2026-2").refusal());
        assertNull(row(p, "CVE-2026-1").details(), "the refused text is still left out");
        assertNull(row(p, "CVE-2026-3").refusal());
        assertTrue(row(p, "CVE-2026-3").detailsSuffixRemoved());
    }

    // ---- (i): details cut ----------------------------------------------------------------------

    @Test
    void detailsOver2048CharactersAreCut() throws Exception {
        line(P, "CVE-2026-1");
        String analysis = "{\"state\":\"not_affected\",\"justification\":\"code_not_reachable\",\"detail\":\""
            + "d".repeat(3000) + "\"}";
        ReleaseVexImportRow r = row(preview(cdxDoc(null, cdx("CVE-2026-1", analysis, "high", "", P))), "CVE-2026-1");
        assertEquals(2048, r.details().length());
        assertTrue(r.detailsTruncated());
    }

    // ---- (j): format and bound -----------------------------------------------------------------

    @Test
    void onlyJsonVexIsTakenAndAnOverLargeFileIsRefusedBeforeParsing() throws Exception {
        line(P, "CVE-2026-1");
        String xml = "<?xml version=\"1.0\"?><bom xmlns=\"http://cyclonedx.org/schema/bom/1.6\" version=\"1\"/>";
        RelizaException e1 = assertThrows(RelizaException.class, () -> preview(xml));
        assertEquals("Only CycloneDX JSON VEX and OpenVEX JSON can be imported here", e1.getMessage());
        RelizaException e2 = assertThrows(RelizaException.class, () -> preview("{\"spdxVersion\":\"SPDX-2.3\"}"));
        assertEquals(e1.getMessage(), e2.getMessage());
        CdxVexParser parser = mock(CdxVexParser.class);
        svc.cdxVexParser = parser;
        ReflectionTestUtils.setField(svc, "maxReleaseImportBytes", 2L * 1024 * 1024);
        String big = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "\"description\":\"" + "x".repeat(2 * 1024 * 1024)
            + "\",", P));
        RelizaException e3 = assertThrows(RelizaException.class, () -> preview(big));
        assertEquals("The VEX file is larger than 2 MB", e3.getMessage());
        verifyNoInteractions(parser);
    }

    @Test
    void theBoundIsTheRowsAndNeverReadsTheMatcherOrTheProposals() throws Exception {
        line(P, "CVE-2026-1");
        line(P, "CVE-2026-2");
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P), cdx("CVE-2026-2", NA, "high", "", P),
            cdx("CVE-2026-3", NA, "high", "", P));
        ReflectionTestUtils.setField(svc, "maxProposals", 1L);
        ReleaseVexImportPreview over = preview(doc);
        assertTrue(over.boundExceeded());
        assertTrue(over.rows().isEmpty());
        assertEquals(1, over.unmatched().size(), "unmatched kept");
        assertTrue(over.errorMessages().contains(VexImportService.BOUND_EXCEEDED_MESSAGE));
        ReflectionTestUtils.setField(svc, "maxProposals", 2L);
        ReleaseVexImportPreview fits = preview(doc);
        assertFalse(fits.boundExceeded());
        assertEquals(2, fits.rows().size());
        assertTrue(mockingDetails(matcher).getInvocations().isEmpty());
        assertTrue(mockingDetails(proposalRepository).getInvocations().isEmpty());
    }

    // ---- (k): nothing written ------------------------------------------------------------------

    @Test
    void thePreviewWritesNothing() throws Exception {
        line(P, "CVE-2026-1");
        record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.IN_TRIAGE);
        preview(cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P)));
        verifyNoInteractions(proposalService, artifactService, svc.releaseService);
        Set<String> called = mockingDetails(vulnAnalysisService).getInvocations().stream()
            .map(i -> i.getMethod().getName()).collect(Collectors.toSet());
        assertEquals(Set.of("findByOrgAndLocationAndFindingIdAndType", "vexConstraintProblem"), called);
    }

    // ---- (l): row identity ---------------------------------------------------------------------

    @Test
    void oneStatementPerFindingKeyWinsAndTheOthersPointAtIt() throws Exception {
        line(P, "CVE-2026-1");
        line(finding(P, "GHSA-aaaa-bbbb-cccc", VulnerabilitySeverity.HIGH, null, "CVE-2026-2"), null, List.of());
        line(P, "CVE-2026-2");
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P),
            cdx("CVE-2026-1", "{\"state\":\"exploitable\"}", "high", "", P), cdx("CVE-2026-2", NA, "high", "", P));
        ReleaseVexImportPreview p = preview(doc);
        List<ReleaseVexImportRow> c1 = p.rows().stream().filter(r -> "CVE-2026-1".equals(r.findingId())).toList();
        assertEquals(2, c1.size());
        assertEquals(Integer.valueOf(1), c1.get(0).supersededBy());
        assertNull(c1.get(1).supersededBy());
        assertEquals(2, p.rows().stream().filter(r -> r.statementIndex() == 2).count(), "a CVE line and a GHSA line");

        String earlierPositionLaterTime = openVex(ovStatement("CVE-2026-1", P, "fixed", "2026-10-05T00:00:00Z", ""),
            ovStatement("CVE-2026-1", P, "under_investigation", "2026-10-03T00:00:00Z", ""));
        ReleaseVexImportPreview ov = preview(earlierPositionLaterTime);
        assertNull(ov.rows().get(0).supersededBy());
        assertEquals(Integer.valueOf(0), ov.rows().get(1).supersededBy());
        String equalTimes = openVex(ovStatement("CVE-2026-1", P, "fixed", "2026-10-05T00:00:00Z", ""),
            ovStatement("CVE-2026-1", P, "under_investigation", "2026-10-05T00:00:00Z", ""));
        ReleaseVexImportPreview eq = preview(equalTimes);
        assertEquals(Integer.valueOf(1), eq.rows().get(0).supersededBy());
        assertNull(eq.rows().get(1).supersededBy());

        String twice = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P), cdx("CVE-2026-1", NA, "high", "", P));
        ReleaseVexImportPreview t = preview(twice);
        assertEquals(2, t.rows().size());
        assertEquals(t.rows().get(0).statementHash(), t.rows().get(1).statementHash());
        assertNotEquals(t.rows().get(0).statementIndex(), t.rows().get(1).statementIndex());
        assertEquals(1, t.rows().stream().filter(r -> r.supersededBy() != null).count());
    }

    /**
     * FDAW-211 round 2, T-2: 3.2 step 7 plans the winners only. Many statements for one finding key read the key's
     * records once and the org's VEX framework once, however many are superseded; each superseded row still lists
     * with {@code supersededBy}, the per-key values its winner read, and no refusal, shadow or gaps. A refused text on
     * a superseded row stays out of the preview (F-13).
     */
    @Test
    void onlyTheWinnersArePlanned() throws Exception {
        line(P, "CVE-2026-1");
        line(Q, "CVE-2026-9");
        VulnAnalysisData atRelease = record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.EXPLOITABLE,
            null, null, VulnerabilitySeverity.LOW, AssessmentFields.NONE);
        int n = 400;
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String extra = i == 7 ? "\"recommendation\":" + json("hidden\u202Etext") + "," : "";
            entries.add(cdx("CVE-2026-1", NA, i % 2 == 0 ? null : "critical", extra, P));
        }
        entries.add(cdx("CVE-2026-9", NA, "high", "", Q));
        ReleaseVexImportPreview p = preview(cdxDoc(null, entries.toArray(String[]::new)));

        assertFalse(p.boundExceeded());
        assertEquals(n + 1, p.rows().size());
        long reads = mockingDetails(vulnAnalysisService).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("findByOrgAndLocationAndFindingIdAndType")).count();
        long frameworkChecks = mockingDetails(vulnAnalysisService).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("vexConstraintProblem")).count();
        assertEquals(2, reads, "one read per winning finding key, not per statement");
        assertEquals(2, frameworkChecks, "refusal (a) runs for the winners only");

        List<ReleaseVexImportRow> c1 = p.rows().stream().filter(r -> "CVE-2026-1".equals(r.findingId())).toList();
        ReleaseVexImportRow winner = c1.get(n - 1);
        assertNull(winner.supersededBy());
        assertEquals(VulnerabilitySeverity.CRITICAL, winner.severity());
        assertEquals(ReleaseVexImportChange.CHANGES, winner.change());
        for (ReleaseVexImportRow r : c1.subList(0, n - 1)) {
            assertEquals(Integer.valueOf(n - 1), r.supersededBy());
            assertNull(r.refusal());
            assertNull(r.shadowedBy());
            assertTrue(r.gaps().isEmpty());
            assertNotNull(r.verdict());
            assertEquals(ReleaseVexImportChange.CHANGES, r.change());
        }
        ReleaseVexImportRow unrated = c1.get(0);
        assertEquals(VulnerabilitySeverity.LOW, unrated.severity(), "the winner's chain below the statement");
        assertEquals(ReleaseVexImportSeveritySource.ANALYSIS, unrated.severityFrom());
        assertEquals(ReleaseVexImportSeveritySource.STATEMENT, c1.get(1).severityFrom());
        assertNull(c1.get(7).recommendation(), "a refused text is left out of a superseded row too");
        assertNotNull(atRelease);
    }

    /**
     * FDAW-211 round 2, T-2: the preview lists at most {@code maxProposals} rows (3.6), every winner among them, and
     * counts the superseded rows it leaves out.
     */
    @Test
    void theListingCapKeepsEveryWinnerAndCountsTheSupersededLeftOut() throws Exception {
        ReflectionTestUtils.setField(svc, "maxProposals", 10L);
        line(P, "CVE-2026-1");
        line(Q, "CVE-2026-9");
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < 30; i++) entries.add(cdx("CVE-2026-1", NA, "high", "", P));
        entries.add(cdx("CVE-2026-9", NA, "high", "", Q));
        ReleaseVexImportPreview p = preview(cdxDoc(null, entries.toArray(String[]::new)));
        assertFalse(p.boundExceeded());
        assertEquals(10, p.rows().size());
        assertEquals(2, p.rows().stream().filter(r -> r.supersededBy() == null).count(), "both winners listed");
        assertTrue(p.rows().stream().anyMatch(r -> r.supersededBy() == null && r.statementIndex() == 29));
        assertEquals(8, p.rows().stream().filter(r -> r.supersededBy() != null).count());
        assertTrue(p.errorMessages().contains("21 more entries are not listed"), p.errorMessages().toString());
    }

    // ---- (m): shadowing ------------------------------------------------------------------------

    @Test
    void aNarrowerRecordThatKeepsAnsweringIsNamed() throws Exception {
        VulnAnalysisData releaseRecord = record(AnalysisScope.RELEASE, RELEASE, P, "CVE-2026-1", AnalysisState.EXPLOITABLE,
            null, "r", VulnerabilitySeverity.HIGH, new AssessmentFields(DiscoveryMethod.SECURITY_TESTING, null, null));
        own(P, "CVE-2026-1", releaseRecord, null);
        line(finding(P, "CVE-2026-1", VulnerabilitySeverity.HIGH, null), releaseRecord, List.of());
        String doc = cdxDoc(null, cdx("CVE-2026-1", NA, "high", "", P));
        ReleaseVexImportRow atBranch = row(preview(doc, AnalysisScope.BRANCH, null, null), "CVE-2026-1");
        assertEquals(AnalysisScope.RELEASE, atBranch.shadowedBy());
        assertEquals(AssessmentCompletenessGapsOf.of(releaseRecord), atBranch.gaps());

        lines.clear();
        self.clear();
        VulnAnalysisData branchRecord = record(AnalysisScope.BRANCH, BRANCH, P, "CVE-2026-2", AnalysisState.EXPLOITABLE);
        own(P, "CVE-2026-2", branchRecord, null);
        line(finding(P, "CVE-2026-2", VulnerabilitySeverity.HIGH, null), branchRecord, List.of());
        String doc2 = cdxDoc(null, cdx("CVE-2026-2", NA, "high", "", P));
        assertEquals(AnalysisScope.BRANCH, row(preview(doc2, AnalysisScope.COMPONENT, null, null), "CVE-2026-2").shadowedBy());
        assertNull(row(preview(doc2, AnalysisScope.RELEASE, null, null), "CVE-2026-2").shadowedBy());

        lines.clear();
        self.clear();
        UUID source = UUID.randomUUID();
        ReleaseData sourceRd = release(source, "pkg:generic/s@1");
        when(sharedReleaseService.getReleaseData(source, ORG)).thenReturn(Optional.of(sourceRd));
        VulnAnalysisData sourceRecord = record(AnalysisScope.RELEASE, source, P, "CVE-2026-3", AnalysisState.EXPLOITABLE);
        bySource.put(source, Map.of(ReleaseService.computeAnalysisKey(P, "CVE-2026-3"), new Candidates(sourceRecord, null)));
        line(finding(P, "CVE-2026-3", VulnerabilitySeverity.HIGH, null), sourceRecord,
            List.of(new FindingSourceDto(null, source, null)));
        String doc3 = cdxDoc(null, cdx("CVE-2026-3", NA, "high", "", P));
        assertEquals(AnalysisScope.RELEASE, row(preview(doc3, AnalysisScope.ORG, null, null), "CVE-2026-3").shadowedBy());
    }

    /** The gaps of a record's newest entry, as the preview computes them for a shadowing record. */
    private static final class AssessmentCompletenessGapsOf {
        static List<AssessmentGap> of(VulnAnalysisData record) {
            VulnAnalysisData.AnalysisHistory e = record.getAnalysisHistory().get(record.getAnalysisHistory().size() - 1);
            return AssessmentCompleteness.gapsOf(e.getState(), e, false);
        }
    }

    // ---- (n): real documents -------------------------------------------------------------------

    @Test
    void reArmsOwnCycloneDxVexGivesOneRowPerFinding() throws Exception {
        String purl = "pkg:npm/fixture-widget@2.4.1";
        when(rd.getIdentifiers()).thenReturn(List.of(new RearmIdentifier(RearmIdentifierType.PURL,
            "pkg:generic/acme/fixture-device@3.1.0")));
        line(purl, "CVE-2026-41001");
        line(purl, "CVE-2026-41002");
        line(purl, "CVE-2026-41003");
        ReleaseVexImportPreview p = preview(CdxVexParserReleaseImportTest.fixture("rearm-full.cdx.json"));
        assertEquals(SourceFormat.CDX_VEX, p.format());
        assertEquals(3, p.rows().size());
        assertTrue(p.unmatched().isEmpty(), "unmatched " + p.unmatched());
    }

    @Test
    void reArmsOwnOpenVexNamesTheReleaseOrAnotherReleaseAndSaysSo() throws Exception {
        String purl = "pkg:npm/fixture-widget@2.4.1";
        line(purl, "CVE-2026-41001");
        String doc = CdxVexParserReleaseImportTest.fixture("rearm.openvex.json");
        for (String sid : List.of("pkg:generic/acme/fixture-device@3.1.0", "pkg:generic/acme/fixture-device@3.2.0")) {
            when(rd.getIdentifiers()).thenReturn(List.of(new RearmIdentifier(RearmIdentifierType.PURL, sid)));
            ReleaseVexImportPreview p = preview(doc);
            ReleaseVexImportRefReason expected = sid.endsWith("3.1.0") ? ReleaseVexImportRefReason.RELEASE_ITSELF
                : ReleaseVexImportRefReason.OTHER_RELEASE;
            assertTrue(p.rows().isEmpty());
            assertEquals(3, p.unmatched().size());
            for (ReleaseVexImportUnmatched u : p.unmatched()) {
                assertEquals(ReleaseVexImportUnmatchedReason.NO_REFERENCE_MATCHED, u.reason());
                assertEquals(List.of(expected), reasons(u), sid);
            }
            assertEquals(List.of("This OpenVEX names a release, not its packages; import the CycloneDX VEX for"
                + " per-package statements"), p.errorMessages());
        }
    }

    @Test
    void aVexctlDocumentGivesRowsForTheSubcomponentsAndTheUrlProduct() throws Exception {
        line("pkg:npm/fixture-left-pad@1.3.0", "CVE-2026-51001");
        line("pkg:npm/fixture-minimist@1.2.5", "CVE-2026-51001");
        line("pkg:maven/com.example/fixture-parser@4.0.2", "CVE-2026-51002");
        ReleaseVexImportPreview p = preview(CdxVexParserReleaseImportTest.fixture("vexctl-subcomponents.openvex.json"));
        assertEquals(SourceFormat.OPENVEX, p.format());
        List<String> purls = p.rows().stream().map(ReleaseVexImportRow::findingPurl).toList();
        assertEquals(List.of("pkg:npm/fixture-left-pad@1.3.0", "pkg:npm/fixture-minimist@1.2.5",
            "pkg:maven/com.example/fixture-parser@4.0.2"), purls);
        assertNotNull(p.rows().get(0).topProduct());
        assertEquals(2, p.unmatched().size(), "the two CVE-2026-51003 statements name a package with no such finding");
    }
}
