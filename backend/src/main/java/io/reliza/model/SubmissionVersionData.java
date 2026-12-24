/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils;
import lombok.Data;

/**
 * One immutable version of a regulatory submission (task TEA-35). {@code uuid} is the submission
 * (head) uuid. The manifest text, its sha256 and the signature slot are columns of their own and
 * never part of the JSONB record.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SubmissionVersionData {

	@JsonProperty
	private UUID uuid;
	@JsonProperty
	private int version;
	@JsonProperty
	private UUID org;
	@JsonProperty
	private UUID release;
	@JsonProperty
	private PackageKind kind;
	@JsonProperty
	private ZonedDateTime createdDate;
	@JsonProperty
	private UUID createdBy;
	/** Null on a create without one. */
	@JsonProperty
	private String reason;
	@JsonProperty
	private SubmissionSettingsRef settings;
	@JsonProperty
	private SubmissionProfileRef sbomProfile;
	/** The release SBOM this version pins (FDAW-7 3.7); null when the aggregate is excluded or skipped, and on every version stored before. */
	@JsonProperty
	private ReleaseSbomRef releaseSbom;
	/** Manifest order; RAW_ARTIFACTS holds one record per referenced artifact. */
	@JsonProperty
	private List<SubmissionPartRecord> parts = new ArrayList<>();
	@JsonProperty
	private UUID manifestArtifact;
	@JsonProperty
	private String manifestArtifactVersion;

	@JsonIgnore
	private String manifestSha256;
	@JsonIgnore
	private String manifest;
	@JsonIgnore
	private String signature;
	/**
	 * FDAW-31 3.4: the confirmations a Finalize recorded, in order (the held AUTHOR, then the SECOND_CONFIRMER;
	 * or the finalizer alone as AUTHOR); empty on a version written before Finalize. Absent from the record when empty.
	 */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	private List<VersionConfirmation> confirmations = new ArrayList<>();
	/** FDAW-31 3.4: the build Finalize locked; null on a version written before. */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private VersionBuild build;
	/** FDAW-31 3.4: the draft's reason category; null on a version written before. */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private NewVersionReason newVersionReason;
	/** FDAW-31 3.4: the version this one replaces, as the draft named it; null otherwise. */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private ReplacesRef replaces;
	/** FDAW-31 3.4: the five counts of the build's diff; null without a diff. */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private DiffSummary diffSummary;
	/** FDAW-16 3.7: the readiness check the Finalize gate judged; null on a version written before. */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private CheckSummary checkSummary;
	/**
	 * FDAW-220 3.7 (item 21): the residual risk conclusions of the version's exploitable findings as Finalize recorded
	 * them, from the reading its readiness gate judged; null on every version written before FDAW-220 (no section in
	 * the record of review), a list (possibly empty) on every version Finalize writes since.
	 */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<VersionConclusion> conclusions;
	/**
	 * FDAW-230: the draft's FDA documentation level at Finalize; null when none was stated or on a version written
	 * before FDAW-230.
	 */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private FdaDocumentationLevel documentationLevel;
	/**
	 * FDAW-399 3.3: the work saved while the draft was open, counted at Finalize; null on a version finalized before
	 * FDAW-399, or when the count failed. Never read by the manifest, the README, any part or the record of review.
	 */
	@JsonProperty
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private DraftActivity draftActivity;

	/** The submission (head) this version belongs to: the wire name of {@code uuid}. */
	@JsonIgnore
	public UUID getSubmission() {
		return uuid;
	}

	public void setConfirmations(List<VersionConfirmation> confirmations) {
		this.confirmations = null == confirmations ? new ArrayList<>() : new ArrayList<>(confirmations);
	}

	public void setParts(List<SubmissionPartRecord> parts) {
		this.parts = null == parts ? new ArrayList<>() : new ArrayList<>(parts);
	}

	/** The JSONB record: everything but the manifest, its sha256 and the signature. */
	public Map<String, Object> toRecordData() {
		@SuppressWarnings("unchecked")
		Map<String, Object> m = Utils.OM.convertValue(this, java.util.LinkedHashMap.class);
		return m;
	}

	/**
	 * The version as data: the key and the other columns override the record; the manifest, its
	 * sha256 and the signature come from their columns only. The entity lives in a Pro package, so
	 * its columns are passed in.
	 */
	public static SubmissionVersionData dataFromRecord(Map<String, Object> recordData, int schemaVersion, UUID uuid,
			int version, UUID org, UUID release, ZonedDateTime createdDate, UUID createdBy, String manifest,
			String manifestSha256, String signature) {
		if (schemaVersion != 0) {
			throw new IllegalStateException("Submission version schema version is " + schemaVersion
					+ ", which is not currently supported");
		}
		SubmissionVersionData d = Utils.OM.convertValue(recordData, SubmissionVersionData.class);
		d.setUuid(uuid);
		d.setVersion(version);
		d.setOrg(org);
		d.setRelease(release);
		d.setCreatedDate(createdDate);
		d.setCreatedBy(createdBy);
		d.setManifest(manifest);
		d.setManifestSha256(manifestSha256);
		d.setSignature(signature);
		return d;
	}
}
