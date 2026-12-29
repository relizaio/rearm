/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.Awareness;
import io.reliza.model.AwarenessEdit;
import io.reliza.model.AwarenessSource;
import io.reliza.model.ConcludedBy;
import io.reliza.model.ConcluderKind;
import io.reliza.model.ConclusionStamps;
import io.reliza.model.CorrectionReferenceEdit;
import io.reliza.model.ConclusionWithdrawal;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.RiskControl;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import lombok.Data;

@Data
public class VulnAnalysisWebDto {
	
	@Data
	public static class AnalysisHistoryWebDto {
		@JsonProperty("state")
		private AnalysisState state;
		
		@JsonProperty("justification")
		private AnalysisJustification justification;
		
		@JsonProperty("details")
		private String details;
		
		@JsonProperty("createdDate")
		private ZonedDateTime createdDate;
		
		@JsonProperty("severity")
		private VulnerabilitySeverity severity;
		
		@JsonProperty("responses")
		private List<AnalysisResponse> responses;
		
		@JsonProperty("recommendation")
		private String recommendation;
		
		@JsonProperty("workaround")
		private String workaround;
		
		@JsonProperty("discoveryMethod")
		private DiscoveryMethod discoveryMethod;
		
		@JsonProperty("riskLevel")
		private RiskLevel riskLevel;
		
		@JsonProperty("controls")
		private List<RiskControl> controls;
		
		@JsonProperty("residualRiskAcceptability")
		private ResidualRiskAcceptability residualRiskAcceptability;
		
		@JsonProperty("residualRiskRationale")
		private String residualRiskRationale;
		
		@JsonProperty("riskFileReference")
		private String riskFileReference;
		
		@JsonProperty("patchDisposition")
		private PatchDisposition patchDisposition;
		
		/** FDAW-211 / FDAW-175 3.4: the VEX artifact the entry was imported from; read-only, null on other entries. */
		@JsonProperty("importedFromArtifact")
		private UUID importedFromArtifact;
		
		/** FDAW-211 / FDAW-175 3.4: the VEX statement proposal the entry was imported from; read-only. */
		@JsonProperty("importedFromProposal")
		private UUID importedFromProposal;
		/** FDAW-219: the withdrawal this entry records; null on every other entry. Holds no IP address. */
		@JsonProperty("conclusionWithdrawal")
		private ConclusionWithdrawal conclusionWithdrawal;
		
		/** FDAW-220: the stored concluder of this entry's conclusion; null before FDAW-220 or without one. */
		@JsonProperty("concludedBy")
		private ConcludedBy concludedBy;
		
		/** FDAW-220: the stored instant of this entry's conclusion (RFC 3339); null before FDAW-220 or without one. */
		@JsonProperty("concludedAt")
		private OffsetDateTime concludedAt;
		
		/** FDAW-226: the stored awareness date of this entry (RFC 3339, UTC); null before FDAW-226 or before EXPLOITABLE. */
		@JsonProperty("awarenessAt")
		private OffsetDateTime awarenessAt;
		
		/** FDAW-226: where the stored awareness date came from. */
		@JsonProperty("awarenessSource")
		private AwarenessSource awarenessSource;
		
		/** FDAW-226: the reason of a person's change (or of a copied organization-wide value). */
		@JsonProperty("awarenessReason")
		private String awarenessReason;
		
		/** FDAW-226: who changed the awareness date on this entry; null on every other entry. Holds no IP address. */
		@JsonProperty("awarenessEdit")
		private AwarenessEdit awarenessEdit;
		/** FDAW-227: the correction/CAPA reference this entry holds; null when none is stored. */
		@JsonProperty("correctionReference")
		private String correctionReference;
		/** FDAW-227: who set or cleared the reference on this entry; null on every other entry. Holds no IP address. */
		@JsonProperty("correctionReferenceEdit")
		private CorrectionReferenceEdit correctionReferenceEdit;
		
		public static AnalysisHistoryWebDto fromAnalysisHistory(VulnAnalysisData.AnalysisHistory history) {
			AnalysisHistoryWebDto dto = new AnalysisHistoryWebDto();
			dto.setState(history.getState());
			dto.setJustification(history.getJustification());
			dto.setDetails(history.getDetails());
			dto.setCreatedDate(history.getCreatedDate());
			dto.setSeverity(history.getSeverity());
			dto.setResponses(history.getResponses());
			dto.setRecommendation(history.getRecommendation());
			dto.setWorkaround(history.getWorkaround());
			dto.setDiscoveryMethod(history.getDiscoveryMethod());
			dto.setRiskLevel(history.getRiskLevel());
			dto.setControls(history.getControls());
			dto.setResidualRiskAcceptability(history.getResidualRiskAcceptability());
			dto.setResidualRiskRationale(history.getResidualRiskRationale());
			dto.setRiskFileReference(history.getRiskFileReference());
			dto.setPatchDisposition(history.getPatchDisposition());
			if (null != history.getImportedFrom()) {
				dto.setImportedFromArtifact(history.getImportedFrom().artifact());
				dto.setImportedFromProposal(history.getImportedFrom().proposal());
			}
			dto.setConclusionWithdrawal(history.getConclusionWithdrawal());
			dto.setConcludedBy(history.getConcludedBy());
			dto.setConcludedAt(WireInstants.utc(history.getConcludedAt()));
			dto.setAwarenessAt(WireInstants.utc(history.getAwarenessAt()));
			dto.setAwarenessSource(history.getAwarenessSource());
			dto.setAwarenessReason(history.getAwarenessReason());
			dto.setAwarenessEdit(history.getAwarenessEdit());
			dto.setCorrectionReference(history.getCorrectionReference());
			dto.setCorrectionReferenceEdit(history.getCorrectionReferenceEdit());
			return dto;
		}
	}
	
	/**
	 * FDAW-220 3.5: the record of the residual risk conclusion of the newest entry: who (null when no user concluded;
	 * see {@code concludedByKind}) and when, whether it was derived from the history, and whether it must be confirmed
	 * because the finding became exploitable again after it was recorded.
	 */
	public record ConclusionRecord(ConcludedBy concludedBy, ConcluderKind concludedByKind, OffsetDateTime concludedAt,
			boolean derived, boolean reconfirmationNeeded) {

		/** The record of the newest entry of {@code vad}; null when it holds no residual risk conclusion. */
		public static ConclusionRecord of(VulnAnalysisData vad) {
			List<VulnAnalysisData.AnalysisHistory> history = vad.getAnalysisHistory();
			if (history.isEmpty()) return null;
			VulnAnalysisData.AnalysisHistory last = history.get(history.size() - 1);
			Optional<ConclusionStamps.Stamp> stamp = ConclusionStamps.stampOf(history, last);
			if (stamp.isEmpty()) return null;
			ConclusionStamps.Stamp s = stamp.get();
			// concludedAt is non-null in the schema: a stored stamp that is not an instant gives no record
			OffsetDateTime at = WireInstants.utc(s.at());
			if (null == at) return null;
			ConcludedBy by = null == s.by() || null == s.by().user() ? null : s.by();
			return new ConclusionRecord(by, ConclusionStamps.kindOf(s), at, s.derived(),
					ConclusionStamps.notReconfirmed(history, last));
		}
	}
	
	/**
	 * FDAW-227 3.6: the correction/CAPA reference of the record: the mirror's value, with the name and the instant
	 * (its createdDate) of the newest entry whose {@code correctionReferenceEdit} is not null. {@code setAt} is null
	 * when the entry has no date.
	 */
	public record CorrectionReferenceRecord(String reference, String setByName, OffsetDateTime setAt) {
		/** The record of {@code vad}; null when it holds no reference. */
		public static CorrectionReferenceRecord of(VulnAnalysisData vad) {
			String reference = vad.getCorrectionReference();
			if (null == reference) return null;
			List<VulnAnalysisData.AnalysisHistory> history = vad.getAnalysisHistory();
			for (int i = history.size() - 1; i >= 0; i--) {
				VulnAnalysisData.AnalysisHistory e = history.get(i);
				CorrectionReferenceEdit edit = e.getCorrectionReferenceEdit();
				if (null != edit) {
					return new CorrectionReferenceRecord(reference, edit.editedByName(),
							WireInstants.utc(e.getCreatedDate()));
				}
			}
			// only addCorrectionReferenceEntry sets the value, so an edit entry exists
			return new CorrectionReferenceRecord(reference, null,
					history.isEmpty() ? null : WireInstants.utc(history.get(history.size() - 1).getCreatedDate()));
		}
	}
	/**
	 * FDAW-226 3.5: the awareness date of the record as read: the current value, whether it was derived from the
	 * history (a finding recorded as exploitable before ReARM stored the date), the value ReARM first set and whether
	 * the current value's UTC date is later than it.
	 */
	public record AwarenessRecord(OffsetDateTime at, AwarenessSource source, String reason, boolean derived,
			OffsetDateTime firstSeenAt, AwarenessSource firstSeenSource, boolean laterThanFirstSeen) {
		/** The record of {@code vad}; null when the finding has never been recorded as exploitable. */
		public static AwarenessRecord of(VulnAnalysisData vad) {
			return Awareness.of(vad.getAnalysisHistory()).map(AwarenessRecord::of).orElse(null);
		}
		/** Null when the current value is not an instant: {@code at} is non-null in the schema. */
		private static AwarenessRecord of(Awareness.View v) {
			OffsetDateTime at = WireInstants.utc(v.current().at());
			if (null == at) return null;
			return new AwarenessRecord(at, v.current().source(), v.current().reason(), v.derived(),
					null == v.firstSeen() ? null : WireInstants.utc(v.firstSeen().at()),
					null == v.firstSeen() ? null : v.firstSeen().source(), v.laterThanFirstSeen());
		}
	}
	
	@JsonProperty("uuid")
	private UUID uuid;
	
	@JsonProperty("org")
	private UUID org;
	
	@JsonProperty("location")
	private String location;
	
	@JsonProperty("locationType")
	private LocationType locationType;
	
	@JsonProperty("findingId")
	private String findingId;
	
	@JsonProperty("findingAliases")
	private List<String> findingAliases;
	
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
	private List<AnalysisHistoryWebDto> analysisHistory;
	
	@JsonProperty("severity")
	private VulnerabilitySeverity severity;
	
	@JsonProperty("responses")
	private List<AnalysisResponse> responses;
	
	@JsonProperty("recommendation")
	private String recommendation;
	
	@JsonProperty("workaround")
	private String workaround;
	
	@JsonProperty("discoveryMethod")
	private DiscoveryMethod discoveryMethod;
	
	@JsonProperty("riskLevel")
	private RiskLevel riskLevel;
	
	@JsonProperty("controls")
	private List<RiskControl> controls;
	
	@JsonProperty("residualRiskAcceptability")
	private ResidualRiskAcceptability residualRiskAcceptability;
	
	@JsonProperty("residualRiskRationale")
	private String residualRiskRationale;
	
	@JsonProperty("riskFileReference")
	private String riskFileReference;
	
	/** FDAW-218: the stored update plan; null on a legacy record (the UI derives the effective value). */
	@JsonProperty("patchDisposition")
	private PatchDisposition patchDisposition;
	
	/** FDAW-220 3.5: null when the record holds no residual risk conclusion. */
	@JsonProperty("conclusionRecord")
	private ConclusionRecord conclusionRecord;
	
	/** FDAW-226 3.5: null when the finding has never been recorded as exploitable. */
	@JsonProperty("awareness")
	private AwarenessRecord awareness;
	/** FDAW-227 3.6: null when none is stored. */
	@JsonProperty("correctionReference")
	private CorrectionReferenceRecord correctionReference;
	
	public static VulnAnalysisWebDto fromVulnAnalysisData(VulnAnalysisData vad) {
		VulnAnalysisWebDto dto = new VulnAnalysisWebDto();
		dto.setUuid(vad.getUuid());
		dto.setOrg(vad.getOrg());
		dto.setLocation(vad.getLocation());
		dto.setLocationType(vad.getLocationType());
		dto.setFindingId(vad.getFindingId());
		dto.setFindingAliases(vad.getFindingAliases());
		dto.setFindingType(vad.getFindingType());
		dto.setScope(vad.getScope());
		dto.setScopeUuid(vad.getScopeUuid());
		dto.setRelease(vad.getRelease());
		dto.setBranch(vad.getBranch());
		dto.setComponent(vad.getComponent());
		dto.setAnalysisState(vad.getAnalysisState());
		dto.setAnalysisJustification(vad.getAnalysisJustification());
		dto.setSeverity(vad.getSeverity());
		dto.setResponses(vad.getResponses());
		dto.setRecommendation(vad.getRecommendation());
		dto.setWorkaround(vad.getWorkaround());
		dto.setDiscoveryMethod(vad.getDiscoveryMethod());
		dto.setRiskLevel(vad.getRiskLevel());
		dto.setControls(vad.getControls());
		dto.setResidualRiskAcceptability(vad.getResidualRiskAcceptability());
		dto.setResidualRiskRationale(vad.getResidualRiskRationale());
		dto.setRiskFileReference(vad.getRiskFileReference());
		dto.setPatchDisposition(vad.getPatchDisposition());
		dto.setAnalysisHistory(vad.getAnalysisHistory().stream()
				.map(AnalysisHistoryWebDto::fromAnalysisHistory)
				.toList());
		dto.setConclusionRecord(ConclusionRecord.of(vad));
		dto.setAwareness(AwarenessRecord.of(vad));
		dto.setCorrectionReference(CorrectionReferenceRecord.of(vad));
		return dto;
	}
}
