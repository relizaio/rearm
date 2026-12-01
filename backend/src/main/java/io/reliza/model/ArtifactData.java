/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.net.URI;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.CommonVariables.StatusEnum;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.model.dto.ImportSummary;
import io.reliza.model.dto.ReleaseMetricsDto;
import io.reliza.model.Link;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.DigestAlgorithm;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;

@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ArtifactData extends RelizaDataParent implements RelizaObject {
	
    public enum ArtifactType {
    	BOM,
        ATTESTATION,
        VDR,
        BOV,
        VEX,
        SAFETY_CONTEXT,
        USER_DOCUMENT,
        DEVELOPMENT_DOCUMENT,
        PROJECT_DOCUMENT,
        MARKETING_DOCUMENT,
        TEST_REPORT,
        CODE_SCANNING_RESULT,
        @Deprecated SARIF, /* CODE_SCANNING_RESULT should be used instead of SARIF with SARIF set as a format*/
        BUILD_META,
        CERTIFICATION,
        FORMULATION,
        LICENSE,
        RELEASE_NOTES,
        SECURITY_TXT,
        THREAT_MODEL,
        SIGNATURE,
        SIGNED_PAYLOAD,
        PUBLIC_KEY,
        CERTIFICATE_X_509,
        CERTIFICATE_PGP,
		RISK_ASSESSMENT,
        // AI-agent self-reported artifact attached to an AgentSession --
        // orientation briefs, mid-session checkpoints, end-of-session
        // summaries, etc. Used as the data source for agentic policies
        // ("session must carry an orientation report before the first
        // commit is accepted"). Free-form contents -- the policy CEL
        // inspects type + display identifier / tags / bom data.
        AGENTIC_REPORT,
        // A document ReARM generates for a regulatory submission (an FDA premarket package): the
        // assessment narrative, the device support statement, the support addendum, the CLE and the
        // package manifest. The submission's kind and part are on its submissionKind / submissionPart tags.
        REGULATORY_DOCUMENT,
        OTHER,
        /**
         * Marks a stored type name this server version does not know (a type a newer build added, read
         * after a rollback or a downgrade). Never stored: the stored name is kept verbatim and written
         * back (see {@link ArtifactData#getStoredTypeName()}). Never accepted as input. Reserved: no real
         * type may ever be called UNKNOWN. Declared last; also the default for the one property that
         * reads unknown names leniently ({@link PackagePartOptions#artifactTypes()}).
         */
        @JsonEnumDefaultValue
        UNKNOWN;

        /**
         * The parser for a type name read from storage: null for null, the value for a declared name
         * other than UNKNOWN, and UNKNOWN for anything else, the literal "UNKNOWN" included. Unlike a
         * boundary parser it never returns null for an unrecognised name: a stored row must be listed,
         * and null would read as an untyped artifact.
         */
        public static ArtifactType fromStoredName(String name) {
            if (null == name) return null;
            for (ArtifactType t : values()) {
                if (t != UNKNOWN && t.name().equals(name)) return t;
            }
            return UNKNOWN;
        }
    }
    
	public enum StoredIn {
		REARM,
		EXTERNALLY
	}
	
    public enum InventoryType {
        SOFTWARE,
        HARDWARE,
        CRYPTOGRAPHY,
        SERVICE,
        VULNERABILITY
    }
    
	// TODO incorporate into TEA - that is already used
	@Deprecated
    public enum IdentityType {
        PURL,
        CPE,
        SWID,
        GAV,
        GTIN,
        GMN,
        MANUFACTURER_VERSION,
        EAN,
        UID;
      }
	
	public enum BomFormat {
		CYCLONEDX,
		SPDX
	}
	
	public enum SerializationFormat {
		JSON,
		YAML,
		XML,
		OTHER
	}
	
	public enum SpecVersion {
		// CycloneDX versions
		CYCLONEDX_1_0,
		CYCLONEDX_1_1,
		CYCLONEDX_1_2,
		CYCLONEDX_1_3,
		CYCLONEDX_1_4,
		CYCLONEDX_1_5,
		CYCLONEDX_1_6,
		CYCLONEDX_1_7,
		CYCLONEDX_2_0,
		// SPDX versions
		SPDX_2_0,
		SPDX_2_1,
		SPDX_2_2,
		SPDX_2_3,
		SPDX_3_0,
		// SARIF versions
		SARIF_2_0,
		SARIF_2_1,
		// OpenVEX versions
		OPENVEX_0_2,
		// CSAF versions
		CSAF_2_0,
		CSAF_2_1;

		/**
		 * The CycloneDX {@code specVersion} string ("1.6") as a constant, or null for a value
		 * that is not a CycloneDX version we know.
		 *
		 * <p>Lives on the enum rather than in a caller so that "parse at the boundary, compare
		 * on the enum" has a boundary to parse at. Two callers now need it -- the ingest
		 * classifier and the support injector's declarations gate -- and the second arrived by
		 * writing a string comparison, which is the outcome this method exists to prevent.
		 *
		 * <p><b>Do not compare members of this enum with {@code ordinal()}.</b> It holds four
		 * unrelated format families in one declaration, so {@code SPDX_2_0} outranks
		 * {@code CYCLONEDX_1_6} and any "at least version X" test written that way is wrong for
		 * every non-CycloneDX document. Use explicit set membership.
		 */
		public static SpecVersion fromCycloneDxVersionString(String version) {
			if (null == version) {
				return null;
			}
			return switch (version) {
				case "1.0" -> CYCLONEDX_1_0;
				case "1.1" -> CYCLONEDX_1_1;
				case "1.2" -> CYCLONEDX_1_2;
				case "1.3" -> CYCLONEDX_1_3;
				case "1.4" -> CYCLONEDX_1_4;
				case "1.5" -> CYCLONEDX_1_5;
				case "1.6" -> CYCLONEDX_1_6;
				case "1.7" -> CYCLONEDX_1_7;
				case "2.0" -> CYCLONEDX_2_0;
				default -> null;
			};
		}
	}

	public enum DigestScope {
		ORIGINAL_FILE, //user provided
		OCI_STORAGE,
		REARM, // custom digest calculated only on components and dependencies
		// sha256 of the bytes exactly as uploaded, hashed by us rather than declared or derived.
		// Present only on artifacts whose upload was retained, so its presence is the signal
		// that the checksum can be verified against the file the publisher built and signed.
		AS_UPLOADED,
		RAW_OCI_STORAGE; // OCI manifest digest of the retained upload, addresses the blob itself

		/**
		 * Scopes this server derives itself, which a client may therefore never declare.
		 *
		 * <p>This enum is shared by the GraphQL output type {@code DigestRecord} and the INPUT
		 * type {@code DigestRecordInput}, so every value added here becomes settable by a
		 * caller. For ORIGINAL_FILE that is the intent -- it means "someone told us this
		 * digest". For these two it would be a forgery: AS_UPLOADED's whole meaning is that WE
		 * hashed the bytes, and RAW_OCI_STORAGE selects which blob the raw download fetches out
		 * of a repository shared across organizations. Accepting either from input would let a
		 * caller choose the checksum ReARM publishes as its own, or aim the download at bytes
		 * that are not theirs.
		 */
		// REARM: the only source of a REARM record is rebom's bomDigest, the content identity the SBOM pipeline joins on (SAFE-12).
		private static final Set<DigestScope> SERVER_DERIVED = Set.of(AS_UPLOADED, RAW_OCI_STORAGE, REARM);

		/** True when a client is allowed to declare this scope on an input digest record. */
		public boolean isClientDeclarable() {
			return !SERVER_DERIVED.contains(this);
		}
	}
	
	/**
	 * Immutable snapshot of an artifact version for version history
	 * Preserves essential artifact state at a specific point in time
	 */
	public record ArtifactVersionSnapshot(
		UUID originalUuid,        // CRITICAL: Preserve original UUID for replacement scenarios
		ZonedDateTime versionDate,
		String version,
		@JsonProperty("type") String storedType,  // the stored type name, verbatim (SAFE-11); read it as an enum through type()
		String displayIdentifier,
		List<Link> downloadLinks,
		List<InventoryType> inventoryTypes,
		BomFormat bomFormat,
		StoredIn storedIn,
		InternalBom internalBom,
		Set<DigestRecord> digestRecords,
		List<TagRecord> tags,
		StatusEnum status,
		List<UUID> artifacts,
		UUID org,  // Organization UUID for rebom lookups
		String ociRepositoryName,  // OCI repository name for downloadable artifacts (e.g., "downloadable-artifacts-2026-03")
		String rawOciRepositoryName  // OCI repository holding this version's RAW uploaded bytes; null for versions written before raw retention
	) {
		/**
		 * The snapshot's type: UNKNOWN when the stored name is not one this build knows, null when none.
		 * Not a record component, so Jackson does not see it; GraphQL resolves through it.
		 */
		public ArtifactType type() {
			return ArtifactType.fromStoredName(storedType);
		}

		/**
		 * Creates a version snapshot from current ArtifactData state
		 */
		public static ArtifactVersionSnapshot fromArtifactData(ArtifactData ad) {
			return new ArtifactVersionSnapshot(
				ad.getUuid(),
				ZonedDateTime.now(),
				ad.getVersion(),
				ad.getStoredTypeName(),
				ad.getDisplayIdentifier(),
				ad.getDownloadLinks() != null ? new ArrayList<>(ad.getDownloadLinks()) : new ArrayList<>(),
				ad.getInventoryTypes() != null ? new ArrayList<>(ad.getInventoryTypes()) : new ArrayList<>(),
				ad.getBomFormat(),
				ad.getStoredIn(),
				ad.getInternalBom(),
				ad.getDigestRecords() != null ? new LinkedHashSet<>(ad.getDigestRecords()) : new LinkedHashSet<>(),
				ad.getTags() != null ? new ArrayList<>(ad.getTags()) : new ArrayList<>(),
				ad.getStatus(),
				ad.getArtifacts() != null ? new ArrayList<>(ad.getArtifacts()) : new ArrayList<>(),
				ad.getOrg(),
				ad.getOciRepositoryName(),
				ad.getRawOciRepositoryName()
			);
		}
		
		/**
		 * Converts an ArtifactVersionSnapshot back to ArtifactData for GraphQL response
		 */
		public static ArtifactData fromSnapshot(ArtifactVersionSnapshot snapshot) {
			ArtifactData ad = new ArtifactData();
			ad.setUuid(snapshot.originalUuid());
			ad.setCreatedDate(snapshot.versionDate());
			ad.setUpdatedDate(snapshot.versionDate());
			ad.setVersion(snapshot.version());
			ad.setStoredTypeName(snapshot.storedType());
			ad.setDisplayIdentifier(snapshot.displayIdentifier());
			ad.setDownloadLinks(snapshot.downloadLinks());
			ad.setInventoryTypes(snapshot.inventoryTypes());
			ad.setBomFormat(snapshot.bomFormat());
			ad.setStoredIn(snapshot.storedIn());
			ad.setInternalBom(snapshot.internalBom());
			ad.setDigestRecords(snapshot.digestRecords());
			ad.setTags(snapshot.tags());
			ad.setStatus(snapshot.status());
			ad.setArtifacts(snapshot.artifacts());
			ad.setOrg(snapshot.org());
			ad.setOciRepositoryName(snapshot.ociRepositoryName());
			ad.setRawOciRepositoryName(snapshot.rawOciRepositoryName());
			// Note: previousVersions is intentionally not set to avoid infinite nesting
			return ad;
		}
	}

	public record DigestRecord(
		DigestAlgorithm algo, 
		String digest, 
		@JsonProperty(defaultValue = "ORIGINAL_FILE")
		DigestScope scope
	) {
		public DigestRecord(DigestAlgorithm algo, String digest){
			this(algo, digest, DigestScope.ORIGINAL_FILE);
		}
	}
    
    @Data
    @EqualsAndHashCode(callSuper = true)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DependencyTrackIntegration extends ReleaseMetricsDto {
    	private String dependencyTrackProject;
    	private String uploadToken;
    	private URI dependencyTrackFullUri;
    	private String projectName;
    	private String projectVersion;
    	private Boolean dtrackProjectDeleted = false;
    	private Boolean dtrackSubmissionFailed = false;
    	private Integer dtrackSubmissionAttempts = 0;
    	private String dtrackSubmissionFailureReason;
    	// FETCH-side failure tracking (distinct from the SUBMISSION-side trio above).
    	// Populated by SharedArtifactService.markArtifactDtrackFetchFailed when the
    	// paginated vuln/violation drain from DTrack throws; cleared by
    	// resetArtifactDtrackFetchFailedState on the next successful drain. The
    	// scheduler-pickup SQL filters on dtrackFetchSkipUntil to avoid re-attempting
    	// during the backoff window. ISO-8601 String (not ZonedDateTime) so the
    	// SQL ::timestamptz cast in the scheduler filter parses cleanly.
    	public static final int FETCH_FAILURE_REASON_MAX_LEN = 512;
    	private DtrackFetchStatus dtrackFetchStatus;
    	private Integer dtrackFetchFailureCount;
    	private String dtrackFetchFailureReason;
    	private String dtrackFetchSkipUntil;
    	private ZonedDateTime uploadDate;
    	/** TPF-125: the not-scannable marker; null (and no JSON key) on every scannable artifact. */
    	@JsonInclude(JsonInclude.Include.NON_NULL)
    	private ArtifactNotScannable notScannable;
    	
    	public static DependencyTrackIntegration fromReleaseMetricsDto(ReleaseMetricsDto rmd) {
    		DependencyTrackIntegration dti = new DependencyTrackIntegration();
    		
    		// Copy all fields from ReleaseMetricsDto
    		dti.setCritical(rmd.getCritical());
    		dti.setHigh(rmd.getHigh());
    		dti.setMedium(rmd.getMedium());
    		dti.setLow(rmd.getLow());
    		dti.setUnassigned(rmd.getUnassigned());
    		dti.setVulnerabilities(rmd.getVulnerabilities());
    		dti.setVulnerableComponents(rmd.getVulnerableComponents());
    		dti.setComponents(rmd.getComponents());
    		dti.setSuppressed(rmd.getSuppressed());
    		dti.setFindingsTotal(rmd.getFindingsTotal());
    		dti.setFindingsAudited(rmd.getFindingsAudited());
    		dti.setFindingsUnaudited(rmd.getFindingsUnaudited());
    		dti.setInheritedRiskScore(rmd.getInheritedRiskScore());
    		dti.setPolicyViolationsFail(rmd.getPolicyViolationsFail());
    		dti.setPolicyViolationsWarn(rmd.getPolicyViolationsWarn());
    		dti.setPolicyViolationsInfo(rmd.getPolicyViolationsInfo());
    		dti.setPolicyViolationsTotal(rmd.getPolicyViolationsTotal());
    		dti.setPolicyViolationsAudited(rmd.getPolicyViolationsAudited());
    		dti.setPolicyViolationsUnaudited(rmd.getPolicyViolationsUnaudited());
    		dti.setPolicyViolationsSecurityTotal(rmd.getPolicyViolationsSecurityTotal());
    		dti.setPolicyViolationsSecurityAudited(rmd.getPolicyViolationsSecurityAudited());
    		dti.setPolicyViolationsSecurityUnaudited(rmd.getPolicyViolationsSecurityUnaudited());
    		dti.setPolicyViolationsLicenseTotal(rmd.getPolicyViolationsLicenseTotal());
    		dti.setPolicyViolationsLicenseAudited(rmd.getPolicyViolationsLicenseAudited());
    		dti.setPolicyViolationsLicenseUnaudited(rmd.getPolicyViolationsLicenseUnaudited());
    		dti.setPolicyViolationsOperationalTotal(rmd.getPolicyViolationsOperationalTotal());
    		dti.setPolicyViolationsOperationalAudited(rmd.getPolicyViolationsOperationalAudited());
    		dti.setPolicyViolationsOperationalUnaudited(rmd.getPolicyViolationsOperationalUnaudited());
    		dti.setLastScanned(rmd.getLastScanned());
    		dti.setFirstScanned(rmd.getFirstScanned());
    		dti.setViolationDetails(rmd.getViolationDetails());
    		dti.setVulnerabilityDetails(rmd.getVulnerabilityDetails());
    		dti.setWeaknessDetails(rmd.getWeaknessDetails());
    		
    		// DependencyTrack-specific fields remain null
    		dti.setDependencyTrackProject(null);
    		dti.setUploadToken(null);
    		dti.setDependencyTrackFullUri(null);
    		dti.setProjectName(null);
    		dti.setProjectVersion(null);
    		
    		return dti;
    	}
    }

	@Getter(AccessLevel.PUBLIC)
	@Setter(AccessLevel.PRIVATE)
	private UUID uuid;

	private UUID org;
	
	/**
	 * The stored type name, verbatim (SAFE-11): the single source of truth, so a name this build does
	 * not know is written back unchanged by every whole-record save. Read it as an enum through
	 * {@link #getType()}; copy it with {@link #getStoredTypeName()} / {@link #setStoredTypeName(String)}.
	 */
	@JsonProperty("type")
	@Getter(AccessLevel.NONE)
	@Setter(AccessLevel.NONE)
	private String type;
	
	private String displayIdentifier;
	private List<Link> downloadLinks = new ArrayList<>();
	private List<InventoryType> inventoryTypes = new ArrayList<>();
	private BomFormat bomFormat; // FIND ON create
	private SpecVersion specVersion;
	private SerializationFormat serializationFormat;
	private ZonedDateTime date;
	private StoredIn storedIn; 
	private InternalBom internalBom; // GENERATE
	@Deprecated
	private Set<String> digests = new LinkedHashSet<>(); // GENERATE FOR INTERNAL
	private Set<DigestRecord> digestRecords = new LinkedHashSet<>();
	private List<TagRecord> tags = new ArrayList<>();
	private StatusEnum status; // HOW TO ASSIGN, ANY FOR NOW
	private String version; // FIGURE OUT VERSIONING 
	@JsonIgnore
	private DependencyTrackIntegration metrics = new DependencyTrackIntegration();
	// Outcome of the inbound import this artifact triggered (importable types only, VEX
	// today; null otherwise). Persisted so the upload UI can report matched / unmatched
	// counts instead of a silently empty tab. The JSONB key stays vexImportSummary so
	// existing rows read unchanged; GraphQL serves it as importSummary too.
	private ImportSummary vexImportSummary;
	/**
	 * Artifact may have its own artifacts - this is for signature related artifacts, maybe there will be more use cases discovered later
	 */
	private List<UUID> artifacts = new ArrayList<>();
	/**
	 * SBOM rule B (SCORE-52 ADR-3, ADR-7): true when this BOM row was a copy, an upload of an
	 * existing serialNumber that stored no new version, by a principal that could not then have
	 * stored one. A copy makes its component a holder but never authorizes an update. Set by the
	 * server on every BOM upload, never caller input or output; null (rows written before rule B)
	 * reads as false.
	 */
	@JsonProperty
	private Boolean bomCopy;
	
	/**
	 * OCI repository name where this downloadable artifact is stored (e.g., "downloadable-artifacts-2026-03")
	 * 
	 * IMPORTANT: This field stores ONLY the repository name, NOT the full path.
	 * The namespace is added during retrieval via OciRepositoryUtil.constructRepositoryPath().
	 * 
	 * Format: "downloadable-artifacts-YYYY-MM" (without namespace prefix)
	 * Full path reconstruction: namespace + "/" + ociRepositoryName
	 * 
	 * For backwards compatibility, null means use default repository name ("downloadable-artifacts")
	 * Note: This is ONLY for downloadable artifacts. BOM storage is managed by rebom-backend.
	 */
	private String ociRepositoryName;

	/**
	 * OCI repository name holding the RAW uploaded bytes of a BOM artifact, in the same
	 * "downloadable-artifacts-YYYY-MM" form as {@link #ociRepositoryName}.
	 *
	 * A BOM artifact needs its own pointer because {@link #ociRepositoryName} already means
	 * rebom's PROCESSED copy (a rebom-artifacts-YYYY-MM repository). The raw copy is pushed
	 * by rearm-core into its own repository, so the two can sit in different months.
	 *
	 * Null means the artifact predates raw-byte retention: its uploaded bytes were never
	 * stored, and the raw download falls back to the rebom path. Paired with a
	 * {@link DigestScope#RAW_OCI_STORAGE} digest record, which addresses the blob itself.
	 */
	private String rawOciRepositoryName;

	/**
	 * The artifact's TEA id (task TEA-5): null until a TEA publication first names this row, then
	 * never changed. One TEA artifact per row: a replacement that creates a new row is a new TEA
	 * artifact. Server-minted only (ArtifactService.ensureTeaUuid); no input carries it, and an
	 * in-place re-upload carries it forward.
	 */
	@JsonProperty
	private UUID teaUuid;

	@Getter(AccessLevel.PUBLIC)
	@Setter(AccessLevel.PRIVATE)
	private List<ArtifactVersionSnapshot> previousVersions = new ArrayList<>();

	/**
	 * Top-level keys of a stored record that this class does not map: keys a newer build wrote
	 * (SAFE-11). Filled only from stored records ({@code record_data} through {@link #dataFromRecord}
	 * and {@link #fromLite}), written back at the top level by every whole-record save, never served
	 * and never set from input (inputs bind {@link ArtifactDto}; {@link #artifactDataFactory} starts
	 * with an empty map). Keys below the top level are not kept.
	 */
	@JsonIgnore
	@Getter(AccessLevel.NONE)
	@Setter(AccessLevel.NONE)
	private Map<String, Object> unmappedRecordKeys = new LinkedHashMap<>();

	/** Names this class declares and does not store; a legacy record carrying one does not get it back. */
	private static final Set<String> IGNORED_RECORD_KEYS = Set.of("metrics", "resourceGroup", "copyRow",
			"signatureType", "importSummary", "storedTypeName");

	// FIND OUT UNIQUENESS HERE?


	@JsonIgnore
	@Override
	public UUID getResourceGroup() {
		// TODO Auto-generated method stub
		return null;
	}
	
	public static ArtifactData dataFromRecord (Artifact a) {
		if (a.getSchemaVersion() != 0) { // we'll be adding new schema versions later as required, if schema version is not supported, throw exception
			throw new IllegalStateException("Artifact repository schema version is " + a.getSchemaVersion() + ", which is not currently supported");
		}
		Map<String,Object> recordData = a.getRecordData();
		ArtifactData ad = Utils.OM.convertValue(recordData, ArtifactData.class);
		ad.setUuid(a.getUuid());
		ad.setCreatedDate(a.getCreatedDate());
		ad.setUpdatedDate(a.getLastUpdatedDate());
		if (a.getMetrics() != null) {
			ad.setMetrics(Utils.OM.convertValue(a.getMetrics(), DependencyTrackIntegration.class));
		}
		return ad;
	}

	/**
	 * Totals-only counterpart to {@link #dataFromRecord(Artifact)} that builds an
	 * ArtifactData from an {@link ArtifactLite}. The metrics come from the
	 * generated metrics_totals column, so the per-finding detail arrays
	 * (vulnerabilityDetails / violationDetails / weaknessDetails) are never
	 * loaded. Use only where the caller does not need finding-level detail.
	 */
	public static ArtifactData fromLite (ArtifactLite a) {
		if (a.getSchemaVersion() != 0) {
			throw new IllegalStateException("Artifact repository schema version is " + a.getSchemaVersion() + ", which is not currently supported");
		}
		ArtifactData ad = Utils.OM.convertValue(a.getRecordData(), ArtifactData.class);
		ad.setUuid(a.getUuid());
		ad.setCreatedDate(a.getCreatedDate());
		ad.setUpdatedDate(a.getLastUpdatedDate());
		if (a.getMetricsTotals() != null) {
			ad.setMetrics(Utils.OM.convertValue(a.getMetricsTotals(), DependencyTrackIntegration.class));
		}
		return ad;
	}


	public static ArtifactData artifactDataFactory(ArtifactDto artifactDto, UUID artifactUuid) {
		ArtifactData ad = new ArtifactData();
		if (null != artifactUuid) {
			ad.setUuid(artifactUuid);
		} else if (null != artifactDto.getUuid()) {
			ad.setUuid(artifactDto.getUuid());
		} else {
			ad.setUuid(null);
		}
		ad.setType(artifactDto.getType());
		ad.setDisplayIdentifier(artifactDto.getDisplayIdentifier());
		if (null != artifactDto.getDownloadLinks()) ad.setDownloadLinks(new ArrayList<>(artifactDto.getDownloadLinks()));
		if (null != artifactDto.getInventoryTypes()) ad.setInventoryTypes(new ArrayList<>(artifactDto.getInventoryTypes()));
		ad.setBomFormat(artifactDto.getBomFormat());
		ad.setSpecVersion(artifactDto.getSpecVersion());
		ad.setSerializationFormat(artifactDto.getSerializationFormat());
		ad.setDate(artifactDto.getDate());
		ad.setStoredIn(artifactDto.getStoredIn());
		ad.setInternalBom(artifactDto.getInternalBom());
		if (null != artifactDto.getDigestRecords()) ad.setDigestRecords(new LinkedHashSet<>(artifactDto.getDigestRecords()));;
		if (null != artifactDto.getTags()) ad.setTags(new ArrayList<>(artifactDto.getTags()));
		ad.setStatus(artifactDto.getStatus());
		ad.setVersion(artifactDto.getVersion());
		ad.setOrg(artifactDto.getOrg());
		ad.setOciRepositoryName(artifactDto.getOciRepositoryName());
		ad.setRawOciRepositoryName(artifactDto.getRawOciRepositoryName());
		if (null != artifactDto.getDtur()) {
			ad.metrics.dependencyTrackProject = artifactDto.getDtur().projectId();
			ad.metrics.uploadToken = artifactDto.getDtur().token();
			ad.metrics.projectName = artifactDto.getDtur().projectName();
			ad.metrics.projectVersion = artifactDto.getDtur().projectVersion();
			ad.metrics.dependencyTrackFullUri = artifactDto.getDtur().fullProjectUri();
		} else if (null != artifactDto.getRmd()) {
			ad.metrics = DependencyTrackIntegration.fromReleaseMetricsDto(artifactDto.getRmd());
		}
		if (null != artifactDto.getArtifacts()) {
			ad.setArtifacts(artifactDto.getArtifacts());
		}
		ad.setBomCopy(artifactDto.getBomCopy());
		return ad;
	}
	
	/** The type: UNKNOWN when the stored name is not one this build knows, null when none. */
	@JsonIgnore
	public ArtifactType getType() {
		return ArtifactType.fromStoredName(type);
	}

	/**
	 * Sets the type from the enum; null clears it.
	 * @throws IllegalArgumentException for UNKNOWN, which is never stored
	 */
	@JsonIgnore
	public void setType(ArtifactType t) {
		if (ArtifactType.UNKNOWN == t) {
			throw new IllegalArgumentException("Artifact type UNKNOWN is never stored");
		}
		this.type = (null == t) ? null : t.name();
	}

	/** The stored type name, verbatim, also when this build does not know it. */
	@JsonIgnore
	public String getStoredTypeName() {
		return type;
	}

	/**
	 * Copies a stored type name verbatim. Only for copies of a stored value (another artifact's
	 * {@link #getStoredTypeName()}, a snapshot's stored type); a caller's choice goes through
	 * {@link #setType(ArtifactType)}.
	 */
	@JsonIgnore
	public void setStoredTypeName(String storedTypeName) {
		this.type = storedTypeName;
	}

	@JsonAnySetter
	void putUnmappedRecordKey(String key, Object value) {
		if (!IGNORED_RECORD_KEYS.contains(key)) {
			unmappedRecordKeys.put(key, value);
		}
	}

	@JsonAnyGetter
	Map<String, Object> unmappedRecordKeys() {
		return unmappedRecordKeys;
	}

	/** Whether this BOM row is a copy under rule B ({@link #bomCopy}); null reads as false. */
	@JsonIgnore
	public boolean isCopyRow() {
		return Boolean.TRUE.equals(bomCopy);
	}

	@JsonIgnore
	public boolean isSignatureType() {
		ArtifactType t = getType();
		if (t == ArtifactType.SIGNATURE || t == ArtifactType.CERTIFICATE_PGP || t == ArtifactType.CERTIFICATE_X_509 
				|| t == ArtifactType.PUBLIC_KEY || t == ArtifactType.SIGNED_PAYLOAD) return true;
			else return false;
	}
	
	/**
	 * Adds a version snapshot to the history in chronological order
	 * This is the only way to modify version history - maintains immutability from external access
	 */
	public void addVersionSnapshot(ArtifactVersionSnapshot snapshot) {
		if (this.previousVersions == null) {
			this.previousVersions = new ArrayList<>();
		}
		this.previousVersions.add(snapshot);
	}
	
	/**
	 * Transfers version history from another artifact (used during replacement scenarios)
	 * Maintains chronological order by appending existing history first, then the replaced artifact
	 */
	public void transferVersionHistory(ArtifactData replacedArtifact) {
		if (this.previousVersions == null) {
			this.previousVersions = new ArrayList<>();
		}
		
		// First, add all existing version history from the replaced artifact
		if (replacedArtifact.getPreviousVersions() != null) {
			this.previousVersions.addAll(replacedArtifact.getPreviousVersions());
		}
		
		// Then add the replaced artifact itself as a version
		ArtifactVersionSnapshot replacedSnapshot = ArtifactVersionSnapshot.fromArtifactData(replacedArtifact);
		this.previousVersions.add(replacedSnapshot);
	}

	/** The import outcome under its generic name, for the {@code Artifact.importSummary} GraphQL field. Not stored. */
	@JsonIgnore
	public ImportSummary getImportSummary() {
		return vexImportSummary;
	}
}
