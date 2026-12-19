/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * The sums of the import's plan, with the matcher, the proposal service and the repository as
 * doubles: what each of the three sums adds up over the opened groups (candidates c, rows held e,
 * candidates n and rows held h of the statement at any target) with its limit hit exactly and one
 * below, an overflow that refuses, where the plan stops matching, and the one WARN line of a
 * refusal.
 */
class VexImportPlanSumsTest {

    private static final long K = VexImportService.ROW_OVERHEAD_CHARS;
    private static final long NOTHING = Long.MAX_VALUE;
    private static final UUID T1 = UUID.randomUUID();
    private static final UUID T2 = UUID.randomUUID();
    private static final UUID T3 = UUID.randomUUID();

    private VexImportService svc;
    private VexStatementProposalRepository repository;
    private VexStatementProposalService proposals;
    private PurlScopeMatcher matcher;
    private final Map<String, List<UUID>> targetsOf = new HashMap<>();
    private CapturingAppender logs;
    private Level loggerLevel;
    private final UUID artifact = UUID.randomUUID();

    /** In-memory appender on the import service's own logger. */
    private static class CapturingAppender extends AbstractAppender {
        private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
        CapturingAppender() { super("capture-" + UUID.randomUUID(), null, null, true, Property.EMPTY_ARRAY); }
        @Override public void append(LogEvent event) { events.add(event.toImmutable()); }
    }

    /** The first appender added to this logger is not seen by the service's own logger: add and remove one first. */
    @BeforeAll
    static void startLogging() {
        Logger logger =
            (Logger) LogManager.getLogger(VexImportService.class);
        CapturingAppender warmUp = new CapturingAppender();
        warmUp.start();
        logger.setLevel(Level.WARN);
        logger.addAppender(warmUp);
        logger.removeAppender(warmUp);
        warmUp.stop();
    }

    @BeforeEach
    void setUp() throws RelizaException {
        logs = new CapturingAppender();
        logs.start();
        Logger logger =
            (Logger) LogManager.getLogger(VexImportService.class);
        loggerLevel = logger.getLevel();
        logger.setLevel(Level.WARN);
        logger.addAppender(logs);
        svc = new VexImportService();
        svc.getOrganizationService = mock(GetOrganizationService.class);
        repository = mock(VexStatementProposalRepository.class);
        svc.proposalRepository = repository;
        matcher = mock(PurlScopeMatcher.class);
        when(matcher.match(any(), any(), any(), any())).thenAnswer(inv -> targetsOf
            .getOrDefault(inv.<String>getArgument(1), List.of()).stream()
            .map(t -> new MatchCandidate(AnalysisScope.RELEASE, t)).toList());
        svc.matcher = matcher;
        svc.verdictResolver = new ImportVerdictResolver();
        svc.vulnAnalysisService = mock(VulnAnalysisService.class);
        svc.vulnerabilityRecordService = mock(VulnerabilityRecordService.class);
        proposals = mock(VexStatementProposalService.class);
        when(proposals.createProposal(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        svc.proposalService = proposals;
        for (String limit : List.of("maxProposals", "maxProposalChars", "maxDedupeReadChars")) {
            ReflectionTestUtils.setField(svc, limit, NOTHING);
        }
    }

    @AfterEach
    void tearDown() {
        Logger logger =
            (Logger) LogManager.getLogger(VexImportService.class);
        logger.removeAppender(logs);
        logger.setLevel(loggerLevel);
        logs.stop();
    }

    /** One statement naming the references 0 .. count-1; reference i matches the targets {@code targetsOf} gives. */
    private CdxVexStatement statement(int references) {
        List<String> purls = new ArrayList<>();
        for (int i = 0; i < references; i++) purls.add("pkg:npm/p" + i + "@1.0.0");
        return new CdxVexStatement("CVE-SUMS-SECRET", List.of(), purls, AnalysisState.NOT_AFFECTED, null, null,
            null, null, List.of(), VulnerabilitySeverity.HIGH, "{\"id\":\"CVE-SUMS-SECRET\"}");
    }

    private void parse(CdxVexStatement st, int invalid, List<String> messages) {
        CdxVexParser parser = mock(CdxVexParser.class);
        when(parser.parse(any())).thenReturn(new VexParseResult(List.of(new VexParseEntry(st, List.of())), null,
            invalid, messages));
        svc.cdxVexParser = parser;
    }

    private void parse(CdxVexStatement st) {
        parse(st, 0, List.of());
    }

    private void storedRows(CdxVexStatement st, Map<UUID, Long> rows) {
        List<StatementTargetCount> list = new ArrayList<>();
        for (Map.Entry<UUID, Long> r : rows.entrySet()) {
            StatementTargetCount row = mock(StatementTargetCount.class);
            when(row.getSourceStatementHash()).thenReturn(Utils.sha256Hex(st.rawJson()));
            when(row.getScope()).thenReturn(AnalysisScope.RELEASE.name());
            when(row.getScopeUuid()).thenReturn(r.getKey().toString());
            when(row.getN()).thenReturn(r.getValue());
            list.add(row);
        }
        when(repository.countByStatementAndTarget(any(), any(), any())).thenReturn(list);
    }

    private VexImportInput input() {
        VexImportInput input = new VexImportInput();
        input.setOrg(UUID.randomUUID());
        input.setSourceArtifact(artifact);
        input.setContent("{}");
        input.setFormat(SourceFormat.CDX_VEX);
        input.setIssuerClass(IssuerClass.SELF);
        input.setVexScope(AnalysisScope.RELEASE);
        input.setVexImportMode(ImportMode.STAGE);
        return input;
    }

    private VexImportResult run() {
        return run(input());
    }

    /** The import of {@code input}; it must not throw whatever the plan decides. */
    private VexImportResult run(VexImportInput input) {
        return assertDoesNotThrow(() -> svc.importPipeline(input, null));
    }

    private void limit(String name, long value) {
        ReflectionTestUtils.setField(svc, name, value);
    }

    private static void assertRefused(VexImportResult r) {
        assertTrue(r.isBoundExceeded(), "refused");
        assertEquals(List.of(VexImportService.BOUND_EXCEEDED_MESSAGE), r.getErrorMessages());
        assertEquals(0, r.getProposalsCreated());
    }

    private List<String> warnings() {
        return logs.events.stream().filter(e -> e.getLevel() == Level.WARN)
            .map(e -> e.getMessage().getFormattedMessage()).toList();
    }

    /**
     * Two references; the first matches T1, T2 and T3, the second T1 and T2. Candidates: T1 2, T2 2,
     * T3 1 (n = 5). The artifact holds T1 2, T2 1, T3 1 (h = 4). T1 and T2 open (2 + 2, 2 + 1), T3
     * does not (1 + 1), so: proposals 2 + 2, text 4 x s, reads (2 + 2) x (5 + 4) x (s + 1,000).
     */
    private CdxVexStatement threeTargetsStatement() {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1, T2, T3));
        targetsOf.put("pkg:npm/p1@1.0.0", List.of(T1, T2));
        CdxVexStatement st = statement(2);
        parse(st);
        storedRows(st, Map.of(T1, 2L, T2, 1L, T3, 1L));
        return st;
    }

    @ParameterizedTest
    @ValueSource(strings = {"maxProposals", "maxProposalChars", "maxDedupeReadChars"})
    void eachSumIsAboveItsLimitOnlyByOne(String which) throws RelizaException {
        CdxVexStatement st = threeTargetsStatement();
        long s = st.rawJson().length();
        long sum = switch (which) {
            case "maxProposals" -> 4L;
            case "maxProposalChars" -> 4L * s;
            default -> (2L + 2L) * (5L + 4L) * (s + K);
        };

        limit(which, sum);
        VexImportResult at = run();
        assertFalse(at.isBoundExceeded(), "at the limit: " + which);
        assertEquals(5, at.getProposalsCreated());

        limit(which, sum - 1);
        assertRefused(run());
    }

    /** Only the opened groups count: with T1 and T2 left unopened, T3 alone (1 + 1) opens nothing. */
    @Test
    void aGroupBelowThreeRowsAddsNothingToAnySum() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1, T2, T3));
        CdxVexStatement st = statement(1);
        parse(st);
        storedRows(st, Map.of(T1, 1L, T2, 1L, T3, 1L));
        for (String limit : List.of("maxProposals", "maxProposalChars", "maxDedupeReadChars")) limit(limit, 0L);

        VexImportResult r = run();

        assertFalse(r.isBoundExceeded());
        assertEquals(3, r.getProposalsCreated());
    }

    /** A stored count at the top of the range opens its group without wrapping around, and the sums refuse. */
    @Test
    void aHugeStoredCountOpensItsGroup() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1));
        CdxVexStatement st = statement(1);
        parse(st);
        storedRows(st, Map.of(T1, Long.MAX_VALUE));
        limit("maxProposals", 0L);

        assertRefused(run());
    }

    /** The read term of one group overflows: n + h above the range. */
    @Test
    void aReadTermWhoseCountsOverflowRefuses() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1));
        targetsOf.put("pkg:npm/p1@1.0.0", List.of(T1));
        CdxVexStatement st = statement(2);
        parse(st);
        storedRows(st, Map.of(T1, Long.MAX_VALUE - 1));

        assertRefused(run());
        verify(proposals, never()).createProposal(any(), any());
    }

    /** Two groups whose read terms are each in range but whose sum is not: refused, not wrapped to a small number. */
    @Test
    void aSumOverTheGroupsThatOverflowsRefuses() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1, T2));
        CdxVexStatement st = statement(1);
        parse(st);
        long s = st.rawJson().length();
        long held = 2_500_000_000_000_000_000L / (s + K);
        storedRows(st, Map.of(T1, held, T2, held));

        assertRefused(run());
        verify(proposals, never()).createProposal(any(), any());
    }

    /** The matcher is asked once per reference, and for how many references: until the first candidate over a limit. */
    private void stopsAfter(int references, int matchCalls) throws RelizaException {
        for (int i = 0; i < references; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(references));

        assertRefused(run());

        verify(matcher, times(matchCalls)).match(any(), any(), any(), any());
        verify(repository, never()).countByStatementAndTarget(any(), any(), any());
        verify(proposals, never()).createProposal(any(), any());
    }

    /** One group of j candidates: the lower bound on proposals is j from the third candidate on. */
    @Test
    void theProposalsBoundStopsAtTheFirstCandidateOverIt() throws RelizaException {
        limit("maxProposals", 10L);
        stopsAfter(30, 11);
    }

    @Test
    void theProposalsBoundOfThreeStopsAtTheThirdCandidate() throws RelizaException {
        limit("maxProposals", 2L);
        stopsAfter(30, 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void theTextBoundStopsAtTheFirstCandidateOverIt(int below) throws RelizaException {
        long s = statement(1).rawJson().length();
        limit("maxProposalChars", 7 * s - below);
        stopsAfter(30, below == 0 ? 8 : 7);
    }

    /** The read bound of j candidates in one group is j x j x (s + 1,000). */
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void theReadBoundStopsAtTheFirstCandidateOverIt(int below) throws RelizaException {
        long s = statement(1).rawJson().length();
        limit("maxDedupeReadChars", 49 * (s + K) - below);
        stopsAfter(30, below == 0 ? 8 : 7);
    }

    /** The read bound of the third candidate is 3 x 3 x (s + 1,000). */
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void theReadBoundAtTheThirdCandidate(int below) throws RelizaException {
        long s = statement(1).rawJson().length();
        limit("maxDedupeReadChars", 9 * (s + K) - below);
        for (int i = 0; i < 3; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(3));

        VexImportResult r = run();

        assertEquals(below == 1, r.isBoundExceeded());
    }

    /** The refusal logs one WARN line that names the bound, the sum and the limit and nothing of the document. */
    @Test
    void aRefusalOnProposalsLogsItsBoundSumAndLimit() throws RelizaException {
        limit("maxProposals", 10L);
        for (int i = 0; i < 30; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(30));

        assertRefused(run());

        assertEquals(1, warnings().size(), warnings().toString());
        assertEquals("VEX import of artifact " + artifact + " refused, nothing written: MAX_PROPOSALS sum 11"
            + " is above its limit 10", warnings().get(0));
    }

    @Test
    void aRefusalOnTextLogsItsBoundSumAndLimit() throws RelizaException {
        long s = statement(1).rawJson().length();
        limit("maxProposalChars", 7 * s);
        for (int i = 0; i < 30; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(30));

        assertRefused(run());

        assertEquals(List.of("VEX import of artifact " + artifact + " refused, nothing written: MAX_PROPOSAL_CHARS sum "
            + (8 * s) + " is above its limit " + (7 * s)), warnings());
    }

    @Test
    void aRefusalOnReadsLogsItsBoundSumAndLimit() throws RelizaException {
        long s = statement(1).rawJson().length();
        limit("maxDedupeReadChars", 49 * (s + K));
        for (int i = 0; i < 30; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(30));

        assertRefused(run());

        assertEquals(List.of("VEX import of artifact " + artifact + " refused, nothing written: MAX_DEDUPE_READ_CHARS sum "
            + (64 * (s + K)) + " is above its limit " + (49 * (s + K))), warnings());
    }

    /** A refusal on the final sums (rows already held) logs its sum too; an overflow logs the word overflow. */
    @Test
    void aRefusalOnTheFinalSumsLogsItsSumAndAnOverflowLogsTheWord() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1));
        CdxVexStatement st = statement(1);
        parse(st);
        storedRows(st, Map.of(T1, 2L));
        limit("maxProposals", 0L);
        assertRefused(run());

        storedRows(st, Map.of(T1, Long.MAX_VALUE - 1));
        limit("maxProposals", NOTHING);
        assertRefused(run());

        List<String> w = warnings();
        assertEquals(2, w.size(), w.toString());
        assertEquals("VEX import of artifact " + artifact + " refused, nothing written: MAX_PROPOSALS sum 1 is above its"
            + " limit 0", w.get(0));
        assertEquals("VEX import of artifact " + artifact + " refused, nothing written: MAX_DEDUPE_READ_CHARS sum overflow"
            + " is above its limit " + NOTHING, w.get(1));
        for (String line : w) assertFalse(line.contains("CVE-SUMS-SECRET"), "nothing of the document");
    }

    /** A document with no candidate adds nothing, reads nothing and is not refused at every limit 0. */
    @Test
    void aDocumentWithNoCandidateIsNotRefusedAndReadsNothing() throws RelizaException {
        parse(statement(3));
        for (String limit : List.of("maxProposals", "maxProposalChars", "maxDedupeReadChars")) limit(limit, 0L);

        VexImportResult r = run();

        assertFalse(r.isBoundExceeded());
        assertEquals(1, r.getStatementsUnmatched());
        verify(repository, never()).countByStatementAndTarget(any(), any(), any());
    }

    /** What the mode rejects is not counted whichever issuer class the import carries or overrides it with. */
    @Test
    void theModeAloneDecidesWhatIsCountedWhateverTheIssuerClass() throws RelizaException {
        for (int i = 0; i < 3; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(3));
        limit("maxProposals", 0L);

        VexImportInput rejected = input();
        rejected.setVexImportMode(ImportMode.REJECT);
        rejected.setIssuerClass(IssuerClass.SELF);
        rejected.setUserIssuerClassOverride(IssuerClass.VENDOR);
        assertFalse(run(rejected).isBoundExceeded(), "REJECT, SELF overridden by VENDOR");

        VexImportInput staged = input();
        staged.setVexImportMode(ImportMode.STAGE);
        staged.setIssuerClass(IssuerClass.SELF);
        staged.setUserIssuerClassOverride(IssuerClass.THIRD_PARTY);
        assertTrue(run(staged).isBoundExceeded(), "STAGE, SELF overridden by THIRD_PARTY");
    }

    /** What the parser reports reaches the result of an import the plan lets through, and no more. */
    @Test
    void anImportKeepsWhatTheParserReports() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1));
        parse(statement(1), 2, List.of("bad one", "bad two"));

        VexImportResult r = run();

        assertFalse(r.isBoundExceeded());
        assertEquals(3, r.getStatementsTotal());
        assertEquals(2, r.getStatementsErrored());
        assertEquals(List.of("bad one", "bad two"), r.getErrorMessages());
        assertEquals(1, r.getProposalsCreated());
    }

    /** A refused document reports none of what the parser found: every count 0 and the one message. */
    @Test
    void aRefusalReportsNothingOfTheParser() throws RelizaException {
        limit("maxProposals", 2L);
        for (int i = 0; i < 5; i++) targetsOf.put("pkg:npm/p" + i + "@1.0.0", List.of(T1));
        parse(statement(5), 2, List.of("bad one", "bad two"));

        VexImportResult r = run();

        assertRefused(r);
        assertEquals(0, r.getStatementsTotal());
        assertEquals(0, r.getStatementsErrored());
        assertTrue(r.getCreatedProposalUuids().isEmpty());
    }

    /** An import that is not refused is not flagged. */
    @Test
    void anImportThatIsNotRefusedIsNotFlagged() throws RelizaException {
        targetsOf.put("pkg:npm/p0@1.0.0", List.of(T1));
        parse(statement(1));

        VexImportResult r = run();

        assertFalse(r.isBoundExceeded());
        assertEquals(List.of(), r.getErrorMessages());
    }
}
