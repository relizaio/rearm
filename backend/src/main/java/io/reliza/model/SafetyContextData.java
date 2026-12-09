/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.common.Utils.ArtifactBelongsTo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Fields shared by a staged safety-context proposal and an accepted safety-context record: one
 * safety integrity level that an imported CycloneDX 2.0 asset declares for a component, the
 * scope target it applies to, how the trust gate classified it, and where it came from.
 *
 * <p>Identity (the ACTIVE-record upsert key, see V108): org, scope, scopeUuid, componentPurl,
 * schemeKey, blueprintRefId, assetRefId. The level is a declaration by the issuer;
 * {@link #verificationStatus} says ReARM has not verified it.
 *
 * <p>Package line (SAFE-2, index in V108): the identity without scope target and with the purl
 * cut to its {@link #packageBase}, so every version of one package's asset level compares.
 */
@Data
@EqualsAndHashCode(callSuper = false)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public abstract class SafetyContextData extends RelizaDataParent implements RelizaObject {

	/** How a level text mapped onto its scheme's scale. */
	public enum LevelNote { OK, UNMAPPED, DECOMPOSITION, CUSTOM_SCHEME }

	/**
	 * The level compared with its baseline: the strictest comparison over the sources of
	 * {@link ComparedWith} (SAFE-2), NEW when none exists.
	 */
	public enum LevelChange { NEW, UNCHANGED, UPGRADE, DOWNGRADE, UNCOMPARABLE }

	/**
	 * The comparison source that gave {@link #levelChange}. Declaration order is the tie order
	 * when several sources give the same outcome.
	 */
	public enum ComparedWith {
		/** The most specific ACTIVE level the release shows for this exact purl, at this scope or broader. */
		SHOWN_ON_RELEASE,
		/** The latest ACTIVE level of the package line in the component's family (the whole org at ORG scope). */
		LATEST_FOR_PACKAGE,
		/** The latest ACTIVE level of the package line on the release's own scope chain, at this scope or broader. */
		LATEST_ON_CHAIN,
		/** The level the release shows carried from another version of the package. */
		CARRIED_ON_RELEASE
	}

	/** ReARM does not verify imported declarations in v1; every row says so. */
	public enum VerificationStatus { UNVERIFIED }

	/**
	 * The trust-gate row that decided the outcome; one value per decision row.
	 * NO_FINDING_ANALYSIS_WRITE: the uploading credential lacks Finding Analysis write at the
	 * import's target, so the level staged (SAFE-1 REQ-102). WIDE_SCOPE is historical: rows stored by
	 * earlier builds carry it; it is no longer written. PREVIOUSLY_REJECTED (SAFE-68): a level the
	 * trust rules would accept automatically, staged because a reviewer rejected the same level for its
	 * package version (purl) and scheme, and no reviewer has accepted that level since at a target that
	 * clears the rejection (its own target or the org; for a Release-scope rejection also its branch or
	 * component).
	 */
	public enum GateRule {
		DOWNGRADE, THIRD_PARTY_STAGE, SELF_AUTO, VENDOR_CUSTOM, VENDOR_UNMAPPED,
		VENDOR_DECOMPOSITION, VENDOR_BOTTOM, VENDOR_AUTO, INTRA_ASSET_CONFLICT,
		UNMATCHED, AMBIGUOUS, SBOM_PENDING, UNCOMPARABLE, WIDE_SCOPE, NO_FINDING_ANALYSIS_WRITE,
		PREVIOUSLY_REJECTED
	}

	/**
	 * Facts recorded alongside the gate outcome; not decision rows. INVENTORY_NOT_ANALYSABLE (SAFE-36): the
	 * purl is not in the release's analysed SBOM and a BOM document on the release could not be analysed.
	 */
	public enum Note {
		CROSS_DOC_CONFLICT, USER_MODE_STAGE, OVERRIDE_IGNORED, RECHECKED_AFTER_RECONCILE, NOT_IN_RELEASE_INVENTORY,
		INVENTORY_NOT_ANALYSABLE
	}

	/** How the asset's component purl matched the release inventory. */
	public enum MatchStatus { MATCHED, UNMATCHED, AMBIGUOUS, SBOM_PENDING }

	/** Format of the imported document. */
	public enum DocumentFormat { CDX_2_0 }

	@JsonProperty("uuid") private UUID uuid;
	@JsonProperty("org") private UUID org;

	// Identity
	@JsonProperty("scope") private AnalysisScope scope;
	@JsonProperty("scopeUuid") private UUID scopeUuid;
	@JsonProperty("componentPurl") private String componentPurl;
	@JsonProperty("schemeKey") private String schemeKey;
	@JsonProperty("blueprintRefId") private String blueprintRefId;
	@JsonProperty("assetRefId") private String assetRefId;

	// Level
	@JsonProperty("levelRaw") private String levelRaw;
	@JsonProperty("levelNormalized") private String levelNormalized;
	@JsonProperty("levelRank") private Integer levelRank;
	@JsonProperty("levelNote") private LevelNote levelNote;
	@JsonProperty("levelChange") private LevelChange levelChange;

	// Trust
	@JsonProperty("verificationStatus") private VerificationStatus verificationStatus = VerificationStatus.UNVERIFIED;
	@JsonProperty("issuerClassDerived") private IssuerClass issuerClassDerived;
	@JsonProperty("issuerClassEffective") private IssuerClass issuerClassEffective;
	@JsonProperty("originBinding") private ArtifactBelongsTo originBinding;
	@JsonProperty("issuerOverride") private IssuerClass issuerOverride;
	@JsonProperty("overrideHonoured") private boolean overrideHonoured;
	@JsonProperty("elevatedByOverride") private boolean elevatedByOverride;
	@JsonProperty("overrideActor") private UUID overrideActor;
	@JsonProperty("importMode") private ImportMode importMode;
	@JsonProperty("gateRule") private GateRule gateRule;
	@JsonProperty("notes") private List<Note> notes = new ArrayList<>();
	@JsonProperty("matchStatus") private MatchStatus matchStatus;
	@JsonProperty("statusReason") private String statusReason;
	@JsonProperty("conflictFlag") private boolean conflictFlag;

	// Provenance
	@JsonProperty("sourceArtifact") private UUID sourceArtifact;
	@JsonProperty("releaseUuid") private UUID releaseUuid;
	@JsonProperty("sbomComponentUuid") private UUID sbomComponentUuid;
	@JsonProperty("componentRefId") private String componentRefId;
	@JsonProperty("sourceFormat") private DocumentFormat sourceFormat = DocumentFormat.CDX_2_0;
	@JsonProperty("specCommit") private String specCommit;
	@JsonProperty("docSerialNumber") private String docSerialNumber;
	@JsonProperty("docVersion") private Integer docVersion;
	@JsonProperty("sourceDocumentHash") private String sourceDocumentHash;
	@JsonProperty("sourceAssertionJson") private String sourceAssertionJson;
	@JsonProperty("sourceAssertionHash") private String sourceAssertionHash;
	@JsonProperty("uploadedBy") private UUID uploadedBy;
	/** The component of the release the level was uploaded on: family membership of the package line. */
	@JsonProperty("releaseComponent") private UUID releaseComponent;

	// Baseline (SAFE-2)
	/** The record of the comparison source that gave {@link #levelChange}; null with NEW. */
	@JsonProperty("comparedRecordUuid") private UUID comparedRecordUuid;
	@JsonProperty("comparedWith") private ComparedWith comparedWith;

	/** A level's identity without its scope target. */
	public record LevelKey(String componentPurl, String schemeKey, String blueprintRefId, String assetRefId) {}

	/** A package line: the level key with the purl cut to its package base. */
	public record LineKey(String packageBase, String schemeKey, String blueprintRefId, String assetRefId) {}

	/**
	 * The package base of a stored canonical purl: cut at the first {@code ?} or {@code #}, then at
	 * the first {@code @}. A canonical purl percent-encodes {@code @} in namespace and name, so the
	 * first raw {@code @} is the version separator. Qualifiers and subpath are dropped. The SQL twin
	 * is {@code VariableQueries.SAFETY_CONTEXT_PACKAGE_BASE} (V108's index expression).
	 */
	public static String packageBase(String canonicalPurl) {
		if (canonicalPurl == null) return null;
		String s = canonicalPurl;
		int hash = s.indexOf('#');
		if (hash >= 0) s = s.substring(0, hash);
		int query = s.indexOf('?');
		if (query >= 0) s = s.substring(0, query);
		int at = s.indexOf('@');
		return at >= 0 ? s.substring(0, at) : s;
	}

	/**
	 * The advisory lock key of the package line: org, package base and the scheme match key
	 * ({@link #schemeMatchKey}), so every spelling of one custom scheme name takes one lock (SAFE-68
	 * d10); a predefined scheme's key is its stored key.
	 */
	public static String lineLockKey(SafetyContextData d) {
		return String.join("|", d.getOrg().toString(), packageBase(d.getComponentPurl()), schemeMatchKey(d.getSchemeKey()));
	}

	/** The stored prefix of a custom scheme's key, followed by its name. */
	private static final String CUSTOM_SCHEME_PREFIX = "CUSTOM:";

	/**
	 * A label as the trust rules compare it: whitespace, underscores, dashes, dots and colons
	 * removed, upper-cased in {@link Locale#ROOT}.
	 */
	public static String squashLabel(String s) {
		return s.replaceAll("[\\s_\\-.:]+", "").toUpperCase(Locale.ROOT);
	}

	/**
	 * The scheme as the rejected-level hold (SAFE-68) and the line lock compare it: a custom scheme
	 * ({@code CUSTOM:} and its name) is {@code CUSTOM:} followed by the {@link #squashLabel} of the
	 * name; any other key is returned as stored; null stays null.
	 */
	public static String schemeMatchKey(String schemeKey) {
		if (schemeKey == null) return null;
		if (schemeKey.startsWith(CUSTOM_SCHEME_PREFIX)) {
			return CUSTOM_SCHEME_PREFIX + squashLabel(schemeKey.substring(CUSTOM_SCHEME_PREFIX.length()));
		}
		return schemeKey;
	}

	/** This level's identity without its scope target; null refs read as "". */
	public LevelKey levelKey() {
		return new LevelKey(componentPurl, schemeKey, orEmpty(blueprintRefId), orEmpty(assetRefId));
	}

	/** This level's package line; null refs read as "". */
	public LineKey lineKey() {
		return new LineKey(packageBase(componentPurl), schemeKey, orEmpty(blueprintRefId), orEmpty(assetRefId));
	}

	private static String orEmpty(String s) {
		return s == null ? "" : s;
	}

	@Override
	public UUID getResourceGroup() {
		return null;
	}

	/** Adds {@code note} once. */
	public void addNote(Note note) {
		if (notes == null) notes = new ArrayList<>();
		if (!notes.contains(note)) notes.add(note);
	}

	/** Copies every shared field from {@code other}, except uuid. */
	public void copySharedFrom(SafetyContextData other) {
		this.org = other.org;
		this.scope = other.scope;
		this.scopeUuid = other.scopeUuid;
		this.componentPurl = other.componentPurl;
		this.schemeKey = other.schemeKey;
		this.blueprintRefId = other.blueprintRefId;
		this.assetRefId = other.assetRefId;
		this.levelRaw = other.levelRaw;
		this.levelNormalized = other.levelNormalized;
		this.levelRank = other.levelRank;
		this.levelNote = other.levelNote;
		this.levelChange = other.levelChange;
		this.verificationStatus = other.verificationStatus;
		this.issuerClassDerived = other.issuerClassDerived;
		this.issuerClassEffective = other.issuerClassEffective;
		this.originBinding = other.originBinding;
		this.issuerOverride = other.issuerOverride;
		this.overrideHonoured = other.overrideHonoured;
		this.elevatedByOverride = other.elevatedByOverride;
		this.overrideActor = other.overrideActor;
		this.importMode = other.importMode;
		this.gateRule = other.gateRule;
		this.notes = new ArrayList<>(other.notes == null ? List.of() : other.notes);
		this.matchStatus = other.matchStatus;
		this.statusReason = other.statusReason;
		this.conflictFlag = other.conflictFlag;
		this.sourceArtifact = other.sourceArtifact;
		this.releaseUuid = other.releaseUuid;
		this.sbomComponentUuid = other.sbomComponentUuid;
		this.componentRefId = other.componentRefId;
		this.sourceFormat = other.sourceFormat;
		this.specCommit = other.specCommit;
		this.docSerialNumber = other.docSerialNumber;
		this.docVersion = other.docVersion;
		this.sourceDocumentHash = other.sourceDocumentHash;
		this.sourceAssertionJson = other.sourceAssertionJson;
		this.sourceAssertionHash = other.sourceAssertionHash;
		this.uploadedBy = other.uploadedBy;
		this.releaseComponent = other.releaseComponent;
		this.comparedRecordUuid = other.comparedRecordUuid;
		this.comparedWith = other.comparedWith;
	}
}
