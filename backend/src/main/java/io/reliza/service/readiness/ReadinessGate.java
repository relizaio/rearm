/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.reliza.model.SubmissionRefusal;

/**
 * The gate decision over a readiness report (FDAW-16 3.2, FDAW-73 3.9 item 5): pure, no state. A required rule
 * without a row, or any ERROR row, refuses READINESS_CHECK_FAILED; else an open MUST_FIX row refuses
 * MUST_FIX_OPEN; a REVIEW row never refuses and is never counted or listed.
 */
public final class ReadinessGate {

	/** The entry an ERROR row of a rule outside the required list adds, once, after the required labels. */
	public static final String ADDITIONAL_CHECK = "an additional check";

	private ReadinessGate() {}

	public static Optional<GateRefusal> refusalOf(ReadinessReport report, List<RequiredRule> required) {
		Map<String, ReadinessRow> byRule = new HashMap<>();
		for (ReadinessRow row : report.rows()) byRule.putIfAbsent(row.rule(), row);
		Set<String> requiredIds = new HashSet<>();
		required.forEach(r -> requiredIds.add(r.id()));

		List<String> unchecked = new ArrayList<>();
		for (RequiredRule r : required) {
			ReadinessRow row = byRule.get(r.id());
			if (null == row || ReadinessOutcome.ERROR == row.outcome()) unchecked.add(r.label());
		}
		if (report.rows().stream()
				.anyMatch(row -> !requiredIds.contains(row.rule()) && ReadinessOutcome.ERROR == row.outcome())) {
			unchecked.add(ADDITIONAL_CHECK);
		}
		if (!unchecked.isEmpty()) {
			return Optional.of(new GateRefusal(SubmissionRefusal.READINESS_CHECK_FAILED,
					"Readiness could not be checked, so nothing was changed: " + String.join("; ", unchecked)
							+ ". Rebuild the draft; if it fails again, contact your ReARM administrator."));
		}

		List<String> open = new ArrayList<>();
		for (RequiredRule r : required) {
			ReadinessRow row = byRule.get(r.id());
			if (mustFixOpen(row)) open.add(row.text());
		}
		for (ReadinessRow row : report.rows()) {
			if (!requiredIds.contains(row.rule()) && mustFixOpen(row)) open.add(row.text());
		}
		if (open.isEmpty()) return Optional.empty();
		String head = 1 == open.size() ? "1 must-fix item open: " : open.size() + " must-fix items open: ";
		return Optional.of(new GateRefusal(SubmissionRefusal.MUST_FIX_OPEN, head + String.join("; ", open)));
	}

	private static boolean mustFixOpen(ReadinessRow row) {
		return null != row && ReadinessSeverity.MUST_FIX == row.severity() && ReadinessOutcome.PASS != row.outcome();
	}
}
