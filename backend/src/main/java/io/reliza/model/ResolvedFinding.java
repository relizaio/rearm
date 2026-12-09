/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.List;

import org.apache.commons.lang3.StringUtils;

import io.reliza.model.dto.ReleaseMetricsDto.FindingSourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilityDto;

/**
 * One line of a release's findings as the VDR prints it (FDAW-17 / FDAW-73 3.3): the finding (KEV-stamped
 * live, rule 0), the state group it was split into, the record that answers for it and that record's entry at
 * the cut-off, and the state the VDR prints in {@code analysis.state} (null when it prints no analysis).
 */
public record ResolvedFinding(VulnerabilityDto finding, AnalysisState groupState, List<FindingSourceDto> sources,
		VulnAnalysisData record, VulnAnalysisData.AnalysisHistory entry, AnalysisState effectiveState) {

	/** KEV membership in the organisation's catalog at resolve time, never the stored stamp. */
	public boolean knownExploited() {
		return Boolean.TRUE.equals(finding.knownExploited());
	}

	public boolean suppressed() {
		return null != effectiveState && effectiveState.isSuppressing();
	}

	/** False when the finding has a blank purl or a blank id: no record can answer for it (rule 2). */
	public boolean identified() {
		return StringUtils.isNotBlank(finding.purl()) && StringUtils.isNotBlank(finding.vulnId());
	}
}
