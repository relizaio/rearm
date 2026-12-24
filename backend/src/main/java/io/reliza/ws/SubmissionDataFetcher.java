/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.apache.commons.lang3.StringUtils;
import org.dataloader.DataLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.ServletWebRequest;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.InputArgument;
import com.netflix.graphql.dgs.context.DgsContext;
import com.netflix.graphql.dgs.internal.DgsWebMvcRequestData;

import lombok.extern.slf4j.Slf4j;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.common.CommonVariables.CallType;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SubmissionRefusedException;
import io.reliza.model.ChangesSinceBuild;
import io.reliza.model.CheckRerun;
import io.reliza.model.ComponentData;
import io.reliza.model.DiscardedDraft;
import io.reliza.model.FdaDecision;
import io.reliza.model.FdaDocumentationLevel;
import io.reliza.model.FdaPremarketSwitch;
import io.reliza.model.FdaSubmissionType;
import io.reliza.model.NewVersionReason;
import io.reliza.model.OrgSubmissionPage;
import io.reliza.model.OrgSubmissionRow;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseUpdateEvent;
import io.reliza.model.SubmissionActData;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionActResult;
import io.reliza.model.SubmissionData;
import io.reliza.model.SubmissionData.VersionState;
import io.reliza.model.SubmissionDraftData;
import io.reliza.model.SubmissionPreview;
import io.reliza.model.SubmissionRefusal;
import io.reliza.model.SubmissionState;
import io.reliza.model.SubmissionVersionData;
import io.reliza.model.TimelineEntryKind;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ProgrammaticAuthContext;
import io.reliza.service.AuthorizationService;
import io.reliza.service.AuthorizationService.VerifiedProgrammaticKey;
import io.reliza.service.FdaPremarketGate;
import io.reliza.service.GetComponentService;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.SharedReleaseService;
import io.reliza.service.SubmissionHook;
import io.reliza.service.UserService;
import io.reliza.service.readiness.ReadinessReport;

/**
 * GraphQL entry points of regulatory submissions (task TEA-35, decisions E1 and E2), shared by both
 * editions. Every root field authenticates, reads the object it names by uuid, answers "not found"
 * unless the caller is in the object's organization (a key: the key's organization), judges the
 * permission (acts: READ_WRITE on the release's component; release reads: READ on the release; the
 * component list and the preview: READ on the component) and only then calls the hook with the
 * object's organization. The child resolvers run no check of their own: the field that answered
 * their parent authorized it. A draft is not for a key: the three child resolvers a key can reach
 * (Release.drafts, Submission.acts, Release.updateEvents) leave a draft out unless the caller is a
 * signed-in user (FDAW-29 3.3b). With no hook (CE) the release- and component-keyed fields still run the
 * full check and answer empty lists or EDITION_UNSUPPORTED; the submission-keyed ones, which cannot
 * resolve their object, answer null or EDITION_UNSUPPORTED after authentication alone.
 */
@Slf4j
@DgsComponent
public class SubmissionDataFetcher {

	static final String PRO_ONLY = "regulatory submissions are a ReARM Pro feature";
	static final String DRAFT_NOT_FOUND = "Draft not found";

	@Autowired private UserService userService;
	@Autowired private AuthorizationService authorizationService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private GetComponentService getComponentService;
	@Autowired private GetOrganizationService getOrganizationService;

	@Autowired(required = false)
	private SubmissionHook hook;

	/**
	 * The FDA premarket switch (FDAW-164 3.8): every act and the Prepare view refuse with its text while FDA
	 * premarket is not offered to the object's organization, after authorization and before the hook. Null (CE)
	 * means no gate; CE answers EDITION_UNSUPPORTED anyway.
	 */
	@Autowired(required = false)
	private FdaPremarketGate fdaPremarketGate;

	// ------------------------------------------------------------------ user reads

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionsOfRelease")
	public List<SubmissionData> submissionsOfRelease(@InputArgument("release") UUID release) throws RelizaException {
		return submissionsOfRelease(currentUser(), release);
	}

	List<SubmissionData> submissionsOfRelease(UserData ud, UUID release) throws RelizaException {
		ReleaseData rd = releaseOf(ud, release);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				rd.getUuid(), List.of(rd), CallType.READ);
		return null == hook ? List.of() : hook.listOfRelease(rd.getOrg(), rd.getUuid());
	}

	/**
	 * The package kinds a release offers (the release page shows one regulatory row per kind); the
	 * field that answered the release authorized it, as for the other child resolvers. CE: none.
	 */
	@DgsData(parentType = "Release", field = "regulatoryPackageKinds")
	public List<PackageKind> regulatoryPackageKinds(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return null == hook || null == rd ? List.of() : hook.regulatoryKindsOfRelease(rd);
	}

	/**
	 * The package kinds switched on for a component (the product tab offers Create only for these);
	 * the field that answered the component authorized it, as for its release twin (no annotation of its
	 * own: a component a key read answers it too). CE: none.
	 */
	@DgsData(parentType = "Component", field = "regulatoryPackageKinds")
	public List<PackageKind> componentRegulatoryPackageKinds(DgsDataFetchingEnvironment dfe) {
		return regulatoryKindsOf(dfe.<ComponentData>getSource());
	}

	List<PackageKind> regulatoryKindsOf(ComponentData cd) {
		return null == hook || null == cd ? List.of() : hook.regulatoryKindsOfComponent(cd);
	}

	/**
	 * Whether FDA premarket is offered to the release's organization (FDAW-164 3.2, F-5); the field that answered the
	 * release authorized it, as for {@code regulatoryPackageKinds}. CE: all false.
	 */
	@DgsData(parentType = "Release", field = "fdaPremarketSwitch")
	public FdaPremarketSwitch releaseFdaPremarketSwitch(DgsDataFetchingEnvironment dfe) {
		ReleaseData rd = dfe.getSource();
		return switchOf(null == rd ? null : rd.getOrg());
	}

	/** The component twin of {@link #releaseFdaPremarketSwitch}. CE: all false. */
	@DgsData(parentType = "Component", field = "fdaPremarketSwitch")
	public FdaPremarketSwitch componentFdaPremarketSwitch(DgsDataFetchingEnvironment dfe) {
		ComponentData cd = dfe.getSource();
		return switchOf(null == cd ? null : cd.getOrg());
	}

	FdaPremarketSwitch switchOf(UUID org) {
		return null == fdaPremarketGate || null == org ? FdaPremarketSwitch.NONE : fdaPremarketGate.state(org);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionsOfComponent")
	public List<SubmissionData> submissionsOfComponent(@InputArgument("component") UUID component,
			@InputArgument("kind") PackageKind kind, @InputArgument("state") SubmissionState state)
			throws RelizaException {
		return submissionsOfComponent(currentUser(), component, kind, state);
	}

	List<SubmissionData> submissionsOfComponent(UserData ud, UUID component, PackageKind kind, SubmissionState state)
			throws RelizaException {
		ComponentData cd = componentOf(ud, component);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.READ);
		return null == hook ? List.of() : hook.listOfComponent(cd.getOrg(), cd.getUuid(), kind, state);
	}

	static final String LIMIT_RANGE = "limit must be between 1 and 200";
	static final String OFFSET_NEGATIVE = "offset must not be negative";
	static final int ORG_LIST_MAX_LIMIT = 200;

	/**
	 * Every package of the organization's releases the caller may read (FDAW-24 3.2, F-24): FDAW-262's
	 * unknown-organization rule, the system check, then org membership (a non-admin reads "Not authorized" for a
	 * missing organization and for one it is not in; FDAW-347), the bounds, then the hook's rows
	 * filtered by the readable components resolved once, sorted, counted and paged; the names are filled for the
	 * page rows only. A component the caller cannot read is absent, not refused. Signed-in users only (no key twin).
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionsOfOrg")
	public OrgSubmissionPage submissionsOfOrg(@InputArgument("org") UUID org, @InputArgument("kind") PackageKind kind,
			@InputArgument("limit") Integer limit, @InputArgument("offset") Integer offset) throws RelizaException {
		return submissionsOfOrg(currentUser(), org, kind, null == limit ? 50 : limit, null == offset ? 0 : offset);
	}

	OrgSubmissionPage submissionsOfOrg(UserData ud, UUID org, PackageKind kind, int limit, int offset)
			throws RelizaException {
		// FDAW-347: FDAW-262's rule for an unknown organization, then the system, then membership: a non-admin reads
		// "Not authorized" for a missing and a foreign organization alike (FDAW-24 F-24)
		UnknownObjectRefusal.requireFound(null == org ? Optional.empty() : getOrganizationService.getOrganizationData(org),
				ud, authorizationService, CallType.READ, UnknownObjectRefusal.ORGANIZATION_NOT_FOUND, "submissionsOfOrg", org);
		authorizationService.validateSystemOperational(CallType.READ);
		if (!ud.isGlobalAdmin() && !ud.getOrganizations().contains(org)) {
			throw new AccessDeniedException("submissionsOfOrg: " + org + " not a member");
		}
		if (limit < 1 || limit > ORG_LIST_MAX_LIMIT) throw new RelizaException(LIMIT_RANGE);
		if (offset < 0) throw new RelizaException(OFFSET_NEGATIVE);
		if (null == hook) return OrgSubmissionPage.EMPTY;
		Set<UUID> readable = authorizationService.readableComponentUuids(ud, org);
		if (null != readable && readable.isEmpty()) return OrgSubmissionPage.EMPTY;
		List<OrgSubmissionRow> rows = new ArrayList<>(hook.listOfOrg(org, kind).stream()
				.filter(r -> null == readable || readable.contains(r.component())).toList());
		rows.sort(ORG_ROW_ORDER);
		int total = rows.size();
		List<OrgSubmissionRow> page = offset >= total ? List.of()
				: rows.subList(offset, Math.min(offset + limit, total));
		return new OrgSubmissionPage(withNames(page, org), total);
	}

	/**
	 * Newest activity first (nulls last), then release, kind name (null last), then the discarded draft's uuid with a
	 * package row first, so the order never depends on the hook's.
	 */
	static final Comparator<OrgSubmissionRow> ORG_ROW_ORDER = Comparator
			.comparing(OrgSubmissionRow::lastActivity, Comparator.nullsLast(Comparator.reverseOrder()))
			.thenComparing(OrgSubmissionRow::release, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(r -> null == r.kind() ? null : r.kind().name(), Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(r -> null == r.discarded() ? null : r.discarded().draft(),
					Comparator.nullsFirst(Comparator.naturalOrder()));

	/** The page rows with their release version and component name and type, from one read of each. */
	private List<OrgSubmissionRow> withNames(List<OrgSubmissionRow> page, UUID org) {
		if (page.isEmpty()) return List.of();
		Map<UUID, ComponentData> components = getComponentService
				.getListOfComponentData(page.stream().map(OrgSubmissionRow::component).distinct().toList()).stream()
				.collect(Collectors.toMap(ComponentData::getUuid, Function.identity(), (a, b) -> a));
		Map<UUID, ReleaseData> releases = sharedReleaseService
				.getReleaseDataListLight(page.stream().map(OrgSubmissionRow::release).distinct().toList(), org).stream()
				.collect(Collectors.toMap(ReleaseData::getUuid, Function.identity(), (a, b) -> a));
		return page.stream().map(r -> {
			ComponentData cd = components.get(r.component());
			ReleaseData rd = releases.get(r.release());
			return r.withNames(null == rd ? null : rd.getVersion(), null == cd ? null : cd.getName(),
					null == cd ? null : cd.getType());
		}).toList();
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submission")
	public SubmissionData submission(@InputArgument("uuid") UUID uuid) throws RelizaException {
		return submission(currentUser(), uuid);
	}

	SubmissionData submission(UserData ud, UUID uuid) throws RelizaException {
		if (null == hook) return null;
		return readableHead(ud, uuid);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionVersion")
	public SubmissionVersionData submissionVersion(@InputArgument("submission") UUID submission,
			@InputArgument("version") Integer version) throws RelizaException {
		return submissionVersion(currentUser(), submission, version);
	}

	SubmissionVersionData submissionVersion(UserData ud, UUID submission, Integer version) throws RelizaException {
		if (null == hook) return null;
		SubmissionData head = readableHead(ud, submission);
		return null == version ? null : hook.getVersion(head.getOrg(), head.getUuid(), version).orElse(null);
	}

	/**
	 * The version's check run again (FDAW-16 3.9a): both engine reports name failing components, so the read sits
	 * behind ARTIFACT_DOWNLOAD on the version's release, as {@code releaseSbomScore} does, not RELEASE READ. CE: null.
	 */
	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionVersionCheckRerun")
	public CheckRerun submissionVersionCheckRerun(@InputArgument("submission") UUID submission,
			@InputArgument("version") Integer version) throws RelizaException {
		return submissionVersionCheckRerun(currentUser(), submission, version);
	}

	CheckRerun submissionVersionCheckRerun(UserData ud, UUID submission, Integer version) throws RelizaException {
		if (null == hook) return null;
		return hook.checkRerun(downloadableVersion(ud, submission, version));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "submissionPreview")
	public SubmissionPreview submissionPreview(@InputArgument("release") UUID release,
			@InputArgument("kind") PackageKind kind) throws RelizaException {
		return submissionPreview(currentUser(), release, kind);
	}

	SubmissionPreview submissionPreview(UserData ud, UUID release, PackageKind kind) throws RelizaException {
		ReleaseData rd = releaseOf(ud, release);
		ComponentData cd = componentOfRelease(rd);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.READ);
		if (null == hook) {
			return new SubmissionPreview(false, SubmissionRefusal.EDITION_UNSUPPORTED, PRO_ONLY, 0, null, null, null,
					List.of());
		}
		Optional<String> off = offText(rd.getOrg());
		if (off.isPresent()) {
			return new SubmissionPreview(false, SubmissionRefusal.FDA_PREMARKET_OFF, off.get(), 0, null, null, null,
					List.of());
		}
		return hook.preview(rd.getUuid(), kind);
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Query", field = "draft")
	public SubmissionDraftData draft(@InputArgument("uuid") UUID uuid) throws RelizaException {
		return draft(currentUser(), uuid);
	}

	SubmissionDraftData draft(UserData ud, UUID uuid) throws RelizaException {
		if (null == hook) return null;
		return readableDraft(ud, uuid);
	}

	// ------------------------------------------------------------------ user acts

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "startDraft")
	public SubmissionActResult startDraft(@InputArgument("release") UUID release,
			@InputArgument("kind") PackageKind kind, @InputArgument("reasonCategory") NewVersionReason reasonCategory,
			@InputArgument("reasonText") String reasonText, @InputArgument("replacesSubmission") UUID replacesSubmission,
			@InputArgument("replacesVersion") Integer replacesVersion) throws RelizaException {
		return startDraft(currentUser(), release, kind, reasonCategory, reasonText, replacesSubmission, replacesVersion);
	}

	SubmissionActResult startDraft(UserData ud, UUID release, PackageKind kind, NewVersionReason reasonCategory,
			String reasonText, UUID replacesSubmission, Integer replacesVersion) throws RelizaException {
		ReleaseData rd = releaseOf(ud, release);
		ComponentData cd = componentOfRelease(rd);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		if (null == hook) {
			throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, rd.getUuid(), "Release "
					+ cd.getName() + " " + rd.getVersion() + " (" + rd.getUuid() + "): " + PRO_ONLY);
		}
		refuseWhileOff(rd.getOrg(), rd.getUuid());
		if (null != replacesSubmission || null != replacesVersion) {
			replaceableHead(ud, rd, replacesSubmission, replacesVersion);
		}
		return hook.startDraft(rd.getUuid(), kind, reasonCategory, reasonText, replacesSubmission, replacesVersion,
				WhoUpdated.getWhoUpdated(ud));
	}

	/**
	 * A replaces pair names a head the caller may write, of the release's organization and component.
	 * Missing, foreign, not permitted and other-component targets answer one text, so the refusal says
	 * nothing about another component's heads (FDAW-1 F-21, F-23). The version's own state is the
	 * service's check, under the lease.
	 */
	private void replaceableHead(UserData ud, ReleaseData rd, UUID submission, Integer version)
			throws SubmissionRefusedException {
		SubmissionData head;
		try {
			head = null == submission || null == version ? null : writableHead(ud, submission);
		} catch (RelizaException | AccessDeniedException e) {
			head = null;
		}
		if (null == head || !rd.getOrg().equals(head.getOrg()) || !rd.getComponent().equals(head.getComponent())) {
			throw new SubmissionRefusedException(SubmissionRefusal.REPLACES_NOT_FOUND, rd.getUuid(),
					SubmissionHook.REPLACES_NOT_FOUND_TEXT);
		}
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "discardDraft")
	public SubmissionActResult discardDraft(@InputArgument("draft") UUID draft, @InputArgument("reason") String reason)
			throws RelizaException {
		return discardDraft(currentUser(), draft, reason);
	}

	SubmissionActResult discardDraft(UserData ud, UUID draft, String reason) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.discardDraft(d.getUuid(), reason, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "confirmDraft")
	public SubmissionActResult confirmDraft(@InputArgument("draft") UUID draft,
			@InputArgument("expectedRevision") Integer expectedRevision) throws RelizaException {
		return confirmDraft(currentUser(), draft, expectedRevision);
	}

	SubmissionActResult confirmDraft(UserData ud, UUID draft, int expectedRevision) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.confirmDraft(d.getUuid(), expectedRevision, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "finalizeDraft")
	public SubmissionActResult finalizeDraft(@InputArgument("draft") UUID draft,
			@InputArgument("expectedRevision") Integer expectedRevision) throws RelizaException {
		return finalizeDraft(currentUser(), draft, expectedRevision);
	}

	/** FDAW-31 3.2: as {@link #confirmDraft}: a signed-in user with WRITE on the draft's component, then the hook. */
	SubmissionActResult finalizeDraft(UserData ud, UUID draft, int expectedRevision) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.finalizeDraft(d.getUuid(), expectedRevision, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "rebuildDraft")
	public SubmissionActResult rebuildDraft(@InputArgument("draft") UUID draft) throws RelizaException {
		return rebuildDraft(currentUser(), draft);
	}

	SubmissionActResult rebuildDraft(UserData ud, UUID draft) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.rebuildDraft(d.getUuid(), WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "returnDraftToEditing")
	public SubmissionActResult returnDraftToEditing(@InputArgument("draft") UUID draft,
			@InputArgument("reason") String reason) throws RelizaException {
		return returnDraftToEditing(currentUser(), draft, reason);
	}

	SubmissionActResult returnDraftToEditing(UserData ud, UUID draft, String reason) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.returnDraftToEditing(d.getUuid(), reason, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "changeDraftReason")
	public SubmissionActResult changeDraftReason(@InputArgument("draft") UUID draft,
			@InputArgument("expectedRevision") Integer expectedRevision,
			@InputArgument("reasonCategory") NewVersionReason reasonCategory,
			@InputArgument("reasonText") String reasonText) throws RelizaException {
		return changeDraftReason(currentUser(), draft, expectedRevision, reasonCategory, reasonText);
	}

	/** FDAW-173 3.2: as {@link #returnDraftToEditing}: a signed-in user with WRITE on the draft's component, then the hook. */
	SubmissionActResult changeDraftReason(UserData ud, UUID draft, int expectedRevision, NewVersionReason reasonCategory,
			String reasonText) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.changeDraftReason(d.getUuid(), expectedRevision, reasonCategory, reasonText,
				WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "changeDraftDocumentationLevel")
	public SubmissionActResult changeDraftDocumentationLevel(@InputArgument("draft") UUID draft,
			@InputArgument("expectedRevision") Integer expectedRevision,
			@InputArgument("documentationLevel") FdaDocumentationLevel documentationLevel) throws RelizaException {
		return changeDraftDocumentationLevel(currentUser(), draft, expectedRevision, documentationLevel);
	}

	/** FDAW-230 3.2: as {@link #changeDraftReason}: a signed-in user with WRITE on the draft's component, then the hook. */
	SubmissionActResult changeDraftDocumentationLevel(UserData ud, UUID draft, int expectedRevision,
			FdaDocumentationLevel level) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionDraftData d = writableDraft(ud, draft);
		refuseWhileOff(d.getOrg(), d.getRelease());
		return hook.changeDraftDocumentationLevel(d.getUuid(), expectedRevision, level, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "cancelSubmission")
	public SubmissionActResult cancelSubmission(@InputArgument("submission") UUID submission,
			@InputArgument("reason") String reason) throws RelizaException {
		return cancelSubmission(currentUser(), submission, reason);
	}

	SubmissionActResult cancelSubmission(UserData ud, UUID submission, String reason) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionData head = writableHead(ud, submission);
		refuseWhileOff(head.getOrg(), head.getRelease());
		return hook.cancelSubmission(head.getOrg(), head.getUuid(), reason, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "recordSubmissionSent")
	public SubmissionActResult recordSubmissionSent(@InputArgument("submission") UUID submission,
			@InputArgument("version") Integer version, @InputArgument("sentDate") String sentDate,
			@InputArgument("submissionType") FdaSubmissionType submissionType,
			@InputArgument("fdaNumber") String fdaNumber) throws RelizaException {
		return recordSubmissionSent(currentUser(), submission, version, sentDate, submissionType, fdaNumber);
	}

	/** FDAW-10 3.2: people only, the head loaded by uuid and gated by WRITE on its component. */
	SubmissionActResult recordSubmissionSent(UserData ud, UUID submission, int version, String sentDate,
			FdaSubmissionType submissionType, String fdaNumber) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionData head = writableHead(ud, submission);
		refuseWhileOff(head.getOrg(), head.getRelease());
		return hook.recordSubmissionSent(head.getOrg(), head.getUuid(), version, sentDate, submissionType, fdaNumber,
				WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addFdaNumber")
	public SubmissionActResult addFdaNumber(@InputArgument("submission") UUID submission,
			@InputArgument("fdaNumber") String fdaNumber, @InputArgument("reason") String reason) throws RelizaException {
		return addFdaNumber(currentUser(), submission, fdaNumber, reason);
	}

	SubmissionActResult addFdaNumber(UserData ud, UUID submission, String fdaNumber, String reason)
			throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionData head = writableHead(ud, submission);
		refuseWhileOff(head.getOrg(), head.getRelease());
		return hook.addFdaNumber(head.getOrg(), head.getUuid(), fdaNumber, reason, WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "addTimelineEntry")
	public SubmissionActResult addTimelineEntry(@InputArgument("submission") UUID submission,
			@InputArgument("entryKind") TimelineEntryKind entryKind, @InputArgument("entryDate") String entryDate,
			@InputArgument("decision") FdaDecision decision, @InputArgument("note") String note) throws RelizaException {
		return addTimelineEntry(currentUser(), submission, entryKind, entryDate, decision, note);
	}

	SubmissionActResult addTimelineEntry(UserData ud, UUID submission, TimelineEntryKind entryKind, String entryDate,
			FdaDecision decision, String note) throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionData head = writableHead(ud, submission);
		refuseWhileOff(head.getOrg(), head.getRelease());
		return hook.addTimelineEntry(head.getOrg(), head.getUuid(), entryKind, entryDate, decision, note,
				WhoUpdated.getWhoUpdated(ud));
	}

	@PreAuthorize("isAuthenticated()")
	@DgsData(parentType = "Mutation", field = "withdrawSubmission")
	public SubmissionActResult withdrawSubmission(@InputArgument("submission") UUID submission,
			@InputArgument("withdrawnDate") String withdrawnDate, @InputArgument("reason") String reason)
			throws RelizaException {
		return withdrawSubmission(currentUser(), submission, withdrawnDate, reason);
	}

	SubmissionActResult withdrawSubmission(UserData ud, UUID submission, String withdrawnDate, String reason)
			throws RelizaException {
		if (null == hook) throw new SubmissionRefusedException(SubmissionRefusal.EDITION_UNSUPPORTED, null, PRO_ONLY);
		SubmissionData head = writableHead(ud, submission);
		refuseWhileOff(head.getOrg(), head.getRelease());
		return hook.withdrawSubmission(head.getOrg(), head.getUuid(), withdrawnDate, reason,
				WhoUpdated.getWhoUpdated(ud));
	}

	// ------------------------------------------------------------------ programmatic reads

	@DgsData(parentType = "Query", field = "submissionsOfReleaseProgrammatic")
	public List<SubmissionData> submissionsOfReleaseProgrammatic(@InputArgument("release") UUID release,
			DgsDataFetchingEnvironment dfe) throws RelizaException {
		return submissionsOfReleaseForKey(verifiedKey(dfe, CallType.READ), release);
	}

	List<SubmissionData> submissionsOfReleaseForKey(VerifiedProgrammaticKey vk, UUID release) throws RelizaException {
		ReleaseData rd = releaseOfKey(vk, release);
		authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(vk.principal(), PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ);
		return null == hook ? List.of() : hook.listOfRelease(rd.getOrg(), rd.getUuid());
	}

	@DgsData(parentType = "Query", field = "submissionsOfComponentProgrammatic")
	public List<SubmissionData> submissionsOfComponentProgrammatic(@InputArgument("component") UUID component,
			@InputArgument("kind") PackageKind kind, @InputArgument("state") SubmissionState state,
			DgsDataFetchingEnvironment dfe) throws RelizaException {
		return submissionsOfComponentForKey(verifiedKey(dfe, CallType.READ), component, kind, state);
	}

	List<SubmissionData> submissionsOfComponentForKey(VerifiedProgrammaticKey vk, UUID component, PackageKind kind,
			SubmissionState state) throws RelizaException {
		if (null == component) throw new RelizaException("component is required");
		ComponentData cd = getComponentService.getComponentData(component, vk.org())
				.orElseThrow(() -> new RelizaException("Component not found: " + component));
		authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(vk.principal(), PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.READ);
		return null == hook ? List.of() : hook.listOfComponent(cd.getOrg(), cd.getUuid(), kind, state);
	}

	@DgsData(parentType = "Query", field = "submissionProgrammatic")
	public SubmissionData submissionProgrammatic(@InputArgument("uuid") UUID uuid, DgsDataFetchingEnvironment dfe)
			throws RelizaException {
		return submissionForKey(verifiedKey(dfe, CallType.READ), uuid);
	}

	SubmissionData submissionForKey(VerifiedProgrammaticKey vk, UUID uuid) throws RelizaException {
		if (null == hook) return null;
		return readableHeadForKey(vk, uuid);
	}

	@DgsData(parentType = "Query", field = "submissionVersionProgrammatic")
	public SubmissionVersionData submissionVersionProgrammatic(@InputArgument("submission") UUID submission,
			@InputArgument("version") Integer version, DgsDataFetchingEnvironment dfe) throws RelizaException {
		return submissionVersionForKey(verifiedKey(dfe, CallType.READ), submission, version);
	}

	SubmissionVersionData submissionVersionForKey(VerifiedProgrammaticKey vk, UUID submission, Integer version)
			throws RelizaException {
		if (null == hook) return null;
		SubmissionData head = readableHeadForKey(vk, submission);
		return null == version ? null : hook.getVersion(head.getOrg(), head.getUuid(), version).orElse(null);
	}

	// ------------------------------------------------------------------ child resolvers (no check of their own)

	/** The release's submissions; the field that answered the Release authorized it. */
	@DgsData(parentType = "Release", field = "submissions")
	public List<SubmissionData> submissionsOfReleaseField(DgsDataFetchingEnvironment dfe) {
		return submissionsOf(dfe.<ReleaseData>getSource());
	}

	List<SubmissionData> submissionsOf(ReleaseData rd) {
		if (null == hook || null == rd) return List.of();
		return hook.listOfRelease(rd.getOrg(), rd.getUuid());
	}

	/** The release's drafts, for a signed-in user only: a key is told nothing of a draft, and the hook is not asked. */
	@DgsData(parentType = "Release", field = "drafts")
	public List<SubmissionDraftData> draftsOfReleaseField(DgsDataFetchingEnvironment dfe) {
		return draftsOf(dfe.<ReleaseData>getSource());
	}

	List<SubmissionDraftData> draftsOf(ReleaseData rd) {
		if (null == hook || null == rd || !signedInUser()) return List.of();
		return hook.listDraftsOfRelease(rd.getOrg(), rd.getUuid());
	}

	/**
	 * The release's discarded drafts with their acts (FDAW-1 F-4, FDAW-24 3.3), for a signed-in user only, as
	 * {@link #draftsOf}: a key is told nothing of a draft, and the hook is not asked.
	 */
	@DgsData(parentType = "Release", field = "discardedDrafts")
	public List<DiscardedDraft> discardedDraftsOfReleaseField(DgsDataFetchingEnvironment dfe) {
		return discardedDraftsOf(dfe.<ReleaseData>getSource());
	}

	List<DiscardedDraft> discardedDraftsOf(ReleaseData rd) {
		if (null == hook || null == rd || !signedInUser()) return List.of();
		return hook.discardedDraftsOfRelease(rd);
	}

	/** The release's update events; for anyone but a signed-in user, without a draft's own. */
	@DgsData(parentType = "Release", field = "updateEvents")
	public List<ReleaseUpdateEvent> updateEventsOfReleaseField(DgsDataFetchingEnvironment dfe) {
		return updateEventsOf(dfe.<ReleaseData>getSource());
	}

	List<ReleaseUpdateEvent> updateEventsOf(ReleaseData rd) {
		if (null == rd || null == rd.getUpdateEvents()) return null;
		if (signedInUser()) return rd.getUpdateEvents();
		return rd.getUpdateEvents().stream().filter(e -> !SubmissionDraftData.isDraftEvent(e)).toList();
	}

	/** The draft's act record, oldest first; a child of a draft the caller already read. */
	@DgsData(parentType = "SubmissionDraft", field = "acts")
	public List<SubmissionActData> actsOfDraftField(DgsDataFetchingEnvironment dfe) {
		return actsOfDraft(dfe.<SubmissionDraftData>getSource());
	}

	List<SubmissionActData> actsOfDraft(SubmissionDraftData d) {
		if (null == hook || null == d) return List.of();
		return hook.listActsOfDraft(d.getOrg(), d.getUuid());
	}

	/**
	 * What moved since the draft's build, recomputed on read (FDAW-30 3.2); a child of a draft the caller
	 * already read, which only a signed-in user reaches.
	 */
	@DgsData(parentType = "SubmissionDraft", field = "changesSinceBuild")
	public ChangesSinceBuild changesSinceBuildField(DgsDataFetchingEnvironment dfe) {
		return changesOf(dfe, dfe.<SubmissionDraftData>getSource());
	}

	/** Whether the draft's inputs are as its build read them: {@code changesSinceBuild.fingerprintEqual}. */
	@DgsData(parentType = "SubmissionDraft", field = "inputsUnchanged")
	public boolean inputsUnchangedField(DgsDataFetchingEnvironment dfe) {
		return changesOf(dfe, dfe.<SubmissionDraftData>getSource()).fingerprintEqual();
	}

	/**
	 * The hook's answer for the draft, kept in the request's context so a query selecting both fields
	 * recomputes once per draft (FDAW-30 3.2, FDAW-9 risk 8).
	 */
	ChangesSinceBuild changesOf(DgsDataFetchingEnvironment dfe, SubmissionDraftData d) {
		if (null == hook || null == d) return ChangesSinceBuild.NOT_BUILT;
		return dfe.getGraphQlContext().computeIfAbsent(CHANGES_SINCE_BUILD_KEY + d.getUuid(),
				k -> hook.changesSince(d));
	}

	static final String CHANGES_SINCE_BUILD_KEY = "changesSinceBuild:";

	/**
	 * The draft's readiness rows (FDAW-16 3.8): a child of a draft the caller already read behind
	 * {@code readableDraft}, so it authorizes nothing itself; null in CE.
	 */
	@DgsData(parentType = "SubmissionDraft", field = "readiness")
	public ReadinessReport readinessField(DgsDataFetchingEnvironment dfe) {
		SubmissionDraftData d = dfe.getSource();
		if (null == hook || null == d) return null;
		return hook.readinessOf(d);
	}

	@DgsData(parentType = "Submission", field = "versions")
	public List<SubmissionVersionData> versions(DgsDataFetchingEnvironment dfe) {
		return versionsOf(dfe.<SubmissionData>getSource());
	}

	List<SubmissionVersionData> versionsOf(SubmissionData s) {
		if (null == hook || null == s) return List.of();
		return hook.listVersions(s.getOrg(), s.getUuid());
	}

	/** Each version's state: the head's stored list, or the one a migrated head implies (FDAW-1 D2, D6). */
	@DgsData(parentType = "Submission", field = "versionStates")
	public List<VersionState> versionStates(DgsDataFetchingEnvironment dfe) {
		return versionStatesOf(dfe.<SubmissionData>getSource());
	}

	List<VersionState> versionStatesOf(SubmissionData s) {
		if (null == hook || null == s) return List.of();
		return s.versionStatesOrDerived();
	}

	/**
	 * The head's act record, oldest first; a child of a head the caller already read (FDAW-1 D2). For
	 * anyone but a signed-in user, without the acts of a draft in progress.
	 */
	@DgsData(parentType = "Submission", field = "acts")
	public List<SubmissionActData> acts(DgsDataFetchingEnvironment dfe) {
		return actsOf(dfe.<SubmissionData>getSource());
	}

	List<SubmissionActData> actsOf(SubmissionData s) {
		if (null == hook || null == s) return List.of();
		List<SubmissionActData> acts = hook.listActs(s.getOrg(), s.getUuid());
		if (signedInUser()) return acts;
		return acts.stream().filter(a -> !SubmissionActKind.DRAFT_LANE.contains(a.getKind())).toList();
	}

	@DgsData(parentType = "Submission", field = "latest")
	public CompletionStage<SubmissionVersionData> latest(DgsDataFetchingEnvironment dfe) {
		SubmissionLatestDataLoader.Key key = latestKeyOf(dfe.<SubmissionData>getSource());
		if (null == key) return CompletableFuture.completedFuture(null);
		DataLoader<SubmissionLatestDataLoader.Key, SubmissionVersionData> loader =
				dfe.getDataLoader(SubmissionLatestDataLoader.NAME);
		return loader.load(key);
	}

	/** The head's latest-version key, null when there is nothing to read (no hook, no head, no version yet). */
	SubmissionLatestDataLoader.Key latestKeyOf(SubmissionData s) {
		if (null == hook || null == s || s.getLatestVersion() < 1) return null;
		return new SubmissionLatestDataLoader.Key(s.getOrg(), s.getUuid(), s.getLatestVersion());
	}

	@DgsData(parentType = "Submission", field = "releaseVersion")
	public String releaseVersion(DgsDataFetchingEnvironment dfe) {
		return releaseVersionOf(dfe.<SubmissionData>getSource());
	}

	String releaseVersionOf(SubmissionData s) {
		if (null == hook || null == s || null == s.getRelease()) return null;
		return sharedReleaseService.getReleaseDataLight(s.getRelease()).map(ReleaseData::getVersion).orElse(null);
	}

	@DgsData(parentType = "Submission", field = "createdByName")
	public String createdByName(DgsDataFetchingEnvironment dfe) {
		SubmissionData s = dfe.getSource();
		return null == s ? null : userNameOf(s.getCreatedBy(), s.getOrg());
	}

	@DgsData(parentType = "Submission", field = "lastActByName")
	public String lastActByName(DgsDataFetchingEnvironment dfe) {
		SubmissionData s = dfe.getSource();
		return null == s ? null : userNameOf(s.getLastActBy(), s.getOrg());
	}

	@DgsData(parentType = "Submission", field = "withdrawnByName")
	public String withdrawnByName(DgsDataFetchingEnvironment dfe) {
		SubmissionData s = dfe.getSource();
		return null == s ? null : userNameOf(s.getWithdrawnBy(), s.getOrg());
	}

	@DgsData(parentType = "SubmissionVersion", field = "createdByName")
	public String versionCreatedByName(DgsDataFetchingEnvironment dfe) {
		SubmissionVersionData v = dfe.getSource();
		return null == v ? null : userNameOf(v.getCreatedBy(), v.getOrg());
	}

	/**
	 * Who acted, for a reader (task FDAW-4, B14): a current active member of the organization answers
	 * their name, else their email there; anyone else (removed, deactivated, unknown) answers their
	 * stored name or null, never an email. The email is read only from the membership-checked record:
	 * {@code UserData.getEmail(org)} falls back to the primary email, so it is not the boundary.
	 */
	String userNameOf(UUID user, UUID org) {
		if (null == user) return null;
		try {
			Optional<UserData> member = null == org ? Optional.empty() : userService.getUserDataWithOrg(user, org);
			if (member.isPresent()) {
				return StringUtils.defaultIfEmpty(member.get().getName(), member.get().getEmail(org));
			}
			return userService.getUserData(user).map(UserData::getName).filter(StringUtils::isNotEmpty).orElse(null);
		} catch (Exception e) {
			log.error("Could not resolve the name of user {} on a submission: {}", user, e.getMessage(), e);
			return null;
		}
	}

	// ------------------------------------------------------------------ helpers

	/** The switch's text when FDA premarket is not offered to {@code org} (FDAW-164 3.8); empty with no gate. */
	private Optional<String> offText(UUID org) {
		return null == fdaPremarketGate ? Optional.empty() : fdaPremarketGate.refusalText(org);
	}

	/** FDAW-164 3.8: an act on an object of {@code org} refuses FDA_PREMARKET_OFF while FDA premarket is not offered. */
	private void refuseWhileOff(UUID org, UUID release) throws SubmissionRefusedException {
		Optional<String> off = offText(org);
		if (off.isPresent()) throw new SubmissionRefusedException(SubmissionRefusal.FDA_PREMARKET_OFF, release, off.get());
	}

	UserData currentUser() throws RelizaException {
		JwtAuthenticationToken auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
		return userService.getUserDataByAuth(auth).orElseThrow(() -> new RelizaException("User not found"));
	}

	/**
	 * Whether the caller is a signed-in user. The programmatic chain never puts a
	 * {@link JwtAuthenticationToken} in the context and a lost context reads as no user, so every filter
	 * on this fails closed.
	 */
	private static boolean signedInUser() {
		return SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken;
	}

	/** The release by uuid, "not found" when it is missing or the user is not in its organization. */
	private ReleaseData releaseOf(UserData ud, UUID release) throws RelizaException {
		if (null == release) throw new RelizaException("release is required");
		Optional<ReleaseData> rd = sharedReleaseService.getReleaseData(release);
		if (rd.isEmpty() || !ud.isInOrganization(rd.get().getOrg())) {
			throw new RelizaException("Release not found: " + release);
		}
		return rd.get();
	}

	private ComponentData componentOf(UserData ud, UUID component) throws RelizaException {
		if (null == component) throw new RelizaException("component is required");
		Optional<ComponentData> cd = getComponentService.getComponentData(component);
		if (cd.isEmpty() || !ud.isInOrganization(cd.get().getOrg())) {
			throw new RelizaException("Component not found: " + component);
		}
		return cd.get();
	}

	private ComponentData componentOfRelease(ReleaseData rd) throws RelizaException {
		return getComponentService.getComponentData(rd.getComponent())
				.orElseThrow(() -> new RelizaException("Component not found: " + rd.getComponent()));
	}

	/** The head by uuid (the hook's one read without an organization), "not found" unless the user is in its organization. */
	private SubmissionData headOf(UserData ud, UUID submission) throws RelizaException {
		if (null == submission) throw new RelizaException("submission is required");
		Optional<SubmissionData> head = hook.getSubmission(submission);
		if (head.isEmpty() || !ud.isInOrganization(head.get().getOrg())) {
			throw new RelizaException("Submission not found: " + submission);
		}
		return head.get();
	}

	/** RELEASE READ on the head's release. */
	private SubmissionData readableHead(UserData ud, UUID submission) throws RelizaException {
		SubmissionData head = headOf(ud, submission);
		ReleaseData rd = sharedReleaseService.getReleaseData(head.getRelease())
				.orElseThrow(() -> new RelizaException("Submission not found: " + submission));
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				rd.getUuid(), List.of(rd), CallType.READ);
		return head;
	}

	/**
	 * The version with ARTIFACT_DOWNLOAD on its release, judged by the call the release SBOM export and its check
	 * make. An unknown head or version, or a head of another organization, reaches the judgment with no object and
	 * is refused as one the caller may not read; a global administrator, whom the judgment passes, is refused the
	 * same way.
	 */
	private SubmissionVersionData downloadableVersion(UserData ud, UUID submission, Integer version)
			throws RelizaException {
		SubmissionData head = null == submission ? null : hook.getSubmission(submission)
				.filter(h -> ud.isInOrganization(h.getOrg())).orElse(null);
		SubmissionVersionData v = null == head || null == version ? null
				: hook.getVersion(head.getOrg(), head.getUuid(), version).orElse(null);
		ReleaseData rd = null == v ? null : sharedReleaseService.getReleaseData(v.getRelease()).orElse(null);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.ARTIFACT_DOWNLOAD,
				PermissionScope.RELEASE, null == rd ? null : rd.getUuid(), Collections.singletonList(rd), CallType.READ);
		if (null == rd) throw new AccessDeniedException("Not authorized");
		return v;
	}

	/** COMPONENT WRITE on the head's component. */
	private SubmissionData writableHead(UserData ud, UUID submission) throws RelizaException {
		SubmissionData head = headOf(ud, submission);
		ComponentData cd = getComponentService.getComponentData(head.getComponent())
				.orElseThrow(() -> new RelizaException("Submission not found: " + submission));
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		return head;
	}

	/** The draft by uuid (by uuid alone, as the head), one refusal when it is missing or the user is not in its organization. */
	private SubmissionDraftData draftOf(UserData ud, UUID draft) throws SubmissionRefusedException {
		Optional<SubmissionDraftData> d = null == draft ? Optional.empty() : hook.getDraft(draft);
		if (d.isEmpty() || !ud.isInOrganization(d.get().getOrg())) throw draftNotFound();
		return d.get();
	}

	private static SubmissionRefusedException draftNotFound() {
		return new SubmissionRefusedException(SubmissionRefusal.DRAFT_NOT_FOUND, null, DRAFT_NOT_FOUND);
	}

	/** RELEASE READ on the draft's release, as {@link #readableHead}. */
	private SubmissionDraftData readableDraft(UserData ud, UUID draft) throws RelizaException {
		SubmissionDraftData d = draftOf(ud, draft);
		ReleaseData rd = sharedReleaseService.getReleaseData(d.getRelease()).orElseThrow(
				SubmissionDataFetcher::draftNotFound);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE, PermissionScope.RELEASE,
				rd.getUuid(), List.of(rd), CallType.READ);
		return d;
	}

	/** COMPONENT WRITE on the draft's component, as {@link #writableHead}. */
	private SubmissionDraftData writableDraft(UserData ud, UUID draft) throws RelizaException {
		SubmissionDraftData d = draftOf(ud, draft);
		ComponentData cd = getComponentService.getComponentData(d.getComponent()).orElseThrow(
				SubmissionDataFetcher::draftNotFound);
		authorizationService.isUserAuthorizedForObjectGraphQL(ud, PermissionFunction.RESOURCE,
				PermissionScope.COMPONENT, cd.getUuid(), List.of(cd), CallType.WRITE);
		return d;
	}

	private ReleaseData releaseOfKey(VerifiedProgrammaticKey vk, UUID release) throws RelizaException {
		if (null == release) throw new RelizaException("release is required");
		return sharedReleaseService.getReleaseData(release, vk.org())
				.orElseThrow(() -> new RelizaException("Release not found: " + release));
	}

	/** The head in the key's organization ("not found" otherwise), then the key's READ on its release. */
	private SubmissionData readableHeadForKey(VerifiedProgrammaticKey vk, UUID submission) throws RelizaException {
		if (null == submission) throw new RelizaException("submission is required");
		Optional<SubmissionData> head = hook.getSubmission(submission);
		if (head.isEmpty() || !head.get().getOrg().equals(vk.org())) {
			throw new RelizaException("Submission not found: " + submission);
		}
		ReleaseData rd = sharedReleaseService.getReleaseData(head.get().getRelease(), vk.org())
				.orElseThrow(() -> new RelizaException("Submission not found: " + submission));
		authorizationService.isFreeformKeyAuthorizedForObjectGraphQL(vk.principal(), PermissionFunction.RESOURCE,
				PermissionScope.RELEASE, rd.getUuid(), List.of(rd), CallType.READ);
		return head.get();
	}

	/**
	 * The calling key verified and the instance operational, before anything the caller named is
	 * read (the TPF-17 order of the TEA fetcher).
	 */
	VerifiedProgrammaticKey verifiedKey(DgsDataFetchingEnvironment dfe, CallType ct) throws RelizaException {
		DgsWebMvcRequestData requestData = (DgsWebMvcRequestData) DgsContext.getRequestData(dfe);
		ServletWebRequest servletWebRequest = (ServletWebRequest) requestData.getWebRequest();
		ProgrammaticAuthContext authCtx = authorizationService.authenticateProgrammaticWithOrg(requestData.getHeaders(),
				servletWebRequest);
		AuthHeaderParse ahp = authCtx.ahp();
		if (null == ahp) throw new AccessDeniedException("Invalid authorization");
		VerifiedProgrammaticKey vk = authorizationService.verifyProgrammaticKey(ahp);
		authorizationService.validateSystemOperational(ct);
		return vk;
	}
}
