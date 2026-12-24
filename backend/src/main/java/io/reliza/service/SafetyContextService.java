/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.AdvisoryLockKey;
import io.reliza.common.CommonVariables.TableName;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelKey;
import io.reliza.model.SafetyContextData.LineKey;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextProposal;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Row;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.PendingSummary;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextLevelDecisionRow;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRejectionRow;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;
import io.reliza.service.SafetyContextTrustPolicy.BaselineInput;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextTrustPolicy.Rejection;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;

/**
 * Persistence for safety-context proposals and records: every save goes through the audit path
 * (audit row, revision, WhoUpdated), locks are advisory on the package line key
 * ({@link SafetyContextData#lineLockKey}; an import also takes its release's pending cap key,
 * {@link SafetyContextImportWriter#pendingCapKey}, in the same sorted set), and an accepted level
 * becomes the one ACTIVE record of its identity, superseding the previous one. Bulk reject
 * ({@link #rejectAll}) takes the same line locks as a single decision, then the row locks in uuid
 * order.
 */
@Slf4j
@Service
public class SafetyContextService {

	/** Same text for a missing row and a forbidden one, so a uuid's existence does not leak. */
	public static final String NOT_FOUND = "Safety context entry not found";

	public static final int MAX_PAGE = 500;

	public static final int MAX_TEXT = 2000;

	static final String NOT_PENDING = "Safety context proposal is not pending (was %s)";

	static final String BASELINE_CHANGED = "The current level changed since you opened this proposal; review it again";

	/** Orders uuids as PostgreSQL orders the uuid type (by their lower-case text). */
	static final Comparator<UUID> UUID_ORDER = Comparator.comparing(UUID::toString);

	/** Records read at a release's scope targets before the inventory filter. */
	static final int RELEASE_TARGET_CAP = 5000;

	@PersistenceContext private EntityManager entityManager;

	@Autowired private SafetyContextProposalRepository proposalRepository;
	@Autowired private SafetyContextRecordRepository recordRepository;
	@Autowired private AuditService auditService;
	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;

	/** The coarse key: org, scope target, component purl, scheme. Component-wide reads use it. */
	public static String coarseKey(SafetyContextData d) {
		return String.join("|", d.getOrg().toString(), d.getScope().name(), blank(d.getScopeUuid()),
			d.getComponentPurl(), d.getSchemeKey());
	}

	/**
	 * Takes the advisory locks for {@code keys} (package line keys, {@link SafetyContextData#lineLockKey})
	 * in sorted order (consistent order avoids deadlock).
	 */
	public void lockCoarse(Collection<String> keys) {
		for (String key : new TreeSet<>(keys)) {
			proposalRepository.lockCoarseKey(AdvisoryLockKey.SAFETY_CONTEXT.getQueryVal(), key);
		}
	}

	public Optional<SafetyContextRecordData> findActiveAtIdentity(SafetyContextData d) {
		return recordRepository.findActiveAtIdentity(d.getOrg().toString(), d.getScope().name(),
			blank(d.getScopeUuid()), d.getComponentPurl(), d.getSchemeKey(), blank(d.getBlueprintRefId()),
			blank(d.getAssetRefId())).map(SafetyContextRecordData::dataFromRecord);
	}

	public Optional<SafetyContextProposalData> findPendingAtIdentity(SafetyContextProposalData d) {
		return proposalRepository.findPendingAtIdentity(d.getOrg().toString(), d.getScope().name(),
			blank(d.getScopeUuid()), d.getComponentPurl(), d.getSchemeKey(), blank(d.getBlueprintRefId()),
			blank(d.getAssetRefId()), d.getLineageKey()).map(SafetyContextProposalData::dataFromRecord);
	}

	public List<SafetyContextProposalData> findAllPendingAtIdentity(SafetyContextData d) {
		return proposalRepository.findAllPendingAtIdentity(d.getOrg().toString(), d.getScope().name(),
			blank(d.getScopeUuid()), d.getComponentPurl(), d.getSchemeKey(), blank(d.getBlueprintRefId()),
			blank(d.getAssetRefId())).stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	/**
	 * A PENDING proposal of the lineage with the same assertion hash, or a REJECTED one other than
	 * the undo of an upload (REJECTED without a kind counts as REVIEWED).
	 */
	public boolean existsUndecidedOrRejectedWithHash(SafetyContextProposalData d) {
		return proposalRepository.existsUndecidedOrRejectedWithHash(d.getOrg().toString(), d.getScope().name(),
			blank(d.getScopeUuid()), d.getComponentPurl(), d.getSchemeKey(), blank(d.getBlueprintRefId()),
			blank(d.getAssetRefId()), d.getLineageKey(), d.getSourceAssertionHash(), RejectKind.UPLOAD_UNDONE.name());
	}

	public List<SafetyContextRecordData> findActiveAtCoarseKey(SafetyContextData d) {
		return recordRepository.findActiveAtCoarseKey(d.getOrg().toString(), d.getScope().name(),
			blank(d.getScopeUuid()), d.getComponentPurl(), d.getSchemeKey())
			.stream().map(SafetyContextRecordData::dataFromRecord).toList();
	}

	public long countPending(UUID org, UUID release) {
		return proposalRepository.countPendingByOrgAndRelease(org.toString(), release.toString());
	}

	/**
	 * The distinct component purls, as stored, of the PENDING proposals uploaded on any of {@code releases}
	 * in {@code org} (SAFE-70 d5); null purls dropped. An empty input reads nothing.
	 */
	public Set<String> pendingPurlsUploadedOn(UUID org, Collection<UUID> releases) {
		if (org == null || releases == null || releases.isEmpty()) return Set.of();
		StringBuilder joined = new StringBuilder();
		for (UUID r : releases) {
			if (r == null) continue;
			if (joined.length() > 0) joined.append(',');
			joined.append(r);
		}
		if (joined.length() == 0) return Set.of();
		Set<String> out = new HashSet<>();
		for (String purl : proposalRepository.findPendingComponentPurlsByOrgAndReleaseIn(org.toString(),
				joined.toString(), ProposalStatus.PENDING.name())) {
			if (purl != null) out.add(purl);
		}
		return Collections.unmodifiableSet(out);
	}

	public SafetyContextProposalData saveProposal(SafetyContextProposalData d, WhoUpdated wu) {
		SafetyContextProposal e = proposalRepository.findById(d.getUuid()).orElse(null);
		if (e == null) {
			e = new SafetyContextProposal();
			e.setUuid(d.getUuid());
		} else {
			auditService.createAndSaveAuditRecord(TableName.SAFETY_CONTEXT_PROPOSAL, e);
			e.setRevision(e.getRevision() + 1);
			e.setLastUpdatedDate(ZonedDateTime.now());
		}
		e.setRecordData(d.toRecordData());
		e = (SafetyContextProposal) WhoUpdated.injectWhoUpdatedData(e, wu);
		return SafetyContextProposalData.dataFromRecord(proposalRepository.save(e));
	}

	public SafetyContextRecordData saveRecord(SafetyContextRecordData d, WhoUpdated wu) {
		SafetyContextRecord e = recordRepository.findById(d.getUuid()).orElse(null);
		if (e == null) {
			e = new SafetyContextRecord();
			e.setUuid(d.getUuid());
		} else {
			auditService.createAndSaveAuditRecord(TableName.SAFETY_CONTEXT_RECORD, e);
			e.setRevision(e.getRevision() + 1);
			e.setLastUpdatedDate(ZonedDateTime.now());
		}
		e.setRecordData(d.toRecordData());
		e = (SafetyContextRecord) WhoUpdated.injectWhoUpdatedData(e, wu);
		return SafetyContextRecordData.dataFromRecord(recordRepository.save(e));
	}

	/**
	 * Makes {@code proposal} the ACTIVE record of its identity: the previous ACTIVE record, if any,
	 * becomes SUPERSEDED and points at the new one. Caller holds the coarse lock and saves the
	 * proposal afterwards.
	 */
	public SafetyContextRecordData upsertActive(SafetyContextProposalData proposal, AcceptedVia via, UUID acceptedBy,
			String comment, WhoUpdated wu) {
		SafetyContextRecordData record = new SafetyContextRecordData();
		record.copySharedFrom(proposal);
		record.setUuid(UUID.randomUUID());
		record.setProposalUuid(proposal.getUuid());
		record.setAcceptedVia(via);
		record.setAcceptedBy(acceptedBy);
		record.setAcceptedAt(Instant.now());
		record.setAcceptedByUploader(acceptedBy != null && acceptedBy.equals(proposal.getUploadedBy()));
		record.setAcceptComment(comment);
		Optional<SafetyContextRecordData> active = findActiveAtIdentity(proposal);
		if (active.isPresent()) {
			SafetyContextRecordData old = active.get();
			old.setStatus(RecordStatus.SUPERSEDED);
			old.setSupersededBy(record.getUuid());
			// Free the partial unique index before the new ACTIVE row is inserted.
			saveRecord(old, wu);
			recordRepository.flush();
		}
		return saveRecord(record, wu);
	}

	/**
	 * Marks the PENDING proposal of the same lineage at this identity SUPERSEDED, if there is one,
	 * recording {@code incoming} as its {@code supersededByProposal} (so undoing the upload of
	 * {@code incoming} can restore it). Returns whether a row was superseded.
	 */
	public boolean supersedePendingOfLineage(SafetyContextProposalData incoming, WhoUpdated wu) {
		Optional<SafetyContextProposalData> pending = findPendingAtIdentity(incoming);
		if (pending.isPresent() && !pending.get().getUuid().equals(incoming.getUuid())) {
			SafetyContextProposalData p = pending.get();
			p.setStatus(ProposalStatus.SUPERSEDED);
			p.setActedAt(Instant.now());
			p.setSupersededByProposal(incoming.getUuid());
			saveProposal(p, wu);
			proposalRepository.flush();
			return true;
		}
		return false;
	}

	/** True when {@code row} is stored in {@code org} (SAFE-8 REQ-822: bulk reject acts only on these). */
	public static boolean inOrg(SafetyContextData row, UUID org) {
		return row != null && org != null && org.equals(row.getOrg());
	}

	/**
	 * Accepts a PENDING proposal by hand. An unmatched or ambiguous proposal needs
	 * {@code componentUuid}, which must be one of the release's components. A downgrade against the
	 * baseline (recomputed now under the line lock, not at import) needs a non-blank comment.
	 */
	@Transactional
	public SafetyContextProposalData accept(UUID uuid, UUID componentUuid, String comment, WhoUpdated wu)
			throws RelizaException {
		return accept(uuid, componentUuid, comment, null, wu);
	}

	/**
	 * {@link #accept(UUID, UUID, String, WhoUpdated)} that, when {@code expectedBaseline} is set,
	 * refuses before any write unless the baseline recomputed under the line lock has that token
	 * ({@link SafetyContextTrustPolicy#baselineToken}, SAFE-8 REQ-803).
	 */
	@Transactional
	public SafetyContextProposalData accept(UUID uuid, UUID componentUuid, String comment, String expectedBaseline,
			WhoUpdated wu) throws RelizaException {
		checkText(comment, "comment");
		SafetyContextProposal e = lockedForDecision(uuid);
		SafetyContextProposalData d = SafetyContextProposalData.dataFromRecord(e);
		if (d.getGateRule() == GateRule.INTRA_ASSET_CONFLICT) {
			throw new RelizaException("The asset declares conflicting levels for this scheme; reject it and correct the document");
		}
		if (componentUuid != null || d.getMatchStatus() != MatchStatus.MATCHED) {
			if (componentUuid == null) {
				throw new RelizaException("Choose the release component this level applies to");
			}
			SbomComponentService.ReleaseComponentPurls rc = sbomComponentService.resolveReleaseComponentPurls(d.getReleaseUuid());
			if (!d.getOrg().equals(rc.org()) || !rc.canonicalByComponent().containsKey(componentUuid)) {
				throw new RelizaException("The chosen component is not part of this release");
			}
			d.setSbomComponentUuid(componentUuid);
		}
		Baseline baseline = baselineAtDecision(d);
		if (expectedBaseline != null && !expectedBaseline.equals(SafetyContextTrustPolicy.baselineToken(uuid, baseline))) {
			throw new RelizaException(BASELINE_CHANGED);
		}
		LevelChange change = baseline.levelChange();
		d.setLevelChange(change);
		d.setComparedRecordUuid(baseline.record() == null ? null : baseline.record().getUuid());
		d.setComparedWith(baseline.comparedWith());
		if ((change == LevelChange.DOWNGRADE || change == LevelChange.UNCOMPARABLE)
				&& (comment == null || comment.isBlank())) {
			throw new RelizaException("Accepting a level lower than, or not comparable with, the current one needs a comment");
		}
		UUID actor = actorOf(wu);
		SafetyContextRecordData record = upsertActive(d, AcceptedVia.MANUAL, actor, comment, wu);
		d.setStatus(ProposalStatus.ACCEPTED);
		d.setActedBy(actor);
		d.setActedAt(Instant.now());
		d.setAcceptComment(comment);
		d.setAcceptedRecordUuid(record.getUuid());
		return saveProposal(d, wu);
	}

	@Transactional
	public SafetyContextProposalData reject(UUID uuid, String reason, WhoUpdated wu) throws RelizaException {
		checkText(reason, "reason");
		SafetyContextProposalData d = SafetyContextProposalData.dataFromRecord(lockedForDecision(uuid));
		d.setStatus(ProposalStatus.REJECTED);
		d.setRejectReason(reason);
		d.setRejectKind(RejectKind.REVIEWED);
		d.setActedBy(actorOf(wu));
		d.setActedAt(Instant.now());
		return saveProposal(d, wu);
	}

	/** A PENDING proposal and the baseline accept would compare it with now (SAFE-8 REQ-801). */
	public record DecisionBaseline(SafetyContextProposalData proposal, Baseline baseline) {}

	/**
	 * The decision baseline of a PENDING proposal, computed as {@link #accept} computes it, in one
	 * read-only REPEATABLE READ transaction so its head reads see one snapshot. Takes no lock and
	 * writes nothing.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public DecisionBaseline decisionBaseline(UUID uuid) throws RelizaException {
		SafetyContextProposalData d = getProposal(uuid).orElseThrow(() -> new RelizaException(NOT_FOUND));
		if (d.getStatus() != ProposalStatus.PENDING) {
			throw new RelizaException(String.format(NOT_PENDING, d.getStatus()));
		}
		return new DecisionBaseline(d, baselineAtDecision(d));
	}

	/**
	 * Rejects every PENDING proposal of {@code uuids} that is stored in {@code org}, in one
	 * transaction (SAFE-8 REQ-806): (1) a uuid with no row, or a row of another org, is NOT_FOUND and
	 * neither locked nor written; the line locks of the rest are taken in sorted order; (2) in
	 * ascending uuid order each row is locked, re-read and rejected only if still PENDING
	 * (ALREADY_DECIDED with its status otherwise); (3) the rejections are flushed; (4) with
	 * UPLOAD_UNDONE, each row a rejected row had superseded is restored to PENDING when it still can
	 * be (REQ-821). Nothing is caught: any failure rolls every row of the call back. The caller has
	 * already checked Finding Analysis write on every uuid it passes.
	 *
	 * @return one row per distinct uuid, then one RESTORED row per restored proposal, ascending by
	 * uuid within each group
	 */
	@Transactional
	public List<Row> rejectAll(UUID org, Collection<UUID> uuids, String reason, RejectKind rejectKind, UUID batch,
			WhoUpdated wu) throws RelizaException {
		checkText(reason, "reason");
		Map<UUID, Row> out = new TreeMap<>(UUID_ORDER);
		Map<UUID, SafetyContextProposal> bound = new TreeMap<>(UUID_ORDER);
		Set<String> lineKeys = new HashSet<>();
		for (UUID uuid : new TreeSet<>(uuids)) {
			SafetyContextProposal e = proposalRepository.findById(uuid).orElse(null);
			SafetyContextProposalData d = e == null ? null : SafetyContextProposalData.dataFromRecord(e);
			if (!inOrg(d, org)) {
				out.put(uuid, new Row(uuid, Outcome.NOT_FOUND, null));
				continue;
			}
			bound.put(uuid, e);
			lineKeys.add(SafetyContextData.lineLockKey(d));
		}
		lockCoarse(lineKeys);
		Instant actedAt = Instant.now();
		UUID actor = actorOf(wu);
		Map<UUID, SafetyContextProposalData> rejected = new TreeMap<>(UUID_ORDER);
		for (Map.Entry<UUID, SafetyContextProposal> entry : bound.entrySet()) {
			SafetyContextProposal e = entry.getValue();
			entityManager.refresh(e, LockModeType.PESSIMISTIC_WRITE);
			SafetyContextProposalData d = SafetyContextProposalData.dataFromRecord(e);
			if (!inOrg(d, org)) {
				out.put(entry.getKey(), new Row(entry.getKey(), Outcome.NOT_FOUND, null));
				continue;
			}
			if (d.getStatus() != ProposalStatus.PENDING) {
				out.put(entry.getKey(), new Row(entry.getKey(), Outcome.ALREADY_DECIDED, d.getStatus()));
				continue;
			}
			d.setStatus(ProposalStatus.REJECTED);
			d.setRejectReason(reason);
			d.setRejectKind(rejectKind);
			d.setRejectBatch(batch);
			d.setActedBy(actor);
			d.setActedAt(actedAt);
			rejected.put(entry.getKey(), saveProposal(d, wu));
			out.put(entry.getKey(), new Row(entry.getKey(), Outcome.REJECTED, ProposalStatus.REJECTED));
		}
		// Free the PENDING unique index of the rejected rows before any restore re-enters it.
		proposalRepository.flush();
		List<Row> rows = new ArrayList<>(out.values());
		if (rejectKind == RejectKind.UPLOAD_UNDONE && !rejected.isEmpty()) {
			for (UUID y : restoreSuperseded(org, rejected, wu)) {
				rows.add(new Row(y, Outcome.RESTORED, ProposalStatus.PENDING));
			}
		}
		return rows;
	}

	/**
	 * Restores, in ascending uuid order, each SUPERSEDED proposal of {@code org} whose
	 * supersededByProposal is a row of {@code rejected}, when under its row lock it is still that,
	 * shares that row's identity and lineage, and no PENDING row of the lineage holds the identity.
	 * Writes only status PENDING and clears actedAt and supersededByProposal (SAFE-8 REQ-807, REQ-821).
	 * The caller holds the line locks of every rejected row, which are the restored rows' too.
	 */
	private List<UUID> restoreSuperseded(UUID org, Map<UUID, SafetyContextProposalData> rejected, WhoUpdated wu) {
		Map<UUID, List<String>> byRelease = new HashMap<>();
		for (SafetyContextProposalData x : rejected.values()) {
			if (x.getReleaseUuid() == null) continue;
			byRelease.computeIfAbsent(x.getReleaseUuid(), r -> new ArrayList<>()).add(x.getUuid().toString());
		}
		Map<UUID, SafetyContextProposal> candidates = new TreeMap<>(UUID_ORDER);
		for (Map.Entry<UUID, List<String>> e : byRelease.entrySet()) {
			for (SafetyContextProposal y : proposalRepository.findSupersededBy(org.toString(), e.getKey().toString(),
					Utils.OM.writeValueAsString(e.getValue()))) {
				candidates.put(y.getUuid(), y);
			}
		}
		List<UUID> restored = new ArrayList<>();
		for (SafetyContextProposal e : candidates.values()) {
			entityManager.refresh(e, LockModeType.PESSIMISTIC_WRITE);
			SafetyContextProposalData y = SafetyContextProposalData.dataFromRecord(e);
			SafetyContextProposalData x = y.getSupersededByProposal() == null ? null : rejected.get(y.getSupersededByProposal());
			if (!inOrg(y, org) || y.getStatus() != ProposalStatus.SUPERSEDED || x == null
					|| !sameIdentity(x, y) || !Objects.equals(x.getLineageKey(), y.getLineageKey())
					|| findPendingAtIdentity(y).isPresent()) {
				continue;
			}
			y.setStatus(ProposalStatus.PENDING);
			y.setActedAt(null);
			y.setSupersededByProposal(null);
			saveProposal(y, wu);
			proposalRepository.flush();
			restored.add(y.getUuid());
		}
		return restored;
	}

	/** The seven identity columns of the partial unique indexes (null scopeUuid and refs read as ''). */
	static boolean sameIdentity(SafetyContextData a, SafetyContextData b) {
		return Objects.equals(a.getOrg(), b.getOrg()) && a.getScope() == b.getScope()
			&& blank(a.getScopeUuid()).equals(blank(b.getScopeUuid()))
			&& Objects.equals(a.getComponentPurl(), b.getComponentPurl())
			&& Objects.equals(a.getSchemeKey(), b.getSchemeKey())
			&& blank(a.getBlueprintRefId()).equals(blank(b.getBlueprintRefId()))
			&& blank(a.getAssetRefId()).equals(blank(b.getAssetRefId()));
	}

	/** The chain of {@code d}'s upload {@code release}; without it, {@code d}'s own scope target and the org. */
	static ReleaseChain chainOf(SafetyContextData d, Optional<ReleaseData> release) {
		return chainOf(d.getOrg(), d.getScope(), d.getScopeUuid(), release);
	}

	/** {@link #chainOf(SafetyContextData, Optional)} on plain values. */
	static ReleaseChain chainOf(UUID org, AnalysisScope scope, UUID scopeUuid, Optional<ReleaseData> release) {
		if (release.isPresent()) {
			ReleaseData rd = release.get();
			return new ReleaseChain(org, rd.getUuid(), rd.getBranch(), rd.getComponent());
		}
		return new ReleaseChain(org, scope == AnalysisScope.RELEASE ? scopeUuid : null,
			scope == AnalysisScope.BRANCH ? scopeUuid : null, scope == AnalysisScope.COMPONENT ? scopeUuid : null);
	}

	/**
	 * SAFE-68: whether a reviewer's rejection holds {@code d}'s level ({@link SafetyContextTrustPolicy#rejectionHolds}).
	 * The REJECTED rows of d's (org, purl) are read once per unit through {@code reads}; only when one
	 * of d's scheme match key counts and holds d are the MANUAL records of (org, purl) read (once per
	 * unit), and only for a rejection that some same-scheme acceptance would clear on level and time
	 * is its upload release looked up (once per release per unit) to build its chain. The caller holds
	 * d's line lock; see {@link SafetyContextHoldReads} for when the memo is valid.
	 */
	public boolean rejectedLevelHeld(SafetyContextData d, SafetyContextHoldReads reads) {
		SafetyContextHoldReads.HoldReadKey key = new SafetyContextHoldReads.HoldReadKey(d.getOrg(), d.getComponentPurl());
		List<SafetyContextHoldReads.RejectionRow> rows = reads.rejections.computeIfAbsent(key, k ->
			proposalRepository.findRejectionsForHoldKey(k.org().toString(), k.componentPurl(),
				RejectKind.UPLOAD_UNDONE.name()).stream().map(SafetyContextService::rejectionRow).toList());
		String scheme = SafetyContextData.schemeMatchKey(d.getSchemeKey());
		List<SafetyContextHoldReads.RejectionRow> holding = rows.stream()
			.filter(r -> Objects.equals(scheme, SafetyContextData.schemeMatchKey(r.rejection().decision().schemeKey()))
				&& SafetyContextTrustPolicy.countsAsReviewerRejection(r.rejection().kind(), r.rejection().hasActor())
				&& SafetyContextTrustPolicy.holds(r.rejection().decision(), d))
			.toList();
		if (holding.isEmpty()) return false;
		List<LevelDecision> acceptances = reads.manualAcceptances.computeIfAbsent(key, k ->
			recordRepository.findManualAcceptancesForHoldKey(k.org().toString(), k.componentPurl(),
				AcceptedVia.MANUAL.name()).stream().map(SafetyContextService::levelDecision).toList())
			.stream().filter(a -> Objects.equals(scheme, SafetyContextData.schemeMatchKey(a.schemeKey()))).toList();
		List<Rejection> rejections = new ArrayList<>();
		for (SafetyContextHoldReads.RejectionRow row : holding) {
			Rejection r = row.rejection();
			// The chain is needed only where an acceptance passes the level and time conditions.
			if (acceptances.stream().noneMatch(a -> SafetyContextTrustPolicy.clearsOnLevelAndTime(a, r.decision(), d))) {
				rejections.add(r);
				continue;
			}
			Optional<ReleaseData> release = row.releaseUuid() == null ? Optional.empty()
				: reads.releases.computeIfAbsent(row.releaseUuid(),
					u -> sharedReleaseService.getReleaseDataLight(u, d.getOrg()));
			rejections.add(new Rejection(r.decision(), r.kind(), r.hasActor(),
				chainOf(d.getOrg(), r.decision().scope(), r.decision().scopeUuid(), release)));
		}
		return SafetyContextTrustPolicy.rejectionHolds(d, rejections, acceptances);
	}

	/** A hold read's level row as the trust policy reads it; a value that does not parse reads as null. */
	static LevelDecision levelDecision(SafetyContextLevelDecisionRow row) {
		return new LevelDecision(row.getSchemeKey(), row.getLevelRaw(), row.getLevelNormalized(),
			parseOrNull("levelRank", row.getLevelRank(), Integer::valueOf),
			parseOrNull("decidedAt", row.getDecidedAt(), Instant::parse),
			parseOrNull("scope", row.getScope(), AnalysisScope::valueOf),
			parseOrNull("scopeUuid", row.getScopeUuid(), UUID::fromString));
	}

	/** A REJECTED proposal row of a hold read, its chain not yet resolved; an unknown reject kind reads as absent. */
	static SafetyContextHoldReads.RejectionRow rejectionRow(SafetyContextRejectionRow row) {
		Rejection r = new Rejection(levelDecision(row), parseOrNull("rejectKind", row.getRejectKind(), RejectKind::valueOf),
			row.getHasActor(), null);
		return new SafetyContextHoldReads.RejectionRow(r, parseOrNull("releaseUuid", row.getReleaseUuid(), UUID::fromString));
	}

	/**
	 * Parses one stored value of a hold read; a value that does not parse is logged once at warn, with the field,
	 * the value (server-written, not document text) and the throwable, and reads as null.
	 */
	private static <T> T parseOrNull(String field, String text, Function<String, T> parse) {
		if (text == null) return null;
		try {
			return parse.apply(text);
		} catch (RuntimeException e) {
			log.warn("Safety context hold read: unreadable stored {}, read as null: value={}", field, text, e);
			return null;
		}
	}

	/** The PENDING proposals of one uploaded document version in {@code org}, ascending by uuid, at most {@code limit}. */
	public List<SafetyContextProposalData> listPendingForDocument(UUID org, UUID artifact, String hash, int limit) {
		return proposalRepository.findPendingByDocument(org.toString(), artifact.toString(), hash, limit)
			.stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	/** The PENDING proposals uploaded on a release, split by stored levelChange and SBOM_PENDING. */
	public record ReleasePendingCounts(int pending, int downgrade, int uncomparable, int awaitingSbom) {}

	public ReleasePendingCounts releaseSummary(UUID org, UUID release) {
		PendingSummary s = proposalRepository.countPendingSummary(org.toString(), release.toString(),
			LevelChange.DOWNGRADE.name(), LevelChange.UNCOMPARABLE.name(), MatchStatus.SBOM_PENDING.name());
		return new ReleasePendingCounts((int) s.getPending(), (int) s.getPendingDowngrade(),
			(int) s.getPendingUncomparable(), (int) s.getPendingAwaitingSbom());
	}

	/**
	 * The proposal's baseline at decision time. The chain is the upload release's (loaded now);
	 * without a release it is the proposal's own scope target plus the org, and the family is the
	 * proposal's {@code releaseComponent} (else its COMPONENT scope target).
	 */
	Baseline baselineAtDecision(SafetyContextProposalData d) {
		Optional<ReleaseData> ord = d.getReleaseUuid() == null ? Optional.empty()
			: sharedReleaseService.getReleaseDataLight(d.getReleaseUuid(), d.getOrg());
		ReleaseChain chain = chainOf(d, ord);
		UUID component;
		if (ord.isPresent()) {
			component = ord.get().getComponent();
		} else {
			component = d.getReleaseComponent() != null ? d.getReleaseComponent()
				: d.getScope() == AnalysisScope.COMPONENT ? d.getScopeUuid() : null;
		}
		boolean orgWide = d.getScope() == AnalysisScope.ORG;
		BaselineInput in = readBaselineInput(chain, component, orgWide, List.of(d));
		return SafetyContextTrustPolicy.baseline(d, d.getScope(), in);
	}

	/**
	 * The four head reads of REQ-214 for {@code candidates} (one upload, or one proposal): rows of
	 * all their lines together, at most 13 per candidate. No cap by design: a head summarises every
	 * older row of its group, so nothing is truncated. Caller holds the line locks.
	 */
	public BaselineInput readBaselineInput(ReleaseChain chain, UUID component, boolean orgWide,
			List<? extends SafetyContextData> candidates) {
		Set<LevelKey> levelKeys = new LinkedHashSet<>();
		Set<LineKey> lineKeys = new LinkedHashSet<>();
		for (SafetyContextData c : candidates) {
			levelKeys.add(c.levelKey());
			lineKeys.add(c.lineKey());
		}
		List<Map<String, String>> levels = new ArrayList<>();
		for (LevelKey k : levelKeys) {
			levels.add(Map.of("purl", k.componentPurl(), "scheme", k.schemeKey(), "bp", k.blueprintRefId(),
				"asset", k.assetRefId()));
		}
		List<Map<String, String>> lines = new ArrayList<>();
		for (LineKey k : lineKeys) {
			lines.add(Map.of("base", k.packageBase(), "scheme", k.schemeKey(), "bp", k.blueprintRefId(),
				"asset", k.assetRefId()));
		}
		String org = chain.org().toString();
		String release = blank(chain.release());
		String branch = blank(chain.branch());
		String comp = blank(chain.component());
		String levelJson = Utils.OM.writeValueAsString(levels);
		String lineJson = Utils.OM.writeValueAsString(lines);
		return new BaselineInput(
			records(recordRepository.findExactHeads(org, release, branch, comp, levelJson)),
			records(recordRepository.findFamilyHeads(org, release, branch, blank(component), orgWide, lineJson)),
			records(recordRepository.findChainHeads(org, release, branch, comp, lineJson)),
			records(recordRepository.findCarryHeads(org, release, branch, comp, lineJson)));
	}

	private static List<SafetyContextRecordData> records(List<SafetyContextRecord> entities) {
		return entities.stream().map(SafetyContextRecordData::dataFromRecord).toList();
	}

	/**
	 * Takes the line advisory lock (the order an import takes it in), then the row lock, and
	 * re-reads the row so a decision never acts on a state an import changed while it waited.
	 */
	private SafetyContextProposal lockedForDecision(UUID uuid) throws RelizaException {
		SafetyContextProposal e = proposalRepository.findById(uuid).orElseThrow(() -> new RelizaException(NOT_FOUND));
		lockCoarse(List.of(SafetyContextData.lineLockKey(SafetyContextProposalData.dataFromRecord(e))));
		entityManager.refresh(e, LockModeType.PESSIMISTIC_WRITE);
		ProposalStatus status = SafetyContextProposalData.dataFromRecord(e).getStatus();
		if (status != ProposalStatus.PENDING) {
			throw new RelizaException(String.format(NOT_PENDING, status));
		}
		return e;
	}

	private static void checkText(String value, String what) throws RelizaException {
		if (value != null && value.length() > MAX_TEXT) {
			throw new RelizaException("The " + what + " is longer than " + MAX_TEXT + " characters");
		}
	}

	public Optional<SafetyContextProposalData> getProposal(UUID uuid) {
		return proposalRepository.findById(uuid).map(SafetyContextProposalData::dataFromRecord);
	}

	public Optional<SafetyContextRecordData> getRecord(UUID uuid) {
		return recordRepository.findById(uuid).map(SafetyContextRecordData::dataFromRecord);
	}

	public List<SafetyContextProposalData> listProposals(UUID org, ProposalStatus status, int limit, int offset) {
		return proposalRepository.findByOrgAndStatus(org.toString(), status == null ? null : status.name(),
			page(limit), Math.max(0, offset)).stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	public List<SafetyContextProposalData> listProposalsForRelease(UUID org, UUID release, int limit, int offset) {
		return proposalRepository.findByOrgAndRelease(org.toString(), release.toString(), page(limit),
			Math.max(0, offset)).stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	/**
	 * The newest PENDING proposals uploaded on {@code release}, at most {@code limit}, unpaged and unclamped (the
	 * caller bounds {@code limit}); newest first.
	 */
	public List<SafetyContextProposalData> listPendingProposalsForRelease(UUID org, UUID release, int limit) {
		return proposalRepository.findPendingByOrgAndRelease(org.toString(), release.toString(), Math.max(0, limit))
			.stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	public List<SafetyContextProposalData> listProposalsForArtifact(UUID org, UUID artifact, int limit, int offset) {
		return proposalRepository.findByOrgAndSourceArtifact(org.toString(), artifact.toString(), page(limit),
				Math.max(0, offset))
			.stream().map(SafetyContextProposalData::dataFromRecord).toList();
	}

	/**
	 * The levels of one release's own view, unpaged (SAFE-4 architecture 3.5.1).
	 *
	 * @param levels the rows in {@link SafetyContextTrustPolicy#applied} order
	 * @param readCapReached the exact read returned {@link #RELEASE_TARGET_CAP} rows, so no carried
	 *        row was computed
	 * @param inventoryPending the release's SBOM reconcile is queued
	 * @param notAnalysableBomCount BOM documents of the release's inventory ReARM stored but could not
	 *        analyse (SAFE-36), {@code ReleaseComponentPurls.notAnalysableBomCount()}
	 * @param inventorySbomPurls the non-blank purls of the release's inventory as the SBOM index holds
	 *        them ({@code ReleaseComponentPurls.canonicalByComponent()} values), in sorted order; the
	 *        device view counts its packages over them (SAFE-56 architecture 3.1)
	 * @param inventoryOrg the org of the release's inventory ({@code ReleaseComponentPurls.org()}); null
	 *        when it has none
	 * @param inventoryCanonicalArtifacts the canonical artifacts the inventory resolved
	 *        ({@code ReleaseComponentPurls.canonicalArtifacts()}), so the device view reads the release's own
	 *        roots without resolving them again (SAFE-69 F-4)
	 */
	public record ReleaseLevels(List<AppliedLevel> levels, boolean readCapReached, boolean inventoryPending,
			int notAnalysableBomCount, Set<String> inventorySbomPurls, UUID inventoryOrg,
			Set<UUID> inventoryCanonicalArtifacts) {}

	/** Rows of one scope chain against one inventory, unpaged; {@code carryComplete} as in {@link #appliedAt}. */
	record AppliedAt(List<AppliedLevel> levels, boolean carryComplete) {}

	/**
	 * The safety levels that apply to a release, resolved the way a Finding Analysis is: a record
	 * at the release, its branch, its component or the org applies when its component purl is in
	 * the release's inventory, and per identity (purl, scheme, blueprint, asset) the most specific
	 * scope wins; a narrower row names the row it overrides. A package version without a row shows
	 * the previous version's row, marked carried (REQ-205). So a level accepted at component scope
	 * on one release shows on every release of that component that contains the package. With
	 * {@code includeSuperseded}, the superseded history at those targets is listed too.
	 * For a product release this is the product's own view; the device view
	 * ({@code SafetyContextReleaseViewService}) adds each constituent's own view.
	 */
	public List<AppliedLevel> levelsForRelease(UUID org, UUID release, boolean includeSuperseded,
			int limit, int offset) {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(release, org);
		if (ord.isEmpty()) return List.of();
		return paged(appliedFor(org, ord.get(), includeSuperseded).levels(), limit, offset);
	}

	/**
	 * The own view of release {@code n}, unpaged: {@link #levelsForRelease} before paging, with
	 * whether its exact read reached its cap and whether its inventory has a reconcile queued
	 * (SAFE-4 architecture 3.5.1). Reads only {@code n}'s chain (uuid, branch, component, org) and
	 * {@code n}'s inventory, so {@code n} may be a light release; the device view calls it per
	 * constituent and {@link #levelsForRelease} calls it for the release itself.
	 */
	public ReleaseLevels appliedFor(UUID org, ReleaseData n, boolean includeSuperseded) {
		SbomComponentService.ReleaseComponentPurls inventory = sbomComponentService.resolveReleaseComponentPurls(n.getUuid());
		Set<String> purls = inventoryPurls(inventory.canonicalByComponent().values());
		AppliedAt at = appliedAt(org, n.getUuid(), n.getBranch(), n.getComponent(), purls, includeSuperseded);
		Set<String> sbomPurls = new TreeSet<>();
		for (String p : inventory.canonicalByComponent().values()) {
			if (p != null && !p.isBlank()) sbomPurls.add(p);
		}
		return new ReleaseLevels(at.levels(), !at.carryComplete(), inventory.reconcilePending(),
				inventory.notAnalysableBomCount(), Collections.unmodifiableSet(sbomPurls), inventory.org(),
				inventory.canonicalArtifacts());
	}

	/** {@link #levelsForRelease} for a known chain and inventory, as records (carried rows included). */
	List<SafetyContextRecordData> recordsApplyingTo(UUID org, UUID release, UUID branch, UUID component,
			Set<String> inventoryPurls, boolean includeSuperseded, int limit, int offset) {
		return levelsApplyingTo(org, release, branch, component, inventoryPurls, includeSuperseded, limit, offset)
			.stream().map(AppliedLevel::record).toList();
	}

	List<AppliedLevel> levelsApplyingTo(UUID org, UUID release, UUID branch, UUID component,
			Set<String> inventoryPurls, boolean includeSuperseded, int limit, int offset) {
		return paged(appliedAt(org, release, branch, component, inventoryPurls, includeSuperseded).levels(), limit, offset);
	}

	/**
	 * Steps 3 to 5 of SAFE-4 architecture 3.4, unpaged: the exact read at the chain's targets, the
	 * carry heads when that read is under its cap, and {@link SafetyContextTrustPolicy#applied}.
	 * {@code carryComplete} is false when the exact read reached {@link #RELEASE_TARGET_CAP}.
	 */
	AppliedAt appliedAt(UUID org, UUID release, UUID branch, UUID component,
			Set<String> inventoryPurls, boolean includeSuperseded) {
		if (inventoryPurls.isEmpty()) return new AppliedAt(List.of(), true);
		List<SafetyContextRecordData> atTargets = records(recordRepository.findAtReleaseTargets(org.toString(),
				release.toString(), blank(branch), blank(component), String.join("\n", inventoryPurls),
				includeSuperseded, RELEASE_TARGET_CAP));
		boolean carryComplete = atTargets.size() < RELEASE_TARGET_CAP;
		if (!carryComplete) {
			log.warn("Safety context view: exact read reached its cap, no carried rows shown: org={} release={} cap={}",
				org, release, RELEASE_TARGET_CAP);
		}
		// Carry looks for the stored (canonical) spelling only, so one package is not carried twice.
		Set<String> carryPurls = new TreeSet<>();
		for (String p : inventoryPurls) carryPurls.add(canonicalOrSelf(p));
		List<SafetyContextRecordData> carryHeads = List.of();
		if (carryComplete) {
			Set<String> bases = new TreeSet<>();
			for (String p : carryPurls) bases.add(SafetyContextData.packageBase(p));
			carryHeads = records(recordRepository.findCarryHeadsByPackageBases(org.toString(), release.toString(),
				blank(branch), blank(component), String.join("\n", bases), RELEASE_TARGET_CAP));
			long lines = carryHeads.stream().map(SafetyContextData::lineKey).distinct().count();
			if (lines >= RELEASE_TARGET_CAP) {
				log.warn("Safety context view: carry read reached its line cap, later lines show no carried row: "
					+ "org={} release={} cap={}", org, release, RELEASE_TARGET_CAP);
			}
		}
		return new AppliedAt(SafetyContextTrustPolicy.applied(carryPurls, atTargets, carryHeads, carryComplete),
			carryComplete);
	}

	/** One page of {@code levels}: skip {@code offset}, at most {@link #page} rows. */
	static <T> List<T> paged(List<T> levels, int limit, int offset) {
		return levels.stream().skip(Math.max(0, offset)).limit(page(limit)).toList();
	}

	/** The canonical form of a purl, else the purl itself on null or a failure: the key packages are joined by. */
	public static String canonicalOrSelf(String purl) {
		try {
			String canonical = Utils.canonicalizePurl(purl);
			return canonical != null ? canonical : purl;
		} catch (RuntimeException e) {
			return purl;
		}
	}

	/**
	 * The release inventory's purls in the form the import stores on a record
	 * ({@link Utils#canonicalizePurl}, which re-encodes some characters the SBOM's own canonical
	 * form keeps), plus the stored form itself.
	 */
	static Set<String> inventoryPurls(Collection<String> sbomPurls) {
		Set<String> out = new HashSet<>();
		for (String purl : sbomPurls) {
			if (purl == null || purl.isBlank()) continue;
			out.add(purl);
			try {
				String canonical = Utils.canonicalizePurl(purl);
				if (canonical != null) out.add(canonical);
			} catch (RuntimeException e) {
				// Not parseable as a purl: the stored form above is all there is.
			}
		}
		return out;
	}

	public List<SafetyContextRecordData> listRecordsForScopeTarget(UUID org, String scope, UUID scopeUuid,
			boolean includeSuperseded, int limit, int offset) {
		return recordRepository.findByOrgAndScopeTarget(org.toString(), scope, scopeUuid.toString(),
			includeSuperseded, page(limit), Math.max(0, offset))
			.stream().map(SafetyContextRecordData::dataFromRecord).toList();
	}

	/** The human behind the call: the actor of an API-key call when known, else the caller. */
	public static UUID actorOf(WhoUpdated wu) {
		if (wu == null) return null;
		return wu.getActor() != null ? wu.getActor() : wu.getLastUpdatedBy();
	}

	static String blank(Object value) {
		return value == null ? "" : value.toString();
	}

	static int page(int limit) {
		return limit <= 0 ? 100 : Math.min(limit, MAX_PAGE);
	}
}
