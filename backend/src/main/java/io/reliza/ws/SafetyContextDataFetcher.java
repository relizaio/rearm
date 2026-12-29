/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.InputArgument;

import lombok.extern.slf4j.Slf4j;

import io.reliza.common.CommonVariables.CallType;
import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ArtifactData;
import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;
import io.reliza.model.ProposalStatus;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.RelizaObject;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.RejectedOnOtherVersionWebDto;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Outcome;
import io.reliza.model.dto.SafetyContextBulkRejectResultWebDto.Row;
import io.reliza.model.dto.SafetyContextDecisionContextWebDto;
import io.reliza.model.dto.SafetyContextDecisionContextWebDto.BaselineDetail;
import io.reliza.model.dto.SafetyContextEntryWebDto;
import io.reliza.model.dto.SafetyContextEntryWebDto.SourceReleaseState;
import io.reliza.model.dto.SafetyContextRedaction;
import io.reliza.model.dto.SafetyContextReleaseSummaryWebDto;
import io.reliza.service.ArtifactService;
import io.reliza.service.AuthorizationService;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.ReleaseReadability;
import io.reliza.service.SafetyContextReleaseViewService;
import io.reliza.service.SafetyContextReleaseViewService.ReleaseView;
import io.reliza.service.SafetyContextReleaseViewService.SafetyViewIncompleteReason;
import io.reliza.service.SafetyContextService;
import io.reliza.service.SafetyContextService.DecisionBaseline;
import io.reliza.service.SafetyContextService.ReleasePendingCounts;
import io.reliza.service.SafetyContextTrustPolicy;
import io.reliza.service.SafetyContextTrustPolicy.AppliedLevel;
import io.reliza.service.SafetyContextTrustPolicy.Baseline;
import io.reliza.service.SafetyContextTrustPolicy.LevelDecision;
import io.reliza.service.SafetyContextVersionHints;
import io.reliza.service.SafetyContextVersionHints.RejectedVersionHint;
import io.reliza.service.SafetyContextVersionHints.VersionRejection;
import io.reliza.service.SafetyContextViewPolicy.LevelSummary;
import io.reliza.service.SafetyContextViewPolicy.ViewRow;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.UserService;

/**
 * GraphQL for SAFETY_CONTEXT imports: the review inbox, accept and reject, and the accepted
 * records of a release or component. Gated like VEX proposals (FINDING_ANALYSIS_READ / WRITE).
 * Every by-uuid call answers a missing row and a forbidden one with the same message.
 * {@code comparedRecordUuid} is returned only to a caller who may read that record (REQ-212).
 * Source-release fields are withheld unless the caller may read that release (sourceRedacted,
 * SAFE-4 REQ-409): every entry of every query and mutation passes {@link Enrichment}. The release
 * view of a product release lists each component release's own view; rows of a component release
 * the caller may not read are left out and counted ({@link SafetyContextReleaseViewService}).
 *
 * <p>SAFE-8: the decision context of a PENDING proposal (the baseline accept would compare it
 * with now, and a token accept can check); bulk reject (a selection of proposals, or every pending
 * level of one uploaded document, which undoes that upload), each row held to the call's org and
 * decided by the single reject's own Finding Analysis write check; and a release's pending summary,
 * which never refuses for lack of permission. Entries name their source release's component and
 * state only to a caller who may read that release.
 */
@Slf4j
@DgsComponent
public class SafetyContextDataFetcher {

	static final String CHOOSE_ONE = "Choose either proposals or one uploaded document";
	static final String TOO_MANY_SELECTED = "Select at most 500 proposals at a time";
	static final String REASON_NEEDED = "A reason is needed to reject several levels at once";
	static final String DOCUMENT_TOO_LARGE = "This document has more than 10000 pending levels; select them in parts";
	static final int MAX_SELECTED = 500;

	/** PENDING rows document mode reads at most (plus one, to detect more); only tests change it. */
	int maxDocumentRows = 10000;

	@Autowired private SafetyContextService safetyContextService;
	@Autowired private AuthorizationService authorizationService;
	@Autowired private UserService userService;
	@Autowired private GetOrganizationService getOrganizationService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private ArtifactService artifactService;
	@Autowired private SafetyContextReleaseViewService releaseViewService;
	@Autowired private SafetyContextVersionHints versionHints;

	/**
	 * GraphQL type SafetyContextReleaseView: one page of rows, the summary over every visible row and
	 * the completeness counts (SAFE-4 architecture 3.5.2, 3.8), the package counts and the release's
	 * creation instant (SAFE-56 architecture 3.1, 3.2), and the release's own entries among the packages
	 * (SAFE-69 d1).
	 */
	public record ReleaseViewWebDto(UUID release, Boolean productView, List<SafetyContextEntryWebDto> rows,
			Integer totalRows, List<LevelSummary> summary, Integer constituentReleaseCount,
			Integer evaluatedReleaseCount, Integer hiddenReleaseCount, Integer hiddenLevelCount,
			Integer pendingInventoryReleaseCount, Integer notAnalysableInventoryReleaseCount, Boolean complete,
			List<SafetyViewIncompleteReason> incompleteReasons, Integer inventoryComponentCount,
			Integer undeclaredComponentCount, Integer selfComponentCount, Integer selfUndeclaredComponentCount,
			String releaseCreatedAt) {}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextProposals")
	public List<SafetyContextEntryWebDto> getProposals(@InputArgument("org") UUID org,
			@InputArgument("status") ProposalStatus status, @InputArgument("limit") Integer limit,
			@InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		gateOrg(oud, org, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
		return proposals(oud, safetyContextService.listProposals(org, status, intOf(limit), intOf(offset)), org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextProposalsByRelease")
	public List<SafetyContextEntryWebDto> getProposalsByRelease(@InputArgument("org") UUID org,
			@InputArgument("release") UUID release, @InputArgument("limit") Integer limit,
			@InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		gateRelease(oud, org, release, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
		return proposals(oud, safetyContextService.listProposalsForRelease(org, release, intOf(limit), intOf(offset)), org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextProposalsBySourceArtifact")
	public List<SafetyContextEntryWebDto> getProposalsBySourceArtifact(@InputArgument("org") UUID org,
			@InputArgument("artifact") UUID artifact, @InputArgument("limit") Integer limit,
			@InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		Optional<ArtifactData> oad = artifactService.getArtifactData(artifact);
		if (oad.isPresent() && org.equals(oad.get().getOrg())) {
			authorizationService.isUserAuthorizedForObjectGraphQL(oud, PermissionFunction.FINDING_ANALYSIS_READ,
				PermissionScope.ORGANIZATION, org, List.of((RelizaObject) oad.get()), CallType.READ);
		} else {
			gateOrg(oud, org, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
		}
		return proposals(oud, safetyContextService.listProposalsForArtifact(org, artifact, intOf(limit), intOf(offset)), org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextRecordsByRelease")
	public List<SafetyContextEntryWebDto> getRecordsByRelease(@InputArgument("org") UUID org,
			@InputArgument("release") UUID release, @InputArgument("includeSuperseded") Boolean includeSuperseded,
			@InputArgument("limit") Integer limit, @InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		return releaseView(oud, org, release, includeSuperseded, limit, offset).rows();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextReleaseView")
	public ReleaseViewWebDto getReleaseView(@InputArgument("org") UUID org,
			@InputArgument("release") UUID release, @InputArgument("includeSuperseded") Boolean includeSuperseded,
			@InputArgument("limit") Integer limit, @InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		return releaseView(oud, org, release, includeSuperseded, limit, offset);
	}

	/**
	 * Gate Finding Analysis read on the release, then its view: constituent rows only where the
	 * caller holds Finding Analysis read (REQ-403), mapped through {@link #records}.
	 */
	private ReleaseViewWebDto releaseView(UserData oud, UUID org, UUID release, Boolean includeSuperseded,
			Integer limit, Integer offset) throws RelizaException {
		Optional<ReleaseData> ord = gateRelease(oud, org, release, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
		if (ord.isEmpty()) {
			return new ReleaseViewWebDto(release, false, List.of(), 0, List.of(), 0, 0, 0, 0, 0, 0, true, List.of(), null, null,
				null, null, null);
		}
		ReleaseData rd = ord.get();
		ReleaseReadability far = authorizationService.releaseReadability(oud, org, PermissionFunction.FINDING_ANALYSIS_READ);
		ReleaseView v = releaseViewService.view(org, rd, far, Boolean.TRUE.equals(includeSuperseded), intOf(limit),
			intOf(offset));
		return new ReleaseViewWebDto(v.release(), v.productView(), records(oud, v.rows(), true), v.totalRows(),
			v.summary(), v.constituentReleaseCount(), v.evaluatedReleaseCount(), v.hiddenReleaseCount(),
			v.hiddenLevelCount(), v.pendingInventoryReleaseCount(), v.notAnalysableInventoryReleaseCount(), v.complete(),
			v.incompleteReasons(), v.inventoryComponentCount(), v.undeclaredComponentCount(),
			v.selfComponentCount(), v.selfUndeclaredComponentCount(), v.releaseCreatedAt());
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextRecordsByComponent")
	public List<SafetyContextEntryWebDto> getRecordsByComponent(@InputArgument("org") UUID org,
			@InputArgument("component") UUID component, @InputArgument("includeSuperseded") Boolean includeSuperseded,
			@InputArgument("limit") Integer limit, @InputArgument("offset") Integer offset) throws RelizaException {
		UserData oud = currentUser();
		Optional<ComponentData> ocd = getComponentService.getComponentData(component);
		if (ocd.isEmpty() || !org.equals(ocd.get().getOrg())) throw new AccessDeniedException(SafetyContextService.NOT_FOUND);
		authorizationService.isUserAuthorizedForObjectGraphQL(oud, PermissionFunction.FINDING_ANALYSIS_READ,
			PermissionScope.COMPONENT, component, List.of((RelizaObject) ocd.get()), CallType.READ);
		return records(oud, safetyContextService.listRecordsForScopeTarget(org, AnalysisScope.COMPONENT.name(), component,
			Boolean.TRUE.equals(includeSuperseded), intOf(limit), intOf(offset)).stream()
			.map(r -> new ViewRow(null, null, new AppliedLevel(r, null, false, null))).toList(), false);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextSourceAssertion")
	public String getSourceAssertion(@InputArgument("uuid") UUID uuid) throws RelizaException {
		UserData oud = currentUser();
		Optional<SafetyContextProposalData> op = safetyContextService.getProposal(uuid);
		SafetyContextData row = op.isPresent() ? op.get()
			: safetyContextService.getRecord(uuid).orElseThrow(() -> new AccessDeniedException(SafetyContextService.NOT_FOUND));
		gateRowUniform(oud, row, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
		return row.getSourceAssertionJson();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "acceptSafetyContextProposal")
	public SafetyContextEntryWebDto accept(@InputArgument("uuid") UUID uuid,
			@InputArgument("component") UUID component, @InputArgument("comment") String comment,
			@InputArgument("expectedBaseline") String expectedBaseline) throws RelizaException {
		UserData oud = currentUser();
		SafetyContextProposalData d = safetyContextService.getProposal(uuid)
			.orElseThrow(() -> new AccessDeniedException(SafetyContextService.NOT_FOUND));
		gateRowUniform(oud, d, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE);
		return proposals(oud, List.of(safetyContextService.accept(uuid, component, comment, expectedBaseline,
			WhoUpdated.getWhoUpdated(oud))), null).get(0);
	}

	/**
	 * The baseline accept would compare a PENDING proposal with now (SAFE-8 REQ-801). A proposal the
	 * caller cannot list is NOT_FOUND; one it lists only through its upload release, not at its own
	 * scope, is refused naming that scope.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextDecisionContext")
	public SafetyContextDecisionContextWebDto getDecisionContext(@InputArgument("uuid") UUID uuid) throws RelizaException {
		UserData oud = currentUser();
		// REQ-801: the uniform text itself (an AccessDeniedException would answer "Not authorized").
		SafetyContextProposalData p = safetyContextService.getProposal(uuid)
			.orElseThrow(() -> new RelizaException(SafetyContextService.NOT_FOUND));
		RowAccess access = new RowAccess(oud);
		if (!access.listable(p)) throw new RelizaException(SafetyContextService.NOT_FOUND);
		if (!access.readable(p)) {
			throw new RelizaException("You need Finding Analysis read and write at the " + p.getScope().name()
				+ " scope to decide this level");
		}
		DecisionBaseline db = safetyContextService.decisionBaseline(uuid);
		Baseline b = db.baseline();
		Enrichment e = new Enrichment(oud);
		SafetyContextDecisionContextWebDto dto = new SafetyContextDecisionContextWebDto();
		dto.setProposal(e.apply(SafetyContextEntryWebDto.fromProposal(db.proposal())));
		dto.setLevelChange(b.levelChange());
		dto.setComparedWith(b.comparedWith());
		SafetyContextRecordData record = b.record();
		if (record != null) {
			// REQ-212's predicate: the record is of the proposal's org and readable at its own scope target.
			boolean full = p.getOrg().equals(record.getOrg())
				&& canReadRow(oud, record, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
			dto.setBaseline(full ? e.apply(SafetyContextEntryWebDto.fromRecord(record))
				: SafetyContextEntryWebDto.levelOnly(record));
			dto.setBaselineDetail(full ? BaselineDetail.FULL : BaselineDetail.LEVEL_ONLY);
		}
		dto.setBaselineToken(SafetyContextTrustPolicy.baselineToken(uuid, b));
		return dto;
	}

	/**
	 * Pending review counts of a release and whether the caller may read its safety data (SAFE-8
	 * REQ-810). Never refused for lack of permission: canRead is false, and the counts null, for a
	 * caller without Finding Analysis read on the release and for a release not in {@code org}.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "getSafetyContextReleaseSummary")
	public SafetyContextReleaseSummaryWebDto getReleaseSummary(@InputArgument("org") UUID org,
			@InputArgument("release") UUID release) {
		UserData oud = currentUser();
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseDataLight(release, org);
		SafetyContextReleaseSummaryWebDto dto = new SafetyContextReleaseSummaryWebDto();
		dto.setCanRead(ord.isPresent() && authorizationService.isUserAuthorizedForObject(oud,
			PermissionFunction.FINDING_ANALYSIS_READ, PermissionScope.RELEASE, release, List.of((RelizaObject) ord.get()),
			CallType.READ));
		if (dto.isCanRead()) {
			ReleasePendingCounts c = safetyContextService.releaseSummary(org, release);
			dto.setPending(c.pending());
			dto.setPendingDowngrade(c.downgrade());
			dto.setPendingUncomparable(c.uncomparable());
			dto.setPendingAwaitingSbom(c.awaitingSbom());
		}
		return dto;
	}

	/**
	 * Rejects many PENDING proposals with one reason (SAFE-8 REQ-804, REQ-805, REQ-822): a selection
	 * of uuids (kind REVIEWED), or every pending level of one uploaded document version (kind
	 * UPLOAD_UNDONE, restoring the pending levels that upload had replaced). Rows not stored in
	 * {@code org} are dropped first, for every caller; each remaining row is rejected when the caller
	 * may write it, NOT_PERMITTED when it may only list it, else NOT_FOUND (a selection) or left out
	 * (a document). Storage failures are not caught (REQ-806).
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "rejectSafetyContextProposals")
	public SafetyContextBulkRejectResultWebDto rejectMany(@InputArgument("org") UUID org,
			@InputArgument("selection") Map<String, Object> selection, @InputArgument("reason") String reason)
			throws RelizaException {
		UserData oud = currentUser();
		Object rawProposals = selection == null ? null : selection.get("proposals");
		Object rawArtifact = selection == null ? null : selection.get("sourceArtifact");
		Object rawHash = selection == null ? null : selection.get("sourceDocumentHash");
		boolean multi = rawProposals != null;
		boolean document = rawArtifact != null || rawHash != null;
		if (multi == document || (multi && !(rawProposals instanceof List<?> l && !l.isEmpty()))
				|| (document && (rawArtifact == null || rawHash == null || rawHash.toString().isBlank()))) {
			throw new RelizaException(CHOOSE_ONE);
		}
		Set<UUID> selected = new LinkedHashSet<>();
		if (multi) {
			for (Object o : (List<?>) rawProposals) selected.add(uuidOf(o));
			if (selected.size() > MAX_SELECTED) throw new RelizaException(TOO_MANY_SELECTED);
		}
		if (reason == null || reason.isBlank()) throw new RelizaException(REASON_NEEDED);
		if (reason.length() > SafetyContextService.MAX_TEXT) {
			throw new RelizaException("The reason is longer than " + SafetyContextService.MAX_TEXT + " characters");
		}

		Map<UUID, Row> rows = new HashMap<>();
		List<SafetyContextProposalData> bound = new ArrayList<>();
		if (multi) {
			for (UUID uuid : selected) {
				Optional<SafetyContextProposalData> op = safetyContextService.getProposal(uuid);
				if (op.isPresent() && SafetyContextService.inOrg(op.get(), org)) {
					bound.add(op.get());
				} else {
					rows.put(uuid, new Row(uuid, Outcome.NOT_FOUND, null));
				}
			}
		} else {
			List<SafetyContextProposalData> read = safetyContextService.listPendingForDocument(org, uuidOf(rawArtifact),
				rawHash.toString(), maxDocumentRows + 1);
			for (SafetyContextProposalData d : read) {
				if (SafetyContextService.inOrg(d, org)) bound.add(d);
			}
		}

		RowAccess access = new RowAccess(oud);
		List<UUID> writable = new ArrayList<>();
		boolean anyVisible = false;
		for (SafetyContextProposalData d : bound) {
			if (access.writable(d)) {
				writable.add(d.getUuid());
				anyVisible = true;
			} else if (access.listable(d)) {
				rows.put(d.getUuid(), new Row(d.getUuid(), Outcome.NOT_PERMITTED, d.getStatus()));
				anyVisible = true;
			} else if (multi) {
				rows.put(d.getUuid(), new Row(d.getUuid(), Outcome.NOT_FOUND, null));
			}
		}
		if (document && bound.size() > maxDocumentRows && anyVisible) {
			throw new RelizaException(DOCUMENT_TOO_LARGE);
		}

		UUID batch = UUID.randomUUID();
		List<Row> decided = writable.isEmpty() ? List.of() : safetyContextService.rejectAll(org, writable, reason,
			multi ? RejectKind.REVIEWED : RejectKind.UPLOAD_UNDONE, batch, WhoUpdated.getWhoUpdated(oud));
		List<Row> restoredRows = new ArrayList<>();
		for (Row r : decided) {
			if (r.outcome() == Outcome.RESTORED) restoredRows.add(r);
			else rows.put(r.uuid(), r);
		}
		List<Row> all = new ArrayList<>(rows.values());
		all.addAll(restoredRows);
		all.sort((a, b) -> a.uuid().toString().compareTo(b.uuid().toString()));

		SafetyContextBulkRejectResultWebDto out = new SafetyContextBulkRejectResultWebDto();
		for (Row r : all) {
			switch (r.outcome()) {
				case REJECTED -> out.setRejected(out.getRejected() + 1);
				case ALREADY_DECIDED -> out.setAlreadyDecided(out.getAlreadyDecided() + 1);
				case NOT_PERMITTED -> out.setNotPermitted(out.getNotPermitted() + 1);
				case NOT_FOUND -> out.setNotFound(out.getNotFound() + 1);
				case RESTORED -> out.setRestored(out.getRestored() + 1);
			}
		}
		out.setBatch(out.getRejected() > 0 ? batch : null);
		out.setRows(List.copyOf(all));
		log.info("Safety context bulk reject: org={} user={} mode={} rejected={} alreadyDecided={} notPermitted={} "
			+ "notFound={} restored={} batch={}", org, oud.getUuid(), multi ? "SELECTION" : "DOCUMENT", out.getRejected(),
			out.getAlreadyDecided(), out.getNotPermitted(), out.getNotFound(), out.getRestored(), out.getBatch());
		return out;
	}

	/** A GraphQL ID as a uuid; one that is not a uuid names no entry. */
	private static UUID uuidOf(Object raw) throws RelizaException {
		try {
			return UUID.fromString(raw.toString());
		} catch (IllegalArgumentException e) {
			throw new RelizaException(SafetyContextService.NOT_FOUND);
		}
	}

	/**
	 * Per-call memos of what the caller may do with rows (SAFE-8 3.1): read or write a row at its own
	 * scope target (memoised per scope and scope uuid), and list it, which is reading it or holding
	 * Finding Analysis read on its upload release (memoised per release), the rule under which the
	 * release tab lists it. Every check is made in the row's own org and never throws.
	 */
	private final class RowAccess {
		private final UserData oud;
		private final Map<String, Boolean> readable = new HashMap<>();
		private final Map<String, Boolean> writable = new HashMap<>();
		private final Map<UUID, Boolean> releaseReadable = new HashMap<>();

		RowAccess(UserData oud) {
			this.oud = oud;
		}

		boolean readable(SafetyContextData row) {
			return readable.computeIfAbsent(targetKey(row),
				k -> canReadRow(oud, row, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ));
		}

		boolean writable(SafetyContextData row) {
			return writable.computeIfAbsent(targetKey(row),
				k -> canReadRow(oud, row, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE));
		}

		boolean listable(SafetyContextData row) {
			if (readable(row)) return true;
			UUID release = row.getReleaseUuid();
			return release != null && releaseReadable.computeIfAbsent(release, r -> {
				try {
					gateRelease(oud, row.getOrg(), r, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ);
					return true;
				} catch (AccessDeniedException | RelizaException e) {
					return false;
				}
			});
		}

		private String targetKey(SafetyContextData row) {
			return row.getOrg() + "|" + row.getScope() + "|" + row.getScopeUuid();
		}
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "rejectSafetyContextProposal")
	public SafetyContextEntryWebDto reject(@InputArgument("uuid") UUID uuid,
			@InputArgument("reason") String reason) throws RelizaException {
		UserData oud = currentUser();
		SafetyContextProposalData d = safetyContextService.getProposal(uuid)
			.orElseThrow(() -> new AccessDeniedException(SafetyContextService.NOT_FOUND));
		gateRowUniform(oud, d, PermissionFunction.FINDING_ANALYSIS_WRITE, CallType.WRITE);
		return proposals(oud, List.of(safetyContextService.reject(uuid, reason, WhoUpdated.getWhoUpdated(oud))), null).get(0);
	}

	/**
	 * Proposal entries through {@link Enrichment}; with {@code hintOrg} (the three list queries), PENDING and
	 * ACCEPTED proposals of that org also carry {@code rejectedOnOtherVersion} (SAFE-72), computed after the
	 * rows so their source releases are already in the memo. Null {@code hintOrg} (accept, reject): no hint.
	 */
	private List<SafetyContextEntryWebDto> proposals(UserData oud, List<SafetyContextProposalData> data, UUID hintOrg) {
		Enrichment e = new Enrichment(oud);
		List<SafetyContextEntryWebDto> dtos = data.stream().map(d -> e.apply(SafetyContextEntryWebDto.fromProposal(d))).toList();
		if (hintOrg != null) {
			Map<UUID, RejectedVersionHint> hints = versionHints.hintsFor(hintOrg, data, e,
				r -> e.rejectionReadable(hintOrg, r));
			for (SafetyContextEntryWebDto dto : dtos) {
				RejectedVersionHint h = hints.get(dto.getUuid());
				dto.setRejectedOnOtherVersion(h == null ? null
					: new RejectedOnOtherVersionWebDto(h.version(), h.level(), h.otherVersionCount()));
			}
		}
		return dtos;
	}

	/**
	 * Record rows with the component-wide "most conservative" flag; {@code releaseView} rows also
	 * carry what they override, whether they are carried from another version, and the release
	 * they were resolved for (appliesTo*, REQ-402).
	 */
	private List<SafetyContextEntryWebDto> records(UserData oud, List<ViewRow> rows, boolean releaseView) {
		Enrichment e = new Enrichment(oud);
		Map<String, Integer> highestByCoarseKey = new HashMap<>();
		for (ViewRow row : rows) {
			SafetyContextRecordData d = row.level().record();
			if (d.getStatus() != SafetyContextRecordData.RecordStatus.ACTIVE) continue;
			String key = SafetyContextService.coarseKey(d);
			if (!highestByCoarseKey.containsKey(key)) {
				// All ACTIVE levels for this component and scheme, including other releases' assets.
				Integer highest = safetyContextService.findActiveAtCoarseKey(d).stream()
					.map(SafetyContextData::getLevelRank).filter(r -> r != null).max(Integer::compare).orElse(null);
				highestByCoarseKey.put(key, highest);
			}
		}
		return rows.stream().map(row -> {
			AppliedLevel level = row.level();
			SafetyContextRecordData d = level.record();
			SafetyContextEntryWebDto dto = e.apply(SafetyContextEntryWebDto.fromRecord(d));
			Integer highest = highestByCoarseKey.get(SafetyContextService.coarseKey(d));
			dto.setComponentMostConservative(!level.carried()
				&& d.getStatus() == SafetyContextRecordData.RecordStatus.ACTIVE
				&& highest != null && highest.equals(d.getLevelRank()));
			if (releaseView) {
				dto.setCarried(level.carried());
				dto.setShownForPurl(level.shownForPurl());
				if (level.overrides() != null) {
					SafetyContextRecordData o = level.overrides();
					dto.setOverridesScope(o.getScope());
					dto.setOverridesLevel(SafetyContextTrustPolicy.label(o.getLevelNormalized(), o.getLevelRaw()));
					dto.setOverridesRecordUuid(o.getUuid());
				}
				ReleaseData n = row.release();
				if (n != null) {
					dto.setAppliesToRelease(n.getUuid());
					dto.setAppliesToReleaseVersion(n.getVersion());
					dto.setAppliesToComponent(n.getComponent());
					dto.setAppliesToComponentName(row.componentName());
					dto.setAppliesToReleaseArchived(n.getStatus() == ReleaseStatus.ARCHIVED);
				}
			}
			return dto;
		}).toList();
	}

	/**
	 * Per-response caches for user display names, source-artifact state, source releases, their
	 * component names, the caller's release readability and whether the caller may read a compared
	 * record.
	 *
	 * <p>SC7 (SAFE-4 architecture 3.7): an entry whose source release ({@code releaseUuid}) the
	 * caller may not read at RESOURCE READ is redacted ({@link SafetyContextRedaction}) before any
	 * name, version or artifact lookup. A null source release, or one that no longer loads in the
	 * entry's org, is readable only with an org-wide grant. One predicate per org and one light
	 * release read per distinct source release are made per response, never one per row.
	 *
	 * <p>SAFE-8 REQ-811 with SAFE-4 merged (SAFE-8 architecture 3.9): P is SAFE-4's readability
	 * predicate, so {@code sourceReleaseState} is NOT_VISIBLE exactly when {@code sourceRedacted} is
	 * true (i26). A readable entry with a source release is DELETED when that release no longer
	 * loads (only an org-wide reader gets that far), else ARCHIVED or AVAILABLE with its component
	 * name.
	 */
	private final class Enrichment implements SafetyContextVersionHints.ReleaseLookup {
		private final UserData oud;
		private final Map<UUID, String> names = new HashMap<>();
		private final Map<UUID, Boolean> deleted = new HashMap<>();
		private final Map<UUID, Optional<ReleaseData>> sourceReleases = new HashMap<>();
		private final Map<UUID, Optional<String>> componentNames = new HashMap<>();
		private final Map<UUID, ReleaseReadability> readabilityByOrg = new HashMap<>();
		private final Map<UUID, Boolean> readable = new HashMap<>();
		// SAFE-72 d5 (a): Finding Analysis read at a rejection's scope target, per org, component and org.
		private final Map<UUID, ReleaseReadability> farByOrg = new HashMap<>();
		private final Map<UUID, Boolean> componentReadable = new HashMap<>();
		private final Map<UUID, Boolean> orgReadable = new HashMap<>();

		Enrichment(UserData oud) {
			this.oud = oud;
		}

		SafetyContextEntryWebDto apply(SafetyContextEntryWebDto dto) {
			// REQ-212: the compared record may belong to another release or branch; name it only to a
			// caller who passes Finding Analysis read at that record's own scope target.
			if (dto.getComparedRecordUuid() != null && !readable.computeIfAbsent(dto.getComparedRecordUuid(),
					r -> safetyContextService.getRecord(r)
						.filter(rec -> dto.getOrg() != null && dto.getOrg().equals(rec.getOrg()))
						.map(rec -> canReadRow(oud, rec, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ))
						.orElse(false))) {
				dto.setComparedRecordUuid(null);
			}
			Optional<ReleaseData> source = sourceRelease(dto);
			if (!sourceReadable(dto.getOrg(), source)) {
				SafetyContextRedaction.redact(dto);
				dto.setSourceReleaseState(SourceReleaseState.NOT_VISIBLE);
				return dto;
			}
			dto.setSourceRedacted(Boolean.FALSE);
			dto.setOverrideActorName(name(dto.getOverrideActor()));
			dto.setAcceptedByName(name(dto.getAcceptedBy()));
			if (dto.getReleaseUuid() != null) {
				if (source.isEmpty()) {
					dto.setSourceReleaseVersion(null);
					dto.setSourceComponentName(null);
					dto.setSourceReleaseState(SourceReleaseState.DELETED);
				} else {
					ReleaseData rd = source.get();
					dto.setSourceReleaseVersion(rd.getVersion());
					dto.setSourceComponentName(componentName(rd.getComponent()));
					dto.setSourceReleaseState(rd.getStatus() == ReleaseStatus.ARCHIVED
						? SourceReleaseState.ARCHIVED : SourceReleaseState.AVAILABLE);
				}
			}
			if (dto.getSourceArtifact() != null) {
				dto.setSourceDeleted(deleted.computeIfAbsent(dto.getSourceArtifact(), a -> artifactService.getArtifactData(a)
					.map(ad -> ad.getStatus() == StatusEnum.ARCHIVED).orElse(true)));
			}
			return dto;
		}

		/** The entry's source release, read light in the entry's org once per distinct uuid. */
		private Optional<ReleaseData> sourceRelease(SafetyContextEntryWebDto dto) {
			return release(dto.getOrg(), dto.getReleaseUuid());
		}

		/** A release read light in {@code org} once per distinct uuid (or taken from {@link #preload}). */
		@Override
		public Optional<ReleaseData> release(UUID org, UUID release) {
			if (null == org || null == release) return Optional.empty();
			return sourceReleases.computeIfAbsent(release, r -> sharedReleaseService.getReleaseDataLight(r, org))
				.filter(rd -> org.equals(rd.getOrg()));
		}

		/**
		 * SAFE-72: loads the releases of {@code releases} not yet in the memo with one batch light read in
		 * {@code org}; a uuid that does not come back (missing, or of another org) is stored as empty.
		 */
		@Override
		public void preload(UUID org, Set<UUID> releases) {
			if (null == org || releases == null) return;
			List<UUID> missing = releases.stream().filter(u -> u != null && !sourceReleases.containsKey(u)).sorted().toList();
			if (missing.isEmpty()) return;
			Map<UUID, ReleaseData> loaded = new HashMap<>();
			for (ReleaseData rd : sharedReleaseService.getReleaseDataListLight(missing, org)) loaded.put(rd.getUuid(), rd);
			for (UUID u : missing) sourceReleases.put(u, Optional.ofNullable(loaded.get(u)));
		}

		/**
		 * SAFE-72 d5: whether a rejection of {@code org} (the hint's org, where it was read) may contribute to this caller's hint: (a) Finding Analysis read at
		 * its own scope target, by {@link #gateRowUniform}'s rule (a RELEASE target through the per-org
		 * FINDING_ANALYSIS_READ readability on the light release, which fails when it does not load in the
		 * org), and (b) SC7 on its upload release ({@link #sourceReadable}). A global administrator passes.
		 */
		boolean rejectionReadable(UUID org, VersionRejection r) {
			if (oud.isGlobalAdmin()) return true;
			if (null == org) return false;
			LevelDecision d = r.rejection().decision();
			boolean atTarget;
			if (d.scope() == AnalysisScope.RELEASE && d.scopeUuid() != null) {
				atTarget = farByOrg.computeIfAbsent(org,
					o -> authorizationService.releaseReadability(oud, o, PermissionFunction.FINDING_ANALYSIS_READ))
					.covers(release(org, d.scopeUuid()).orElse(null));
			} else if (d.scope() == AnalysisScope.COMPONENT && d.scopeUuid() != null) {
				atTarget = componentReadable.computeIfAbsent(d.scopeUuid(), c -> canReadTarget(oud, org,
					AnalysisScope.COMPONENT, c, PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ));
			} else {
				atTarget = orgReadable.computeIfAbsent(org, o -> canReadTarget(oud, o, AnalysisScope.ORG, null,
					PermissionFunction.FINDING_ANALYSIS_READ, CallType.READ));
			}
			return atTarget && sourceReadable(org, release(org, r.releaseUuid()));
		}

		/**
		 * RESOURCE READ on the source release; org-wide when it is null or gone. A global admin's
		 * predicate covers everything.
		 */
		private boolean sourceReadable(UUID org, Optional<ReleaseData> source) {
			if (oud.isGlobalAdmin()) return true;
			if (null == org) return false;
			ReleaseReadability rr = readabilityByOrg.computeIfAbsent(org,
				o -> authorizationService.releaseReadability(oud, o, PermissionFunction.RESOURCE));
			return source.isPresent() ? rr.covers(source.get()) : rr.orgWide();
		}

		private String componentName(UUID component) {
			if (component == null) return null;
			return componentNames.computeIfAbsent(component,
				c -> getComponentService.getComponentData(c).map(ComponentData::getName)).orElse(null);
		}

		private String name(UUID user) {
			if (user == null) return null;
			return names.computeIfAbsent(user, u -> userService.getUserData(u).map(UserData::getName).orElse(null));
		}
	}

	/** {@link #gateRowUniform} as a yes or no. */
	private boolean canReadRow(UserData oud, SafetyContextData row, PermissionFunction perm, CallType callType) {
		return canReadTarget(oud, row.getOrg(), row.getScope(), row.getScopeUuid(), perm, callType);
	}

	/** {@link #gateTargetUniform} as a yes or no. */
	private boolean canReadTarget(UserData oud, UUID org, AnalysisScope scope, UUID scopeUuid, PermissionFunction perm,
			CallType callType) {
		try {
			gateTargetUniform(oud, org, scope, scopeUuid, perm, callType);
			return true;
		} catch (AccessDeniedException e) {
			return false;
		}
	}

	/** Gates a row at its scope; missing and forbidden both surface as NOT_FOUND. */
	private void gateRowUniform(UserData oud, SafetyContextData row, PermissionFunction perm, CallType callType) {
		gateTargetUniform(oud, row.getOrg(), row.getScope(), row.getScopeUuid(), perm, callType);
	}

	/** {@link #gateRowUniform} on plain values: the scope target of a row of {@code org}. */
	private void gateTargetUniform(UserData oud, UUID org, AnalysisScope scope, UUID scopeUuid, PermissionFunction perm,
			CallType callType) {
		try {
			if (scope == AnalysisScope.RELEASE && scopeUuid != null) {
				gateRelease(oud, org, scopeUuid, perm, callType);
			} else if (scope == AnalysisScope.COMPONENT && scopeUuid != null) {
				Optional<ComponentData> ocd = getComponentService.getComponentData(scopeUuid);
				if (ocd.isEmpty() || !org.equals(ocd.get().getOrg())) throw new AccessDeniedException(SafetyContextService.NOT_FOUND);
				authorizationService.isUserAuthorizedForObjectGraphQL(oud, perm, PermissionScope.COMPONENT,
					scopeUuid, List.of((RelizaObject) ocd.get()), callType);
			} else {
				gateOrg(oud, org, perm, callType);
			}
		} catch (AccessDeniedException | RelizaException e) {
			throw new AccessDeniedException(SafetyContextService.NOT_FOUND);
		}
	}

	private UserData currentUser() {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow(() -> new AccessDeniedException("Unauthenticated"));
	}

	private void gateOrg(UserData oud, UUID org, PermissionFunction perm, CallType callType) throws RelizaException {
		Optional<OrganizationData> ood = getOrganizationService.getOrganizationData(org);
		RelizaObject ro = ood.isPresent() ? ood.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud, perm, PermissionScope.ORGANIZATION, org,
			Collections.singletonList(ro), callType);
	}

	/**
	 * Gates the release and returns it once the caller passed. A missing release fails the gate,
	 * except for a global administrator, who gets an empty result as before.
	 */
	private Optional<ReleaseData> gateRelease(UserData oud, UUID org, UUID release, PermissionFunction perm, CallType callType)
			throws RelizaException {
		Optional<ReleaseData> ord = sharedReleaseService.getReleaseData(release, org);
		RelizaObject ro = ord.isPresent() ? ord.get() : null;
		authorizationService.isUserAuthorizedForObjectGraphQL(oud, perm, PermissionScope.RELEASE, release,
			Collections.singletonList(ro), callType);
		return ord;
	}

	private static int intOf(Integer value) {
		return value == null ? 0 : value;
	}
}
