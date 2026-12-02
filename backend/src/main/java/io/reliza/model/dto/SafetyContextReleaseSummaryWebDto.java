/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import lombok.Data;

/**
 * Pending review counts of one release (GraphQL type SafetyContextReleaseSummary, SAFE-8 REQ-810):
 * the PENDING proposals uploaded on it, split by stored levelChange and SBOM_PENDING. The counts
 * are null unless {@code canRead} (the caller holds Finding Analysis read on the release).
 */
@Data
public class SafetyContextReleaseSummaryWebDto {

	private boolean canRead;
	private Integer pending;
	private Integer pendingDowngrade;
	private Integer pendingUncomparable;
	private Integer pendingAwaitingSbom;
}
