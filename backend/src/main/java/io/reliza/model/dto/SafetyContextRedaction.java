/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;

/**
 * SC7: what a safety entry withholds when the caller may not read the release its level was uploaded
 * on (SAFE-4 architecture 3.7). {@link #SOURCE_FIELDS} name that release, its artifact, the people who
 * uploaded, overrode, accepted or decided the level and their text, and the identifiers of the hidden
 * document and upload, and whether that release still lists the purl (SAFE-3 uploadReleaseInventory);
 * {@link #KEPT_FIELDS} are the level and why it applies, which the caller reads
 * through the gate of the release or component they asked about. SAFE-8 (architecture 3.9 item 3):
 * the source release's component name and a rejection's batch and kind are withheld with the
 * decision's actor and reason; {@code sourceReleaseState} is kept, as the signal: the caller sets it
 * to NOT_VISIBLE on every redacted entry.
 *
 * <p>Every property of {@link SafetyContextEntryWebDto} is in exactly one of the two lists
 * (SafetyContextRedactionTest): a field added to the DTO must be classified here.
 */
public final class SafetyContextRedaction {

	/** DTO properties nulled on a redacted entry. */
	public static final List<String> SOURCE_FIELDS = List.of(
		"sourceReleaseVersion", "releaseUuid",
		"sourceArtifact", "sourceDeleted",
		"uploadedBy",
		"overrideActor", "overrideActorName",
		"acceptedBy", "acceptedByName", "acceptComment",
		"actedBy", "rejectReason",
		"docSerialNumber", "docVersion", "sourceDocumentHash", "sourceAssertionHash",
		"lineageKey",
		"proposalUuid", "acceptedRecordUuid",
		"sourceComponentName", "rejectBatch", "rejectKind", "uploadReleaseInventory");

	/** DTO properties a redacted entry keeps as they are ({@code sourceRedacted} is set to true). */
	public static final List<String> KEPT_FIELDS = List.of(
		"uuid", "kind", "org", "proposalStatus", "recordStatus", "scope", "scopeUuid",
		"componentPurl", "sbomComponentUuid", "schemeKey", "blueprintRefId", "assetRefId",
		"levelRaw", "levelNormalized", "levelRank", "levelNote",
		"levelChange", "comparedWith", "comparedRecordUuid",
		"overridesScope", "overridesLevel", "overridesRecordUuid", "carried", "shownForPurl",
		"componentMostConservative", "verificationStatus",
		"issuerClassDerived", "issuerClassEffective", "originBinding", "issuerOverride",
		"overrideHonoured", "elevatedByOverride",
		"importMode", "gateRule", "notes", "matchStatus", "statusReason", "conflictFlag",
		"sourceFormat", "specCommit",
		"acceptedVia", "acceptedAt", "actedAt", "acceptedByUploader", "supersededBy",
		"appliesToRelease", "appliesToReleaseVersion", "appliesToComponent", "appliesToComponentName",
		"appliesToReleaseArchived",
		"sourceReleaseState",
		// gated on its own (SAFE-72 d5)
		"rejectedOnOtherVersion",
		"sourceRedacted");

	private SafetyContextRedaction() {
	}

	/**
	 * Nulls every field of {@link #SOURCE_FIELDS} and sets {@code sourceRedacted} to true; every
	 * other field is left as it is. Returns {@code dto}.
	 */
	public static SafetyContextEntryWebDto redact(SafetyContextEntryWebDto dto) {
		dto.setSourceReleaseVersion(null);
		dto.setReleaseUuid(null);
		dto.setSourceArtifact(null);
		dto.setSourceDeleted(null);
		dto.setUploadedBy(null);
		dto.setOverrideActor(null);
		dto.setOverrideActorName(null);
		dto.setAcceptedBy(null);
		dto.setAcceptedByName(null);
		dto.setAcceptComment(null);
		dto.setActedBy(null);
		dto.setRejectReason(null);
		dto.setDocSerialNumber(null);
		dto.setDocVersion(null);
		dto.setSourceDocumentHash(null);
		dto.setSourceAssertionHash(null);
		dto.setLineageKey(null);
		dto.setProposalUuid(null);
		dto.setAcceptedRecordUuid(null);
		dto.setSourceComponentName(null);
		dto.setRejectBatch(null);
		dto.setRejectKind(null);
		dto.setUploadReleaseInventory(null);
		dto.setSourceRedacted(Boolean.TRUE);
		return dto;
	}
}
