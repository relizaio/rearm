/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import tools.jackson.databind.JsonNode;

import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.AssessmentCompleteness;
import io.reliza.model.AssessmentGap;
import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ResolvedFinding;
import io.reliza.model.SupportTextBounds;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskLevel;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.StoredIn;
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
import io.reliza.model.UncontrolledRisks;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VexTrustGate;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.VulnerabilityRecordData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.CdxVexParseResult;
import io.reliza.model.dto.OpenVexParseResult;
import io.reliza.model.dto.OpenVexStatement;
import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityAliasDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportChange;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportCurrent;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportPreview;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRefReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRow;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRowRef;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportSkip;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportSkipReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatched;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedReason;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportUnmatchedRef;
import io.reliza.model.dto.StatementRef;
import io.reliza.model.dto.StatementRef.RefKind;
import io.reliza.model.dto.CdxVexStatement;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.model.dto.VexImportInput;
import io.reliza.model.dto.VexImportResult;
import io.reliza.model.dto.VexParseEntry;
import io.reliza.model.dto.VexParseResult;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportMethodSource;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportSeveritySource;
import io.reliza.repositories.VexStatementProposalRepository;
import io.reliza.repositories.VexStatementProposalRepository.StatementTargetCount;
import lombok.extern.slf4j.Slf4j;

/**
 * Orchestrates the VEX import pipeline:
 *   parse (format-specific) -> match (PURL->releases->scope-targets) -> resolve verdict -> commit.
 *
 * Four public entry points:
 *   <ul>
 *     <li>{@link #dispatch} - the {@link ArtifactImportHandler} entry, called through
 *         {@link ArtifactImportRegistry} by both artifact upload paths after a VEX artifact has been
 *         persisted; performs the B1 precondition guard, takes the issuer class from the
 *         upload's origin, decides the override and applies the uploading credential's
 *         authority (SAFE-1 REQ-102, REQ-103), then runs the pipeline.</li>
 *     <li>{@link #importPipeline} - pipeline entry for system importers that carry no
 *         credential (the supplier importer); it applies no credential check. Every artifact
 *         upload must reach {@link #dispatch} through
 *         {@code ArtifactImportRegistry.dispatchAndRecord}, as both upload paths do today: the
 *         manual one ({@code addArtifactManual}) and the programmatic one
 *         ({@code addArtifactProgrammatic}), for release, deliverable and source code entry
 *         artifacts alike. {@link #applyToRelease} is the one exception (below).</li>
 *     <li>{@link #preview} - the release VEX import preview (FDAW-211): parses and matches the
 *         file against the release's findings and writes nothing; the caller authorizes.</li>
 *     <li>{@link #applyToRelease} - the release VEX import apply (FDAW-211): stores the VEX on
 *         the release as a new artifact and applies the selected rows in one transaction; the
 *         caller authorizes before the file is read. It does not go through {@link #dispatch}:
 *         it matches the file itself and applies only the rows picked in the preview, where
 *         dispatch would run every statement of the file through the pipeline again.</li>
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

    /**
     * The default of the maxProposals property, stated once: this bean's limit and the entry-by-entry
     * fallback bound of {@link CdxVexParser} both read it.
     */
    static final long DEFAULT_MAX_PROPOSALS = 5000L;

    /** The placeholder of the maxProposals property with its default; a compile-time constant. */
    static final String MAX_PROPOSALS_PROPERTY =
        "${relizaprops.vexImport.maxProposals:" + DEFAULT_MAX_PROPOSALS + "}";

    /** Proposals of the opened statements one import may make. */
    @Value(MAX_PROPOSALS_PROPERTY)
    private long maxProposals = DEFAULT_MAX_PROPOSALS;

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
            result.getErrorMessages().isEmpty() ? "" : " errors=" + logLines(result.getErrorMessages()));
        return ImportSummary.fromResult(result);
    }

    /**
     * The summary lines as one log value (FDAW-232 3.2.1): the first {@link ImportSummary#MAX_ERROR_MESSAGES} lines,
     * each through {@link LogSafe#text}, joined with {@code ", "} inside brackets, then {@code " (+<n> more)"} when the
     * list is longer. A line may carry document text, so none is written as it is.
     */
    static String logLines(List<String> lines) {
        StringBuilder b = new StringBuilder("[");
        int shown = Math.min(lines.size(), ImportSummary.MAX_ERROR_MESSAGES);
        for (int i = 0; i < shown; i++) {
            if (i > 0) b.append(", ");
            b.append(LogSafe.text(lines.get(i)));
        }
        b.append(']');
        if (lines.size() > shown) b.append(" (+").append(lines.size() - shown).append(" more)");
        return b.toString();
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

        // FDAW-232 3.2 step 2: read once; a missing organization reads as null and requires nothing.
        OrganizationData od = getOrganizationService.getOrganizationData(input.getOrg()).orElse(null);

        UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
        for (PlannedEntry pe : planned.get()) {
            VexParseEntry entry = pe.entry();
            try {
                processStatement(entry, pe.matchesByReference(), input, pa, od, wu, result, memo);
            } catch (RelizaException e) {
                // FDAW-232 3.2.1: the id is document text; the summary shows it rendered, the log log-safe.
                String findingId = entry.statement() != null ? entry.statement().vulnerabilityId() : null;
                log.warn("VEX import: statement {} on {} failed and was skipped: {}",
                    findingId != null ? LogSafe.text(findingId) : "?", input.getSourceArtifact(), e.getMessage());
                result.setStatementsErrored(result.getStatementsErrored() + 1);
                result.getErrorMessages().add(CdxVexParser.shown(findingId, "?") + ": " + e.getMessage());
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
     * change (REQ-107); last the uploading credential's authority (REQ-102). After the chain, an AUTO_ACCEPT the
     * organization's {@code justificationMandatory} would refuse stages with JUSTIFICATION_REQUIRED (FDAW-232 3.2 step
     * 2). A statement whose free text breaks {@link #freeTextProblem} is refused before anything of it is stored
     * (FDAW-232 3.2 step 1).
     */
    private void processStatement(VexParseEntry entry, List<List<MatchCandidate>> matchesByReference,
                                  VexImportInput input, PipelineAuthority pa, OrganizationData od, WhoUpdated wu,
                                  VexImportResult result, UncontrolledCheckMemo memo) throws RelizaException {
        IssuerClass effectiveIssuerClass = pa.effectiveIssuer();
        CdxVexStatement stmt = entry.statement();
        // Depends only on the statement; its details are the text the proposal stores.
        AssessmentFrom assessed = assessmentFrom(stmt, effectiveIssuerClass, input.getDiscoveryMethod());
        boolean anyPurlMatched = false;
        for (int i = 0; i < stmt.productPurls().size(); i++) {
            String productPurl = stmt.productPurls().get(i);
            List<MatchCandidate> matches = matchesByReference.get(i);
            if (matches.isEmpty()) {
                continue;
            }
            if (!anyPurlMatched) {
                // Refuse, never strip: a cleaned text would be an untrue record of the document.
                String textProblem = freeTextProblem(assessed.details(), stmt.recommendation(), stmt.workaround());
                if (textProblem != null) throw new RelizaException(textProblem);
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
                    stmt.state(), stmt.justification(), assessed.details(), resolvedSeverity,
                    stmt.responses(), stmt.recommendation(), stmt.workaround(),
                    entry.translationNotes(),
                    effectiveIssuerClass, input.getVexImportMode(), input.getUserIssuerClassOverride(),
                    assessed.method(), assessed.riskLevel(), assessed.controls());

                ImportVerdictResolver.Verdict verdict = verdictChain(effectiveIssuerClass, stmt.state(),
                    input.getVexImportMode(), mc.scope(), mc.scopeUuid(), existingRows, resolvedSeverity,
                    changesSeverity, pa.credentialChecked(), pa.fawAtTarget(),
                    uncontrolledRiskCheck(memo, input.getOrg(), location, stmt.vulnerabilityId(), mc.scope(),
                        mc.scopeUuid(), stmt.state(), existingRows));
                verdict = justificationStep(verdict, od, stmt, storedJustification(existingRows, mc));
                candidate.setDemotionReason(verdict.demotionReason());

                // FDAW-227 3.8: an accepted statement writes the records 6b reads for its key.
                if (verdict.action() == TrustAction.AUTO_ACCEPT) memo.forget(location, stmt.vulnerabilityId());
                applyVerdict(candidate, verdict.action(), pa.credential(), wu, result);
            }
        }
        if (!anyPurlMatched) {
            result.setStatementsUnmatched(result.getStatementsUnmatched() + 1);
        }
    }

    /**
     * The verdict chain every VEX import path runs, in this order, each step only while the action is still
     * AUTO_ACCEPT (SAFE-1 3.5; FDAW-211 change 5 item 1 makes it one method the upload paths and the release import
     * share): gate x mode and the broader-scope guard, then the same-scope guard (REQ-106), both in
     * {@link ImportVerdictResolver}, then the uncontrolled risk guard (FDAW-227 3.8 step 6, 6b by
     * {@code releaseCheck}); then SEVERITY_MISSING and the severity change (REQ-107); last the credential's
     * authority (REQ-102). The demotion reason is the first demotion's name.
     */
    ImportVerdictResolver.Verdict verdictChain(IssuerClass effectiveIssuerClass, AnalysisState state, ImportMode mode,
            AnalysisScope scope, UUID scopeUuid, List<VulnAnalysisData> existingRows,
            VulnerabilitySeverity resolvedSeverity, boolean changesSeverity, boolean credentialChecked,
            boolean fawAtTarget, ImportVerdictResolver.UncontrolledRiskCheck releaseCheck) {
        ImportVerdictResolver.Verdict verdict = verdictResolver.resolveWithConflictCheck(
            effectiveIssuerClass, state, mode, scope, scopeUuid, existingRows, releaseCheck);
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
        if (finalAction == TrustAction.AUTO_ACCEPT && credentialChecked && !fawAtTarget) {
            finalAction = TrustAction.STAGE;
            finalReason = appendReason(finalReason, ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE);
        }
        return new ImportVerdictResolver.Verdict(finalAction, finalReason);
    }

    /**
     * FDAW-232 3.2 step 2, after {@link #verdictChain} and only while the action is still AUTO_ACCEPT: the organization
     * requires a justification for NOT_AFFECTED and neither the statement nor the record at the target has one, so the
     * statement stages with JUSTIFICATION_REQUIRED instead of writing an analysis the rule forbids.
     */
    static ImportVerdictResolver.Verdict justificationStep(ImportVerdictResolver.Verdict verdict, OrganizationData od,
            CdxVexStatement stmt, AnalysisJustification storedAtTarget) {
        if (verdict.action() != TrustAction.AUTO_ACCEPT || VulnAnalysisService.justificationRequiredProblem(
                od, stmt.state(), stmt.justification(), storedAtTarget) == null) {
            return verdict;
        }
        return new ImportVerdictResolver.Verdict(TrustAction.STAGE,
            appendReason(verdict.demotionReason(), ImportDemotionReason.JUSTIFICATION_REQUIRED));
    }

    /** The justification of the row of {@code existingRows} at the candidate's scope and scope uuid, else null. */
    private static AnalysisJustification storedJustification(List<VulnAnalysisData> existingRows, MatchCandidate mc) {
        if (existingRows == null) return null;
        for (VulnAnalysisData row : existingRows) {
            if (row.getScope() == mc.scope() && Objects.equals(row.getScopeUuid(), mc.scopeUuid())) {
                return row.getAnalysisJustification();
            }
        }
        return null;
    }

    /** What an import writes of a statement's details and typed assessment fields (FDAW-211 / FDAW-175 3.3). */
    record AssessmentFrom(String details, boolean suffixRemoved, DiscoveryMethod method,
            ReleaseVexImportMethodSource methodFrom, RiskLevel riskLevel, List<RiskControl> controls) {}

    /**
     * FDAW-211 / FDAW-175 3.3: for an effective issuer class SELF (the organisation's own earlier VEX), the
     * statement's stated discovery method, risk level and controls, and its details with ReARM's typed suffix taken
     * off ({@code ""} read as null); otherwise, and for a SELF statement that states no method, the method the
     * importing person chose ({@code chosen}, null on the upload and upstream paths), no risk level or controls (keep
     * what is stored) and the details whole.
     */
    static AssessmentFrom assessmentFrom(CdxVexStatement stmt, IssuerClass effectiveIssuerClass, DiscoveryMethod chosen) {
        boolean self = effectiveIssuerClass == IssuerClass.SELF;
        String details = stmt.details();
        boolean suffixRemoved = false;
        if (self && stmt.detailsWithoutSuffix() != null) {
            details = stmt.detailsWithoutSuffix().isEmpty() ? null : stmt.detailsWithoutSuffix();
            suffixRemoved = true;
        }
        DiscoveryMethod method;
        ReleaseVexImportMethodSource from;
        if (self && stmt.statedDiscoveryMethod() != null) {
            method = stmt.statedDiscoveryMethod();
            from = ReleaseVexImportMethodSource.STATEMENT;
        } else if (chosen != null) {
            method = chosen;
            from = ReleaseVexImportMethodSource.IMPORT;
        } else {
            method = null;
            from = ReleaseVexImportMethodSource.NONE;
        }
        return new AssessmentFrom(details, suffixRemoved, method, from,
            self ? stmt.statedRiskLevel() : null, self ? stmt.statedControls() : null);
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
        return resolveSeverity(org, fromStatement, findingId, existingRows, null);
    }

    /**
     * The chain with the matched finding's own severity (FDAW-211 / FDAW-175 3.2 step 7, F-6) after the analysis
     * rows and before the vulnerability record; a null or UNASSIGNED finding severity is skipped. The release import
     * passes it; the upload paths pass null.
     */
    VulnerabilitySeverity resolveSeverity(UUID org, VulnerabilitySeverity fromStatement, String findingId,
                                          List<VulnAnalysisData> existingRows, VulnerabilitySeverity findingSeverity) {
        return severityWithSource(org, fromStatement, findingId, existingRows, findingSeverity).severity();
    }

    /** A severity and the step of the chain that gave it. */
    record SeverityPick(VulnerabilitySeverity severity, ReleaseVexImportSeveritySource from) {}

    SeverityPick severityWithSource(UUID org, VulnerabilitySeverity fromStatement, String findingId,
                                    List<VulnAnalysisData> existingRows, VulnerabilitySeverity findingSeverity) {
        if (fromStatement != null) return new SeverityPick(fromStatement, ReleaseVexImportSeveritySource.STATEMENT);
        if (existingRows != null && !existingRows.isEmpty()) {
            VulnerabilitySeverity fromAnalysis = existingRows.stream()
                .sorted((a, b) -> Integer.compare(scopeRank(a.getScope()), scopeRank(b.getScope())))
                .map(VulnAnalysisData::getSeverity)
                .filter(s -> s != null)
                .findFirst()
                .orElse(null);
            if (fromAnalysis != null) return new SeverityPick(fromAnalysis, ReleaseVexImportSeveritySource.ANALYSIS);
        }
        if (findingSeverity != null && findingSeverity != VulnerabilitySeverity.UNASSIGNED) {
            return new SeverityPick(findingSeverity, ReleaseVexImportSeveritySource.FINDING);
        }
        if (findingId != null) {
            VulnerabilitySeverity fromRecord = vulnerabilityRecordService.getByAlias(org, findingId)
                .map(VulnerabilityRecordData::getSeverity)
                .orElse(null);
            if (fromRecord != null) return new SeverityPick(fromRecord, ReleaseVexImportSeveritySource.RECORD);
        }
        return new SeverityPick(null, ReleaseVexImportSeveritySource.NONE);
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
                    LogSafe.text(candidate.getFindingId()), candidate.getScopeUuid());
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

    // ---------------------------------------------------------------------------------------------
    // The release VEX import (FDAW-211 / FDAW-175 3.1 to 3.7): a preview per finding of one release,
    // and an apply of the rows the person keeps, through the proposal and accept path above.
    // ---------------------------------------------------------------------------------------------

    /** The bound on one free text of a release import row (3.2 step 7 (c), 3.6), per field, in chars. */
    public static final int MAX_STATEMENT_TEXT_CHARS = 20_000;

    /** Preview details are cut at this many characters (3.2 step 9); the stored text is not cut. */
    static final int PREVIEW_DETAILS_CHARS = 2048;

    static final String NOT_JSON_VEX_MESSAGE = "Only CycloneDX JSON VEX and OpenVEX JSON can be imported here";
    static final String OPENVEX_RELEASE_LEVEL_HINT =
        "This OpenVEX names a release, not its packages; import the CycloneDX VEX for per-package statements";
    static final String DIGEST_MISMATCH_MESSAGE = "The file differs from the one previewed; preview it again";
    static final String NO_ROWS_MESSAGE = "Select at least one row to apply";
    static final String TOO_MANY_ROWS_MESSAGE = "More rows were selected than one import takes";
    public static final String MODE_MESSAGE = "Mode must be AUTO_ACCEPT or STAGE";
    public static final String RESOURCE_GROUP_MESSAGE = "A VEX cannot be imported at the resource group scope";

    /** The release import's mode (3.1): AUTO_ACCEPT or STAGE, never REJECT; a missing mode is refused too. */
    public static void requireReleaseImportMode(ImportMode mode) throws RelizaException {
        if (mode != ImportMode.AUTO_ACCEPT && mode != ImportMode.STAGE) throw new RelizaException(MODE_MESSAGE);
    }

    /** The release import's scope (3.1): null is RELEASE; RESOURCE_GROUP refused. */
    public static AnalysisScope releaseImportScope(AnalysisScope scope) throws RelizaException {
        AnalysisScope s = scope != null ? scope : AnalysisScope.RELEASE;
        if (s == AnalysisScope.RESOURCE_GROUP) throw new RelizaException(RESOURCE_GROUP_MESSAGE);
        return s;
    }

    /** The largest file the release import reads (3.6); refused before parsing. */
    @Value("${relizaprops.vexImport.maxReleaseImportBytes:10485760}")
    private long maxReleaseImportBytes = 10L * 1024 * 1024;

    /** The largest file the release import reads, in bytes (3.6). */
    public long maxReleaseImportBytes() {
        return maxReleaseImportBytes;
    }

    /** The refusal of a file over {@link #maxReleaseImportBytes()}. */
    public String tooLargeMessage() {
        return "The VEX file is larger than " + (maxReleaseImportBytes / (1024 * 1024)) + " MB";
    }

    @Lazy @Autowired FindingAssessmentResolver findingAssessmentResolver;
    @Lazy @Autowired SharedReleaseService sharedReleaseService;
    @Lazy @Autowired GetOrganizationService getOrganizationService;
    @Lazy @Autowired GetComponentService getComponentService;
    @Lazy @Autowired ConditionalMitigationPredicate conditionalPredicate;
    @Lazy @Autowired ArtifactService artifactService;
    @Lazy @Autowired ReleaseService releaseService;

    /** The free texts refusal (c) checks, in its order. */
    private static final String FIELD_DETAILS = "details";
    private static final String FIELD_RECOMMENDATION = "recommendation";
    private static final String FIELD_WORKAROUND = "workaround";

    /** FDAW-227 3.8 6b at a call site: the pure gate first; the resolver is read only past it, once per memo key. */
    ImportVerdictResolver.UncontrolledRiskCheck uncontrolledRiskCheck(UncontrolledCheckMemo memo, UUID org,
            String location, String findingId, AnalysisScope scope, UUID scopeUuid, AnalysisState state,
            List<VulnAnalysisData> existingRows) {
        return () -> UncontrolledRisks.uncontrolledElsewhere(org, scope, scopeUuid, state, existingRows)
            && memo.answer(new UncontrolledCheckMemo.Key(location, findingId, scope, scopeUuid),
                () -> findingAssessmentResolver.wouldHideUncontrolledRisk(org, location, findingId, scope, scopeUuid,
                    state, existingRows));
    }

    /**
     * FDAW-227 3.8 6b, one per import run: shares one walk per key and slot, and bounds the walks of the run. Not
     * thread-safe; an import runs on one thread.
     */
    static final class UncontrolledCheckMemo {
        static final int MAX_SHADOW_WALKS_PER_IMPORT = 20;

        record Key(String location, String findingId, AnalysisScope scope, UUID scopeUuid) {}

        private final Map<Key, Boolean> answers = new HashMap<>();
        private int walks;

        /**
         * The cached answer for key; else, while walks < {@link #MAX_SHADOW_WALKS_PER_IMPORT}, runs walk once, counts
         * it and caches its answer; else true with no walk and nothing cached (fails closed, as the per-call bounds
         * do).
         */
        boolean answer(Key key, BooleanSupplier walk) {
            Boolean cached = answers.get(key);
            if (cached != null) return cached;
            if (walks >= MAX_SHADOW_WALKS_PER_IMPORT) return true;
            walks++;
            boolean a = walk.getAsBoolean();
            answers.put(key, a);
            return a;
        }

        /** Drops the entries of (location, findingId), every slot. */
        void forget(String location, String findingId) {
            answers.keySet().removeIf(k -> Objects.equals(k.location(), location)
                && Objects.equals(k.findingId(), findingId));
        }

        /** For tests. */
        int walks() {
            return walks;
        }
    }

    /** One statement, its translation notes and the release lines it gave a row for, while matching. */
    static final class RowPlan {
        CdxVexStatement stmt;
        List<String> notes;
        ResolvedFinding line;
        String findingKey;
        String productRef;
        String topProduct;
        String statementHash;
        Integer supersededBy;
        // Step 7.
        AssessmentFrom assessed;
        List<VulnAnalysisData> existingRows;
        VulnAnalysisData targetRecord;
        SeverityPick severity;
        /** The chain without the statement's rating: the same for every statement of the finding key. */
        SeverityPick baseline;
        boolean changesSeverity;
        ImportVerdictResolver.Verdict verdict;
        boolean needsAttestation;
        String refusal;
        Set<String> refusedFields = Set.of();
        AnalysisScope shadowedBy;
        List<AssessmentGap> gaps = List.of();
        ReleaseVexImportChange change;

        boolean winner() {
            return supersededBy == null;
        }
    }

    /** What {@link #matchRelease} found: steps 1 to 7 of 3.2, before the bound. */
    record MatchedRelease(SourceFormat format, int statementsTotal, List<String> errorMessages, List<RowPlan> rows,
            List<ReleaseVexImportUnmatched> unmatched, UncontrolledCheckMemo memo) {}

    /** Where a release import writes: the scope, its object, and the release it is bound to. */
    record ReleaseTarget(ReleaseData rd, AnalysisScope scope, UUID scopeUuid) {}

    /**
     * Parses and matches a VEX against the release's findings and returns the preview (3.2). Writes nothing: no
     * artifact, proposal, analysis, audit row or summary. The caller authorizes (Finding Analysis read on the
     * release).
     *
     * @param issuerClass the class the person picked, null for the default SELF (3.1, FDAW-211 change 5 item 2)
     * @param method the discovery method the person picked, may be null
     */
    @Transactional(readOnly = true)
    public ReleaseVexImportPreview preview(ReleaseData rd, byte[] content, AnalysisScope scope, IssuerClass issuerClass,
            DiscoveryMethod method) throws RelizaException {
        IssuerClass effective = releaseImportIssuer(issuerClass).effective();
        ReleaseTarget target = releaseTarget(rd, scope);
        MatchedRelease matched = matchRelease(target, content, effective, method);
        List<String> errors = new ArrayList<>(matched.errorMessages());
        List<RowPlan> winners = matched.rows().stream().filter(RowPlan::winner).toList();
        boolean exceeded = boundRows(winners) != null;
        List<ReleaseVexImportRow> rows = new ArrayList<>();
        if (exceeded) {
            errors.add(BOUND_EXCEEDED_MESSAGE);
        } else {
            // At most maxProposals rows (3.6). Every winner is listed (the bound holds them to maxProposals), so a
            // row apply can take is never left out; superseded rows fill what is left, in document order.
            long room = maxProposals - winners.size();
            int left = 0;
            for (RowPlan rp : matched.rows()) {
                if (!rp.winner() && room-- <= 0) {
                    left++;
                    continue;
                }
                rows.add(previewRow(rp, target.scope()));
            }
            if (left > 0) errors.add(left + " more entries are not listed");
        }
        List<ReleaseVexImportUnmatched> unmatched = matched.unmatched();
        if (unmatched.size() > maxProposals) {
            errors.add((unmatched.size() - maxProposals) + " more entries are not listed");
            unmatched = List.copyOf(unmatched.subList(0, (int) maxProposals));
        }
        if (errors.size() > ImportSummary.MAX_ERROR_MESSAGES) {
            errors = new ArrayList<>(errors.subList(0, ImportSummary.MAX_ERROR_MESSAGES));
        }
        return new ReleaseVexImportPreview(sha256Hex(content), matched.format(), matched.statementsTotal(), exceeded,
            List.copyOf(errors), List.copyOf(rows), unmatched);
    }

    /**
     * Stores the VEX on the release and applies the selected rows (3.5), in one transaction. The caller authorizes
     * (release write, and Finding Analysis write at the target through SAFE-1's {@link ImportAuthority}, FDAW-211
     * change 5 item 3) before the file is read.
     *
     * @param issuerClass the class the person picked, null for the default SELF
     * @param authority the applying user's import authority: its credential is recorded on every proposal this
     *        apply accepts (FDAW-211 change 5 item 4)
     * @param sbomAuthority the applying user's authority for the artifact upload
     * @param fileName the uploaded file's name, the artifact's display identifier
     */
    @Transactional
    public ReleaseVexImportResult applyToRelease(ReleaseData rd, byte[] content, String fileName, AnalysisScope scope,
            IssuerClass issuerClass, DiscoveryMethod method, ImportMode mode, String documentDigest,
            List<ReleaseVexImportRowRef> rows, ImportAuthority authority, SbomWriteAuthority sbomAuthority,
            WhoUpdated wu) throws RelizaException {
        // Step 1.
        if (content == null || documentDigest == null || !sha256Hex(content).equalsIgnoreCase(documentDigest)) {
            throw new RelizaException(DIGEST_MISMATCH_MESSAGE);
        }
        if (rows == null || rows.isEmpty()) throw new RelizaException(NO_ROWS_MESSAGE);
        if (rows.size() > maxProposals) throw new RelizaException(TOO_MANY_ROWS_MESSAGE);
        requireReleaseImportMode(mode);
        ImportIssuerPolicy.IssuerDecision decision = releaseImportIssuer(issuerClass);
        IssuerClass effective = decision.effective();
        ReleaseTarget target = releaseTarget(rd, scope);

        // Step 2: the same match, now, in this transaction.
        MatchedRelease matched = matchRelease(target, content, effective, method);
        Map<String, RowPlan> byRef = new HashMap<>();
        for (RowPlan rp : matched.rows()) byRef.put(rowKey(rp.stmt.statementIndex(), rp.findingKey), rp);
        List<ReleaseVexImportSkip> skipped = new ArrayList<>();
        Set<String> kept = new LinkedHashSet<>();
        for (ReleaseVexImportRowRef ref : rows) {
            String key = rowKey(ref.statementIndex(), ref.findingKey());
            if (kept.contains(key)) continue;
            RowPlan rp = byRef.get(key);
            if (rp == null || !rp.winner()) {
                skipped.add(new ReleaseVexImportSkip(ref.statementIndex(), ref.findingKey(),
                    ReleaseVexImportSkipReason.CHANGED_SINCE_PREVIEW, null));
            } else if (rp.refusal != null) {
                skipped.add(new ReleaseVexImportSkip(ref.statementIndex(), ref.findingKey(),
                    ReleaseVexImportSkipReason.REFUSED, rp.refusal));
            } else {
                kept.add(key);
            }
        }
        // Document order.
        List<RowPlan> keptRows = matched.rows().stream()
            .filter(rp -> kept.contains(rowKey(rp.stmt.statementIndex(), rp.findingKey)))
            .toList();
        if (boundRows(keptRows) != null) throw new RelizaException(BOUND_EXCEEDED_MESSAGE);

        // Step 3: the file, as uploaded, a new VEX artifact of the release; no dispatch.
        ComponentData cd = getComponentService.getComponentData(rd.getComponent())
            .orElseThrow(() -> new RelizaException("Component not found for release: " + rd.getUuid()));
        OrganizationData od = getOrganizationService.getOrganizationData(rd.getOrg())
            .orElseThrow(() -> new RelizaException("Organization not found for release: " + rd.getUuid()));
        String name = (fileName == null || fileName.isBlank()) ? "vex.json" : fileName;
        ArtifactDto artDto = ArtifactDto.builder()
            .org(rd.getOrg())
            .type(ArtifactType.VEX)
            .bomFormat(matched.format() == SourceFormat.CDX_VEX ? BomFormat.CYCLONEDX : null)
            .displayIdentifier(name)
            .storedIn(StoredIn.REARM) // FDAW-241: the uploaded VEX file is stored in ReARM
            .build();
        Resource resource = new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return name;
            }
        };
        UUID artifact = releaseService.uploadNewReleaseArtifact(artDto, resource, rd, cd, od, sbomAuthority, wu);

        // Step 4: each kept row, in document order, through the proposal and accept path.
        ImportAuthority applying = authority != null ? authority : ImportAuthority.NONE;
        VexImportResult result = new VexImportResult();
        result.setSourceArtifact(artifact);
        result.setCreatedProposalUuids(new LinkedList<>());
        result.setErrorMessages(new LinkedList<>());
        result.setOverrideOutcome(decision.outcome());
        result.setStatementsTotal(matched.statementsTotal());
        result.setStatementsUnmatched(matched.unmatched().size());
        int errored = 0;
        for (RowPlan rp : keptRows) {
            VexStatementProposalData candidate = candidateOf(rp, target, artifact, matched.format(), effective,
                issuerClass, mode);
            String rowLocation = Utils.minimizePurl(rp.line.finding().purl());
            ImportVerdictResolver.Verdict verdict = verdictChain(effective, rp.stmt.state(), mode, target.scope(),
                target.scopeUuid(), rp.existingRows, rp.severity.severity(), rp.changesSeverity, true, true,
                uncontrolledRiskCheck(matched.memo(), target.rd().getOrg(), rowLocation, rp.line.finding().vulnId(),
                    target.scope(), target.scopeUuid(), rp.stmt.state(), rp.existingRows));
            candidate.setDemotionReason(verdict.demotionReason());
            // FDAW-227 3.8: an accepted row writes the records 6b reads for its key.
            if (verdict.action() == TrustAction.AUTO_ACCEPT) {
                matched.memo().forget(rowLocation, rp.line.finding().vulnId());
            }
            try {
                applyVerdict(candidate, verdict.action(), applying.credential(), wu, result);
            } catch (RelizaException e) {
                errored++;
                log.warn("Release VEX import: row {} / {} on {} failed and was skipped: {}",
                    rp.stmt.statementIndex(), rp.findingKey, artifact, e.getMessage());
                result.getErrorMessages().add(rp.line.finding().vulnId() + ": " + e.getMessage());
            }
        }
        result.setStatementsErrored(errored);

        // Step 5: the summary, as for an uploaded VEX (FDAW-211 change 5 item 2: the issuer decision recorded).
        artifactService.saveArtifactImportSummary(artifact, ImportSummary.fromResult(result), wu);
        log.info("Release VEX import - artifact={} release={} format={} scope={} issuerClass={} override={} mode={} kept={} skipped={} autoAccepted={} staged={} errored={}",
            artifact, rd.getUuid(), matched.format(), target.scope(), effective, decision.outcome(), mode,
            keptRows.size(), skipped.size(), result.getProposalsAutoAccepted(), result.getProposalsCreated(), errored);
        List<String> errors = result.getErrorMessages();
        return new ReleaseVexImportResult(artifact,
            result.getProposalsAutoAccepted() - result.getAttestationsDeferred(),
            result.getProposalsCreated(), result.getAttestationsDeferred(), errored, List.copyOf(skipped),
            List.copyOf(errors.size() > ImportSummary.MAX_ERROR_MESSAGES
                ? errors.subList(0, ImportSummary.MAX_ERROR_MESSAGES) : errors));
    }

    /**
     * The issuer decision of the release import (FDAW-211 change 5 item 2): the release binding is SELF and apply
     * holds Finding Analysis write at the target, so a pick can only keep or lower trust; no pick is SELF.
     */
    static ImportIssuerPolicy.IssuerDecision releaseImportIssuer(IssuerClass issuerClass) {
        return ImportIssuerPolicy.decide(IssuerClass.SELF, issuerClass, true);
    }

    /** The scope's object, derived from the release (3.1); RESOURCE_GROUP refused; null scope is RELEASE. */
    static ReleaseTarget releaseTarget(ReleaseData rd, AnalysisScope scope) throws RelizaException {
        AnalysisScope s = releaseImportScope(scope);
        return new ReleaseTarget(rd, s, ImportTarget.of(s, rd).scopeUuid());
    }

    private static String rowKey(int statementIndex, String findingKey) {
        return statementIndex + "\n" + findingKey;
    }

    /** The proposal of one kept row (3.5 step 4), built as {@link #processStatement} builds one. */
    private VexStatementProposalData candidateOf(RowPlan rp, ReleaseTarget target, UUID artifact, SourceFormat format,
            IssuerClass effective, IssuerClass override, ImportMode mode) {
        String findingPurl = rp.line.finding().purl();
        String findingId = rp.line.finding().vulnId();
        List<String> aliases = new ArrayList<>(rp.stmt.aliasIds() != null ? rp.stmt.aliasIds() : List.of());
        if (rp.stmt.vulnerabilityId() != null && !rp.stmt.vulnerabilityId().equals(findingId)
                && !aliases.contains(rp.stmt.vulnerabilityId())) {
            aliases.add(rp.stmt.vulnerabilityId());
        }
        return VexStatementProposalData.createVexStatementProposalData(
            target.rd().getOrg(), artifact, format, rp.statementHash, rp.stmt.rawJson(),
            target.scope(), target.scopeUuid(),
            Utils.minimizePurl(findingPurl), findingPurl, LocationType.PURL,
            findingId, aliases, FindingType.VULNERABILITY,
            rp.stmt.state(), rp.stmt.justification(), rp.assessed.details(), rp.severity.severity(),
            rp.stmt.responses(), rp.stmt.recommendation(), rp.stmt.workaround(),
            rp.notes, effective, mode, override,
            rp.assessed.method(), rp.assessed.riskLevel(), rp.assessed.controls());
    }

    /**
     * Steps 1 to 7 of 3.2, shared by preview and apply: format, parse, the release's findings, each reference's
     * outcome, rows and unmatched statements, one statement per finding key, and per winning row the entry it would
     * write. Never calls {@link #plan}, the matcher or {@link #storedRows}; writes nothing.
     */
    MatchedRelease matchRelease(ReleaseTarget target, byte[] content, IssuerClass effective, DiscoveryMethod method)
            throws RelizaException {
        ReleaseData rd = target.rd();
        UncontrolledCheckMemo memo = new UncontrolledCheckMemo();
        // Step 1.
        if (content == null || content.length > maxReleaseImportBytes) {
            throw new RelizaException(tooLargeMessage());
        }
        SourceFormat format = formatOf(content);
        String json = new String(content, StandardCharsets.UTF_8);

        // Step 2.
        List<CdxVexStatement> statements = new ArrayList<>();
        List<List<String>> notes = new ArrayList<>();
        List<ReleaseVexImportUnmatched> unmatched = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int total;
        if (format == SourceFormat.CDX_VEX) {
            CdxVexParseResult raw = cdxVexParser.parseRaw(json);
            if (raw.docError() != null) {
                return new MatchedRelease(format, 0, List.of(raw.docError()), List.of(), List.of(), memo);
            }
            statements.addAll(raw.statements());
            notes.addAll(raw.translationNotes());
            for (CdxVexParseResult.SkippedEntry sk : raw.skipped()) {
                // FDAW-244 3.4: an entry the parser refused is an invalid statement with its reason.
                unmatched.add(sk.unreadable()
                    ? new ReleaseVexImportUnmatched(sk.index(), sk.id(),
                        ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, sk.unreadableReason(), List.of())
                    : new ReleaseVexImportUnmatched(sk.index(), sk.id(),
                        ReleaseVexImportUnmatchedReason.NO_ANALYSIS, null, List.of()));
            }
            total = raw.statements().size() + raw.skipped().size();
        } else {
            OpenVexParseResult raw = openVexParser.parseRaw(json);
            if (raw.docError() != null) {
                return new MatchedRelease(format, 0, List.of(raw.docError()), List.of(), List.of(), memo);
            }
            for (OpenVexStatement s : raw.valid()) {
                VexParseEntry e = openVexParser.toCanonicalEntry(s);
                statements.add(e.statement());
                notes.add(e.translationNotes());
            }
            for (OpenVexParseResult.InvalidStatement inv : raw.invalid()) {
                unmatched.add(new ReleaseVexImportUnmatched(inv.index(),
                    inv.statement() != null ? inv.statement().vulnerability() : null,
                    ReleaseVexImportUnmatchedReason.INVALID_STATEMENT, String.join("; ", inv.errors()), List.of()));
            }
            total = raw.valid().size() + raw.invalid().size();
        }

        // Step 3.
        List<ResolvedFinding> lines = findingAssessmentResolver.resolve(rd, null);
        ReleaseFindings findings = new ReleaseFindings(rd, lines);

        // Steps 4 and 5.
        List<RowPlan> rows = new ArrayList<>();
        boolean everyReferenceReleaseLevel = true;
        boolean anyReference = false;
        for (int i = 0; i < statements.size(); i++) {
            CdxVexStatement stmt = statements.get(i);
            List<String> stmtNotes = i < notes.size() ? notes.get(i) : List.of();
            Map<String, RowPlan> stmtRows = new LinkedHashMap<>();
            List<ReleaseVexImportUnmatchedRef> outcomes = new ArrayList<>();
            List<StatementRef> refs = stmt.references() != null ? stmt.references() : List.of();
            if (refs.isEmpty()) {
                outcomes.add(new ReleaseVexImportUnmatchedRef(null, null, ReleaseVexImportRefReason.NO_REFERENCE,
                    false));
                everyReferenceReleaseLevel = false;
            }
            for (StatementRef ref : refs) {
                anyReference = true;
                ReleaseVexImportRefReason reason = findings.releaseLevelOutcome(ref);
                if (reason == null) {
                    everyReferenceReleaseLevel = false;
                    if (ref.kind() == RefKind.BOM_LINK) {
                        reason = ReleaseVexImportRefReason.BOM_LINK;
                    } else if (ref.kind() != RefKind.PURL) {
                        reason = ReleaseVexImportRefReason.NO_PRODUCT_PURL;
                    } else if (!hasVersion(ref.ref())) {
                        reason = ReleaseVexImportRefReason.PRODUCT_WITHOUT_VERSION;
                    }
                }
                if (reason != null) {
                    outcomes.add(new ReleaseVexImportUnmatchedRef(ref.ref(), ref.topProduct(), reason, false));
                    continue;
                }
                List<ResolvedFinding> matchedLines = findings.matching(ref.ref(), stmt);
                if (matchedLines.isEmpty()) {
                    outcomes.add(new ReleaseVexImportUnmatchedRef(ref.ref(), ref.topProduct(),
                        ReleaseVexImportRefReason.NO_MATCHING_FINDING, findings.hasPackage(ref.ref())));
                    continue;
                }
                for (ResolvedFinding line : matchedLines) {
                    String key = ReleaseService.computeAnalysisKey(line.finding().purl(), line.finding().vulnId());
                    if (stmtRows.containsKey(key)) continue;
                    RowPlan rp = new RowPlan();
                    rp.stmt = stmt;
                    rp.notes = stmtNotes;
                    rp.line = line;
                    rp.findingKey = key;
                    rp.productRef = ref.ref();
                    rp.topProduct = ref.topProduct();
                    rp.statementHash = Utils.sha256Hex(stmt.rawJson());
                    stmtRows.put(key, rp);
                }
            }
            if (stmtRows.isEmpty()) {
                List<ReleaseVexImportUnmatchedRef> listed = outcomes.size() > BomLinkIndex.MAX_LINKS_PER_FINDING
                    ? outcomes.subList(0, BomLinkIndex.MAX_LINKS_PER_FINDING) : outcomes;
                if (outcomes.size() > listed.size()) {
                    errors.add((outcomes.size() - listed.size()) + " more entries are not listed");
                }
                unmatched.add(new ReleaseVexImportUnmatched(stmt.statementIndex(), stmt.vulnerabilityId(),
                    ReleaseVexImportUnmatchedReason.NO_REFERENCE_MATCHED, null, List.copyOf(listed)));
            } else {
                rows.addAll(stmtRows.values());
            }
        }
        unmatched.sort(Comparator.comparingInt(ReleaseVexImportUnmatched::statementIndex));
        if (format == SourceFormat.OPENVEX && rows.isEmpty() && anyReference && everyReferenceReleaseLevel) {
            errors.add(OPENVEX_RELEASE_LEVEL_HINT);
        }

        // Step 6: one statement per finding key.
        Map<String, RowPlan> winners = new LinkedHashMap<>();
        for (RowPlan rp : rows) {
            RowPlan held = winners.get(rp.findingKey);
            if (held == null || laterStatement(format, rp.stmt, held.stmt)) winners.put(rp.findingKey, rp);
        }
        for (RowPlan rp : rows) {
            RowPlan w = winners.get(rp.findingKey);
            if (w != rp) rp.supersededBy = w.stmt.statementIndex();
        }

        // Step 7, for the winners.
        OrganizationData od = getOrganizationService.getOrganizationData(rd.getOrg()).orElse(null);
        Map<String, FindingAssessmentResolver.Candidates> selfCandidates = findingAssessmentResolver.candidatesByKey(rd);
        Set<UUID> sourceReleases = new LinkedHashSet<>();
        for (ResolvedFinding l : lines) {
            if (l.sources() != null) l.sources().forEach(s -> sourceReleases.add(s.release()));
        }
        Map<UUID, Map<String, FindingAssessmentResolver.Candidates>> bySource =
            findingAssessmentResolver.sourceCandidates(rd, sourceReleases);
        // Only the winners are planned (FDAW-211 round 2, T-2): a superseded row cannot be checked and is never
        // bound or applied, so it costs no read; it takes what its winner read for the same finding key.
        for (RowPlan rp : winners.values()) {
            planRow(rp, target, effective, method, od, selfCandidates, bySource, memo);
        }
        for (RowPlan rp : rows) {
            if (!rp.winner()) describeSuperseded(rp, winners.get(rp.findingKey), target, effective, method, memo);
        }
        return new MatchedRelease(format, total, List.copyOf(errors), List.copyOf(rows), List.copyOf(unmatched),
            memo);
    }

    /** OpenVEX: the later timestamp wins (an absent one is the earliest), then the later position; CycloneDX: position. */
    private static boolean laterStatement(SourceFormat format, CdxVexStatement a, CdxVexStatement b) {
        if (format == SourceFormat.OPENVEX) {
            if (a.statedAt() != null && b.statedAt() == null) return true;
            if (a.statedAt() == null && b.statedAt() != null) return false;
            if (a.statedAt() != null) {
                int c = a.statedAt().toInstant().compareTo(b.statedAt().toInstant());
                if (c != 0) return c > 0;
            }
        }
        return a.statementIndex() > b.statementIndex();
    }

    /** Step 7 of 3.2 for one winning row: the entry apply would write and what the person must know of it. */
    private void planRow(RowPlan rp, ReleaseTarget target, IssuerClass effective, DiscoveryMethod method,
            OrganizationData od, Map<String, FindingAssessmentResolver.Candidates> selfCandidates,
            Map<UUID, Map<String, FindingAssessmentResolver.Candidates>> bySource, UncontrolledCheckMemo memo) {
        UUID org = target.rd().getOrg();
        VulnerabilityDto finding = rp.line.finding();
        CdxVexStatement stmt = rp.stmt;
        rp.assessed = assessmentFrom(stmt, effective, method);
        rp.existingRows = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndType(
            org, Utils.minimizePurl(finding.purl()), finding.vulnId(), FindingType.VULNERABILITY);
        rp.targetRecord = rp.existingRows.stream()
            .filter(r -> r.getScope() == target.scope() && target.scopeUuid() != null
                && target.scopeUuid().equals(r.getScopeUuid()))
            .findFirst().orElse(null);
        rp.baseline = severityWithSource(org, null, finding.vulnId(), rp.existingRows, finding.severity());
        rp.severity = stmt.severity() != null
            ? new SeverityPick(stmt.severity(), ReleaseVexImportSeveritySource.STATEMENT) : rp.baseline;
        VulnerabilitySeverity baseline = rp.baseline.severity();
        rp.changesSeverity = stmt.severity() != null && baseline != null && baseline != stmt.severity();
        // The preview's verdict is the AUTO_ACCEPT mode's; apply holds Finding Analysis write at the target.
        rp.verdict = verdictChain(effective, stmt.state(), ImportMode.AUTO_ACCEPT, target.scope(),
            target.scopeUuid(), rp.existingRows, rp.severity.severity(), rp.changesSeverity, true, true,
            uncontrolledRiskCheck(memo, org, Utils.minimizePurl(finding.purl()), finding.vulnId(), target.scope(),
                target.scopeUuid(), stmt.state(), rp.existingRows));
        rp.needsAttestation = conditionalPredicate.needsAttestation(stmt.state(), stmt.justification(),
            stmt.workaround(), stmt.responses());
        refuse(rp, od, org);
        VulnAnalysisData synthetic = syntheticRecord(rp, target);
        ReleaseData rd = target.rd();
        FindingAssessmentResolver.Place place = new FindingAssessmentResolver.Place(rd.getOrg(), rd.getUuid(),
            rd.getBranch(), rd.getComponent());
        VulnAnalysisData answering = FindingAssessmentResolver.answeringRecordAfter(finding, place,
            rp.line.sources(), selfCandidates, bySource, synthetic);
        if (answering == synthetic) {
            rp.shadowedBy = null;
            // FDAW-220 round 4 (T-1): judged over the target's stored history, so the re-confirm gap shows here as
            // readiness shows it after apply; the entry apply would write is the last of that history.
            List<VulnAnalysisData.AnalysisHistory> history = synthetic.getAnalysisHistory();
            rp.gaps = AssessmentCompleteness.gapsOf(stmt.state(), history, history.get(history.size() - 1),
                rp.line.knownExploited());
        } else {
            rp.shadowedBy = shadowScope(answering, selfCandidates, rp.findingKey);
            VulnAnalysisData.AnalysisHistory entry = answering == null ? null
                : ReleaseService.latestAnalysisHistoryAtOrBefore(answering.getAnalysisHistory(), null);
            AnalysisState state = entry != null && entry.getState() != null ? entry.getState()
                : answering != null ? answering.getAnalysisState() : null;
            rp.gaps = AssessmentCompleteness.gapsOf(state, answering == null ? null : answering.getAnalysisHistory(),
                entry, rp.line.knownExploited());
        }
        rp.change = changeOf(rp);
    }

    /**
     * A superseded row (3.2 step 6): shown with {@code supersededBy}, never checked, bound or applied, so it is not
     * planned and reads nothing. Its statement's own fields, and what depends only on the finding key, come from the
     * winner's reads: the records of the key, the record at the target scope, the severity chain below the statement's
     * rating. The verdict, attestation and change follow from those without a read. Not computed: {@code refusal}
     * (null), {@code shadowedBy} (null) and {@code gaps} (empty). Refusal (c)'s text check still runs, so a refused
     * text is left out of the preview as on a winner (F-13).
     */
    private void describeSuperseded(RowPlan rp, RowPlan winner, ReleaseTarget target, IssuerClass effective,
            DiscoveryMethod method, UncontrolledCheckMemo memo) {
        CdxVexStatement stmt = rp.stmt;
        rp.assessed = assessmentFrom(stmt, effective, method);
        rp.existingRows = winner.existingRows;
        rp.targetRecord = winner.targetRecord;
        rp.baseline = winner.baseline;
        rp.severity = stmt.severity() != null
            ? new SeverityPick(stmt.severity(), ReleaseVexImportSeveritySource.STATEMENT) : winner.baseline;
        VulnerabilitySeverity baseline = winner.baseline.severity();
        rp.changesSeverity = stmt.severity() != null && baseline != null && baseline != stmt.severity();
        VulnerabilityDto finding = rp.line.finding();
        rp.verdict = verdictChain(effective, stmt.state(), ImportMode.AUTO_ACCEPT, target.scope(),
            target.scopeUuid(), rp.existingRows, rp.severity.severity(), rp.changesSeverity, true, true,
            uncontrolledRiskCheck(memo, target.rd().getOrg(), Utils.minimizePurl(finding.purl()), finding.vulnId(),
                target.scope(), target.scopeUuid(), stmt.state(), rp.existingRows));
        rp.needsAttestation = conditionalPredicate.needsAttestation(stmt.state(), stmt.justification(),
            stmt.workaround(), stmt.responses());
        Map<String, String> c = new LinkedHashMap<>();
        textProblem(FIELD_DETAILS, rp.assessed.details(), c);
        textProblem(FIELD_RECOMMENDATION, stmt.recommendation(), c);
        textProblem(FIELD_WORKAROUND, stmt.workaround(), c);
        rp.refusedFields = Set.copyOf(c.keySet());
        rp.refusal = null;
        rp.shadowedBy = null;
        rp.gaps = List.of();
        rp.change = changeOf(rp);
    }

    /** The scope a shadowing record answers from: its own for the release's records, RELEASE for a source release's. */
    private static AnalysisScope shadowScope(VulnAnalysisData answering,
            Map<String, FindingAssessmentResolver.Candidates> selfCandidates, String key) {
        if (answering == null) return null;
        FindingAssessmentResolver.Candidates own = selfCandidates.get(key);
        if (own != null && (answering == own.narrow() || answering == own.org())) return answering.getScope();
        return AnalysisScope.RELEASE;
    }

    /**
     * The record as apply leaves it at the target: the target's stored history entries (the same objects, so
     * ConclusionStamps finds the stamping entry by identity), then the entry the update or create would store (the six
     * fields as sent, the typed fields post-merge, and the stored conclusion with its stamp, carried as apply carries
     * it, FDAW-220 round 4). A create has that entry alone. Never saved; the stored list is not changed.
     */
    private static VulnAnalysisData syntheticRecord(RowPlan rp, ReleaseTarget target) {
        CdxVexStatement stmt = rp.stmt;
        VulnAnalysisData stored = rp.targetRecord;
        VulnAnalysisData v = VulnAnalysisData.createVulnAnalysisData(target.rd().getOrg(),
            Utils.minimizePurl(rp.line.finding().purl()), null, LocationType.PURL, rp.line.finding().vulnId(), null,
            FindingType.VULNERABILITY, target.scope(), target.scopeUuid(), null, null, null, stmt.state(),
            stmt.justification(), rp.assessed.details(), null);
        VulnAnalysisData.AnalysisHistory e = new VulnAnalysisData.AnalysisHistory(stmt.state(), stmt.justification(),
            rp.assessed.details(), rp.severity.severity(), stmt.responses(), stmt.recommendation(), stmt.workaround(),
            null);
        e.setDiscoveryMethod(rp.assessed.method() != null ? rp.assessed.method()
            : stored != null ? stored.getDiscoveryMethod() : null);
        e.setRiskLevel(rp.assessed.riskLevel() != null ? rp.assessed.riskLevel()
            : stored != null ? stored.getRiskLevel() : null);
        e.setControls(rp.assessed.controls() != null ? rp.assessed.controls()
            : stored != null ? stored.getControls() : List.of());
        if (stored != null) {
            e.setResidualRiskAcceptability(stored.getResidualRiskAcceptability());
            e.setResidualRiskRationale(stored.getResidualRiskRationale());
            e.setRiskFileReference(stored.getRiskFileReference());
            e.setPatchDisposition(stored.getPatchDisposition());
            e.setConcludedBy(stored.getConcludedBy());
            e.setConcludedAt(stored.getConcludedAt());
        }
        List<VulnAnalysisData.AnalysisHistory> history = new ArrayList<>();
        if (stored != null && stored.getAnalysisHistory() != null) history.addAll(stored.getAnalysisHistory());
        history.add(e);
        v.setAnalysisHistory(history);
        return v;
    }

    /**
     * Refusal (3.2 step 7, F-9, F-13), the first that applies: (a) the org's VEX framework check on the values the
     * write would validate, (b) {@code justificationMandatory}, (c) each free text over
     * {@link #MAX_STATEMENT_TEXT_CHARS} or holding a control or invisible formatting character. Every field (c)
     * refuses is recorded, so the preview can leave all of them out.
     */
    private void refuse(RowPlan rp, OrganizationData od, UUID org) {
        CdxVexStatement stmt = rp.stmt;
        VulnAnalysisData stored = rp.targetRecord;
        String details = rp.assessed.details();
        String a;
        if (stored == null) {
            a = vulnAnalysisService.vexConstraintProblem(org, stmt.state(), stmt.justification(), details,
                stmt.responses(), stmt.recommendation(), stmt.workaround());
        } else {
            a = vulnAnalysisService.vexConstraintProblem(org, stmt.state(),
                stmt.justification() != null ? stmt.justification() : stored.getAnalysisJustification(),
                details != null ? details : latestDetails(stored),
                stmt.responses() != null ? stmt.responses() : stored.getResponses(),
                stmt.recommendation() != null ? stmt.recommendation() : stored.getRecommendation(),
                stmt.workaround() != null ? stmt.workaround() : stored.getWorkaround());
        }
        String b = VulnAnalysisService.justificationRequiredProblem(od, stmt.state(), stmt.justification(),
            stored != null ? stored.getAnalysisJustification() : null);
        Map<String, String> c = new LinkedHashMap<>();
        textProblem(FIELD_DETAILS, details, c);
        textProblem(FIELD_RECOMMENDATION, stmt.recommendation(), c);
        textProblem(FIELD_WORKAROUND, stmt.workaround(), c);
        rp.refusedFields = Set.copyOf(c.keySet());
        if (a != null) rp.refusal = a;
        else if (b != null) rp.refusal = b;
        else if (!c.isEmpty()) rp.refusal = c.values().iterator().next();
        else rp.refusal = null;
    }

    /**
     * The free-text rule (FDAW-232 3.1; FDAW-175 3.2 step 7 (c)) for the upload and supplier pipeline and for the accept
     * of a proposal: the first refusal of details, recommendation, workaround in that order, or null. Null and
     * {@code ""} pass; the message names the field and never echoes the text.
     */
    public static String freeTextProblem(String details, String recommendation, String workaround) {
        Map<String, String> out = new LinkedHashMap<>();
        textProblem(FIELD_DETAILS, details, out);
        textProblem(FIELD_RECOMMENDATION, recommendation, out);
        textProblem(FIELD_WORKAROUND, workaround, out);
        return out.isEmpty() ? null : out.values().iterator().next();
    }

    /** Refusal (c) of one field: the length first, then the characters; a fixed message that never echoes the text. */
    private static void textProblem(String field, String text, Map<String, String> out) {
        if (text == null || text.isEmpty()) return;
        if (text.length() > MAX_STATEMENT_TEXT_CHARS) {
            out.put(field, "The VEX " + field + " is longer than " + MAX_STATEMENT_TEXT_CHARS + " characters");
        } else if (SupportTextBounds.holdsControlCharacter(text, true)) {
            out.put(field, "The VEX " + field + " holds a control or invisible formatting character");
        }
    }

    private static String latestDetails(VulnAnalysisData vad) {
        List<VulnAnalysisData.AnalysisHistory> h = vad.getAnalysisHistory();
        return h == null || h.isEmpty() ? null : h.get(h.size() - 1).getDetails();
    }

    /**
     * NEW without a record at the target scope; SAME when the state, justification, details (white space collapsed,
     * ends stripped, null equal to blank), responses, recommendation, workaround, severity, and each typed field the
     * row sets equal the record's; else CHANGES.
     */
    private static ReleaseVexImportChange changeOf(RowPlan rp) {
        VulnAnalysisData r = rp.targetRecord;
        if (r == null) return ReleaseVexImportChange.NEW;
        CdxVexStatement stmt = rp.stmt;
        boolean same = stmt.state() == r.getAnalysisState()
            && stmt.justification() == r.getAnalysisJustification()
            && normalized(rp.assessed.details()).equals(normalized(latestDetails(r)))
            && listOf(stmt.responses()).equals(listOf(r.getResponses()))
            && normalized(stmt.recommendation()).equals(normalized(r.getRecommendation()))
            && normalized(stmt.workaround()).equals(normalized(r.getWorkaround()))
            && rp.severity.severity() == r.getSeverity()
            && (rp.assessed.method() == null || rp.assessed.method() == r.getDiscoveryMethod())
            && (rp.assessed.riskLevel() == null || rp.assessed.riskLevel() == r.getRiskLevel())
            && (rp.assessed.controls() == null || rp.assessed.controls().equals(listOf(r.getControls())));
        return same ? ReleaseVexImportChange.SAME : ReleaseVexImportChange.CHANGES;
    }

    private static String normalized(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").strip();
    }

    private static <T> List<T> listOf(List<T> l) {
        return l == null ? List.of() : List.copyOf(l);
    }

    /** One preview row (3.1), with the free texts refusal (c) refused left out and details cut (3.2 step 9). */
    private ReleaseVexImportRow previewRow(RowPlan rp, AnalysisScope targetScope) {
        CdxVexStatement stmt = rp.stmt;
        VulnerabilityDto finding = rp.line.finding();
        VulnAnalysisData cur = rp.line.record();
        ReleaseVexImportCurrent current = cur == null ? null : new ReleaseVexImportCurrent(cur.getUuid(),
            cur.getScope(), cur.getAnalysisState(), cur.getAnalysisJustification(), cur.getDiscoveryMethod());
        String details = rp.refusedFields.contains(FIELD_DETAILS) ? null : rp.assessed.details();
        boolean truncated = false;
        if (details != null && details.length() > PREVIEW_DETAILS_CHARS) {
            details = details.substring(0, PREVIEW_DETAILS_CHARS);
            truncated = true;
        }
        return new ReleaseVexImportRow(stmt.statementIndex(), rp.statementHash, rp.findingKey, finding.vulnId(),
            finding.purl(), stmt.vulnerabilityId(), rp.productRef, rp.topProduct, finding.severity(),
            rp.line.knownExploited(), current, stmt.state(), stmt.justification(), details, truncated,
            rp.assessed.suffixRemoved(), rp.severity.severity(), rp.severity.from(), listOf(stmt.responses()),
            rp.refusedFields.contains(FIELD_RECOMMENDATION) ? null : stmt.recommendation(),
            rp.refusedFields.contains(FIELD_WORKAROUND) ? null : stmt.workaround(),
            rp.assessed.method(), rp.assessed.methodFrom(), rp.assessed.riskLevel(), rp.assessed.controls(),
            targetScope, rp.verdict.action(), rp.verdict.demotionReason(), rp.needsAttestation, rp.refusal,
            rp.supersededBy, rp.shadowedBy, rp.gaps, rp.change, listOf(rp.notes));
    }

    /**
     * The bound (3.2 step 8, F-1) over the rows an import would write: proposals = the rows; proposal text = the sum
     * of each row's statement text; dedupe reads = the sum over rows of (rows sharing its statement hash) x (s +
     * {@link #ROW_OVERHEAD_CHARS}). Stored rows are zero by construction (apply stores a new artifact).
     *
     * @return the first limit above its sum, or null when the rows fit
     */
    ImportBound boundRows(List<RowPlan> rows) {
        Sums sums = new Sums();
        Map<String, Long> byHash = new HashMap<>();
        for (RowPlan rp : rows) byHash.merge(rp.statementHash, 1L, Long::sum);
        for (RowPlan rp : rows) {
            long s = textLength(rp.stmt);
            long n = byHash.get(rp.statementHash);
            sums.proposals.add(() -> 1L);
            sums.proposalChars.add(() -> s);
            sums.dedupeReadChars.add(() -> Math.multiplyExact(n, Math.addExact(s, ROW_OVERHEAD_CHARS)));
        }
        return firstAbove(sums);
    }

    /**
     * The format, read from the document (3.2 step 1): a JSON object with {@code bomFormat} CycloneDX, or one whose
     * {@code @context} starts with {@code https://openvex.dev/ns}; anything else, CycloneDX XML included, is refused.
     */
    static SourceFormat formatOf(byte[] content) throws RelizaException {
        JsonNode root;
        try {
            root = Utils.OM.readTree(content);
        } catch (RuntimeException e) {
            throw new RelizaException(NOT_JSON_VEX_MESSAGE);
        }
        if (root == null || !root.isObject()) throw new RelizaException(NOT_JSON_VEX_MESSAGE);
        if ("CycloneDX".equals(root.path("bomFormat").asText(null))) return SourceFormat.CDX_VEX;
        String context = root.path("@context").asText(null);
        if (context != null && context.startsWith("https://openvex.dev/ns")) return SourceFormat.OPENVEX;
        throw new RelizaException(NOT_JSON_VEX_MESSAGE);
    }

    /** True when the purl parses and carries a version. */
    static boolean hasVersion(String purl) {
        try {
            String v = new PackageURL(purl).getVersion();
            return v != null && !v.isBlank();
        } catch (MalformedPackageURLException e) {
            return false;
        }
    }

    static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The release's finding lines indexed for matching (3.2 steps 3 and 4), and the release-level outcomes: the
     * release itself (its own document root, {@code urn:uuid:<release>}, a purl with the identity of one of its PURL
     * identifiers) and another release (the versionless key of one of its PURL identifiers, or the identity or
     * versionless key of a PURL identifier of a release its findings come from).
     */
    final class ReleaseFindings {
        private final ReleaseData rd;
        private final Map<String, List<ResolvedFinding>> byPurlIdentity = new HashMap<>();
        private final Set<String> ownIdentities = new HashSet<>();
        private final Set<String> ownVersionless = new HashSet<>();
        private final Set<String> sourceKeys = new HashSet<>();

        ReleaseFindings(ReleaseData rd, List<ResolvedFinding> lines) {
            this.rd = rd;
            Set<UUID> sources = new LinkedHashSet<>();
            for (ResolvedFinding l : lines) {
                if (!l.identified()) continue;
                byPurlIdentity.computeIfAbsent(Utils.purlIdentity(l.finding().purl()), k -> new ArrayList<>()).add(l);
                if (l.sources() != null) {
                    for (FindingSourceDto s : l.sources()) {
                        if (s.release() != null && !s.release().equals(rd.getUuid())) sources.add(s.release());
                    }
                }
            }
            for (String p : purlIdentifiers(rd)) {
                ownIdentities.add(Utils.purlIdentity(p));
                String v = Utils.purlVersionlessKey(p);
                if (v != null) ownVersionless.add(v);
            }
            for (UUID s : sources) {
                Optional<ReleaseData> src = sharedReleaseService.getReleaseData(s, rd.getOrg());
                if (src.isEmpty()) continue;
                for (String p : purlIdentifiers(src.get())) {
                    sourceKeys.add(Utils.purlIdentity(p));
                    String v = Utils.purlVersionlessKey(p);
                    if (v != null) sourceKeys.add(v);
                }
            }
        }

        /** RELEASE_ITSELF, OTHER_RELEASE, or null when the reference is not release-level. */
        ReleaseVexImportRefReason releaseLevelOutcome(StatementRef ref) {
            if (ref.kind() == RefKind.ROOT) return ReleaseVexImportRefReason.RELEASE_ITSELF;
            String r = ref.ref();
            if (r == null) return null;
            if (r.equalsIgnoreCase("urn:uuid:" + rd.getUuid())) return ReleaseVexImportRefReason.RELEASE_ITSELF;
            if (ref.kind() != RefKind.PURL) return null;
            if (ownIdentities.contains(Utils.purlIdentity(r))) return ReleaseVexImportRefReason.RELEASE_ITSELF;
            String versionless = Utils.purlVersionlessKey(r);
            if (versionless != null && ownVersionless.contains(versionless)) {
                return ReleaseVexImportRefReason.OTHER_RELEASE;
            }
            if (sourceKeys.contains(Utils.purlIdentity(r)) || (versionless != null && sourceKeys.contains(versionless))) {
                return ReleaseVexImportRefReason.OTHER_RELEASE;
            }
            return null;
        }

        /** The lines of the reference's purl identity whose id matches the statement's (or an alias either way). */
        List<ResolvedFinding> matching(String purl, CdxVexStatement stmt) {
            List<ResolvedFinding> out = new ArrayList<>();
            for (ResolvedFinding l : byPurlIdentity.getOrDefault(Utils.purlIdentity(purl), List.of())) {
                if (idMatches(l.finding(), stmt)) out.add(l);
            }
            return out;
        }

        boolean hasPackage(String purl) {
            return byPurlIdentity.containsKey(Utils.purlIdentity(purl));
        }
    }

    private static boolean idMatches(VulnerabilityDto finding, CdxVexStatement stmt) {
        String id = stmt.vulnerabilityId();
        if (id == null || finding.vulnId() == null) return false;
        if (finding.vulnId().equals(id)) return true;
        if (finding.aliases() != null) {
            for (VulnerabilityAliasDto a : finding.aliases()) {
                if (a != null && id.equals(a.aliasId())) return true;
            }
        }
        return stmt.aliasIds() != null && stmt.aliasIds().contains(finding.vulnId());
    }

    private static List<String> purlIdentifiers(ReleaseData rd) {
        List<String> out = new ArrayList<>();
        if (rd.getIdentifiers() == null) return out;
        for (RearmIdentifier ri : rd.getIdentifiers()) {
            if (ri != null && ri.getIdType() == RearmIdentifierType.PURL && ri.getIdValue() != null) {
                out.add(ri.getIdValue());
            }
        }
        return out;
    }

    private VexFormatParser parserFor(SourceFormat format) throws RelizaException {
        return switch (format) {
            case OPENVEX -> openVexParser;
            case CDX_VEX -> cdxVexParser;
            default -> throw new RelizaException("Unsupported VEX format: " + format);
        };
    }
}
