/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.List;

/**
 * One evaluated readiness rule (FDAW-16 3.2): the rule id, its severity, the outcome, the count of what is open,
 * the justified count where the engine reports one (else null), the screen text, the verb key that fixes it (only
 * when the outcome is not PASS, else null), and the items with whether they were cut.
 */
public record ReadinessRow(String rule, ReadinessSeverity severity, ReadinessOutcome outcome, int count,
		Integer justified, String text, String verb, List<ReadinessItem> items, boolean itemsTruncated) {}
