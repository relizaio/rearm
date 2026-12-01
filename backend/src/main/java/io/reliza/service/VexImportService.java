/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.FindingType;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;
import io.reliza.model.LocationType;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceFormat;
import io.reliza.model.TrustAction;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VexTrustGate;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VexStatementProposalRepository.StatementTargetCount;
import lombok.extern.slf4j.Slf4j;

/**
 * Orchestrates the VEX import pipeline:
 *   parse (format-specific) -> match (PURL->releases->scope-targets) -> resolve verdict -> commit.
 *
 * Two public entry points:
 *   <ul>
 *     <li>{@link #dispatch} - the {@link ArtifactImportHandler} entry, called through
 *         {@link ArtifactImportRegistry} by both upload paths after a VEX artifact has been
 *         persisted; performs the B1 precondition guard, takes the issuer class from the
 *         upload's origin, decides the override and applies the uploading credential's
 *         authority (SAFE-1 REQ-102, REQ-103), then runs the pipeline.</li>
 *     <li>{@link #importPipeline} - pipeline entry for system importers that carry no
 *         credential (the supplier importer); it applies no credential check. Upload paths
 *         must go through {@link #dispatch}.</li>
 *   </ul>
 *
 * Pipeline shape:
 *   <pre>
 *   parser   = VexFormatParser registry by SourceFormat
 *   matches  = PurlScopeMatcher -> PurlReleaseResolver + ScopeTargetResolver
 *   verdict  = ImportVerdictResolver  (gate + user-mode + conflict guard)
 *   commit   = VexStatementProposalService (createProposal + accept on AUTO_ACCEPT)
 *   </pre>
 */
@Slf4j
@Service
public class VexImportService implements ArtifactImportHandler {

    @Autowired OpenVexParser openVexParser;
    @Autowired CdxVexParser cdxVexParser;
    @Autowired PurlScopeMatcher matcher;
    @Autowired ImportVerdictResolver verdictResolver;
    @Autowired VexStatementProposalService proposalService;
    @Autowired SbomComponentService sbomComponentService;
    @Autowired VulnAnalysisService vulnAnalysisService;
    @Autowired VulnerabilityRecordService vulnerabilityRecordService;
    @Autowired VexStatementProposalRepository proposalRepository;

    /**
     * The one message of a document the plan refuses. It carries no text of the document and no
     * number.
     */
    public static final String BOUND_EXCEEDED_MESSAGE =
        "VEX import: the statements of this document name more products than one import takes; nothing was imported";

    /** At most this many statement hashes go into one read of the rows an artifact already holds. */
    static final int STORED_COUNT_BATCH = 1000;

    /** What a dedupe read of one row is counted for beyond its statement's text: the rest of the row. */
    static final long ROW_OVERHEAD_CHARS = 1000L;

    /** A group opens when its candidates plus the rows the artifact holds at its target reach this. */
    static final long OPENED_GROUP_ROWS = 3L;

    /** Proposals of the opened statements one import may make. */
    @Value("${relizaprops.vexImport.maxProposals:5000}")
    private long maxProposals = 5000L;

    /** Characters of statement text the proposals of the opened statements may store in one import. */
    @Value("${relizaprops.vexImport.maxProposalChars:16000000}")
    private long maxProposalChars = 16_000_000L;

    /** Characters of row text the dedupe may read for the opened statements in one import. */
    @Value("${relizaprops.vexImport.maxDedupeReadChars:16000000000}")
    private long maxDedupeReadChars = 16_000_000_000L;

    /** The three limits of the plan; a refusal names the one its sum went above. */
    enum ImportBound { MAX_PROPOSALS, MAX_PROPOSAL_CHARS, MAX_DEDUPE_READ_CHARS }

    @Override
    public ArtifactType type() {
        return ArtifactType.VEX;
    }

    /**
     * Pre-upload precondition: the release must already have SBOM inventory or the VEX has
     * nothing to match against. Called through {@link ArtifactImportRegistry} before artifact
     * persistence so a precondition failure fails loud without an orphan file.
     */
    @Override
    public void verifyPreconditions(ReleaseData rd) throws RelizaException {
        if (rd != null && !sbomComponentService.releaseHasSbomComponents(rd.getUuid(), rd.getOrg())) {
            throw new RelizaException(
                "Cannot import VEX: release has no SBOM components yet. "
                + "Upload an SBOM/BOM artifact for this release first, then re-upload the VEX.");
        }
    }

    /**
     * Entry point from the artifact-upload path. The VEX artifact has just been persisted;
     * this method takes the issuer class from the upload's origin (SAFE-1 REQ-104), decides the
     * issuer override (REQ-103) and runs the pipeline with the uploading credential's authority
     * (REQ-102): a statement takes effect only where that authority holds Finding Analysis write
     * at the import's target, otherwise it stages with NO_FINDING_ANALYSIS_WRITE. Re-runs the
     * precondition guard defensively ({@link ArtifactImportRegistry} already calls
     * {@link #verifyPreconditions} pre-upload). Returns the summary the registry stores.
     *
     * <p>REQUIRES_NEW: the programmatic upload path runs this dispatch from inside
     * {@code ReleaseService.processReleaseArtifacts(@Transactional)} and catches/logs
     * dispatch failures so they don't fail the upload. Without REQUIRES_NEW any failure
     * inside the pipeline poisons the outer tx with rollbackOnly, and the catch-and-log
     * pattern silently becomes "the upload rolls back too". Putting the new-tx boundary
     * at this method (the externally-proxied entry point) ensures the AOP proxy actually
     * creates the new tx -- an annotation on the internal {@link #importPipeline} alone
     * would be bypassed by the same-class call here.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ImportSummary dispatch(
            UUID artifactUuid, ArtifactDto artDto, ReleaseData rd, ImportOrigin origin,
            byte[] content, ImportAuthority authority, WhoUpdated wu) throws RelizaException {

        verifyPreconditions(rd);

        SourceFormat format = (artDto.getBomFormat() == BomFormat.CYCLONEDX)
            ? SourceFormat.CDX_VEX
            : SourceFormat.OPENVEX;
        ImportAuthority credentialAuthority = authority != null ? authority : ImportAuthority.NONE;
        IssuerClass bindingIssuer = origin != null ? origin.bindingIssuer() : IssuerClass.THIRD_PARTY;
        AnalysisScope scope = artDto.getImportScope() != null ? artDto.getImportScope() : AnalysisScope.COMPONENT;

        VexImportInput input = new VexImportInput();
        input.setOrg(rd.getOrg());
        input.setSourceArtifact(artifactUuid);
        input.setContent(new String(content, StandardCharsets.UTF_8));
        input.setFormat(format);
        input.setIssuerClass(bindingIssuer);
        input.setRestrictToRelease(rd.getUuid());
        input.setVexScope(scope);
        input.setVexImportMode(artDto.getImportMode() != null ? artDto.getImportMode() : ImportMode.AUTO_ACCEPT);
        input.setUserIssuerClassOverride(artDto.getUserIssuerClassOverride());
        input.setNote(artDto.getDisplayIdentifier());

        boolean fawAtTarget = credentialAuthority.holdsFindingAnalysisWrite(ImportTarget.of(scope, rd));
        ImportIssuerPolicy.IssuerDecision decision = ImportIssuerPolicy.decide(
            bindingIssuer, input.getUserIssuerClassOverride(), fawAtTarget);
        PipelineAuthority pa = new PipelineAuthority(decision.effective(), true, fawAtTarget,
            decision.outcome(), credentialAuthority.credential());

        VexImportResult result = runPipeline(input, pa, wu);
        if (decision.outcome() == ImportOverrideOutcome.IGNORED) {
            // First, so the error-message cap never drops it.
            result.getErrorMessages().add(0, "Issuer override " + input.getUserIssuerClassOverride()
                + " ignored: raising trust needs Finding Analysis write at the " + scope
                + " scope; the upload's own class " + bindingIssuer + " was used");
        }
        log.info("VEX import outcome - artifact={} release={} format={} authority={} fawAtTarget={} issuerClass={} override={} scope={} total={} created={} autoAccepted={} autoRejected={} unmatched={} errored={}{}",
            artifactUuid, rd.getUuid(), format, credentialAuthority.describe(), fawAtTarget,
            decision.effective(), decision.outcome(), scope,
            result.getStatementsTotal(), result.getProposalsCreated(),
            result.getProposalsAutoAccepted(), result.getProposalsAutoRejected(),
            result.getStatementsUnmatched(), result.getStatementsErrored(),
            result.getErrorMessages().isEmpty() ? "" : " errors=" + result.getErrorMessages());
        return ImportSummary.fromResult(result);
    }

    /**
     * For system importers that carry no credential (the supplier importer, whose mode was chosen
     * when its source was configured): applies no credential check, and an issuer override in
     * {@code input} replaces the issuer class unconditionally. The data rules (REQ-105 unmatched ORG,
     * REQ-106 same-scope conflict, REQ-107 severity change) apply here too. Upload paths must go
     * through {@link #dispatch}, which applies REQ-102.
     *
     * <p>Joins the caller's transaction.
     */
    @Transactional
    public VexImportResult importPipeline(VexImportInput input, WhoUpdated wu) throws RelizaException {
        IssuerClass effective = input.getUserIssuerClassOverride() != null
            ? input.getUserIssuerClassOverride()
            : input.getIssuerClass();
        return runPipeline(input, new PipelineAuthority(effective, false, true, ImportOverrideOutcome.NONE,
            ImportCredential.NONE), wu);
    }

    /**
     * What the pipeline runs with: the decided issuer class; whether a credential was checked (false
     * on {@link #importPipeline}); whether it holds Finding Analysis write at the import's target;
     * what became of the override; and the credential recorded on auto-accepted proposals.
     */
    private record PipelineAuthority(IssuerClass effectiveIssuer, boolean credentialChecked, boolean fawAtTarget,
            ImportOverrideOutcome overrideOutcome, ImportCredential credential) {}

    private VexImportResult runPipeline(VexImportInput input, PipelineAuthority pa, WhoUpdated wu) throws RelizaException {
        if (input.getOrg() == null) throw new RelizaException("VEX import: org is required");
        if (input.getSourceArtifact() == null) throw new RelizaException("VEX import: sourceArtifact is required");
        if (input.getContent() == null || input.getContent().isBlank())
            throw new RelizaException("VEX import: content is required");
        if (input.getFormat() == null)
            throw new RelizaException("VEX import: format is required");

        VexImportResult result = new VexImportResult();
        result.setSourceArtifact(input.getSourceArtifact());
        result.setCreatedProposalUuids(new LinkedList<>());
        result.setErrorMessages(new LinkedList<>());
        result.setOverrideOutcome(pa.overrideOutcome());

        VexFormatParser parser = parserFor(input.getFormat());
        VexParseResult parsed = parser.parse(input.getContent());
        if (parsed.docError() != null) {
            result.getErrorMessages().add(parsed.docError());
            return result;
        }

        Optional<List<PlannedEntry>> planned = plan(parsed.entries(), input, pa.effectiveIssuer());
        if (planned.isEmpty()) {
            result.setBoundExceeded(true);
            result.getErrorMessages().add(BOUND_EXCEEDED_MESSAGE);
            return result;
        }

        result.setStatementsTotal(parsed.entries().size() + parsed.invalidStatements());
        result.setStatementsErrored(parsed.invalidStatements());
        result.getErrorMessages().addAll(parsed.errorMessages());

        for (PlannedEntry pe : planned.get()) {
            VexParseEntry entry = pe.entry();
            try {
                processStatement(entry, pe.matchesByReference(), input, pa, wu, result);
            } catch (RelizaException e) {
                String findingId = entry.statement() != null ? entry.statement().vulnerabilityId() : "?";
                log.warn("VEX import: statement {} on {} failed and was skipped: {}",
                    findingId, input.getSourceArtifact(), e.getMessage());
                result.setStatementsErrored(result.getStatementsErrored() + 1);
                result.getErrorMessages().add(findingId + ": " + e.getMessage());
            }
        }
        return result;
    }

    /** One parsed entry and the matches of each of its references, in the statement's order. */
    private record PlannedEntry(VexParseEntry entry, List<List<MatchCandidate>> matchesByReference) {}

    /** One statement at one target, keyed as the stored rows read it (scope name, scope uuid text). */
    private record GroupKey(String hash, String scope, String scopeUuid) {}

    /** What the plan knows of one statement hash while it matches. */
    private static final class HashTally {
        /** The statement's text length in characters (s). */
        final long chars;
        /** The document's candidates with this hash at any target (n). */
        long candidates;
        /** The candidates of this hash in groups that have reached three candidates. */
        long openedCandidates;

        HashTally(long chars) {
            this.chars = chars;
        }
    }

    /**
     * One of the plan's three sums. An overflow marks it above every limit, Long.MAX_VALUE included.
     */
    private static final class Sum {
        private long value;
        private boolean overflowed;

        void add(LongSupplier term) {
            if (overflowed) return;
            try {
                value = Math.addExact(value, term.getAsLong());
            } catch (ArithmeticException e) {
                overflowed = true;
            }
        }

        boolean above(long limit) {
            return overflowed || value > limit;
        }

        String shown() {
            return overflowed ? "overflow" : Long.toString(value);
        }
    }

    /** The three sums over the opened groups. */
    private static final class Sums {
        final Sum proposals = new Sum();
        final Sum proposalChars = new Sum();
        final Sum dedupeReadChars = new Sum();
    }

    /**
     * Plans the import before it writes: matches every reference once, in the document's order,
     * and decides whether the statements the per-location dedupe opens fit the three limits. A
     * group is one statement hash at one target; it is opened when its candidates in this document
     * (c) plus the rows the artifact already holds at that target (e) reach three, which is exactly
     * where a dedupe keyed without the location could not proceed. Over the opened groups the plan
     * sums c, c x s and c x (n + h) x (s + 1,000), where s is the statement's text length, n its
     * candidates in this document at any target and h the rows the artifact holds for it at any
     * target, and refuses the document when a sum is above its limit. While matching it keeps the
     * same sums over the groups with three candidates and e = h = 0, lower bounds that only grow,
     * and stops at the first candidate that takes one above its limit.
     *
     * @return the matches of every entry, or empty when the document is refused; nothing is
     *         written either way
     */
    private Optional<List<PlannedEntry>> plan(List<VexParseEntry> entries, VexImportInput input,
                                              IssuerClass effectiveIssuerClass) {
        List<PlannedEntry> planned = new ArrayList<>(entries.size());
        Map<GroupKey, Long> groupCandidates = new LinkedHashMap<>();
        Map<String, HashTally> tallies = new HashMap<>();
        Sums early = new Sums();
        for (VexParseEntry entry : entries) {
            CdxVexStatement stmt = entry.statement();
            // applyVerdict creates nothing for REJECT, and nothing after resolve turns a verdict
            // into or out of REJECT, so a rejected statement has no candidates.
            boolean creates = verdictResolver.resolve(
                effectiveIssuerClass, stmt.state(), input.getVexImportMode()).action() != TrustAction.REJECT;
            String hash = null;
            HashTally tally = null;
            List<List<MatchCandidate>> byReference = new ArrayList<>(stmt.productPurls().size());
            for (String productPurl : stmt.productPurls()) {
                List<MatchCandidate> matches = matcher.match(
                    input.getOrg(), productPurl,
                    input.getVexScope(), input.getRestrictToRelease());
                byReference.add(matches);
                if (!creates) continue;
                for (MatchCandidate mc : matches) {
                    if (hash == null) {
                        hash = Utils.sha256Hex(stmt.rawJson());
                        tally = tallies.computeIfAbsent(hash, h -> new HashTally(textLength(stmt)));
                    }
                    if (addCandidate(groupCandidates, tally, new GroupKey(hash, mc.scope().name(),
                            String.valueOf(mc.scopeUuid())), early)) {
                        logRefusal(input, early);
                        return Optional.empty();
                    }
                }
            }
            planned.add(new PlannedEntry(entry, byReference));
        }
        if (groupCandidates.isEmpty()) return Optional.of(planned);

        Map<GroupKey, Long> stored = storedRows(input, tallies.keySet());
        Map<String, Long> storedByHash = new HashMap<>();
        stored.forEach((k, n) -> storedByHash.merge(k.hash(), n, Long::sum));
        Sums sums = new Sums();
        for (Map.Entry<GroupKey, Long> g : groupCandidates.entrySet()) {
            long c = g.getValue();
            long e = stored.getOrDefault(g.getKey(), 0L);
            // Opened when c + e is three or more; written so that no stored count overflows it.
            if (e < OPENED_GROUP_ROWS - c) continue;
            HashTally t = tallies.get(g.getKey().hash());
            long h = storedByHash.getOrDefault(g.getKey().hash(), 0L);
            sums.proposals.add(() -> c);
            sums.proposalChars.add(() -> Math.multiplyExact(c, t.chars));
            sums.dedupeReadChars.add(() -> Math.multiplyExact(Math.multiplyExact(c, Math.addExact(t.candidates, h)),
                Math.addExact(t.chars, ROW_OVERHEAD_CHARS)));
        }
        if (firstAbove(sums) != null) {
            logRefusal(input, sums);
            return Optional.empty();
        }
        return Optional.of(planned);
    }

    /**
     * Counts one candidate into its group and the lower bounds of the sums (e = h = 0, groups with
     * three candidates or more). Returns true when a lower bound is then above its limit.
     */
    private boolean addCandidate(Map<GroupKey, Long> groupCandidates, HashTally tally, GroupKey key, Sums early) {
        long c = groupCandidates.merge(key, 1L, Long::sum);
        long openedBefore = tally.openedCandidates;
        tally.candidates++;
        long opened = c == OPENED_GROUP_ROWS ? OPENED_GROUP_ROWS : (c > OPENED_GROUP_ROWS ? 1L : 0L);
        tally.openedCandidates += opened;
        long n = tally.candidates;
        early.proposals.add(() -> opened);
        early.proposalChars.add(() -> Math.multiplyExact(opened, tally.chars));
        // The hash's term is openedCandidates x n x (s + 1,000); with n one higher and
        // openedCandidates higher by opened, it grows by (openedBefore + opened x n) x (s + 1,000).
        early.dedupeReadChars.add(() -> Math.multiplyExact(
            Math.addExact(openedBefore, Math.multiplyExact(opened, n)),
            Math.addExact(tally.chars, ROW_OVERHEAD_CHARS)));
        return firstAbove(early) != null;
    }

    private static long textLength(CdxVexStatement stmt) {
        return stmt.rawJson() == null ? 0L : stmt.rawJson().length();
    }

    /** The first limit whose sum is above it, in the order proposals, text, reads; null when none. */
    private ImportBound firstAbove(Sums sums) {
        if (sums.proposals.above(maxProposals)) return ImportBound.MAX_PROPOSALS;
        if (sums.proposalChars.above(maxProposalChars)) return ImportBound.MAX_PROPOSAL_CHARS;
        if (sums.dedupeReadChars.above(maxDedupeReadChars)) return ImportBound.MAX_DEDUPE_READ_CHARS;
        return null;
    }

    private void logRefusal(VexImportInput input, Sums sums) {
        ImportBound bound = firstAbove(sums);
        Sum sum = switch (bound) {
            case MAX_PROPOSALS -> sums.proposals;
            case MAX_PROPOSAL_CHARS -> sums.proposalChars;
            case MAX_DEDUPE_READ_CHARS -> sums.dedupeReadChars;
        };
        long limit = switch (bound) {
            case MAX_PROPOSALS -> maxProposals;
            case MAX_PROPOSAL_CHARS -> maxProposalChars;
            case MAX_DEDUPE_READ_CHARS -> maxDedupeReadChars;
        };
        log.warn("VEX import of artifact {} refused, nothing written: {} sum {} is above its limit {}",
            input.getSourceArtifact(), bound, sum.shown(), limit);
    }

    /**
     * The rows the artifact already holds per (statement hash, target), whatever their status and
     * location, for the given hashes; at most {@link #STORED_COUNT_BATCH} hashes a read.
     */
    private Map<GroupKey, Long> storedRows(VexImportInput input, Set<String> hashes) {
        Map<GroupKey, Long> stored = new HashMap<>();
        List<String> all = new ArrayList<>(new LinkedHashSet<>(hashes));
        for (int from = 0; from < all.size(); from += STORED_COUNT_BATCH) {
            String[] batch = all.subList(from, Math.min(all.size(), from + STORED_COUNT_BATCH)).toArray(String[]::new);
            for (StatementTargetCount row : proposalRepository.countByStatementAndTarget(
                    input.getOrg().toString(), input.getSourceArtifact().toString(), batch)) {
                stored.merge(new GroupKey(row.getSourceStatementHash(), row.getScope(), row.getScopeUuid()),
                    row.getN(), Long::sum);
            }
        }
        return stored;
    }

    /**
     * Per match candidate the verdict is decided in this order, each step only while the action is
     * still AUTO_ACCEPT (SAFE-1 3.5): gate x mode and the broader-scope guard, then the same-scope
     * guard (REQ-106), both in {@link ImportVerdictResolver}; then SEVERITY_MISSING and the severity
     * change (REQ-107); last the uploading credential's authority (REQ-102).
     */
    private void processStatement(VexParseEntry entry, List<List<MatchCandidate>> matchesByReference,
                                  VexImportInput input, PipelineAuthority pa, WhoUpdated wu,
                                  VexImportResult result) throws RelizaException {
        IssuerClass effectiveIssuerClass = pa.effectiveIssuer();
        CdxVexStatement stmt = entry.statement();
        boolean anyPurlMatched = false;
        for (int i = 0; i < stmt.productPurls().size(); i++) {
            String productPurl = stmt.productPurls().get(i);
            List<MatchCandidate> matches = matchesByReference.get(i);
            if (matches.isEmpty()) {
                continue;
            }
            anyPurlMatched = true;
            String location = Utils.minimizePurl(productPurl);
            String hash = Utils.sha256Hex(stmt.rawJson());
            // Depends only on (org, location, findingId, type) -- invariant across match candidates.
            List<VulnAnalysisData> existingRows = vulnAnalysisService
                .findByOrgAndLocationAndFindingIdAndType(
                    input.getOrg(), location, stmt.vulnerabilityId(), FindingType.VULNERABILITY);
            VulnerabilitySeverity resolvedSeverity = resolveSeverity(
                input.getOrg(), stmt.severity(), stmt.vulnerabilityId(), existingRows);
            boolean changesSeverity = changesSeverity(input.getOrg(), stmt, existingRows);
            for (MatchCandidate mc : matches) {
                VexStatementProposalData candidate = VexStatementProposalData.createVexStatementProposalData(
                    input.getOrg(), input.getSourceArtifact(), input.getFormat(), hash, stmt.rawJson(),
                    mc.scope(), mc.scopeUuid(),
                    location, productPurl, LocationType.PURL,
                    stmt.vulnerabilityId(), stmt.aliasIds(), FindingType.VULNERABILITY,
                    stmt.state(), stmt.justification(), stmt.details(), resolvedSeverity,
                    stmt.responses(), stmt.recommendation(), stmt.workaround(),
                    entry.translationNotes(),
                    effectiveIssuerClass, input.getVexImportMode(), input.getUserIssuerClassOverride());

                ImportVerdictResolver.Verdict verdict = verdictResolver.resolveWithConflictCheck(
                    effectiveIssuerClass, stmt.state(), input.getVexImportMode(),
                    mc.scope(), mc.scopeUuid(), existingRows);

                TrustAction finalAction = verdict.action();
                String finalReason = verdict.demotionReason();
                if (finalAction == TrustAction.AUTO_ACCEPT && resolvedSeverity == null) {
                    finalAction = TrustAction.STAGE;
                    finalReason = appendReason(finalReason, ImportDemotionReason.SEVERITY_MISSING);
                }
                // REQ-107: a statement-supplied severity takes effect only where a suppressing state
                // would, that is for SELF.
                if (finalAction == TrustAction.AUTO_ACCEPT && changesSeverity
                        && VexTrustGate.defaultAction(effectiveIssuerClass, AnalysisState.NOT_AFFECTED) != TrustAction.AUTO_ACCEPT) {
                    finalAction = TrustAction.STAGE;
                    finalReason = appendReason(finalReason, ImportDemotionReason.SEVERITY_CHANGE);
                }
                // REQ-102: on an upload, effect needs Finding Analysis write at the import's target.
                if (finalAction == TrustAction.AUTO_ACCEPT && pa.credentialChecked() && !pa.fawAtTarget()) {
                    finalAction = TrustAction.STAGE;
                    finalReason = appendReason(finalReason, ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE);
                }
                candidate.setDemotionReason(finalReason);

                applyVerdict(candidate, finalAction, pa.credential(), wu, result);
            }
        }
        if (!anyPurlMatched) {
            result.setStatementsUnmatched(result.getStatementsUnmatched() + 1);
        }
    }

    private static String appendReason(String reasons, ImportDemotionReason reason) {
        return reasons == null ? reason.name() : reasons + ImportDemotionReason.SEPARATOR + reason.name();
    }

    /**
     * REQ-107: the statement carries a severity that differs from the one the finding would get
     * without it. A null baseline is not a change (nothing is re-rated). Package-private for
     * {@code VexImportServiceTest}.
     */
    boolean changesSeverity(UUID org, CdxVexStatement stmt, List<VulnAnalysisData> existingRows) {
        if (stmt.severity() == null) return false;
        VulnerabilitySeverity baseline = resolveSeverity(org, null, stmt.vulnerabilityId(), existingRows);
        return baseline != null && baseline != stmt.severity();
    }

    /**
     * Severity resolution chain: parser-supplied -> existing FindingAnalysis rows (most-specific
     * scope first) -> canonical VulnerabilityRecord by alias. Returns null if all sources are
     * empty; the caller demotes AUTO_ACCEPT to STAGE in that case.
     *
     * <p>Package-private for {@code VexImportServiceTest}.
     */
    VulnerabilitySeverity resolveSeverity(UUID org, VulnerabilitySeverity fromStatement,
                                                  String findingId,
                                                  List<VulnAnalysisData> existingRows) {
        if (fromStatement != null) return fromStatement;
        if (existingRows != null && !existingRows.isEmpty()) {
            VulnerabilitySeverity fromAnalysis = existingRows.stream()
                .sorted((a, b) -> Integer.compare(scopeRank(a.getScope()), scopeRank(b.getScope())))
                .map(VulnAnalysisData::getSeverity)
                .filter(s -> s != null)
                .findFirst()
                .orElse(null);
            if (fromAnalysis != null) return fromAnalysis;
        }
        if (findingId != null) {
            return vulnerabilityRecordService.getByAlias(org, findingId)
                .map(VulnerabilityRecordData::getSeverity)
                .orElse(null);
        }
        return null;
    }

    private static int scopeRank(AnalysisScope s) {
        if (s == null) return 99;
        return switch (s) {
            case RELEASE -> 1;
            case BRANCH -> 2;
            case COMPONENT -> 3;
            case ORG -> 4;
            case RESOURCE_GROUP -> 5;
        };
    }

    private void applyVerdict(VexStatementProposalData candidate, TrustAction action,
                              ImportCredential credential, WhoUpdated wu,
                              VexImportResult result) throws RelizaException {
        switch (action) {
            case REJECT -> {
                result.setProposalsAutoRejected(result.getProposalsAutoRejected() + 1);
                log.info("VEX import REJECTed statement for {} on {}",
                    candidate.getFindingId(), candidate.getScopeUuid());
            }
            case STAGE -> {
                VexStatementProposalData created = proposalService.createProposal(candidate, wu);
                result.setProposalsCreated(result.getProposalsCreated() + 1);
                result.getCreatedProposalUuids().add(created.getUuid());
                if (candidate.getDemotionReason() != null) {
                    result.setProposalsDemoted(result.getProposalsDemoted() + 1);
                    result.getDemotionReasons().merge(candidate.getDemotionReason(), 1, Integer::sum);
                }
            }
            case AUTO_ACCEPT -> {
                VexStatementProposalData created = proposalService.createProposal(candidate, wu);
                result.getCreatedProposalUuids().add(created.getUuid());
                // REQ-115: the accepted proposal records the credential that accepted it.
                VexStatementProposalData accepted = proposalService.accept(created.getUuid(), null,
                    VexProposalAcceptedVia.IMPORT, credential, wu);
                result.setProposalsAutoAccepted(result.getProposalsAutoAccepted() + 1);
                if (accepted.getMitigationAttestation() != null) {
                    // Conditional claim -- the VulnAnalysis write is deferred until the
                    // mitigation is attested. Count it so the import outcome can say so
                    // instead of looking like a silently ignored statement.
                    result.setAttestationsDeferred(result.getAttestationsDeferred() + 1);
                }
            }
        }
    }

    private VexFormatParser parserFor(SourceFormat format) throws RelizaException {
        return switch (format) {
            case OPENVEX -> openVexParser;
            case CDX_VEX -> cdxVexParser;
            default -> throw new RelizaException("Unsupported VEX format: " + format);
        };
    }
}
