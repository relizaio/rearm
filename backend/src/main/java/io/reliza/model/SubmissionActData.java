/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils;
import lombok.Data;

/**
 * One row of the append-only submission act record (FDAW-1 D2, table {@code rearm.submission_acts}):
 * who did what to which version, when and why. The key, target, kind, actor and cause are columns of
 * their own and never part of the JSONB record; the record holds the actor's snapshot (USER acts
 * only), the capacity, the reason, and the payload of the act's kind. A SYSTEM or MIGRATION act names
 * no person: its record carries no {@code actorName}, {@code actorEmail} or {@code capacity} key
 * (the record leaves out every null value). Boxed fields and unknown keys ignored, so a row written
 * by the migration's SQL reads through the same class.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SubmissionActData {

	/** Whether the act's version carries a confirmation record; record-only, not on the wire. */
	public enum ConfirmationRecord {
		NONE, RECORDED
	}

	// ------------------------------------------------------------------ the columns

	@JsonIgnore
	private UUID uuid;
	@JsonIgnore
	private UUID org;
	/** The head; null on an act of a draft whose first version does not exist yet. */
	@JsonIgnore
	private UUID submission;
	/** The draft; null on an act on a version. */
	@JsonIgnore
	private UUID draft;
	@JsonIgnore
	private UUID release;
	@JsonIgnore
	private Integer version;
	@JsonIgnore
	private SubmissionActKind kind;
	/** The person who acted: set on a USER act only. */
	@JsonIgnore
	private UUID actor;
	@JsonIgnore
	private ActCause cause;
	/**
	 * The act a SYSTEM act follows; null on a SUPERSEDED by replacement (FDAW-10), whose cause is the replacing
	 * version named in {@code replacedBy}, and on every USER and MIGRATION act.
	 */
	@JsonIgnore
	private UUID causedBy;
	@JsonIgnore
	private ZonedDateTime actedAt;

	// ------------------------------------------------------------------ the record

	/** The actor's name when the act was written (USER acts only). */
	@JsonProperty
	private String actorName;
	/** The actor's e-mail in the organization when the act was written (USER acts only). */
	@JsonProperty
	private String actorEmail;
	@JsonProperty
	private ConfirmationCapacity capacity;
	@JsonProperty
	private String reasonText;
	@JsonProperty
	private String manifestSha256;
	@JsonProperty
	private ConfirmationRecord confirmationRecord;
	/** FINALIZE (FDAW-31 3.2): the inputs fingerprint of the build the version locked. */
	@JsonProperty
	private String buildFingerprint;
	/** FINALIZE: who requested that build. */
	@JsonProperty
	private UUID buildRequestedBy;
	@JsonProperty
	private String buildRequestedByName;
	/** FINALIZE: when that build finished. */
	@JsonProperty
	private ZonedDateTime builtAt;
	/** FINALIZE: the five counts of that build's diff, when it had one. */
	@JsonProperty
	private DiffSummary diffSummary;
	/**
	 * AMENDED and a same-head SUPERSEDED: the later version of this head; null on a SUPERSEDED by replacement,
	 * which names the replacing version in replacedBy.
	 */
	@JsonProperty
	private Integer byVersion;
	/**
	 * The day the person declared (FDAW-10): RECORD_SENT the sent date, TIMELINE_ENTRY the entry date, WITHDRAW the
	 * withdrawal date.
	 */
	@JsonProperty
	private LocalDate declaredDate;
	/** RECORD_SENT: the FDA submission type. */
	@JsonProperty
	private FdaSubmissionType submissionType;
	/** RECORD_SENT when given, FDA_NUMBER_ADDED: the FDA number. */
	@JsonProperty
	private String fdaNumber;
	/** FDA_NUMBER_ADDED when the head held one: the number it replaced. */
	@JsonProperty
	private String previousFdaNumber;
	/** TIMELINE_ENTRY: what the entry records. */
	@JsonProperty
	private TimelineEntryKind entryKind;
	/** TIMELINE_ENTRY of kind DECISION: FDA's decision. */
	@JsonProperty
	private FdaDecision decision;
	/** SUPERSEDED by replacement: the head whose send superseded this version (FDAW-10 3.4). */
	@JsonProperty
	private ReplacedBy replacedBy;
	/** MIGRATED: the state before V107. */
	@JsonProperty
	private SubmissionLegacyState fromState;
	/** MIGRATED: the state V107 wrote. */
	@JsonProperty
	private SubmissionState toState;
	@JsonProperty
	private Integer latestVersion;
	/** MIGRATED: sha256 of the head row before V107 (the formula is in V107's header). */
	@JsonProperty
	private String beforeHash;
	/** MIGRATED: sha256 of the head row as V107 left it. */
	@JsonProperty
	private String afterHash;
	/** MIGRATED from WITHDRAWN: the withdrawal triple copied from the head record. */
	@JsonProperty
	private ZonedDateTime withdrawnDate;
	@JsonProperty
	private UUID withdrawnBy;
	@JsonProperty
	private String withdrawReason;
	/** CHANGE_DRAFT_REASON (FDAW-173): the new category; the new text is {@code reasonText}. */
	@JsonProperty
	private NewVersionReason reasonCategory;
	/** CHANGE_DRAFT_REASON: the category the draft held before the change. */
	@JsonProperty
	private NewVersionReason previousReasonCategory;
	/** CHANGE_DRAFT_REASON: the text the draft held before the change; null when it had none. */
	@JsonProperty
	private String previousReasonText;
	/** CHANGE_DRAFT_DOCUMENTATION_LEVEL (FDAW-230): the new level; null when it was cleared. */
	@JsonProperty
	private FdaDocumentationLevel documentationLevel;
	/** CHANGE_DRAFT_DOCUMENTATION_LEVEL (FDAW-230): the level before the change; null when none was stated. */
	@JsonProperty
	private FdaDocumentationLevel previousDocumentationLevel;

	/** The JSONB record: the record keys whose value is not null. */
	public Map<String, Object> toRecordData() {
		@SuppressWarnings("unchecked")
		Map<String, Object> m = Utils.OM.convertValue(this, LinkedHashMap.class);
		m.values().removeIf(v -> null == v);
		return m;
	}

	/**
	 * The act as data: the record, then the columns over it. The entity lives in a Pro package, so its
	 * columns are passed in.
	 */
	public static SubmissionActData dataFromRecord(Map<String, Object> recordData, int schemaVersion, UUID uuid,
			UUID org, UUID submission, UUID draft, UUID release, Integer version, SubmissionActKind kind, UUID actor,
			ActCause cause, UUID causedBy, ZonedDateTime actedAt) {
		if (schemaVersion != 0) {
			throw new IllegalStateException("Submission act schema version is " + schemaVersion
					+ ", which is not currently supported");
		}
		SubmissionActData d = Utils.OM.convertValue(null == recordData ? Map.of() : recordData,
				SubmissionActData.class);
		d.setUuid(uuid);
		d.setOrg(org);
		d.setSubmission(submission);
		d.setDraft(draft);
		d.setRelease(release);
		d.setVersion(version);
		d.setKind(kind);
		d.setActor(actor);
		d.setCause(cause);
		d.setCausedBy(causedBy);
		d.setActedAt(actedAt);
		return d;
	}
}
