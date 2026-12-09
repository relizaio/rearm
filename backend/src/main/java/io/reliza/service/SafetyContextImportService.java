/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonAutoDetect;

import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportDemotionReason;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.cdx.v20.Cdx20Document;
import io.reliza.model.cdx.v20.Cdx20DocumentReader;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.MatchCandidate;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports the safety integrity levels a CycloneDX 2.0 SAFETY_CONTEXT document declares for the
 * components of the release it is attached to.
 *
 * <p>Phase A (this class, no writes): bounds, parse with a depth-limited reader, validate each
 * level (the parse and the asset walk are {@link SafetyContextDocumentStatements}, which the TEA
 * review-state rule shares), match its component purl against the release inventory, resolve the
 * scope target and the effective issuer. Phase B ({@link SafetyContextImportWriter}, one new
 * transaction): no-op on re-import, trust gate, stage or accept, and the per-release pending cap
 * (checked by the writer under its lock, net of the PENDING rows the upload supersedes). Any
 * phase-B failure stores nothing.
 *
 * <p>Summary invariant: statementsTotal = proposalsCreated + proposalsAutoAccepted +
 * proposalsAutoRejected + statementsUnchanged + statementsErrored, with statementsUnmatched
 * (UNMATCHED and AMBIGUOUS) and statementsAwaitingReconcile (SBOM_PENDING, SAFE-3 REQ-313) disjoint
 * subsets of proposalsCreated. A statement is one level for one scope target. A refused or
 * aborted import reports total 1, errored 1.
 *
 * <p>A product release accepts no SAFETY_CONTEXT ({@link #verifyPreconditions}, SAFE-4 d6): the
 * document goes on the component releases it describes, and the product's release view shows them.
 */
@Slf4j
@Service
public class SafetyContextImportService implements ArtifactImportHandler {

	static final int MAX_DOCUMENT_BYTES = 5 * 1024 * 1024;
	static final int MAX_NESTING_DEPTH = 64;
	static final int MAX_BLUEPRINTS = 50;
	static final int MAX_ASSETS = 5000;
	static final int MAX_LEVELS_PER_ASSET = 8;
	static final int MAX_CANDIDATES = 5000;
	static final int MAX_TARGETS = 50;
	static final int MAX_PENDING_PER_RELEASE = 10000;
	static final int MESSAGE_VALUE_CHARS = 40;
	static final int MAX_LEVEL_CHARS = 64;
	static final int MAX_REF_CHARS = 256;
	static final int MAX_PURL_CHARS = 1024;
	/** Each asset's JSON is stored on every row it yields; larger assets refuse the import. */
	static final int MAX_ASSET_JSON_CHARS = 64 * 1024;
	/**
	 * Per document, the sum over assets with at least one statement of the blueprint assumptions
	 * that apply to the asset; a larger sum refuses the import.
	 */
	static final int MAX_ASSUMPTION_LINKS = 100_000;
	/** SAFE-3 REQ-300: the status reason of a level staged while the release's SBOM reconcile is queued. */
	static final String SBOM_PENDING_REASON = "Waiting for the release's SBOM to finish processing";

	/** Untrusted uploads are parsed with tighter stream limits than {@link Utils#OM}. */
	static final ObjectMapper BOUNDED_MAPPER = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder()
				.maxNestingDepth(MAX_NESTING_DEPTH)
				.maxDocumentLength(MAX_DOCUMENT_BYTES)
				.build())
			.build())
		.changeDefaultVisibility(vc -> vc.withCreatorVisibility(JsonAutoDetect.Visibility.NON_PRIVATE))
		.build();

	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private ScopeTargetResolver scopeTargetResolver;
	@Autowired private SafetyContextService safetyContextService;
	@Autowired private SafetyContextImportWriter writer;

	@Override
	public ArtifactType type() {
		return ArtifactType.SAFETY_CONTEXT;
	}

	/** SAFE-3 REQ-301: levels must be matched against the inventory the call's own BOM queues. */
	@Override
	public boolean dispatchAfterInventoryCommit() {
		return true;
	}

	@Override
	public void verifyPreconditions(ReleaseData rd) throws RelizaException {
		if (rd == null) {
			throw new RelizaException("A SAFETY_CONTEXT artifact must be attached to a release, a deliverable "
				+ "or a source code entry of a release");
		}
		if (rd.getComponent() != null && getComponentService.getComponentData(rd.getComponent())
				.map(cd -> cd.getType() == ComponentType.PRODUCT).orElse(false)) {
			throw new RelizaException("Cannot import SAFETY_CONTEXT on a product release. Upload the document to the "
				+ "component releases it describes; the product release's Safety Context tab shows their levels.");
		}
		if (!sbomComponentService.releaseHasSbomComponents(rd.getUuid(), rd.getOrg())) {
			throw new RelizaException("Cannot import SAFETY_CONTEXT: release has no SBOM components yet. "
				+ "Upload an SBOM/BOM artifact for this release first.");
		}
	}

	/**
	 * Runs outside the upload's transaction (phase A only reads, so a failure here cannot mark the
	 * upload rollback-only); the writer opens its own, so a failed write is reported, not thrown.
	 */
	@Override
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public ImportSummary dispatch(UUID artifactUuid, ArtifactDto artDto, ReleaseData rd, ImportOrigin origin,
			byte[] content, ImportAuthority authority, WhoUpdated wu) throws RelizaException {
		verifyPreconditions(rd);
		SafetyContextDocumentStatements.Parsed parsed = SafetyContextDocumentStatements.parse(content);
		if (parsed.refusal() != null) return refused(parsed.refusal());
		String json = parsed.json();
		JsonNode root = parsed.root();
		Cdx20Document doc = parsed.doc();

		ImportMode importMode = artDto.getImportMode() != null ? artDto.getImportMode() : ImportMode.AUTO_ACCEPT;
		AnalysisScope importScope = artDto.getImportScope() != null ? artDto.getImportScope() : AnalysisScope.COMPONENT;
		ArtifactBelongsTo belongsTo = origin != null ? origin.belongsTo() : null;
		IssuerClass derived = origin != null ? origin.bindingIssuer() : IssuerClass.THIRD_PARTY;
		IssuerClass override = artDto.getUserIssuerClassOverride();
		UUID actor = SafetyContextService.actorOf(wu);
		// SAFE-1 REQ-100/REQ-102: the uploading credential's authority, never the human behind a key,
		// decides what takes effect: without Finding Analysis write at the import's target, at any
		// scope, every level stages; a raising issuer override needs the same (REQ-103).
		ImportAuthority credentialAuthority = authority != null ? authority : ImportAuthority.NONE;
		boolean fawAtTarget = credentialAuthority.holdsFindingAnalysisWrite(ImportTarget.of(importScope, rd));
		SafetyContextTrustPolicy.Issuer issuer = SafetyContextTrustPolicy.effectiveIssuer(derived, override, fawAtTarget);
		boolean stageForAuthority = !fawAtTarget;
		List<String> messages = new ArrayList<>();
		if (stageForAuthority) {
			messages.add("Finding Analysis write at the " + importScope + " scope is needed for levels to take effect; "
				+ "all levels were staged for review");
		}
		if (issuer.overrideIgnored()) {
			messages.add("Issuer override " + override + " ignored: raising trust needs Finding Analysis write at the "
				+ importScope + " scope; the upload's own class " + derived + " was used");
		}
		if (issuer.overrideHonoured()) {
			log.warn("SAFETY_CONTEXT issuer override honoured: org={} release={} artifact={} authority={} derived={} effective={}",
				rd.getOrg(), rd.getUuid(), artifactUuid, credentialAuthority.describe(), derived, issuer.effective());
		}

		List<MatchCandidate> targets;
		try {
			targets = scopeTargetResolver.targets(rd.getOrg(), importScope, Set.of(rd.getUuid()), rd.getUuid());
		} catch (RuntimeException e) {
			return refused("Import scope " + importScope + " is not supported for SAFETY_CONTEXT");
		}
		if (targets.isEmpty() || targets.size() > MAX_TARGETS) {
			return refused("Import scope " + importScope + " resolved to " + targets.size() + " targets; nothing was imported");
		}

		Base base = new Base(rd, artifactUuid, belongsTo, derived, override, issuer, importMode, actor, stageForAuthority,
			credentialAuthority.credential() != null ? credentialAuthority.credential() : ImportCredential.NONE, fawAtTarget,
			Utils.sha256Hex(json), doc,
			Utils.sha256Hex(String.join("|", rd.getOrg().toString(), rd.getUuid().toString(),
				String.valueOf(belongsTo), issuer.effective().name(), String.valueOf(actor))));

		List<SafetyContextProposalData> candidates = new ArrayList<>();
		int[] errored = {0};
		String refusal = collectCandidates(doc, root, base, targets, candidates, errored, messages);
		if (refusal != null) return refused(refusal);
		if (candidates.isEmpty() && errored[0] == 0) {
			messages.add("The document declares no safety integrity levels; nothing was imported");
		}

		SafetyContextImportWriter.Counts counts;
		try {
			counts = candidates.isEmpty()
				? new SafetyContextImportWriter.Counts(0, 0, 0, 0, 0, 0, 0)
				: writer.importAll(candidates, new SafetyContextTrustPolicy.ReleaseChain(rd.getOrg(), rd.getUuid(),
					rd.getBranch(), rd.getComponent()), importMode, wu);
		} catch (SafetyContextImportWriter.PendingCapExceededException e) {
			return refused("This upload would leave " + e.getAfter() + " pending safety context proposals on this release "
				+ "(limit " + e.getCap() + "); review or reject pending levels first. Nothing was imported.");
		} catch (RuntimeException e) {
			log.error("SAFETY_CONTEXT import aborted for artifact {}", artifactUuid, e);
			return refused("SAFETY_CONTEXT import aborted; nothing was stored. Retry the upload.");
		}
		ImportSummary summary = new ImportSummary();
		summary.setProposalsCreated(counts.created());
		summary.setProposalsAutoAccepted(counts.autoAccepted());
		summary.setProposalsAutoRejected(counts.autoRejected());
		summary.setStatementsUnchanged(counts.unchanged());
		summary.setStatementsUnmatched(counts.unmatched());
		summary.setStatementsAwaitingReconcile(counts.awaitingReconcile());
		if (counts.awaitingReconcile() > 0) {
			messages.add(counts.awaitingReconcile() + " levels are waiting for the release's SBOM to finish processing; "
				+ "they are re-checked automatically when it completes");
		}
		summary.setStatementsErrored(errored[0]);
		if (counts.demotedNoAnalysisWrite() > 0) {
			summary.setDemotions(List.of(new ImportSummary.ImportDemotionCount(
				ImportDemotionReason.NO_FINDING_ANALYSIS_WRITE, counts.demotedNoAnalysisWrite())));
		}
		summary.setOverrideOutcome(ImportIssuerPolicy.decide(derived, override, fawAtTarget).outcome());
		summary.setStatementsTotal(counts.created() + counts.autoAccepted() + counts.autoRejected()
			+ counts.unchanged() + errored[0]);
		setMessages(summary, messages);
		return summary;
	}

	/** Upload-wide values every candidate shares. */
	private record Base(ReleaseData rd, UUID artifactUuid, ArtifactBelongsTo belongsTo, IssuerClass derived,
			IssuerClass override, SafetyContextTrustPolicy.Issuer issuer, ImportMode importMode, UUID actor,
			boolean stageForAuthority, ImportCredential credential, boolean fawAtTarget, String documentHash,
			Cdx20Document doc, String lineageKey) {}

	/**
	 * Fills {@code out}; returns a refusal message when a bound is exceeded (never truncates). The
	 * document's statements come from {@link SafetyContextDocumentStatements#walk}, processed in
	 * order: an error counts once per target, a statement is matched against the release inventory
	 * and then yields one candidate per target. The walk stops at its refusal, so a candidate-cap
	 * refusal met on the entries before it is returned first.
	 */
	private String collectCandidates(Cdx20Document doc, JsonNode root, Base base, List<MatchCandidate> targets,
			List<SafetyContextProposalData> out, int[] errored, List<String> messages) {
		SafetyContextDocumentStatements.Walk walk = SafetyContextDocumentStatements.walk(doc, root);
		// A walk refused before any entry (the blueprint and asset counts) reads no inventory, as before the move.
		if (walk.refusal() != null && walk.entries().isEmpty()) return walk.refusal();
		SbomComponentService.ReleaseComponentPurls release = sbomComponentService.resolveReleaseComponentPurls(base.rd().getUuid());
		boolean reconcilePending = release.reconcilePending();
		SafetyContextRecheckPolicy.InventoryCoverage coverage = SafetyContextRecheckPolicy.coverageOf(release);
		Map<String, Set<UUID>> releaseComponentsByPurl = SafetyContextRecheckPolicy.inventoryIndex(release);

		Set<String> seenIdentities = new HashSet<>();
		for (SafetyContextDocumentStatements.Entry entry : walk.entries()) {
			if (entry.isError()) {
				errored[0] += entry.levels() * targets.size();
				messages.add(entry.message());
				continue;
			}
			SafetyContextProposalData proto = entry.proto();
			matchRelease(proto, reconcilePending, coverage, releaseComponentsByPurl);
			// The match may set an UNMATCHED, AMBIGUOUS or SBOM_PENDING rule; a merged conflict keeps its own.
			if (entry.intraAssetConflict()) SafetyContextDocumentStatements.markIntraAssetConflict(proto);
			for (MatchCandidate target : targets) {
				String identity = String.join("|", target.scope().name(), String.valueOf(target.scopeUuid()),
					proto.getComponentPurl(), proto.getSchemeKey(), String.valueOf(proto.getBlueprintRefId()),
					String.valueOf(proto.getAssetRefId()));
				if (!seenIdentities.add(identity)) {
					errored[0]++;
					messages.add("Duplicate safety level for asset " + clip(proto.getAssetRefId()) + "; later entry ignored");
					continue;
				}
				if (out.size() >= MAX_CANDIDATES) return "Too many safety levels to import (limit " + MAX_CANDIDATES + ")";
				out.add(candidate(proto, target, base));
			}
		}
		return walk.refusal();
	}

	/**
	 * SAFE-3 REQ-300: while the release's committed reconcile marker is set (for a PRODUCT, any
	 * dependency's), its inventory is a previous one, so every level waits, found in it or not; the
	 * recheck re-matches it once the reconcile completes. The marker phase A reads is the one
	 * committed before this dispatch, never this upload's own (dispatch runs outside the upload's
	 * transaction); a programmatic call that also attaches a BOM dispatches after all its parts
	 * have committed (REQ-301). Otherwise the settled inventory decides. SAFE-36 REQ-3613: on a
	 * settled inventory that left a BOM document unanalysed, an UNMATCHED level gets the note
	 * INVENTORY_NOT_ANALYSABLE and statusReason REASON_NOT_IN_ANALYSED_SBOM.
	 */
	private static void matchRelease(SafetyContextProposalData proto, boolean reconcilePending,
			SafetyContextRecheckPolicy.InventoryCoverage coverage, Map<String, Set<UUID>> index) {
		if (reconcilePending) {
			proto.setMatchStatus(MatchStatus.SBOM_PENDING);
			proto.setGateRule(GateRule.SBOM_PENDING);
			proto.setStatusReason(SBOM_PENDING_REASON);
			return;
		}
		SafetyContextRecheckPolicy.MatchResult result = SafetyContextRecheckPolicy.match(proto.getComponentPurl(), index);
		switch (result.match()) {
			case MATCHED -> {
				proto.setMatchStatus(MatchStatus.MATCHED);
				proto.setSbomComponentUuid(result.component());
			}
			case AMBIGUOUS -> {
				proto.setMatchStatus(MatchStatus.AMBIGUOUS);
				proto.setGateRule(GateRule.AMBIGUOUS);
			}
			case UNMATCHED, RELEASE_GONE -> {
				proto.setMatchStatus(MatchStatus.UNMATCHED);
				proto.setGateRule(GateRule.UNMATCHED);
				if (coverage == SafetyContextRecheckPolicy.InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT) {
					proto.addNote(Note.INVENTORY_NOT_ANALYSABLE);
					proto.setStatusReason(SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM);
				}
			}
		}
	}

	private static SafetyContextProposalData candidate(SafetyContextProposalData proto, MatchCandidate target, Base base) {
		SafetyContextProposalData c = new SafetyContextProposalData();
		c.copySharedFrom(proto);
		c.setUuid(UUID.randomUUID());
		c.setOrg(base.rd().getOrg());
		c.setReleaseUuid(base.rd().getUuid());
		c.setReleaseComponent(base.rd().getComponent());
		c.setScope(target.scope());
		c.setScopeUuid(target.scopeUuid());
		c.setSourceArtifact(base.artifactUuid());
		c.setSourceDocumentHash(base.documentHash());
		c.setSpecCommit(Cdx20DocumentReader.CDX_2_0_DEV_PINNED_COMMIT);
		c.setDocSerialNumber(clipStored(base.doc().getSerialNumber()));
		c.setDocVersion(base.doc().getVersion());
		c.setUploadedBy(base.actor());
		c.setOriginBinding(base.belongsTo());
		c.setIssuerClassDerived(base.derived());
		c.setIssuerClassEffective(base.issuer().effective());
		c.setIssuerOverride(base.override());
		c.setOverrideHonoured(base.issuer().overrideHonoured());
		c.setElevatedByOverride(base.issuer().elevatedByOverride());
		if (base.override() != null) c.setOverrideActor(base.actor());
		if (base.issuer().overrideIgnored()) c.addNote(Note.OVERRIDE_IGNORED);
		c.setImportMode(base.importMode());
		c.setLineageKey(base.lineageKey());
		// SAFE-3 REQ-308: the recheck judges the row on the credential that uploaded it.
		c.setUploadCredentialKind(base.credential().kind());
		c.setUploadCredential(base.credential().uuid());
		c.setUploadFawAtTarget(base.fawAtTarget() ? ImportAuthorityCheck.YES : ImportAuthorityCheck.NO);
		c.setGateRule(proto.getGateRule() == null && base.stageForAuthority() ? GateRule.NO_FINDING_ANALYSIS_WRITE : proto.getGateRule());
		return c;
	}

	/** A short, control-character-free rendering of an uploaded value for a message. */
	static String clip(String value) {
		return SafetyContextDocumentStatements.clip(value);
	}

	private static String clipStored(String value) {
		return value == null || value.length() <= 256 ? value : value.substring(0, 256);
	}

	private static ImportSummary refused(String message) {
		ImportSummary s = new ImportSummary();
		s.setStatementsTotal(1);
		s.setStatementsErrored(1);
		s.setErrorMessages(List.of(message));
		return s;
	}

	private static void setMessages(ImportSummary summary, List<String> messages) {
		if (messages.isEmpty()) return;
		summary.setErrorMessages(List.copyOf(messages.size() > ImportSummary.MAX_ERROR_MESSAGES
			? messages.subList(0, ImportSummary.MAX_ERROR_MESSAGES) : messages));
	}
}
