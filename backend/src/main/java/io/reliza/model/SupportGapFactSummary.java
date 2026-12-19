/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.List;

/**
 * One fact of the gap editor (FDAW-22 3.3 item 3). Before any cap: {@code filled} is the sum of the sources,
 * {@code missing} is {@code missingDev} plus the sum of {@code missingByType}, and {@code total} is
 * {@code filled + missing} (plus {@code withdrawn} for END_OF_SUPPORT, 0 otherwise).
 */
public record SupportGapFactSummary(SupportGapFact fact, int total, int filled, int missing, int missingDev,
		int withdrawn, List<SupportGapGroup> sources, boolean sourcesTruncated, int sourcesRest,
		List<SupportGapGroup> withdrawnGroups, List<SupportGapGroup> missingByType, boolean missingByTypeTruncated,
		List<SupportGapGroup> missingByNamespace, boolean missingByNamespaceTruncated, int missingByNamespaceRest,
		int missingByNamespaceRestGroups) {}
