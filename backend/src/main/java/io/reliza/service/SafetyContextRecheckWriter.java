/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportAuthorityCheck;
import io.reliza.model.ImportCredential;
import io.reliza.model.ImportPrincipal;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextProposal;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextRecord;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.SafetyContextProposalRepository;
import io.reliza.repositories.SafetyContextProposalRepository.SafetyContextRowRef;
import io.reliza.repositories.SafetyContextRecordRepository;
import io.reliza.service.SafetyContextRecheckPolicy.FlagOutcome;
import io.reliza.service.SafetyContextRecheckPolicy.InventoryCoverage;
import io.reliza.service.SafetyContextRecheckPolicy.Match;
import io.reliza.service.SafetyContextRecheckPolicy.MatchResult;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckInput;
import io.reliza.service.SafetyContextRecheckPolicy.RecheckOutcome;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;
import io.reliza.service.SafetyContextTrustPolicy.BaselineInput;
import io.reliza.service.SafetyContextTrustPolicy.ReleaseChain;

/**
 * SAFE-3: one recheck unit per transaction (architecture 3.7, REQ-304 to REQ-310). A unit locks the
 * package line keys (lock 60, SAFE-2's {@link SafetyContextData#lineLockKey}) of every row it may
 * write, re-reads those rows and keeps the ones still in the unit's state, then checks that the
 * release exists in the org and is settled before it reads the inventory. Decisions are
 * {@link SafetyContextRecheckPolicy}'s; this class only reads their inputs and applies the outcome
 * through {@link SafetyContextService}, with the automatic {@link WhoUpdated}. It calls nothing of
 * {@code SafetyContextImportWriter}.
 */
@Service
public class SafetyContextRecheckWriter {

	/** Rows per flag page (REQ-310). */
	public static final int FLAG_PAGE = 500;

	/** The uuid below every uuid: the keyset start of a flag pass. */
	static final String KEYSET_START = new UUID(0L, 0L).toString();

	/** How a unit ended: done, the release is pending again (stop the recheck), or the release is gone. */
	public enum UnitResult { DONE, RELEASE_PENDING, RELEASE_GONE }

	/** The two flag passes of REQ-310, in order. */
	public enum FlagTarget { PROPOSALS, RECORDS }

	/** A flag page's result and the keyset cursor of the next page (null when this was the last). */
	public record FlagPage(UnitResult result, UUID next) {}

	/** The memo key of the authority answer "now": one per distinct credential and target in a unit. */
	private record AuthorityKey(ImportPrincipal kind, UUID credential, ImportTarget target) {}

	@Autowired private SafetyContextService service;
	@Autowired private SafetyContextProposalRepository proposalRepository;
	@Autowired private SafetyContextRecordRepository recordRepository;
	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private ImportAuthorityService importAuthorityService;
	@Autowired private ImportVerdictResolver verdictResolver;

	/**
	 * Rematches one unit: the PENDING SBOM_PENDING proposals of {@code release} from one source
	 * artifact and one stored document version ({@code documentHash}, "" for a row without one;
	 * {@code artifact} null for a row without one), and the PENDING UNMATCHED ones carrying
	 * INVENTORY_NOT_ANALYSABLE without NOT_IN_RELEASE_INVENTORY (SAFE-36 REQ-3620). Rows are decided
	 * in {@code created_date}, uuid order (d14). A noted row whose purl is still UNMATCHED while the
	 * inventory carries a not-analysable BOM is dropped before the baseline read: nothing is read for
	 * it and nothing written.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public UnitResult rematchUnit(UUID org, UUID release, UUID artifact, String documentHash) {
		List<SafetyContextRowRef> refs = proposalRepository.findSbomPendingRefsOfUnit(org.toString(), release.toString(),
			artifact == null ? "" : artifact.toString(), documentHash == null ? "" : documentHash);
		if (refs.isEmpty()) return UnitResult.DONE;
		service.lockCoarse(lockKeys(org, refs));
		List<SafetyContextProposal> kept = new ArrayList<>();
		for (SafetyContextProposal e : proposalRepository.findAllById(refs.stream().map(SafetyContextRowRef::getUuid).toList())) {
			if (isRematchable(SafetyContextProposalData.dataFromRecord(e), org, release)) kept.add(e);
		}
		if (kept.isEmpty()) return UnitResult.DONE;
		kept.sort(Comparator.comparing(SafetyContextProposal::getCreatedDate).thenComparing(SafetyContextProposal::getUuid));
		WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();

		Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(release, org);
		if (ord.isEmpty()) {
			for (SafetyContextProposal e : kept) {
				SafetyContextProposalData row = SafetyContextProposalData.dataFromRecord(e);
				RecheckOutcome o = SafetyContextRecheckPolicy.decide(new RecheckInput(row, MatchResult.RELEASE_GONE,
					null, null, Optional.empty(), null, false, InventoryCoverage.ANALYSED, false), verdictResolver);
				apply(row, o, List.of(), wu);
			}
			return UnitResult.RELEASE_GONE;
		}
		SbomComponentService.ReleaseComponentPurls rc = sbomComponentService.resolveReleaseComponentPurls(release);
		if (rc.reconcilePending()) return UnitResult.RELEASE_PENDING;
		ReleaseData rd = ord.get();
		Map<String, Set<UUID>> index = SafetyContextRecheckPolicy.inventoryIndex(rc);
		InventoryCoverage coverage = SafetyContextRecheckPolicy.coverageOf(rc);
		if (coverage == InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT) {
			// SAFE-36 REQ-3620: a noted row is still undecidable while its purl is unmatched on an
			// inventory that left a BOM document unread.
			kept.removeIf(e -> {
				SafetyContextProposalData d = SafetyContextProposalData.dataFromRecord(e);
				return SafetyContextRecheckPolicy.hasNote(d, Note.INVENTORY_NOT_ANALYSABLE)
					&& SafetyContextRecheckPolicy.match(d.getComponentPurl(), index).match() == Match.UNMATCHED;
			});
			if (kept.isEmpty()) return UnitResult.DONE;
		}

		// One baseline read for the unit's rows, before any write (REQ-309).
		List<SafetyContextProposalData> rows = kept.stream().map(SafetyContextProposalData::dataFromRecord).toList();
		Map<UUID, Baseline> baselines = readBaselines(rows, rd);

		Map<AuthorityKey, ImportAuthorityCheck> memo = new HashMap<>();
		SafetyContextHoldReads holdReads = new SafetyContextHoldReads();
		for (SafetyContextProposal e : kept) {
			// Converted at the row's turn: an earlier row's other-lineage flag may have saved it.
			SafetyContextProposalData row = SafetyContextProposalData.dataFromRecord(e);
			if (!isRematchable(row, org, release)) continue;
			MatchResult match = SafetyContextRecheckPolicy.match(row.getComponentPurl(), index);
			ImportAuthorityCheck atImport = row.getUploadFawAtTarget();
			ImportAuthorityCheck now = atImport == ImportAuthorityCheck.YES ? authorityNow(row, rd, memo) : null;
			Optional<SafetyContextRecordData> active = service.findActiveAtIdentity(row);
			List<SafetyContextProposalData> others = service.findAllPendingAtIdentity(row).stream()
				.filter(p -> !p.getUuid().equals(row.getUuid()) && !Objects.equals(p.getLineageKey(), row.getLineageKey()))
				.toList();
			// SAFE-68: read under the unit's line locks.
			boolean held = service.rejectedLevelHeld(row, holdReads);
			RecheckOutcome o = SafetyContextRecheckPolicy.decide(new RecheckInput(row, match, atImport, now, active,
				baselines.get(row.getUuid()), !others.isEmpty(), coverage, held), verdictResolver);
			apply(row, o, others, wu);
		}
		return UnitResult.DONE;
	}

	/**
	 * One flag page (REQ-310): up to {@link #FLAG_PAGE} rows of {@code target} after {@code after}
	 * (keyset by uuid, null for the first page). Writes only rows whose flag changes: an audited
	 * proposal save, or an in-place record stamp (REQ-318).
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public FlagPage flagPage(UUID org, UUID release, FlagTarget target, UUID after) {
		String from = after == null ? KEYSET_START : after.toString();
		List<SafetyContextRowRef> refs = target == FlagTarget.PROPOSALS
			? proposalRepository.findRefsForFlags(org.toString(), release.toString(), from, FLAG_PAGE)
			: recordRepository.findRefsByRelease(org.toString(), release.toString(), from, FLAG_PAGE);
		if (refs.isEmpty()) return new FlagPage(UnitResult.DONE, null);
		UUID next = refs.size() == FLAG_PAGE ? refs.get(refs.size() - 1).getUuid() : null;
		service.lockCoarse(lockKeys(org, refs));
		List<UUID> uuids = refs.stream().map(SafetyContextRowRef::getUuid).toList();
		List<SafetyContextProposalData> proposals = new ArrayList<>();
		List<SafetyContextRecordData> records = new ArrayList<>();
		if (target == FlagTarget.PROPOSALS) {
			for (SafetyContextProposal e : proposalRepository.findAllById(uuids)) {
				SafetyContextProposalData d = SafetyContextProposalData.dataFromRecord(e);
				if (isFlaggable(d, org, release)) proposals.add(d);
			}
		} else {
			for (SafetyContextRecord e : recordRepository.findAllById(uuids)) {
				SafetyContextRecordData d = SafetyContextRecordData.dataFromRecord(e);
				if (d.getStatus() == RecordStatus.ACTIVE && org.equals(d.getOrg()) && release.equals(d.getReleaseUuid())) {
					records.add(d);
				}
			}
		}
		if (proposals.isEmpty() && records.isEmpty()) return new FlagPage(UnitResult.DONE, next);
		if (sharedReleaseService.getReleaseDataLight(release, org).isEmpty()) return new FlagPage(UnitResult.RELEASE_GONE, null);
		SbomComponentService.ReleaseComponentPurls rc = sbomComponentService.resolveReleaseComponentPurls(release);
		if (rc.reconcilePending()) return new FlagPage(UnitResult.RELEASE_PENDING, null);
		Map<String, Set<UUID>> index = SafetyContextRecheckPolicy.inventoryIndex(rc);
		InventoryCoverage coverage = SafetyContextRecheckPolicy.coverageOf(rc);
		boolean notAnalysable = coverage == InventoryCoverage.NOT_ANALYSABLE_BOM_PRESENT;
		WhoUpdated wu = WhoUpdated.getAutoWhoUpdated();
		for (SafetyContextProposalData d : proposals) {
			MatchResult m = SafetyContextRecheckPolicy.match(d.getComponentPurl(), index);
			FlagOutcome f = SafetyContextRecheckPolicy.flag(d, m, coverage);
			boolean intra = d.getGateRule() == GateRule.INTRA_ASSET_CONFLICT;
			switch (f.action()) {
				case UNMATCH -> {
					d.setMatchStatus(MatchStatus.UNMATCHED);
					d.setSbomComponentUuid(null);
					d.setStatusReason(notAnalysable ? SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM_AFTER_RECONCILE
						: SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM_AFTER_RECONCILE);
					d.addNote(Note.NOT_IN_RELEASE_INVENTORY);
					if (notAnalysable) d.addNote(Note.INVENTORY_NOT_ANALYSABLE);
					service.saveProposal(d, wu);
				}
				case REMATCH -> {
					d.setMatchStatus(MatchStatus.MATCHED);
					d.setSbomComponentUuid(f.component());
					d.setStatusReason(null);
					d.getNotes().remove(Note.NOT_IN_RELEASE_INVENTORY);
					d.getNotes().remove(Note.INVENTORY_NOT_ANALYSABLE);
					service.saveProposal(d, wu);
				}
				case MARK_NOT_ANALYSABLE -> {
					d.addNote(Note.INVENTORY_NOT_ANALYSABLE);
					if (!intra) d.setStatusReason(SafetyContextRecheckPolicy.REASON_NOT_IN_ANALYSED_SBOM_AFTER_RECONCILE);
					service.saveProposal(d, wu);
				}
				case CLEAR_NOT_ANALYSABLE -> {
					d.getNotes().remove(Note.INVENTORY_NOT_ANALYSABLE);
					if (!intra) {
						d.setStatusReason(m.match() == Match.UNMATCHED
							? SafetyContextRecheckPolicy.REASON_NOT_IN_SBOM_AFTER_RECONCILE : null);
					}
					service.saveProposal(d, wu);
				}
				case UNCHANGED -> { }
			}
		}
		for (SafetyContextRecordData d : records) {
			ReleaseInventory current = d.getUploadReleaseInventory();
			Optional<ReleaseInventory> stamp = SafetyContextRecheckPolicy.flag(d, current,
				SafetyContextRecheckPolicy.match(d.getComponentPurl(), index), coverage);
			if (stamp.isPresent()) recordRepository.stampUploadReleaseInventory(d.getUuid(), stamp.get().name());
		}
		return new FlagPage(UnitResult.DONE, next);
	}

	/** Copies the outcome onto the row and persists it once, plus the other lineages' flags and the record of an accept. */
	private void apply(SafetyContextProposalData row, RecheckOutcome o, List<SafetyContextProposalData> others,
			WhoUpdated wu) {
		row.setMatchStatus(o.matchStatus());
		row.setSbomComponentUuid(o.sbomComponentUuid());
		row.setGateRule(o.gateRule());
		row.setStatusReason(o.statusReason());
		row.setLevelChange(o.levelChange());
		row.setComparedRecordUuid(o.comparedRecordUuid());
		row.setComparedWith(o.comparedWith());
		// SAFE-36 REQ-3621: the note leaves the decided row (and so any record built from it);
		// decide re-adds it only for an UNMATCHED match on an inventory with a not-analysable BOM.
		if (row.getNotes() != null) row.getNotes().remove(Note.INVENTORY_NOT_ANALYSABLE);
		for (Note n : o.addNotes()) row.addNote(n);
		if (o.setConflictFlag()) row.setConflictFlag(true);
		if (o.flagOtherLineages()) {
			for (SafetyContextProposalData other : others) {
				if (!other.isConflictFlag()) {
					other.setConflictFlag(true);
					service.saveProposal(other, wu);
				}
			}
		}
		switch (o.action()) {
			case ACCEPT -> {
				SafetyContextRecordData record = service.upsertActive(row, SafetyContextRecheckPolicy.autoAcceptedVia(row),
					row.getUploadedBy(), null, wu);
				row.setStatus(ProposalStatus.ACCEPTED);
				row.setActedBy(row.getUploadedBy());
				row.setActedAt(Instant.now());
				row.setAcceptedRecordUuid(record.getUuid());
			}
			case STAGE -> row.setStatus(ProposalStatus.PENDING);
			case SUPERSEDE -> {
				row.setStatus(ProposalStatus.SUPERSEDED);
				row.setActedAt(Instant.now());
			}
			case REJECT -> {
				row.setStatus(ProposalStatus.REJECTED);
				row.setRejectReason(SafetyContextRecheckPolicy.REASON_REJECTED_BY_MODE);
				row.setActedAt(Instant.now());
			}
		}
		service.saveProposal(row, wu);
	}

	/**
	 * The recorded credential's answer now (REQ-307, REQ-322), asked with the row's own credential
	 * and target and memoised per (kind, credential, target) within the unit. A row without a
	 * recorded credential gets no call and counts as absent.
	 */
	private ImportAuthorityCheck authorityNow(SafetyContextProposalData row, ReleaseData rd,
			Map<AuthorityKey, ImportAuthorityCheck> memo) {
		if (row.getUploadCredentialKind() == null || row.getUploadCredential() == null) return null;
		ImportTarget target = ImportTarget.of(row.getScope(), rd);
		AuthorityKey key = new AuthorityKey(row.getUploadCredentialKind(), row.getUploadCredential(), target);
		return memo.computeIfAbsent(key, k -> importAuthorityService.checkStoredCredentialCanActNow(
			new ImportCredential(k.kind(), k.credential()), row.getOrg(), k.target()));
	}

	/** SAFE-2's baselines for the unit's rows; ORG-scope rows read org-wide, the others not (as the import). */
	private Map<UUID, Baseline> readBaselines(List<SafetyContextProposalData> rows, ReleaseData rd) {
		ReleaseChain chain = new ReleaseChain(rd.getOrg(), rd.getUuid(), rd.getBranch(), rd.getComponent());
		Map<UUID, Baseline> out = new HashMap<>();
		for (boolean orgWide : new boolean[] { false, true }) {
			List<SafetyContextProposalData> group = rows.stream()
				.filter(r -> (r.getScope() == AnalysisScope.ORG) == orgWide).toList();
			if (group.isEmpty()) continue;
			BaselineInput in = service.readBaselineInput(chain, chain.component(), orgWide, group);
			for (SafetyContextProposalData r : group) out.put(r.getUuid(), SafetyContextTrustPolicy.baseline(r, r.getScope(), in));
		}
		return out;
	}

	/**
	 * The in-memory twin of the two rematch unit queries ({@code FIND_SAFETY_CONTEXT_SBOM_PENDING_UNITS},
	 * {@code FIND_SAFETY_CONTEXT_PROPOSAL_REFS_BY_ARTIFACT_SBOM_PENDING}), re-checked after the line locks and
	 * at the row's turn: a PENDING row of the org and release that is SBOM_PENDING, or UNMATCHED carrying
	 * INVENTORY_NOT_ANALYSABLE and not NOT_IN_RELEASE_INVENTORY (SAFE-36 REQ-3620).
	 */
	static boolean isRematchable(SafetyContextProposalData d, UUID org, UUID release) {
		boolean undecided = d.getMatchStatus() == MatchStatus.UNMATCHED
			&& SafetyContextRecheckPolicy.hasNote(d, Note.INVENTORY_NOT_ANALYSABLE)
			&& !SafetyContextRecheckPolicy.hasNote(d, Note.NOT_IN_RELEASE_INVENTORY);
		return d.getStatus() == ProposalStatus.PENDING && (d.getMatchStatus() == MatchStatus.SBOM_PENDING || undecided)
			&& org.equals(d.getOrg()) && release.equals(d.getReleaseUuid());
	}

	/**
	 * The in-memory twin of {@code FIND_SAFETY_CONTEXT_PROPOSAL_REFS_FOR_FLAGS}, re-checked after the line locks
	 * because a row may change between the select and the lock: a PENDING row of the org and release that is
	 * MATCHED or UNMATCHED, or carries NOT_IN_RELEASE_INVENTORY or INVENTORY_NOT_ANALYSABLE (SAFE-36 REQ-3619).
	 */
	static boolean isFlaggable(SafetyContextProposalData d, UUID org, UUID release) {
		boolean noted = SafetyContextRecheckPolicy.hasNote(d, Note.NOT_IN_RELEASE_INVENTORY)
			|| SafetyContextRecheckPolicy.hasNote(d, Note.INVENTORY_NOT_ANALYSABLE);
		return d.getStatus() == ProposalStatus.PENDING
			&& (d.getMatchStatus() == MatchStatus.MATCHED || d.getMatchStatus() == MatchStatus.UNMATCHED || noted)
			&& org.equals(d.getOrg()) && release.equals(d.getReleaseUuid());
	}

	/** The line lock keys of the refs: exactly the keys an import or a decision of the same rows takes. */
	private static List<String> lockKeys(UUID org, List<SafetyContextRowRef> refs) {
		List<String> keys = new ArrayList<>();
		for (SafetyContextRowRef ref : refs) {
			SafetyContextProposalData k = new SafetyContextProposalData();
			k.setOrg(org);
			k.setComponentPurl(ref.getComponentPurl());
			k.setSchemeKey(ref.getSchemeKey());
			keys.add(SafetyContextData.lineLockKey(k));
		}
		return keys;
	}
}
