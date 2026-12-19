/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.time.ZonedDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskLevel;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;

/**
 * Normalized CDX-VEX statement after bom-ref resolution and CDX → ReARM enum mapping.
 *
 * <p>The trailing components (FDAW-211 / FDAW-175 3.2a, 3.3) are read by the release VEX import and, for the stated
 * values and {@code detailsWithoutSuffix}, by the upload paths; none is part of {@code rawJson}, so the statement JSON
 * and its hash stay as they were. {@code statementIndex} is the 0-based position in the document's
 * {@code vulnerabilities[]} (CycloneDX) or {@code statements[]} (OpenVEX), counting skipped and invalid entries;
 * {@code references} are the statement's product references in order; {@code statedAt} the OpenVEX statement's (else
 * the document's) timestamp; the three stated values come from a CycloneDX statement's {@code reliza:assessment:*}
 * properties (null when absent or not read); {@code detailsWithoutSuffix} is {@code details} with ReARM's typed
 * suffix taken off ({@code ""} when the detail was only the suffix, null when nothing was removed).
 */
public record CdxVexStatement(
    String vulnerabilityId,
    List<String> aliasIds,
    List<String> productPurls,
    AnalysisState state,
    AnalysisJustification justification,
    String details,
    String recommendation,
    String workaround,
    List<AnalysisResponse> responses,
    VulnerabilitySeverity severity,
    String rawJson,
    @JsonIgnore int statementIndex,
    @JsonIgnore List<StatementRef> references,
    @JsonIgnore ZonedDateTime statedAt,
    @JsonIgnore DiscoveryMethod statedDiscoveryMethod,
    @JsonIgnore RiskLevel statedRiskLevel,
    @JsonIgnore List<RiskControl> statedControls,
    @JsonIgnore String detailsWithoutSuffix
) {

    /** A statement without the release import's values: index 0, no references, nothing stated. */
    public CdxVexStatement(String vulnerabilityId, List<String> aliasIds, List<String> productPurls,
            AnalysisState state, AnalysisJustification justification, String details, String recommendation,
            String workaround, List<AnalysisResponse> responses, VulnerabilitySeverity severity, String rawJson) {
        this(vulnerabilityId, aliasIds, productPurls, state, justification, details, recommendation, workaround,
            responses, severity, rawJson, 0, List.of(), null, null, null, null, null);
    }

    /** True when the statement states a discovery method, a risk level or controls. */
    @JsonIgnore
    public boolean statesAssessment() {
        return statedDiscoveryMethod != null || statedRiskLevel != null || statedControls != null;
    }
}
