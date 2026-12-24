/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SubmissionRefusedException;
import io.reliza.model.ChangesSinceBuild;
import io.reliza.model.CheckRerun;
import io.reliza.model.ComponentData;
import io.reliza.model.DiscardedDraft;
import io.reliza.model.FdaDecision;
import io.reliza.model.FdaDocumentationLevel;
import io.reliza.model.FdaSubmissionType;
import io.reliza.model.NewVersionReason;
import io.reliza.model.OrgSubmissionRow;
import io.reliza.model.PackageKind;
import io.reliza.model.ReleaseData;
import io.reliza.model.SubmissionActData;
import io.reliza.model.SubmissionActResult;
import io.reliza.model.SubmissionData;
import io.reliza.model.SubmissionDraftData;
import io.reliza.model.SubmissionPreview;
import io.reliza.model.SubmissionState;
import io.reliza.model.SubmissionVersionData;
import io.reliza.model.TimelineEntryKind;
import io.reliza.model.WhoUpdated;
import io.reliza.service.readiness.ReadinessReport;

/**
 * Regulatory submissions (task TEA-35, decision E1): implemented by the ReARM Pro submission
 * service and injected {@code @Autowired(required = false)} into the shared fetcher, which
 * authorizes every call before it reaches the hook. CE has no implementation: the fetcher's
 * null-hook branch is the CE answer (empty lists, null singles, EDITION_UNSUPPORTED).
 */
public interface SubmissionHook {

	/**
	 * The one text for a {@code replaces} target that does not exist (the service) and for one the caller may not
	 * read (the fetcher), equal character for character so the answer does not tell which heads exist (FDAW-31 3.8,
	 * text 19). No release prefix.
	 */
	String REPLACES_NOT_FOUND_TEXT = "The version to replace was not found";

	/** A draft of the release's next version of {@code kind}, with one START_DRAFT act and one release event. */
	SubmissionActResult startDraft(UUID release, PackageKind kind, NewVersionReason category, String reasonText,
			UUID replacesSubmission, Integer replacesVersion, WhoUpdated wu) throws SubmissionRefusedException;

	SubmissionActResult discardDraft(UUID draft, String reason, WhoUpdated wu) throws SubmissionRefusedException;

	SubmissionActResult confirmDraft(UUID draft, int expectedRevision, WhoUpdated wu)
			throws SubmissionRefusedException;

	/**
	 * Finalizes the draft at {@code expectedRevision} into a Final version (FDAW-31 3.3): the build verified as
	 * stored and locked, the manifest the one upload, the draft row deleted in the same commit.
	 */
	SubmissionActResult finalizeDraft(UUID draft, int expectedRevision, WhoUpdated wu)
			throws SubmissionRefusedException;

	/**
	 * Requests a build of the draft (FDAW-30 3.3): the job is written REQUESTED on the row and the build runs
	 * after commit; a job already in flight is answered as it stands.
	 */
	SubmissionActResult rebuildDraft(UUID draft, WhoUpdated wu) throws SubmissionRefusedException;

	SubmissionActResult returnDraftToEditing(UUID draft, String reason, WhoUpdated wu)
			throws SubmissionRefusedException;

	/**
	 * FDAW-173: replaces the reason category and text of a draft in EDITING at {@code expectedRevision}; one
	 * CHANGE_DRAFT_REASON act with the previous reason, nothing written when the reason is unchanged.
	 */
	SubmissionActResult changeDraftReason(UUID draft, int expectedRevision, NewVersionReason category, String reasonText,
			WhoUpdated wu) throws SubmissionRefusedException;

	/**
	 * FDAW-230: sets or clears (null) the FDA documentation level of a draft in EDITING at {@code expectedRevision};
	 * one CHANGE_DRAFT_DOCUMENTATION_LEVEL act that keeps the earlier level, nothing written when it is unchanged.
	 */
	SubmissionActResult changeDraftDocumentationLevel(UUID draft, int expectedRevision, FdaDocumentationLevel level,
			WhoUpdated wu) throws SubmissionRefusedException;

	/**
	 * What moved since the draft's build, recomputed from its recorded inputs now (FDAW-30 3.6); the
	 * fetcher authorized the draft that holds it.
	 */
	ChangesSinceBuild changesSince(SubmissionDraftData draft);

	/**
	 * The draft's readiness rows over its build's stored check (FDAW-16 3.8), evaluated at read; null for a draft
	 * without a build or with a build made before the check.
	 */
	ReadinessReport readinessOf(SubmissionDraftData draft);

	/**
	 * The version's check run again (FDAW-16 3.9a): the engine report its CHECK_REPORT part stored and the report the
	 * engine gives now on the version's pinned release SBOM, read and scored as the Rebuild's check does. The fetcher
	 * authorized ARTIFACT_DOWNLOAD on the version's release. Writes nothing; a version without the part is refused,
	 * and an {@code SbomScoreException} of the engine leaves as it is.
	 */
	CheckRerun checkRerun(SubmissionVersionData version) throws RelizaException;

	/** A FINAL head only; anything else is refused NOT_FINAL. */
	SubmissionActResult cancelSubmission(UUID org, UUID submission, String reason, WhoUpdated wu)
			throws SubmissionRefusedException;

	/**
	 * Records the latest version, which must be FINAL, as sent to FDA on {@code sentDate} (FDAW-10 3.3): an earlier
	 * Sent version of the head becomes AMENDED, and the current Sent version of the head the version replaces becomes
	 * SUPERSEDED, in one transaction under both releases' locks. Refused DATE_INVALID (a date not written as
	 * yyyy-MM-dd, or outside [the version's Finalize day minus one, today plus one]), FDA_NUMBER_INVALID,
	 * NOT_SUBMITTED, STALE_HEAD ({@code version} is not the latest), NOT_FINAL, ACTOR_NOT_MEMBER, REPLACES_NOT_FOUND
	 * (the target re-checked for the actor) and SUBMISSION_IN_PROGRESS. No archive or lifecycle check.
	 */
	SubmissionActResult recordSubmissionSent(UUID org, UUID submission, int version, String sentDate,
			FdaSubmissionType submissionType, String fdaNumber, WhoUpdated wu) throws SubmissionRefusedException;

	/**
	 * Records the FDA number of the Sent version, keeping the previous one on the act (FDAW-10 3.6). Refused
	 * FDA_NUMBER_INVALID (blank included), REASON_INVALID, NOT_SUBMITTED, NOT_SENT, ACTOR_NOT_MEMBER and
	 * SUBMISSION_IN_PROGRESS.
	 */
	SubmissionActResult addFdaNumber(UUID org, UUID submission, String fdaNumber, String reason, WhoUpdated wu)
			throws SubmissionRefusedException;

	/**
	 * Adds a timeline entry to the Sent version; no state changes (FDAW-10 3.6, O1). Refused DATE_INVALID (format, or
	 * outside [the sent date, today plus one]), DECISION_INVALID, REASON_INVALID for the note, NOT_SUBMITTED, NOT_SENT,
	 * ACTOR_NOT_MEMBER and SUBMISSION_IN_PROGRESS.
	 */
	SubmissionActResult addTimelineEntry(UUID org, UUID submission, TimelineEntryKind entryKind, String entryDate,
			FdaDecision decision, String note, WhoUpdated wu) throws SubmissionRefusedException;

	/**
	 * Withdraws the Sent version at FDA (FDAW-10 3.6): the version becomes WITHDRAWN, the head's state its latest
	 * version's, one RELEASE_SUBMISSION_WITHDRAWN notification after commit. Refused DATE_INVALID (format, or outside
	 * [the sent date, today plus one]), REASON_REQUIRED, REASON_INVALID, NOT_SUBMITTED, NOT_SENT, ACTOR_NOT_MEMBER and
	 * SUBMISSION_IN_PROGRESS.
	 */
	SubmissionActResult withdrawSubmission(UUID org, UUID submission, String withdrawnDate, String reason,
			WhoUpdated wu) throws SubmissionRefusedException;

	SubmissionPreview preview(UUID release, PackageKind kind);

	/** By uuid alone: the fetcher checks the answer's organization against the caller before anything else. */
	Optional<SubmissionData> getSubmission(UUID submission);

	List<SubmissionData> listOfRelease(UUID org, UUID release);

	/**
	 * The package kinds the release offers, in catalog order: the kinds switched on for its component,
	 * plus any kind it already holds a submission of (so a switched-off kind's history stays visible).
	 */
	List<PackageKind> regulatoryKindsOfRelease(ReleaseData rd);

	/**
	 * The package kinds switched on for the component (its effective package settings), in catalog
	 * order; unlike {@link #regulatoryKindsOfRelease}, held kinds are not added.
	 */
	List<PackageKind> regulatoryKindsOfComponent(ComponentData cd);

	List<SubmissionData> listOfComponent(UUID org, UUID component, PackageKind kindOrNull, SubmissionState stateOrNull);

	List<SubmissionVersionData> listVersions(UUID org, UUID submission);

	Optional<SubmissionVersionData> getVersion(UUID org, UUID submission, int version);

	/** A head and one of its version numbers (FDAW-349). */
	record VersionRef(UUID submission, int version) {}

	/**
	 * The given versions of the organisation's heads in one read (FDAW-349): a ref with no stored row of that org is
	 * absent. The default asks getVersion once per ref, so an implementation without a batch read answers the same.
	 */
	default Map<VersionRef, SubmissionVersionData> getVersions(UUID org, Collection<VersionRef> refs) {
		Map<VersionRef, SubmissionVersionData> out = new LinkedHashMap<>();
		if (null == org || null == refs) return out;
		for (VersionRef r : refs) {
			if (null == r || null == r.submission()) continue;
			getVersion(org, r.submission(), r.version()).ifPresent(v -> out.put(r, v));
		}
		return out;
	}

	/** The head's act record, oldest first (FDAW-1 D2). */
	List<SubmissionActData> listActs(UUID org, UUID submission);

	/** By uuid alone: the fetcher checks the answer's organization against the caller before anything else. */
	Optional<SubmissionDraftData> getDraft(UUID draft);

	List<SubmissionDraftData> listDraftsOfRelease(UUID org, UUID release);

	/** The draft's act record, oldest first. */
	List<SubmissionActData> listActsOfDraft(UUID org, UUID draft);

	/**
	 * Every package row of the organization (FDAW-24 3.2): one per release and kind holding its head and/or open
	 * draft, and one per discarded draft, optionally of one kind, unsorted and unfiltered by permission (the fetcher
	 * filters by readable component, sorts and pages). The name fields are left null.
	 */
	default List<OrgSubmissionRow> listOfOrg(UUID org, PackageKind kindOrNull) {
		return List.of();
	}

	/** The release's discarded drafts with their act records, oldest first (FDAW-1 F-4, FDAW-24 3.3). */
	default List<DiscardedDraft> discardedDraftsOfRelease(ReleaseData rd) {
		return List.of();
	}
}
