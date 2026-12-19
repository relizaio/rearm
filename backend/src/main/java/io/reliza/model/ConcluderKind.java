/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * FDAW-220: who concluded a residual risk conclusion, as a kind: the categories of the vulnerability assessment
 * summary's analyst cell ({@code VulnAssessmentSummaryPartGenerator.analystOf}).
 */
public enum ConcluderKind {
	USER,
	API_KEY,
	AUTOMATED,
	UNKNOWN
}
