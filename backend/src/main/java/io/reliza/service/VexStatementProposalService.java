/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables.TableName;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.OrganizationData;
import io.reliza.model.ArtifactData;
import io.reliza.model.ClaimType;
import io.reliza.model.DeliverableData;
import io.reliza.model.AssessmentFields;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportedFrom;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.MitigationAttestationData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SourceCodeEntryData;
import io.reliza.model.SourceCodeEntryData.SCEArtifact;
import io.reliza.model.VariantData;
import io.reliza.model.VexProposalAcceptedVia;
import io.reliza.model.VexStatementProposal;
import io.reliza.model.VexStatementProposalData;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.repositories.VexStatementProposalRepository;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class VexStatementProposalService {

    @Autowired AuditService auditService;
    @Autowired VulnAnalysisService vulnAnalysisService;
    @Autowired ConditionalMitigationPredicate conditionalPredicate;
    @Autowired MitigationAttestationService attestationService;
    @Autowired SharedReleaseService sharedReleaseService;
    @Autowired ArtifactService artifactService;
    @Autowired GetDeliverableService getDeliverableService;
    @Autowired GetSourceCodeEntryService getSourceCodeEntryService;
    @Autowired VariantService variantService;
    @Autowired GetOrganizationService getOrganizationService;

    private final VexStatementProposalRepository repository;

    VexStatementProposalService(VexStatementProposalRepository repository) {
        this.repository = repository;
    }

    public Optional<VexStatementProposalData> getProposal(UUID uuid) {
        return repository.findById(uuid).map(VexStatementProposalData::dataFromRecord);
    }

    public List<VexStatementProposalData> listForOrg(UUID org) {
        return repository.findByOrg(org.toString()).stream()
            .map(VexStatementProposalData::dataFromRecord).collect(Collectors.toList());
    }

    public List<VexStatementProposalData> listForOrgAndStatus(UUID org, ProposalStatus status) {
        return repository.findByOrgAndStatus(org.toString(), status.name()).stream()
            .map(VexStatementProposalData::dataFromRecord).collect(Collectors.toList());
    }

    public List<VexStatementProposalData> listForArtifact(UUID artifact) {
        return repository.findBySourceArtifact(artifact.toString()).stream()
            .map(VexStatementProposalData::dataFromRecord).collect(Collectors.toList());
    }

    /**
     * Lists VEX proposals whose source artifact was uploaded to the given release --
     * "what VEX has been uploaded here". A VEX artifact can be bound to a release
     * through several paths, so this walks all of them: the release's own artifacts,
     * its deliverables (release-level inbound plus each variant's outbound), and its
     * source code entries (export SCE plus commit SCEs). The deliverable/SCE upload
     * paths attach the VEX artifact to that child object, not to the release's own
     * artifact list (see {@code ReleaseService.processDeliverableArtifacts} /
     * {@code processSceArtifacts}), so a release-artifacts-only walk silently misses
     * deliverable- and SCE-bound VEX.
     *
     * <p>The view stays provenance-local: it answers "which VEX documents were
     * uploaded against this release", not "which VEX decisions affect it". Proposals
     * whose effect crosses scope levels (e.g. an ORG-scoped proposal touching many
     * releases) are surfaced in the org-wide VEX Proposals inbox, not here.
     */
    public List<VexStatementProposalData> listForRelease(UUID org, UUID release) {
        Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(release, org);
        if (ord.isEmpty()) {
            return List.of();
        }
        List<String> vexArtifactUuids = collectVexArtifactUuids(ord.get()).stream()
            .map(UUID::toString)
            .collect(Collectors.toList());
        if (vexArtifactUuids.isEmpty()) return List.of();
        return repository.findByOrgAndSourceArtifactIn(org.toString(), vexArtifactUuids).stream()
            .map(VexStatementProposalData::dataFromRecord).collect(Collectors.toList());
    }

    /**
     * Collects every VEX-typed artifact bound to a release -- directly, or through one
     * of its deliverables or source code entries. Returns a de-duplicated set in
     * discovery order. Dangling child references are tolerated: a missing deliverable
     * or SCE is skipped, never thrown (the model carries no DB-level FKs -- see
     * {@code coding_principles.md}).
     */
    private Set<UUID> collectVexArtifactUuids(ReleaseData rd) {
        Set<UUID> candidates = new LinkedHashSet<>();
        if (rd.getArtifacts() != null) {
            candidates.addAll(rd.getArtifacts());
        }

        // Deliverables: release-level inbound + each variant's outbound.
        Set<UUID> deliverableUuids = new LinkedHashSet<>(rd.getInboundDeliverables());
        for (VariantData vd : variantService.getVariantsOfRelease(rd.getUuid())) {
            if (vd.getOutboundDeliverables() != null) {
                deliverableUuids.addAll(vd.getOutboundDeliverables());
            }
        }
        for (DeliverableData dd : getDeliverableService.getDeliverableDataList(deliverableUuids)) {
            if (dd.getArtifacts() != null) {
                candidates.addAll(dd.getArtifacts());
            }
        }

        // Source code entries: export SCE + commit SCEs (getAllCommits unions both).
        Set<UUID> sceUuids = rd.getAllCommits().stream()
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        for (SourceCodeEntryData sced : getSourceCodeEntryService.getSourceCodeEntryDataList(sceUuids)) {
            if (sced.getArtifacts() != null) {
                sced.getArtifacts().stream()
                    .map(SCEArtifact::artifactUuid)
                    .filter(Objects::nonNull)
                    .forEach(candidates::add);
            }
        }

        // Keep only VEX-typed artifacts: the proposal table only ever keys off a VEX
        // source artifact, and this trims the IN-list handed to the repository. One
        // batch lookup -- missing artifacts are simply absent from the result.
        return artifactService.getArtifactDataListLight(candidates).stream()
            .filter(ad -> ad.getType() == ArtifactData.ArtifactType.VEX)
            .map(ArtifactData::getUuid)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Transactional
    public VexStatementProposalData createProposal(VexStatementProposalData data, WhoUpdated wu) throws RelizaException {
        // Dedupe per (org, artifact, hash, scope, scopeUuid, location, findingId): one inbound statement can
        // resolve to many scope-targets and, at one target, to several locations; each location at
        // each target has its own supersession lifecycle. The finding id (FDAW-211 / FDAW-175 3.5, F-5) keeps
        // apart the rows of one statement that the release import writes for a CVE line and an alias line of
        // one purl; on the upload paths every proposal of one statement carries one finding id.
        requireTarget(data.getScope(), data.getScopeUuid());
        supersedePending(repository.findForDedupeAtLocation(
            data.getOrg().toString(), data.getSourceArtifact().toString(), data.getSourceStatementHash(),
            data.getScope().name(), data.getScopeUuid().toString(), data.getLocation(), data.getFindingId()), wu);

        VexStatementProposal e = new VexStatementProposal();
        e.setUuid(data.getUuid());
        return saveProposal(e, data.toRecordData(), wu);
    }

    /**
     * Accepts a PENDING proposal: writes its analysis, or creates its mitigation attestation and
     * defers the write for a conditional claim, and records who accepted it. Unchecked: the caller
     * authorizes (the GraphQL accept through its proposal gate, an import through SAFE-1 REQ-102).
     *
     * <p>SAFE-1 REQ-115: {@code via} and {@code credential} are stored as {@code acceptedVia},
     * {@code acceptedByKind} and {@code acceptedByCredential} beside {@code actedAt} and
     * {@code actedBy}, so a later reader can judge the credential itself (a USER key, not its owner,
     * whom {@code actedBy} names). Every later save of the row carries them unchanged.
     */
    @Transactional
    public VexStatementProposalData accept(UUID proposalUuid, String comment, VexProposalAcceptedVia via,
            ImportCredential credential, WhoUpdated wu) throws RelizaException {
        Optional<VexStatementProposal> opt = repository.findByIdWriteLocked(proposalUuid);
        if (opt.isEmpty()) throw new RelizaException("Proposal not found: " + proposalUuid);
        VexStatementProposal e = opt.get();
        VexStatementProposalData d = VexStatementProposalData.dataFromRecord(e);
        if (d.getStatus() != ProposalStatus.PENDING) {
            throw new RelizaException("Proposal not in PENDING state (was: " + d.getStatus() + ")");
        }
        if (d.getSeverity() == null) {
            throw new RelizaException("Severity is required before accepting a VEX proposal. "
                + "Use Modify to set it (CRITICAL, HIGH, MEDIUM, LOW, or UNASSIGNED).");
        }
        // FDAW-232 3.3: the organization's justification rule and the free-text rule, on every accept (the GraphQL
        // accept after Modify or not, and the import paths as a backstop), before anything is written.
        String justificationProblem = justificationProblemAtAccept(d);
        if (justificationProblem != null) throw new RelizaException(justificationProblem);
        String textProblem = VexImportService.freeTextProblem(d.getDetails(), d.getRecommendation(), d.getWorkaround());
        if (textProblem != null) throw new RelizaException(textProblem);

        boolean conditional = conditionalPredicate.needsAttestation(
            d.getAnalysisState(), d.getAnalysisJustification(),
            d.getWorkaround(), d.getResponses());

        if (conditional) {
            // Conditional claim -- create the attestation and DEFER the VulnAnalysis write.
            // The actual VulnAnalysis mutation fires later when MitigationAttestationService.attest()
            // is called and reaches back through VexImportService.onAttested(...) (Task 20).
            ClaimType claimType = conditionalPredicate.classify(
                d.getAnalysisState(), d.getAnalysisJustification(), d.getWorkaround());
            String claimText = (d.getWorkaround() != null && !d.getWorkaround().isBlank())
                ? d.getWorkaround()
                : ("not_affected with " + d.getAnalysisJustification() + ": " + (d.getDetails() == null ? "" : d.getDetails()));
            MitigationAttestationData attest = MitigationAttestationData.createMitigationAttestationData(
                d.getOrg(), d.getUuid(), claimType, claimText,
                null /* assignee -- set by reviewer in UI */,
                d.getScope(), d.getScopeUuid(), null /* deadline */);
            attestationService.create(attest, wu);
            d.setMitigationAttestation(attest.getUuid());
        } else {
            VulnAnalysisData target = applyToVulnAnalysis(d, wu);
            d.setTargetVulnAnalysis(target.getUuid());
        }

        d.setStatus(ProposalStatus.ACCEPTED);
        d.setActedAt(ZonedDateTime.now());
        d.setActedBy(wu != null ? wu.getLastUpdatedBy() : null);
        ImportCredential c = credential != null ? credential : ImportCredential.NONE;
        d.setAcceptedVia(via);
        d.setAcceptedByKind(c.kind());
        d.setAcceptedByCredential(c.uuid());
        if (comment != null && !comment.isBlank()) d.setStatusReason(comment);
        return saveProposal(e, d.toRecordData(), wu);
    }

    /**
     * FDAW-232 3.3 step 1: {@code justificationMandatory} for a NOT_AFFECTED proposal without a justification, read
     * lazily (every other proposal reads nothing): the organization first, then, only when it requires one, the
     * record at the proposal's exact target, whose stored justification the write would keep. A missing organization
     * requires nothing.
     */
    private String justificationProblemAtAccept(VexStatementProposalData d) {
        if (d.getAnalysisState() != AnalysisState.NOT_AFFECTED || d.getAnalysisJustification() != null) return null;
        OrganizationData od = getOrganizationService.getOrganizationData(d.getOrg()).orElse(null);
        if (od == null || !Boolean.TRUE.equals(od.getSettingsWithDefaults().getJustificationMandatory())) return null;
        var stored = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndScopeAndType(
                d.getOrg(), d.getLocation(), d.getFindingId(), d.getScope(), d.getScopeUuid(), d.getFindingType())
            .map(VulnAnalysisData::getAnalysisJustification).orElse(null);
        return VulnAnalysisService.justificationRequiredProblem(od, d.getAnalysisState(), null, stored);
    }

    /**
     * A person's accept, kept for callers on other branches: MANUAL, credential the {@code wu} user
     * (the GraphQL accept is user-only).
     */
    @Transactional
    public VexStatementProposalData accept(UUID proposalUuid, String comment, WhoUpdated wu) throws RelizaException {
        UUID user = wu != null ? wu.getLastUpdatedBy() : null;
        return accept(proposalUuid, comment, VexProposalAcceptedVia.MANUAL,
            new ImportCredential(ImportPrincipal.USER, user), wu);
    }

    /**
     * An import's auto-accept without a credential, kept for callers on other branches (the
     * supplier importer): IMPORT, credential NONE.
     */
    @Transactional
    public VexStatementProposalData accept(UUID proposalUuid, WhoUpdated wu) throws RelizaException {
        return accept(proposalUuid, null, VexProposalAcceptedVia.IMPORT, ImportCredential.NONE, wu);
    }

    /**
     * Apply user edits to a PENDING proposal in-place. The user-editable fields are the
     * triage-affecting ones (state, justification, details, severity, responses,
     * recommendation, workaround). All other fields (provenance, match keys, audit fields)
     * are immutable. Updates do not transition status -- the user still has to Accept or Reject.
     */
    @Transactional
    public VexStatementProposalData updateProposal(UUID proposalUuid, VexStatementProposalData updates, WhoUpdated wu) throws RelizaException {
        Optional<VexStatementProposal> opt = repository.findByIdWriteLocked(proposalUuid);
        if (opt.isEmpty()) throw new RelizaException("Proposal not found: " + proposalUuid);
        VexStatementProposal e = opt.get();
        VexStatementProposalData d = VexStatementProposalData.dataFromRecord(e);
        if (d.getStatus() != ProposalStatus.PENDING) {
            throw new RelizaException("Only PENDING proposals can be edited (was: " + d.getStatus() + ")");
        }
        if (updates.getAnalysisState() != null) d.setAnalysisState(updates.getAnalysisState());
        if (updates.getAnalysisJustification() != null) d.setAnalysisJustification(updates.getAnalysisJustification());
        if (updates.getDetails() != null) d.setDetails(updates.getDetails());
        if (updates.getSeverity() != null) d.setSeverity(updates.getSeverity());
        if (updates.getResponses() != null) d.setResponses(updates.getResponses());
        if (updates.getRecommendation() != null) d.setRecommendation(updates.getRecommendation());
        if (updates.getWorkaround() != null) d.setWorkaround(updates.getWorkaround());
        if (updates.getDiscoveryMethod() != null) d.setDiscoveryMethod(updates.getDiscoveryMethod());
        return saveProposal(e, d.toRecordData(), wu);
    }

    @Transactional
    public VexStatementProposalData reject(UUID proposalUuid, WhoUpdated wu, String reason) throws RelizaException {
        Optional<VexStatementProposal> opt = repository.findByIdWriteLocked(proposalUuid);
        if (opt.isEmpty()) throw new RelizaException("Proposal not found: " + proposalUuid);
        VexStatementProposal e = opt.get();
        VexStatementProposalData d = VexStatementProposalData.dataFromRecord(e);
        if (d.getStatus() != ProposalStatus.PENDING) {
            throw new RelizaException("Proposal not in PENDING state (was: " + d.getStatus() + ")");
        }
        d.setStatus(ProposalStatus.REJECTED);
        d.setStatusReason(reason);
        d.setActedAt(ZonedDateTime.now());
        d.setActedBy(wu != null ? wu.getLastUpdatedBy() : null);
        return saveProposal(e, d.toRecordData(), wu);
    }

    /**
     * Supersedes every PENDING proposal of one statement at one target, whatever its location.
     * A proposal a person accepted or rejected is never touched.
     */
    @Transactional
    public void markSuperseded(UUID org, UUID sourceArtifact, String sourceStatementHash,
                               AnalysisScope scope, UUID scopeUuid,
                               WhoUpdated wu) throws RelizaException {
        requireTarget(scope, scopeUuid);
        supersedePending(repository.findForDedupe(
            org.toString(), sourceArtifact.toString(), sourceStatementHash,
            scope.name(), scopeUuid.toString()), wu);
    }

    private static void requireTarget(AnalysisScope scope, UUID scopeUuid) {
        if (scope == null || scopeUuid == null) {
            // Defensive: VEX proposals always carry scope + scopeUuid (set by ScopeTargetResolver
            // before createProposal is invoked); if a caller forgets, we'd otherwise key dedupe
            // against the literal string "null" and silently fail to supersede anything.
            throw new IllegalArgumentException(
                "markSuperseded requires scope + scopeUuid (per-target dedupe key)");
        }
    }

    /**
     * Saves each row found as SUPERSEDED when it is still PENDING, in the order found (the finders
     * order by uuid, so two transactions lock the same rows in the same order). A row that does not
     * read PENDING is passed over without a lock; one that does is read again under the write lock
     * and decided on what that read says. Any number of rows is fine.
     */
    private void supersedePending(List<VexStatementProposal> found, WhoUpdated wu) throws RelizaException {
        for (VexStatementProposal row : found) {
            if (VexStatementProposalData.dataFromRecord(row).getStatus() != ProposalStatus.PENDING) continue;
            Optional<VexStatementProposal> locked = repository.findByIdWriteLocked(row.getUuid());
            if (locked.isEmpty()) continue;
            VexStatementProposal e = locked.get();
            VexStatementProposalData d = VexStatementProposalData.dataFromRecord(e);
            if (d.getStatus() != ProposalStatus.PENDING) continue;
            d.setStatus(ProposalStatus.SUPERSEDED);
            d.setActedAt(ZonedDateTime.now());
            saveProposal(e, d.toRecordData(), wu);
        }
    }

    /**
     * Called when a MitigationAttestation linked to this proposal flips to ATTESTED.
     * Writes the deferred VulnAnalysis. No-op if the proposal is not ACCEPTED with a linked attestation.
     */
    @Transactional
    public void applyAttestedVulnAnalysis(UUID proposalUuid, WhoUpdated wu) throws RelizaException {
        Optional<VexStatementProposal> opt = repository.findByIdWriteLocked(proposalUuid);
        if (opt.isEmpty()) return;
        VexStatementProposal e = opt.get();
        VexStatementProposalData d = VexStatementProposalData.dataFromRecord(e);
        if (d.getStatus() != ProposalStatus.ACCEPTED) return;
        if (d.getMitigationAttestation() == null) return;
        if (d.getTargetVulnAnalysis() != null) return; // already written
        VulnAnalysisData target = applyToVulnAnalysis(d, wu);
        d.setTargetVulnAnalysis(target.getUuid());
        saveProposal(e, d.toRecordData(), wu);
    }

    /**
     * Writes the proposal's analysis (FDAW-211 / FDAW-175 3.3, 3.4): the discovery method, risk level and controls the
     * proposal carries (null = keep what is stored on an update), and the entry's {@link ImportedFrom}. The residual
     * risk conclusion (acceptability, rationale, risk file reference) and the update plan are never sent (FDAW-211
     * change 1, Panel 4): the create leaves them null and the update passes the three-argument
     * {@link AssessmentFields}, so an import over a stored conclusion keeps it word for word.
     */
    private VulnAnalysisData applyToVulnAnalysis(VexStatementProposalData d, WhoUpdated wu) throws RelizaException {
        ImportedFrom importedFrom = new ImportedFrom(d.getUuid(), d.getSourceArtifact());
        Optional<VulnAnalysisData> existing = vulnAnalysisService.findByOrgAndLocationAndFindingIdAndScopeAndType(
            d.getOrg(), d.getLocation(), d.getFindingId(), d.getScope(), d.getScopeUuid(), d.getFindingType());
        if (existing.isPresent()) {
            return vulnAnalysisService.updateAnalysisState(
                existing.get().getUuid(),
                d.getAnalysisState(), d.getAnalysisJustification(), d.getDetails(),
                d.getFindingAliases(), d.getSeverity(),
                d.getResponses(), d.getRecommendation(), d.getWorkaround(),
                new AssessmentFields(d.getDiscoveryMethod(), d.getRiskLevel(), d.getControls()),
                importedFrom, wu);
        }
        CreateVulnAnalysisDto dto = new CreateVulnAnalysisDto();
        dto.setOrg(d.getOrg());
        dto.setLocation(d.getRawLocation() != null ? d.getRawLocation() : d.getLocation());
        dto.setLocationType(d.getLocationType());
        dto.setFindingId(d.getFindingId());
        dto.setFindingAliases(d.getFindingAliases());
        dto.setFindingType(d.getFindingType());
        dto.setScope(d.getScope());
        dto.setScopeUuid(d.getScopeUuid());
        dto.setState(d.getAnalysisState());
        dto.setJustification(d.getAnalysisJustification());
        dto.setDetails(d.getDetails());
        dto.setSeverity(d.getSeverity());
        dto.setResponses(d.getResponses());
        dto.setRecommendation(d.getRecommendation());
        dto.setWorkaround(d.getWorkaround());
        dto.setDiscoveryMethod(d.getDiscoveryMethod());
        dto.setRiskLevel(d.getRiskLevel());
        dto.setControls(d.getControls());
        return vulnAnalysisService.createVulnAnalysis(dto, wu, importedFrom);
    }

    private VexStatementProposalData saveProposal(VexStatementProposal e, Map<String, Object> recordData, WhoUpdated wu) {
        Optional<VexStatementProposal> existing = repository.findById(e.getUuid());
        if (existing.isPresent()) {
            auditService.createAndSaveAuditRecord(TableName.VEX_STATEMENT_PROPOSAL, e);
            e.setRevision(e.getRevision() + 1);
            e.setLastUpdatedDate(ZonedDateTime.now());
        }
        e.setRecordData(recordData);
        e = (VexStatementProposal) WhoUpdated.injectWhoUpdatedData(e, wu);
        VexStatementProposal saved = repository.save(e);
        return VexStatementProposalData.dataFromRecord(saved);
    }
}
