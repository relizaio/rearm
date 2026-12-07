/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.TrustAction;
import io.reliza.model.WhoUpdated;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;
import io.reliza.service.SafetyContextTrustPolicy.BaselineInput;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * Phase B of a SAFETY_CONTEXT import: all writes for one upload in one new transaction. Any
 * exception rolls the whole import back; the handler turns it into an "aborted, nothing stored"
 * summary. Candidates arrive validated, matched and targeted (phase A has no writes).
 *
 * <p>Every candidate's {@code levelChange} is its baseline (SAFE-2,
 * {@link SafetyContextTrustPolicy#baseline}), read for the whole upload under the package line
 * locks before anything is written, so the outcome does not depend on asset order.
 *
 * <p>Pending cap (SAFE-8 REQ-808): the upload also takes its release's pending cap key
 * ({@link #pendingCapKey}) with the line locks, reads the release's PENDING count after them, and
 * is refused whole ({@link PendingCapExceededException}) when the rows it stores PENDING, net of
 * the PENDING rows it supersedes, grow the release past the cap.
 */
@Service
public class SafetyContextImportWriter {

	/**
	 * Counts for the summary; see {@code SafetyContextImportService} for the invariant.
	 * {@code demotedNoAnalysisWrite}: staged levels whose gate rule is NO_FINDING_ANALYSIS_WRITE, a
	 * subset of {@code created} (SAFE-1 REQ-108). {@code unmatched}: staged levels with matchStatus
	 * UNMATCHED or AMBIGUOUS; {@code awaitingReconcile}: staged levels with matchStatus SBOM_PENDING
	 * (SAFE-3 REQ-313); disjoint subsets of {@code created}.
	 */
	public record Counts(int created, int autoAccepted, int autoRejected, int unchanged, int unmatched,
			int demotedNoAnalysisWrite, int awaitingReconcile) {}

	/** The upload would leave {@code after} PENDING proposals on its release, more than {@code cap}. */
	public static class PendingCapExceededException extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final long after;
		private final int cap;

		PendingCapExceededException(long after, int cap) {
			super("Pending cap exceeded: " + after + " > " + cap);
			this.after = after;
			this.cap = cap;
		}

		public long getAfter() {
			return after;
		}

		public int getCap() {
			return cap;
		}
	}

	@Autowired private SafetyContextService service;
	@Autowired private ImportVerdictResolver verdictResolver;

	/** PENDING proposals one release may hold after an upload that grows them; only tests change it. */
	int maxPendingPerRelease = SafetyContextImportService.MAX_PENDING_PER_RELEASE;

	/**
	 * The advisory key (lock {@code SAFETY_CONTEXT}) that serializes uploads to one release for the
	 * pending cap. It never equals a line key, which starts with the org uuid.
	 */
	public static String pendingCapKey(ReleaseChain chain) {
		return String.join("|", "pendingcap", chain.org().toString(), String.valueOf(chain.release()));
	}

	/**
	 * True when an upload that stores {@code created} PENDING rows and supersedes
	 * {@code supersededPending} PENDING rows, on a release holding {@code before}, grows the PENDING
	 * set and leaves more than {@code cap}.
	 */
	static boolean exceedsPendingCap(long before, int created, int supersededPending, int cap) {
		return created - supersededPending > 0 && before - supersededPending + created > cap;
	}

	/**
	 * The per-candidate step order below (identity no-op, baseline, cross-document note, forced
	 * stage, gate, import mode, rejected-level hold, other-lineage flags, accept or stage) is written
	 * a second time in
	 * {@code SafetyContextRecheckPolicy.decide}, the recheck's copy for rows already stored (SAFE-3
	 * REQ-309, d10): a change to one is made to the other.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Counts importAll(List<SafetyContextProposalData> candidates, ReleaseChain chain, ImportMode importMode,
			WhoUpdated wu) {
		Set<String> keys = candidates.stream().map(SafetyContextData::lineLockKey).collect(Collectors.toSet());
		keys.add(pendingCapKey(chain));
		service.lockCoarse(keys);
		long before = service.countPending(chain.org(), chain.release());
		int supersededPending = 0;
		Map<UUID, Baseline> baselines = readBaselines(candidates, chain);
		SafetyContextHoldReads holdReads = new SafetyContextHoldReads();
		int created = 0;
		int autoAccepted = 0;
		int autoRejected = 0;
		int unchanged = 0;
		int unmatched = 0;
		int demotedNoAnalysisWrite = 0;
		int awaitingReconcile = 0;
		for (SafetyContextProposalData c : candidates) {
			Optional<SafetyContextRecordData> active = service.findActiveAtIdentity(c);
			// Re-imports never re-stage: identical to the ACTIVE record, or to a pending or rejected
			// proposal of the same lineage, is a no-op (a rejection that undid an upload does not count).
			if (active.isPresent() && c.getSourceAssertionHash().equals(active.get().getSourceAssertionHash())) {
				unchanged++;
				continue;
			}
			if (service.existsUndecidedOrRejectedWithHash(c)) {
				unchanged++;
				continue;
			}
			Baseline baseline = baselines.get(c.getUuid());
			c.setLevelChange(baseline.levelChange());
			c.setComparedRecordUuid(baseline.record() == null ? null : baseline.record().getUuid());
			c.setComparedWith(baseline.comparedWith());
			if (active.isPresent() && c.getLevelChange() != LevelChange.UNCHANGED
					&& !c.getSourceDocumentHash().equals(active.get().getSourceDocumentHash())) {
				c.addNote(Note.CROSS_DOC_CONFLICT);
				c.setConflictFlag(true);
			}

			TrustAction gateAction;
			if (c.getGateRule() != null) {
				// Phase A already forced a stage (unmatched, ambiguous, SBOM pending, intra-asset
				// conflict, or a scope wider than the uploader may set).
				gateAction = TrustAction.STAGE;
			} else {
				SafetyContextTrustPolicy.Gate gate = SafetyContextTrustPolicy.gate(c.getIssuerClassEffective(),
					c.getLevelNote(), c.getLevelRank(), c.getLevelChange());
				c.setGateRule(gate.rule());
				gateAction = gate.action();
			}
			TrustAction action = verdictResolver.resolve(gateAction, importMode).action();
			if (action == TrustAction.REJECT) {
				autoRejected++;
				continue;
			}
			if (action == TrustAction.STAGE && gateAction == TrustAction.AUTO_ACCEPT) {
				c.addNote(Note.USER_MODE_STAGE);
			}
			// SAFE-68: a level a reviewer rejected is not accepted automatically until one is accepted.
			if (action == TrustAction.AUTO_ACCEPT && service.rejectedLevelHeld(c, holdReads)) {
				action = TrustAction.STAGE;
				c.setGateRule(GateRule.PREVIOUSLY_REJECTED);
			}

			if (service.supersedePendingOfLineage(c, wu)) supersededPending++;
			List<SafetyContextProposalData> otherLineages = service.findAllPendingAtIdentity(c);
			if (!otherLineages.isEmpty()) {
				c.addNote(Note.CROSS_DOC_CONFLICT);
				c.setConflictFlag(true);
				for (SafetyContextProposalData other : otherLineages) {
					if (!other.isConflictFlag()) {
						other.setConflictFlag(true);
						service.saveProposal(other, wu);
					}
				}
			}

			if (action == TrustAction.AUTO_ACCEPT) {
				AcceptedVia via = c.getIssuerClassEffective() == IssuerClass.SELF ? AcceptedVia.AUTO_SELF : AcceptedVia.AUTO_VENDOR;
				SafetyContextRecordData record = service.upsertActive(c, via, c.getUploadedBy(), null, wu);
				c.setStatus(ProposalStatus.ACCEPTED);
				c.setActedBy(c.getUploadedBy());
				c.setActedAt(Instant.now());
				c.setAcceptedRecordUuid(record.getUuid());
				service.saveProposal(c, wu);
				autoAccepted++;
			} else {
				c.setStatus(ProposalStatus.PENDING);
				service.saveProposal(c, wu);
				created++;
				if (c.getMatchStatus() == MatchStatus.UNMATCHED || c.getMatchStatus() == MatchStatus.AMBIGUOUS) unmatched++;
				if (c.getMatchStatus() == MatchStatus.SBOM_PENDING) awaitingReconcile++;
				if (c.getGateRule() == GateRule.NO_FINDING_ANALYSIS_WRITE) demotedNoAnalysisWrite++;
			}
		}
		if (exceedsPendingCap(before, created, supersededPending, maxPendingPerRelease)) {
			throw new PendingCapExceededException(before - supersededPending + created, maxPendingPerRelease);
		}
		return new Counts(created, autoAccepted, autoRejected, unchanged, unmatched, demotedNoAnalysisWrite,
			awaitingReconcile);
	}

	/**
	 * Every candidate's baseline, read before the upload writes anything. An ORG-scope candidate's
	 * family is the whole org, so ORG and narrower candidates are read apart (an upload has one
	 * scope, so this is one read set in practice).
	 */
	private Map<UUID, Baseline> readBaselines(List<SafetyContextProposalData> candidates, ReleaseChain chain) {
		Map<Boolean, List<SafetyContextProposalData>> byOrgWide = candidates.stream()
			.collect(Collectors.partitioningBy(c -> c.getScope() == AnalysisScope.ORG));
		Map<UUID, Baseline> out = new HashMap<>();
		for (Map.Entry<Boolean, List<SafetyContextProposalData>> group : byOrgWide.entrySet()) {
			if (group.getValue().isEmpty()) continue;
			BaselineInput in = service.readBaselineInput(chain, chain.component(), group.getKey(), group.getValue());
			for (SafetyContextProposalData c : group.getValue()) {
				out.put(c.getUuid(), SafetyContextTrustPolicy.baseline(c, c.getScope(), in));
			}
		}
		return out;
	}
}
