/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * The readiness check a Final version keeps (FDAW-16 3.7): the engine fields of the build's check, the rule-set
 * version, the counts over the ten engine rows ({@code passed}, {@code passedWithJustified}, {@code failed} and,
 * from FDAW-161, {@code review}, which sum to ten), every row of the report in order, and the release SBOM pin.
 * {@code review} is boxed: it is null on a version finalized before FDAW-161, whose {@code failed} then holds
 * every row that did not pass. {@code verdict} and {@code score} are the engine's, copied unchanged.
 */
public record CheckSummary(String checkerVersion, String ruleSetVersion, String profile, ZonedDateTime ranAt,
		String verdict, Integer score, int passed, int passedWithJustified, int failed, Integer review,
		List<CheckRow> rows, ReleaseSbomRef releaseSbom) implements Serializable {}
