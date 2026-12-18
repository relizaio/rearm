/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import tools.jackson.core.type.TypeReference;

import io.reliza.common.Utils;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

@JsonIgnoreProperties(ignoreUnknown = true)
public class VulnAnalysisData extends RelizaDataParent implements RelizaObject {
	
	/**
	 * Inner class representing a single entry in the analysis history
	 */
	public static class AnalysisHistory {
		@JsonProperty("state")
		private AnalysisState state;
		
		@JsonProperty("justification")
		private AnalysisJustification justification;
		
		@JsonProperty("details")
		private String details;
		
		@JsonProperty("createdDate")
		private ZonedDateTime createdDate;
		
		@JsonProperty("whoUpdated")
		private WhoUpdated whoUpdated;
		
		@JsonProperty("severity")
		private VulnerabilitySeverity severity;
		
		@JsonProperty("responses")
		@JsonSetter(nulls = Nulls.AS_EMPTY)
		private List<AnalysisResponse> responses = new LinkedList<>();
		
		@JsonProperty("recommendation")
		private String recommendation;
		
		@JsonProperty("workaround")
		private String workaround;
		
		@JsonProperty("discoveryMethod")
		private DiscoveryMethod discoveryMethod;
		
		@JsonProperty("riskLevel")
		private RiskLevel riskLevel;
		
		@JsonProperty("controls")
		@JsonSetter(nulls = Nulls.AS_EMPTY)
		private List<RiskControl> controls = new LinkedList<>();
		
		@JsonProperty("residualRiskAcceptability")
		private ResidualRiskAcceptability residualRiskAcceptability;
		
		@JsonProperty("residualRiskRationale")
		private String residualRiskRationale;
		
		@JsonProperty("riskFileReference")
		private String riskFileReference;
		
		/** FDAW-218 3.2: the update plan, the effective (post-merge) value; absent on an entry written before it. */
		@JsonProperty("patchDisposition")
		private PatchDisposition patchDisposition;
		
		/**
		 * FDAW-165 3.1: set only on the entry the confirm act wrote, null on every other entry (an update of the
		 * record is its author's own statement, so {@link VulnAnalysisData#addAnalysisHistoryEntry} never carries it).
		 */
		@JsonProperty("confirmedFrom")
		private ConfirmedFrom confirmedFrom;
		
		/**
		 * FDAW-211 / FDAW-175 3.4: set only on the entry a VEX import wrote (the proposal and its artifact), null on
		 * every other entry; {@link VulnAnalysisData#addAnalysisHistoryEntry} never carries it forward (a later edit is
		 * the person's own statement).
		 */
		@JsonProperty("importedFrom")
		private ImportedFrom importedFrom;

		/**
		 * FDAW-219 3.2: set only on the entry a withdrawal of the residual risk conclusion wrote
		 * ({@link VulnAnalysisData#addConclusionWithdrawalEntry}), null on every other entry and absent on an entry
		 * written before it; {@link VulnAnalysisData#addAnalysisHistoryEntry} never carries it.
		 */
		@JsonProperty("conclusionWithdrawal")
		private ConclusionWithdrawal conclusionWithdrawal;
		
		/**
		 * FDAW-220 3.1: who recorded or confirmed the residual risk conclusion this entry holds; set by the write that
		 * sent a conclusion field, carried otherwise, null without an acceptability and absent on an entry written
		 * before FDAW-220 (derived on read, {@link ConclusionStamps#stampOf}).
		 */
		@JsonProperty("concludedBy")
		private ConcludedBy concludedBy;
		
		/** FDAW-220 3.1: when, as {@link ConclusionStamps#format} of the stamping entry's createdDate; same rules. */
		@JsonProperty("concludedAt")
		private String concludedAt;
		
		/**
		 * FDAW-226 3.1: the awareness date this entry holds, as {@link ConclusionStamps#format}; set by the write that
		 * first made the record EXPLOITABLE (computed) or by a person's change, carried on every later entry, null
		 * before the record was first EXPLOITABLE and absent on an entry written before FDAW-226.
		 */
		@JsonProperty("awarenessAt")
		private String awarenessAt;
		
		/** FDAW-226 3.1: where {@code awarenessAt} came from; same rules. */
		@JsonProperty("awarenessSource")
		private AwarenessSource awarenessSource;
		
		/** FDAW-226 3.1: the reason of a person's change (or of a copied organization-wide value); same rules. */
		@JsonProperty("awarenessReason")
		private String awarenessReason;
		
		/**
		 * FDAW-226 3.1: set only on the entry a person's change of the awareness date wrote
		 * ({@link VulnAnalysisData#addAwarenessEntry}), null on every other entry; never carried.
		 */
		@JsonProperty("awarenessEdit")
		private AwarenessEdit awarenessEdit;
		
		/**
		 * FDAW-227 3.6: the correction/CAPA reference this entry holds; set by a person's change
		 * ({@link VulnAnalysisData#addCorrectionReferenceEntry}), carried on every later entry, null when none is stored
		 * and absent on an entry written before FDAW-227.
		 */
		@JsonProperty("correctionReference")
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private String correctionReference;
		
		/**
		 * FDAW-227 3.6: set only on the entry a person's change of the correction/CAPA reference wrote
		 * ({@link VulnAnalysisData#addCorrectionReferenceEntry}), null on every other entry; never carried.
		 */
		@JsonProperty("correctionReferenceEdit")
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private CorrectionReferenceEdit correctionReferenceEdit;
		
		public AnalysisHistory() {}
		
		public AnalysisHistory(AnalysisState state, AnalysisJustification justification, String details, VulnerabilitySeverity severity, WhoUpdated wu) {
			this(state, justification, details, severity, null, null, null, wu);
		}
		
		public AnalysisHistory(AnalysisState state, AnalysisJustification justification, String details,
				VulnerabilitySeverity severity, List<AnalysisResponse> responses, String recommendation,
				String workaround, WhoUpdated wu) {
			this.state = state;
			this.justification = justification;
			this.details = details;
			this.severity = severity;
			this.responses = responses != null ? new LinkedList<>(responses) : new LinkedList<>();
			this.recommendation = recommendation;
			this.workaround = workaround;
			// FDAW-220: microseconds, the precision that survives record_data (Utils.OM writes decimal epoch seconds,
			// hypersistence's Jackson 2 reads them back as a Double); the conclusion stamp is this date formatted, so
			// the two must stay equal. A writer that builds an entry without this constructor must truncate too.
			this.createdDate = ZonedDateTime.now().truncatedTo(ChronoUnit.MICROS);
			this.whoUpdated = wu;
		}
		
		public AnalysisState getState() {
			return state;
		}
		
		public void setState(AnalysisState state) {
			this.state = state;
		}
		
		public AnalysisJustification getJustification() {
			return justification;
		}
		
		public void setJustification(AnalysisJustification justification) {
			this.justification = justification;
		}
		
		public String getDetails() {
			return details;
		}
		
		public void setDetails(String details) {
			this.details = details;
		}
		
		public ZonedDateTime getCreatedDate() {
			return createdDate;
		}
		
		public void setCreatedDate(ZonedDateTime createdDate) {
			this.createdDate = createdDate;
		}
		
		public WhoUpdated getWhoUpdated() {
			return whoUpdated;
		}
		
		public void setWhoUpdated(WhoUpdated whoUpdated) {
			this.whoUpdated = whoUpdated;
		}
		
		public VulnerabilitySeverity getSeverity() {
			return severity;
		}
		
		public void setSeverity(VulnerabilitySeverity severity) {
			this.severity = severity;
		}
		
		public List<AnalysisResponse> getResponses() {
			return responses != null ? new LinkedList<>(responses) : new LinkedList<>();
		}
		
		public void setResponses(List<AnalysisResponse> responses) {
			this.responses = responses != null ? new LinkedList<>(responses) : new LinkedList<>();
		}
		
		public String getRecommendation() {
			return recommendation;
		}
		
		public void setRecommendation(String recommendation) {
			this.recommendation = recommendation;
		}
		
		public String getWorkaround() {
			return workaround;
		}
		
		public void setWorkaround(String workaround) {
			this.workaround = workaround;
		}
		
		public DiscoveryMethod getDiscoveryMethod() {
			return discoveryMethod;
		}
		
		public void setDiscoveryMethod(DiscoveryMethod discoveryMethod) {
			this.discoveryMethod = discoveryMethod;
		}
		
		public RiskLevel getRiskLevel() {
			return riskLevel;
		}
		
		public void setRiskLevel(RiskLevel riskLevel) {
			this.riskLevel = riskLevel;
		}
		
		public List<RiskControl> getControls() {
			return controls != null ? new LinkedList<>(controls) : new LinkedList<>();
		}
		
		public void setControls(List<RiskControl> controls) {
			this.controls = controls != null ? new LinkedList<>(controls) : new LinkedList<>();
		}
		
		public ResidualRiskAcceptability getResidualRiskAcceptability() {
			return residualRiskAcceptability;
		}
		
		public void setResidualRiskAcceptability(ResidualRiskAcceptability residualRiskAcceptability) {
			this.residualRiskAcceptability = residualRiskAcceptability;
		}
		
		public String getResidualRiskRationale() {
			return residualRiskRationale;
		}
		
		public void setResidualRiskRationale(String residualRiskRationale) {
			this.residualRiskRationale = residualRiskRationale;
		}
		
		public String getRiskFileReference() {
			return riskFileReference;
		}
		
		public void setRiskFileReference(String riskFileReference) {
			this.riskFileReference = riskFileReference;
		}
		
		public PatchDisposition getPatchDisposition() {
			return patchDisposition;
		}
		
		public void setPatchDisposition(PatchDisposition patchDisposition) {
			this.patchDisposition = patchDisposition;
		}
		
		public ConfirmedFrom getConfirmedFrom() {
			return confirmedFrom;
		}
		
		public void setConfirmedFrom(ConfirmedFrom confirmedFrom) {
			this.confirmedFrom = confirmedFrom;
		}
		
		public ImportedFrom getImportedFrom() {
			return importedFrom;
		}
		
		public void setImportedFrom(ImportedFrom importedFrom) {
			this.importedFrom = importedFrom;
		}
		
		public ConclusionWithdrawal getConclusionWithdrawal() {
			return conclusionWithdrawal;
		}
		
		public void setConclusionWithdrawal(ConclusionWithdrawal conclusionWithdrawal) {
			this.conclusionWithdrawal = conclusionWithdrawal;
		}
		
		public ConcludedBy getConcludedBy() {
			return concludedBy;
		}
		
		public void setConcludedBy(ConcludedBy concludedBy) {
			this.concludedBy = concludedBy;
		}
		
		public String getConcludedAt() {
			return concludedAt;
		}
		
		public void setConcludedAt(String concludedAt) {
			this.concludedAt = concludedAt;
		}
		
		public String getAwarenessAt() {
			return awarenessAt;
		}
		
		public void setAwarenessAt(String awarenessAt) {
			this.awarenessAt = awarenessAt;
		}
		
		public AwarenessSource getAwarenessSource() {
			return awarenessSource;
		}
		
		public void setAwarenessSource(AwarenessSource awarenessSource) {
			this.awarenessSource = awarenessSource;
		}
		
		public String getAwarenessReason() {
			return awarenessReason;
		}
		
		public void setAwarenessReason(String awarenessReason) {
			this.awarenessReason = awarenessReason;
		}
		
		public AwarenessEdit getAwarenessEdit() {
			return awarenessEdit;
		}
		
		public void setAwarenessEdit(AwarenessEdit awarenessEdit) {
			this.awarenessEdit = awarenessEdit;
		}
		
		public String getCorrectionReference() {
			return correctionReference;
		}
		
		public void setCorrectionReference(String correctionReference) {
			this.correctionReference = correctionReference;
		}
		
		public CorrectionReferenceEdit getCorrectionReferenceEdit() {
			return correctionReferenceEdit;
		}
		
		public void setCorrectionReferenceEdit(CorrectionReferenceEdit correctionReferenceEdit) {
			this.correctionReferenceEdit = correctionReferenceEdit;
		}
		
		/** FDAW-226: this entry's awareness keys set to {@code from}'s (the mirror's carry). */
		private void carryAwareness(VulnAnalysisData from) {
			this.awarenessAt = from.awarenessAt;
			this.awarenessSource = from.awarenessSource;
			this.awarenessReason = from.awarenessReason;
		}
	}
	
	private UUID uuid;
	
	@JsonProperty("org")
	private UUID org;
	
	@JsonProperty("location")
	private String location;
	
	@JsonProperty("rawLocation")
	private String rawLocation;
	
	@JsonProperty("locationType")
	private LocationType locationType;
	
	@JsonProperty("findingId")
	private String findingId;
	
	@JsonProperty("findingAliases")
	private List<String> findingAliases = new LinkedList<>();
	
	@JsonProperty("findingType")
	private FindingType findingType;
	
	@JsonProperty("scope")
	private AnalysisScope scope;
	
	@JsonProperty("scopeUuid")
	private UUID scopeUuid;
	
	@JsonProperty("release")
	private UUID release;
	
	@JsonProperty("branch")
	private UUID branch;
	
	@JsonProperty("component")
	private UUID component;
	
	@JsonProperty("analysisState")
	private AnalysisState analysisState;
	
	@JsonProperty("analysisJustification")
	private AnalysisJustification analysisJustification;
	
	@JsonProperty("analysisHistory")
	private List<AnalysisHistory> analysisHistory = new LinkedList<>();
	
	@JsonProperty("severity")
	private VulnerabilitySeverity severity;
	
	@JsonProperty("responses")
	@JsonSetter(nulls = Nulls.AS_EMPTY)
	private List<AnalysisResponse> responses = new LinkedList<>();
	
	@JsonProperty("recommendation")
	private String recommendation;
	
	@JsonProperty("workaround")
	private String workaround;
	
	@JsonProperty("discoveryMethod")
	private DiscoveryMethod discoveryMethod;
	
	@JsonProperty("riskLevel")
	private RiskLevel riskLevel;
	
	@JsonProperty("controls")
	@JsonSetter(nulls = Nulls.AS_EMPTY)
	private List<RiskControl> controls = new LinkedList<>();
	
	@JsonProperty("residualRiskAcceptability")
	private ResidualRiskAcceptability residualRiskAcceptability;
	
	@JsonProperty("residualRiskRationale")
	private String residualRiskRationale;
	
	@JsonProperty("riskFileReference")
	private String riskFileReference;
	
	/**
	 * FDAW-218 3.2: the stored update plan, null on a record written before it or without one. A Not acceptable
	 * conclusion reads Out-of-cycle whatever is stored ({@link PatchDisposition#effective}).
	 */
	@JsonProperty("patchDisposition")
	private PatchDisposition patchDisposition;
	
	/** FDAW-220 3.1: the mirror of the newest entry's {@code concludedBy}; null on a record written before. */
	@JsonProperty("concludedBy")
	private ConcludedBy concludedBy;
	
	/** FDAW-220 3.1: the mirror of the newest entry's {@code concludedAt}; null on a record written before. */
	@JsonProperty("concludedAt")
	private String concludedAt;
	
	/** FDAW-226 3.1: the mirror of the newest entry's {@code awarenessAt}; null before the first EXPLOITABLE write. */
	@JsonProperty("awarenessAt")
	private String awarenessAt;
	
	/** FDAW-226 3.1: the mirror of the newest entry's {@code awarenessSource}. */
	@JsonProperty("awarenessSource")
	private AwarenessSource awarenessSource;
	
	/** FDAW-226 3.1: the mirror of the newest entry's {@code awarenessReason}. */
	@JsonProperty("awarenessReason")
	private String awarenessReason;
	
	/**
	 * FDAW-227 3.6: the mirror of the newest entry's {@code correctionReference}; null when none is stored (and on a
	 * record written before FDAW-227).
	 */
	@JsonProperty("correctionReference")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String correctionReference;
	
	private VulnAnalysisData() {}
	
	public UUID getUuid() {
		return uuid;
	}
	
	private void setUuid(UUID uuid) {
		this.uuid = uuid;
	}
	
	public UUID getOrg() {
		return org;
	}
	
	private void setOrg(UUID org) {
		this.org = org;
	}
	
	public String getLocation() {
		return location;
	}
	
	public void setLocation(String location) {
		this.location = location;
	}
	
	public String getRawLocation() {
		return rawLocation;
	}
	
	public void setRawLocation(String rawLocation) {
		this.rawLocation = rawLocation;
	}
	
	public LocationType getLocationType() {
		return locationType;
	}
	
	public void setLocationType(LocationType locationType) {
		this.locationType = locationType;
	}
	
	public String getFindingId() {
		return findingId;
	}
	
	public void setFindingId(String findingId) {
		this.findingId = findingId;
	}
	
	public List<String> getFindingAliases() {
		return new LinkedList<>(findingAliases);
	}
	
	public void setFindingAliases(List<String> findingAliases) {
		this.findingAliases = new LinkedList<>(findingAliases);
	}
	
	public void addFindingAlias(String alias) {
		if (!this.findingAliases.contains(alias)) {
			this.findingAliases.add(alias);
		}
	}
	
	public FindingType getFindingType() {
		return findingType;
	}
	
	public void setFindingType(FindingType findingType) {
		this.findingType = findingType;
	}
	
	public AnalysisScope getScope() {
		return scope;
	}
	
	public void setScope(AnalysisScope scope) {
		this.scope = scope;
	}
	
	public UUID getScopeUuid() {
		return scopeUuid;
	}
	
	public void setScopeUuid(UUID scopeUuid) {
		this.scopeUuid = scopeUuid;
	}
	
	public UUID getRelease() {
		return release;
	}
	
	public void setRelease(UUID release) {
		this.release = release;
	}
	
	public UUID getBranch() {
		return branch;
	}
	
	public void setBranch(UUID branch) {
		this.branch = branch;
	}
	
	public UUID getComponent() {
		return component;
	}
	
	public void setComponent(UUID component) {
		this.component = component;
	}
	
	public AnalysisState getAnalysisState() {
		return analysisState;
	}
	
	public void setAnalysisState(AnalysisState analysisState) {
		this.analysisState = analysisState;
	}
	
	public AnalysisJustification getAnalysisJustification() {
		return analysisJustification;
	}
	
	public void setAnalysisJustification(AnalysisJustification analysisJustification) {
		this.analysisJustification = analysisJustification;
	}
	
	public List<AnalysisHistory> getAnalysisHistory() {
		return new LinkedList<>(analysisHistory);
	}
	
	public void setAnalysisHistory(List<AnalysisHistory> analysisHistory) {
		this.analysisHistory = new LinkedList<>(analysisHistory);
	}
	
	public VulnerabilitySeverity getSeverity() {
		return severity;
	}
	
	public void setSeverity(VulnerabilitySeverity severity) {
		this.severity = severity;
	}
	
	public List<AnalysisResponse> getResponses() {
		return responses != null ? new LinkedList<>(responses) : new LinkedList<>();
	}
	
	public void setResponses(List<AnalysisResponse> responses) {
		this.responses = responses != null ? new LinkedList<>(responses) : new LinkedList<>();
	}
	
	public String getRecommendation() {
		return recommendation;
	}
	
	public void setRecommendation(String recommendation) {
		this.recommendation = recommendation;
	}
	
	public String getWorkaround() {
		return workaround;
	}
	
	public void setWorkaround(String workaround) {
		this.workaround = workaround;
	}
	
	public DiscoveryMethod getDiscoveryMethod() {
		return discoveryMethod;
	}
	
	public void setDiscoveryMethod(DiscoveryMethod discoveryMethod) {
		this.discoveryMethod = discoveryMethod;
	}
	
	public RiskLevel getRiskLevel() {
		return riskLevel;
	}
	
	public void setRiskLevel(RiskLevel riskLevel) {
		this.riskLevel = riskLevel;
	}
	
	public List<RiskControl> getControls() {
		return controls != null ? new LinkedList<>(controls) : new LinkedList<>();
	}
	
	public void setControls(List<RiskControl> controls) {
		this.controls = controls != null ? new LinkedList<>(controls) : new LinkedList<>();
	}
	
	public ResidualRiskAcceptability getResidualRiskAcceptability() {
		return residualRiskAcceptability;
	}
	
	public void setResidualRiskAcceptability(ResidualRiskAcceptability residualRiskAcceptability) {
		this.residualRiskAcceptability = residualRiskAcceptability;
	}
	
	public String getResidualRiskRationale() {
		return residualRiskRationale;
	}
	
	public void setResidualRiskRationale(String residualRiskRationale) {
		this.residualRiskRationale = residualRiskRationale;
	}
	
	public String getRiskFileReference() {
		return riskFileReference;
	}
	
	public void setRiskFileReference(String riskFileReference) {
		this.riskFileReference = riskFileReference;
	}
	
	public PatchDisposition getPatchDisposition() {
		return patchDisposition;
	}
	
	public void setPatchDisposition(PatchDisposition patchDisposition) {
		this.patchDisposition = patchDisposition;
	}
	
	public ConcludedBy getConcludedBy() {
		return concludedBy;
	}
	
	public void setConcludedBy(ConcludedBy concludedBy) {
		this.concludedBy = concludedBy;
	}
	
	public String getConcludedAt() {
		return concludedAt;
	}
	
	public void setConcludedAt(String concludedAt) {
		this.concludedAt = concludedAt;
	}
	
	public String getAwarenessAt() {
		return awarenessAt;
	}
	
	public AwarenessSource getAwarenessSource() {
		return awarenessSource;
	}
	
	public String getAwarenessReason() {
		return awarenessReason;
	}
	
	/** FDAW-227 3.6: the stored correction/CAPA reference; null when none. */
	public String getCorrectionReference() {
		return correctionReference;
	}
	
	/**
	 * FDAW-226 3.1: sets the record's awareness value and the newest entry's to {@code v}, and the newest entry's
	 * {@code awarenessEdit} to {@code edit} (null for a computed default). Called only by
	 * {@code VulnAnalysisService} (the computed default of the first EXPLOITABLE write) and by
	 * {@link #addAwarenessEntry}.
	 *
	 * @throws IllegalStateException when the history is empty
	 */
	public void recordAwareness(Awareness.Value v, AwarenessEdit edit) {
		if (null == this.analysisHistory || this.analysisHistory.isEmpty()) {
			throw new IllegalStateException("VulnAnalysis has no history entry: " + this.uuid);
		}
		this.awarenessAt = null == v ? null : v.at();
		this.awarenessSource = null == v ? null : v.source();
		this.awarenessReason = null == v ? null : v.reason();
		AnalysisHistory last = this.analysisHistory.get(this.analysisHistory.size() - 1);
		last.carryAwareness(this);
		last.setAwarenessEdit(edit);
	}
	
	/**
	 * FDAW-226: an entry that changes only the awareness date; it restates the newest assessment, which documents read
	 * through {@link Awareness#assessingEntryOf}. The entry copies the newest entry's state, justification, details,
	 * severity, responses, recommendation and workaround as stored, takes the record's seven typed fields and carries
	 * the FDAW-220 stamp ({@code concludedBy}, {@code concludedAt}: an awareness change does not move them); its
	 * {@code confirmedFrom}, {@code importedFrom} and {@code conclusionWithdrawal} are null. Then
	 * {@link #recordAwareness}{@code (v, edit)}. The record's state and other fields are not written. Called only by
	 * {@code VulnAnalysisService.editAwareness}.
	 *
	 * @throws IllegalStateException when the history is empty
	 */
	public void addAwarenessEntry(Awareness.Value v, AwarenessEdit edit, WhoUpdated wu) {
		if (null == this.analysisHistory || this.analysisHistory.isEmpty()) {
			throw new IllegalStateException("VulnAnalysis has no history entry: " + this.uuid);
		}
		AnalysisHistory last = this.analysisHistory.get(this.analysisHistory.size() - 1);
		AnalysisHistory entry = new AnalysisHistory(last.getState(), last.getJustification(), last.getDetails(),
				last.getSeverity(), last.getResponses(), last.getRecommendation(), last.getWorkaround(), wu);
		entry.setDiscoveryMethod(this.discoveryMethod);
		entry.setRiskLevel(this.riskLevel);
		entry.setControls(this.controls);
		entry.setResidualRiskAcceptability(this.residualRiskAcceptability);
		entry.setResidualRiskRationale(this.residualRiskRationale);
		entry.setRiskFileReference(this.riskFileReference);
		entry.setPatchDisposition(this.patchDisposition);
		entry.setConcludedBy(this.concludedBy);
		entry.setConcludedAt(this.concludedAt);
		// FDAW-227 3.6: the correction/CAPA reference is carried
		entry.setCorrectionReference(this.correctionReference);
		this.analysisHistory.add(entry);
		recordAwareness(v, edit);
	}
	
	/**
	 * FDAW-227 3.6: an entry that changes only the correction/CAPA reference; it restates the newest assessment, which
	 * documents read through {@link Awareness#assessingEntryOf}. Built as {@link #addAwarenessEntry} builds one: the
	 * newest entry's state, justification, details, severity, responses, recommendation and workaround as stored, the
	 * record's seven typed fields, the FDAW-220 stamp and the FDAW-226 awareness values carried (not re-stamped); its
	 * {@code confirmedFrom}, {@code importedFrom}, {@code conclusionWithdrawal} and {@code awarenessEdit} are null.
	 * Sets the entry's and the record's {@code correctionReference} to {@code reference} (null clears) and the entry's
	 * {@code correctionReferenceEdit} to {@code edit}. The record's state and other fields are not written. Called
	 * only by {@code VulnAnalysisService.editCorrectionReference}, which validates the value.
	 *
	 * @throws IllegalStateException when the history is empty
	 */
	public void addCorrectionReferenceEntry(String reference, CorrectionReferenceEdit edit, WhoUpdated wu) {
		if (null == this.analysisHistory || this.analysisHistory.isEmpty()) {
			throw new IllegalStateException("VulnAnalysis has no history entry: " + this.uuid);
		}
		AnalysisHistory last = this.analysisHistory.get(this.analysisHistory.size() - 1);
		AnalysisHistory entry = new AnalysisHistory(last.getState(), last.getJustification(), last.getDetails(),
				last.getSeverity(), last.getResponses(), last.getRecommendation(), last.getWorkaround(), wu);
		entry.setDiscoveryMethod(this.discoveryMethod);
		entry.setRiskLevel(this.riskLevel);
		entry.setControls(this.controls);
		entry.setResidualRiskAcceptability(this.residualRiskAcceptability);
		entry.setResidualRiskRationale(this.residualRiskRationale);
		entry.setRiskFileReference(this.riskFileReference);
		entry.setPatchDisposition(this.patchDisposition);
		entry.setConcludedBy(this.concludedBy);
		entry.setConcludedAt(this.concludedAt);
		entry.carryAwareness(this);
		this.correctionReference = reference;
		entry.setCorrectionReference(reference);
		entry.setCorrectionReferenceEdit(edit);
		this.analysisHistory.add(entry);
	}
	
	/**
	 * Adds a new entry to the analysis history and updates current state.
	 * Kept for backwards compatibility; delegates to the full-parameter overload.
	 */
	public void addAnalysisHistoryEntry(AnalysisState state, AnalysisJustification justification, String details, VulnerabilitySeverity severity, WhoUpdated wu) {
		addAnalysisHistoryEntry(state, justification, details, severity, null, null, null, wu);
	}
	
	/**
	 * Adds a new entry to the analysis history and updates current state, including
	 * CISA-VEX action-statement fields (responses, recommendation, workaround).
	 */
	public void addAnalysisHistoryEntry(AnalysisState state, AnalysisJustification justification, String details,
			VulnerabilitySeverity severity, List<AnalysisResponse> responses, String recommendation,
			String workaround, WhoUpdated wu) {
		addAnalysisHistoryEntry(state, justification, details, severity, responses, recommendation, workaround,
				AssessmentFields.NONE, wu);
	}
	
	/**
	 * Adds a new entry to the analysis history and updates current state, including the typed assessment
	 * fields (FDAW-17 / FDAW-73 3.2, FDAW-162 3.1). For each typed field a non-null component replaces the
	 * top-level value (a blank residual risk rationale or risk file reference clears it; a null acceptability or
	 * update plan keeps it: they cannot be cleared here; {@code VulnAnalysisService.clearConclusion} withdraws them,
	 * FDAW-219, and this method never sets {@code conclusionWithdrawal}); the entry then stores
	 * the effective (post-merge) value of all seven, so a state-only update from an
	 * older client does not make the assessment vanish from the next document. The six other fields keep
	 * their semantics: the entry stores what was sent. The update plan's Out-of-cycle rule (FDAW-218 3.3,
	 * {@link AssessmentFields#withUpdatePlanRule}) is applied first, against the stored acceptability, so a Not
	 * acceptable conclusion is never stored with another plan; a refusal throws before anything changes.
	 *
	 * @throws IllegalArgumentException with {@link AssessmentFields#UPDATE_PLAN_OUT_OF_CYCLE}
	 */
	public void addAnalysisHistoryEntry(AnalysisState state, AnalysisJustification justification, String details,
			VulnerabilitySeverity severity, List<AnalysisResponse> responses, String recommendation,
			String workaround, AssessmentFields assessment, WhoUpdated wu) {
		addAnalysisHistoryEntry(state, justification, details, severity, responses, recommendation, workaround,
				assessment, ConclusionStamps.personOf(wu), wu);
	}
	
	/**
	 * {@link #addAnalysisHistoryEntry(AnalysisState, AnalysisJustification, String, VulnerabilitySeverity, List,
	 * String, String, AssessmentFields, WhoUpdated)} with the concluder of the write (FDAW-220 3.1). FDAW-220: a write
	 * that sends a conclusion field stamps concludedBy and concludedAt with the concluder and the entry's createdDate;
	 * otherwise they are carried; with no acceptability they are null. A null {@code concluder} with a sent conclusion
	 * falls back to {@link ConclusionStamps#personOf} of {@code wu}.
	 *
	 * @throws IllegalArgumentException with {@link AssessmentFields#UPDATE_PLAN_OUT_OF_CYCLE}
	 */
	public void addAnalysisHistoryEntry(AnalysisState state, AnalysisJustification justification, String details,
			VulnerabilitySeverity severity, List<AnalysisResponse> responses, String recommendation,
			String workaround, AssessmentFields assessment, ConcludedBy concluder, WhoUpdated wu) {
		boolean sendsConclusion = assessment.sendsConclusion();
		assessment = assessment.withUpdatePlanRule(this.residualRiskAcceptability);
		if (null != assessment.discoveryMethod()) {
			this.discoveryMethod = assessment.discoveryMethod();
		}
		if (null != assessment.riskLevel()) {
			this.riskLevel = assessment.riskLevel();
		}
		if (null != assessment.controls()) {
			this.controls = new LinkedList<>(assessment.controls());
		}
		if (null != assessment.residualRiskAcceptability()) {
			this.residualRiskAcceptability = assessment.residualRiskAcceptability();
		}
		if (null != assessment.residualRiskRationale()) {
			this.residualRiskRationale = assessment.residualRiskRationale().isBlank() ? null
					: assessment.residualRiskRationale();
		}
		if (null != assessment.riskFileReference()) {
			this.riskFileReference = assessment.riskFileReference().isBlank() ? null
					: assessment.riskFileReference();
		}
		if (null != assessment.patchDisposition()) {
			this.patchDisposition = assessment.patchDisposition();
		}
		AnalysisHistory entry = new AnalysisHistory(state, justification, details, severity, responses, recommendation, workaround, wu);
		entry.setDiscoveryMethod(this.discoveryMethod);
		entry.setRiskLevel(this.riskLevel);
		entry.setControls(this.controls);
		entry.setResidualRiskAcceptability(this.residualRiskAcceptability);
		entry.setResidualRiskRationale(this.residualRiskRationale);
		entry.setRiskFileReference(this.riskFileReference);
		entry.setPatchDisposition(this.patchDisposition);
		// FDAW-220 3.1: the stamp, after the merge and once the entry (and so its createdDate) exists
		if (null == this.residualRiskAcceptability) {
			this.concludedBy = null;
			this.concludedAt = null;
		} else if (sendsConclusion) {
			this.concludedBy = null != concluder ? concluder : ConclusionStamps.personOf(wu);
			this.concludedAt = ConclusionStamps.format(entry.getCreatedDate());
		}
		entry.setConcludedBy(this.concludedBy);
		entry.setConcludedAt(this.concludedAt);
		// FDAW-226 3.1: the awareness value is carried; only recordAwareness sets it
		entry.carryAwareness(this);
		// FDAW-227 3.6: the correction/CAPA reference is carried; only addCorrectionReferenceEntry sets it
		entry.setCorrectionReference(this.correctionReference);
		this.analysisHistory.add(entry);
		// Top-level mirror reflects the "current" analysis. We only overwrite a field when the caller
		// explicitly provided a value, so partial updates (including the 5-arg legacy overload that
		// passes null for the CISA fields) don't silently wipe previously-stored data.
		if (state != null) {
			this.analysisState = state;
		}
		if (justification != null) {
			this.analysisJustification = justification;
		}
		if (severity != null) {
			this.severity = severity;
		}
		if (responses != null) {
			this.responses = new LinkedList<>(responses);
		}
		if (recommendation != null) {
			this.recommendation = recommendation;
		}
		if (workaround != null) {
			this.workaround = workaround;
		}
	}
	
	/**
	 * Withdraws the residual risk conclusion (FDAW-219 3.2): clears the record's acceptability, rationale, risk file
	 * reference and update plan, and appends one history entry that records the withdrawal. The entry copies the
	 * newest entry's state, justification, details, severity, responses, recommendation and workaround as stored, so
	 * every document and {@code gapsOf} see the same VEX statement as before; it takes the record's discovery method,
	 * risk level and controls, which are kept; its conclusion fields and {@code confirmedFrom} are null. The record's
	 * state, justification, severity, responses, recommendation and workaround are not written, and earlier entries
	 * are not touched. Called only by {@code VulnAnalysisService.clearConclusion}, which validates the reason and
	 * refuses a record with nothing to withdraw.
	 *
	 * @throws IllegalStateException when the history is empty (every record has its create entry)
	 */
	public void addConclusionWithdrawalEntry(ConclusionWithdrawal withdrawal, WhoUpdated wu) {
		if (null == this.analysisHistory || this.analysisHistory.isEmpty()) {
			throw new IllegalStateException("VulnAnalysis has no history entry: " + this.uuid);
		}
		AnalysisHistory last = this.analysisHistory.get(this.analysisHistory.size() - 1);
		this.residualRiskAcceptability = null;
		this.residualRiskRationale = null;
		this.riskFileReference = null;
		this.patchDisposition = null;
		// FDAW-220 3.1: no conclusion, no concluder; the new entry's stamp is null too
		this.concludedBy = null;
		this.concludedAt = null;
		AnalysisHistory entry = new AnalysisHistory(last.getState(), last.getJustification(), last.getDetails(),
				last.getSeverity(), last.getResponses(), last.getRecommendation(), last.getWorkaround(), wu);
		entry.setDiscoveryMethod(this.discoveryMethod);
		entry.setRiskLevel(this.riskLevel);
		entry.setControls(this.controls);
		entry.setConclusionWithdrawal(withdrawal);
		// FDAW-226 3.1: a withdrawal keeps the awareness value; FDAW-227 3.6: and the correction/CAPA reference
		entry.carryAwareness(this);
		entry.setCorrectionReference(this.correctionReference);
		this.analysisHistory.add(entry);
	}
	
	/**
	 * Whether the record holds a residual risk conclusion to withdraw (FDAW-219 3.3 step 3): an acceptability, a
	 * rationale, a risk file reference or an update plan.
	 */
	public boolean holdsResidualRiskConclusion() {
		return null != this.residualRiskAcceptability
				|| (null != this.residualRiskRationale && !this.residualRiskRationale.isBlank())
				|| (null != this.riskFileReference && !this.riskFileReference.isBlank())
				|| null != this.patchDisposition;
	}
	
	/**
	 * Factory method to create a new VulnAnalysisData instance (backwards-compatible overload).
	 */
	public static VulnAnalysisData createVulnAnalysisData(
			UUID org,
			String location,
			String rawLocation,
			LocationType locationType,
			String findingId,
			List<String> findingAliases,
			FindingType findingType,
			AnalysisScope scope,
			UUID scopeUuid,
			UUID release,
			UUID branch,
			UUID component,
			AnalysisState initialState,
			AnalysisJustification initialJustification,
			String initialDetails,
			WhoUpdated wu) {
		return createVulnAnalysisData(org, location, rawLocation, locationType, findingId, findingAliases,
				findingType, scope, scopeUuid, release, branch, component, initialState, initialJustification,
				initialDetails, null, null, null, wu);
	}
	
	/**
	 * Factory method to create a new VulnAnalysisData instance with CISA-VEX fields.
	 */
	public static VulnAnalysisData createVulnAnalysisData(
			UUID org,
			String location,
			String rawLocation,
			LocationType locationType,
			String findingId,
			List<String> findingAliases,
			FindingType findingType,
			AnalysisScope scope,
			UUID scopeUuid,
			UUID release,
			UUID branch,
			UUID component,
			AnalysisState initialState,
			AnalysisJustification initialJustification,
			String initialDetails,
			List<AnalysisResponse> initialResponses,
			String initialRecommendation,
			String initialWorkaround,
			WhoUpdated wu) {
		return createVulnAnalysisData(org, location, rawLocation, locationType, findingId, findingAliases,
				findingType, scope, scopeUuid, release, branch, component, initialState, initialJustification,
				initialDetails, initialResponses, initialRecommendation, initialWorkaround, AssessmentFields.NONE, wu);
	}
	
	/**
	 * Factory method to create a new VulnAnalysisData instance with CISA-VEX fields and the typed assessment
	 * fields (FDAW-17 / FDAW-73 3.2).
	 */
	public static VulnAnalysisData createVulnAnalysisData(
			UUID org,
			String location,
			String rawLocation,
			LocationType locationType,
			String findingId,
			List<String> findingAliases,
			FindingType findingType,
			AnalysisScope scope,
			UUID scopeUuid,
			UUID release,
			UUID branch,
			UUID component,
			AnalysisState initialState,
			AnalysisJustification initialJustification,
			String initialDetails,
			List<AnalysisResponse> initialResponses,
			String initialRecommendation,
			String initialWorkaround,
			AssessmentFields initialAssessment,
			WhoUpdated wu) {
		return createVulnAnalysisData(org, location, rawLocation, locationType, findingId, findingAliases,
				findingType, scope, scopeUuid, release, branch, component, initialState, initialJustification,
				initialDetails, initialResponses, initialRecommendation, initialWorkaround, initialAssessment,
				ConclusionStamps.personOf(wu), wu);
	}
	
	/**
	 * Factory method with the typed assessment fields and the concluder of the create (FDAW-220 3.1): a create that
	 * sends a conclusion stamps its first entry.
	 */
	public static VulnAnalysisData createVulnAnalysisData(
			UUID org,
			String location,
			String rawLocation,
			LocationType locationType,
			String findingId,
			List<String> findingAliases,
			FindingType findingType,
			AnalysisScope scope,
			UUID scopeUuid,
			UUID release,
			UUID branch,
			UUID component,
			AnalysisState initialState,
			AnalysisJustification initialJustification,
			String initialDetails,
			List<AnalysisResponse> initialResponses,
			String initialRecommendation,
			String initialWorkaround,
			AssessmentFields initialAssessment,
			ConcludedBy concluder,
			WhoUpdated wu) {
		
		VulnAnalysisData vad = new VulnAnalysisData();
		vad.setUuid(UUID.randomUUID());
		vad.setOrg(org);
		vad.setLocation(location);
		vad.setRawLocation(rawLocation);
		vad.setLocationType(locationType);
		vad.setFindingId(findingId);
		vad.setFindingAliases(findingAliases != null ? findingAliases : new LinkedList<>());
		vad.setFindingType(findingType);
		vad.setScope(scope);
		vad.setScopeUuid(scopeUuid);
		vad.setRelease(release);
		vad.setBranch(branch);
		vad.setComponent(component);
		vad.addAnalysisHistoryEntry(initialState, initialJustification, initialDetails, null,
				initialResponses, initialRecommendation, initialWorkaround, initialAssessment, concluder, wu);
		
		return vad;
	}
	
	/**
	 * Converts VulnAnalysis entity to VulnAnalysisData
	 */
	public static VulnAnalysisData dataFromRecord(VulnAnalysis va) {
		VulnAnalysisData vad = Utils.OM.convertValue(va.getRecordData(), new TypeReference<VulnAnalysisData>() {});
		vad.setUuid(va.getUuid());
		return vad;
	}
	
	/**
	 * Converts VulnAnalysisData to Map for storage
	 */
	public Map<String, Object> toRecordData() {
		return Utils.OM.convertValue(this, new TypeReference<Map<String, Object>>() {});
	}

	@Override
	public UUID getResourceGroup() {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;
		if (!super.equals(o)) return false;
		VulnAnalysisData that = (VulnAnalysisData) o;
		return java.util.Objects.equals(uuid, that.uuid) &&
				java.util.Objects.equals(org, that.org) &&
				java.util.Objects.equals(location, that.location) &&
				java.util.Objects.equals(rawLocation, that.rawLocation) &&
				locationType == that.locationType &&
				java.util.Objects.equals(findingId, that.findingId) &&
				java.util.Objects.equals(findingAliases, that.findingAliases) &&
				findingType == that.findingType &&
				scope == that.scope &&
				java.util.Objects.equals(scopeUuid, that.scopeUuid) &&
				java.util.Objects.equals(release, that.release) &&
				java.util.Objects.equals(branch, that.branch) &&
				java.util.Objects.equals(component, that.component) &&
				analysisState == that.analysisState &&
				analysisJustification == that.analysisJustification &&
				java.util.Objects.equals(severity, that.severity) &&
				java.util.Objects.equals(responses, that.responses) &&
				java.util.Objects.equals(recommendation, that.recommendation) &&
				java.util.Objects.equals(workaround, that.workaround) &&
				discoveryMethod == that.discoveryMethod &&
				riskLevel == that.riskLevel &&
				java.util.Objects.equals(controls, that.controls) &&
				residualRiskAcceptability == that.residualRiskAcceptability &&
				java.util.Objects.equals(residualRiskRationale, that.residualRiskRationale) &&
				java.util.Objects.equals(riskFileReference, that.riskFileReference) &&
				patchDisposition == that.patchDisposition &&
				java.util.Objects.equals(concludedBy, that.concludedBy) &&
				java.util.Objects.equals(concludedAt, that.concludedAt) &&
				java.util.Objects.equals(awarenessAt, that.awarenessAt) &&
				awarenessSource == that.awarenessSource &&
				java.util.Objects.equals(awarenessReason, that.awarenessReason) &&
				java.util.Objects.equals(correctionReference, that.correctionReference);
	}
	
	@Override
	public int hashCode() {
		return java.util.Objects.hash(super.hashCode(), uuid, org, location, rawLocation, 
				locationType, findingId, findingAliases, findingType, scope, scopeUuid,
				release, branch, component, analysisState, analysisJustification, severity,
				responses, recommendation, workaround, discoveryMethod, riskLevel, controls,
				residualRiskAcceptability, residualRiskRationale, riskFileReference, patchDisposition,
				concludedBy, concludedAt, awarenessAt, awarenessSource, awarenessReason, correctionReference);
	}
}
