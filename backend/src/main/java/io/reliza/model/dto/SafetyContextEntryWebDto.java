/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.IssuerClass;
import io.reliza.model.ProposalStatus;
import io.reliza.model.SafetyContextData;
import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.GateRule;
import io.reliza.model.SafetyContextData.LevelChange;
import io.reliza.model.SafetyContextData.LevelNote;
import io.reliza.model.SafetyContextData.MatchStatus;
import io.reliza.model.SafetyContextData.Note;
import io.reliza.model.SafetyContextData.DocumentFormat;
import io.reliza.model.SafetyContextData.VerificationStatus;
import io.reliza.model.SafetyContextProposalData;
import io.reliza.model.SafetyContextProposalData.RejectKind;
import io.reliza.model.SafetyContextRecordData;
import io.reliza.model.SafetyContextRecordData.AcceptedVia;
import io.reliza.model.SafetyContextRecordData.RecordStatus;
import io.reliza.model.SafetyContextRecordData.ReleaseInventory;
import lombok.Data;

/**
 * GraphQL view of a safety-context proposal or record (GraphQL type SafetyContextEntry). The raw
 * asset JSON is deliberately absent; it is served only by getSafetyContextSourceAssertion.
 * Timestamps are UTC instants. Every field is classified in {@link SafetyContextRedaction} as a
 * source field (withheld from a caller who may not read the source release) or a kept one.
 */
@Data
public class SafetyContextEntryWebDto {

	public enum Kind { PROPOSAL, RECORD }

	/**
	 * The release a level was uploaded on, as the caller may see it: AVAILABLE or ARCHIVED when the
	 * caller may read it, DELETED when it no longer exists and the caller reads the org wide,
	 * NOT_VISIBLE otherwise.
	 */
	public enum SourceReleaseState { AVAILABLE, ARCHIVED, DELETED, NOT_VISIBLE }

	/**
	 * The only fields {@link #levelOnly} sets (SAFE-8 REQ-802): the level, its scope and package,
	 * and how and when it was accepted, NOT_VISIBLE and sourceRedacted true (SAFE-8 3.9, i26). Every
	 * other field keeps its default.
	 */
	public static final Set<String> LEVEL_ONLY_FIELDS = Set.of("kind", "org", "scope", "componentPurl", "schemeKey",
		"levelRaw", "levelNormalized", "levelRank", "recordStatus", "acceptedVia", "acceptedAt", "sourceReleaseState",
		"sourceRedacted");

	private UUID uuid;
	private Kind kind;
	private UUID org;
	private ProposalStatus proposalStatus;
	private RecordStatus recordStatus;
	private AnalysisScope scope;
	private UUID scopeUuid;
	private String componentPurl;
	private UUID sbomComponentUuid;
	private String schemeKey;
	private String blueprintRefId;
	private String assetRefId;
	private String levelRaw;
	private String levelNormalized;
	private Integer levelRank;
	private LevelNote levelNote;
	private LevelChange levelChange;
	// Null unless the caller may read the compared record (set by the data fetcher).
	private UUID comparedRecordUuid;
	private ComparedWith comparedWith;
	// Release view only: the nearest broader ACTIVE level this row hides.
	private AnalysisScope overridesScope;
	private String overridesLevel;
	private UUID overridesRecordUuid;
	// Release view only: true when the row is carried from another version for shownForPurl; null elsewhere.
	private Boolean carried;
	private String shownForPurl;
	private Boolean componentMostConservative;
	private VerificationStatus verificationStatus;
	private IssuerClass issuerClassDerived;
	private IssuerClass issuerClassEffective;
	private ArtifactBelongsTo originBinding;
	private IssuerClass issuerOverride;
	private boolean overrideHonoured;
	private boolean elevatedByOverride;
	private UUID overrideActor;
	private String overrideActorName;
	private ImportMode importMode;
	private GateRule gateRule;
	private List<Note> notes;
	private MatchStatus matchStatus;
	private String statusReason;
	private boolean conflictFlag;
	private UUID sourceArtifact;
	private Boolean sourceDeleted;
	private UUID releaseUuid;
	// Version of the release the level was uploaded on (set on read; may differ from the release viewed;
	// null when sourceRedacted).
	private String sourceReleaseVersion;
	// Component of the release the level was uploaded on; null unless sourceReleaseState is AVAILABLE or ARCHIVED.
	private String sourceComponentName;
	// Set on read for every entry with a releaseUuid, and NOT_VISIBLE on every entry with sourceRedacted true.
	private SourceReleaseState sourceReleaseState;
	// SAFE-72: set by the data fetcher on PENDING and ACCEPTED proposals of the proposal lists only, from
	// rejections of the same level on earlier versions that the caller may read (architecture d5); null elsewhere.
	private RejectedOnOtherVersionWebDto rejectedOnOtherVersion;
	private DocumentFormat sourceFormat;
	private String specCommit;
	private String docSerialNumber;
	private Integer docVersion;
	private String sourceDocumentHash;
	private String sourceAssertionHash;
	private UUID uploadedBy;
	private String lineageKey;
	private UUID actedBy;
	private String actedAt;
	private String acceptComment;
	private String rejectReason;
	private UUID acceptedRecordUuid;
	private UUID rejectBatch;
	// The stored kind of a REJECTED proposal, REVIEWED when it has none; null for any other status.
	private RejectKind rejectKind;
	private UUID proposalUuid;
	private AcceptedVia acceptedVia;
	private UUID acceptedBy;
	private String acceptedByName;
	private String acceptedAt;
	private boolean acceptedByUploader;
	private UUID supersededBy;
	// Records only (SAFE-3 REQ-314): whether the upload release still lists the purl; null on proposals
	// and when sourceRedacted (it describes the upload release, a SOURCE_FIELD).
	private ReleaseInventory uploadReleaseInventory;
	// Release view and device view only (null elsewhere): the release whose own view this row was
	// resolved for (on a product release, the product or one of its component releases), its version,
	// component, component name and whether it is archived (SAFE-4 REQ-402).
	private UUID appliesToRelease;
	private String appliesToReleaseVersion;
	private UUID appliesToComponent;
	private String appliesToComponentName;
	private Boolean appliesToReleaseArchived;
	// Set on read for every entry: true when the caller may not read the release the level was uploaded
	// on, and every field of SafetyContextRedaction.SOURCE_FIELDS was withheld (null whatever is stored).
	private Boolean sourceRedacted;

	public static SafetyContextEntryWebDto fromProposal(SafetyContextProposalData d) {
		SafetyContextEntryWebDto dto = shared(d, Kind.PROPOSAL);
		dto.setProposalStatus(d.getStatus());
		dto.setLineageKey(d.getLineageKey());
		dto.setActedBy(d.getActedBy());
		dto.setActedAt(d.getActedAt() == null ? null : d.getActedAt().toString());
		dto.setAcceptComment(d.getAcceptComment());
		dto.setRejectReason(d.getRejectReason());
		dto.setAcceptedRecordUuid(d.getAcceptedRecordUuid());
		dto.setRejectBatch(d.getRejectBatch());
		if (d.getStatus() == ProposalStatus.REJECTED) {
			dto.setRejectKind(d.getRejectKind() != null ? d.getRejectKind() : RejectKind.REVIEWED);
		}
		return dto;
	}

	/**
	 * A record the caller may not read, shown only as its level: the fields of
	 * {@link #LEVEL_ONLY_FIELDS}, with {@code sourceReleaseState} NOT_VISIBLE and {@code sourceRedacted}
	 * true (the source fields are withheld, SAFE-4 SC7). Nothing else is copied,
	 * so no identifying or source field (today's or one added later) can reach the caller.
	 */
	public static SafetyContextEntryWebDto levelOnly(SafetyContextRecordData d) {
		SafetyContextEntryWebDto dto = new SafetyContextEntryWebDto();
		dto.setKind(Kind.RECORD);
		dto.setOrg(d.getOrg());
		dto.setScope(d.getScope());
		dto.setComponentPurl(d.getComponentPurl());
		dto.setSchemeKey(d.getSchemeKey());
		dto.setLevelRaw(d.getLevelRaw());
		dto.setLevelNormalized(d.getLevelNormalized());
		dto.setLevelRank(d.getLevelRank());
		dto.setRecordStatus(d.getStatus());
		dto.setAcceptedVia(d.getAcceptedVia());
		dto.setAcceptedAt(d.getAcceptedAt() == null ? null : d.getAcceptedAt().toString());
		dto.setSourceReleaseState(SourceReleaseState.NOT_VISIBLE);
		dto.setSourceRedacted(Boolean.TRUE);
		return dto;
	}

	public static SafetyContextEntryWebDto fromRecord(SafetyContextRecordData d) {
		SafetyContextEntryWebDto dto = shared(d, Kind.RECORD);
		dto.setRecordStatus(d.getStatus());
		dto.setProposalUuid(d.getProposalUuid());
		dto.setAcceptedVia(d.getAcceptedVia());
		dto.setAcceptedBy(d.getAcceptedBy());
		dto.setAcceptedAt(d.getAcceptedAt() == null ? null : d.getAcceptedAt().toString());
		dto.setAcceptedByUploader(d.isAcceptedByUploader());
		dto.setAcceptComment(d.getAcceptComment());
		dto.setSupersededBy(d.getSupersededBy());
		dto.setUploadReleaseInventory(d.getUploadReleaseInventory());
		return dto;
	}

	private static SafetyContextEntryWebDto shared(SafetyContextData d, Kind kind) {
		SafetyContextEntryWebDto dto = new SafetyContextEntryWebDto();
		dto.setUuid(d.getUuid());
		dto.setKind(kind);
		dto.setOrg(d.getOrg());
		dto.setScope(d.getScope());
		dto.setScopeUuid(d.getScopeUuid());
		dto.setComponentPurl(d.getComponentPurl());
		dto.setSbomComponentUuid(d.getSbomComponentUuid());
		dto.setSchemeKey(d.getSchemeKey());
		dto.setBlueprintRefId(d.getBlueprintRefId());
		dto.setAssetRefId(d.getAssetRefId());
		dto.setLevelRaw(d.getLevelRaw());
		dto.setLevelNormalized(d.getLevelNormalized());
		dto.setLevelRank(d.getLevelRank());
		dto.setLevelNote(d.getLevelNote());
		dto.setLevelChange(d.getLevelChange());
		dto.setComparedRecordUuid(d.getComparedRecordUuid());
		dto.setComparedWith(d.getComparedWith());
		dto.setVerificationStatus(d.getVerificationStatus());
		dto.setIssuerClassDerived(d.getIssuerClassDerived());
		dto.setIssuerClassEffective(d.getIssuerClassEffective());
		dto.setOriginBinding(d.getOriginBinding());
		dto.setIssuerOverride(d.getIssuerOverride());
		dto.setOverrideHonoured(d.isOverrideHonoured());
		dto.setElevatedByOverride(d.isElevatedByOverride());
		dto.setOverrideActor(d.getOverrideActor());
		dto.setImportMode(d.getImportMode());
		dto.setGateRule(d.getGateRule());
		dto.setNotes(d.getNotes() == null ? List.of() : List.copyOf(d.getNotes()));
		dto.setMatchStatus(d.getMatchStatus());
		dto.setStatusReason(d.getStatusReason());
		dto.setConflictFlag(d.isConflictFlag());
		dto.setSourceArtifact(d.getSourceArtifact());
		dto.setReleaseUuid(d.getReleaseUuid());
		dto.setSourceFormat(d.getSourceFormat());
		dto.setSpecCommit(d.getSpecCommit());
		dto.setDocSerialNumber(d.getDocSerialNumber());
		dto.setDocVersion(d.getDocVersion());
		dto.setSourceDocumentHash(d.getSourceDocumentHash());
		dto.setSourceAssertionHash(d.getSourceAssertionHash());
		dto.setUploadedBy(d.getUploadedBy());
		return dto;
	}
}
