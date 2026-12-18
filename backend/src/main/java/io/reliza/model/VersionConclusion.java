/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * FDAW-220 3.7 (item 21): one residual risk conclusion of a package version as Finalize recorded it: the finding, the
 * conclusion, the effective update plan, the risk file reference ("Decided in"), the printed concluder (a name, or
 * "API key", "automated", "unknown user"; never a uuid) and the RFC-3339 instant, {@code derived} when the stamp was
 * derived from a history written before FDAW-220. Stored on the version, so a later download of a Sent version shows
 * the conclusions it was finalized with. In io.reliza.model beside {@link VersionBuild}, as {@link SubmissionVersionData}
 * holds it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record VersionConclusion(String vulnId, String purl, ResidualRiskAcceptability conclusion,
		PatchDisposition updatePlan, String decidedIn, String concludedByName, String concludedAt, Boolean derived) {}
