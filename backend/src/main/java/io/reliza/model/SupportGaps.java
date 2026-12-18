/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.List;
import java.util.UUID;

/** The answer of {@code releaseSupportGaps} (FDAW-22 3.5): the three facts in {@link SupportGapFact} order. */
public record SupportGaps(UUID release, List<SupportGapFactSummary> facts) {}
