/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.SourceFormat;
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
 * The plan's read of the rows an artifact already holds, with the matcher, the proposal service
 * and the repository as doubles: how many statement hashes go into one read, that every hash is
 * read once, that the counts of two reads of one target add up, and the fixed text and property
 * names of the bound.
 */
class VexImportPlanReadsTest {

    private static final UUID TARGET = UUID.randomUUID();

    private VexImportService svc;
    private VexStatementProposalRepository repository;

    @BeforeEach
    void setUp() {
        svc = new VexImportService();
        svc.getOrganizationService = mock(GetOrganizationService.class);
        repository = mock(VexStatementProposalRepository.class);
        svc.proposalRepository = repository;
        svc.matcher = mock(PurlScopeMatcher.class);
        when(svc.matcher.match(any(), any(),
            any(), any()))
            .thenReturn(List.of(new MatchCandidate(AnalysisScope.RELEASE, TARGET)));
        svc.verdictResolver = new ImportVerdictResolver();
        svc.vulnAnalysisService = mock(VulnAnalysisService.class);
        svc.vulnerabilityRecordService = mock(VulnerabilityRecordService.class);
        VexStatementProposalService proposals = mock(VexStatementProposalService.class);
        try {
            when(proposals.createProposal(any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        } catch (RelizaException e) {
            throw new IllegalStateException(e);
        }
        svc.proposalService = proposals;
    }

    private static CdxVexStatement statement(String id) {
        return new CdxVexStatement(id, List.of(), List.of("pkg:npm/" + id + "@1.0.0"), AnalysisState.NOT_AFFECTED,
            null, null, null, null, List.of(), VulnerabilitySeverity.HIGH, "{\"id\":\"" + id + "\"}");
    }

    private void parse(List<CdxVexStatement> statements) {
        CdxVexParser parser = mock(CdxVexParser.class);
        List<VexParseEntry> entries = new ArrayList<>();
        for (CdxVexStatement st : statements) entries.add(new VexParseEntry(st, List.of()));
        when(parser.parse(any())).thenReturn(new VexParseResult(entries, null, 0, List.of()));
        svc.cdxVexParser = parser;
    }

    private static List<CdxVexStatement> statements(int count) {
        List<CdxVexStatement> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(statement("CVE-T-" + i));
        return out;
    }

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

    private VexImportResult run() {
        return assertDoesNotThrow(() -> svc.importPipeline(stageInput(), null));
    }

    private static StatementTargetCount stored(String hash, long n) {
        StatementTargetCount row = mock(StatementTargetCount.class);
        when(row.getSourceStatementHash()).thenReturn(hash);
        when(row.getScope()).thenReturn(AnalysisScope.RELEASE.name());
        when(row.getScopeUuid()).thenReturn(TARGET.toString());
        when(row.getN()).thenReturn(n);
        return row;
    }

    /** At most a thousand hashes a read, every hash in exactly one read, no read of nothing. */
    @ParameterizedTest
    @CsvSource({"1,1", "999,999", "1000,1000", "1001,1000;1", "2000,1000;1000", "2001,1000;1000;1"})
    void theStoredRowsAreReadInBatchesOfAThousandHashes(int count, String expectedSizes) throws RelizaException {
        List<CdxVexStatement> statements = statements(count);
        parse(statements);

        VexImportResult result = run();

        assertFalse(result.isBoundExceeded());
        ArgumentCaptor<String[]> batches = ArgumentCaptor.forClass(String[].class);
        verify(repository, atLeast(1)).countByStatementAndTarget(any(),
            any(), batches.capture());
        List<Integer> sizes = batches.getAllValues().stream().map(b -> b.length).toList();
        List<Integer> expected = new ArrayList<>();
        for (String s : expectedSizes.split(";")) expected.add(Integer.parseInt(s));
        assertEquals(expected, sizes);
        Set<String> read = new HashSet<>();
        for (String[] batch : batches.getAllValues()) {
            for (String h : batch) assertTrue(read.add(h), "read once: " + h);
        }
        Set<String> all = new HashSet<>();
        for (CdxVexStatement st : statements) all.add(Utils.sha256Hex(st.rawJson()));
        assertEquals(all, read);
    }

    /** The same statement twice is one hash and is read once. */
    @Test
    void aStatementShownTwiceIsReadOnce() throws RelizaException {
        CdxVexStatement st = statement("CVE-T-REPEAT");
        parse(List.of(st, st));

        run();

        ArgumentCaptor<String[]> batches = ArgumentCaptor.forClass(String[].class);
        verify(repository, times(1)).countByStatementAndTarget(any(),
            any(), batches.capture());
        assertEquals(List.of(Utils.sha256Hex(st.rawJson())), List.of(batches.getValue()));
    }

    /** One target's count arriving in two reads adds up: 1 + 1 stored rows and one candidate open the group. */
    @Test
    void theCountsOfOneTargetFromTwoReadsAddUp() throws RelizaException {
        List<CdxVexStatement> statements = statements(1001);
        parse(statements);
        StatementTargetCount row = stored(Utils.sha256Hex(statements.get(0).rawJson()), 1L);
        when(repository.countByStatementAndTarget(any(),
            any(), any()))
            .thenReturn(List.of(row));
        ReflectionTestUtils.setField(svc, "maxProposals", 0L);

        VexImportResult result = run();

        verify(repository, times(2)).countByStatementAndTarget(any(),
            any(), any());
        assertTrue(result.isBoundExceeded(), "1 + 1 stored rows and one candidate: three rows, opened");
        assertEquals(List.of(VexImportService.BOUND_EXCEEDED_MESSAGE), result.getErrorMessages());
    }

    /** One stored row and one candidate are two rows: not opened, imported at a limit of 0. */
    @Test
    void oneStoredRowAndOneCandidateDoNotOpenAGroup() throws RelizaException {
        List<CdxVexStatement> statements = statements(2);
        parse(statements);
        StatementTargetCount row = stored(Utils.sha256Hex(statements.get(0).rawJson()), 1L);
        when(repository.countByStatementAndTarget(any(),
            any(), any()))
            .thenReturn(List.of(row));
        ReflectionTestUtils.setField(svc, "maxProposals", 0L);

        VexImportResult result = run();

        assertFalse(result.isBoundExceeded());
    }

    /** The one message of a refusal is this text. */
    @Test
    void theRefusalMessageIsTheFixedText() {
        assertEquals("VEX import: the statements of this document name more products than one import takes;"
            + " nothing was imported", VexImportService.BOUND_EXCEEDED_MESSAGE);
    }

    /** The three limits are read from their three properties, with the defaults beside them. */
    @Test
    void theLimitsComeFromTheirThreeProperties() throws NoSuchFieldException {
        assertEquals("${relizaprops.vexImport.maxProposals:5000}",
            VexImportService.class.getDeclaredField("maxProposals").getAnnotation(Value.class).value());
        assertEquals("${relizaprops.vexImport.maxProposalChars:16000000}",
            VexImportService.class.getDeclaredField("maxProposalChars").getAnnotation(Value.class).value());
        assertEquals("${relizaprops.vexImport.maxDedupeReadChars:16000000000}",
            VexImportService.class.getDeclaredField("maxDedupeReadChars").getAnnotation(Value.class).value());
    }
}
