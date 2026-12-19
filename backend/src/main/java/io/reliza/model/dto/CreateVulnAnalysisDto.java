/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.FindingType;
import io.reliza.model.LocationType;
import io.reliza.model.RiskControl;
import io.reliza.model.PatchDisposition;
import io.reliza.model.ResidualRiskAcceptability;
import io.reliza.model.RiskLevel;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import lombok.Data;

@Data
public class CreateVulnAnalysisDto {
	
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
	
	@JsonProperty("state")
	private AnalysisState state;
	
	@JsonProperty("justification")
	private AnalysisJustification justification;
	
	@JsonProperty("details")
	private String details;
	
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
	
	/** Null when not sent (keep what is stored); an empty list clears the controls. */
	@JsonProperty("controls")
	private List<RiskControl> controls;
	
	/** FDAW-162: null when not sent (keep what is stored); cannot be cleared. */
	@JsonProperty("residualRiskAcceptability")
	private ResidualRiskAcceptability residualRiskAcceptability;
	
	/** FDAW-162: null when not sent (keep what is stored); an empty text clears it. */
	@JsonProperty("residualRiskRationale")
	private String residualRiskRationale;
	
	/** FDAW-162: null when not sent (keep what is stored); an empty text clears it. */
	@JsonProperty("riskFileReference")
	private String riskFileReference;
	
	/**
	 * FDAW-218: the update plan, null when not sent (keep what is stored); cannot be cleared. With a Not
	 * acceptable conclusion only OUT_OF_CYCLE is accepted.
	 */
	@JsonProperty("patchDisposition")
	private PatchDisposition patchDisposition;
}
