/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.reliza.common.Utils;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class DownloadLogData extends RelizaDataParent implements RelizaObject {

	public enum DownloadType {
		ARTIFACT_DOWNLOAD,
		RAW_ARTIFACT_DOWNLOAD,
		VDR_EXPORT,
		VEX_EXPORT,
		SBOM_EXPORT,
		CLE_EXPORT,
		/** A read through the TEA surface (task TEA-5 adds the type; part 5 writes the rows). */
		TEA_DOWNLOAD,
		/** A Final zip of one package version (FDAW-117); A6 reads it as the version's export. */
		PACKAGE_ZIP_DOWNLOAD,
		/** A record of review of one package version, exported alone (FDAW-119); A6 does not read it. */
		RECORD_OF_REVIEW_EXPORT,
		/** A draft zip of a draft's build (FDAW-120): no package version; A6 does not read it. */
		DRAFT_ZIP_DOWNLOAD,
		/** A Safety impact report JSON of one release (SAFE-78): it names the people who recorded conclusions. */
		SAFETY_IMPACT_REPORT_EXPORT
	}

	public enum DownloadSubjectType {
		ARTIFACT,
		RELEASE,
		COMPONENT
	}

	/** Single flat config class — only fields relevant to the DownloadType will be non-null. */
	@Builder
	@Data
	@lombok.NoArgsConstructor
	@lombok.AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class DownloadConfig {
		// ARTIFACT_DOWNLOAD / RAW_ARTIFACT_DOWNLOAD
		private UUID artifactUuid;
		private Integer artifactVersion;

		// SBOM_EXPORT / VDR_EXPORT / OBOM_EXPORT / VEX_EXPORT / CLE_EXPORT (release-scoped) /
		// PACKAGE_ZIP_DOWNLOAD / RECORD_OF_REVIEW_EXPORT / DRAFT_ZIP_DOWNLOAD (the draft's release) /
		// SAFETY_IMPACT_REPORT_EXPORT
		private UUID releaseUuid;

		// CLE_EXPORT (component-scoped) / PACKAGE_ZIP_DOWNLOAD / RECORD_OF_REVIEW_EXPORT (the head's component) /
		// DRAFT_ZIP_DOWNLOAD (the draft's component)
		private UUID componentUuid;

		// SBOM-specific
		private Boolean tldOnly;
		private Boolean ignoreDev;
		// SBOM_EXPORT: whether components of type file were left out (SCORE-11). The parsed
		// value, never null on rows written since: absent and false mean the same here.
		private Boolean excludeFileComponents;
		private String structure;
		private String belongsTo;
		// SBOM_EXPORT: a BomMediaType name. The GraphQL type serves this field as that enum, so any other text
		// fails the read of the whole log (FDAW-119 3.7). PACKAGE_ZIP_DOWNLOAD, RECORD_OF_REVIEW_EXPORT and
		// DRAFT_ZIP_DOWNLOAD leave it null.
		private String mediaType;
		private List<String> excludeCoverageTypes;

		// VDR-specific / VEX-specific (shared snapshot controls)
		private Boolean includeSuppressed;
		private ZonedDateTime upToDate;
		private String targetLifecycle;
		private String targetApproval;

		// VEX-specific: whether IN_TRIAGE statements are included in the exported VEX document.
		private Boolean includeInTriage;

		// SBOM_EXPORT / ARTIFACT_DOWNLOAD: the per-export metadata flags, recorded EXACTLY as
		// the caller sent them -- null means the argument was omitted and today's behaviour
		// applied, which is a different fact from an explicit false and the one an auditor
		// reconstructing what a submitted document contained needs to be able to tell apart.
		private Boolean includeSupportMetadata;
		private Boolean includeInternalMetadata;
		// SBOM_EXPORT: whether the caller asked to include the components the organization classified DEV
		// (FDAW-280 3.2); null when omitted. A database audit trace only: not on the GraphQL DownloadConfig type.
		private Boolean includeDevClassifiedComponents;

		// TEA_DOWNLOAD (written by the TEA surface, part 5): the printed EXTERNAL key id that read, null
		// for an anonymous read; the publication, the collection version, the TEA artifact id and its
		// revision; and what was read (the path kind).
		private String teaKeyId;
		private UUID teaPublication;
		private Integer teaCollectionVersion;
		private UUID teaArtifactUuid;
		private Integer teaArtifactVersion;
		private TeaDownloadObject teaObject;

		// PACKAGE_ZIP_DOWNLOAD / RECORD_OF_REVIEW_EXPORT: the head and the version number. A DRAFT_ZIP_DOWNLOAD
		// row leaves both null: a draft is no version, and its planned number may never become one
		private UUID submissionUuid;
		private Integer submissionVersion;
		// PACKAGE_ZIP_DOWNLOAD only (FDAW-12): the mark of the acts the zip's record of review listed
		private String submissionActsSha256;

	}

	private UUID uuid;
	private UUID org;
	private DownloadType downloadType;
	private DownloadSubjectType subjectType;
	private UUID subjectUuid;
	private String subjectName;
	private UUID downloadedBy;
	private String downloadedByName;
	private String ipAddress;
	private DownloadConfig downloadConfig;

	@Override
	public UUID getResourceGroup() {
		return null;
	}

	public static DownloadLogData dataFromRecord(DownloadLog dl) {
		if (dl.getSchemaVersion() != 0) {
			throw new IllegalStateException("DownloadLog schema version " + dl.getSchemaVersion() + " is not currently supported");
		}
		Map<String, Object> recordData = dl.getRecordData();
		DownloadLogData dld = Utils.OM.convertValue(recordData, DownloadLogData.class);
		dld.setUuid(dl.getUuid());
		dld.setCreatedDate(dl.getCreatedDate());
		return dld;
	}
}
