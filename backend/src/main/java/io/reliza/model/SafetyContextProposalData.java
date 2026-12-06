/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import tools.jackson.core.type.TypeReference;

/**
 * A staged safety-context level awaiting review (or decided by the trust gate on import).
 * {@link #lineageKey} groups proposals from the same server-controlled source (org, release,
 * binding, effective issuer, uploader): a re-upload supersedes a PENDING proposal of its own
 * lineage only, so one uploader cannot clear another's review queue.
 *
 * <p>{@link #rejectKind} tells a reviewer's rejection (REVIEWED, also read for a REJECTED row
 * stored without the key) from the undo of a whole upload (UPLOAD_UNDONE), which an identical
 * re-upload stages again. {@link #supersededByProposal} is the row that superseded this one,
 * which lets that undo restore it.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SafetyContextProposalData extends SafetyContextData {

	/**
	 * Why a REJECTED proposal was rejected: a reviewer's judgement on the level (single reject or a
	 * multi-selection), or the undo of the upload it came from (document-mode bulk reject).
	 */
	public enum RejectKind { REVIEWED, UPLOAD_UNDONE }

	@JsonProperty("lineageKey") private String lineageKey;
	@JsonProperty("status") private ProposalStatus status = ProposalStatus.PENDING;
	@JsonProperty("actedBy") private UUID actedBy;
	@JsonFormat(shape = JsonFormat.Shape.STRING)
	@JsonProperty("actedAt") private Instant actedAt;
	@JsonProperty("acceptComment") private String acceptComment;
	@JsonProperty("rejectReason") private String rejectReason;
	@JsonProperty("acceptedRecordUuid") private UUID acceptedRecordUuid;
	/** One random uuid per bulk reject call, on every row that call rejected. */
	@JsonProperty("rejectBatch") private UUID rejectBatch;
	/**
	 * Set by every reviewer rejection since SAFE-8 (single reject REVIEWED, bulk reject its mode's kind);
	 * absent on older REJECTED rows and on the import-mode rejection of SAFE-3's recheck, both read as
	 * REVIEWED. The rejected-level hold (SAFE-68) counts a kind-less rejection only with
	 * {@code actedBy}, so the recheck's import-mode rejection does not hold.
	 */
	@JsonProperty("rejectKind") private RejectKind rejectKind;
	/** The proposal that superseded this one (set with status SUPERSEDED; cleared by a restore). */
	@JsonProperty("supersededByProposal") private UUID supersededByProposal;
	/**
	 * SAFE-3 REQ-308: the uploading credential and its Finding Analysis write answer at the
	 * row's target at upload. The recheck after a reconcile auto-accepts only when this answer
	 * is YES and the same credential can act and holds the right now (REQ-307). Proposal-only,
	 * not copied to records, not in GraphQL; absent on rows written before SAFE-3 (they stage).
	 */
	@JsonProperty("uploadCredentialKind") private ImportPrincipal uploadCredentialKind;
	/** The credential's own uuid (a USER key's uuid, never its owner's). */
	@JsonProperty("uploadCredential") private UUID uploadCredential;
	@JsonProperty("uploadFawAtTarget") private ImportAuthorityCheck uploadFawAtTarget;

	public static SafetyContextProposalData dataFromRecord(SafetyContextProposal entity) {
		if (entity.getSchemaVersion() != 0) {
			throw new IllegalStateException("Safety context proposal schema version is "
				+ entity.getSchemaVersion() + ", which is not currently supported");
		}
		SafetyContextProposalData data = Utils.OM.convertValue(entity.getRecordData(), SafetyContextProposalData.class);
		data.setUuid(entity.getUuid());
		return data;
	}

	public Map<String, Object> toRecordData() {
		return Utils.OM.convertValue(this, new TypeReference<Map<String, Object>>() {});
	}
}
